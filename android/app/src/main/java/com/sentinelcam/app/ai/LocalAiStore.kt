package com.sentinelcam.app.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent configuration, behavioral memory (7-day trust, mood, promises, notes),
 * chat transcript, and full decision journal for the 100% local Autonomous Human AI.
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

    var selectedModelId: String
        get() = prefs.getString(KEY_MODEL_ID, null)?.ifBlank { null }
            ?: LocalAiModelManager.getRecommendedModelId(appCtx)
        set(v) { prefs.edit().putString(KEY_MODEL_ID, v).apply() }

    var backendPreference: String
        get() = prefs.getString(KEY_BACKEND, "auto") ?: "auto"
        set(v) { prefs.edit().putString(KEY_BACKEND, v.lowercase()).apply() }

    var personality: String
        get() = prefs.getString(KEY_PERSONALITY, "humain") ?: "humain"
        set(v) { prefs.edit().putString(KEY_PERSONALITY, v.lowercase()).apply() }

    var customDirective: String
        get() = prefs.getString(KEY_DIRECTIVE, "") ?: ""
        set(v) { prefs.edit().putString(KEY_DIRECTIVE, v.take(1_200)).apply() }

    var checkIntervalSec: Int
        get() = prefs.getInt(KEY_CHECK_INTERVAL_SEC, 90).coerceIn(30, 600)
        set(v) { prefs.edit().putInt(KEY_CHECK_INTERVAL_SEC, v.coerceIn(30, 600)).apply() }

    var trustScore: Int
        get() = prefs.getInt(KEY_TRUST_SCORE, 65).coerceIn(0, 100)
        set(v) { prefs.edit().putInt(KEY_TRUST_SCORE, v.coerceIn(0, 100)).apply() }

    var mood: String
        get() = prefs.getString(KEY_MOOD, "calme") ?: "calme"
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
        role: String, // "user" | "ai" | "system"
        text: String,
        actionsSummary: String = "",
        usedLlm: Boolean = false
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

    fun buildFullStatusJson(): JSONObject {
        val modelJson = LocalAiModelManager.buildModelsStatusJson(appCtx)
        val notesArr = JSONArray()
        for (n in getMemoryNotes()) notesArr.put(n)

        return JSONObject().apply {
            put("enabled", enabled)
            put("autonomousLoopEnabled", autonomousLoopEnabled)
            put("allowFullControl", allowFullControl)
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
            put("engineState", LocalLlmEngine.engineState)
            put("loadedModelId", LocalLlmEngine.loadedModelId)
            put("activeBackend", LocalLlmEngine.activeBackend)
            put("lastLatencyMs", LocalLlmEngine.lastLatencyMs)
            put("lastTokensPerSec", LocalLlmEngine.lastTokensPerSec)
            if (!LocalLlmEngine.lastError.isNullOrBlank()) put("engineError", LocalLlmEngine.lastError)
            put("hardware", modelJson)
            put("ts", System.currentTimeMillis())
        }
    }

    companion object {
        private const val PREFS_NAME = "sentinel_local_ai_v70"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_AUTO_LOOP = "auto_loop"
        private const val KEY_FULL_CONTROL = "full_control"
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
