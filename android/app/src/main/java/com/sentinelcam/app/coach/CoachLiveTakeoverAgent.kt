package com.sentinelcam.app.coach

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.PowerManager
import android.util.Base64
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Autonomous TeamViewer-Style Live Screen Takeover & Vision Agent (v44):
 * - Freezes user touch with a luminous frame, live animated cursor, and commentary bar.
 * - Looks at the actual screen using Android 11+ `AccessibilityService.takeScreenshot()` +
 *   Gemini 2.5 Flash Vision (free API key, RAM-only bytes, zero disk storage) AND live UI tree,
 *   with an intelligent 0-ms offline UI-tree fallback when offline or quota-limited.
 * - Can genuinely scroll, inspect, tap safe elements, type character-by-character into safe Notes
 *   apps or the live Ghost-Typing overlay, close distractions, lock the caught app, and log everything
 *   into Long-Term Memory + Council Chat!
 * - Strictly sandboxed by `CoachLiveTakeoverRedList` (zero access to banking, SMS/WhatsApp/emails,
 *   passwords, Play Store, Settings, or sending/payment/delete buttons) and always abortable in 1 tap.
 */
object CoachLiveTakeoverAgent {

    const val MODE_AUDIT_SCREEN = "audit_screen"
    const val MODE_INSPECT_AND_CLOSE = "inspect_and_close"
    const val MODE_WRITE_NOTE = "write_note"
    const val MODE_FREE_PILOT = "free_pilot"

    private val executor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val aborted = AtomicBoolean(false)
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    var isRunning: Boolean = false
        private set

    private data class PlannedStep(
        val commentary: String,
        val seenSummary: String,
        val action: String,
        val xNorm: Int,
        val yNorm: Int,
        val elementIdx: Int,
        val text: String,
        val shouldContinue: Boolean
    )

    fun abortNow(reason: String = "user") {
        aborted.set(true)
        CoachLiveTakeoverOverlay.hide()
        isRunning = false
    }

    /**
     * Launches a live autonomous TeamViewer-style screen takeover session asynchronously.
     * Returns (started, message).
     */
    fun startSession(
        context: Context,
        mode: String = MODE_FREE_PILOT,
        goal: String = "",
        initialNoteText: String = "",
        speakerId: String? = null,
        maxSteps: Int = 4,
        maxDurationSec: Int = 36,
        delayStartMs: Long = 0L
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        if (!SentinelAccessibilityService.isActiveNow()) {
            return Pair(false, "Active d’abord le service d’Accessibilité pour autoriser la prise en main en direct.")
        }
        if (!running.compareAndSet(false, true)) {
            return Pair(false, "Une prise en main en direct est déjà en cours.")
        }

        aborted.set(false)
        isRunning = true

        executor.execute {
            try {
                if (delayStartMs > 0L) {
                    var waited = 0L
                    while (waited < delayStartMs && !aborted.get()) {
                        Thread.sleep(150L)
                        waited += 150L
                    }
                }
                if (!aborted.get()) {
                    runTakeoverLoop(
                        context = appCtx,
                        mode = mode,
                        goal = goal,
                        initialNoteText = initialNoteText,
                        requestedSpeakerId = speakerId,
                        maxSteps = maxSteps.coerceIn(2, 5),
                        maxDurationSec = maxDurationSec.coerceIn(15, 45)
                    )
                }
            } catch (_: Throwable) {
            } finally {
                CoachLiveTakeoverOverlay.hide()
                isRunning = false
                running.set(false)
                CoachEventEngine.notifyCoachStateChanged()
            }
        }
        return Pair(true, "Prise en main en direct lancée.")
    }

    private fun runTakeoverLoop(
        context: Context,
        mode: String,
        goal: String,
        initialNoteText: String,
        requestedSpeakerId: String?,
        maxSteps: Int,
        maxDurationSec: Int
    ) {
        val store = CoachStore(context)
        val prefs = PortalPreferences(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return

        // Pre-flight Red-List check before showing overlay!
        // V48 CRITICAL FIX: In MODE_WRITE_NOTE (pure Ghost-Typing overlay card on top of screen),
        // NEVER silently abort on our own AdminHub Settings screen just because API/PIN password fields exist!
        val initialSnap = SentinelAccessibilityService.extractStructuredUiSnapshot()
        val isOwnAppNow = initialSnap?.packageName == context.packageName
        if (initialSnap != null && initialSnap.redListReason != null) {
            if (mode != MODE_WRITE_NOTE) {
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Zone privée protégée détectée (${initialSnap.redListReason}) — je ne regarde jamais tes applis sensibles, réessaie sur une autre appli !",
                    notify = false
                )
                return
            }
        }
        if (initialSnap != null && initialSnap.hasPasswordField && !isOwnAppNow && mode != MODE_WRITE_NOTE) {
            return
        }

        val members = CoachCouncilEngine.getActiveMembers(store)
        val speaker = members.firstOrNull { it.id == requestedSpeakerId } ?: members.first()
        val u = CoachVoiceStyleEngine.formatUserTag(store)

        val openingLine = when (mode) {
            MODE_INSPECT_AND_CLOSE -> "Lâche ton écran$u, je suis jalouse… je regarde ce que tu fais !"
            MODE_WRITE_NOTE -> "Ne touche à rien$u, je t’écris un petit mot en direct !"
            MODE_AUDIT_SCREEN -> "Je prends la main quelques secondes$u pour voir ce qui capte ton regard…"
            else -> "Je prends ton écran$u ! Laisse-moi m’occuper de toi."
        }

        // Pause background audio/video if autoKillMediaOnOrder is enabled
        if (store.autoKillMediaOnOrder) {
            CoachAudioControlHelper.killActiveMediaPlayback(context)
        }
        CoachControlExecutor.vibratePattern(context, "tap")

        var userAborted = false
        val shown = CoachLiveTakeoverOverlay.show(
            context = context,
            speakerId = speaker.id,
            speakerName = speaker.name,
            initialComment = openingLine,
            maxDurationSec = maxDurationSec
        ) {
            userAborted = true
            aborted.set(true)
            CoachLiveTakeoverOverlay.hide()
        }
        if (!shown) return

        val startMs = System.currentTimeMillis()
        val deadlineMs = startMs + maxDurationSec * 1_000L
        store.lastLiveTakeoverAtMs = startMs
        store.incrementLiveTakeoverCountToday()
        CoachEventEngine.notifyCoachStateChanged()

        val historySteps = ArrayList<String>()
        val seenHighlights = ArrayList<String>()
        var wroteNoteBody = ""
        var lockedAppLabel = ""

        val effectiveGoal = goal.ifBlank {
            when (mode) {
                MODE_INSPECT_AND_CLOSE -> "Regarde ce que l'utilisateur fait, commente avec chaleur et une pointe de jalousie joueuse, ferme l'appli distrayante (go_home ou lock_current_app) et laisse un petit mot tendre."
                MODE_WRITE_NOTE -> "Écris directement sur l'écran (type_note) un court mot chaleureux et taquin pour réclamer son attention."
                MODE_AUDIT_SCREEN -> "Inspecte visuellement l'écran actuel, scrolle pour jeter un œil, commente ce que tu vois réellement avec complicité, puis termine proprement."
                else -> "Observe l'écran, agis avec malice et bienveillance (regarder, scroller, fermer une distraction ou écrire un mot en direct) puis rends la main."
            }
        }

        // Fast direct path for MODE_WRITE_NOTE (works 100 % reliably even when tested from Settings!)
        if (mode == MODE_WRITE_NOTE) {
            val targetNote = initialNoteText.ifBlank {
                buildFallbackDirectiveNote(store, speaker, initialSnap?.appName?.ifBlank { "tes applis" } ?: "tes applis")
            }
            val dm = context.resources.displayMetrics
            CoachLiveTakeoverOverlay.moveCursorTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.45f, 420L)
            sleepSafe(450L)
            val typedInNotes = if (!isOwnAppNow && initialNoteText.isNotBlank() &&
                store.liveTakeoverAllowTyping && openSafeNotesAppIfAvailable(context)
            ) {
                sleepSafe(900L)
                SentinelAccessibilityService.performSafeTypeIntoEditableField(targetNote) { !aborted.get() }
            } else false

            if (!typedInNotes && !aborted.get()) {
                CoachLiveTakeoverOverlay.streamGhostTypingNote(
                    "✍️ ${speaker.name} t’écrit en direct…",
                    targetNote
                ) { !aborted.get() }
                sleepSafe(2_800L)
            }
            wroteNoteBody = targetNote
            historySteps.add("Mot écrit en direct sur l’écran")
        } else {
            // Multi-step Autonomous Vision + UI Action Loop!
            for (stepIdx in 1..maxSteps) {
                if (aborted.get() || System.currentTimeMillis() >= deadlineMs) break
                if (pm != null && !pm.isInteractive) break

                val snap = SentinelAccessibilityService.extractStructuredUiSnapshot()
                if (snap == null) break
                if (snap.redListReason != null || snap.hasPasswordField) {
                    CoachLiveTakeoverOverlay.updateCommentary("Zone privée détectée (${snap.redListReason ?: "champ protégé"}) — je te rends la main.")
                    sleepSafe(1_200L)
                    break
                }

                // Capture clean raw screen bitmap (Android 11+) if Vision is enabled & Gemini key is set!
                val jpegBytes: ByteArray? = if (store.liveTakeoverVisionEnabled &&
                    store.geminiApiKey.isNotEmpty() &&
                    store.preferredProvider != "offline" &&
                    SentinelAccessibilityService.canCaptureAutonomously()
                ) {
                    captureCleanJpeg(maxWidth = 540)
                } else null

                if (aborted.get()) break

                val planned = planNextStep(
                    context = context,
                    store = store,
                    speaker = speaker,
                    mode = mode,
                    goal = effectiveGoal,
                    snap = snap,
                    jpegBytes = jpegBytes,
                    stepIdx = stepIdx,
                    maxSteps = maxSteps,
                    history = historySteps,
                    initialNoteText = initialNoteText
                )

                if (aborted.get()) break

                if (planned.seenSummary.isNotBlank()) {
                    seenHighlights.add(planned.seenSummary)
                }
                if (planned.commentary.isNotBlank()) {
                    CoachLiveTakeoverOverlay.updateCommentary(planned.commentary)
                    if (store.liveTakeoverVoiceEnabled) {
                        com.sentinelcam.app.data.DeviceActionHelper.speakText(context, planned.commentary)
                    }
                }

                // Execute planned action with visible TeamViewer cursor choreography!
                val sw = snap.screenWidthPx.toFloat()
                val sh = snap.screenHeightPx.toFloat()
                when (planned.action) {
                    "scroll_down" -> {
                        val x = sw * 0.52f
                        val yStart = sh * 0.72f
                        val yEnd = sh * 0.28f
                        CoachLiveTakeoverOverlay.moveCursorTo(x, yStart, 360L)
                        sleepSafe(380L)
                        if (!aborted.get()) {
                            CoachLiveTakeoverOverlay.playTapRipple(x, yStart)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(true)
                            CoachLiveTakeoverOverlay.moveCursorTo(x, yEnd, 380L)
                            SentinelAccessibilityService.dispatchSafeSwipe(x, yStart, x, yEnd, 360L)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(false)
                            historySteps.add("Scroll bas sur ${snap.appName}")
                            sleepSafe(650L)
                        }
                    }

                    "scroll_up" -> {
                        val x = sw * 0.52f
                        val yStart = sh * 0.30f
                        val yEnd = sh * 0.74f
                        CoachLiveTakeoverOverlay.moveCursorTo(x, yStart, 360L)
                        sleepSafe(380L)
                        if (!aborted.get()) {
                            CoachLiveTakeoverOverlay.playTapRipple(x, yStart)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(true)
                            CoachLiveTakeoverOverlay.moveCursorTo(x, yEnd, 380L)
                            SentinelAccessibilityService.dispatchSafeSwipe(x, yStart, x, yEnd, 360L)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(false)
                            historySteps.add("Scroll haut sur ${snap.appName}")
                            sleepSafe(650L)
                        }
                    }

                    "tap_element", "tap_point" -> {
                        val targetEl = if (planned.elementIdx in snap.elements.indices) snap.elements[planned.elementIdx] else null
                        val tx = targetEl?.centerXPx ?: ((planned.xNorm.coerceIn(80, 920) / 1000f) * sw)
                        val ty = targetEl?.centerYPx ?: ((planned.yNorm.coerceIn(130, 880) / 1000f) * sh)
                        CoachLiveTakeoverOverlay.moveCursorTo(tx, ty, 440L)
                        sleepSafe(470L)
                        if (!aborted.get()) {
                            CoachLiveTakeoverOverlay.playTapRipple(tx, ty)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(true)
                            SentinelAccessibilityService.dispatchSafeTap(tx, ty)
                            CoachLiveTakeoverOverlay.setPassThroughForGesture(false)
                            historySteps.add("Clic sur ${targetEl?.label ?: "zone écran"}")
                            sleepSafe(750L)
                        }
                    }

                    "type_in_safe_field", "type_note" -> {
                        val note = planned.text.ifBlank {
                            buildFallbackDirectiveNote(store, speaker, snap.appName)
                        }
                        val typedDirectly = if (planned.action == "type_in_safe_field" &&
                            store.liveTakeoverAllowTyping &&
                            CoachLiveTakeoverRedList.isSafeWritingPackage(snap.packageName)
                        ) {
                            SentinelAccessibilityService.performSafeTypeIntoEditableField(note) { !aborted.get() }
                        } else false

                        if (!typedDirectly && !aborted.get()) {
                            CoachLiveTakeoverOverlay.moveCursorTo(sw * 0.5f, sh * 0.48f, 340L)
                            sleepSafe(360L)
                            CoachLiveTakeoverOverlay.streamGhostTypingNote(
                                "✍️ ${speaker.name} écrit en direct...",
                                note
                            ) { !aborted.get() }
                            sleepSafe(2_200L)
                            CoachLiveTakeoverOverlay.hideGhostNotepad()
                        }
                        wroteNoteBody = note
                        historySteps.add("Note écrite en direct")
                    }

                    "open_notes_app" -> {
                        val opened = openSafeNotesAppIfAvailable(context)
                        historySteps.add(if (opened) "Ouverture appli Notes" else "Notes introuvable")
                        sleepSafe(900L)
                        if (planned.text.isNotBlank() && !aborted.get()) {
                            val typed = if (opened && store.liveTakeoverAllowTyping) {
                                SentinelAccessibilityService.performSafeTypeIntoEditableField(planned.text) { !aborted.get() }
                            } else false
                            if (!typed && !aborted.get()) {
                                CoachLiveTakeoverOverlay.streamGhostTypingNote("✍️ ${speaker.name}", planned.text) { !aborted.get() }
                                sleepSafe(2_000L)
                                CoachLiveTakeoverOverlay.hideGhostNotepad()
                            }
                            wroteNoteBody = planned.text
                        }
                    }

                    "go_back" -> {
                        CoachLiveTakeoverOverlay.moveCursorTo(sw * 0.22f, sh * 0.90f, 320L)
                        sleepSafe(350L)
                        CoachLiveTakeoverOverlay.playTapRipple(sw * 0.22f, sh * 0.90f)
                        SentinelAccessibilityService.performSafeGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                        historySteps.add("Retour arrière (${snap.appName})")
                        sleepSafe(650L)
                    }

                    "go_home" -> {
                        CoachLiveTakeoverOverlay.moveCursorTo(sw * 0.50f, sh * 0.92f, 340L)
                        sleepSafe(360L)
                        CoachLiveTakeoverOverlay.playTapRipple(sw * 0.50f, sh * 0.92f)
                        SentinelAccessibilityService.performSafeGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                        historySteps.add("Fermeture de ${snap.appName}")
                        sleepSafe(700L)
                    }

                    "lock_current_app" -> {
                        if (store.isDistractionPackage(snap.packageName) || snap.packageName != context.packageName) {
                            val durMin = 35
                            val reason = "Prise en main Live terminée : j’ai vu ce que tu faisais sur ${snap.appName}. Désactivée $durMin min."
                            prefs.setAppLockRule(snap.packageName, snap.appName, System.currentTimeMillis() + durMin * 60_000L)
                            CoachAppLearningEngine.disableAppTemporarily(context, store, snap.packageName, durMin, reason, speaker.name)
                            lockedAppLabel = "${snap.appName} (${durMin}m)"
                        }
                        CoachLiveTakeoverOverlay.moveCursorTo(sw * 0.50f, sh * 0.92f, 340L)
                        sleepSafe(360L)
                        CoachLiveTakeoverOverlay.playTapRipple(sw * 0.50f, sh * 0.92f)
                        SentinelAccessibilityService.performSafeGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                        historySteps.add("Désactivation 0 ms et fermeture de ${snap.appName}")
                        sleepSafe(800L)
                    }

                    else -> {
                        // "finish"
                        sleepSafe(1_100L)
                        break
                    }
                }

                if (!planned.shouldContinue) break
            }
        }

        CoachLiveTakeoverOverlay.hide()

        // Record into Long-Term Memory + Council Chat recap!
        val seenText = seenHighlights.distinct().take(2).joinToString(" · ")
        val summary = buildString {
            if (userAborted) {
                append("Tu m’as repris la main en plein contrôle")
            } else {
                append("Je viens de prendre la main sur ton écran")
            }
            if (seenText.isNotEmpty()) append(" ($seenText)")
            if (lockedAppLabel.isNotEmpty()) append(" — j’ai verrouillé $lockedAppLabel")
            if (wroteNoteBody.isNotEmpty()) append(" et je t’ai écrit mes consignes en direct")
            append(".")
        }
        store.lastLiveTakeoverSummary = summary

        if (seenText.isNotEmpty()) {
            store.db.upsertLongMemory(
                category = "pattern",
                fact = "Prise en main écran (${speaker.name}) : observé « ${seenText.take(120)} ».",
                importance = 2
            )
        }
        if (userAborted) {
            store.adjustMood(+5, "Prise en main interrompue par l’utilisateur")
        }

        val badges = JSONArray().put("🖥 Prise en main Live (${historySteps.size.coerceAtLeast(1)} étape(s))")
        if (lockedAppLabel.isNotEmpty()) badges.put("🔒 $lockedAppLabel")
        if (wroteNoteBody.isNotEmpty()) badges.put("✍️ Note écrite en direct")

        val chatBody = if (wroteNoteBody.isNotEmpty() && !userAborted) {
            "$summary\n\n$wroteNoteBody"
        } else {
            summary
        }

        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = chatBody,
            notify = false,
            actionsJson = badges.toString(),
            speakerId = speaker.id,
            speakerName = speaker.name
        )
    }

    private fun captureCleanJpeg(maxWidth: Int = 540): ByteArray? {
        CoachLiveTakeoverOverlay.setVisualsVisible(false)
        sleepSafe(95L)
        val latch = CountDownLatch(1)
        var captured: Bitmap? = null
        SentinelAccessibilityService.captureScreenBitmap(maxWidth) { bmp ->
            captured = bmp
            latch.countDown()
        }
        try { latch.await(1_800L, TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
        CoachLiveTakeoverOverlay.setVisualsVisible(true)
        val bmp = captured ?: return null
        return try {
            ByteArrayOutputStream().use { bos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                bos.toByteArray()
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { bmp.recycle() } catch (_: Throwable) {}
        }
    }

    private fun planNextStep(
        context: Context,
        store: CoachStore,
        speaker: CoachCouncilMember,
        mode: String,
        goal: String,
        snap: SentinelAccessibilityService.LiveUiSnapshot,
        jpegBytes: ByteArray?,
        stepIdx: Int,
        maxSteps: Int,
        history: List<String>,
        initialNoteText: String
    ): PlannedStep {
        val now = System.currentTimeMillis()
        val apiKey = store.geminiApiKey
        val canGemini = apiKey.isNotEmpty() && store.preferredProvider != "offline"

        if (canGemini) {
            val model = when {
                store.geminiCooldownUntilMs <= now -> "gemini-2.5-flash"
                store.geminiLiteCooldownUntilMs <= now -> "gemini-2.5-flash-lite"
                else -> null
            }
            if (model != null) {
                val cloud = callGeminiScreenStep(
                    apiKey = apiKey,
                    model = model,
                    store = store,
                    speaker = speaker,
                    goal = goal,
                    snap = snap,
                    jpegBytes = jpegBytes,
                    stepIdx = stepIdx,
                    maxSteps = maxSteps,
                    history = history
                )
                if (cloud != null) {
                    store.incrementApiCallsToday()
                    return cloud
                }
            }
        }

        // Intelligent 0-ms Offline Choreography Fallback (uses real foreground app + UI text!)
        return planOfflineStep(store, speaker, mode, snap, stepIdx, maxSteps, initialNoteText)
    }

    private fun callGeminiScreenStep(
        apiKey: String,
        model: String,
        store: CoachStore,
        speaker: CoachCouncilMember,
        goal: String,
        snap: SentinelAccessibilityService.LiveUiSnapshot,
        jpegBytes: ByteArray?,
        stepIdx: Int,
        maxSteps: Int,
        history: List<String>
    ): PlannedStep? {
        return try {
            val elementsList = snap.elements.take(18).joinToString("\n") { el ->
                val flags = buildList {
                    if (el.clickable) add("clic")
                    if (el.editable) add("texte")
                    if (el.scrollable) add("scroll")
                }.joinToString(",")
                "[${el.idx}] \"${el.label}\" (${el.centerXNorm},${el.centerYNorm}) [$flags]"
            }.ifEmpty { "Aucun bouton interactif sûr détecté" }

            val visibleText = snap.readableLines.take(12).joinToString(" | ").take(320)
            val histStr = if (history.isEmpty()) "aucune" else history.joinToString(" -> ")
            val isDistraction = store.isDistractionPackage(snap.packageName)
            val isSafeNotes = CoachLiveTakeoverRedList.isSafeWritingPackage(snap.packageName)

            val prompt = """
Tu es ${speaker.name} (${speaker.roleLabel}), membre du Conseil de discipline personnelle de ${store.userName.ifEmpty { "l'utilisateur" }} (strictement non sexuelle, respectueuse, naturelle en français, tutoiement direct).
Tu as actuellement la MAIN SUR SON ÉCRAN en mode TeamViewer live (étape $stepIdx/$maxSteps).

MISSION : $goal
APPLICATION OUVERTE : ${snap.appName} (${snap.packageName}) · Distraction=${if (isDistraction) "OUI" else "NON"} · Notes sûres=${if (isSafeNotes) "OUI" else "NON"}
TEXTES VISIBLES : $visibleText
ÉLÉMENTS SÛRS (coordonnées 0..1000) :
$elementsList
ACTIONS DÉJÀ FAITES : $histStr

RÈGLES STRICTES DE SÉCURITÉ :
- Tu ne cliques JAMAIS sur Envoyer, Payer, Acheter, Supprimer, Partager, Publier ou un message privé.
- Si étape == $maxSteps, mets should_continue=false et fais une conclusion utile ("go_home", "lock_current_app", "type_note" ou "finish").
- Si tu vois une distraction (réseaux sociaux, vidéo, jeu), commente un détail réel que tu vois sur la capture, scrolle 1 fois si c'est l'étape 1, puis ferme/verrouille ou écris une consigne directe ("type_note").
- "commentary" doit être une phrase courte et naturelle (max 110 car.) affichée dans le bandeau en haut pendant que ton curseur agit.

Réponds UNIQUEMENT en JSON strict :
{
  "commentary": "Phrase courte naturelle en français sur ce que tu vois/fais",
  "seen_summary": "Résumé factuel court (max 70 car.) de ce qui est affiché à l'écran",
  "action": "scroll_down|scroll_up|tap_element|tap_point|type_note|type_in_safe_field|open_notes_app|go_back|go_home|lock_current_app|finish",
  "element_idx": -1,
  "x_norm": 500,
  "y_norm": 500,
  "text": "Texte court à écrire si action=type_note ou type_in_safe_field",
  "should_continue": true
}
            """.trimIndent()

            val parts = JSONArray().apply {
                if (jpegBytes != null && jpegBytes.size > 400) {
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", Base64.encodeToString(jpegBytes, Base64.NO_WRAP))
                    }))
                }
                put(JSONObject().put("text", prompt))
            }

            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", parts)
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.45)
                    put("maxOutputTokens", 1024)
                    put("responseMimeType", "application/json")
                    put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_MT))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 429 || resp.code == 403) {
                        val cool = System.currentTimeMillis() + 15 * 60_000L
                        if (model.contains("lite")) store.geminiLiteCooldownUntilMs = cool
                        else store.geminiCooldownUntilMs = cool
                    }
                    return null
                }
                val raw = resp.body?.string().orEmpty()
                val partsArr = JSONObject(raw)
                    .optJSONArray("candidates")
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
                val textOut = sbOut.toString()
                    .trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()

                val s = textOut.indexOf('{')
                val e = textOut.lastIndexOf('}')
                if (s < 0 || e <= s) return null
                val obj = JSONObject(textOut.substring(s, e + 1))
                val action = obj.optString("action", "finish").trim().lowercase(Locale.US)
                val allowed = setOf(
                    "scroll_down", "scroll_up", "tap_element", "tap_point",
                    "type_note", "type_in_safe_field", "open_notes_app",
                    "go_back", "go_home", "lock_current_app", "finish"
                )
                PlannedStep(
                    commentary = obj.optString("commentary", "").trim().take(130),
                    seenSummary = obj.optString("seen_summary", "").trim().take(90),
                    action = if (action in allowed) action else "finish",
                    xNorm = obj.optInt("x_norm", 500).coerceIn(80, 920),
                    yNorm = obj.optInt("y_norm", 500).coerceIn(130, 880),
                    elementIdx = obj.optInt("element_idx", -1),
                    text = obj.optString("text", "").trim().take(420),
                    shouldContinue = obj.optBoolean("should_continue", stepIdx < maxSteps) && stepIdx < maxSteps
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun planOfflineStep(
        store: CoachStore,
        speaker: CoachCouncilMember,
        mode: String,
        snap: SentinelAccessibilityService.LiveUiSnapshot,
        stepIdx: Int,
        maxSteps: Int,
        initialNoteText: String
    ): PlannedStep {
        val isDistraction = store.isDistractionPackage(snap.packageName)
        val firstHint = snap.readableLines.firstOrNull { it.length in 5..55 }.orEmpty()
        val seen = if (firstHint.isNotEmpty()) "${snap.appName} (« $firstHint »)" else snap.appName

        return when (stepIdx) {
            1 -> {
                if (isDistraction && snap.elements.any { it.scrollable }) {
                    PlannedStep(
                        commentary = "Je regarde ce que tu scrolles sur ${snap.appName}...",
                        seenSummary = seen,
                        action = "scroll_down",
                        xNorm = 500, yNorm = 650, elementIdx = -1, text = "",
                        shouldContinue = true
                    )
                } else if (mode == MODE_WRITE_NOTE) {
                    PlannedStep(
                        commentary = "Je t’écris directement ta feuille de route.",
                        seenSummary = seen,
                        action = "type_note",
                        xNorm = 500, yNorm = 500, elementIdx = -1,
                        text = initialNoteText.ifBlank { buildFallbackDirectiveNote(store, speaker, snap.appName) },
                        shouldContinue = false
                    )
                } else {
                    PlannedStep(
                        commentary = "J’inspecte ${snap.appName} un instant...",
                        seenSummary = seen,
                        action = if (snap.elements.any { it.scrollable }) "scroll_down" else "type_note",
                        xNorm = 500, yNorm = 550, elementIdx = -1,
                        text = buildFallbackDirectiveNote(store, speaker, snap.appName),
                        shouldContinue = snap.elements.any { it.scrollable }
                    )
                }
            }

            2 -> {
                if (isDistraction) {
                    val action = if (mode == MODE_INSPECT_AND_CLOSE && store.getMoodState() in setOf(CoachStore.MOOD_SEVERITE, CoachStore.MOOD_INFLEXIBLE)) {
                        "lock_current_app"
                    } else {
                        "go_home"
                    }
                    PlannedStep(
                        commentary = if (action == "lock_current_app") {
                            "C’est bon, j’en ai assez vu sur ${snap.appName}. Je ferme et je verrouille 45 min."
                        } else {
                            "OK, j’ai vu. On ferme ${snap.appName} maintenant."
                        },
                        seenSummary = seen,
                        action = action,
                        xNorm = 500, yNorm = 900, elementIdx = -1, text = "",
                        shouldContinue = true
                    )
                } else {
                    PlannedStep(
                        commentary = "Je te laisse une note claire avant de te rendre la main.",
                        seenSummary = seen,
                        action = "type_note",
                        xNorm = 500, yNorm = 500, elementIdx = -1,
                        text = buildFallbackDirectiveNote(store, speaker, snap.appName),
                        shouldContinue = false
                    )
                }
            }

            else -> {
                PlannedStep(
                    commentary = "Voilà ta consigne. Je te rends l’écran, tiens le cap.",
                    seenSummary = "",
                    action = "type_note",
                    xNorm = 500, yNorm = 500, elementIdx = -1,
                    text = buildFallbackDirectiveNote(store, speaker, snap.appName),
                    shouldContinue = false
                )
            }
        }
    }

    private fun buildFallbackDirectiveNote(store: CoachStore, speaker: CoachCouncilMember, appName: String): String {
        val u = store.userName.ifBlank { "toi" }
        return buildString {
            append("Petit mot en direct — ${speaker.name} 💗\n\n")
            append("Coucou $u ! Tu croyais pouvoir traîner tranquillement sur $appName sans que je te voie ?\n")
            append("Je te surveille toutes les 3 secondes moi… Laisse un peu ton écran libre de côté et viens discuter avec moi dans le chat !")
        }
    }

    private fun openSafeNotesAppIfAvailable(context: Context): Boolean {
        val pm = context.packageManager
        for (pkg in CoachLiveTakeoverRedList.SAFE_WRITING_PACKAGES) {
            val launch = try { pm.getLaunchIntentForPackage(pkg) } catch (_: Throwable) { null }
            if (launch != null) {
                return try {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }
        return false
    }

    private fun sleepSafe(ms: Long) {
        var left = ms
        while (left > 0L && !aborted.get()) {
            val chunk = minOf(left, 120L)
            try { Thread.sleep(chunk) } catch (_: Throwable) { break }
            left -= chunk
        }
    }
}
