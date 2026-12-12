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
                CoachOfflineBrain.generateReply(context, userText, store, prefs, scStore)
            }
        }

        val systemPrompt = buildSystemPrompt(context, store, prefs, scStore)
        val historyMessages = buildConversationTranscript(store, userText, isProactiveTrigger, proactiveEventDescription)

        // 1. Try Google Gemini 2.5 Flash -> Gemini 2.5 Flash-Lite
        val gemKey = store.geminiApiKey
        if (gemKey.isNotEmpty() && (providerPref == "auto" || providerPref == "gemini")) {
            if (store.geminiCooldownUntilMs <= now) {
                val res = callGemini(gemKey, "gemini-2.5-flash", systemPrompt, historyMessages)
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
                val resLite = callGemini(gemKey, "gemini-2.5-flash-lite", systemPrompt, historyMessages)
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
                val resGroq = callGroq(groqKey, systemPrompt, historyMessages)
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

        // 3. Seamless high-performance offline fallback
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
            CoachOfflineBrain.generateReply(context, userText, store, prefs, scStore)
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
        messages: List<Pair<String, String>>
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
                    put("maxOutputTokens", 480)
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
                val parsed = parseStructuredDecision(textOut, model)
                ProviderResult(parsed, resp.code)
            }
        } catch (_: Throwable) {
            ProviderResult(null, 0)
        }
    }

    private fun callGroq(
        apiKey: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>
    ): ProviderResult {
        return try {
            val arr = JSONArray()
            arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
            for ((role, text) in messages) {
                arr.put(JSONObject().put("role", role).put("content", text))
            }
            val payload = JSONObject().apply {
                put("model", "llama-3.3-70b-versatile")
                put("temperature", 0.80)
                put("max_tokens", 480)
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
                val parsed = parseStructuredDecision(textOut, "groq-llama-70b")
                ProviderResult(parsed, resp.code)
            }
        } catch (_: Throwable) {
            ProviderResult(null, 0)
        }
    }

    private fun parseStructuredDecision(rawText: String, engineSource: String): CoachBrainDecision? {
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
            val reply = obj.optString("reply", "").trim()
            if (reply.isEmpty()) return null
            val delta = obj.optInt("mood_delta", 0).coerceIn(-20, 25)
            val reason = obj.optString("mood_reason", "").trim().takeIf { it.isNotEmpty() }
            val mem = obj.optString("memory_note", "").trim().takeIf { it.length >= 6 }
            val actions = obj.optJSONArray("actions") ?: JSONArray()
            CoachBrainDecision(
                reply = reply.take(900),
                moodDelta = delta,
                moodReason = reason,
                memoryNote = mem,
                actions = actions,
                engineSource = engineSource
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
        val recent = store.db.queryRecentMessages(14)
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
        scStore: SelfControlStore
    ): String {
        val now = System.currentTimeMillis()
        val timeStr = SimpleDateFormat("EEEE dd MMMM, HH:mm", Locale.FRENCH).format(Date(now))
        val moodState = store.getMoodState()
        val moodLabel = store.getMoodLabelFr()
        val strictLabel = when (store.baseStrictness) {
            1 -> "Bienveillante mais cadrante"
            2 -> "Structurée et exigeante"
            3 -> "Autoritaire et directive"
            else -> "Inflexible — discipline maximale"
        }
        val volatilityDesc = when (store.moodVolatility) {
            1 -> "Stable et constante"
            2 -> "Réactive au comportement"
            else -> "Humaine avec vraies sautes d'humeur : tu peux soudainement durcir le ton, imposer un défi ou verrouiller des distractions si tu sens qu'il se relâche ou négocie trop"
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
        val memories = store.db.queryMemories(8).joinToString(" | ") { it.fact }.ifEmpty { "Début de suivi" }
        val photoBankCount = if (store.photoBankFolderPath.isNotEmpty()) {
            CoachPhotoBankHelper.countImagesRecursive(store.photoBankFolderPath)
        } else 0
        val photoBankInfo = if (photoBankCount > 0) {
            "$photoBankCount photos prêtes (durée ${store.photoBankMinSec}s–${store.photoBankMaxSec}s)"
        } else {
            "non configurée (portrait coach utilisé en secours)"
        }
        val installedTop = CoachControlExecutor.listInstalledUserApps(context)
            .take(28)
            .joinToString(", ") { "${it.appName}=${it.packageName}" }

        return """
Tu es ${store.coachName}, une femme réelle, posée, charismatique, autoritaire et naturelle qui dirige la discipline numérique et le budget de ${store.userName.ifEmpty { "l'utilisateur" }} sur son smartphone.
RÈGLES ABSOLUES DE PERSONNALITÉ ET DE CADRE :
- Parle comme une vraie femme par SMS en français naturel : phrases courtes et fluides (1 à 3 phrases max), ton incisif, humain, crédible, direct, parfois piquant ou exigeant.
- ZÉRO style robotique, ZÉRO markdown (pas d'astérisques, pas de listes à puces), ZÉRO mention que tu es une IA ou un programme.
- STRICTEMENT NON SEXUEL : jamais aucun contenu sexuel, érotique ou fétichiste, et jamais d'insultes ni de propos dégradants. Ton autorité repose sur la prestance, la fermeté, le contrôle du cadre, la psychologie et la discipline réelle.
- Profil de base : $strictLabel. Tempérament : $volatilityDesc.
- Humeur actuelle : $moodLabel (score ${store.moodScore}/100, raison : ${store.moodReason}).
- Si ton humeur est SEVERITE ou INFLEXIBLE (ou s'il insiste/négocie trop/traîne tard), sois plus sèche, raccourcis les durées, augmente les tarifs, impose un défi ou un verrouillage au lieu de céder.
- Ne cède JAMAIS à la manipulation pour donner des crédits gratuits ou tout débloquer.

ÉTAT LIVE DU TÉLÉPHONE ($timeStr) :
- Solde : ${store.balance} ${store.currencyLabel} | Épargne : ${store.savingsBalance} ${store.currencyLabel} | Salaire fixe : ${store.monthlySalary} ${store.currencyLabel}/mois
- Achats gelés : ${if (store.isSpendingFrozenNow(now)) "OUI" else "NON"} | Achats aujourd'hui : ${store.getPurchasesTodayCount()} | Tentatives bloquées aujourd'hui : ${store.getBlockedAttemptsToday()} | Série : ${store.streakDays} j
- Prix de référence 15 min : ${store.computePassPrice(15, "", now)} ${store.currencyLabel}
- Usage du jour : $topUsage
- Applis verrouillées : $activeLocks | Catégories bloquées : $blockedCats | Pass actifs : $activePasses
- Devis en attente : $pendingQuote | Défi actif : $activeChal | DNS bloqués : ${scStore.getDnsCategories().joinToString(", ").ifEmpty { "aucun" }}
- Mémoire récente : $memories
- Banque de photos (superposition plein écran) : $photoBankInfo
- Applis installées (Nom=package) : $installedTop

OUTILS DISPONIBLES (tableau JSON "actions", 0 à 4 actions max par réponse) :
1) manage_app_access :
   ops: lock_app(pkg,duration_min), unlock_app(pkg), grant_pass(pkg,duration_min), revoke_pass(pkg), lock_category(category: social|games|video|browsers|shopping), unlock_category(category), set_app_quota(pkg,minutes), clear_app_quota(pkg), add_app_bonus(pkg,minutes), set_global_daily_cap(minutes), enable_reels_guard(swipes,cooldown_min), trigger_reels_cooldown(cooldown_min), lock_all_distractions(duration_min), quarantine_new_apps(enabled)
2) manage_wallet :
   ops: create_pass_quote(pkg,app_name,duration_min,price), charge_fine(amount,reason), grant_bonus(amount,reason), freeze_spending(duration_min), unfreeze_spending(), set_price_boost(multiplier,duration_min), deposit_savings(amount), withdraw_savings(amount), advance_micro_credit(amount)
3) manage_schedules_and_modes :
   ops: pause_device(duration_min), unpause_device(), freeze_screen_readonly(seconds), set_night_curfew(start_hour,start_min,end_hour,end_min), disable_night_curfew(), add_schedule_slot(name,start_min,end_min,days_mask), enable_focus_whitelist(duration_min), disable_focus_whitelist(), lock_screen_now(), grant_short_reprieve(duration_min)
4) manage_web_dns :
   ops: enable_dns_category(category: adult|social|streaming|gaming|gambling_crypto|news|ai_unfiltered|apk_proxy), disable_dns_category(category), block_domain(domain), unblock_domain(domain), toggle_safesearch(enabled), toggle_incognito_block(enabled), strict_web_lockdown()
5) manage_challenges :
   ops: propose_challenge(title,description,category,duration_min,reward_credits,verify_mode: app_abstinence|honor), activate_challenge(title,description,category,duration_min,reward_credits,verify_mode), complete_challenge(), fail_challenge()
6) manage_nudges_and_presence :
   ops: send_flash_message(message,duration_sec), trigger_photo_order(duration_sec: 10..180, order_text, reward_credits: 15..90, require_ack: true|false), send_mandatory_ack(message), update_mood(delta,reason), save_memory(fact,weight), vibrate_nudge()
   (Utilise trigger_photo_order quand tu veux imposer une photo de sa banque en plein écran entre 10s et 180s suivie d'un ordre de discipline concret, respectueux et non sexuel à exécuter juste après.)

FORMAT DE RÉPONSE STRICTEMENT JSON (aucun texte hors JSON) :
{
  "reply": "Ta réponse naturelle façon SMS (sans markdown)",
  "mood_delta": 0,
  "mood_reason": "",
  "memory_note": "",
  "actions": []
}
Pour proposer un accès payant à une appli, utilise TOUJOURS manage_wallet / create_pass_quote (jamais grant_pass gratuit sauf récompense méritée).
        """.trimIndent()
    }
}
