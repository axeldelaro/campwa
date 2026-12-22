package com.sentinelcam.app.ai

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Eco-RAM On-Device Local LLM Inference Engine (MediaPipe Tasks GenAI 0.10.35).
 * - Defaults to CPU XNNPACK (avoids OpenCL GPU 2.5x RAM duplication crashes on HyperOS/Android).
 * - Compact maxTokens=1024 KV buffer + pre-load free-RAM safety check + idle auto-unload.
 */
@Suppress("DEPRECATION")
object LocalLlmEngine {

    private const val IDLE_AUTO_UNLOAD_MS = 4L * 60_000L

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

    @Volatile
    private var lastUsedAtMs: Long = 0L

    fun isReadyFor(modelId: String): Boolean =
        inference != null && loadedModelId == modelId && (engineState == "ready" || engineState == "generating")

    /**
     * Frees native LLM RAM automatically after 4 minutes of inactivity or if phone free RAM is low.
     */
    fun maybeAutoUnloadIfIdle(context: Context, onStateChanged: () -> Unit = {}) {
        if (inference == null || engineState == "loading" || engineState == "generating") return
        val idleMs = System.currentTimeMillis() - lastUsedAtMs
        val availGb = LocalAiModelManager.readAvailableRamGb(context)
        if (idleMs >= IDLE_AUTO_UNLOAD_MS || availGb < 1.2) {
            unload(onStateChanged)
        }
    }

    fun ensureLoaded(
        context: Context,
        modelId: String,
        backendPref: String = "cpu",
        onStateChanged: () -> Unit = {}
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val spec = LocalAiModelManager.findSpec(modelId)
        val modelFile = LocalAiModelManager.getModelFile(appCtx, spec.id)
        if (!modelFile.exists() || modelFile.length() < spec.minValidBytes) {
            return Pair(false, "Modèle ${spec.name} non téléchargé.")
        }
        if (inference != null && loadedModelId == spec.id) {
            lastUsedAtMs = System.currentTimeMillis()
            return Pair(true, "Modèle ${spec.name} déjà chargé ($activeBackend).")
        }

        val availGb = LocalAiModelManager.readAvailableRamGb(appCtx)
        if (availGb < spec.minFreeRamGb) {
            lastError = "RAM libre insuffisante (${availGb} Go dispo, ${spec.minFreeRamGb} Go conseillés pour ${spec.name}). Utilise le Mode Instantané (0 Mo RAM) ou Cloud Gratuit (0 Mo RAM) !"
            engineState = "error"
            onStateChanged()
            return Pair(false, lastError!!)
        }

        val fut = worker.submit(Callable {
            loadInternal(appCtx, spec, modelFile, backendPref, onStateChanged)
        })
        return try {
            fut.get(60, TimeUnit.SECONDS)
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

    fun generateStructuredTurn(
        context: Context,
        modelId: String,
        backendPref: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Float = 0.65f,
        onStateChanged: () -> Unit = {}
    ): Pair<String?, String?> {
        val appCtx = context.applicationContext
        val spec = LocalAiModelManager.findSpec(modelId)
        val modelFile = LocalAiModelManager.getModelFile(appCtx, spec.id)
        if (!modelFile.exists() || modelFile.length() < spec.minValidBytes) {
            return Pair(null, "Modèle ${spec.name} non téléchargé.")
        }

        val fut = worker.submit(Callable {
            if (inference == null || loadedModelId != spec.id) {
                val availGb = LocalAiModelManager.readAvailableRamGb(appCtx)
                if (availGb < spec.minFreeRamGb) {
                    val msg = "RAM libre trop basse (${availGb} Go) — bascule instantanée 0 Mo RAM."
                    lastError = msg
                    return@Callable Pair<String?, String?>(null, msg)
                }
                val (ok, err) = loadInternal(appCtx, spec, modelFile, backendPref, onStateChanged)
                if (!ok) return@Callable Pair<String?, String?>(null, err)
            }
            val llm = inference ?: return@Callable Pair<String?, String?>(null, "Moteur LLM non initialisé.")
            val formatted = formatPrompt(spec.promptFormat, systemPrompt, userPrompt)
            engineState = "generating"
            lastError = null
            lastUsedAtMs = System.currentTimeMillis()
            onStateChanged()
            val t0 = System.currentTimeMillis()
            var session: LlmInferenceSession? = null
            try {
                val sessOpts = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                    .setTopK(36)
                    .setTopP(0.92f)
                    .setTemperature(temperature.coerceIn(0.2f, 0.95f))
                    .build()
                session = LlmInferenceSession.createFromOptions(llm, sessOpts)
                session.addQueryChunk(formatted)
                val raw = session.generateResponse()?.trim().orEmpty()
                val dtMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                lastLatencyMs = dtMs
                lastUsedAtMs = System.currentTimeMillis()
                val approxTokens = (raw.length / 3.7).coerceAtLeast(1.0)
                lastTokensPerSec = Math.round((approxTokens / (dtMs / 1000.0)) * 10.0) / 10.0
                engineState = "ready"
                onStateChanged()
                Pair(raw, null)
            } catch (t: OutOfMemoryError) {
                closeInternal()
                engineState = "error"
                lastError = "RAM saturée — modèle déchargé automatiquement."
                onStateChanged()
                Pair(null, lastError)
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
            fut.get(45, TimeUnit.SECONDS)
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

        // Default to CPU XNNPACK to prevent Adreno OpenCL 2.5x RAM spike / HyperOS OOM kills!
        val tryOrder: List<Pair<String, LlmInference.Backend>> = when (backendPref.lowercase()) {
            "gpu" -> listOf("GPU" to LlmInference.Backend.GPU, "CPU" to LlmInference.Backend.CPU)
            else -> listOf("CPU" to LlmInference.Backend.CPU)
        }

        var lastEx: Throwable? = null
        for ((label, backend) in tryOrder) {
            try {
                val opts = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelFile.absolutePath)
                    .setMaxTokens(1024)
                    .setMaxTopK(48)
                    .setPreferredBackend(backend)
                    .build()
                val created = LlmInference.createFromOptions(appCtx, opts)
                inference = created
                loadedModelId = spec.id
                activeBackend = "$label Eco-RAM"
                engineState = "ready"
                lastUsedAtMs = System.currentTimeMillis()
                lastError = null
                onStateChanged()
                return Pair(true, "${spec.name} chargé ($label Eco-RAM).")
            } catch (oom: OutOfMemoryError) {
                lastEx = oom
                closeInternal()
            } catch (t: Throwable) {
                lastEx = t
                closeInternal()
            }
        }

        closeInternal()
        engineState = "error"
        lastError = "RAM insuffisante ou erreur native : ${lastEx?.message ?: "OOM"} (utilise Mode Instantané ou Cloud 0 Mo RAM)"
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
        return buildString {
            append("<|im_start|>system\n")
            append(systemPrompt.trim())
            append("<|im_end|>\n<|im_start|>user\n")
            append(userPrompt.trim())
            append("<|im_end|>\n<|im_start|>assistant\n")
        }
    }
}
