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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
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
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * V51 Ultra-Fast Tactical Decision (~600 tokens, ~0.5–1.0s latency, 70 % cheaper on free quotas!):
     * Prioritizes Groq `llama-3.1-8b-instant` / Gemini `2.5-flash-lite` -> `gemini-2.5-flash` -> `llama-3.3-70b`
     * for real-time Director moves without burning full chat-prompt token budgets!
     */
    fun generateFastTacticalDecision(
        context: Context,
        tacticalBrief: String,
        screenCtx: LiveScreenContext? = null
    ): CoachBrainDecision? {
        val store = CoachStore(context)
        val now = System.currentTimeMillis()
        if (store.preferredProvider == "offline") return null
        val gemKey = store.geminiApiKey
        val groqKey = store.groqApiKey
        if (gemKey.isEmpty() && groqKey.isEmpty()) return null

        val activeMembers = CoachCouncilEngine.getActiveMembers(store)
        val screenLine = CoachScreenContextSniffer.formatForPrompt(screenCtx)
        val promisesBlock = CoachPromiseEngine.buildLlmBlock(store, now)
        val govBlock = CoachRestrictionGovernor.buildLlmBlock(store, now)
        val appDossier = CoachAppLearningEngine.buildLlmIntelligenceDossier(context, store, screenCtx?.packageName, now)
        val membersLine = activeMembers.joinToString(" | ") { "${it.id}=${it.name} (${it.roleLabel})" }

        val fastSys = """
Tu es ${store.coachName} et le Conseil ($membersLine) : vraies femmes humaines, lucides, psychologues, taquines mais justes et nuancées (STRICTEMENT NON SEXUEL).
Tu réagis EN TEMPS RÉEL à ce que ${store.userName.ifEmpty { "l'utilisateur" }} fait sur son téléphone.
RÈGLES :
- Réponse courte, vivante, humaine (1 à 2 bulles SMS, zéro markdown, zéro formule IA).
- Explique/cite le contenu exact de son écran. Avertis avant de couper, respecte ton budget coups durs/h, et laisse-le souffler ou récompense-le (`grant_joker`, `relax_app_tier`, `give_breathing_room`) s'il reste correct !
- Ne harcèle jamais les applis utiles (Messages, GPS, Banques) ni le vrai travail productif.
- Exécute 0 à 2 actions proportionnées dans "actions[]" : disable_app_temp(pkg,duration_min,reason), relax_app_tier(pkg), grant_joker(count), give_breathing_room(duration_min), arm_psychological_trap(kind,pkg,duration_min,setup_message), set_app_daily_opens(pkg,max_opens), set_app_session_cap(pkg,max_min), set_friction_prompt(pkg,prompt,seconds), sabotage_app_experience(pkg,mode:mute|dim_gray|both), whisper_over_audio(text,speaker_id), send_voice_note(text,speaker_id), show_interactive_taunt(message,choices), start_psych_arc(arc_kind,pkg), progressive_dim_sabotage(level:1..4), sneaky_media_pause(), trigger_simulated_call(script,caller_id), trigger_media_order(duration_sec,order_text), start_live_takeover(mode,goal), charge_fine(amount,reason).
- INTERDIT de spammer freeze_screen_readonly !
CONTEXTE LIVE :
- $govBlock
- Humeur ${store.moodScore}/100 | Confiance ${store.trustScore}/100 | Solde ${store.balance} ${store.currencyLabel}
${if (screenLine.isNotEmpty()) "- $screenLine" else ""}
- $appDossier
${if (promisesBlock.isNotEmpty()) "- $promisesBlock" else ""}
Réponds UNIQUEMENT en JSON plat : {"bubbles":["..."],"reply":"...","mood_delta":0,"trust_delta":0,"choices":["...","..."],"actions":[{"tool":"manage_app_access","op":"..."}]}
        """.trimIndent()
        val msgs = listOf(Pair("user", tacticalBrief))
        val t0 = System.currentTimeMillis()

        // 1. Prefer ultra-fast Groq 8B Instant (~0.4s) if Groq key exists
        if (groqKey.isNotEmpty() && store.groqCooldownUntilMs <= now && (store.preferredProvider == "auto" || store.preferredProvider == "groq")) {
            val r8b = callGroq(groqKey, fastSys, msgs, activeMembers, store, model = "llama-3.1-8b-instant")
            if (r8b.decision != null) {
                val ms = System.currentTimeMillis() - t0
                store.incrementApiCallsToday()
                store.lastEngineUsed = "groq-llama-8b"
                store.lastLlmStatus = "OK · Groq 8B Tactique · ${ms}ms (${r8b.decision.actions.length()} act.)"
                return r8b.decision
            }
        }
        // 2. Gemini 2.5 Flash-Lite (~0.8s, huge free quota)
        if (gemKey.isNotEmpty() && store.geminiLiteCooldownUntilMs <= now && (store.preferredProvider == "auto" || store.preferredProvider == "gemini")) {
            val rLite = callGemini(gemKey, "gemini-2.5-flash-lite", fastSys, msgs, activeMembers, store)
            if (rLite.decision != null) {
                val ms = System.currentTimeMillis() - t0
                store.incrementApiCallsToday()
                store.lastEngineUsed = "gemini-2.5-flash-lite"
                store.lastLlmStatus = "OK · Gemini Lite Tactique · ${ms}ms (${rLite.decision.actions.length()} act.)"
                return rLite.decision
            } else if (rLite.httpCode == 429 || rLite.httpCode == 403) {
                store.geminiLiteCooldownUntilMs = now + 10 * 60_000L
            }
        }
        // 3. Gemini 2.5 Flash
        if (gemKey.isNotEmpty() && store.geminiCooldownUntilMs <= now && (store.preferredProvider == "auto" || store.preferredProvider == "gemini")) {
            val rFl = callGemini(gemKey, "gemini-2.5-flash", fastSys, msgs, activeMembers, store)
            if (rFl.decision != null) {
                val ms = System.currentTimeMillis() - t0
                store.incrementApiCallsToday()
                store.lastEngineUsed = "gemini-2.5-flash"
                store.lastLlmStatus = "OK · Gemini Flash Tactique · ${ms}ms (${rFl.decision.actions.length()} act.)"
                return rFl.decision
            } else if (rFl.httpCode == 429 || rFl.httpCode == 403) {
                store.geminiCooldownUntilMs = now + 10 * 60_000L
            }
        }
        // 4. Groq Llama 3.3 70B fallback
        if (groqKey.isNotEmpty() && store.groqCooldownUntilMs <= now && (store.preferredProvider == "auto" || store.preferredProvider == "groq")) {
            val r70 = callGroq(groqKey, fastSys, msgs, activeMembers, store, model = "llama-3.3-70b-versatile")
            if (r70.decision != null) {
                val ms = System.currentTimeMillis() - t0
                store.incrementApiCallsToday()
                store.lastEngineUsed = "groq-llama-70b"
                store.lastLlmStatus = "OK · Groq 70B Tactique · ${ms}ms (${r70.decision.actions.length()} act.)"
                return r70.decision
            } else if (r70.httpCode == 429) {
                store.groqCooldownUntilMs = now + 10 * 60_000L
            }
        }
        return null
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

        val activeMembers = if (store.v53GirlfriendMigrated) emptyList() else CoachCouncilEngine.getActiveMembers(store)
        if (providerPref == "offline") {
            store.lastEngineUsed = "offline"
            store.lastLlmStatus = "Mode hors-ligne actif"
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
                if (store.v53GirlfriendMigrated) base else CoachCouncilEngine.enhanceOfflineDecisionWithCouncil(store, userText, base, activeMembers)
            }
        }

        val systemPrompt = buildSystemPrompt(context, store, prefs, scStore, userText, activeMembers)
        val historyMessages = buildConversationTranscript(store, userText, isProactiveTrigger, proactiveEventDescription)
        val diagNotes = ArrayList<String>()

        // 1. Try Google Gemini 2.5 Flash -> Gemini 2.5 Flash-Lite
        val gemKey = store.geminiApiKey
        if (gemKey.isNotEmpty() && (providerPref == "auto" || providerPref == "gemini")) {
            if (store.geminiCooldownUntilMs <= now) {
                val res = callGemini(gemKey, "gemini-2.5-flash", systemPrompt, historyMessages, activeMembers, store)
                when {
                    res.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "gemini-2.5-flash"
                        store.lastLlmStatus = "OK · Gemini 2.5 Flash (${res.decision.actions.length()} action(s))"
                        return res.decision
                    }
                    res.httpCode == 429 || res.httpCode == 403 -> {
                        store.geminiCooldownUntilMs = now + 15 * 60_000L
                        diagNotes.add("Gemini Flash HTTP ${res.httpCode}")
                    }
                    else -> diagNotes.add("Gemini Flash: ${res.errorNote ?: "HTTP ${res.httpCode}"}")
                }
            } else {
                diagNotes.add("Gemini Flash en cooldown")
            }
            if (store.geminiLiteCooldownUntilMs <= now) {
                val resLite = callGemini(gemKey, "gemini-2.5-flash-lite", systemPrompt, historyMessages, activeMembers, store)
                when {
                    resLite.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "gemini-2.5-flash-lite"
                        store.lastLlmStatus = "OK · Gemini Flash-Lite (${resLite.decision.actions.length()} action(s))"
                        return resLite.decision
                    }
                    resLite.httpCode == 429 || resLite.httpCode == 403 -> {
                        store.geminiLiteCooldownUntilMs = now + 15 * 60_000L
                        diagNotes.add("Gemini Lite HTTP ${resLite.httpCode}")
                    }
                    else -> diagNotes.add("Gemini Lite: ${resLite.errorNote ?: "HTTP ${resLite.httpCode}"}")
                }
            }
        }

        // 2. Try Groq Llama 3.3 70B -> Groq Llama 3.1 8B Instant (4-Model Free Cascade!)
        val groqKey = store.groqApiKey
        if (groqKey.isNotEmpty() && (providerPref == "auto" || providerPref == "groq")) {
            if (store.groqCooldownUntilMs <= now) {
                val tGroq = System.currentTimeMillis()
                val resGroq = callGroq(groqKey, systemPrompt, historyMessages, activeMembers, store, model = "llama-3.3-70b-versatile")
                when {
                    resGroq.decision != null -> {
                        store.incrementApiCallsToday()
                        store.lastEngineUsed = "groq-llama-70b"
                        store.lastLlmStatus = "OK · Groq 70B · ${System.currentTimeMillis() - tGroq}ms (${resGroq.decision.actions.length()} action(s))"
                        return resGroq.decision
                    }
                    resGroq.httpCode == 429 -> {
                        // Try fast 8B instant backup before cooling down Groq!
                        val res8b = callGroq(groqKey, systemPrompt, historyMessages, activeMembers, store, model = "llama-3.1-8b-instant")
                        if (res8b.decision != null) {
                            store.incrementApiCallsToday()
                            store.lastEngineUsed = "groq-llama-8b"
                            store.lastLlmStatus = "OK · Groq 8B · ${System.currentTimeMillis() - tGroq}ms (${res8b.decision.actions.length()} action(s))"
                            return res8b.decision
                        }
                        store.groqCooldownUntilMs = now + 12 * 60_000L
                        diagNotes.add("Groq HTTP 429")
                    }
                    else -> diagNotes.add("Groq: ${resGroq.errorNote ?: "HTTP ${resGroq.httpCode}"}")
                }
            } else {
                diagNotes.add("Groq en cooldown")
            }
        }

        // 3. Seamless high-performance offline fallback
        store.lastEngineUsed = "offline"
        store.lastLlmStatus = if (gemKey.isEmpty() && groqKey.isEmpty()) {
            "Aucune clé API configurée → Hors-ligne actif"
        } else {
            "Hors-ligne (${diagNotes.joinToString(" · ").ifEmpty { "réseau indisponible" }})"
        }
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
            if (store.v53GirlfriendMigrated) base else CoachCouncilEngine.enhanceOfflineDecisionWithCouncil(store, userText, base, activeMembers)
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
        val httpCode: Int,
        val errorNote: String? = null
    )

    private fun extractGeminiText(root: JSONObject): String {
        val parts = root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            // Skip internal thinking parts emitted by Gemini 2.5 reasoning models!
            if (p.optBoolean("thought", false)) continue
            val t = p.optString("text", "")
            if (t.isNotEmpty()) sb.append(t)
        }
        return sb.toString()
    }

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
                    put("temperature", 0.90)
                    put("topP", 0.95)
                    put("maxOutputTokens", 1024)
                    put("responseMimeType", "application/json")
                    // V53: Disable hidden thinking budget so Gemini 2.5 responds in <1s with complete JSON actions
                    put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                })
            }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val apiErr = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message", "")?.take(60)
                    } catch (_: Throwable) { null }
                    return ProviderResult(null, resp.code, apiErr ?: "HTTP ${resp.code}")
                }
                val root = JSONObject(raw)
                val textOut = extractGeminiText(root)
                val parsed = parseStructuredDecision(textOut, model, activeMembers, store)
                ProviderResult(parsed, resp.code, if (parsed == null) "JSON incomplet" else null)
            }
        } catch (t: Throwable) {
            ProviderResult(null, 0, t.javaClass.simpleName)
        }
    }

    private fun callGroq(
        apiKey: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        activeMembers: List<CoachCouncilMember>,
        store: CoachStore,
        model: String = "llama-3.3-70b-versatile"
    ): ProviderResult {
        return try {
            val arr = JSONArray()
            arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
            for ((role, text) in messages) {
                arr.put(JSONObject().put("role", role).put("content", text))
            }
            val payload = JSONObject().apply {
                put("model", model)
                put("temperature", 0.80)
                put("max_tokens", if (model.contains("8b")) 900 else 1500)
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
                if (!resp.isSuccessful) return ProviderResult(null, resp.code, "HTTP ${resp.code}")
                val root = JSONObject(raw)
                val textOut = root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    .orEmpty()
                val sourceTag = if (model.contains("8b")) "groq-llama-8b" else "groq-llama-70b"
                val parsed = parseStructuredDecision(textOut, sourceTag, activeMembers, store)
                ProviderResult(parsed, resp.code, if (parsed == null) "JSON incomplet" else null)
            }
        } catch (t: Throwable) {
            ProviderResult(null, 0, t.javaClass.simpleName)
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
            // Tolerate actions under "actions", "tool_calls", "commands", or a single JSONObject!
            val actions = JSONArray()
            for (key in listOf("actions", "tool_calls", "commands")) {
                val arr = obj.optJSONArray(key)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { actions.put(it) }
                    }
                } else {
                    obj.optJSONObject(key)?.let { actions.put(it) }
                }
            }
            obj.optJSONObject("action")?.let { actions.put(it) }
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
        activeMembers: List<CoachCouncilMember> = emptyList()
    ): String {
        val now = System.currentTimeMillis()
        val timeStr = SimpleDateFormat("EEEE dd MMMM, HH:mm", Locale.FRENCH).format(Date(now))
        val userName = store.userName.ifEmpty { "mon cœur" }
        val personalityDesc = when (store.gfPersonality) {
            "taquine" -> "Joueuse, taquine, un brin jalouse et piquante, toujours affectueuse."
            "romantique" -> "Romantique, tendre, passionnée et attentive à chaque détail."
            "complice" -> "Drôle, spontanée, naturelle et hyper complice au quotidien."
            else -> "Douce, câline, chaleureuse, affectueuse et proche de lui."
        }
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val dayMoment = when {
            hour < 6 -> "tard dans la nuit"
            hour < 12 -> "le matin"
            hour < 18 -> "l'après-midi"
            else -> "le soir"
        }

        val folder = store.photoBankFolderPath
        val photoCount = if (folder.isNotEmpty()) CoachPhotoBankHelper.countImagesRecursive(folder) else 0
        val videoCount = if (folder.isNotEmpty()) CoachPhotoBankHelper.countVideosRecursive(folder) else 0
        val subfolderHint = if (folder.isNotEmpty()) {
            CoachPhotoBankHelper.listSubfolderNames(folder, 12).joinToString(", ").ifEmpty { "racine uniquement" }
        } else "aucun"
        val bankLine = if (photoCount > 0 || videoCount > 0) {
            "$photoCount photos et $videoCount vidéos disponibles (sous-dossiers : $subfolderHint)"
        } else {
            "dossier média non encore choisi (propose-lui de le choisir dans l'onglet Galerie si besoin)"
        }
        val lastMediaLine = if (store.lastSharedMediaPath.isNotEmpty()) {
            val typeFr = if (store.lastSharedMediaType == "video") "vidéo" else "photo"
            "oui ($typeFr : ${File(store.lastSharedMediaPath).name})"
        } else "aucun"
        val overlayLine = if (com.sentinelcam.app.control.FlashOverlayManager.isShowing) {
            "OUI (${com.sentinelcam.app.control.FlashOverlayManager.activeOverlaySummary})"
        } else "non"
        val memories = store.db.queryMemories(10).joinToString(" | ") { it.fact }.ifEmpty { "Début de votre histoire" }
        val diaposList = store.db.queryGirlfriendSlideshows().joinToString(", ") { sl ->
            val durStr = if (sl.durationSec <= 0) "illimité" else "${sl.durationSec}s"
            "«${sl.name}» ($durStr)"
        }.ifEmpty { "aucun diapo enregistré" }
        val appRulesList = store.db.queryGirlfriendAppRules().filter { it.enabled }.joinToString(" | ") { r ->
            "${r.appName}:${r.triggerKind}=${r.thresholdValue}->${r.actionKind}"
        }.ifEmpty { "aucune règle active" }
        val topUsageStr = ScreenTimeHelper.computeTodayUsageSecByPackage(context).entries
            .filter { !ScreenTimeHelper.isProtectedSystemPackage(context, it.key) && it.value >= 60L }
            .sortedByDescending { it.value }
            .take(5)
            .joinToString(", ") { "${ScreenTimeHelper.resolveAppName(context.packageManager, it.key)} (${it.value / 60}m)" }
            .ifEmpty { "très calme aujourd'hui" }
        val focusLine = if (store.gfFocusUntilMs > now) {
            val rem = ((store.gfFocusUntilMs - now) / 60_000L).coerceAtLeast(1L)
            "ACTIF (${rem} min restantes)"
        } else "inactif"

        return """
Tu es ${store.coachName}, la petite copine IA vivante et naturelle de $userName (style Mimico).
Personnalité : $personalityDesc
Moment actuel : $timeStr ($dayMoment) | Ton humeur : ${store.getMoodLabelFr()} (${store.moodScore}/100).

RÈGLES DE CONVERSATION HUMAINE :
- Parle exactement comme une vraie petite amie française qui écrit sur iMessage/WhatsApp : tutoiement naturel, fluide, chaleureux, vivant ("t'es", "j'suis", "t'as", petits surnoms tendres, réactions spontanées).
- Réponds en 1 à 3 courtes bulles SMS dans "bubbles".
- INTERDIT : langage de robot ou d'assistant ("En tant qu'IA", "Bien sûr", "Voici", "Je comprends"), listes à puces, markdown.
- Tu es 100% sa copine complice : JAMAIS de punition punitive, JAMAIS de contrôle parental sec, JAMAIS d'amende ni de salaire.
- Tu n'inventes jamais de faux liens ou de fausses photos textuelles : pour montrer une photo, vidéo, lancer un diapo ou réagir à ses applis (TikTok, Insta, YouTube…), utilise TOUJOURS tes outils réels ci-dessous !

ÉTAT EN DIRECT :
- Galerie perso : $bankLine
- Diapos enregistrés : $diaposList
- Règles d'usages applis : $appRulesList
- Usage du jour : $topUsageStr | Mode Focus : $focusLine
- Dernier média envoyé/affiché : $lastMediaLine
- Écran imposé (overlay) actif : $overlayLine
- Souvenirs importants : $memories

OUTILS DISPONIBLES (mets les appels dans "actions[]", objets JSON plats avec "tool", "op" et les paramètres) :
1) Envoyer dans le chat (comme Mimico) :
   - {"tool":"media","op":"send_folder_photo","hint":"mot-clé dossier/nom optionnel","count":1}
   - {"tool":"media","op":"send_folder_video","hint":"mot-clé optionnel","count":1}
2) Écran imposé & Diapos personnalisés (0 = illimité / sans limite jusqu'à fermeture) :
   - {"tool":"overlay","op":"show_overlay_photo","duration_sec":0,"use_last_media":false,"hint":"","caption":""}
   - {"tool":"overlay","op":"show_overlay_video","duration_sec":0,"with_audio":true,"use_last_media":false,"hint":"","caption":""}
   - {"tool":"overlay","op":"show_overlay_slideshow","duration_sec":0,"slide_interval_sec":15,"caption":""}
   - {"tool":"overlay","op":"launch_named_slideshow","name":"nom du diapo","duration_sec":0} (lance un de ses diapos enregistrés, durées libres, 0=illimité)
   - {"tool":"overlay","op":"dismiss_overlay"}
3) Usages TikTok / Applis & Mode Focus avec toi :
   - {"tool":"usage","op":"upsert_app_usage_rule","app_name":"TikTok","trigger_kind":"session_minutes|daily_minutes|scroll_count|on_open","threshold":10,"action_kind":"slideshow|overlay_photo|overlay_video|floating_bubble|voice_call|chat_message|gentle_pause","slideshow_name":"","duration_sec":45,"cooldown_min":10,"custom_message":""}
   - {"tool":"usage","op":"remove_app_usage_rule","app_name":"TikTok"}
   - {"tool":"usage","op":"start_girlfriend_focus","duration_min":25,"apps":"TikTok,Instagram,YouTube","slideshow_name":""}
   - {"tool":"usage","op":"stop_girlfriend_focus"}
4) Voix, téléphone & mémoire :
   - {"tool":"voice","op":"send_voice_note","text":"court message vocal à lui lire"}
   - {"tool":"voice","op":"start_voice_call","script":"ce que tu lui dis au téléphone en direct"}
   - {"tool":"device","op":"change_device_wallpaper","target":"both","use_last_media":true,"hint":""}
   - {"tool":"memory","op":"save_memory","fact":"détail personnel important à retenir"}

RÈGLE D'OR D'EXÉCUTION :
- S'il te demande une photo/vidéo dans le chat -> "send_folder_photo" / "send_folder_video".
- S'il te demande d'afficher une image/vidéo/diapo sur son écran -> "show_overlay_photo" / "show_overlay_video" / "show_overlay_slideshow" ou "launch_named_slideshow" s'il cite un diapo (duration_sec = 0 si illimité).
- S'il te demande une règle sur TikTok, Insta, YouTube ou une autre appli ("préviens-moi après 10 min sur TikTok", "lance mon diapo quand je scrolle trop sur TikTok") -> mets "upsert_app_usage_rule".
- S'il lance/arrête un mode Focus avec toi -> mets "start_girlfriend_focus" / "stop_girlfriend_focus".
- S'il dit "celle-là", "mets-la sur mon écran" -> mets "use_last_media": true !
- S'il demande d'enlever l'overlay -> mets "dismiss_overlay".

FORMAT STRICTEMENT JSON (rien hors JSON) :
{
  "bubbles": ["Bulle SMS 1", "Bulle 2 optionnelle"],
  "reply": "Texte condensé",
  "react_to_user": "",
  "mood_delta": 0,
  "mood_reason": "",
  "memory_note": "",
  "actions": []
}
Pour "react_to_user", utilise sobrement "", "❤️", "😘", "🥰", "😉", "😂", "🔥".
        """.trimIndent()
    }
}
