package com.sentinelcam.app.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages 100% free, ungated, ultra-lightweight on-device LLM .task bundles (v71.0 Eco-RAM).
 * Uses compact ekv1280 bundles (< 530 MB default) so Android/HyperOS never hits per-process OOM.
 */
object LocalAiModelManager {

    data class LocalModelSpec(
        val id: String,
        val name: String,
        val subtitle: String,
        val fileName: String,
        val downloadUrl: String,
        val expectedBytes: Long,
        val minValidBytes: Long,
        val promptFormat: String, // "chatml"
        val minFreeRamGb: Double,
        val badge: String
    )

    const val MODEL_QWEN25_0_5B = "qwen25_0_5b"
    const val MODEL_SMOLLM_135M = "smollm_135m"
    const val MODEL_QWEN25_1_5B = "qwen25_1_5b"

    val CATALOG: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = MODEL_QWEN25_0_5B,
            name = "Qwen2.5 0.5B Express (Eco-RAM)",
            subtitle = "521 Mo · Recommandé hors-ligne : charge en ~1,5s, ~700 Mo RAM CPU (Apache 2.0)",
            fileName = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            expectedBytes = 546_603_008L,
            minValidBytes = 400L * 1024L * 1024L,
            promptFormat = "chatml",
            minFreeRamGb = 1.6,
            badge = "521 Mo · Rapide"
        ),
        LocalModelSpec(
            id = MODEL_SMOLLM_135M,
            name = "SmolLM 135M Ultra-Plume",
            subtitle = "159 Mo · Micro-modèle < 300 Mo RAM, démarre en < 1s sur tout téléphone (Apache 2.0)",
            fileName = "SmolLM-135M-Instruct_multi-prefill-seq_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/SmolLM-135M-Instruct/resolve/main/SmolLM-135M-Instruct_multi-prefill-seq_q8_ekv1280.task",
            expectedBytes = 166_723_584L,
            minValidBytes = 100L * 1024L * 1024L,
            promptFormat = "chatml",
            minFreeRamGb = 0.8,
            badge = "159 Mo · Plume"
        ),
        LocalModelSpec(
            id = MODEL_QWEN25_1_5B,
            name = "Qwen2.5 1.5B Eco-KV (Avancé)",
            subtitle = "1,52 Go · Version allégée ekv1280 (CPU recommandé, ~2,1 Go RAM libre requis)",
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            expectedBytes = 1_597_931_520L,
            minValidBytes = 1_100L * 1024L * 1024L,
            promptFormat = "chatml",
            minFreeRamGb = 2.8,
            badge = "1,52 Go · FR+"
        )
    )

    private val dlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SentinelAiModelDl").apply { isDaemon = true }
    }

    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    var isDownloading: Boolean = false
        private set

    @Volatile
    var downloadingModelId: String = ""
        private set

    @Volatile
    var downloadProgressPct: Int = 0
        private set

    @Volatile
    var downloadedBytes: Long = 0L
        private set

    @Volatile
    var totalBytes: Long = 0L
        private set

    @Volatile
    var downloadSpeedMbSec: Double = 0.0
        private set

    @Volatile
    var lastDownloadError: String? = null
        private set

    fun findSpec(modelId: String): LocalModelSpec {
        return CATALOG.firstOrNull { it.id == modelId } ?: CATALOG.first()
    }

    fun getModelsDir(context: Context): File {
        val base = context.applicationContext.getExternalFilesDir("ai_models")
            ?: File(context.applicationContext.filesDir, "ai_models")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun getModelFile(context: Context, modelId: String): File {
        val spec = findSpec(modelId)
        return File(getModelsDir(context), spec.fileName)
    }

    fun getPartFile(context: Context, modelId: String): File {
        val spec = findSpec(modelId)
        return File(getModelsDir(context), "${spec.fileName}.part")
    }

    fun isModelDownloaded(context: Context, modelId: String): Boolean {
        val spec = findSpec(modelId)
        val f = getModelFile(context, spec.id)
        return f.exists() && f.isFile && f.length() >= spec.minValidBytes
    }

    fun getAnyDownloadedModelId(context: Context, preferredId: String): String? {
        if (isModelDownloaded(context, preferredId)) return preferredId
        return CATALOG.firstOrNull { isModelDownloaded(context, it.id) }?.id
    }

    fun getRecommendedModelId(context: Context): String {
        val availGb = readAvailableRamGb(context)
        return if (availGb < 1.8) MODEL_SMOLLM_135M else MODEL_QWEN25_0_5B
    }

    /**
     * Cleans up obsolete heavy v70.0 Phi-4 3.8B / ekv4096 files if present to free storage.
     */
    fun cleanupLegacyHeavyModels(context: Context): Int {
        var deleted = 0
        try {
            val dir = getModelsDir(context)
            dir.listFiles()?.forEach { f ->
                val n = f.name
                if (n.contains("Phi-4", ignoreCase = true) || n.contains("ekv4096", ignoreCase = true)) {
                    if (f.delete()) deleted++
                }
            }
        } catch (_: Throwable) {
        }
        return deleted
    }

    fun readTotalRamGb(context: Context): Int {
        return try {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            ((mi.totalMem + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(2)
        } catch (_: Throwable) {
            8
        }
    }

    fun readAvailableRamGb(context: Context): Double {
        return try {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            Math.round((mi.availMem.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 10.0) / 10.0
        } catch (_: Throwable) {
            4.0
        }
    }

    fun readFreeStorageGb(context: Context): Double {
        return try {
            val dir = getModelsDir(context)
            val stat = StatFs(dir.absolutePath)
            val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
            Math.round((freeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 10.0) / 10.0
        } catch (_: Throwable) {
            10.0
        }
    }

    fun startDownload(
        context: Context,
        modelId: String,
        onStateChanged: () -> Unit = {}
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val spec = findSpec(modelId)
        if (isModelDownloaded(appCtx, spec.id)) {
            return Pair(true, "${spec.name} est déjà présent sur l’appareil.")
        }
        if (isDownloading) {
            return Pair(false, "Un téléchargement de modèle est déjà en cours ($downloadingModelId).")
        }
        val freeGb = readFreeStorageGb(appCtx)
        val needGb = (spec.expectedBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) + 0.3
        if (freeGb < needGb) {
            lastDownloadError = "Espace libre insuffisant (${freeGb} Go disponibles, ${String.format("%.1f", needGb)} Go requis)."
            return Pair(false, lastDownloadError!!)
        }

        cancelRequested.set(false)
        isDownloading = true
        downloadingModelId = spec.id
        lastDownloadError = null
        downloadProgressPct = 0
        downloadedBytes = 0L
        totalBytes = spec.expectedBytes
        downloadSpeedMbSec = 0.0
        onStateChanged()

        dlExecutor.execute {
            val destFile = getModelFile(appCtx, spec.id)
            val partFile = getPartFile(appCtx, spec.id)
            try {
                var resumeFrom = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
                val conn = openRedirectedConnection(spec.downloadUrl, resumeFrom)
                try {
                    val code = conn.responseCode
                    if (code == 416) {
                        partFile.delete()
                        conn.disconnect()
                        throw IllegalStateException("Reprise expirée — relancez le téléchargement.")
                    }
                    if (code !in 200..299) {
                        throw IllegalStateException("Serveur HuggingFace HTTP $code.")
                    }
                    val appendMode = (code == 206 && resumeFrom > 0L)
                    if (!appendMode) {
                        resumeFrom = 0L
                        if (partFile.exists()) partFile.delete()
                    }
                    val contentLen = conn.contentLengthLong
                    val expectedTotal = if (contentLen > 0L) resumeFrom + contentLen else spec.expectedBytes
                    totalBytes = expectedTotal
                    downloadedBytes = resumeFrom

                    val startTimeMs = System.currentTimeMillis()
                    var sessionBytes = 0L
                    var lastNotifyMs = 0L

                    BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                        FileOutputStream(partFile, appendMode).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelRequested.get()) {
                                    throw InterruptedException("Téléchargement annulé.")
                                }
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                downloadedBytes += n
                                sessionBytes += n

                                val now = System.currentTimeMillis()
                                if (now - lastNotifyMs >= 650L) {
                                    lastNotifyMs = now
                                    val elapsedSec = ((now - startTimeMs).coerceAtLeast(200L)) / 1000.0
                                    downloadSpeedMbSec = Math.round(((sessionBytes / (1024.0 * 1024.0)) / elapsedSec) * 10.0) / 10.0
                                    downloadProgressPct = if (expectedTotal > 0L) {
                                        ((downloadedBytes * 100L) / expectedTotal).toInt().coerceIn(0, 99)
                                    } else {
                                        0
                                    }
                                    onStateChanged()
                                }
                            }
                            output.flush()
                        }
                    }

                    if (partFile.length() < spec.minValidBytes) {
                        partFile.delete()
                        throw IllegalStateException("Fichier téléchargé incomplet (${partFile.length()} octets).")
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!partFile.renameTo(destFile)) {
                        partFile.copyTo(destFile, overwrite = true)
                        partFile.delete()
                    }
                    downloadProgressPct = 100
                    lastDownloadError = null
                } finally {
                    try { conn.disconnect() } catch (_: Throwable) {}
                }
            } catch (ie: InterruptedException) {
                lastDownloadError = "Téléchargement mis en pause (reprise possible)."
            } catch (t: Throwable) {
                lastDownloadError = "Échec téléchargement : ${t.message ?: t.javaClass.simpleName}"
            } finally {
                isDownloading = false
                downloadingModelId = ""
                downloadSpeedMbSec = 0.0
                onStateChanged()
            }
        }
        return Pair(true, "Téléchargement de ${spec.name} démarré…")
    }

    fun cancelDownload() {
        cancelRequested.set(true)
    }

    fun deleteModel(context: Context, modelId: String): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        if (isDownloading && downloadingModelId == modelId) {
            cancelDownload()
        }
        if (LocalLlmEngine.loadedModelId == modelId) {
            LocalLlmEngine.unload()
        }
        val f = getModelFile(appCtx, modelId)
        val p = getPartFile(appCtx, modelId)
        val ok1 = !f.exists() || f.delete()
        val ok2 = !p.exists() || p.delete()
        return if (ok1 && ok2) {
            Pair(true, "Modèle supprimé du stockage.")
        } else {
            Pair(false, "Impossible de supprimer le fichier modèle.")
        }
    }

    private fun openRedirectedConnection(startUrl: String, resumeOffset: Long): HttpURLConnection {
        var urlStr = startUrl
        var hops = 0
        while (hops < 8) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "AdminHub-LocalAI-Android/71.0")
                if (resumeOffset > 0L) {
                    setRequestProperty("Range", "bytes=$resumeOffset-")
                }
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirection invalide ($code).")
                urlStr = if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) {
                    loc
                } else {
                    URL(URL(urlStr), loc).toString()
                }
                hops++
                continue
            }
            return conn
        }
        throw IllegalStateException("Trop de redirections HuggingFace.")
    }

    fun buildModelsStatusJson(context: Context): JSONObject {
        val appCtx = context.applicationContext
        val arr = JSONArray()
        for (spec in CATALOG) {
            val f = getModelFile(appCtx, spec.id)
            val part = getPartFile(appCtx, spec.id)
            val downloaded = isModelDownloaded(appCtx, spec.id)
            arr.put(JSONObject().apply {
                put("id", spec.id)
                put("name", spec.name)
                put("subtitle", spec.subtitle)
                put("badge", spec.badge)
                put("expectedMb", (spec.expectedBytes / (1024L * 1024L)).toInt())
                put("minRamGb", Math.ceil(spec.minFreeRamGb).toInt())
                put("downloaded", downloaded)
                put("sizeMb", if (downloaded) (f.length() / (1024L * 1024L)).toInt() else 0)
                put("partialMb", if (!downloaded && part.exists()) (part.length() / (1024L * 1024L)).toInt() else 0)
            })
        }
        return JSONObject().apply {
            put("models", arr)
            put("recommendedModelId", getRecommendedModelId(appCtx))
            put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("totalRamGb", readTotalRamGb(appCtx))
            put("availableRamGb", readAvailableRamGb(appCtx))
            put("freeStorageGb", readFreeStorageGb(appCtx))
            put("isDownloading", isDownloading)
            put("downloadingModelId", downloadingModelId)
            put("downloadProgressPct", downloadProgressPct)
            put("downloadedMb", (downloadedBytes / (1024L * 1024L)).toInt())
            put("totalMb", (totalBytes / (1024L * 1024L)).toInt())
            put("downloadSpeedMbSec", downloadSpeedMbSec)
            if (!lastDownloadError.isNullOrBlank()) put("downloadError", lastDownloadError)
        }
    }
}
