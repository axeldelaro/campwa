package com.sentinelcam.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Base64
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * #26: Blackbox Offline Audio & Camera Clip Recorder:
 * - Records short encrypted/private clips (`10s`..`60s`) into `filesDir/blackbox_vault/`
 *   even when 4G/5G signal is too weak for continuous live WebRTC streaming.
 * - Clips are retrievable over P2P RTCDataChannel or chunked E2EE signaling.
 */
object BlackboxRecorderHelper {

    private val lock = Any()
    private const val MAX_CLIPS = 25

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    var activeMode: String = "audio"
        private set

    @Volatile
    var activeStartedAt: Long = 0L
        private set

    @Volatile
    var activeTargetEndAt: Long = 0L
        private set

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var activeRecorder: MediaRecorder? = null
    private var activeCamera: CameraDevice? = null
    private var activeSession: CameraCaptureSession? = null
    private var activeOutputFile: File? = null
    private var activeClipId: String? = null
    private var stopRunnable: Runnable? = null
    private var onCompleteCallback: (() -> Unit)? = null

    private fun ensureHandler(): Handler {
        var h = workerHandler
        if (h != null) return h
        val t = HandlerThread("SentinelBlackboxWorker").apply { start() }
        workerThread = t
        h = Handler(t.looper)
        workerHandler = h
        return h
    }

    private fun getVaultDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "blackbox_vault")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getIndexFile(context: Context): File {
        return File(getVaultDir(context), "index.json")
    }

    private fun readIndex(context: Context): JSONArray {
        return try {
            val f = getIndexFile(context)
            if (!f.exists()) JSONArray() else JSONArray(f.readText())
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun writeIndex(context: Context, arr: JSONArray) {
        try {
            getIndexFile(context).writeText(arr.toString())
        } catch (_: Throwable) {
        }
    }

    fun buildStatusJson(context: Context, requestId: String = "", error: String? = null): JSONObject {
        pruneOldClips(context)
        synchronized(lock) {
            val dir = getVaultDir(context)
            val raw = readIndex(context)
            val kept = JSONArray()
            val items = JSONArray()
            for (i in 0 until raw.length()) {
                val o = raw.optJSONObject(i) ?: continue
                val f = File(dir, o.optString("file", ""))
                if (!f.exists() || f.length() <= 0L) continue
                kept.put(o)
                items.put(
                    JSONObject().apply {
                        put("id", o.optString("id"))
                        put("mode", o.optString("mode", "audio"))
                        put("mimeType", o.optString("mimeType", "audio/mp4"))
                        put("startedAt", o.optLong("startedAt", f.lastModified()))
                        put("durationSec", o.optInt("durationSec", 15))
                        put("sizeBytes", f.length())
                    }
                )
            }
            if (kept.length() != raw.length()) writeIndex(context, kept)
            return JSONObject().apply {
                put("type", "DATA_RECORDINGS")
                put("requestId", requestId)
                put("items", items)
                put("isRecording", isRecording)
                put("activeMode", activeMode)
                put("activeStartedAt", activeStartedAt)
                put("activeTargetEndAt", activeTargetEndAt)
                if (!error.isNullOrBlank()) put("error", error)
                put("ts", System.currentTimeMillis())
            }
        }
    }

    fun startRecording(
        context: Context,
        mode: String,
        durationSec: Int,
        facing: String = "front",
        onChanged: () -> Unit
    ): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val safeSec = durationSec.coerceIn(10, 90)
        val cleanMode = if (mode == "video") "video" else "audio"

        val hasMic = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            return Pair(false, "Autorisation Microphone manquante sur l’appareil.")
        }
        if (cleanMode == "video") {
            val hasCam = ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasCam) {
                return Pair(false, "Autorisation Caméra manquante sur l’appareil.")
            }
        }

        synchronized(lock) {
            if (isRecording) {
                return Pair(false, "Un enregistrement boîte noire est déjà en cours.")
            }
            pruneOldClipsLocked(appCtx)
            val id = "bb_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}"
            val ext = if (cleanMode == "video") "mp4" else "m4a"
            val outFile = File(getVaultDir(appCtx), "$id.$ext")
            activeClipId = id
            activeOutputFile = outFile
            activeMode = cleanMode
            activeStartedAt = System.currentTimeMillis()
            activeTargetEndAt = activeStartedAt + safeSec * 1000L
            isRecording = true
            onCompleteCallback = onChanged

            if (cleanMode == "audio") {
                val ok = startAudioRecorderLocked(appCtx, outFile, safeSec)
                if (!ok.first) {
                    resetActiveStateLocked(deletePartial = true)
                    return ok
                }
            } else {
                startVideoRecorderAsync(appCtx, outFile, facing, safeSec)
            }
        }
        onChanged()
        return Pair(true, null)
    }

    private fun createMediaRecorder(context: Context): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun startAudioRecorderLocked(
        context: Context,
        outFile: File,
        durationSec: Int
    ): Pair<Boolean, String?> {
        return try {
            val rec = createMediaRecorder(context).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(32_000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            activeRecorder = rec
            val h = ensureHandler()
            val stopTask = Runnable { stopRecording(context) }
            stopRunnable = stopTask
            h.postDelayed(stopTask, durationSec * 1000L)
            Pair(true, null)
        } catch (t: Throwable) {
            Pair(false, "Échec démarrage micro : ${t.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startVideoRecorderAsync(
        context: Context,
        outFile: File,
        facing: String,
        durationSec: Int
    ) {
        val h = ensureHandler()
        h.post {
            try {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val wantLens = if (facing == "back") {
                    CameraCharacteristics.LENS_FACING_BACK
                } else {
                    CameraCharacteristics.LENS_FACING_FRONT
                }
                var camId: String? = null
                var sensorOrientation = 90
                for (id in cm.cameraIdList) {
                    val chars = cm.getCameraCharacteristics(id)
                    if (chars.get(CameraCharacteristics.LENS_FACING) == wantLens) {
                        camId = id
                        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                        break
                    }
                }
                if (camId == null) camId = cm.cameraIdList.firstOrNull()
                if (camId == null) {
                    synchronized(lock) { resetActiveStateLocked(deletePartial = true) }
                    onCompleteCallback?.invoke()
                    return@post
                }

                val rec = createMediaRecorder(context).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setVideoSource(MediaRecorder.VideoSource.SURFACE)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setOutputFile(outFile.absolutePath)
                    setVideoEncodingBitRate(680_000)
                    setVideoFrameRate(20)
                    setVideoSize(640, 480)
                    setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(64_000)
                    setAudioSamplingRate(32_000)
                    setOrientationHint(sensorOrientation)
                    prepare()
                }
                synchronized(lock) { activeRecorder = rec }

                cm.openCamera(
                    camId,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            synchronized(lock) {
                                if (!isRecording) {
                                    try { camera.close() } catch (_: Throwable) {}
                                    return
                                }
                                activeCamera = camera
                            }
                            try {
                                val surface = rec.surface
                                val reqBuilder =
                                    camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                        addTarget(surface)
                                    }
                                @Suppress("DEPRECATION")
                                camera.createCaptureSession(
                                    listOf(surface),
                                    object : CameraCaptureSession.StateCallback() {
                                        override fun onConfigured(session: CameraCaptureSession) {
                                            synchronized(lock) {
                                                if (!isRecording) {
                                                    try { session.close() } catch (_: Throwable) {}
                                                    return
                                                }
                                                activeSession = session
                                                try {
                                                    session.setRepeatingRequest(
                                                        reqBuilder.build(),
                                                        null,
                                                        h
                                                    )
                                                    rec.start()
                                                    val stopTask = Runnable { stopRecording(context) }
                                                    stopRunnable = stopTask
                                                    h.postDelayed(stopTask, durationSec * 1000L)
                                                } catch (_: Throwable) {
                                                    resetActiveStateLocked(deletePartial = true)
                                                    onCompleteCallback?.invoke()
                                                }
                                            }
                                        }

                                        override fun onConfigureFailed(session: CameraCaptureSession) {
                                            synchronized(lock) { resetActiveStateLocked(deletePartial = true) }
                                            onCompleteCallback?.invoke()
                                        }
                                    },
                                    h
                                )
                            } catch (_: Throwable) {
                                synchronized(lock) { resetActiveStateLocked(deletePartial = true) }
                                onCompleteCallback?.invoke()
                            }
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            stopRecording(context)
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            synchronized(lock) { resetActiveStateLocked(deletePartial = true) }
                            onCompleteCallback?.invoke()
                        }
                    },
                    h
                )
            } catch (_: Throwable) {
                synchronized(lock) { resetActiveStateLocked(deletePartial = true) }
                onCompleteCallback?.invoke()
            }
        }
    }

    fun stopRecording(context: Context) {
        val cb: (() -> Unit)?
        synchronized(lock) {
            if (!isRecording) return
            val id = activeClipId
            val file = activeOutputFile
            val mode = activeMode
            val started = activeStartedAt
            val elapsedSec = ((System.currentTimeMillis() - started) / 1000L).toInt().coerceAtLeast(1)
            cb = onCompleteCallback
            resetActiveStateLocked(deletePartial = false)

            if (id != null && file != null && file.exists() && file.length() > 512L) {
                val entry = JSONObject().apply {
                    put("id", id)
                    put("mode", mode)
                    put("mimeType", if (mode == "video") "video/mp4" else "audio/mp4")
                    put("file", file.name)
                    put("startedAt", started)
                    put("durationSec", elapsedSec)
                }
                val prev = readIndex(context)
                val next = JSONArray().apply {
                    put(entry)
                    for (i in 0 until minOf(prev.length(), MAX_CLIPS - 1)) {
                        prev.optJSONObject(i)?.let { put(it) }
                    }
                    // Delete pruned old files beyond MAX_CLIPS
                    for (i in (MAX_CLIPS - 1) until prev.length()) {
                        prev.optJSONObject(i)?.optString("file")?.let { oldName ->
                            if (oldName.isNotEmpty()) File(getVaultDir(context), oldName).delete()
                        }
                    }
                }
                writeIndex(context, next)
            } else {
                try { file?.delete() } catch (_: Throwable) {}
            }
        }
        cb?.invoke()
    }

    private fun resetActiveStateLocked(deletePartial: Boolean) {
        stopRunnable?.let { workerHandler?.removeCallbacks(it) }
        stopRunnable = null
        try { activeSession?.stopRepeating() } catch (_: Throwable) {}
        try { activeSession?.close() } catch (_: Throwable) {}
        activeSession = null
        try { activeRecorder?.stop() } catch (_: Throwable) {}
        try { activeRecorder?.reset() } catch (_: Throwable) {}
        try { activeRecorder?.release() } catch (_: Throwable) {}
        activeRecorder = null
        try { activeCamera?.close() } catch (_: Throwable) {}
        activeCamera = null
        if (deletePartial) {
            try { activeOutputFile?.delete() } catch (_: Throwable) {}
        }
        activeOutputFile = null
        activeClipId = null
        isRecording = false
        activeStartedAt = 0L
        activeTargetEndAt = 0L
    }

    fun deleteClip(context: Context, clipId: String): Boolean {
        synchronized(lock) {
            val dir = getVaultDir(context)
            val idx = readIndex(context)
            val next = JSONArray()
            var removed = false
            for (i in 0 until idx.length()) {
                val o = idx.optJSONObject(i) ?: continue
                if (o.optString("id") == clipId) {
                    File(dir, o.optString("file", "")).delete()
                    removed = true
                } else {
                    next.put(o)
                }
            }
            writeIndex(context, next)
            return removed
        }
    }

    /**
     * Rolling storage hygiene: deletes clips older than 14 days, orphan files, or oldest clips above 40 MB.
     */
    fun pruneOldClips(
        context: Context,
        maxAgeDays: Int = 14,
        maxTotalBytes: Long = 40L * 1024L * 1024L
    ) {
        synchronized(lock) {
            pruneOldClipsLocked(context, maxAgeDays, maxTotalBytes)
        }
    }

    private fun pruneOldClipsLocked(
        context: Context,
        maxAgeDays: Int = 14,
        maxTotalBytes: Long = 40L * 1024L * 1024L
    ) {
        try {
            val dir = getVaultDir(context)
            val cutoffMs = System.currentTimeMillis() - maxAgeDays.coerceAtLeast(1) * 24L * 3600L * 1000L
            val activeName = activeOutputFile?.name
            val raw = readIndex(context)
            val keptEntries = ArrayList<JSONObject>()
            val referencedNames = HashSet<String>()
            var totalBytes = 0L

            for (i in 0 until raw.length()) {
                val o = raw.optJSONObject(i) ?: continue
                val fileName = o.optString("file", "")
                if (fileName.isEmpty()) continue
                val f = File(dir, fileName)
                if (!f.exists() || f.length() <= 0L) continue
                val startedAt = o.optLong("startedAt", f.lastModified())
                val isTooOld = startedAt < cutoffMs && fileName != activeName
                val isOverBudget = (totalBytes + f.length()) > maxTotalBytes && keptEntries.isNotEmpty() && fileName != activeName
                if (isTooOld || isOverBudget) {
                    try { f.delete() } catch (_: Throwable) {}
                } else {
                    keptEntries.add(o)
                    referencedNames.add(fileName)
                    totalBytes += f.length()
                }
            }

            if (keptEntries.size != raw.length()) {
                val next = JSONArray()
                for (o in keptEntries) next.put(o)
                writeIndex(context, next)
            }

            // Clean up any orphaned media files left behind after crash
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name != "index.json" && f.name != activeName && !referencedNames.contains(f.name)) {
                    if (System.currentTimeMillis() - f.lastModified() > 10 * 60 * 1000L) {
                        try { f.delete() } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun readClipBytes(context: Context, clipId: String): Triple<ByteArray?, String, String?> {
        synchronized(lock) {
            val dir = getVaultDir(context)
            val idx = readIndex(context)
            for (i in 0 until idx.length()) {
                val o = idx.optJSONObject(i) ?: continue
                if (o.optString("id") == clipId) {
                    val mime = o.optString("mimeType", "audio/mp4")
                    val f = File(dir, o.optString("file", ""))
                    if (!f.exists()) return Triple(null, mime, "Fichier introuvable.")
                    if (f.length() > 24L * 1024L * 1024L) {
                        return Triple(null, mime, "Clip trop volumineux (> 24 Mo).")
                    }
                    return try {
                        Triple(f.readBytes(), mime, null)
                    } catch (t: Throwable) {
                        Triple(null, mime, t.message)
                    }
                }
            }
            return Triple(null, "audio/mp4", "Enregistrement introuvable.")
        }
    }

    fun readClipBase64(context: Context, clipId: String): Triple<String?, String, String?> {
        val (bytes, mime, err) = readClipBytes(context, clipId)
        return Triple(bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }, mime, err)
    }
}
