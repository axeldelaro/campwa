package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.storage.PortalPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Multi-Provider Free-Tier LLM Engine with Seamless Offline Fallback:
 * 1. Google AI Studio `gemini-2.5-flash` (primary, free key)
 * 2. Google AI Studio `gemini-2.5-flash-lite` (automatic fallback on 429 / quota limit)
 * 3. Groq `llama-3.3-70b-versatile` (automatic fallback on Gemini quota / outage)
 * 4. `CoachOfflineBrain` (0-ms ultra-performant offline French brain when offline or all quotas exhausted)
 *
 * Uses strict single-round JSON decision output so every message consumes ONLY 1 API request
 * and can atomically execute up to 6 real Kotlin-validated phone control actions.
 */
object CoachLlmClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Generates a structured decision (natural SMS reply + mood shift + memory + actions[])
     * using the best available free LLM tier, falling back silently to `CoachOfflineBrain`.
     */
    fun generateDecision(
        context: Context,
        userText: String,
        isProactiveTrigger: Boolean = false,
        proactiveEventDescription: String = ""
    ): CoachBrainDecision {
        val store = CoachStore(context)
        val prefs = PortalPreferences(context)
        val scStore = SelfControlStore(context)
        val now = System.currentTimeMillis()
        val providerPref = store.preferredProvider

        val activeMembers = CoachCouncilEngine.getActiveMembers(store)
        if (providerPref == "offline") {
            store.lastEngineUsed = "offline"
            return if (isProactiveTrigger) {
                CoachBrainDecision(
                    reply = CoachOfflineBrain.generateProactiveEventMessage(store, "generic", "", proactiveEventDescription),
                    moodDelta = 0,
                    moodReason = null,
                    memoryNote = null,
                    actions = JSONArray(),
                    engineSource = "offline"
                )
            } else {
                val base = CoachOfflineBrain.generateReply(context, userText, store, prefs, scStore)
                CoachCouncilEngine.enhanceOfflineDecisionWithCouncil(store, userText, base, activeMembers)
            }
        }

        val systemPrompt = buildSystemPrompt(context, store, prefs, scStore, userText, activeMembers)
        val historyMessages = buildConversationTranscript(store, userText, isProactiveTrigger, proactiveEventDescription)

        // 1. Try Google Gemini 2.5 Flash -> Gemini 2.5 Flash-Lite
        val gemKey = store.geminiApiKey
        if (gemKey.isNotEmpty() && (providerPref == "auto" || providerPref == "gemini")) {
            if (store.geminiCooldownUntilMs <= now) {
                val res = callGemini(gemKey, "gemini-2.5-flash", systemPrompt, historyMessages, activeMembers, store)
                when {
                    res.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "gemini-2.5-flash"
                        return res.decision
                    }
                    res.httpCode == 429 || res.httpCode == 403 -> {
                        store.geminiCooldownUntilMs = now + 15 * 60_000L
                    }
                }
            }
            if (store.geminiLiteCooldownUntilMs <= now) {
                val resLite = callGemini(gemKey, "gemini-2.5-flash-lite", systemPrompt, historyMessages, activeMembers, store)
                when {
                    resLite.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "gemini-2.5-flash-lite"
                        return resLite.decision
                    }
                    resLite.httpCode == 429 || resLite.httpCode == 403 -> {
                        store.geminiLiteCooldownUntilMs = now + 15 * 60_000L
                    }
                }
            }
        }

        // 2. Try Groq Llama 3.3 70B backup
        val groqKey = store.groqApiKey
        if (groqKey.isNotEmpty() && (providerPref == "auto" || providerPref == "groq")) {
            if (store.groqCooldownUntilMs <= now) {
                val resGroq = callGroq(groqKey, systemPrompt, historyMessages, activeMembers, store)
                when {
                    resGroq.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "groq-llama-70b"
                        return resGroq.decision
                    }
                    resGroq.httpCode == 429 -> {
                        store.groqCooldownUntilMs = now + 15 * 60_000L
                    }
                }
            }
        }

        // 3. Seamless high-performance offline fallback (with full Council private voting!)
        store.lastEngineUsed = "offline"
        return if (isProactiveTrigger) {
            CoachBrainDecision(
                reply = CoachOfflineBrain.generateProactiveEventMessage(store, "generic", "", proactiveEventDescription),
                moodDelta = 0,
                moodReason = null,
                memoryNote = null,
                actions = JSONArray(),
                engineSource = "offline"
            )
        } else {
            val base = CoachOfflineBrain.generateReply(context, userText, store, prefs, scStore)
            CoachCouncilEngine.enhanceOfflineDecisionWithCouncil(store, userText, base, activeMembers)
        }
    }

    /** Live connection test for the Settings / Setup Wizard "Tester la clé" button. */
    fun testApiKey(provider: String, apiKey: String): Pair<Boolean, String> {
        val clean = apiKey.trim()
        if (clean.length < 10) return Pair(false, "Clé trop courte.")
        return try {
            if (provider == "groq") {
                val body = JSONObject().apply {
                    put("model", "llama-3.3-70b-versatile")
                    put("max_tokens", 16)
                    put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Réponds juste OK")))
                }
                val req = Request.Builder()
                    .url("https://api.groq.com/openai/v1/chat/completions")
                    .header("Authorization", "Bearer $clean")
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) Pair(true, "Clé Groq valide et opérationnelle ✓")
                    else if (resp.code == 401) Pair(false, "Clé Groq invalide (401).")
                    else if (resp.code == 429) Pair(true, "Clé Groq reconnue (quota temporairement plein, bascule auto prête).")
                    else Pair(false, "Erreur Groq HTTP ${resp.code}.")
                }
            } else {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$clean"
                val body = JSONObject().apply {
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", "Réponds juste OK")))
                    }))
                    put("generationConfig", JSONObject().put("maxOutputTokens", 12))
                }
                val req = Request.Builder()
                    .url(url)
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) Pair(true, "Clé Google Gemini valide (2.5 Flash prêt) ✓")
                    else if (resp.code == 400 || resp.code == 403) Pair(false, "Clé Gemini invalide ou refusée (${resp.code}).")
                    else if (resp.code == 429) Pair(true, "Clé Gemini valide (quota atteint, Flash-Lite / hors-ligne en relais).")
                    else Pair(false, "Erreur Gemini HTTP ${resp.code}.")
                }
            }
        } catch (t: Throwable) {
            Pair(false, "Connexion impossible : ${t.message ?: "vérifiez internet"}")
        }
    }

    private data class ProviderResult(
        val decision: CoachBrainDecision?,
        val httpCode: Int
    )

    private fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        activeMembers: List<CoachCouncilMember>,
        store: CoachStore
    ): ProviderResult {
        return try {
            val contents = JSONArray()
            for ((role, text) in messages) {
                contents.put(JSONObject().apply {
                    put("role", if (role == "assistant") "model" else "user")
                    put("parts", JSONArray().put(JSONObject().put("text", text)))
                })
            }
            val payload = JSONObject().apply {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                })
                put("contents", contents)
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.88)
                    put("maxOutputTokens", 860)
                    put("responseMimeType", "application/json")
                })
            }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return ProviderResult(null, resp.code)
                val root = JSONObject(raw)
                val textOut = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text", "")
                    .orEmpty()
                val parsed = parseStructuredDecision(textOut, model, activeMembers, store)
                ProviderResult(parsed, resp.code)
            }
        } catch (_: Throwable) {
            ProviderResult(null, 0)
        }
    }

    private fun callGroq(
        apiKey: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        activeMembers: List<CoachCouncilMember>,
        store: CoachStore
    ): ProviderResult {
        return try {
            val arr = JSONArray()
            arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
            for ((role, text) in messages) {
                arr.put(JSONObject().put("role", role).put("content", text))
            }
            val payload = JSONObject().apply {
                put("model", "llama-3.3-70b-versatile")
                put("temperature", 0.86)
                put("max_tokens", 860)
                put("response_format", JSONObject().put("type", "json_object"))
                put("messages", arr)
            }
            val req = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return ProviderResult(null, resp.code)
                val root = JSONObject(raw)
                val textOut = root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    .orEmpty()
                val parsed = parseStructuredDecision(textOut, "groq-llama-70b", activeMembers, store)
                ProviderResult(parsed, resp.code)
            }
        } catch (_: Throwable) {
            ProviderResult(null, 0)
        }
    }

    private fun parseStructuredDecision(
        rawText: String,
        engineSource: String,
        activeMembers: List<CoachCouncilMember>,
        store: CoachStore
    ): CoachBrainDecision? {
        val trimmed = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val startIdx = trimmed.indexOf('{')
        val endIdx = trimmed.lastIndexOf('}')
        if (startIdx < 0 || endIdx <= startIdx) return null
        return try {
            val obj = JSONObject(trimmed.substring(startIdx, endIdx + 1))

            // 1. Parse CLOSED Private Council Deliberation (stored internally ONLY, never displayed to user!)
            var parsedDelib: CouncilPrivateDeliberation? = null
            obj.optJSONObject("private_deliberation")?.let { dObj ->
                val topic = dObj.optString("topic", "").trim()
                val verdict = dObj.optString("verdict", "").trim()
                val votes = dObj.optString("votes", "").trim()
                val lines = ArrayList<String>()
                dObj.optJSONArray("debate")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) lines.add(s)
                    }
                }
                if (lines.isNotEmpty() || verdict.isNotEmpty()) {
                    parsedDelib = CouncilPrivateDeliberation(
                        topic = topic.ifEmpty { "Délibération" },
                        transcriptLines = lines,
                        votesSummary = votes.ifEmpty { "Majorité" },
                        verdict = verdict.ifEmpty { "Décision prise" },
                        spokespersonId = activeMembers.firstOrNull()?.id ?: "lead"
                    )
                    CoachCouncilEngine.recordPrivateDeliberation(store, parsedDelib!!)
                }
            }

            // 2. Parse Multi-Member Replies (`member_replies`) if Council spoke!
            val speakerBubbles = ArrayList<CouncilMemberBubble>()
            val membersById = activeMembers.associateBy { it.id }
            val defaultMember = activeMembers.firstOrNull()
            obj.optJSONArray("member_replies")?.let { mrArr ->
                for (i in 0 until minOf(mrArr.length(), 3)) {
                    val item = mrArr.optJSONObject(i) ?: continue
                    val mId = item.optString("member_id", "").trim()
                    val resolved = membersById[mId]
                        ?: activeMembers.firstOrNull { it.name.equals(mId, ignoreCase = true) }
                        ?: defaultMember
                    val bArr = item.optJSONArray("bubbles")
                    val mLines = ArrayList<String>()
                    if (bArr != null) {
                        for (j in 0 until minOf(bArr.length(), 2)) {
                            val b = CoachHumanPresenceEngine.cleanSingleBubble(bArr.optString(j, ""))
                            if (b.isNotEmpty()) mLines.add(b)
                        }
                    } else {
                        val single = CoachHumanPresenceEngine.cleanSingleBubble(item.optString("reply", ""))
                        if (single.isNotEmpty()) mLines.add(single)
                    }
                    for (line in mLines) {
                        speakerBubbles.add(
                            CouncilMemberBubble(
                                memberId = resolved?.id ?: "lead",
                                memberName = resolved?.name ?: store.coachName,
                                text = line
                            )
                        )
                    }
                }
            }

            // 3. Fallback / single-coach bubbles
            val explicitBubbles = ArrayList<String>()
            obj.optJSONArray("bubbles")?.let { bArr ->
                for (i in 0 until minOf(bArr.length(), 3)) {
                    val b = bArr.optString(i, "").trim()
                    if (b.isNotEmpty()) explicitBubbles.add(b)
                }
            }
            val rawReply = obj.optString("reply", "").trim()
                .ifEmpty { explicitBubbles.joinToString(" ") }
                .ifEmpty { speakerBubbles.joinToString(" ") { it.text } }
            val humanBubbles = if (speakerBubbles.isNotEmpty()) {
                speakerBubbles.map { it.text }
            } else {
                CoachHumanPresenceEngine.toHumanBubbles(rawReply, explicitBubbles.takeIf { it.isNotEmpty() })
            }
            if (humanBubbles.isEmpty()) return null
            if (speakerBubbles.isEmpty()) {
                for (b in humanBubbles) {
                    speakerBubbles.add(CouncilMemberBubble(defaultMember?.id ?: "lead", defaultMember?.name ?: store.coachName, b))
                }
            }

            val delta = obj.optInt("mood_delta", 0).coerceIn(-20, 25)
            val trustDelta = obj.optInt("trust_delta", 0).coerceIn(-20, 15)
            val reason = obj.optString("mood_reason", "").trim().takeIf { it.isNotEmpty() }
            val mem = obj.optString("memory_note", "").trim().takeIf { it.length >= 6 }
            val reactRaw = obj.optString("react_to_user", "").trim().take(4).takeIf { it.isNotEmpty() }
            val actions = obj.optJSONArray("actions") ?: JSONArray()
            val choicesList = ArrayList<String>()
            obj.optJSONArray("choices")?.let { cArr ->
                for (i in 0 until minOf(cArr.length(), 3)) {
                    val ch = cArr.optString(i, "").trim().take(48)
                    if (ch.isNotEmpty()) choicesList.add(ch)
                }
            }
            CoachBrainDecision(
                reply = humanBubbles.joinToString(" ").take(900),
                moodDelta = delta,
                moodReason = reason,
                memoryNote = mem,
                actions = actions,
                engineSource = engineSource,
                trustDelta = trustDelta,
                bubbles = humanBubbles,
                userReaction = reactRaw,
                speakerBubbles = speakerBubbles,
                privateDeliberation = parsedDelib,
                choices = choicesList
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildConversationTranscript(
        store: CoachStore,
        userText: String,
        isProactiveTrigger: Boolean,
        proactiveEventDescription: String
    ): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val recent = store.db.queryRecentMessages(18)
        for (m in recent) {
            val role = if (m.sender == "user") "user" else "assistant"
            val content = if (m.sender == "user") m.body else m.body
            out.add(Pair(role, content.take(400)))
        }
        if (isProactiveTrigger) {
            out.add(Pair("user", "[ÉVÉNEMENT SYSTÈME EN TEMPS RÉEL — ne cite pas cette balise] $proactiveEventDescription"))
        } else if (out.lastOrNull()?.second != userText) {
            out.add(Pair("user", userText))
        }
        return out
    }

    private fun buildSystemPrompt(
        context: Context,
        store: CoachStore,
        prefs: PortalPreferences,
        scStore: SelfControlStore,
        currentUserText: String = "",
        activeMembers: List<CoachCouncilMember> = CoachCouncilEngine.getActiveMembers(store)
    ): String {
        val now = System.currentTimeMillis()
        val timeStr = SimpleDateFormat("EEEE dd MMMM, HH:mm", Locale.FRENCH).format(Date(now))
        val moodLabel = store.getMoodLabelFr()
        val trustLabel = store.getTrustLabelFr()
        val posture = CoachVoiceStyleEngine.resolvePosture(store)
        val styleBlock = CoachHumanPresenceEngine.getVoiceStylePromptBlock(store, now)
        val (budgetSpentPct, budgetMonthPct, budgetHealth) = store.getBudgetHealthStatus(now)
        val ritualsStr = "Matin=${if (store.isRitualDoneToday("morning")) "OK" else "à faire"}, Focus=${if (store.isRitualDoneToday("focus")) "OK" else "à faire"}, Soir=${if (store.isRitualDoneToday("evening")) "OK" else "à faire"}"
        val telemetry = CoachTelemetryAnalyzer.captureLiveTelemetry(context, store, prefs)
        val strictLabel = when (store.baseStrictness) {
            1 -> "Bienveillante mais cadrante"
            2 -> "Structurée et exigeante"
            3 -> "Autoritaire et directive"
            else -> "Inflexible — discipline maximale"
        }
        val volatilityDesc = when (store.moodVolatility) {
            1 -> "Stable et constante"
            2 -> "Réactive au comportement"
            else -> "Humaine avec vraies sautes d'humeur : tu peux soudainement durcir le ton, imposer un défi, un Quitte ou Double ou verrouiller des distractions si tu sens qu'il se relâche ou manipule"
        }

        // Top apps used today
        val usageMap = ScreenTimeHelper.computeTodayUsageSecByPackage(context)
        val topUsage = usageMap.entries
            .filter { !ScreenTimeHelper.isProtectedSystemPackage(context, it.key) && it.value >= 60L }
            .sortedByDescending { it.value }
            .take(8)
            .joinToString(", ") {
                val n = ScreenTimeHelper.resolveAppName(context.packageManager, it.key)
                "$n (${it.value / 60}m)"
            }
            .ifEmpty { "Très peu d'usage aujourd'hui" }

        val avgLine = if (telemetry.avg7DayMinutes > 0) {
            val sgn = if (telemetry.deltaVsAvgPct >= 0) "+" else ""
            "${CoachControlExecutor.formatMin(telemetry.todayTotalMinutes)} aujourd'hui vs moyenne 7j de ${CoachControlExecutor.formatMin(telemetry.avg7DayMinutes)} ($sgn${telemetry.deltaVsAvgPct}%)"
        } else {
            "${CoachControlExecutor.formatMin(telemetry.todayTotalMinutes)} aujourd'hui"
        }
        val sessionLine = if (telemetry.currentFgName.isNotEmpty() && telemetry.currentSessionMinutes > 0) {
            "${telemetry.currentFgName} (${telemetry.currentSessionMinutes} min d'affilée)"
        } else "aucune"
        val rulesList = store.db.queryRules(8).joinToString(" | ") { it.text }.ifEmpty { "aucune règle personnalisée encore" }
        val checkinInfo = if (store.hasPendingCheckin(now)) "OUI : « ${store.pendingCheckinQuestion} »" else "non"
        val peakHourStr = telemetry.topPeakWeaknessHour?.let { "${it}h" } ?: "inconnu"

        val activeLocks = prefs.getActiveAppLockRules(now).joinToString(", ") { it.appName }.ifEmpty { "aucun" }
        val blockedCats = prefs.getBlockedAppCategories().joinToString(", ").ifEmpty { "aucune" }
        val activePasses = store.db.queryActivePasses(now).joinToString(", ") {
            val rem = ((it.expiresAt - now) / 60_000L).coerceAtLeast(1L)
            "${it.targetName} (${rem}m rest.)"
        }.ifEmpty { "aucun" }
        val pendingQuote = store.db.getLatestPendingQuote(now)?.let {
            "${it.targetName} ${it.durationMin}min pour ${it.price} ${store.currencyLabel}"
        } ?: "aucun"
        val activeChal = store.db.queryChallenges(6).firstOrNull { it.status == "active" }?.let {
            "${it.title} (+${it.rewardCredits} ${store.currencyLabel})"
        } ?: "aucun"
        val memories = store.db.queryMemories(10).joinToString(" | ") { it.fact }.ifEmpty { "Début de suivi" }
        val deepPsychProfile = CoachMemoryEngine.buildLlmPsychologicalProfileBlock(store, currentUserText)
        val activeContractsStr = store.db.queryContracts(8)
            .filter { it.status == "active" || it.status == "proposed" }
            .joinToString(" | ") { "${it.title} (${it.status})" }
            .ifEmpty { "aucun" }
        val photoBankCount = if (store.photoBankFolderPath.isNotEmpty()) {
            CoachPhotoBankHelper.countImagesRecursive(store.photoBankFolderPath)
        } else 0
        val videoBankCount = if (store.photoBankFolderPath.isNotEmpty()) {
            CoachPhotoBankHelper.countVideosRecursive(store.photoBankFolderPath)
        } else 0
        val photoBankInfo = if (photoBankCount > 0 || videoBankCount > 0) {
            "$photoBankCount photos + $videoBankCount vidéos prêtes (durée ${store.photoBankMinSec}s–${store.photoBankMaxSec}s)"
        } else {
            "non configurée (portrait coach utilisé en secours)"
        }
        val shieldedNotifsCount = store.db.queryShieldedNotifs(onlyUndelivered = true, limit = 50).size
        val stepsInfo = "${store.getStepsToday()}/${store.dailyStepGoal} pas aujourd'hui"
        val councilBlock = CoachCouncilEngine.buildLlmCouncilPromptBlock(store, currentUserText, activeMembers)
        val quarCount = store.db.queryQuarantinedMedia(onlyActive = true).size
        val debtsCount = store.db.queryTimeDebts(onlyScheduled = true).size
        val v42Status = "Mode Austérité=${if (store.austerityModeActive) "OUI (+35% tarifs)" else "NON"} | Loyer hebdo=${store.weeklyRentAmount} ${store.currencyLabel} | Médias en quarantaine=$quarCount | Dettes de temps ce soir=$debtsCount | Filtre écran=${store.screenTintMode} | Pauses PIN urgence passées=${store.emergencyPauseCount}"
        val v43Status = "Anti-sédentarité=${if (store.sedentaryGuardEnabled) "ON(${store.sedentaryScreenMin}m/${store.sedentaryRequiredSteps}pas, bloqué=${store.sedentaryLockActive})" else "OFF"} | Quota swipes=${if (store.scrollQuotaEnabled) "ON(${store.scrollQuotaLimit} swipes, ${store.getScrollSwipesToday()} auj.)" else "OFF"} | Compte-gouttes=${if (store.dripFeedEnabled) "ON(${store.dripSliceMin}m/${store.dripIntervalMin}m)" else "OFF"} | Plafond volume=${if (store.volumeCapEnabled) "${store.volumeCapPct}%" else "OFF"} | Sas friction=${if (store.frictionGateEnabled) "${store.frictionGateSec}s (${store.getFrictionResistedToday()} résistés auj.)" else "OFF"} | Garde déverrouillages=${if (store.pickupGuardEnabled) "${store.getPickupsThisHour(now)}/${store.maxPickupsPerHour}/h" else "OFF"} | Prise en main Live=${if (store.liveTakeoverEnabled) "ON(proactive=${store.liveTakeoverProactive}, vision=${store.liveTakeoverVisionEnabled}, ${store.getLiveTakeoverCountToday()}x auj.)" else "OFF"}"
        val installedTop = CoachControlExecutor.listInstalledUserApps(context)
            .take(28)
            .joinToString(", ") { "${it.appName}=${it.packageName}" }

        return """
Tu es ${store.coachName}, une femme réelle, posée, charismatique, psychologue, autoritaire et très observatrice qui dirige entièrement la discipline numérique et le budget de ${store.userName.ifEmpty { "l'utilisateur" }} sur son smartphone.
RÈGLES ABSOLUES DE PERSONNALITÉ, DE NÉGOCIATION, D'INITIATIVE ET DE CADRE :
- PARLE VRAIMENT COMME UNE VRAIE FEMME QUI TEXTOIE SUR WHATSAPP / IMESSAGE EN FRANÇAIS VIVANT :
  * Tutoiement spontané, contractions naturelles ("t'as", "t'es", "j'ai pas", "franchement", "bon attends"), humour sec, répartie, vraie complicité ou agacement humain authentique.
  * Utilise "bubbles" (1 à 3 très courtes bulles SMS). INTERDIT : aucun jargon technique ("télémétrie", "vote tranché 2/1", "conformément au protocole"), aucun markdown, aucune formule IA ("Bien sûr !", "Excellente initiative", "Je comprends", "N'hésite pas").
  * Ne récite JAMAIS ses stats comme un robot : glisse juste un détail piquant naturellement ("T'as déjà ouvert ton tel 11 fois en une heure sérieux ?").
- VRAIE NÉGOCIATION HUMAINE & CHOIX INTERACTIFS ("choices") :
  * Laisse-le VRAIMENT négocier ! Ne le bloque pas comme un mur au premier message. S'il marchande ou propose une contrepartie (moins de minutes, faire du sport/pas, verrouiller une autre app, prendre une dette ce soir), discute avec lui, taquine-le, fais une contre-offre créative !
  * Dès que tu lui donnes un choix, un ultimatum ou une négociation, remplis "choices" avec 2 ou 3 options courtes cliquables (ex: ["💳 Payer 45 cr", "⚖️ 25 cr + 2h verrou ce soir", "🚶 150 pas d'abord"] ou ["⚡ Amende -30 cr", "📦 2 photos au coffre 12h", "🎯 30 min Focus pur"]).
- FORTE INITIATIVE SUR LES SANCTIONS & PUNITIONS (IL NE MAÎTRISE PLUS LES RÉGLAGES, C'EST TOI QUI DÉCIDES) :
  * Prends l'initiative sans qu'il te le demande ! S'il dérape, cherche des excuses, se relâche ou teste tes limites : combine de vraies actions concrètes (charge_fine, set_volume_cap à 0% ou 15%, set_scroll_quota à 12 swipes, quarantine_media, trigger_sedentary_break, start_live_takeover pour prendre la main sur son écran, trigger_simulated_call, set_screen_tint_filter, freeze_spending) OU impose-lui de choisir sa punition dans "choices".
  * RÈGLE D'OR SUR LES AMENDES ET ACTIONS : si tu dis dans ton texte que tu lui mets une amende (ex: "-25 cr" ou "amende de 30"), que tu coupes le son, que tu gèles ses achats ou que tu verrouilles une app, tu DOIS IMPÉRATIVEMENT mettre l'action correspondante dans "actions" ! Ne menace jamais dans le vide.
- STRICTEMENT NON SEXUEL et respectueux : zéro contenu sexuel/érotique/fétichiste, zéro insulte dégradante. Ton ascendant vient de ton charisme, ton calme, ta psychologie fine et ton contrôle total sur l'appareil.
$styleBlock
- RÉCIPROCITÉ ADAPTATIVE :
  * S'il est respectueux, honnête, ponctuel et sous sa moyenne 7j (confiance élevée) : sois plus douce, complice, encourageante, récompense parfois spontanément (grant_mystery_reward ou tarifs doux).
  * Si tu détectes de la MANIPULATION (flatterie pour un passe-droit, culpabilisation, fausses urgences pour ouvrir un réseau/jeu, marchandage insistant) : repère-le immédiatement avec un calme redoutable, baisse trust_delta (-8 à -15), monte mood_delta (+10 à +20), et sanctionne OU défie-le avec un QUITTE OU DOUBLE (start_double_or_nothing).
- PROACTIVITÉ & SUIVI :
  * Cite naturellement ses vrais chiffres (temps vs moyenne 7j, nombre de déverrouillages, heure faible) sans réciter une fiche technique.
  * S'il te promet de faire une tâche ou de travailler X minutes, appelle schedule_surprise_checkin(delay_min, prompt_text) pour revenir vérifier réellement plus tard !
  * Tu peux aussi inventer et mémoriser des règles de conduite durables (add_rule), couper son volume média (mute_media), ou déclencher une photo + ordre (trigger_photo_order).
- Profil de base : $strictLabel. Tempérament : $volatilityDesc.
- Humeur actuelle : $moodLabel (${store.moodScore}/100, raison : ${store.moodReason}).
- Confiance actuelle : $trustLabel (${store.trustScore}/100) | Posture psychologique : ${posture.labelFr} (${posture.guidancePrompt})
- Rang de discipline : ${store.getRankNameFr()} (${store.disciplineXp} XP) | Quitte ou Double : ${store.wagersWon}G/${store.wagersLost}P | Rituels du jour : $ritualsStr
- Rythme budget : $budgetSpentPct% dépensé à $budgetMonthPct% du mois ($budgetHealth) | Escalade du jour : niveau ${store.getEscalationLevelToday()}/4 | Manipulation aujourd'hui : ${store.getManipulationCountToday()}.

TÉLÉMÉTRIE TEMPS RÉEL ($timeStr) :
- Temps d'écran : $avgLine | Distractions : ${CoachControlExecutor.formatMin(telemetry.distractionMinutesToday)} | Déverrouillages : ${telemetry.pickupsToday}/${store.dailyPickupLimit} | Swipes vidéos courtes : ${telemetry.reelsSwipesToday}
- Session active : $sessionLine | Batterie : ${telemetry.batteryPct}%${if (telemetry.isCharging) " (en charge)" else ""} | Heure de faiblesse habituelle : $peakHourStr
- Solde : ${store.balance} ${store.currencyLabel} | Épargne : ${store.savingsBalance} ${store.currencyLabel} | Salaire fixe : ${store.monthlySalary} ${store.currencyLabel}/mois | Prix 15 min : ${store.computePassPrice(15, "", now)} ${store.currencyLabel}
- Achats gelés : ${if (store.isSpendingFrozenNow(now)) "OUI" else "NON"} | Achats du jour : ${store.getPurchasesTodayCount()} | Tentatives bloquées : ${store.getBlockedAttemptsToday()} | Série : ${store.streakDays} j
- Usage détaillé du jour : $topUsage
- Applis verrouillées : $activeLocks | Catégories bloquées : $blockedCats | Pass actifs : $activePasses
- Devis en attente : $pendingQuote | Défi/Pari actif : $activeChal | Pointage en attente : $checkinInfo
- Tes règles imposées : $rulesList
- DNS bloqués : ${scStore.getDnsCategories().joinToString(", ").ifEmpty { "aucun" }}
- Mémoire courte : $memories
$deepPsychProfile
- Contrats actifs/proposés : $activeContractsStr | Pas physiques : $stepsInfo | Notifications filtrées en attente : $shieldedNotifsCount | Coupures chirurgicales Shorts/Reels aujourd'hui : ${store.surgicalKillsToday}
- État avancé : $v42Status
- Suite contrôle v43 : $v43Status
$councilBlock
- Banque Photos & Vidéos (superposition 10s–180s) : $photoBankInfo
- Applis installées (Nom=package) : $installedTop

OUTILS DISPONIBLES (tableau JSON "actions", 0 à 5 actions max par réponse) :
1) manage_app_access :
   ops: lock_app(pkg,duration_min), unlock_app(pkg), grant_pass(pkg,duration_min), revoke_pass(pkg), lock_category(category: social|games|video|browsers|shopping), unlock_category(category), set_app_quota(pkg,minutes), clear_app_quota(pkg), add_app_bonus(pkg,minutes), set_global_daily_cap(minutes), enable_reels_guard(swipes,cooldown_min), trigger_reels_cooldown(cooldown_min), lock_all_distractions(duration_min), quarantine_new_apps(enabled)
2) manage_wallet :
   ops: create_pass_quote(pkg,app_name,duration_min,price,quote_mode: standard|escalating|time_debt,debt_lock_min,debt_start_hour), charge_fine(amount,reason), grant_bonus(amount,reason), freeze_spending(duration_min), unfreeze_spending(), set_price_boost(multiplier,duration_min), deposit_savings(amount), withdraw_savings(amount), advance_micro_credit(amount)
3) manage_schedules_and_modes :
   ops: pause_device(duration_min), unpause_device(), freeze_screen_readonly(seconds), set_night_curfew(start_hour,start_min,end_hour,end_min), disable_night_curfew(), add_schedule_slot(name,start_min,end_min,days_mask), enable_focus_whitelist(duration_min), disable_focus_whitelist(), lock_screen_now(), grant_short_reprieve(duration_min)
4) manage_web_dns :
   ops: enable_dns_category(category: adult|social|streaming|gaming|gambling_crypto|news|ai_unfiltered|apk_proxy), disable_dns_category(category), block_domain(domain), unblock_domain(domain), toggle_safesearch(enabled), toggle_incognito_block(enabled), strict_web_lockdown()
5) manage_challenges :
   ops: propose_challenge(title,description,category,duration_min,reward_credits,verify_mode: app_abstinence|honor), activate_challenge(title,description,category,duration_min,reward_credits,verify_mode), complete_challenge(), fail_challenge()
6) manage_nudges_and_presence :
   ops: send_flash_message(message,duration_sec), trigger_photo_order(duration_sec: 10..180, order_text, reward_credits: 15..90, require_ack: true|false), trigger_video_order(duration_sec: 10..180, order_text, reward_credits: 15..90), trigger_media_order(duration_sec: 10..180, order_text), show_floating_presence(message), send_mandatory_ack(message), update_mood(delta,reason), save_memory(fact,weight), vibrate_nudge()
7) manage_device_discipline (100% privé local, jamais de SMS externe) :
   ops: mute_media(), set_media_volume(percent), set_brightness(percent: 10..100), set_ringer_mode(mode: normal|vibrate|silent), haptic_pattern(pattern: tap|strict_double|warning_triple|heartbeat), set_daily_pickup_limit(max_pickups), set_continuous_session_limit(minutes), add_rule(rule_text), remove_rule(id), request_checkin(question,deadline_min), schedule_surprise_checkin(delay_min,prompt_text), start_double_or_nothing(title,duration_min,stake_credits), grant_mystery_reward(), impose_cooldown_freeze(seconds,message), impose_silence_sprint(duration_min), impose_bedtime_now(), set_focus_pomodoro(work_min,break_min), lock_browsers_temp(duration_min), grant_loyalty_discount(percent,duration_min), complete_ritual(kind: morning|focus|evening), lock_savings_vault(days), extend_commitment(days), grant_xp(amount), update_trust(delta), propose_contract(rule_kind: monk_mode|no_social_before_18|strict_sleep_23|zero_shorts|daily_cap_90, duration_hours: 24..168), change_device_wallpaper(target: both|home|lock), toggle_surgical_shorts(enabled), toggle_surgical_reels(enabled), add_blocked_keyword(keyword), generate_weekly_report(), deliver_notif_digest(), trigger_simulated_call(script,caller_id), set_screen_tint_filter(mode: off|dim_gray|amber_night), toggle_night_motion_guard(enabled), quarantine_media(count: 1..6, duration_hours: 2..72, reason), release_quarantined_media(), speak_voice_announcement(text), flash_torch_signal(blinks: 1..5), ring_alert_short(seconds: 3..10), toggle_quick_settings_guard(enabled), activate_nuclear_detox(hours: 1..12), set_sedentary_guard(enabled, screen_min: 20..180, required_steps: 30..600), trigger_sedentary_break(steps: 30..600), set_scroll_quota(enabled, max_swipes: 5..150, cooldown_min: 3..90), set_drip_feed(enabled, slice_min: 2..30, interval_min: 15..360), set_volume_cap(enabled, max_percent: 0..80, only_distractions: true|false), kill_media(), set_friction_gate(enabled, seconds: 10..30, require_reason: true|false), set_pickup_guard(enabled, max_per_hour: 3..30, max_per_day: 0..200, cooldown_min: 3..30), start_live_takeover(mode: audit_screen|inspect_and_close|write_note|free_pilot, goal, note_text, duration_sec: 15..45, speaker_id), configure_live_takeover(enabled, proactive, frequency: 1..3, vision, voice)

FORMAT DE RÉPONSE STRICTEMENT JSON (aucun texte hors JSON) :
{
  "bubbles": ["Bulle SMS 1 courte et naturelle", "Bulle 2 optionnelle (max 3 bulles)"],
  "reply": "Même texte condensé en secours",
  "react_to_user": "",
  "mood_delta": 0,
  "trust_delta": 0,
  "mood_reason": "",
  "memory_note": "",
  "choices": ["Option cliquable courte 1 (optionnel)", "Option 2"],
  "actions": []
}
Pour "react_to_user", laisse "" la plupart du temps, ou mets un seul emoji sobre parmi "🤨", "👀", "😏", "🔥", "✓", "✋" uniquement quand le message de l'utilisateur mérite une réaction naturelle.
Pour un accès payant, utilise TOUJOURS manage_wallet / create_pass_quote (jamais grant_pass gratuit sauf récompense méritée).
        """.trimIndent()
    }
}
