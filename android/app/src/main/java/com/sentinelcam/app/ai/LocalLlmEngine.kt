package com.sentinelcam.app.ai

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 100% On-Device Local LLM Inference Engine powered by Google MediaPipe Tasks GenAI (0.10.35).
 * - Zero internet, zero API key, zero quota, zero external data transmission.
 * - Supports Snapdragon 8 Gen 3 Adreno GPU (OpenCL) with automatic seamless CPU XNNPACK fallback.
 * - Single dedicated worker thread prevents UI/service jank & serializes KV-cache cleanly.
 */
object LocalLlmEngine {

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SentinelLocalLlmWorker").apply { isDaemon = true }
    }

    private var inference: LlmInference? = null

    @Volatile
    var engineState: String = "unloaded" // unloaded | loading | ready | generating | error
        private set

    @Volatile
    var loadedModelId: String = ""
        private set

    @Volatile
    var activeBackend: String = ""
        private set

    @Volatile
    var lastLatencyMs: Long = 0L
        private set

    @Volatile
    var lastTokensPerSec: Double = 0.0
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun isReadyFor(modelId: String): Boolean =
        inference != null && loadedModelId == modelId && (engineState == "ready" || engineState == "generating")

    fun ensureLoaded(
        context: Context,
        modelId: String,
        backendPref: String = "auto",
        onStateChanged: () -> Unit = {}
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val spec = LocalAiModelManager.findSpec(modelId)
        val modelFile = LocalAiModelManager.getModelFile(appCtx, spec.id)
        if (!modelFile.exists() || modelFile.length() < 200L * 1024L * 1024L) {
            return Pair(false, "Modèle ${spec.name} non téléchargé.")
        }
        if (inference != null && loadedModelId == spec.id) {
            return Pair(true, "Modèle ${spec.name} déjà chargé ($activeBackend).")
        }

        val fut = worker.submit(Callable {
            loadInternal(appCtx, spec, modelFile, backendPref, onStateChanged)
        })
        return try {
            fut.get(90, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            engineState = "error"
            lastError = "Chargement expiré : ${t.message}"
            onStateChanged()
            Pair(false, lastError!!)
        }
    }

    fun unload(onStateChanged: () -> Unit = {}) {
        worker.execute {
            closeInternal()
            engineState = "unloaded"
            lastError = null
            onStateChanged()
        }
    }

    /**
     * Generates a single structured turn synchronously on the dedicated LLM thread.
     * Creates a clean short-lived session per call so KV-cache never drifts or overflows 24/7.
     */
    fun generateStructuredTurn(
        context: Context,
        modelId: String,
        backendPref: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Float = 0.55f,
        onStateChanged: () -> Unit = {}
    ): Pair<String?, String?> {
        val appCtx = context.applicationContext
        val spec = LocalAiModelManager.findSpec(modelId)
        val modelFile = LocalAiModelManager.getModelFile(appCtx, spec.id)
        if (!modelFile.exists() || modelFile.length() < 200L * 1024L * 1024L) {
            return Pair(null, "Modèle ${spec.name} non téléchargé.")
        }

        val fut = worker.submit(Callable {
            if (inference == null || loadedModelId != spec.id) {
                val (ok, err) = loadInternal(appCtx, spec, modelFile, backendPref, onStateChanged)
                if (!ok) return@Callable Pair<String?, String?>(null, err)
            }
            val llm = inference ?: return@Callable Pair<String?, String?>(null, "Moteur LLM non initialisé.")
            val formatted = formatPrompt(spec.promptFormat, systemPrompt, userPrompt)
            engineState = "generating"
            lastError = null
            onStateChanged()
            val t0 = System.currentTimeMillis()
            var session: LlmInferenceSession? = null
            try {
                val sessOpts = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                    .setTopK(40)
                    .setTopP(0.92f)
                    .setTemperature(temperature.coerceIn(0.15f, 0.95f))
                    .build()
                session = LlmInferenceSession.createFromOptions(llm, sessOpts)
                session.addQueryChunk(formatted)
                val raw = session.generateResponse()?.trim().orEmpty()
                val dtMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                lastLatencyMs = dtMs
                val approxTokens = (raw.length / 3.7).coerceAtLeast(1.0)
                lastTokensPerSec = Math.round((approxTokens / (dtMs / 1000.0)) * 10.0) / 10.0
                engineState = "ready"
                onStateChanged()
                Pair(raw, null)
            } catch (t: Throwable) {
                engineState = if (inference != null) "ready" else "error"
                lastError = "Inférence échouée : ${t.message ?: t.javaClass.simpleName}"
                onStateChanged()
                Pair(null, lastError)
            } finally {
                try { session?.close() } catch (_: Throwable) {}
            }
        })

        return try {
            fut.get(120, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            engineState = if (inference != null) "ready" else "error"
            lastError = "Délai d’inférence dépassé."
            onStateChanged()
            Pair(null, lastError)
        }
    }

    private fun loadInternal(
        appCtx: Context,
        spec: LocalAiModelManager.LocalModelSpec,
        modelFile: File,
        backendPref: String,
        onStateChanged: () -> Unit
    ): Pair<Boolean, String> {
        closeInternal()
        engineState = "loading"
        lastError = null
        onStateChanged()

        val tryOrder: List<Pair<String, LlmInference.Backend>> = when (backendPref.lowercase()) {
            "cpu" -> listOf("CPU" to LlmInference.Backend.CPU)
            "gpu" -> listOf("GPU" to LlmInference.Backend.GPU, "CPU" to LlmInference.Backend.CPU)
            else -> {
                // Q8 multi-prefill .task bundles run reliably on CPU XNNPACK and may also work on Adreno GPU
                listOf("GPU" to LlmInference.Backend.GPU, "CPU" to LlmInference.Backend.CPU)
            }
        }

        var lastEx: Throwable? = null
        for ((label, backend) in tryOrder) {
            try {
                val opts = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelFile.absolutePath)
                    .setMaxTokens(2048)
                    .setMaxTopK(64)
                    .setPreferredBackend(backend)
                    .build()
                val created = LlmInference.createFromOptions(appCtx, opts)
                inference = created
                loadedModelId = spec.id
                activeBackend = label
                engineState = "ready"
                lastError = null
                onStateChanged()
                return Pair(true, "${spec.name} chargé ($label).")
            } catch (t: Throwable) {
                lastEx = t
            }
        }

        closeInternal()
        engineState = "error"
        lastError = "Impossible de charger ${spec.name} : ${lastEx?.message ?: "erreur native"}"
        onStateChanged()
        return Pair(false, lastError!!)
    }

    private fun closeInternal() {
        try { inference?.close() } catch (_: Throwable) {}
        inference = null
        loadedModelId = ""
        activeBackend = ""
    }

    private fun formatPrompt(format: String, systemPrompt: String, userPrompt: String): String {
        return when (format) {
            "phi4" -> buildString {
                append("<|system|>\n")
                append(systemPrompt.trim())
                append("<|end|>\n<|user|>\n")
                append(userPrompt.trim())
                append("<|end|>\n<|assistant|>\n")
            }
            else -> buildString {
                append("<|im_start|>system\n")
                append(systemPrompt.trim())
                append("<|im_end|>\n<|im_start|>user\n")
                append(userPrompt.trim())
                append("<|im_end|>\n<|im_start|>assistant\n")
            }
        }
    }
}
