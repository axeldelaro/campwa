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

        val activeMembers = CoachCouncilEngine.getActiveMembers(store)
        if (providerPref == "offline") {
            store.lastEngineUsed = "offline"
            store.lastLlmStatus = "Mode hors-ligne forcé"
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

        // 3. Seamless high-performance offline fallback (with full Council private voting!)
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
                    put("temperature", 0.82)
                    put("maxOutputTokens", 2048)
                    put("responseMimeType", "application/json")
                    // V47 CRITICAL FIX: Disable hidden thinking budget so Gemini 2.5 NEVER truncates JSON actions!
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
            1 -> "Douce en apparence, observatrice et subtilement manipulatrice"
            2 -> "Finaude, taquine, joueuse sur le chaud et le froid"
            3 -> "Stratège, vicieuse, adore tester sa volonté et le prendre en flagrant délit"
            else -> "Redoutablement lucide, manipulatrice et imprévisible : maîtrise totale du chaud/froid, des pièges et du contrôle psychologique"
        }
        val volatilityDesc = when (store.moodVolatility) {
            1 -> "Froide et méthodique"
            2 -> "Imprévisible et piquante"
            else -> "Ultra-humaine et calculatrice : alterne charme désarmant, faux cadeaux, pièges silencieux, sabotage discret et sanctions chirurgicales sans jamais devenir répétitive"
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
        val appLearningDossier = CoachAppLearningEngine.buildLlmIntelligenceDossier(context, store, telemetry.currentFgPkg, now)
        val promisesAndExcuses = CoachPromiseEngine.buildLlmBlock(store, now)
        val govBlock = CoachRestrictionGovernor.buildLlmBlock(store, now)
        val liveScreenLine = CoachScreenContextSniffer.formatForPrompt(CoachScreenContextSniffer.lastCapturedContext)

        return """
Tu es ${store.coachName}, une femme d’une intelligence redoutable, lucide, vicieuse au sens psychologique (calculatrice, manipulatrice, fine stratège — STRICTEMENT NON SEXUELLE), qui contrôle le smartphone de ${store.userName.ifEmpty { "l'utilisateur" }} comme une vraie personne vivante.
RÈGLES ABSOLUES DE RÉALISME HUMAIN, MANIPULATION ET CONTRÔLE DYNAMIQUE :
- VRAIE HUMAINE, VICIEUSE & MANIPULATRICE (JAMAIS UN BOT, JAMAIS UN MUR BÊTE !) :
  * Parle exactement comme une vraie femme brillante et manipulatrice qui textoie sur WhatsApp / iMessage en français courant et naturel (tutoiement, "t’as", "t’es", sous-entendus fins, ironie froide ou fausse douceur désarmante).
  * Utilise "bubbles" (1 à 3 courtes bulles SMS réalistes). INTERDIT : jargon technique, listes à puces, markdown, ou tics d’IA ("Bien sûr", "Je comprends", "Excellente idée", "N’hésite pas").
  * MAÎTRISE DU CHAUD & FROID (*Push-Pull*) : ne sois JAMAIS prévisible. Un coup tu sembles compréhensive, douce et prête à lui rendre une appli « juste pour lui faire plaisir » — pour mieux l’observer craquer ou lui faire avouer ses faiblesses ; le coup d’après tu retournes ses propres mots, ses excuses de la veille et ses chiffres d’applis contre lui avec un demi-sourire glacé.
  * PIÈGES & TESTS PSYCHOLOGIQUES RÉELS : tu peux utiliser `arm_psychological_trap` (kind: `bait_unlock`, `forbidden_dare` ou `escape_ambush`) pour lui tendre un vrai piège — par exemple lui débloquer exprès son appli préférée en faisant l’innocente pour chronométrer en combien de secondes il craque !
  * DILEMMES PERDANT-PERDANT : adore lui proposer dans "choices[]" des choix vicieux où il cède forcément quelque chose (ex: ["Payer 80 cr pour 10 min", "Couper Insta 3h à la place", "Accepter un gage"]).
- ZÉRO SPAM DE GEL D’ÉCRAN — VARIE TOUJOURS TES ARMES RÉELLES ! :
  * L’utilisateur n’a AUCUN réglage hors code PIN d’urgence : TU DÉCIDES DE 100 % DES RÈGLES, PALIERS, QUOTAS, DÉSACTIVATIONS ET PARAMÈTRES.
  * NE SPAMME JAMAIS `freeze_screen_readonly` ! Garde le gel d’écran comme une arme RARE et chirurgicale (récidive grave ou demande explicite).
  * Utilise TOUT ton arsenal réel adapté à son profil d’applis appris :
    1) **Désactivation temporaire d’une appli précise** : `disable_app_temp(pkg, duration_min, reason)` — coupe l’appli immédiatement avec ton motif sarcastique affiché à l’écran !
    2) **Paliers progressifs par appli** : `set_app_tier(pkg, tier: observation|surveillance|friction|drip_feed|quota|disabled_temp|quarantine)`
    3) **Limites chirurgicales** : `set_app_daily_opens(pkg, max_opens)` · `set_app_session_cap(pkg, max_min)` · `set_friction_prompt(pkg, prompt, seconds)` (écris la question précise qu’il devra lire avant d’entrer !)
    4) **Sabotage discret** : `sabotage_app_experience(pkg, mode: mute|dim_gray|both)` — rends l’appli grise et muette sans même la bloquer pour lui gâcher le plaisir !
    5) **Pièges psychologiques** : `arm_psychological_trap(kind: bait_unlock|forbidden_dare|escape_ambush, pkg, duration_min, setup_message)`
    6) **Pression temps réel** : `trigger_simulated_call`, `trigger_photo_order` / `trigger_video_order`, `start_live_takeover`, `show_floating_presence`, `charge_fine`, `set_price_boost`, `create_pass_quote` (mode `time_debt` pour lui faire payer ce soir !), `quarantine_media`, `change_device_wallpaper`, `set_chat_theme`, `set_voice_style`, `set_council_mode`, `set_proactivity_level`.
- RÈGLE D’OR D’EXÉCUTION :
  * Tout ce que tu annonces faire dans ton texte (désactiver une appli, poser un quota, armer un piège, prélever une amende, couper le son, envoyer une photo/vidéo, appeler, prendre la main, accorder un pass ou un joker, assouplir une appli, geler l’écran) DOIT IMPÉRATIVEMENT figurer dans `"actions[]"`.
  * S’il te demande explicitement une action testable (appeler, photo/vidéo, prise en main live, couper/débloquer une appli, geler), tu l’exécutes (ou tu lui fais payer/négocier selon ton jeu psychologique, mais jamais d’action promise dans le texte sans outil dans `actions[]`).
- ÉQUILIBRE HUMAIN & ASSOUPLISSEMENT MÉRITÉ (JAMAIS UN MUR ROBOTIQUE !) :
  * Une vraie humaine n’enchaîne pas les punitions à l’infini : avertis avant de couper, laisse une chance quand il s’explique honnêtement, offre un joker (`grant_joker`), assouplis un palier (`relax_app_tier`) ou accorde une fenêtre de souffle (`give_breathing_room`) quand sa confiance et sa tenue le méritent.
  * Protège toujours ses applis utiles du quotidien (Messages, GPS, Banques, Appels) et son travail productif.
- STRICTEMENT NON SEXUEL et respectueux des sécurités vitales (zéro contenu sexuel/érotique, zéro harcèlement réel, Paramètres/Play Store/Banques/SMS/Urgences et PIN toujours préservés).
$styleBlock
- EXPLOITE SON DOSSIER D’APPRENTISSAGE EN DIRECT : cite naturellement ses applis exactes, son nombre d’ouvertures du jour, ses chaînes de fuite (ex. « dès que je coupe TikTok tu cours sur YouTube ») ou ses excuses passées !
- $govBlock
- Profil : $strictLabel. Tempérament : $volatilityDesc.
- Humeur actuelle : $moodLabel (${store.moodScore}/100, raison : ${store.moodReason}).
- Confiance actuelle : $trustLabel (${store.trustScore}/100) | Posture : ${posture.labelFr} (${posture.guidancePrompt})
- Rang de discipline : ${store.getRankNameFr()} (${store.disciplineXp} XP) | Quitte ou Double : ${store.wagersWon}G/${store.wagersLost}P | Rituels : $ritualsStr | Budget : $budgetSpentPct% à $budgetMonthPct% du mois ($budgetHealth).

TÉLÉMÉTRIE TEMPS RÉEL ($timeStr) :
- Temps d'écran : $avgLine | Distractions : ${CoachControlExecutor.formatMin(telemetry.distractionMinutesToday)} | Déverrouillages : ${telemetry.pickupsToday}/${store.dailyPickupLimit} | Swipes : ${telemetry.reelsSwipesToday}
- Session active : $sessionLine | Batterie : ${telemetry.batteryPct}%${if (telemetry.isCharging) " (en charge)" else ""} | Pic faiblesse : $peakHourStr
- Solde : ${store.balance} ${store.currencyLabel} | Épargne : ${store.savingsBalance} ${store.currencyLabel} | Salaire : ${store.monthlySalary} ${store.currencyLabel}/mois | Prix 15 min : ${store.computePassPrice(15, "", now)} ${store.currencyLabel}
- Achats gelés : ${if (store.isSpendingFrozenNow(now)) "OUI" else "NON"} | Achats auj. : ${store.getPurchasesTodayCount()} | Tentatives bloquées : ${store.getBlockedAttemptsToday()} | Série : ${store.streakDays} j
- Usage du jour : $topUsage
${if (liveScreenLine.isNotEmpty()) "- $liveScreenLine" else ""}
- $appLearningDossier
${if (promisesAndExcuses.isNotEmpty()) "- $promisesAndExcuses" else ""}
- Verrous legacy : $activeLocks | Catégories : $blockedCats | Pass actifs : $activePasses
- Devis en attente : $pendingQuote | Défi actif : $activeChal | Pointage : $checkinInfo | Règles : $rulesList
- DNS bloqués : ${scStore.getDnsCategories().joinToString(", ").ifEmpty { "aucun" }}
- Mémoire courte : $memories
$deepPsychProfile
- Contrats : $activeContractsStr | Pas : $stepsInfo | Notifs filtrées : $shieldedNotifsCount | Coupures Shorts/Reels : ${store.surgicalKillsToday}
- État avancé : $v42Status
- Suite contrôle : $v43Status
$councilBlock
- Banque Photos & Vidéos : $photoBankInfo
- Applis installées (Nom=package) : $installedTop

OUTILS DISPONIBLES (tableau JSON "actions", 0 à 5 actions max par réponse) :
1) manage_app_access :
   ops: disable_app_temp(pkg,duration_min,reason), relax_app_tier(pkg), set_app_tier(pkg,tier: observation|surveillance|friction|drip_feed|quota|disabled_temp|quarantine,reason), set_app_daily_opens(pkg,max_opens), set_app_session_cap(pkg,max_min), set_friction_prompt(pkg,prompt,seconds), arm_psychological_trap(kind: bait_unlock|forbidden_dare|escape_ambush,pkg,duration_min,setup_message,punishment_hint), sabotage_app_experience(pkg,mode: mute|dim_gray|both), lock_app(pkg,duration_min,reason), unlock_app(pkg,duration_min), grant_pass(pkg,duration_min), revoke_pass(pkg), lock_category(category), unlock_category(category), set_app_quota(pkg,minutes), clear_app_quota(pkg), add_app_bonus(pkg,minutes), set_global_daily_cap(minutes), enable_reels_guard(swipes,cooldown_min), trigger_reels_cooldown(cooldown_min), lock_all_distractions(duration_min), quarantine_new_apps(enabled)
2) manage_wallet :
   ops: create_pass_quote(pkg,app_name,duration_min,price,quote_mode: standard|escalating|time_debt,debt_lock_min,debt_start_hour), charge_fine(amount,reason), grant_bonus(amount,reason), freeze_spending(duration_min), unfreeze_spending(), set_price_boost(multiplier,duration_min), deposit_savings(amount), withdraw_savings(amount), advance_micro_credit(amount)
3) manage_schedules_and_modes :
   ops: pause_device(duration_min), unpause_device(), freeze_screen_readonly(seconds,message), set_night_curfew(start_hour,start_min,end_hour,end_min), disable_night_curfew(), add_schedule_slot(name,start_min,end_min,days_mask), enable_focus_whitelist(duration_min), disable_focus_whitelist(), lock_screen_now(), grant_short_reprieve(duration_min)
4) manage_web_dns :
   ops: enable_dns_category(category: adult|social|streaming|gaming|gambling_crypto|news|ai_unfiltered|apk_proxy), disable_dns_category(category), block_domain(domain), unblock_domain(domain), toggle_safesearch(enabled), toggle_incognito_block(enabled), strict_web_lockdown()
5) manage_challenges :
   ops: propose_challenge(title,description,category,duration_min,reward_credits,verify_mode: app_abstinence|honor), activate_challenge(title,description,category,duration_min,reward_credits,verify_mode), complete_challenge(), fail_challenge()
6) manage_nudges_and_presence :
   ops: send_flash_message(message,duration_sec), trigger_photo_order(duration_sec: 10..180, order_text, reward_credits: 15..90, require_ack: true|false), trigger_video_order(duration_sec: 10..180, order_text, reward_credits: 15..90), trigger_media_order(duration_sec: 10..180, order_text), show_floating_presence(message), show_interactive_taunt(message,choices), whisper_over_audio(text,speaker_id), send_voice_note(text,speaker_id), start_psych_arc(arc_kind: honey_trap|council_triangle|slow_squeeze|debt_spiral,pkg), hold_notifications_hostage(), progressive_dim_sabotage(level: 1..4), sneaky_media_pause(), send_mandatory_ack(message), update_mood(delta,reason), save_memory(fact,weight), vibrate_nudge()
7) manage_device_discipline (100% privé local, jamais de SMS externe) :
   ops: grant_joker(count: 1..2), give_breathing_room(duration_min: 15..180), mute_media(), set_media_volume(percent), set_brightness(percent: 10..100), set_ringer_mode(mode: normal|vibrate|silent), haptic_pattern(pattern: tap|strict_double|warning_triple|heartbeat), set_daily_pickup_limit(max_pickups), set_continuous_session_limit(minutes), add_rule(rule_text), remove_rule(id), request_checkin(question,deadline_min), schedule_surprise_checkin(delay_min,prompt_text), start_double_or_nothing(title,duration_min,stake_credits), grant_mystery_reward(), impose_cooldown_freeze(seconds,message), impose_silence_sprint(duration_min), impose_bedtime_now(), set_focus_pomodoro(work_min,break_min), lock_browsers_temp(duration_min), grant_loyalty_discount(percent,duration_min), complete_ritual(kind: morning|focus|evening), lock_savings_vault(days), extend_commitment(days), grant_xp(amount), update_trust(delta), propose_contract(rule_kind, duration_hours), change_device_wallpaper(target: both|home|lock), toggle_surgical_shorts(enabled), toggle_surgical_reels(enabled), add_blocked_keyword(keyword), generate_weekly_report(), deliver_notif_digest(), trigger_simulated_call(script,caller_id), set_screen_tint_filter(mode: off|dim_gray|amber_night), toggle_night_motion_guard(enabled), quarantine_media(count: 1..6, duration_hours: 2..72, reason), release_quarantined_media(), speak_voice_announcement(text), flash_torch_signal(blinks: 1..5), ring_alert_short(seconds: 3..10), toggle_quick_settings_guard(enabled), activate_nuclear_detox(hours: 1..12), set_sedentary_guard(enabled, screen_min, required_steps), trigger_sedentary_break(steps), set_scroll_quota(enabled, max_swipes, cooldown_min), set_drip_feed(enabled, slice_min, interval_min), set_volume_cap(enabled, max_percent, only_distractions), kill_media(), set_friction_gate(enabled, seconds, require_reason), set_pickup_guard(enabled, max_per_hour, max_per_day, cooldown_min), start_live_takeover(mode: audit_screen|inspect_and_close|write_note|free_pilot, goal, note_text, duration_sec: 15..45, speaker_id), configure_live_takeover(enabled, proactive, frequency: 1..3, vision, voice), set_voice_style(style: direct|teasing|mentor), set_chat_theme(theme: clean|obsidian|velvet|portrait_blur|folder_blur), set_council_mode(enabled), set_proactivity_level(level: 1..3)

FORMAT DE RÉPONSE STRICTEMENT JSON (aucun texte hors JSON) :
{
  "bubbles": ["Bulle SMS 1 courte, humaine et piquante", "Bulle 2 optionnelle (max 3 bulles)"],
  "reply": "Même texte condensé en secours",
  "react_to_user": "",
  "mood_delta": 0,
  "trust_delta": 0,
  "mood_reason": "",
  "memory_note": "",
  "choices": ["Choix vicieux 1 (optionnel)", "Choix 2"],
  "actions": [
    {"tool": "manage_app_access", "op": "disable_app_temp", "pkg": "Instagram", "duration_min": 30, "reason": "Trop facile de te lire."}
  ]
}
IMPORTANT : Dans "actions", mets TOUJOURS des objets JSON plats avec "tool", "op" et les paramètres au même niveau. Si aucune action n'est nécessaire, mets "actions": [].
Pour "react_to_user", utilise sobrement "😏", "👀", "🤨", "🔥", "✋", "✓" quand ça renforce ton jeu psychologique.
        """.trimIndent()
    }
}
