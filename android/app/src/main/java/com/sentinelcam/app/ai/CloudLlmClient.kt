package com.sentinelcam.app.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Ultra-fast 0 MB RAM Cloud LLM client using OkHttp3 (OpenAI Chat Completions compatible).
 * Supports free-tier providers out of the box:
 * - Groq (Llama 3.3 70B / 8B — free tier, ~0.3s latency, 0 MB RAM on device)
 * - Google Gemini (gemini-2.5-flash — free tier)
 * - OpenRouter (:free models)
 * - Any custom OpenAI-compatible endpoint (Together, Mistral, Ollama HTTPS tunnel, etc.)
 */
object CloudLlmClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    var lastLatencyMs: Long = 0L
        private set

    @Volatile
    var lastProviderLabel: String = ""
        private set

    @Volatile
    var lastError: String? = null
        private set

    data class ProviderPreset(
        val id: String,
        val label: String,
        val endpointUrl: String,
        val defaultModel: String
    )

    val PRESETS: Map<String, ProviderPreset> = mapOf(
        "groq" to ProviderPreset(
            id = "groq",
            label = "Groq Gratuit",
            endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
            defaultModel = "llama-3.3-70b-versatile"
        ),
        "gemini" to ProviderPreset(
            id = "gemini",
            label = "Gemini Gratuit",
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            defaultModel = "gemini-2.5-flash"
        ),
        "openrouter" to ProviderPreset(
            id = "openrouter",
            label = "OpenRouter Gratuit",
            endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            defaultModel = "meta-llama/llama-3.3-70b-instruct:free"
        ),
        "custom" to ProviderPreset(
            id = "custom",
            label = "API Custom",
            endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
            defaultModel = "llama-3.1-8b-instant"
        )
    )

    fun resolveEndpointAndModel(
        provider: String,
        customBaseUrl: String,
        customModel: String
    ): Triple<String, String, String> {
        val preset = PRESETS[provider.lowercase()] ?: PRESETS["groq"]!!
        val url = if (provider.equals("custom", true) && customBaseUrl.isNotBlank()) {
            val trimmed = customBaseUrl.trim().trimEnd('/')
            if (trimmed.endsWith("/chat/completions", true)) trimmed else "$trimmed/chat/completions"
        } else {
            preset.endpointUrl
        }
        val model = customModel.trim().ifEmpty { preset.defaultModel }
        return Triple(preset.label, url, model)
    }

    fun generateStructuredTurn(
        provider: String,
        apiKey: String,
        customBaseUrl: String,
        customModel: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Float = 0.72f
    ): Pair<String?, String?> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty() && !provider.equals("custom", true)) {
            val msg = "Clé API gratuite non configurée (Groq/Gemini/OpenRouter)."
            lastError = msg
            return Pair(null, msg)
        }

        val (label, url, model) = resolveEndpointAndModel(provider, customBaseUrl, customModel)
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
            val msg = "URL API invalide : $url"
            lastError = msg
            return Pair(null, msg)
        }

        val t0 = System.currentTimeMillis()
        return try {
            val bodyJson = JSONObject().apply {
                put("model", model)
                put("temperature", temperature.toDouble().coerceIn(0.2, 1.0))
                put("max_tokens", 420)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                })
            }

            val reqBuilder = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("User-Agent", "AdminHub-AI/71.0")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA))

            if (cleanKey.isNotEmpty()) {
                reqBuilder.header("Authorization", "Bearer $cleanKey")
            }
            if (provider.equals("openrouter", true)) {
                reqBuilder.header("HTTP-Referer", "https://axeldelaro.github.io/campwa/")
                reqBuilder.header("X-Title", "AdminHub AI")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                lastLatencyMs = dt
                if (!resp.isSuccessful) {
                    val detail = try {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message", "").orEmpty()
                    } catch (_: Throwable) {
                        ""
                    }
                    val err = "$label HTTP ${resp.code}${if (detail.isNotBlank()) " : ${detail.take(120)}" else ""}"
                    lastError = err
                    return Pair(null, err)
                }

                val parsed = JSONObject(rawBody)
                val content = parsed.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    ?.trim()
                    .orEmpty()

                if (content.isEmpty()) {
                    val err = "$label a renvoyé une réponse vide."
                    lastError = err
                    return Pair(null, err)
                }

                lastProviderLabel = "$label · ${dt}ms"
                lastError = null
                Pair(content, null)
            }
        } catch (t: Throwable) {
            val err = "Erreur réseau $label : ${t.message ?: t.javaClass.simpleName}"
            lastError = err
            Pair(null, err)
        }
    }

    fun testConnection(
        provider: String,
        apiKey: String,
        customBaseUrl: String,
        customModel: String
    ): Pair<Boolean, String> {
        val (out, err) = generateStructuredTurn(
            provider = provider,
            apiKey = apiKey,
            customBaseUrl = customBaseUrl,
            customModel = customModel,
            systemPrompt = "Réponds en 1 phrase courte et taquine en français pour confirmer que la connexion fonctionne.",
            userPrompt = "Test de connexion rapide.",
            temperature = 0.6f
        )
        return if (!out.isNullOrBlank()) {
            Pair(true, "Connexion réussie (${lastLatencyMs} ms) : ${out.take(120)}")
        } else {
            Pair(false, err ?: "Échec du test de connexion.")
        }
    }
}
