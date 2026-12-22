package com.sentinelcam.app.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent configuration, behavioral memory (trust, mood, promises, notes),
 * chat transcript, and decision journal for AdminHub AI (v71.0).
 * Supports 3 zero-OOM modes: instant_native (0 MB RAM), cloud_api (0 MB RAM), local_lite (Eco-RAM CPU).
 */
class LocalAiStore(context: Context) {

    private val appCtx = context.applicationContext
    private val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_ENABLED, v).apply() }

    var autonomousLoopEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_LOOP, true)
        set(v) { prefs.edit().putBoolean(KEY_AUTO_LOOP, v).apply() }

    var allowFullControl: Boolean
        get() = prefs.getBoolean(KEY_FULL_CONTROL, true)
        set(v) { prefs.edit().putBoolean(KEY_FULL_CONTROL, v).apply() }

    /**
     * "instant_native" (default — 0 MB RAM, instant, 100% offline)
     * "cloud_api"      (0 MB RAM, ~0.3s, Groq / Gemini / OpenRouter / Custom free tier)
     * "local_lite"     (Eco-RAM CPU on-device Qwen2.5 0.5B / SmolLM 135M / Qwen2.5 1.5B ekv1280)
     */
    var engineMode: String
        get() = prefs.getString(KEY_ENGINE_MODE, "instant_native") ?: "instant_native"
        set(v) {
            val clean = when (v.lowercase()) {
                "cloud_api", "local_lite", "instant_native" -> v.lowercase()
                else -> "instant_native"
            }
            prefs.edit().putString(KEY_ENGINE_MODE, clean).apply()
        }

    var aiName: String
        get() = prefs.getString(KEY_AI_NAME, "Chloé")?.trim().orEmpty().ifEmpty { "Chloé" }
        set(v) { prefs.edit().putString(KEY_AI_NAME, v.trim().take(24).ifEmpty { "Chloé" }).apply() }

    var cloudProvider: String
        get() = prefs.getString(KEY_CLOUD_PROVIDER, "groq") ?: "groq"
        set(v) { prefs.edit().putString(KEY_CLOUD_PROVIDER, v.lowercase().take(24)).apply() }

    var cloudApiKey: String
        get() = prefs.getString(KEY_CLOUD_API_KEY, "") ?: ""
        set(v) { prefs.edit().putString(KEY_CLOUD_API_KEY, v.trim().take(256)).apply() }

    var cloudModel: String
        get() = prefs.getString(KEY_CLOUD_MODEL, "") ?: ""
        set(v) { prefs.edit().putString(KEY_CLOUD_MODEL, v.trim().take(120)).apply() }

    var cloudBaseUrl: String
        get() = prefs.getString(KEY_CLOUD_BASE_URL, "") ?: ""
        set(v) { prefs.edit().putString(KEY_CLOUD_BASE_URL, v.trim().take(240)).apply() }

    var selectedModelId: String
        get() {
            val raw = prefs.getString(KEY_MODEL_ID, null)?.ifBlank { null }
            if (raw == null || raw == "phi4_mini_3_8b") {
                return LocalAiModelManager.getRecommendedModelId(appCtx)
            }
            return raw
        }
        set(v) { prefs.edit().putString(KEY_MODEL_ID, v).apply() }

    var backendPreference: String
        get() {
            val raw = prefs.getString(KEY_BACKEND, "cpu") ?: "cpu"
            return if (raw == "auto") "cpu" else raw
        }
        set(v) { prefs.edit().putString(KEY_BACKEND, v.lowercase()).apply() }

    var personality: String
        get() = prefs.getString(KEY_PERSONALITY, "girlfriend") ?: "girlfriend"
        set(v) { prefs.edit().putString(KEY_PERSONALITY, v.lowercase()).apply() }

    var customDirective: String
        get() = prefs.getString(KEY_DIRECTIVE, "") ?: ""
        set(v) { prefs.edit().putString(KEY_DIRECTIVE, v.take(1_200)).apply() }

    var checkIntervalSec: Int
        get() = prefs.getInt(KEY_CHECK_INTERVAL_SEC, 90).coerceIn(30, 600)
        set(v) { prefs.edit().putInt(KEY_CHECK_INTERVAL_SEC, v.coerceIn(30, 600)).apply() }

    var trustScore: Int
        get() = prefs.getInt(KEY_TRUST_SCORE, 72).coerceIn(0, 100)
        set(v) { prefs.edit().putInt(KEY_TRUST_SCORE, v.coerceIn(0, 100)).apply() }

    var mood: String
        get() = prefs.getString(KEY_MOOD, "taquine") ?: "taquine"
        set(v) { prefs.edit().putString(KEY_MOOD, v.take(32)).apply() }

    var lastEvaluationAtMs: Long
        get() = prefs.getLong(KEY_LAST_EVAL_MS, 0L)
        set(v) { prefs.edit().putLong(KEY_LAST_EVAL_MS, v).apply() }

    var activePromiseSummary: String
        get() = prefs.getString(KEY_PROMISE_SUMMARY, "") ?: ""
        set(v) { prefs.edit().putString(KEY_PROMISE_SUMMARY, v.take(240)).apply() }

    var activePromiseUntilMs: Long
        get() = prefs.getLong(KEY_PROMISE_UNTIL_MS, 0L)
        set(v) { prefs.edit().putLong(KEY_PROMISE_UNTIL_MS, v).apply() }

    var activePromiseAfterAction: String
        get() = prefs.getString(KEY_PROMISE_AFTER, "") ?: ""
        set(v) { prefs.edit().putString(KEY_PROMISE_AFTER, v.take(64)).apply() }

    fun setActivePromise(summary: String, durationMin: Int, afterAction: String) {
        val until = if (durationMin > 0) System.currentTimeMillis() + durationMin.coerceIn(1, 180) * 60_000L else 0L
        prefs.edit()
            .putString(KEY_PROMISE_SUMMARY, summary.take(240))
            .putLong(KEY_PROMISE_UNTIL_MS, until)
            .putString(KEY_PROMISE_AFTER, afterAction.take(64))
            .apply()
    }

    fun clearActivePromise() {
        prefs.edit()
            .remove(KEY_PROMISE_SUMMARY)
            .remove(KEY_PROMISE_UNTIL_MS)
            .remove(KEY_PROMISE_AFTER)
            .apply()
    }

    fun getMemoryNotes(): List<String> {
        val raw = prefs.getString(KEY_MEMORY_NOTES, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) list.add(s)
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun addMemoryNote(note: String) {
        val clean = note.trim().take(200)
        if (clean.length < 4) return
        val current = getMemoryNotes().toMutableList()
        if (current.any { it.equals(clean, ignoreCase = true) }) return
        current.add(clean)
        while (current.size > 16) current.removeAt(0)
        val arr = JSONArray()
        for (n in current) arr.put(n)
        prefs.edit().putString(KEY_MEMORY_NOTES, arr.toString()).apply()
    }

    fun clearMemoryNotes() {
        prefs.edit().putString(KEY_MEMORY_NOTES, "[]").apply()
    }

    fun getChatMessages(): JSONArray {
        val raw = prefs.getString(KEY_CHAT_MESSAGES, "[]") ?: "[]"
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    fun appendChatMessage(
        role: String,
        text: String,
        actionsSummary: String = "",
        usedLlm: Boolean = false,
        engineLabel: String = ""
    ) {
        val clean = text.trim().take(1_600)
        if (clean.isEmpty()) return
        val arr = getChatMessages()
        arr.put(JSONObject().apply {
            put("id", "ai_${System.currentTimeMillis()}_${(100..999).random()}")
            put("role", role)
            put("text", clean)
            if (actionsSummary.isNotBlank()) put("actionsSummary", actionsSummary.take(400))
            put("usedLlm", usedLlm)
            if (engineLabel.isNotBlank()) put("engineLabel", engineLabel.take(48))
            put("timestamp", System.currentTimeMillis())
        })
        val trimmed = JSONArray()
        val start = (arr.length() - 40).coerceAtLeast(0)
        for (i in start until arr.length()) {
            trimmed.put(arr.getJSONObject(i))
        }
        prefs.edit().putString(KEY_CHAT_MESSAGES, trimmed.toString()).apply()
    }

    fun clearChat() {
        prefs.edit().putString(KEY_CHAT_MESSAGES, "[]").apply()
    }

    fun getDecisions(): JSONArray {
        val raw = prefs.getString(KEY_DECISIONS, "[]") ?: "[]"
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    fun appendDecision(
        trigger: String,
        appName: String,
        reasoning: String,
        actionsExecuted: List<String>,
        usedLlm: Boolean
    ) {
        val arr = getDecisions()
        val list = ArrayList<JSONObject>()
        list.add(JSONObject().apply {
            put("id", "dec_${System.currentTimeMillis()}_${(100..999).random()}")
            put("timestamp", System.currentTimeMillis())
            put("trigger", trigger.take(48))
            put("appName", appName.take(64))
            put("reasoning", reasoning.take(360))
            put("actions", JSONArray(actionsExecuted))
            put("usedLlm", usedLlm)
        })
        val maxKeep = 49
        for (i in 0 until minOf(arr.length(), maxKeep)) {
            list.add(arr.getJSONObject(i))
        }
        val out = JSONArray()
        for (o in list) out.put(o)
        prefs.edit().putString(KEY_DECISIONS, out.toString()).apply()
    }

    fun clearDecisions() {
        prefs.edit().putString(KEY_DECISIONS, "[]").apply()
    }

    private fun maskApiKey(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return ""
        if (k.length <= 8) return "••••"
        return "${k.take(4)}••••${k.takeLast(4)}"
    }

    fun buildFullStatusJson(): JSONObject {
        val modelJson = LocalAiModelManager.buildModelsStatusJson(appCtx)
        val notesArr = JSONArray()
        for (n in getMemoryNotes()) notesArr.put(n)

        val effectiveEngineState = when (engineMode) {
            "instant_native" -> "ready"
            "cloud_api" -> if (cloudApiKey.isNotBlank() || cloudProvider == "custom") "ready" else "unloaded"
            else -> LocalLlmEngine.engineState
        }
        val effectiveBackend = when (engineMode) {
            "instant_native" -> "Instantané · 0 Mo RAM"
            "cloud_api" -> CloudLlmClient.lastProviderLabel.ifBlank {
                "${CloudLlmClient.PRESETS[cloudProvider]?.label ?: "Cloud"} · 0 Mo RAM"
            }
            else -> LocalLlmEngine.activeBackend.ifBlank { "CPU Eco-RAM" }
        }
        val effectiveLatency = when (engineMode) {
            "instant_native" -> 2L
            "cloud_api" -> CloudLlmClient.lastLatencyMs
            else -> LocalLlmEngine.lastLatencyMs
        }
        val effectiveError = when (engineMode) {
            "cloud_api" -> CloudLlmClient.lastError
            "local_lite" -> LocalLlmEngine.lastError
            else -> null
        }

        return JSONObject().apply {
            put("enabled", enabled)
            put("autonomousLoopEnabled", autonomousLoopEnabled)
            put("allowFullControl", allowFullControl)
            put("engineMode", engineMode)
            put("aiName", aiName)
            put("cloudProvider", cloudProvider)
            put("hasCloudApiKey", cloudApiKey.isNotBlank())
            put("cloudApiKeyHint", maskApiKey(cloudApiKey))
            put("cloudModel", cloudModel)
            put("cloudBaseUrl", cloudBaseUrl)
            put("selectedModelId", selectedModelId)
            put("backendPreference", backendPreference)
            put("personality", personality)
            put("customDirective", customDirective)
            put("checkIntervalSec", checkIntervalSec)
            put("trustScore", trustScore)
            put("mood", mood)
            put("lastEvaluationAtMs", lastEvaluationAtMs)
            put("activePromiseSummary", activePromiseSummary)
            put("activePromiseUntilMs", activePromiseUntilMs)
            put("activePromiseAfterAction", activePromiseAfterAction)
            put("memoryNotes", notesArr)
            put("chatMessages", getChatMessages())
            put("decisions", getDecisions())
            put("engineState", effectiveEngineState)
            put("loadedModelId", LocalLlmEngine.loadedModelId)
            put("activeBackend", effectiveBackend)
            put("lastLatencyMs", effectiveLatency)
            put("lastTokensPerSec", LocalLlmEngine.lastTokensPerSec)
            if (!effectiveError.isNullOrBlank()) put("engineError", effectiveError)
            put("hardware", modelJson)
            put("ts", System.currentTimeMillis())
        }
    }

    companion object {
        private const val PREFS_NAME = "sentinel_local_ai_v71"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_AUTO_LOOP = "auto_loop"
        private const val KEY_FULL_CONTROL = "full_control"
        private const val KEY_ENGINE_MODE = "engine_mode"
        private const val KEY_AI_NAME = "ai_name"
        private const val KEY_CLOUD_PROVIDER = "cloud_provider"
        private const val KEY_CLOUD_API_KEY = "cloud_api_key"
        private const val KEY_CLOUD_MODEL = "cloud_model"
        private const val KEY_CLOUD_BASE_URL = "cloud_base_url"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_BACKEND = "backend"
        private const val KEY_PERSONALITY = "personality"
        private const val KEY_DIRECTIVE = "custom_directive"
        private const val KEY_CHECK_INTERVAL_SEC = "check_interval_sec"
        private const val KEY_TRUST_SCORE = "trust_score"
        private const val KEY_MOOD = "mood"
        private const val KEY_LAST_EVAL_MS = "last_eval_ms"
        private const val KEY_PROMISE_SUMMARY = "promise_summary"
        private const val KEY_PROMISE_UNTIL_MS = "promise_until_ms"
        private const val KEY_PROMISE_AFTER = "promise_after"
        private const val KEY_MEMORY_NOTES = "memory_notes"
        private const val KEY_CHAT_MESSAGES = "chat_messages"
        private const val KEY_DECISIONS = "decisions"
    }
}
