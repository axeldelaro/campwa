package com.sentinelcam.app.webrtc

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.os.Build
import androidx.core.content.ContextCompat
import com.sentinelcam.app.crypto.CryptoProtocol
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private object SharedWebRtcRuntime {
    private var initialized = false
    var eglBase: EglBase? = null
        private set
    var factory: PeerConnectionFactory? = null
        private set

    @Synchronized
    fun ensureReady(appContext: Context): Pair<EglBase, PeerConnectionFactory>? {
        if (initialized && eglBase != null && factory != null) {
            return Pair(eglBase!!, factory!!)
        }
        return try {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            val rootEgl = EglBase.create()
            val encoderFactory = DefaultVideoEncoderFactory(rootEgl.eglBaseContext, true, true)
            val decoderFactory = DefaultVideoDecoderFactory(rootEgl.eglBaseContext)
            val audioModule = JavaAudioDeviceModule.builder(appContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()

            val pcFactory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(audioModule)
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()

            audioModule.release()
            eglBase = rootEgl
            factory = pcFactory
            initialized = true
            Pair(rootEgl, pcFactory)
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Thread-safe Hardware WebRTC Engine supporting:
 * 1. Camera2 video streaming (`CameraVideoCapturer`)
 * 2. User-consented Screen Share (`ScreenCapturerAndroid`)
 * 3. One-Way Walkie-Talkie Loudspeaker playback (`Web -> Android Built-in Speaker`) both
 *    during active video sessions and in standalone audio-only mode (0% camera usage).
 */
class NativeWebRtcEngine(
    context: Context,
    private val onLocalOfferReady: (sessionId: String, sdp: String, fingerprint: String) -> Unit,
    private val onLocalIceCandidate: (sessionId: String, candidate: IceCandidate) -> Unit,
    private val onStreamStateChanged: (isStreaming: Boolean, error: String?) -> Unit,
    private val onScreenProjectionEnded: () -> Unit = {},
    private val onDataChannelMessage: (JSONObject) -> Unit = {},
    private val onDataChannelStateChanged: (Boolean) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null

    private val rtcExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "SentinelWebRtcWorker").apply { isDaemon = true }
    }

    private var frameWatchdogTask: ScheduledFuture<*>? = null
    private var screenOrientationTask: ScheduledFuture<*>? = null
    private var iceDisconnectedGraceTask: ScheduledFuture<*>? = null
    @Volatile
    private var lastCameraFrameMs: Long = 0L
    @Volatile
    private var cameraSelfHealing: Boolean = false
    private var lastQualityPreset: String = "hd"
    private var lastScreenSharpText: Boolean = false
    private var lastScreenCapW: Int = 0
    private var lastScreenCapH: Int = 0

    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var remoteDescriptionApplied: Boolean = false
    private val pendingRemoteCandidates = ArrayList<IceCandidate>()
    private val p2pReassembly = HashMap<String, Pair<Int, Array<String?>>>()
    @Volatile
    var isP2pDataOpen: Boolean = false
        private set
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null

    @Volatile
    var currentSessionId: String = ""
        private set

    @Volatile
    var currentFacing: String = "front"
        private set

    @Volatile
    var currentMediaMode: String = "camera"
        private set

    @Volatile
    var currentMicEnabled: Boolean = false
        private set

    @Volatile
    var intercomSpeakerActive: Boolean = false
        private set

    @Volatile
    var isStreamingActive: Boolean = false
        private set

    @Volatile
    private var shuttingDown: Boolean = false

    private var lastCamWidth: Int = 1280
    private var lastCamHeight: Int = 720
    private var lastCamFps: Int = 30
    private var cameraRecoveryAttempts: Int = 0

    fun startStream(
        sessionId: String,
        facing: String = "front",
        enableAudio: Boolean = false,
        quality: String = "hd",
        allowIntercom: Boolean = true
    ) {
        rtcExecutor.execute {
            startCameraStreamOnWorker(sessionId, facing, enableAudio, quality, allowIntercom)
        }
    }

    fun startScreenStream(
        sessionId: String,
        projectionIntent: Intent,
        enableAudio: Boolean = false,
        quality: String = "hd",
        allowIntercom: Boolean = true
    ) {
        rtcExecutor.execute {
            startScreenStreamOnWorker(sessionId, projectionIntent, enableAudio, quality, allowIntercom)
        }
    }

    fun startIntercomOnlyStream(sessionId: String) {
        rtcExecutor.execute {
            startIntercomOnlyOnWorker(sessionId)
        }
    }

    fun startDataOnlyStream(sessionId: String) {
        rtcExecutor.execute {
            if (isStreamingActive && currentMediaMode != "data") return@execute
            stopStreamOnWorker()
            currentMediaMode = "data"
            launchSession(
                sessionId = sessionId,
                capturer = null,
                width = 0,
                height = 0,
                fps = 0,
                enableAudio = false,
                allowIntercom = false
            )
        }
    }

    fun sendDataChannelJson(payload: JSONObject): Boolean {
        val dc = dataChannel ?: return false
        if (!isP2pDataOpen || dc.state() != DataChannel.State.OPEN) return false
        return try {
            val raw = payload.toString()
            if (raw.length <= 45_000) {
                val bytes = raw.toByteArray(Charsets.UTF_8)
                dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
            } else {
                val chunkLen = 42_000
                val total = (raw.length + chunkLen - 1) / chunkLen
                val msgId = "p2p_${System.nanoTime()}"
                for (idx in 0 until total) {
                    val start = idx * chunkLen
                    val end = minOf(start + chunkLen, raw.length)
                    val frame = JSONObject().apply {
                        put("_p2pId", msgId)
                        put("_p2pIdx", idx)
                        put("_p2pTot", total)
                        put("d", raw.substring(start, end))
                    }.toString().toByteArray(Charsets.UTF_8)
                    if (!dc.send(DataChannel.Buffer(ByteBuffer.wrap(frame), false))) {
                        return false
                    }
                }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Zero-Base64-overhead native binary P2P framing ("SC" magic + uint16 headerLen + UTF-8 JSON header + raw bytes).
     * Eliminates +33% Base64 expansion & JSON string escaping on large Gallery HD photos/videos and Blackbox clips!
     */
    fun sendDataChannelBinary(
        kind: String,
        requestId: String,
        itemId: String,
        mimeType: String,
        rawBytes: ByteArray,
        extraMeta: JSONObject? = null
    ): Boolean {
        val dc = dataChannel ?: return false
        if (!isP2pDataOpen || dc.state() != DataChannel.State.OPEN) return false
        return try {
            val chunkSize = 48_000
            val total = ((rawBytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
            val transferId = "bin_${System.nanoTime()}"
            for (idx in 0 until total) {
                if (!isP2pDataOpen || dc.state() != DataChannel.State.OPEN) return false
                // Backpressure protection so large HD videos never overflow the SCTP send queue
                var spins = 0
                while (dc.bufferedAmount() > 2L * 1024L * 1024L && spins < 80) {
                    Thread.sleep(15L)
                    spins++
                    if (!isP2pDataOpen || dc.state() != DataChannel.State.OPEN) return false
                }
                val start = idx * chunkSize
                val end = minOf(start + chunkSize, rawBytes.size)
                val payloadLen = (end - start).coerceAtLeast(0)
                val hdrJson = JSONObject().apply {
                    put("id", transferId)
                    put("k", kind)
                    put("req", requestId)
                    put("item", itemId)
                    put("mime", mimeType)
                    put("idx", idx)
                    put("tot", total)
                    if (idx == 0 && extraMeta != null) {
                        val keys = extraMeta.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            put(key, extraMeta.opt(key))
                        }
                    }
                }.toString().toByteArray(Charsets.UTF_8)
                val packet = ByteArray(4 + hdrJson.size + payloadLen)
                packet[0] = 0x53 // 'S'
                packet[1] = 0x43 // 'C'
                packet[2] = ((hdrJson.size ushr 8) and 0xFF).toByte()
                packet[3] = (hdrJson.size and 0xFF).toByte()
                System.arraycopy(hdrJson, 0, packet, 4, hdrJson.size)
                if (payloadLen > 0) {
                    System.arraycopy(rawBytes, start, packet, 4 + hdrJson.size, payloadLen)
                }
                if (!dc.send(DataChannel.Buffer(ByteBuffer.wrap(packet), true))) {
                    return false
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun attachDataChannelObserver(dc: DataChannel) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                val open = dc.state() == DataChannel.State.OPEN
                isP2pDataOpen = open
                onDataChannelStateChanged(open)
            }

            override fun onMessage(buffer: DataChannel.Buffer?) {
                if (buffer == null) return
                try {
                    val data = buffer.data
                    val bytes = ByteArray(data.remaining())
                    data.get(bytes)
                    val text = String(bytes, Charsets.UTF_8)
                    val obj = JSONObject(text)
                    if (obj.has("_p2pId")) {
                        val id = obj.optString("_p2pId", "")
                        val idx = obj.optInt("_p2pIdx", 0)
                        val tot = obj.optInt("_p2pTot", 1).coerceIn(1, 800)
                        val slice = obj.optString("d", "")
                        if (id.isEmpty()) return
                        var entry = p2pReassembly[id]
                        if (entry == null) {
                            if (p2pReassembly.size > 8) p2pReassembly.clear()
                            entry = Pair(tot, arrayOfNulls(tot))
                            p2pReassembly[id] = entry
                        }
                        if (idx in 0 until entry.first) {
                            entry.second[idx] = slice
                        }
                        if (entry.second.all { it != null }) {
                            p2pReassembly.remove(id)
                            val sb = StringBuilder(tot * 42_000)
                            for (part in entry.second) sb.append(part)
                            onDataChannelMessage(JSONObject(sb.toString()))
                        }
                    } else {
                        onDataChannelMessage(obj)
                    }
                } catch (_: Throwable) {
                }
            }
        })
    }

    fun setIntercomActive(active: Boolean) {
        rtcExecutor.execute {
            applyLoudspeakerMode(active)
        }
    }

    private fun applyLoudspeakerMode(active: Boolean) {
        intercomSpeakerActive = active
        // Strictly one-way: mute phone's outbound mic while remote user is speaking to prevent feedback
        try {
            audioTrack?.setEnabled(if (active) false else currentMicEnabled)
        } catch (_: Throwable) {
        }

        try {
            if (active) {
                requestVoiceAudioFocus()
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) {
                        audioManager.setCommunicationDevice(speaker)
                    }
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        audioManager.clearCommunicationDevice()
                    } catch (_: Throwable) {
                    }
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
                audioManager.mode = AudioManager.MODE_NORMAL
                abandonVoiceAudioFocus()
            }
        } catch (_: Throwable) {
        }
    }

    private fun requestVoiceAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonVoiceAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {
        }
    }

    private fun startCameraStreamOnWorker(
        sessionId: String,
        facing: String,
        enableAudio: Boolean,
        quality: String,
        allowIntercom: Boolean
    ) {
        val hadActiveCamera = videoCapturer is CameraVideoCapturer
        stopStreamOnWorker()
        if (hadActiveCamera) {
            // Let Android Camera2 HAL cleanly release the hardware device before reopening
            try { Thread.sleep(140L) } catch (_: Throwable) {}
        }

        val hasCamPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCamPerm) {
            onStreamStateChanged(false, "Permission caméra requise sur le smartphone.")
            return
        }

        val capturer = createCameraCapturer(facing)
        if (capturer == null) {
            onStreamStateChanged(false, "Aucun capteur caméra détecté.")
            return
        }

        currentFacing = facing
        currentMediaMode = "camera"
        cameraRecoveryAttempts = 0
        cameraSelfHealing = false
        lastQualityPreset = quality
        lastCamWidth = if (quality == "sd") 640 else 1280
        lastCamHeight = if (quality == "sd") 480 else 720
        lastCamFps = if (quality == "sd") 20 else 24
        launchSession(sessionId, capturer, lastCamWidth, lastCamHeight, lastCamFps, enableAudio, allowIntercom)
    }

    private fun computeScreenCaptureDims(quality: String): Pair<Int, Int> {
        var rawW = appContext.resources.displayMetrics.widthPixels
        var rawH = appContext.resources.displayMetrics.heightPixels
        try {
            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                rawW = b.width()
                rawH = b.height()
            } else {
                val realDm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(realDm)
                rawW = realDm.widthPixels
                rawH = realDm.heightPixels
            }
        } catch (_: Throwable) {
        }
        rawW = rawW.coerceAtLeast(360)
        rawH = rawH.coerceAtLeast(360)
        val isLandscape = rawW > rawH

        // Hardware H.264/VP8 encoders on Samsung/Xiaomi/Pixel require 16-pixel aligned dimensions
        val maxShortEdge = when (quality) {
            "sd" -> 544
            "uhd" -> 1080
            else -> 720
        }
        val maxLongEdge = if (quality == "uhd") 2400 else 1600
        val scale = if (isLandscape) {
            (maxShortEdge.toFloat() / rawH.toFloat()).coerceAtMost(1.0f)
        } else {
            (maxShortEdge.toFloat() / rawW.toFloat()).coerceAtMost(1.0f)
        }

        val alignedW = (((rawW * scale).toInt() / 16) * 16).coerceIn(320, if (isLandscape) maxLongEdge else maxShortEdge)
        val alignedH = (((rawH * scale).toInt() / 16) * 16).coerceIn(320, if (isLandscape) maxShortEdge else maxLongEdge)
        return Pair(alignedW, alignedH)
    }

    private fun startScreenStreamOnWorker(
        sessionId: String,
        projectionIntent: Intent,
        enableAudio: Boolean,
        quality: String,
        allowIntercom: Boolean
    ) {
        stopStreamOnWorker()

        lastQualityPreset = quality
        val (alignedW, alignedH) = computeScreenCaptureDims(quality)
        lastScreenCapW = alignedW
        lastScreenCapH = alignedH

        val screenCapturer = ScreenCapturerAndroid(
            projectionIntent,
            object : MediaProjection.Callback() {
                override fun onStop() {
                    rtcExecutor.execute {
                        if (currentMediaMode == "screen") {
                            stopStreamOnWorker()
                        }
                        onScreenProjectionEnded()
                    }
                }
            }
        )

        currentMediaMode = "screen"
        launchSession(sessionId, screenCapturer, alignedW, alignedH, 30, enableAudio, allowIntercom)
    }

    /**
     * Dynamically upgrades/adjusts live WebRTC screen capture resolution, bitrate and degradation mode
     * (e.g. 720p Fluid <-> 1080p Ultra-Net Text) without interrupting the active session!
     */
    fun updateScreenCaptureConfig(quality: String, sharpText: Boolean = false) {
        rtcExecutor.execute {
            if (!isStreamingActive || currentMediaMode != "screen") return@execute
            lastQualityPreset = quality
            lastScreenSharpText = sharpText
            try {
                val (newW, newH) = computeScreenCaptureDims(quality)
                if (newW != lastScreenCapW || newH != lastScreenCapH) {
                    videoCapturer?.changeCaptureFormat(newW, newH, if (sharpText) 24 else 30)
                    lastScreenCapW = newW
                    lastScreenCapH = newH
                }
            } catch (_: Throwable) {
            }
            applyScreenEncoderParams()
        }
    }

    private fun applyScreenEncoderParams() {
        val pc = peerConnection ?: return
        try {
            val sender = pc.senders.firstOrNull { it.track()?.kind() == MediaStreamTrack.VIDEO_TRACK_KIND } ?: return
            val params = sender.parameters
            params.degradationPreference = if (lastScreenSharpText) {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            } else {
                RtpParameters.DegradationPreference.BALANCED
            }
            val bitrateBps = when {
                lastQualityPreset == "uhd" -> 4_500_000
                lastQualityPreset == "sd" -> 1_200_000
                else -> 2_800_000
            }
            val maxFps = if (lastScreenSharpText) 24 else 30
            for (enc in params.encodings) {
                enc.maxBitrateBps = bitrateBps
                enc.maxFramerate = maxFps
            }
            sender.parameters = params
        } catch (_: Throwable) {
        }
    }

    private fun startScreenOrientationWatcher(sessionId: String) {
        screenOrientationTask?.cancel(false)
        screenOrientationTask = rtcExecutor.scheduleWithFixedDelay({
            if (shuttingDown || !isStreamingActive || currentSessionId != sessionId || currentMediaMode != "screen") {
                return@scheduleWithFixedDelay
            }
            try {
                val (newW, newH) = computeScreenCaptureDims(lastQualityPreset)
                if (newW != lastScreenCapW || newH != lastScreenCapH) {
                    videoCapturer?.changeCaptureFormat(newW, newH, if (lastScreenSharpText) 24 else 30)
                    lastScreenCapW = newW
                    lastScreenCapH = newH
                }
            } catch (_: Throwable) {
            }
        }, 900L, 900L, TimeUnit.MILLISECONDS)
    }

    private fun startIntercomOnlyOnWorker(sessionId: String) {
        stopStreamOnWorker()
        currentMediaMode = "intercom"
        applyLoudspeakerMode(true)
        launchSession(sessionId, capturer = null, width = 0, height = 0, fps = 0, enableAudio = false, allowIntercom = true)
    }

    private fun launchSession(
        sessionId: String,
        capturer: VideoCapturer?,
        width: Int,
        height: Int,
        fps: Int,
        enableAudio: Boolean,
        allowIntercom: Boolean
    ) {
        try {
            val runtime = SharedWebRtcRuntime.ensureReady(appContext)
            if (runtime == null) {
                onStreamStateChanged(false, "Initialisation matérielle WebRTC impossible.")
                return
            }
            val (rootEgl, factory) = runtime

            currentSessionId = sessionId
            currentMicEnabled = enableAudio
            remoteDescriptionApplied = false
            pendingRemoteCandidates.clear()

            var createdVideoTrack: VideoTrack? = null
            if (capturer != null) {
                videoCapturer = capturer
                val texHelper = SurfaceTextureHelper.create("SentinelCaptureTex", rootEgl.eglBaseContext)
                surfaceTextureHelper = texHelper

                val vSource = factory.createVideoSource(capturer.isScreencast)
                videoSource = vSource
                lastCameraFrameMs = System.currentTimeMillis()
                val rawObserver = vSource.capturerObserver
                val monitoredObserver = object : CapturerObserver {
                    override fun onCapturerStarted(success: Boolean) {
                        if (success) lastCameraFrameMs = System.currentTimeMillis()
                        rawObserver.onCapturerStarted(success)
                    }

                    override fun onCapturerStopped() {
                        rawObserver.onCapturerStopped()
                    }

                    override fun onFrameCaptured(frame: VideoFrame?) {
                        lastCameraFrameMs = System.currentTimeMillis()
                        cameraRecoveryAttempts = 0
                        rawObserver.onFrameCaptured(frame)
                    }
                }
                capturer.initialize(texHelper, appContext, monitoredObserver)
                capturer.startCapture(width, height, fps)

                val vTrack = factory.createVideoTrack("ARDAMSv0", vSource)
                vTrack.setEnabled(true)
                videoTrack = vTrack
                createdVideoTrack = vTrack
            }

            // Local phone mic track only if we are streaming camera/screen and have RECORD_AUDIO
            if (capturer != null) {
                val hasAudioPerm = ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED

                if (hasAudioPerm) {
                    try {
                        val aSource = factory.createAudioSource(MediaConstraints())
                        audioSource = aSource
                        val aTrack = factory.createAudioTrack("ARDAMSa0", aSource)
                        aTrack.setEnabled(enableAudio && !intercomSpeakerActive)
                        audioTrack = aTrack
                    } catch (_: Throwable) {
                    }
                }
            }

            val iceServers = listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun3.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun4.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun.nextcloud.com:443").createIceServer()
            )

            val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            }

            val pc = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    when (state) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            rtcExecutor.execute {
                                iceDisconnectedGraceTask?.cancel(false)
                                iceDisconnectedGraceTask = null
                            }
                        }

                        PeerConnection.IceConnectionState.DISCONNECTED -> {
                            // Give mobile Wi-Fi <-> 4G/5G handoffs 6 seconds to heal naturally before restarting
                            rtcExecutor.execute {
                                iceDisconnectedGraceTask?.cancel(false)
                                iceDisconnectedGraceTask = rtcExecutor.schedule({
                                    if (currentSessionId == sessionId && isStreamingActive &&
                                        peerConnection?.iceConnectionState() == PeerConnection.IceConnectionState.DISCONNECTED
                                    ) {
                                        stopStreamOnWorker()
                                        onStreamStateChanged(false, "Reconnexion réseau en cours…")
                                    }
                                }, 6_000L, TimeUnit.MILLISECONDS)
                            }
                        }

                        PeerConnection.IceConnectionState.FAILED -> {
                            rtcExecutor.execute {
                                iceDisconnectedGraceTask?.cancel(false)
                                iceDisconnectedGraceTask = null
                                if (currentSessionId == sessionId) {
                                    stopStreamOnWorker()
                                    onStreamStateChanged(false, "Reconnexion réseau en cours…")
                                }
                            }
                        }

                        else -> {}
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
                override fun onIceCandidate(candidate: IceCandidate?) {
                    if (candidate != null && currentSessionId == sessionId) {
                        onLocalIceCandidate(sessionId, candidate)
                    }
                }
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
                override fun onAddStream(stream: MediaStream?) {
                    // Ensure received remote Walkie-Talkie audio track is enabled for loudspeaker playout
                    stream?.audioTracks?.forEach { t ->
                        try { t.setEnabled(true) } catch (_: Throwable) {}
                    }
                }
                override fun onRemoveStream(stream: MediaStream?) {}
                override fun onDataChannel(dc: DataChannel?) {
                    if (dc != null) {
                        dataChannel = dc
                        attachDataChannelObserver(dc)
                    }
                }
                override fun onRenegotiationNeeded() {}
            })

            if (pc == null) {
                stopStreamOnWorker()
                onStreamStateChanged(false, "Impossible de créer la session WebRTC.")
                return
            }
            peerConnection = pc

            createdVideoTrack?.let { vTrack ->
                val sender = pc.addTrack(vTrack, listOf("ARDAMS"))
                if (sender != null) {
                    try {
                        val params = sender.parameters
                        if (currentMediaMode == "screen") {
                            params.degradationPreference = if (lastScreenSharpText) {
                                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                            } else {
                                RtpParameters.DegradationPreference.BALANCED
                            }
                            val bitrateBps = when (lastQualityPreset) {
                                "uhd" -> 4_500_000
                                "sd" -> 1_200_000
                                else -> 2_800_000
                            }
                            for (enc in params.encodings) {
                                enc.maxBitrateBps = bitrateBps
                                enc.maxFramerate = if (lastScreenSharpText) 24 else 30
                            }
                        } else {
                            // Smooth adaptive bitrate cap prevents weak 4G/5G uplinks from choking ICE!
                            params.degradationPreference =
                                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
                            val capBps = if (lastQualityPreset == "sd") 650_000 else 1_400_000
                            val capFps = if (lastQualityPreset == "sd") 20 else 24
                            for (enc in params.encodings) {
                                enc.maxBitrateBps = capBps
                                enc.maxFramerate = capFps
                            }
                        }
                        sender.parameters = params
                    } catch (_: Throwable) {
                    }
                }
            }

            val localAudio = audioTrack
            if (localAudio != null) {
                pc.addTrack(localAudio, listOf("ARDAMS"))
            } else if (allowIntercom) {
                // Audio-receive-only transceiver so Web can talk directly to Android Loudspeaker!
                pc.addTransceiver(
                    MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
                )
            }

            val dcInit = DataChannel.Init().apply { ordered = true }
            val createdDc = pc.createDataChannel("sentinel-p2p", dcInit)
            dataChannel = createdDc
            if (createdDc != null) {
                attachDataChannelObserver(createdDc)
            }

            if (currentMediaMode != "data") {
                isStreamingActive = true
                onStreamStateChanged(true, null)
            }

            if (currentMediaMode == "camera") {
                startCameraFrameWatchdog(sessionId)
            } else if (currentMediaMode == "screen") {
                startScreenOrientationWatcher(sessionId)
            }

            val offerConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                mandatory.add(
                    MediaConstraints.KeyValuePair(
                        "OfferToReceiveAudio",
                        if (allowIntercom) "true" else "false"
                    )
                )
            }

            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription?) {
                    if (desc == null) return
                    rtcExecutor.execute {
                        val activePc = peerConnection ?: return@execute
                        if (currentSessionId != sessionId) return@execute
                        activePc.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                val sdp = desc.description
                                val fp = CryptoProtocol.extractSdpFingerprint(sdp)
                                onLocalOfferReady(sessionId, sdp, fp)
                            }
                            override fun onCreateFailure(err: String?) {}
                            override fun onSetFailure(err: String?) {}
                        }, desc)
                    }
                }

                override fun onSetSuccess() {}
                override fun onCreateFailure(error: String?) {
                    rtcExecutor.execute {
                        onStreamStateChanged(false, error ?: "Erreur création SDP")
                    }
                }
                override fun onSetFailure(error: String?) {}
            }, offerConstraints)

        } catch (t: Throwable) {
            stopStreamOnWorker()
            if (currentMediaMode == "screen") {
                onScreenProjectionEnded()
            }
            onStreamStateChanged(
                false,
                if (currentMediaMode == "screen") {
                    "Le propriétaire doit ré-autoriser le partage d’écran sur son smartphone."
                } else {
                    t.message ?: "Erreur ouverture flux média"
                }
            )
        }
    }

    fun applyRemoteAnswer(sessionId: String, sdp: String) {
        rtcExecutor.execute {
            try {
                val pc = peerConnection ?: return@execute
                if (sessionId != currentSessionId) return@execute
                val answer = SessionDescription(SessionDescription.Type.ANSWER, sdp)
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() {
                        rtcExecutor.execute {
                            val activePc = peerConnection ?: return@execute
                            if (sessionId != currentSessionId) return@execute
                            remoteDescriptionApplied = true
                            for (c in pendingRemoteCandidates) {
                                try { activePc.addIceCandidate(c) } catch (_: Throwable) {}
                            }
                            pendingRemoteCandidates.clear()
                        }
                    }
                    override fun onCreateFailure(p0: String?) {}
                    override fun onSetFailure(p0: String?) {}
                }, answer)
            } catch (_: Throwable) {
            }
        }
    }

    fun addRemoteIceCandidate(sessionId: String, candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
        rtcExecutor.execute {
            try {
                val pc = peerConnection ?: return@execute
                if (sessionId != currentSessionId) return@execute
                val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
                if (!remoteDescriptionApplied) {
                    if (pendingRemoteCandidates.size < 64) {
                        pendingRemoteCandidates.add(ice)
                    }
                    return@execute
                }
                pc.addIceCandidate(ice)
            } catch (_: Throwable) {
            }
        }
    }

    fun switchCamera(targetFacing: String) {
        rtcExecutor.execute {
            try {
                val capturer = videoCapturer as? CameraVideoCapturer ?: return@execute
                if (targetFacing == currentFacing) return@execute
                val enumerator = getCameraEnumerator()
                val targetDevice = findCameraDeviceName(enumerator, preferFront = targetFacing == "front")
                    ?: return@execute

                capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                    override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                        currentFacing = if (isFrontCamera) "front" else "back"
                    }

                    override fun onCameraSwitchError(errorDescription: String?) {}
                }, targetDevice)
            } catch (_: Throwable) {
            }
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        rtcExecutor.execute {
            try {
                currentMicEnabled = enabled
                audioTrack?.setEnabled(enabled && !intercomSpeakerActive)
            } catch (_: Throwable) {
            }
        }
    }

    fun sendTelemetryOverDataChannel(statusJson: JSONObject) {
        rtcExecutor.execute {
            try {
                val dc = dataChannel ?: return@execute
                if (dc.state() != DataChannel.State.OPEN) return@execute
                val bytes = statusJson.toString().toByteArray(Charsets.UTF_8)
                dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
            } catch (_: Throwable) {
            }
        }
    }

    fun stopStream() {
        rtcExecutor.execute {
            stopStreamOnWorker()
        }
    }

    private fun startCameraFrameWatchdog(sessionId: String) {
        frameWatchdogTask?.cancel(false)
        frameWatchdogTask = rtcExecutor.scheduleWithFixedDelay({
            if (shuttingDown || !isStreamingActive || currentSessionId != sessionId || currentMediaMode != "camera") {
                return@scheduleWithFixedDelay
            }
            val stallMs = System.currentTimeMillis() - lastCameraFrameMs
            if (stallMs > 8_500L && !cameraSelfHealing) {
                attemptCameraSelfHeal("Capteur caméra figé")
            }
        }, 4_000L, 3_000L, TimeUnit.MILLISECONDS)
    }

    private fun stopStreamOnWorker() {
        val wasStreaming = isStreamingActive
        isStreamingActive = false
        cameraSelfHealing = false
        currentSessionId = ""

        frameWatchdogTask?.cancel(false)
        frameWatchdogTask = null
        screenOrientationTask?.cancel(false)
        screenOrientationTask = null
        iceDisconnectedGraceTask?.cancel(false)
        iceDisconnectedGraceTask = null

        if (intercomSpeakerActive) {
            applyLoudspeakerMode(false)
        } else {
            // Always guarantee Android audio mode returns to NORMAL so incoming notifications are never muted
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice()
                }
            } catch (_: Throwable) {
            }
            try {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
                if (audioManager.mode != AudioManager.MODE_NORMAL) {
                    audioManager.mode = AudioManager.MODE_NORMAL
                }
                abandonVoiceAudioFocus()
            } catch (_: Throwable) {
            }
        }

        try { videoCapturer?.stopCapture() } catch (_: Throwable) {}
        try { videoCapturer?.dispose() } catch (_: Throwable) {}
        videoCapturer = null

        isP2pDataOpen = false
        remoteDescriptionApplied = false
        pendingRemoteCandidates.clear()
        p2pReassembly.clear()
        try { dataChannel?.unregisterObserver() } catch (_: Throwable) {}
        try { dataChannel?.close() } catch (_: Throwable) {}
        dataChannel = null

        try { peerConnection?.close() } catch (_: Throwable) {}
        peerConnection = null

        try { videoTrack?.dispose() } catch (_: Throwable) {}
        videoTrack = null

        try { videoSource?.dispose() } catch (_: Throwable) {}
        videoSource = null

        try { surfaceTextureHelper?.dispose() } catch (_: Throwable) {}
        surfaceTextureHelper = null

        try { audioTrack?.dispose() } catch (_: Throwable) {}
        audioTrack = null

        try { audioSource?.dispose() } catch (_: Throwable) {}
        audioSource = null

        if (wasStreaming && !shuttingDown) {
            onStreamStateChanged(false, null)
        }
    }

    fun shutdownEngine() {
        shuttingDown = true
        try {
            rtcExecutor.execute {
                stopStreamOnWorker()
            }
        } catch (_: Throwable) {
        }
    }

    private fun getCameraEnumerator(): CameraEnumerator {
        return try {
            if (Camera2Enumerator.isSupported(appContext)) {
                Camera2Enumerator(appContext)
            } else {
                Camera1Enumerator(true)
            }
        } catch (_: Throwable) {
            Camera1Enumerator(true)
        }
    }

    private fun findCameraDeviceName(enumerator: CameraEnumerator, preferFront: Boolean): String? {
        return try {
            val names = enumerator.deviceNames
            for (name in names) {
                if (preferFront && enumerator.isFrontFacing(name)) return name
                if (!preferFront && enumerator.isBackFacing(name)) return name
            }
            names.firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun createCameraCapturer(facing: String): CameraVideoCapturer? {
        return try {
            val enumerator = getCameraEnumerator()
            val deviceName = findCameraDeviceName(enumerator, preferFront = facing == "front") ?: return null
            val eventsHandler = object : CameraVideoCapturer.CameraEventsHandler {
                override fun onCameraError(errorDescription: String?) {
                    attemptCameraSelfHeal("Erreur capteur caméra")
                }

                override fun onCameraDisconnected() {
                    attemptCameraSelfHeal("Caméra interrompue par le système")
                }

                override fun onCameraFreezed(errorDescription: String?) {
                    attemptCameraSelfHeal("Image caméra figée")
                }

                override fun onCameraOpening(cameraName: String?) {}
                override fun onFirstFrameAvailable() {
                    cameraRecoveryAttempts = 0
                }
                override fun onCameraClosed() {}
            }
            enumerator.createCapturer(deviceName, eventsHandler)
        } catch (_: Throwable) {
            null
        }
    }

    private fun attemptCameraSelfHeal(reason: String) {
        rtcExecutor.execute {
            if (shuttingDown || !isStreamingActive || currentMediaMode != "camera") return@execute
            if (cameraSelfHealing) return@execute
            cameraSelfHealing = true
            val targetSession = currentSessionId
            val backoffDelays = longArrayOf(1_000L, 1_800L, 2_500L, 3_500L, 5_000L, 6_500L)

            try {
                while (cameraRecoveryAttempts < backoffDelays.size &&
                    !shuttingDown && isStreamingActive && currentSessionId == targetSession &&
                    currentMediaMode == "camera"
                ) {
                    val waitMs = backoffDelays[cameraRecoveryAttempts]
                    cameraRecoveryAttempts++

                    val cam = videoCapturer as? CameraVideoCapturer
                    try { cam?.stopCapture() } catch (_: Throwable) {}
                    try { Thread.sleep(waitMs) } catch (_: Throwable) {}

                    if (shuttingDown || !isStreamingActive || currentSessionId != targetSession || currentMediaMode != "camera") {
                        return@execute
                    }

                    // 1. Try restarting existing capturer first
                    if (cam != null && cameraRecoveryAttempts <= 2) {
                        try {
                            lastCameraFrameMs = System.currentTimeMillis()
                            cam.startCapture(lastCamWidth, lastCamHeight, lastCamFps)
                            return@execute
                        } catch (_: Throwable) {
                        }
                    }

                    // 2. Rebuild a fresh CameraVideoCapturer if HAL invalidated the old session (e.g. after WhatsApp/Camera app)
                    try {
                        try { cam?.dispose() } catch (_: Throwable) {}
                        val fresh = createCameraCapturer(currentFacing)
                        val tex = surfaceTextureHelper
                        val vSrc = videoSource
                        if (fresh != null && tex != null && vSrc != null) {
                            videoCapturer = fresh
                            val rawObs = vSrc.capturerObserver
                            val obs = object : CapturerObserver {
                                override fun onCapturerStarted(success: Boolean) {
                                    if (success) lastCameraFrameMs = System.currentTimeMillis()
                                    rawObs.onCapturerStarted(success)
                                }
                                override fun onCapturerStopped() { rawObs.onCapturerStopped() }
                                override fun onFrameCaptured(frame: VideoFrame?) {
                                    lastCameraFrameMs = System.currentTimeMillis()
                                    cameraRecoveryAttempts = 0
                                    rawObs.onFrameCaptured(frame)
                                }
                            }
                            fresh.initialize(tex, appContext, obs)
                            lastCameraFrameMs = System.currentTimeMillis()
                            fresh.startCapture(lastCamWidth, lastCamHeight, lastCamFps)
                            return@execute
                        }
                    } catch (_: Throwable) {
                    }
                }

                // If all local retries failed (e.g. another app kept camera open >20s), emit recoverable error so Web auto-retries cleanly
                if (!shuttingDown && currentSessionId == targetSession) {
                    stopStreamOnWorker()
                    onStreamStateChanged(false, reason)
                }
            } finally {
                cameraSelfHealing = false
            }
        }
    }
}
