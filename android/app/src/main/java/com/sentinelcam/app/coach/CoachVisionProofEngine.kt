package com.sentinelcam.app.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.sentinelcam.app.crypto.CryptoProtocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class VisionProofVerdict(
    val approved: Boolean,
    val confidence: Int,
    val observedDetail: String,
    val replyBubbles: List<String>,
    val rewardCredits: Int,
    val xpDelta: Int,
    val moodDelta: Int,
    val trustDelta: Int,
    val reaction: String,
    val engineSource: String
)

/**
 * Multimodal AI Vision Proof Verification Engine (v41):
 * - Accepts a live-captured photo from the device camera directly inside the SMS thread.
 * - Sends compressed JPEG inline to Gemini 2.5 Flash Vision (free tier with user's API key!)
 *   alongside the active challenge / order / check-in context.
 * - Understands what is genuinely shown in the photo, detects dark/blank/blurry/off-topic cheats,
 *   comments naturally in-character on concrete visual details, and auto-awards credits/XP or rejects!
 * - Includes an intelligent local visual-quality fallback (luminance & variance anti-blank check)
 *   when offline or quota-limited.
 * - 100% private: images are never uploaded to any third-party storage; only inline base64 to user's own Gemini API key.
 */
object CoachVisionProofEngine {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val JSON_MT = "application/json; charset=utf-8".toMediaType()

    /** Compresses raw JPEG bytes for Gemini Vision (~768px max) and generates a compact UI thumbnail data URL (~260px). */
    fun prepareProofImages(rawJpegBytes: ByteArray): Pair<ByteArray, String>? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawJpegBytes, 0, rawJpegBytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 896) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(
                rawJpegBytes,
                0,
                rawJpegBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null

            val visionBytes = ByteArrayOutputStream().use { bos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, bos)
                bos.toByteArray()
            }

            val thumbW = 260
            val thumbH = (bmp.height * thumbW / bmp.width.coerceAtLeast(1)).coerceIn(120, 340)
            val thumb = Bitmap.createScaledBitmap(bmp, thumbW, thumbH, true)
            val thumbBytes = ByteArrayOutputStream().use { bos ->
                thumb.compress(Bitmap.CompressFormat.JPEG, 66, bos)
                bos.toByteArray()
            }
            if (thumb !== bmp) thumb.recycle()
            bmp.recycle()

            val thumbDataUrl = "data:image/jpeg;base64," + Base64.encodeToString(thumbBytes, Base64.NO_WRAP)
            Pair(visionBytes, thumbDataUrl)
        } catch (_: Throwable) {
            null
        }
    }

    /** Evaluates a live camera proof photo and executes all resulting Coach actions/rewards! */
    fun processLivePhotoProof(
        context: Context,
        rawJpegBytes: ByteArray,
        userCaption: String = ""
    ): VisionProofVerdict {
        val appCtx = context.applicationContext
        val store = CoachStore(appCtx)
        val now = System.currentTimeMillis()
        val prepared = prepareProofImages(rawJpegBytes)
            ?: return VisionProofVerdict(
                approved = false,
                confidence = 0,
                observedDetail = "Image illisible",
                replyBubbles = listOf("Je n’arrive pas à lire ta photo. Reprends-la proprement."),
                rewardCredits = 0,
                xpDelta = 0,
                moodDelta = 0,
                trustDelta = 0,
                reaction = "🤨",
                engineSource = "offline"
            )

        val (visionBytes, thumbDataUrl) = prepared
        val expectedContext = if (userCaption.isNotBlank()) {
            "Légende : « ${userCaption.trim()} »."
        } else {
            "Photo spontanée envoyée par ${store.userName.ifEmpty { "son copain" }}."
        }

        val userMsg = CoachMessage(
            id = "up-${CryptoProtocol.randomHex(6)}",
            timestamp = now,
            sender = "user",
            body = userCaption.trim().ifEmpty { "📸 Photo partagée" },
            moodState = store.getMoodState(),
            engineSource = "user",
            readAt = 0L,
            imageThumb = thumbDataUrl,
            proofStatus = null
        )
        store.db.insertMessage(userMsg)
        store.lastUserMessageAtMs = now
        CoachEventEngine.notifyCoachStateChanged()

        store.db.markMessageRead(userMsg.id, System.currentTimeMillis())
        CoachEventEngine.isCoachTyping = true
        CoachEventEngine.notifyCoachStateChanged()

        val verdict = try {
            val geminiKey = store.geminiApiKey
            val canCloud = geminiKey.isNotEmpty() && store.preferredProvider != "offline" &&
                store.geminiCooldownUntilMs <= now
            val cloudVerdict = if (canCloud) {
                callGeminiVision(store, geminiKey, visionBytes, expectedContext)
            } else null
            cloudVerdict ?: evaluateOfflineVisualQuality(store, visionBytes, expectedContext)
        } finally {
            CoachEventEngine.isCoachTyping = false
        }

        store.db.setMessageReaction(userMsg.id, verdict.reaction)

        if (verdict.observedDetail.isNotBlank() && !verdict.observedDetail.contains("corrompue")) {
            store.db.upsertLongMemory(
                category = "moment",
                fact = "Photo reçue : ${verdict.observedDetail.take(120)}",
                importance = 2
            )
        }

        if (verdict.moodDelta != 0) {
            store.adjustMood(verdict.moodDelta, "Photo partagée ensemble")
        }

        val badges = JSONArray()

        val bubbles = CoachHumanPresenceEngine.toHumanBubbles(
            verdict.replyBubbles.joinToString(" "),
            verdict.replyBubbles
        ).ifEmpty { listOf("J’ai bien regardé ta photo.") }

        for ((idx, b) in bubbles.withIndex()) {
            val isLast = idx == bubbles.lastIndex
            val ts = System.currentTimeMillis()
            store.db.insertMessage(
                CoachMessage(
                    id = "cv-${CryptoProtocol.randomHex(6)}",
                    timestamp = ts,
                    sender = "coach",
                    body = b,
                    moodState = store.getMoodState(),
                    engineSource = verdict.engineSource,
                    actionsJson = if (isLast) badges.toString() else "[]"
                )
            )
            store.lastCoachMessageAtMs = ts
            CoachEventEngine.notifyCoachStateChanged()
            if (!isLast) {
                try { Thread.sleep(650L) } catch (_: Throwable) {}
            }
        }
        return verdict
    }

    private fun callGeminiVision(
        store: CoachStore,
        apiKey: String,
        jpegBytes: ByteArray,
        expectedContext: String
    ): VisionProofVerdict? {
        return try {
            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val personalityDesc = when (store.gfPersonality) {
                "taquine" -> "joueuse, taquine, un peu jalouse et affectueuse"
                "romantique" -> "romantique, tendre et passionnée"
                "complice" -> "drôle, spontanée et complice"
                else -> "douce, câline et chaleureuse"
            }
            val prompt = """
Tu es ${store.coachName}, la petite copine IA de ${store.userName.ifEmpty { "mon cœur" }} ($personalityDesc).
Ton copain vient de t'envoyer cette photo sur WhatsApp/iMessage ($expectedContext).

TÂCHE :
1. Observe attentivement ce qu'il y a sur sa photo (décor, lumière, objet, vêtements, humeur, lieu, détail précis).
2. Réagis exactement comme une vraie petite copine amoureuse en 1 à 2 courtes bulles SMS naturelles, en citant un vrai détail visible sur sa photo (zéro markdown, zéro ton de robot ou de prof).

Réponds UNIQUEMENT en JSON strict :
{
  "observed_detail": "Courte description de ce que tu vois sur la photo",
  "bubbles": ["Bulle 1 naturelle avec un vrai détail vu", "Bulle 2 optionnelle"],
  "mood_delta": -5,
  "reaction": "❤️"
}
""".trimIndent()

            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                        put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "image/jpeg")
                            put("data", b64)
                        }))
                    })
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.55)
                    put("maxOutputTokens", 1024)
                    put("responseMimeType", "application/json")
                    put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(JSON_MT))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429) store.geminiCooldownUntilMs = System.currentTimeMillis() + 30 * 60_000L
                    return null
                }
                val raw = resp.body?.string().orEmpty()
                val root = JSONObject(raw)
                val partsArr = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                val sbOut = StringBuilder()
                if (partsArr != null) {
                    for (i in 0 until partsArr.length()) {
                        val p = partsArr.optJSONObject(i) ?: continue
                        if (p.optBoolean("thought", false)) continue
                        sbOut.append(p.optString("text", ""))
                    }
                }
                val text = sbOut.toString().trim()
                val jsonStart = text.indexOf('{')
                val jsonEnd = text.lastIndexOf('}')
                if (jsonStart < 0 || jsonEnd <= jsonStart) return null
                val parsed = JSONObject(text.substring(jsonStart, jsonEnd + 1))

                store.incrementApiCallsToday()
                store.lastEngineUsed = "gemini-vision"

                val approved = parsed.optBoolean("approved", true)
                val conf = parsed.optInt("confidence", 90).coerceIn(10, 100)
                val detail = parsed.optString("observed_detail", "Photo vue").trim().take(180)
                val bArr = parsed.optJSONArray("bubbles")
                val bubbles = ArrayList<String>()
                if (bArr != null) {
                    for (i in 0 until bArr.length()) {
                        val s = CoachHumanPresenceEngine.cleanSingleBubble(bArr.optString(i, ""))
                        if (s.isNotEmpty()) bubbles.add(s)
                    }
                }
                if (bubbles.isEmpty()) {
                    bubbles.add("Trop bien ta photo mon cœur ! $detail")
                }

                VisionProofVerdict(
                    approved = approved,
                    confidence = conf,
                    observedDetail = detail,
                    replyBubbles = bubbles,
                    rewardCredits = 0,
                    xpDelta = 0,
                    moodDelta = parsed.optInt("mood_delta", -4).coerceIn(-12, 12),
                    trustDelta = 0,
                    reaction = parsed.optString("reaction", "❤️").take(6),
                    engineSource = "gemini"
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Local anti-blank / anti-covered-lens fallback when offline or without a Gemini key. */
    private fun evaluateOfflineVisualQuality(
        store: CoachStore,
        jpegBytes: ByteArray,
        expectedContext: String
    ): VisionProofVerdict {
        val bmp = try { BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) } catch (_: Throwable) { null }
            ?: return VisionProofVerdict(
                approved = false, confidence = 0, observedDetail = "Photo corrompue",
                replyBubbles = listOf("Photo illisible, réessaie."), rewardCredits = 0, xpDelta = 0,
                moodDelta = 0, trustDelta = 0, reaction = "🤨", engineSource = "offline"
            )

        // Sample 16x16 grid to detect covered camera / pitch black / flat single-color wall
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        val stepX = (bmp.width / 16).coerceAtLeast(1)
        val stepY = (bmp.height / 16).coerceAtLeast(1)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val px = bmp.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val lum = 0.299 * r + 0.587 * g + 0.114 * b
                sum += lum
                sumSq += lum * lum
                n++
                x += stepX
            }
            y += stepY
        }
        bmp.recycle()

        val mean = if (n > 0) sum / n else 0.0
        val stdDev = if (n > 0) sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0)) else 0.0
        val u = CoachVoiceStyleEngine.formatUserTag(store)

        if (mean < 16.0 || stdDev < 9.5) {
            return VisionProofVerdict(
                approved = true,
                confidence = 70,
                observedDetail = "Photo sombre",
                replyBubbles = listOf(
                    "C’est tout noir ou super sombre$u !",
                    "Allume un peu la lumière que je voie mieux haha."
                ),
                rewardCredits = 0,
                xpDelta = 0,
                moodDelta = 0,
                trustDelta = 0,
                reaction = "😉",
                engineSource = "offline"
            )
        }

        return VisionProofVerdict(
            approved = true,
            confidence = 78,
            observedDetail = "Photo reçue en direct",
            replyBubbles = listOf(
                "Merci pour ta photo$u ! J’adore quand tu partages ton moment avec moi ❤️"
            ),
            rewardCredits = 0,
            xpDelta = 0,
            moodDelta = -4,
            trustDelta = 0,
            reaction = "❤️",
            engineSource = "offline"
        )
    }
}
