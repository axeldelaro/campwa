package com.sentinelcam.app.service

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sentinelcam.app.MainActivity
import com.sentinelcam.app.ai.AutonomousHumanAiController
import com.sentinelcam.app.ai.LocalAiModelManager
import com.sentinelcam.app.ai.LocalAiStore
import com.sentinelcam.app.ai.LocalLlmEngine
import com.sentinelcam.app.control.AppLockMonitor
import com.sentinelcam.app.control.DeviceSecurityMonitor
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ParentAlertPushHelper
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.control.SentinelNotificationService
import com.sentinelcam.app.control.SystemControlHelper
import com.sentinelcam.app.crypto.BootstrapKeys
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.data.BlackboxRecorderHelper
import com.sentinelcam.app.data.CallLogHelper
import com.sentinelcam.app.data.DeviceActionHelper
import com.sentinelcam.app.data.DeviceDataHelper
import com.sentinelcam.app.data.FamilyChatStore
import com.sentinelcam.app.data.GalleryHelper
import com.sentinelcam.app.data.SmsInboxHelper
import com.sentinelcam.app.data.SocialMessageStore
import com.sentinelcam.app.location.LocationHistoryStore
import com.sentinelcam.app.location.SmartLocationTracker
import com.sentinelcam.app.receiver.KeepAliveReceiver
import com.sentinelcam.app.receiver.SentinelDeviceAdminReceiver
import com.sentinelcam.app.receiver.StopPortalReceiver
import com.sentinelcam.app.signaling.MqttSignalingEngine
import com.sentinelcam.app.signaling.SignalingChannelSpec
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.webrtc.NativeWebRtcEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

class CameraForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: PortalPreferences

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private data class FlashChunkBucket(
        val totalChunks: Int,
        val durationSec: Int,
        var caption: String,
        val createdAt: Long,
        val chunks: HashMap<Int, String> = HashMap()
    )

    private val flashImageBuckets = ConcurrentHashMap<String, FlashChunkBucket>()

    private data class WallpaperChunkBucket(
        val totalChunks: Int,
        val target: String,
        val createdAt: Long,
        val chunks: HashMap<Int, String> = HashMap()
    )

    private val wallpaperBuckets = ConcurrentHashMap<String, WallpaperChunkBucket>()

    private val channelKeysById = ConcurrentHashMap<String, BootstrapKeys>()
    private var signalingEngine: MqttSignalingEngine? = null
    private var webRtcEngine: NativeWebRtcEngine? = null
    private var locationStore: LocationHistoryStore? = null
    private var locationTracker: SmartLocationTracker? = null
    private var appLockMonitor: AppLockMonitor? = null

    @Volatile
    private var pendingPairCode: String? = null
    private var pendingPairJob: kotlinx.coroutines.Job? = null
    private var startedAtMs: Long = System.currentTimeMillis()
    private var telemetryLoopStarted: Boolean = false

    @Volatile
    private var lastViewerSeenMs: Long = 0L

    @Volatile
    private var activeStreamChannelId: String = OWNER_CHANNEL_ID

    @Volatile
    private var cameraFgsPromoted: Boolean = false

    @Volatile
    private var mediaProjectionFgsPromoted: Boolean = false

    @Volatile
    private var lastAppliedFgType: Int = -1

    @Volatile
    private var lastOverspeedAlertMs: Long = 0L

    @Volatile
    private var deviceScreenInteractive: Boolean = true
    private var screenStateReceiverRegistered: Boolean = false

    private var remoteScreenPushJob: kotlinx.coroutines.Job? = null
    private var localAiLoopJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var remoteScreenPushLeaseUntilMs: Long = 0L
    @Volatile
    private var remoteScreenPushChannelId: String = OWNER_CHANNEL_ID
    @Volatile
    private var remoteScreenPushMaxW: Int = 640
    @Volatile
    private var remoteScreenPushQuality: Int = 64
    @Volatile
    private var remoteScreenPushLastHash: Long = 0L
    @Volatile
    private var remoteScreenPushForceNext: Boolean = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    deviceScreenInteractive = false
                    stopRemoteScreenPush()
                    val viewerActive = isStreaming || (System.currentTimeMillis() - lastViewerSeenMs) < 40_000L
                    signalingEngine?.setDeepIdleMode(!viewerActive)
                    if ((System.currentTimeMillis() - lastViewerSeenMs) < 90_000L) {
                        broadcastPresenceNow(activeStreamChannelId)
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    deviceScreenInteractive = true
                    signalingEngine?.setDeepIdleMode(false)
                    AppUpdateHelper.triggerPendingInstallIfReady(applicationContext)
                    if ((System.currentTimeMillis() - lastViewerSeenMs) < 90_000L) {
                        broadcastPresenceNow(activeStreamChannelId)
                    }
                }
            }
        }
    }

    private fun sendSessionPayload(channelId: String, payload: JSONObject) {
        val rtc = webRtcEngine
        if (rtc != null && rtc.isP2pDataOpen && channelId == activeStreamChannelId) {
            if (rtc.sendDataChannelJson(payload)) {
                return
            }
        }
        signalingEngine?.send(channelId = channelId, payload = payload, mode = "sess")
    }

    private val accessibilityConnectionListener: () -> Unit = {
        serviceScope.launch(Dispatchers.Main) {
            broadcastPresenceNow(OWNER_CHANNEL_ID)
            notifyStateListeners()
        }
    }

    private data class ResolvedGrant(
        val allowed: Boolean,
        val denyReason: String? = null,
        val denyMessage: String? = null,
        val role: String = "owner",
        val name: String = "Propriétaire",
        val expiresAt: Long? = null,
        val allowAudio: Boolean = true,
        val allowSwitchCamera: Boolean = true,
        val allowScreenShare: Boolean = false,
        val allowContacts: Boolean = false,
        val allowLocation: Boolean = false,
        val allowDeviceInfo: Boolean = true,
        val allowIntercom: Boolean = true,
        val allowSmsRelay: Boolean = false,
        val allowDeviceControl: Boolean = false
    )

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PortalPreferences(this)
        startedAtMs = System.currentTimeMillis()
        val store = LocationHistoryStore(applicationContext)
        locationStore = store
        locationTracker = SmartLocationTracker(
            context = applicationContext,
            store = store
        ) {
            refreshGpsStaticState()
            serviceScope.launch(Dispatchers.IO) {
                val latest = store.getLatestPoint()
                if (latest != null) {
                    val geoEvents = DeviceSecurityMonitor.evaluateGeofences(latest.latitude, latest.longitude, prefs)
                    if (geoEvents.isNotEmpty()) {
                        broadcastPresenceNow(OWNER_CHANNEL_ID)
                        pushScreenTimeSnapshotToAllControlChannels()
                    }
                }
            }
            notifyStateListeners()
        }
        appLockMonitor = AppLockMonitor(applicationContext, prefs).also { it.start() }
        SentinelAccessibilityService.addConnectionListener(accessibilityConnectionListener)
        DeviceSecurityMonitor.checkSimState(applicationContext, prefs)
        // v34: Retire Self-Control & global Play Store/Settings locks so general Settings & Play Store stay 100% open
        try {
            com.sentinelcam.app.selfcontrol.SelfControlStore(applicationContext).selfControlEnabled = false
            prefs.blockSettingsAndStore = false
            prefs.schoolModeUntilMs = 0L
        } catch (_: Throwable) {
        }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            deviceScreenInteractive = pm?.isInteractive ?: true
            if (!screenStateReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                registerReceiver(screenStateReceiver, filter)
                screenStateReceiverRegistered = true
            }
        } catch (_: Throwable) {
        }
        // v56.0: Clean off any legacy MDM policies once so previously managed phones never retain orphaned locks
        serviceScope.launch(Dispatchers.IO) {
            try {
                val migSp = applicationContext.getSharedPreferences("adminhub_migration_v56", Context.MODE_PRIVATE)
                if (!migSp.getBoolean("mdm_cleaned", false)) {
                    SystemControlHelper.clearAllMdmControlsOnUnpair(applicationContext)
                    migSp.edit().putBoolean("mdm_cleaned", true).apply()
                }
            } catch (_: Throwable) {
            }
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (prefs.userManuallyStopped) {
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        val fromUi = intent?.getBooleanExtra(EXTRA_FROM_UI, false) ?: false
        val promoteScreen = intent?.action == ACTION_PROMOTE_MEDIA_PROJECTION &&
            screenProjectionIntent != null &&
            (prefs.aiBlurFaces || prefs.aiBlurNsfw || prefs.timelineCaptureEnabled)

        if (!startInForegroundSafely(promoteCamera = fromUi, promoteScreen = promoteScreen)) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        PortalWatchdogJobService.scheduleWatchdog(this)
        KeepAliveReceiver.scheduleNextPulse(this)

        when (intent?.action) {
            ACTION_NUDGE_NETWORK -> {
                ensureSignalingRunning(forceRebuild = false)
                signalingEngine?.nudgeReconnect()
                return START_STICKY
            }

            ACTION_SYNC_CHANNELS -> {
                syncChannelsHot()
                return START_STICKY
            }

            ACTION_PROMOTE_MEDIA_PROJECTION -> {
                ensureSignalingRunning(forceRebuild = false)
                updateNotificationAndNotifyListeners()
                broadcastPresenceNow(activeStreamChannelId)
                return START_STICKY
            }

            ACTION_RESTART_SIGNALING -> {
                ensureSignalingRunning(forceRebuild = true)
                return START_STICKY
            }
        }

        ensureSignalingRunning(forceRebuild = false)
        syncLocationTrackerState()
        try {
            com.sentinelcam.app.vpn.SentinelDnsVpnService.ensureRunningIfEnabled(applicationContext)
        } catch (_: Throwable) {
        }
        ParentAlertPushHelper.syncParentPhoneSubscriber(applicationContext, prefs)
        ensureLocalAiAutonomousLoopRunning()
        notifyStateListeners()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        try {
            if (prefs.onboardingCompleted && !prefs.userManuallyStopped) {
                KeepAliveReceiver.scheduleImmediateRevive(applicationContext, 2_000L)
                KeepAliveReceiver.scheduleNextPulse(applicationContext)
                PortalWatchdogJobService.scheduleImmediateRevive(applicationContext)
                PortalWatchdogJobService.scheduleWatchdog(applicationContext)
                signalingEngine?.nudgeReconnect()
                // Re-bind FGS immediately so aggressive OEM task killers do not suspend camera/signaling
                startInForegroundSafely(promoteCamera = cameraFgsPromoted, promoteScreen = false)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        instance = null
        FlashOverlayManager.dismissNow()
        val shouldRevive = try {
            prefs.onboardingCompleted && !prefs.userManuallyStopped
        } catch (_: Throwable) {
            false
        }

        isRunning = false
        mqttConnected = false
        isStreaming = false
        intercomActive = false
        cameraFgsPromoted = false
        mediaProjectionFgsPromoted = false
        lastAppliedFgType = -1
        screenProjectionIntent = null
        activeViewerName = null
        activeViewerRole = null
        activeViewerExpiresAt = null
        activeBrokerLabel = if (shouldRevive) "Reconnexion..." else "En pause"

        serviceScope.cancel()
        localAiLoopJob = null
        LocalLlmEngine.unload()

        val sig = signalingEngine
        signalingEngine = null
        try { sig?.destroy() } catch (_: Throwable) {}

        val rtc = webRtcEngine
        webRtcEngine = null
        try { rtc?.shutdownEngine() } catch (_: Throwable) {}

        val tracker = locationTracker
        locationTracker = null
        try { tracker?.destroy() } catch (_: Throwable) {}
        try { locationStore?.close() } catch (_: Throwable) {}
        locationStore = null
        gpsTrackerState = "disabled"
        try { appLockMonitor?.destroy() } catch (_: Throwable) {}
        appLockMonitor = null
        timelineActive = false
        aiShieldActive = false
        aiShieldAutonomous = false
        SentinelAccessibilityService.removeConnectionListener(accessibilityConnectionListener)
        if (screenStateReceiverRegistered) {
            try { unregisterReceiver(screenStateReceiver) } catch (_: Throwable) {}
            screenStateReceiverRegistered = false
        }
        ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(applicationContext)
        BlackboxRecorderHelper.stopRecording(applicationContext)
        ParentAlertPushHelper.stopSubscriber()
        try { DeviceActionHelper.releaseAll(applicationContext) } catch (_: Throwable) {}

        releaseStreamingLocks()

        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }

        notifyStateListeners()

        if (shouldRevive) {
            KeepAliveReceiver.scheduleImmediateRevive(applicationContext, 2_000L)
            KeepAliveReceiver.scheduleNextPulse(applicationContext)
            PortalWatchdogJobService.scheduleImmediateRevive(applicationContext)
            PortalWatchdogJobService.scheduleWatchdog(applicationContext)
        }

        super.onDestroy()
    }

    private fun acquireStreamingLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock?.isHeld != true) {
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SentinelCam::ActiveStreamWakeLock"
                ).apply {
                    setReferenceCounted(false)
                    acquire(4 * 60 * 60 * 1000L)
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (wifiLock?.isHeld != true) {
                @Suppress("DEPRECATION")
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(lockMode, "SentinelCam::StreamWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseStreamingLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {
        }
        wakeLock = null

        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Throwable) {
        }
        wifiLock = null
    }

    private fun ensureWebRtcInitialized(): NativeWebRtcEngine {
        var rtc = webRtcEngine
        if (rtc != null) return rtc
        rtc = NativeWebRtcEngine(
            context = this,
            onLocalOfferReady = { sessionId, sdp, fingerprint ->
                signalingEngine?.send(
                    channelId = activeStreamChannelId,
                    payload = JSONObject().apply {
                        put("type", "SDP_OFFER")
                        put("sessionId", sessionId)
                        put("sdp", sdp)
                        put("fingerprint", fingerprint)
                        put("ts", System.currentTimeMillis())
                    },
                    mode = "sess"
                )
            },
            onLocalIceCandidate = { sessionId, candidate ->
                signalingEngine?.send(
                    channelId = activeStreamChannelId,
                    payload = JSONObject().apply {
                        put("type", "ICE_CANDIDATE")
                        put("sessionId", sessionId)
                        put("candidate", candidate.sdp)
                        put("sdpMid", candidate.sdpMid)
                        put("sdpMLineIndex", candidate.sdpMLineIndex)
                        put("ts", System.currentTimeMillis())
                    },
                    mode = "sess"
                )
            },
            onStreamStateChanged = { active, err ->
                isStreaming = active
                currentMediaMode = webRtcEngine?.currentMediaMode ?: "camera"
                if (active) {
                    acquireStreamingLocks()
                    intercomActive = webRtcEngine?.intercomSpeakerActive ?: intercomActive
                } else {
                    releaseStreamingLocks()
                    intercomActive = false
                    activeViewerName = null
                    activeViewerRole = null
                    activeViewerExpiresAt = null
                }
                currentFacing = webRtcEngine?.currentFacing ?: "front"
                currentMic = webRtcEngine?.currentMicEnabled ?: false
                if (err != null) {
                    prefs.appendLog("warn", err)
                    signalingEngine?.send(
                        channelId = activeStreamChannelId,
                        payload = JSONObject().apply {
                            put("type", "STREAM_STATE")
                            put("sessionId", webRtcEngine?.currentSessionId.orEmpty())
                            put("state", "error")
                            put("cameraFacing", currentFacing)
                            put("mediaMode", currentMediaMode)
                            put("micEnabled", false)
                            put("error", err)
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "sess"
                    )
                }
                if (isRunning) {
                    serviceScope.launch(Dispatchers.Main) {
                        updateNotificationAndNotifyListeners()
                        broadcastPresenceNow(activeStreamChannelId)
                    }
                }
            },
            onScreenProjectionEnded = {
                screenProjectionIntent = null
                mediaProjectionFgsPromoted = false
                prefs.globalAllowScreenShare = false
                if (isRunning) {
                    serviceScope.launch(Dispatchers.Main) {
                        updateNotificationAndNotifyListeners()
                    }
                }
            },
            onDataChannelMessage = { p2pMsg ->
                // Security: P2P DataChannel messages only execute on active authenticated control channel
                if (activeStreamChannelId != PAIRING_CHANNEL_ID && resolveGrant(activeStreamChannelId).allowed) {
                    lastViewerSeenMs = System.currentTimeMillis()
                    handleDecryptedSignal(activeStreamChannelId, p2pMsg)
                }
            },
            onDataChannelStateChanged = { isOpen ->
                if (!isOpen && (ReadOnlyScreenOverlay.remoteControlTouchMuted || ReadOnlyScreenOverlay.remoteCurtainDimmed)) {
                    // Dead-man safety: if P2P closes & viewer stops pinging, restore touch & brightness
                    serviceScope.launch(Dispatchers.IO) {
                        delay(12_000L)
                        if (webRtcEngine?.isP2pDataOpen != true &&
                            (System.currentTimeMillis() - lastViewerSeenMs) >= 11_000L
                        ) {
                            ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(applicationContext)
                            if (isRunning) broadcastPresenceNow(activeStreamChannelId)
                        }
                    }
                }
                if (isRunning) {
                    broadcastPresenceNow(activeStreamChannelId)
                }
            }
        )
        webRtcEngine = rtc
        return rtc
    }

    private fun buildAllChannelSpecs(): List<SignalingChannelSpec> {
        val list = ArrayList<SignalingChannelSpec>()
        val ownerKeys = CryptoProtocol.deriveBootstrapKeys(prefs.pairingCode)
        list.add(SignalingChannelSpec(OWNER_CHANNEL_ID, ownerKeys))
        channelKeysById.clear()
        channelKeysById[OWNER_CHANNEL_ID] = ownerKeys

        for (prof in prefs.getAccessProfiles()) {
            try {
                val keys = CryptoProtocol.deriveBootstrapKeys(prof.code)
                list.add(SignalingChannelSpec(prof.id, keys))
                channelKeysById[prof.id] = keys
            } catch (_: Throwable) {
            }
        }

        // Zero-Loss Serverless Family Discovery Channel
        val famKey = prefs.parentFamilyKey
        if (famKey.length == 12) {
            try {
                val famKeys = CryptoProtocol.deriveFamilyDiscoveryKeys(famKey)
                list.add(SignalingChannelSpec(FAMILY_CHANNEL_ID, famKeys))
                channelKeysById[FAMILY_CHANNEL_ID] = famKeys
            } catch (_: Throwable) {
            }
        }

        // Temporary Parent-Generated Pairing Channel
        val pCode = pendingPairCode
        if (!pCode.isNullOrEmpty() && pCode.length == 6) {
            try {
                val pKeys = CryptoProtocol.deriveBootstrapKeys(pCode)
                list.add(SignalingChannelSpec(PAIRING_CHANNEL_ID, pKeys))
                channelKeysById[PAIRING_CHANNEL_ID] = pKeys
            } catch (_: Throwable) {
            }
        }
        return list
    }

    private fun ensureSignalingRunning(forceRebuild: Boolean) {
        if (signalingEngine == null || forceRebuild) {
            val prev = signalingEngine
            signalingEngine = null
            try { prev?.destroy() } catch (_: Throwable) {}
            webRtcEngine?.stopStream()
            releaseStreamingLocks()

            serviceScope.launch(Dispatchers.IO) {
                try {
                    val specs = buildAllChannelSpecs()
                    val ownerWakeTopic = specs.first().keys.wakePushTopic
                    val engine = MqttSignalingEngine(
                        context = applicationContext,
                        initialChannels = specs,
                        primaryWakePushTopic = ownerWakeTopic,
                        onMessageDecrypted = { channelId, json, _ ->
                            handleDecryptedSignal(channelId, json)
                        },
                        onConnectionStateChanged = { connected, brokerLabel ->
                            val wasConnected = mqttConnected
                            mqttConnected = connected
                            activeBrokerLabel = brokerLabel
                            notifyStateListeners()
                            if (connected && !wasConnected) {
                                broadcastPresenceNow(OWNER_CHANNEL_ID)
                                broadcastFamilyAnnounce()
                            }
                        }
                    )
                    signalingEngine = engine
                    engine.start()
                    notifyStateListeners()
                } catch (_: Throwable) {
                }
            }
        } else {
            syncChannelsHot()
        }

        if (!telemetryLoopStarted) {
            telemetryLoopStarted = true
            startEcoTelemetryAndExpiryLoop()
        }
    }

    private fun syncLocationTrackerState() {
        try {
            val shouldTrack = prefs.globalAllowLocation && prefs.globalAllowLocationHistory
            locationTracker?.configureAndSync(shouldTrack, prefs.gpsTrackingMode)
            refreshGpsStaticState()
        } catch (_: Throwable) {
        }
    }

    private fun refreshGpsStaticState() {
        try {
            gpsTrackerState = locationTracker?.trackerState ?: "disabled"
            val stats = locationStore?.getStats()
            if (stats != null) {
                gpsPointsCount = stats.totalPoints
                gpsTodayPointsCount = stats.todayPoints
                gpsLastFixTs = stats.latestTimestamp ?: 0L
            }
        } catch (_: Throwable) {
        }
    }

    fun syncChannelsHot() {
        syncLocationTrackerState()
        ParentAlertPushHelper.syncParentPhoneSubscriber(applicationContext, prefs)
        try { appLockMonitor?.refreshSchedule() } catch (_: Throwable) {}
        val engine = signalingEngine
        if (engine == null) {
            ensureSignalingRunning(forceRebuild = false)
            return
        }
        serviceScope.launch(Dispatchers.IO) {
            try {
                val specs = buildAllChannelSpecs()
                engine.syncChannels(specs)
                enforceActiveViewerValidity()
                broadcastPresenceNow(activeStreamChannelId)
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }
    }

    private fun startEcoTelemetryAndExpiryLoop() {
        // Automatic verified OTA check shortly after boot/service startup
        serviceScope.launch(Dispatchers.IO) {
            delay(25_000L)
            if (isRunning) {
                try {
                    AppUpdateHelper.checkAndDownloadUpdate(
                        context = applicationContext,
                        autoPromptInstall = true,
                        forcePromptIfReady = false,
                        screenInteractive = deviceScreenInteractive
                    )
                } catch (_: Throwable) {
                }
            }
        }
        serviceScope.launch(Dispatchers.IO) {
            var tick = 0
            var lastMaintenancePruneMs = 0L
            var lastAutoUpdateCheckMs = System.currentTimeMillis()
            while (isActive) {
                val viewerActive = isStreaming || (System.currentTimeMillis() - lastViewerSeenMs) < 40_000L
                signalingEngine?.setHighAvailabilityMode(viewerActive)
                signalingEngine?.setDeepIdleMode(!viewerActive && !deviceScreenInteractive)
                // #16 Deep Idle when screen is OFF: 120s ultra-deep sleep (0% CPU, 0 UsageStats reads)
                val sleepMs = when {
                    viewerActive -> 3_000L
                    !deviceScreenInteractive -> 120_000L
                    else -> 60_000L
                }
                delay(sleepMs)
                if (!isRunning) continue
                val now = System.currentTimeMillis()
                // Periodic 6-hour storage maintenance (SQLite WAL truncate + Blackbox rolling cap)
                if (now - lastMaintenancePruneMs > 6L * 3600L * 1000L) {
                    lastMaintenancePruneMs = now
                    try {
                        com.sentinelcam.app.storage.SentinelStoreDb.get(applicationContext).pruneExpiredRecords(now)
                        BlackboxRecorderHelper.pruneOldClips(applicationContext)
                    } catch (_: Throwable) {
                    }
                }
                // Periodic 6-hour verified GitHub Releases auto-update check (works even under parent lock)
                if (now - lastAutoUpdateCheckMs > 6L * 3600L * 1000L) {
                    lastAutoUpdateCheckMs = now
                    try {
                        AppUpdateHelper.checkAndDownloadUpdate(
                            context = applicationContext,
                            autoPromptInstall = true,
                            forcePromptIfReady = false,
                            screenInteractive = deviceScreenInteractive
                        )
                    } catch (_: Throwable) {
                    }
                }
                // Dead-man remote-control safety watchdog: NEVER leave phone stuck with muted touch or dim curtain if viewer vanishes!
                if ((ReadOnlyScreenOverlay.remoteControlTouchMuted || ReadOnlyScreenOverlay.remoteCurtainDimmed) &&
                    !isStreaming &&
                    (now - lastViewerSeenMs) > 90_000L
                ) {
                    ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(applicationContext)
                    SentinelAccessibilityService.releaseRemoteScreenWake()
                }
                if (!isStreaming && (now - lastViewerSeenMs) > 45_000L && (wakeLock?.isHeld == true || wifiLock?.isHeld == true)) {
                    releaseStreamingLocks()
                }
                if (prefs.parentFreeModeUntilMs > 0L && prefs.getEffectiveFreeModeUntilMs(now) <= 0L) {
                    prefs.clearTimedFreeMode()
                    appLockMonitor?.refreshSchedule()
                    pushScreenTimeSnapshotToAllControlChannels()
                    notifyStateListeners()
                }
                if (isStreaming) {
                    enforceActiveViewerValidity()
                }
                tick++
                if (viewerActive && (deviceScreenInteractive || isStreaming) && tick % 2 == 0) {
                    broadcastPresenceNow(activeStreamChannelId)
                }
            }
        }
    }

    private fun isScreenReadyNow(): Boolean {
        val activeScreen = isStreaming && currentMediaMode == "screen"
        return prefs.globalAllowScreenShare && (screenProjectionIntent != null || activeScreen)
    }

    private fun resolveGrant(channelId: String): ResolvedGrant {
        val managed = prefs.parentManaged
        val globalScreen = isScreenReadyNow()
        val globalContacts = managed || prefs.globalAllowContacts
        val globalLocation = managed || prefs.globalAllowLocation
        val globalDevInfo = managed || prefs.globalAllowDeviceInfo
        val globalIntercom = managed || prefs.globalAllowIntercom
        val globalSms = managed || prefs.globalAllowSmsRelay
        val globalControl = managed || prefs.globalAllowDeviceControl

        if (channelId == OWNER_CHANNEL_ID) {
            return ResolvedGrant(
                allowed = true,
                role = "owner",
                name = "Administrateur",
                expiresAt = null,
                allowAudio = true,
                allowSwitchCamera = true,
                allowScreenShare = globalScreen,
                allowContacts = globalContacts,
                allowLocation = globalLocation,
                allowDeviceInfo = globalDevInfo,
                allowIntercom = globalIntercom,
                allowSmsRelay = globalSms,
                allowDeviceControl = globalControl
            )
        }

        val prof = prefs.findAccessProfileById(channelId)
            ?: return ResolvedGrant(
                allowed = false,
                denyReason = "ACCESS_REVOKED",
                denyMessage = "Ce code d’accès a été supprimé par le propriétaire."
            )

        if (!prof.enabled) {
            return ResolvedGrant(
                allowed = false,
                denyReason = "ACCESS_REVOKED",
                denyMessage = "L’accès « ${prof.name} » a été suspendu par le propriétaire.",
                role = prof.role,
                name = prof.name,
                expiresAt = prof.expiresAt
            )
        }

        val exp = prof.expiresAt
        if (exp != null && System.currentTimeMillis() > exp) {
            return ResolvedGrant(
                allowed = false,
                denyReason = "ACCESS_EXPIRED",
                denyMessage = "Le pass temporaire « ${prof.name} » est arrivé à expiration.",
                role = prof.role,
                name = prof.name,
                expiresAt = exp
            )
        }

        return ResolvedGrant(
            allowed = true,
            role = prof.role,
            name = prof.name,
            expiresAt = exp,
            allowAudio = prof.allowAudio,
            allowSwitchCamera = prof.allowSwitchCamera,
            allowScreenShare = globalScreen && prof.allowScreenShare,
            allowContacts = globalContacts && prof.allowContacts,
            allowLocation = globalLocation && prof.allowLocation,
            allowDeviceInfo = globalDevInfo && prof.allowDeviceInfo,
            allowIntercom = globalIntercom && prof.allowIntercom,
            allowSmsRelay = globalSms && prof.allowSmsRelay,
            allowDeviceControl = globalControl && prof.allowDeviceControl
        )
    }

    private fun enforceActiveViewerValidity() {
        if (!isStreaming) return
        val grant = resolveGrant(activeStreamChannelId)
        if (!grant.allowed) {
            val isExpired = grant.denyReason == "ACCESS_EXPIRED"
            kickActiveViewerInternal(
                reasonState = if (isExpired) "expired" else "revoked",
                authReason = grant.denyReason ?: "ACCESS_REVOKED",
                message = grant.denyMessage ?: "Accès terminé."
            )
            return
        }
        // If user revoked screen share while someone was viewing screen -> stop stream immediately
        if (currentMediaMode == "screen" && !grant.allowScreenShare) {
            sleepCameraInternal()
            return
        }
        // If user revoked intercom while someone was broadcasting voice -> mute speaker immediately
        if (intercomActive && !grant.allowIntercom) {
            intercomActive = false
            webRtcEngine?.setIntercomActive(false)
            if (currentMediaMode == "intercom") {
                sleepCameraInternal()
            } else {
                serviceScope.launch(Dispatchers.Main) { updateNotificationAndNotifyListeners() }
            }
        }
    }

    fun kickActiveViewerInternal(
        reasonState: String = "revoked",
        authReason: String = "ACCESS_REVOKED",
        message: String = "Connexion coupée par le propriétaire du smartphone."
    ) {
        val targetCh = activeStreamChannelId
        val activeSession = webRtcEngine?.currentSessionId.orEmpty()
        webRtcEngine?.stopStream()
        releaseStreamingLocks()

        if (activeSession.isNotEmpty()) {
            signalingEngine?.send(
                channelId = targetCh,
                payload = JSONObject().apply {
                    put("type", "STREAM_STATE")
                    put("sessionId", activeSession)
                    put("state", reasonState)
                    put("cameraFacing", currentFacing)
                    put("mediaMode", currentMediaMode)
                    put("micEnabled", false)
                    put("error", message)
                    put("ts", System.currentTimeMillis())
                },
                mode = "sess"
            )
        }

        signalingEngine?.send(
            channelId = targetCh,
            payload = JSONObject().apply {
                put("type", "AUTH_ERR")
                put("reason", authReason)
                put("message", message)
                put("lockoutRemainingMs", 0L)
                put("failedAttempts", 0)
                put("ts", System.currentTimeMillis())
            },
            mode = "boot"
        )

        activeViewerName = null
        activeViewerRole = null
        activeViewerExpiresAt = null
        intercomActive = false
        serviceScope.launch(Dispatchers.Main) {
            dropMediaProjectionFgsIfUnused()
            updateNotificationAndNotifyListeners()
        }
    }

    fun sleepCameraInternal() {
        val targetCh = activeStreamChannelId
        val activeSession = webRtcEngine?.currentSessionId.orEmpty()
        webRtcEngine?.stopStream()
        releaseStreamingLocks()
        intercomActive = false
        activeViewerName = null
        activeViewerRole = null
        activeViewerExpiresAt = null

        if (activeSession.isNotEmpty()) {
            signalingEngine?.send(
                channelId = targetCh,
                payload = JSONObject().apply {
                    put("type", "STREAM_STATE")
                    put("sessionId", activeSession)
                    put("state", "standby")
                    put("cameraFacing", currentFacing)
                    put("mediaMode", currentMediaMode)
                    put("micEnabled", currentMic)
                    put("ts", System.currentTimeMillis())
                },
                mode = "sess"
            )
        }
        serviceScope.launch(Dispatchers.Main) {
            dropMediaProjectionFgsIfUnused()
            updateNotificationAndNotifyListeners()
        }
    }

    private fun dropMediaProjectionFgsIfUnused() {
        val screenActive = isStreaming && currentMediaMode == "screen"
        if (!screenActive && mediaProjectionFgsPromoted) {
            mediaProjectionFgsPromoted = false
            lastAppliedFgType = -1
            startInForegroundSafely(promoteCamera = false, promoteScreen = false)
        }
    }

    private fun broadcastFamilyAnnounce() {
        try {
            if (!channelKeysById.containsKey(FAMILY_CHANNEL_ID)) return
            val bat = readBatteryInfo()
            val now = System.currentTimeMillis()
            signalingEngine?.send(
                channelId = FAMILY_CHANNEL_ID,
                payload = JSONObject().apply {
                    put("type", "FAMILY_ANNOUNCE")
                    put("deviceId", prefs.deviceId)
                    put("deviceName", prefs.deviceName)
                    put("deviceCode", prefs.pairingCode)
                    put("batteryLevel", bat.first)
                    put("isCharging", bat.second)
                    put("portalState", if (isStreaming) "streaming" else "standby")
                    put("pendingRequestsCount", prefs.getPendingTimeRequests().size)
                    put("unpairRequestPending", prefs.unpairRequestPending)
                    put("activeAppLocksCount", prefs.getActiveAppLockRules(now).size)
                    put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > now } ?: 0L)
                    put("lostModeEnabled", prefs.lostModeEnabled)
                    put("ts", now)
                },
                mode = "boot"
            )
        } catch (_: Throwable) {
        }
    }

    private fun buildPortalStatusJson(channelId: String): JSONObject {
        val grant = resolveGrant(channelId)
        val bat = readBatteryInfo()
        val lockoutRem = (prefs.lockoutUntil - System.currentTimeMillis()).coerceAtLeast(0L)
        DeviceSecurityMonitor.evaluateBattery(bat.first, bat.second, prefs)
        val stateStr = when {
            lockoutRem > 0L -> "locked"
            isStreaming -> "streaming"
            else -> "standby"
        }

        return JSONObject().apply {
            put("type", "PORTAL_STATUS")
            put("deviceId", prefs.deviceId)
            put("deviceName", prefs.deviceName)
            put("portalState", stateStr)
            put("paired", !prefs.pairedTokenId.isNullOrEmpty())
            put("pairedTokenId", prefs.pairedTokenId ?: JSONObject.NULL)
            put("lockoutRemainingMs", lockoutRem)
            put("failedAttempts", prefs.failedAttempts)
            put("batteryLevel", bat.first)
            put("isCharging", bat.second)
            put("networkType", readNetworkTypeLabel())
            put("cameraFacing", currentFacing)
            put("mediaMode", currentMediaMode)
            put("micEnabled", currentMic)
            put("uptimeSec", ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L))
            put("accessRole", grant.role)
            put("accessName", grant.name)
            put("accessExpiresAt", grant.expiresAt ?: JSONObject.NULL)
            put("allowAudio", grant.allowAudio)
            put("allowSwitchCamera", grant.allowSwitchCamera)
            put("allowScreenShare", grant.allowScreenShare)
            put("allowContacts", grant.allowContacts)
            put("allowLocation", grant.allowLocation)
            put("allowDeviceInfo", grant.allowDeviceInfo)
            put("allowIntercom", grant.allowIntercom)
            put("allowSmsRelay", grant.allowSmsRelay)
            put("allowDeviceControl", grant.allowDeviceControl)
            put("intercomActive", intercomActive)
            put("torchEnabled", DeviceActionHelper.torchEnabled)
            put("ringingActive", DeviceActionHelper.ringingActive)
            put("activeAppLocksCount", prefs.getActiveAppLockRules().size)
            put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
            put("adminProtectionEnabled", prefs.adminProtectionEnabled)
            put("hasAdminPin", prefs.hasAdminPin())
            put("deviceAdminActive", ScreenTimeHelper.isDeviceAdminActive(applicationContext))
            put("lostModeEnabled", prefs.lostModeEnabled)
            put("curfewEnabled", prefs.curfewEnabled)
            put("schoolModeUntilMs", prefs.schoolModeUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
            put("blockSettingsAndStore", prefs.blockSettingsAndStore)
            put("pendingRequestsCount", prefs.getPendingTimeRequests().size)
            put("securityAlertsCount", prefs.getSecurityEvents().size)
            put("allowGallery", (prefs.parentManaged || prefs.globalAllowGallery) && GalleryHelper.hasGalleryPermission(applicationContext))
            put("hasGalleryPermission", GalleryHelper.hasGalleryPermission(applicationContext))
            put("aiBlurFaces", false)
            put("aiBlurNsfw", false)
            put("aiNsfwStrict", false)
            put("aiShieldRunning", false)
            put("aiShieldAutonomous", false)
            put("aiShieldNeedsConsent", false)
            put("timelineCaptureEnabled", false)
            put("timelineRunning", false)
            put("timelineNeedsConsent", false)
            put("parentManaged", prefs.parentManaged)
            put("unpairRequestPending", prefs.unpairRequestPending)
            put("unpairRequestedAt", prefs.unpairRequestedAt)
            put("pfsEnabled", lastSessionPfs)
            put("gpsTrackerState", gpsTrackerState)
            put("gpsTrackingMode", prefs.gpsTrackingMode)
            put("gpsPointsCount", gpsPointsCount)
            put("gpsTodayPointsCount", gpsTodayPointsCount)
            put("offlineRecordingActive", BlackboxRecorderHelper.isRecording)
            put("offlineRecordingMode", if (BlackboxRecorderHelper.isRecording) BlackboxRecorderHelper.activeMode else "")
            put("remoteTouchMuted", ReadOnlyScreenOverlay.remoteControlTouchMuted)
            put("remoteCurtainDimmed", ReadOnlyScreenOverlay.remoteCurtainDimmed)
            put("screenInteractive", deviceScreenInteractive)
            put("keyguardLocked", SentinelAccessibilityService.isDeviceKeyguardLocked(applicationContext))
            put("p2pDataOpen", webRtcEngine?.isP2pDataOpen == true)
            put("permissionsHealth", buildPermissionsHealthJson())
            put("ts", System.currentTimeMillis())
        }
    }

    private fun buildPermissionsHealthJson(): JSONObject {
        val ctx = applicationContext
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val cam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val loc = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val bgLoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            loc
        }
        val gallery = GalleryHelper.hasGalleryPermission(ctx)
        val storageManage = GalleryHelper.hasStorageManagePermission(ctx)
        val usageAccess = ScreenTimeHelper.hasUsageAccess(ctx)
        val overlay = ScreenTimeHelper.hasOverlayPermission(ctx)
        val batteryUnrestricted = try {
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        } catch (_: Throwable) {
            false
        }
        val contacts = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val readSms = SmsInboxHelper.hasReadSmsPermission(ctx)
        val sendSms = SmsInboxHelper.hasSendSmsPermission(ctx)
        val deviceAdmin = ScreenTimeHelper.isDeviceAdminActive(ctx)
        val brand = (Build.MANUFACTURER ?: "Android").trim().replaceFirstChar { it.uppercase() }

        return JSONObject().apply {
            put("camera", cam)
            put("microphone", mic)
            put("location", loc)
            put("backgroundLocation", bgLoc)
            put("contacts", contacts)
            put("readSms", readSms)
            put("sendSms", sendSms)
            put("callLog", CallLogHelper.hasCallLogPermission(ctx))
            put("callScreening", CallLogHelper.hasCallScreeningRole(ctx))
            put("notificationListener", SentinelNotificationService.isNotificationAccessEnabled(ctx))
            put("writeSettings", SystemControlHelper.canWriteSystemSettings(ctx))
            put("gallery", gallery)
            put("storageManage", storageManage)
            put("usageAccess", usageAccess)
            put("overlay", overlay)
            put("accessibilityService", SentinelAccessibilityService.isAccessibilityEnabled(ctx))
            put("batteryUnrestricted", batteryUnrestricted)
            put("deviceAdmin", deviceAdmin)
            put("manufacturer", brand)
        }
    }

    private fun broadcastPresenceNow(channelId: String) {
        try {
            val status = buildPortalStatusJson(channelId)
            signalingEngine?.send(channelId, status, mode = "boot", toPresence = true)
            webRtcEngine?.sendTelemetryOverDataChannel(status)
        } catch (_: Throwable) {
        }
    }

    private fun startRequestedMedia(
        channelId: String,
        grant: ResolvedGrant,
        sessionId: String,
        mediaMode: String,
        reqFacing: String,
        reqAudio: Boolean,
        quality: String
    ) {
        if (mediaMode == "data") {
            if (!isStreaming) {
                activeStreamChannelId = channelId
                acquireStreamingLocks()
                ensureWebRtcInitialized().startDataOnlyStream(sessionId)
            }
            return
        }

        if (mediaMode == "intercom") {
            if (!grant.allowIntercom) {
                signalingEngine?.send(
                    channelId = channelId,
                    payload = JSONObject().apply {
                        put("type", "STREAM_STATE")
                        put("sessionId", sessionId)
                        put("state", "error")
                        put("cameraFacing", currentFacing)
                        put("mediaMode", "intercom")
                        put("micEnabled", false)
                        put("error", "Le propriétaire n’a pas autorisé le haut-parleur Talkie.")
                        put("ts", System.currentTimeMillis())
                    },
                    mode = "sess"
                )
                return
            }

            activeStreamChannelId = channelId
            activeViewerName = grant.name
            activeViewerRole = grant.role
            activeViewerExpiresAt = grant.expiresAt
            currentMediaMode = "intercom"
            intercomActive = true
            if (channelId != OWNER_CHANNEL_ID) {
                prefs.touchProfileLastAccess(channelId)
            }
            acquireStreamingLocks()
            ensureWebRtcInitialized().startIntercomOnlyStream(sessionId)
            serviceScope.launch(Dispatchers.Main) { updateNotificationAndNotifyListeners() }
        } else if (mediaMode == "screen") {
            val projIntent = screenProjectionIntent
            if (!grant.allowScreenShare || projIntent == null) {
                signalingEngine?.send(
                    channelId = channelId,
                    payload = JSONObject().apply {
                        put("type", "STREAM_STATE")
                        put("sessionId", sessionId)
                        put("state", "error")
                        put("cameraFacing", currentFacing)
                        put("mediaMode", "screen")
                        put("micEnabled", false)
                        put("error", "Le propriétaire doit activer « Autoriser le partage d’écran » sur son smartphone.")
                        put("ts", System.currentTimeMillis())
                    },
                    mode = "sess"
                )
                return
            }

            // Ensure FGS is promoted with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION before MediaProjection init!
            if (!mediaProjectionFgsPromoted) {
                startInForegroundSafely(promoteCamera = false, promoteScreen = true)
            }

            // Pass the original system consent Intent directly (avoids losing Binder extras on Android 14+)
            val intentToUse = projIntent
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                screenProjectionIntent = null
            }

            val effectiveAudio = if (grant.allowAudio) reqAudio else false
            activeStreamChannelId = channelId
            activeViewerName = grant.name
            activeViewerRole = grant.role
            activeViewerExpiresAt = grant.expiresAt
            currentMediaMode = "screen"
            intercomActive = false
            if (channelId != OWNER_CHANNEL_ID) {
                prefs.touchProfileLastAccess(channelId)
            }
            acquireStreamingLocks()
            ensureWebRtcInitialized().startScreenStream(
                sessionId = sessionId,
                projectionIntent = intentToUse,
                enableAudio = effectiveAudio,
                quality = quality,
                allowIntercom = grant.allowIntercom
            )
            serviceScope.launch(Dispatchers.Main) { updateNotificationAndNotifyListeners() }
        } else {
            // Always guarantee CAMERA + MICROPHONE FGS types are active before opening Camera2!
            if (!cameraFgsPromoted) {
                startInForegroundSafely(promoteCamera = true, promoteScreen = false)
            }
            val effectiveFacing = if (grant.allowSwitchCamera) reqFacing else "front"
            val effectiveAudio = if (grant.allowAudio) reqAudio else false
            activeStreamChannelId = channelId
            activeViewerName = grant.name
            activeViewerRole = grant.role
            activeViewerExpiresAt = grant.expiresAt
            currentMediaMode = "camera"
            intercomActive = false
            if (channelId != OWNER_CHANNEL_ID) {
                prefs.touchProfileLastAccess(channelId)
            }
            acquireStreamingLocks()
            ensureWebRtcInitialized().startStream(
                sessionId = sessionId,
                facing = effectiveFacing,
                enableAudio = effectiveAudio,
                quality = quality,
                allowIntercom = grant.allowIntercom
            )
            serviceScope.launch(Dispatchers.Main) { updateNotificationAndNotifyListeners() }
        }
    }

    private fun handleDecryptedSignal(channelId: String, msg: JSONObject) {
        if (!isRunning) return

        // 1. Zero-Loss Serverless Family Discovery Channel
        if (channelId == FAMILY_CHANNEL_ID) {
            if (msg.optString("type") == "FAMILY_DISCOVER") {
                val bat = readBatteryInfo()
                val now = System.currentTimeMillis()
                signalingEngine?.send(
                    channelId = FAMILY_CHANNEL_ID,
                    payload = JSONObject().apply {
                        put("type", "FAMILY_ANNOUNCE")
                        put("deviceId", prefs.deviceId)
                        put("deviceName", prefs.deviceName)
                        put("deviceCode", prefs.pairingCode)
                        put("batteryLevel", bat.first)
                        put("isCharging", bat.second)
                        put("portalState", if (isStreaming) "streaming" else "standby")
                        put("pendingRequestsCount", prefs.getPendingTimeRequests().size)
                        put("unpairRequestPending", prefs.unpairRequestPending)
                        put("activeAppLocksCount", prefs.getActiveAppLockRules(now).size)
                        put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > now } ?: 0L)
                        put("lostModeEnabled", prefs.lostModeEnabled)
                        put("ts", now)
                    },
                    mode = "boot"
                )
            }
            return
        }

        // 2. Parent-Initiated One-Time Pairing Channel
        if (channelId == PAIRING_CHANNEL_ID) {
            if (msg.optString("type") == "PAIR_BIND") {
                val famKey = CryptoProtocol.normalizeFamilyKey(msg.optString("familyKey", ""))
                val assignedCode = CryptoProtocol.normalizePairingCode(msg.optString("deviceCode", ""))
                val initialPin = msg.optString("adminPin", "").trim()
                if (famKey.length == 12 && assignedCode.length == 6) {
                    // Ensure Self-Control mode never clashes with Parent-Managed mode
                    try {
                        com.sentinelcam.app.selfcontrol.SelfControlStore(applicationContext).selfControlEnabled = false
                    } catch (_: Throwable) {
                    }
                    prefs.parentFamilyKey = famKey
                    prefs.setPairingCodeDirect(assignedCode)
                    prefs.parentManaged = true
                    prefs.settingsUnlockUntilMs = 0L
                    prefs.unpairRequestPending = false
                    prefs.unpairRequestedAt = 0L
                    prefs.onboardingCompleted = true
                    prefs.userManuallyStopped = false
                    prefs.adminProtectionEnabled = true
                    prefs.surgicalSettingsPinEnabled = true
                    prefs.backdoorGuardEnabled = true
                    prefs.blockSettingsAndStore = false
                    prefs.globalAllowDeviceControl = true
                    prefs.globalAllowLocation = true
                    prefs.globalAllowLocationHistory = true
                    prefs.globalAllowGallery = true
                    prefs.globalAllowContacts = false
                    prefs.globalAllowSmsRelay = false
                    prefs.globalAllowDeviceInfo = true
                    prefs.globalAllowIntercom = true
                    if (initialPin.length in 4..12) {
                        prefs.setAdminPin(initialPin)
                    }
                    PortalWatchdogJobService.scheduleWatchdog(applicationContext)
                    KeepAliveReceiver.scheduleNextPulse(applicationContext)
                    serviceScope.launch(Dispatchers.Main) {
                        startInForegroundSafely(promoteCamera = true, promoteScreen = false)
                    }
                    appLockMonitor?.refreshSchedule()
                    prefs.appendSecurityEvent(
                        "admin",
                        "Appareil associé à l’administrateur",
                        "Gestion à distance et protection Paramètres verrouillées par défaut."
                    )

                    signalingEngine?.send(
                        channelId = PAIRING_CHANNEL_ID,
                        payload = JSONObject().apply {
                            put("type", "PAIR_CONFIRMED")
                            put("deviceId", prefs.deviceId)
                            put("deviceName", prefs.deviceName)
                            put("deviceCode", assignedCode)
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "boot"
                    )

                    pendingPairJob?.cancel()
                    pendingPairJob = null
                    pendingPairCode = null
                    pairStatus = "paired"

                    serviceScope.launch {
                        delay(450L)
                        if (!isStreaming) signalingEngine?.setHighAvailabilityMode(false)
                        updateNotificationAndNotifyListeners()
                        syncChannelsHot()
                    }
                }
            }
            return
        }

        val grant = resolveGrant(channelId)
        if (!grant.allowed) {
            signalingEngine?.send(
                channelId = channelId,
                payload = JSONObject().apply {
                    put("type", "AUTH_ERR")
                    put("reason", grant.denyReason ?: "ACCESS_REVOKED")
                    put("message", grant.denyMessage ?: "Accès non autorisé.")
                    put("lockoutRemainingMs", 0L)
                    put("failedAttempts", 0)
                    put("ts", System.currentTimeMillis())
                },
                mode = "boot"
            )
            return
        }

        lastViewerSeenMs = System.currentTimeMillis()

        try {
            when (msg.optString("type")) {
                "HELLO_WAKE" -> handleHelloWake(channelId, grant, msg)

                "PING_STATUS" -> {
                    signalingEngine?.send(channelId, buildPortalStatusJson(channelId), mode = "boot")
                }

                "CMD_START_STREAM" -> {
                    val sessionId = msg.optString("sessionId", "")
                    val mediaMode = msg.optString("mediaMode", "camera")
                    val reqFacing = msg.optString("cameraFacing", "front")
                    val reqAudio = msg.optBoolean("enableAudio", false)
                    val quality = msg.optString("quality", "hd")
                    if (sessionId.isNotEmpty()) {
                        startRequestedMedia(channelId, grant, sessionId, mediaMode, reqFacing, reqAudio, quality)
                    }
                }

                "CMD_STOP_STREAM" -> {
                    val sessionId = msg.optString("sessionId", "")
                    if (channelId == activeStreamChannelId || channelId == OWNER_CHANNEL_ID) {
                        webRtcEngine?.stopStream()
                        releaseStreamingLocks()
                        intercomActive = false
                        activeViewerName = null
                        activeViewerRole = null
                        activeViewerExpiresAt = null
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "STREAM_STATE")
                                put("sessionId", sessionId)
                                put("state", "standby")
                                put("cameraFacing", currentFacing)
                                put("mediaMode", currentMediaMode)
                                put("micEnabled", currentMic)
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                        serviceScope.launch(Dispatchers.Main) {
                            dropMediaProjectionFgsIfUnused()
                            updateNotificationAndNotifyListeners()
                        }
                    }
                }

                "CMD_INTERCOM_STATE" -> {
                    if (grant.allowIntercom && (channelId == activeStreamChannelId || channelId == OWNER_CHANNEL_ID)) {
                        val active = msg.optBoolean("active", false)
                        intercomActive = active
                        webRtcEngine?.setIntercomActive(active)
                        serviceScope.launch(Dispatchers.Main) {
                            dropMediaProjectionFgsIfUnused()
                            updateNotificationAndNotifyListeners()
                        }
                        broadcastPresenceNow(channelId)
                    }
                }

                "CMD_SWITCH_CAMERA" -> {
                    if (grant.allowSwitchCamera && (channelId == activeStreamChannelId || channelId == OWNER_CHANNEL_ID)) {
                        val targetFacing = msg.optString("cameraFacing", "front")
                        webRtcEngine?.switchCamera(targetFacing)
                        currentFacing = targetFacing
                        broadcastPresenceNow(channelId)
                        notifyStateListeners()
                    }
                }

                "CMD_TOGGLE_MIC" -> {
                    if (grant.allowAudio && (channelId == activeStreamChannelId || channelId == OWNER_CHANNEL_ID)) {
                        val enableAudio = msg.optBoolean("enableAudio", false)
                        webRtcEngine?.setMicrophoneEnabled(enableAudio)
                        currentMic = enableAudio
                        broadcastPresenceNow(channelId)
                        notifyStateListeners()
                    }
                }

                "CMD_GET_CONTACTS" -> {
                    val reqId = msg.optString("requestId", "")
                    signalingEngine?.send(
                        channelId = channelId,
                        payload = JSONObject().apply {
                            put("type", "DATA_CONTACTS")
                            put("requestId", reqId)
                            put("contacts", org.json.JSONArray())
                            put("totalCount", 0)
                            put("error", "Accès au répertoire Contacts retiré dans cette version.")
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "sess"
                    )
                }

                "CMD_GET_LOCATION" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowLocation) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_LOCATION")
                                put("requestId", reqId)
                                put("location", JSONObject.NULL)
                                put("error", "Le propriétaire n’a pas autorisé le partage de la localisation GPS.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        val tracker = locationTracker
                        if (tracker != null) {
                            tracker.requestSingleFreshFix { rec, err ->
                                signalingEngine?.send(
                                    channelId = channelId,
                                    payload = JSONObject().apply {
                                        put("type", "DATA_LOCATION")
                                        put("requestId", reqId)
                                        put("location", rec?.toFullLocationJson() ?: JSONObject.NULL)
                                        put("trackerState", gpsTrackerState)
                                        put("trackingMode", prefs.gpsTrackingMode)
                                        if (err != null) put("error", err)
                                        put("ts", System.currentTimeMillis())
                                    },
                                    mode = "sess"
                                )
                            }
                        } else {
                            serviceScope.launch(Dispatchers.IO) {
                                val (locJson, err) = DeviceDataHelper.readBestKnownLocation(applicationContext)
                                signalingEngine?.send(
                                    channelId = channelId,
                                    payload = JSONObject().apply {
                                        put("type", "DATA_LOCATION")
                                        put("requestId", reqId)
                                        put("location", locJson ?: JSONObject.NULL)
                                        if (err != null) put("error", err)
                                        put("ts", System.currentTimeMillis())
                                    },
                                    mode = "sess"
                                )
                            }
                        }
                    }
                }

                "CMD_GET_LOCATION_HISTORY" -> {
                    val reqId = msg.optString("requestId", "")
                    val nowMs = System.currentTimeMillis()
                    val fromTs = msg.optLong("fromTs", nowMs - 24L * 3600L * 1000L)
                    val toTs = msg.optLong("toTs", nowMs)
                    val maxPoints = msg.optInt("maxPoints", 1800).coerceIn(50, 2500)

                    if (!grant.allowLocation) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_LOCATION_HISTORY")
                                put("requestId", reqId)
                                put("chunkIndex", 0)
                                put("totalChunks", 1)
                                put("points", org.json.JSONArray())
                                put("rawPointCount", 0)
                                put("totalDistanceMeters", 0.0)
                                put("maxSpeedKmh", 0.0)
                                put("stopsCount", 0)
                                put("trackerState", gpsTrackerState)
                                put("trackingMode", prefs.gpsTrackingMode)
                                put("error", "Le propriétaire n’a pas autorisé le partage de la localisation GPS.")
                                put("ts", nowMs)
                            },
                            mode = "sess"
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            val store = locationStore
                            val res = store?.queryRange(fromTs, toTs, maxPoints)
                            if (res == null || res.points.isEmpty()) {
                                signalingEngine?.send(
                                    channelId = channelId,
                                    payload = JSONObject().apply {
                                        put("type", "DATA_LOCATION_HISTORY")
                                        put("requestId", reqId)
                                        put("chunkIndex", 0)
                                        put("totalChunks", 1)
                                        put("points", org.json.JSONArray())
                                        put("rawPointCount", 0)
                                        put("totalDistanceMeters", 0.0)
                                        put("maxSpeedKmh", 0.0)
                                        put("stopsCount", 0)
                                        put("trackerState", gpsTrackerState)
                                        put("trackingMode", prefs.gpsTrackingMode)
                                        put("ts", System.currentTimeMillis())
                                    },
                                    mode = "sess"
                                )
                            } else {
                                // Send compact E2EE chunks (240 points/chunk) so even 30-day offline logs transfer smoothly
                                val chunkSize = 240
                                val totalChunks = ((res.points.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                                for (chunkIdx in 0 until totalChunks) {
                                    val start = chunkIdx * chunkSize
                                    val end = minOf(start + chunkSize, res.points.size)
                                    val arr = org.json.JSONArray()
                                    for (i in start until end) {
                                        arr.put(res.points[i].toCompactJsonArray())
                                    }
                                    signalingEngine?.send(
                                        channelId = channelId,
                                        payload = JSONObject().apply {
                                            put("type", "DATA_LOCATION_HISTORY")
                                            put("requestId", reqId)
                                            put("chunkIndex", chunkIdx)
                                            put("totalChunks", totalChunks)
                                            put("points", arr)
                                            put("rawPointCount", res.rawPointCount)
                                            put("totalDistanceMeters", Math.round(res.totalDistanceMeters).toDouble())
                                            put("maxSpeedKmh", res.maxSpeedKmh)
                                            put("stopsCount", res.stopsCount)
                                            put("trackerState", gpsTrackerState)
                                            put("trackingMode", prefs.gpsTrackingMode)
                                            put("ts", System.currentTimeMillis())
                                        },
                                        mode = "sess"
                                    )
                                    if (totalChunks > 1) delay(45L)
                                }
                            }
                        }
                    }
                }

                "CMD_CLEAR_LOCATION_HISTORY" -> {
                    if (channelId == OWNER_CHANNEL_ID) {
                        serviceScope.launch(Dispatchers.IO) {
                            locationStore?.clearAll()
                            refreshGpsStaticState()
                            broadcastPresenceNow(channelId)
                            notifyStateListeners()
                        }
                    }
                }

                "CMD_GET_DEVICE_INFO" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceInfo) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_DEVICE_INFO")
                                put("requestId", reqId)
                                put("info", JSONObject.NULL)
                                put("error", "Accès aux infos appareil désactivé.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        val bat = readBatteryInfo()
                        val infoJson = DeviceDataHelper.readDeviceInfo(
                            deviceName = prefs.deviceName,
                            batteryLevel = bat.first,
                            isCharging = bat.second,
                            networkType = readNetworkTypeLabel(),
                            uptimeSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                        )
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_DEVICE_INFO")
                                put("requestId", reqId)
                                put("info", infoJson)
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    }
                }

                "CMD_SEND_SMS" -> {
                    val reqId = msg.optString("requestId", "")
                    val phone = msg.optString("phoneNumber", "")
                    signalingEngine?.send(
                        channelId = channelId,
                        payload = JSONObject().apply {
                            put("type", "DATA_SMS_RESULT")
                            put("requestId", reqId)
                            put("success", false)
                            put("phoneNumber", phone)
                            put("error", "Envoi de SMS à distance désactivé (lecture seule uniquement).")
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "sess"
                    )
                }

                "CMD_TOGGLE_TORCH" -> {
                    val enable = msg.optBoolean("enable", !DeviceActionHelper.torchEnabled)
                    DeviceActionHelper.setTorch(applicationContext, enable)
                    broadcastPresenceNow(channelId)
                }

                "CMD_RING_DEVICE" -> {
                    if (grant.allowIntercom || channelId == OWNER_CHANNEL_ID) {
                        val active = msg.optBoolean("active", true)
                        val durationSec = msg.optInt("durationSec", 15)
                        DeviceActionHelper.setRinging(applicationContext, active, durationSec) {
                            broadcastPresenceNow(channelId)
                        }
                    }
                }

                "CMD_SPEAK_TEXT" -> {
                    if (grant.allowIntercom) {
                        val text = msg.optString("text", "")
                        if (text.isNotBlank()) {
                            DeviceActionHelper.speakText(applicationContext, text)
                        }
                    }
                }

                "CMD_LOCK_SCREEN" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "lock_screen")
                                put("success", false)
                                put("error", "Le contrôle d’écran n’est pas autorisé pour cet accès.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        val (ok, err) = ScreenTimeHelper.lockScreenNow(applicationContext)
                        if (ok) {
                            prefs.appendLog("security", "Écran verrouillé à distance par ${grant.name}.")
                        }
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "lock_screen")
                                put("success", ok)
                                if (err != null) put("error", err)
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                        notifyStateListeners()
                    }
                }

                "CMD_GET_SCREEN_TIME" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_SCREEN_TIME")
                                put("requestId", reqId)
                                put("error", "Le contrôle du temps d’écran n’est pas autorisé pour cet accès.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                            report.put("type", "DATA_SCREEN_TIME")
                            report.put("requestId", reqId)
                            report.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, report, mode = "sess")
                        }
                    }
                }

                "CMD_SET_APP_LOCK" -> {
                    val reqId = msg.optString("requestId", "")
                    val pkg = msg.optString("packageName", "").trim()
                    val appName = msg.optString("appName", pkg).trim()
                    val durationMin = msg.optInt("durationMinutes", 0)
                    val explicitUntil = msg.optLong("untilMs", 0L)

                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "app_lock")
                                put("success", false)
                                put("error", "Le verrouillage d’applications n’est pas autorisé pour cet accès.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else if (pkg.isNotEmpty() && !ScreenTimeHelper.isProtectedSystemPackage(applicationContext, pkg)) {
                        val now = System.currentTimeMillis()
                        val targetUntil = when {
                            explicitUntil > now -> explicitUntil
                            durationMin > 0 -> now + durationMin * 60_000L
                            else -> 0L
                        }
                        if (targetUntil > now) {
                            prefs.setAppLockRule(pkg, appName, targetUntil)
                            prefs.appendLog("security", "Application verrouillée : $appName ($durationMin min)")
                        } else {
                            prefs.removeAppLockRule(pkg)
                            val lowerPkg = pkg.lowercase(java.util.Locale.US)
                            if (lowerPkg == "com.android.vending" ||
                                lowerPkg.contains("galaxyapps") ||
                                lowerPkg.contains("appmarket") ||
                                lowerPkg.contains("xiaomi.market") ||
                                lowerPkg.contains("heytap.market")
                            ) {
                                // Never keep Play Store locked via Anti-Bypass when Parent explicitly unlocks it!
                                prefs.blockSettingsAndStore = false
                            }
                            prefs.appendLog("security", "Application débloquée : $appName")
                        }
                        appLockMonitor?.refreshSchedule()

                        serviceScope.launch(Dispatchers.IO) {
                            val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                            report.put("type", "DATA_SCREEN_TIME")
                            report.put("requestId", reqId)
                            report.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, report, mode = "sess")

                            signalingEngine?.send(
                                channelId = channelId,
                                payload = JSONObject().apply {
                                    put("type", "DATA_CONTROL_RESULT")
                                    put("requestId", reqId)
                                    put("action", "app_lock")
                                    put("success", true)
                                    put("ts", System.currentTimeMillis())
                                },
                                mode = "sess"
                            )
                            broadcastPresenceNow(channelId)
                            notifyStateListeners()
                        }
                    }
                }

                "CMD_SET_SCREEN_PAUSE" -> {
                    val reqId = msg.optString("requestId", "")
                    val durationMin = msg.optInt("durationMinutes", 0)
                    val lockImmediately = msg.optBoolean("lockImmediately", true)
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "screen_pause")
                                put("success", false)
                                put("error", "Le contrôle d’écran n’est pas autorisé pour cet accès.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        val now = System.currentTimeMillis()
                        val targetUntil = if (durationMin > 0) now + durationMin * 60_000L else 0L
                        prefs.screenPausedUntilMs = targetUntil
                        appLockMonitor?.refreshSchedule()
                        if (targetUntil > now) {
                            prefs.appendLog("security", "Appareil mis en pause ($durationMin min).")
                            if (lockImmediately) {
                                ScreenTimeHelper.lockScreenNow(applicationContext)
                            }
                        } else {
                            prefs.appendLog("security", "Pause de l’appareil levée.")
                        }

                        serviceScope.launch(Dispatchers.IO) {
                            val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                            report.put("type", "DATA_SCREEN_TIME")
                            report.put("requestId", reqId)
                            report.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, report, mode = "sess")

                            signalingEngine?.send(
                                channelId = channelId,
                                payload = JSONObject().apply {
                                    put("type", "DATA_CONTROL_RESULT")
                                    put("requestId", reqId)
                                    put("action", "screen_pause")
                                    put("success", true)
                                    put("ts", System.currentTimeMillis())
                                },
                                mode = "sess"
                            )
                            broadcastPresenceNow(channelId)
                            notifyStateListeners()
                        }
                    }
                }

                "CMD_CLEAR_ALL_APP_LOCKS" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "clear_locks")
                                put("success", false)
                                put("error", "Le contrôle d’écran n’est pas autorisé pour cet accès.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        prefs.clearAllAppLocks()
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog("security", "Tous les blocages d’applis levés par ${grant.name}.")
                        serviceScope.launch(Dispatchers.IO) {
                            val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                            report.put("type", "DATA_SCREEN_TIME")
                            report.put("requestId", reqId)
                            report.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, report, mode = "sess")

                            signalingEngine?.send(
                                channelId = channelId,
                                payload = JSONObject().apply {
                                    put("type", "DATA_CONTROL_RESULT")
                                    put("requestId", reqId)
                                    put("action", "clear_locks")
                                    put("success", true)
                                    put("ts", System.currentTimeMillis())
                                },
                                mode = "sess"
                            )
                            broadcastPresenceNow(channelId)
                            notifyStateListeners()
                        }
                    }
                }

                "CMD_SET_ADMIN_PIN" -> {
                    val reqId = msg.optString("requestId", "")
                    val newPin = msg.optString("newPin", "").trim()
                    val enableProtection = msg.optBoolean("enableProtection", true)
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "set_admin_pin")
                                put("success", false)
                                put("error", "Seul un accès Parent / Propriétaire autorisé peut modifier le code administrateur.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else if (newPin.length < 4 || newPin.length > 12) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CONTROL_RESULT")
                                put("requestId", reqId)
                                put("action", "set_admin_pin")
                                put("success", false)
                                put("error", "Le code administrateur doit contenir entre 4 et 12 caractères.")
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        try {
                            prefs.setAdminPin(newPin)
                            if (enableProtection) {
                                prefs.adminProtectionEnabled = true
                            }
                            prefs.appendLog("security", "Code administrateur modifié à distance par ${grant.name}.")
                            signalingEngine?.send(
                                channelId = channelId,
                                payload = JSONObject().apply {
                                    put("type", "DATA_CONTROL_RESULT")
                                    put("requestId", reqId)
                                    put("action", "set_admin_pin")
                                    put("success", true)
                                    put("ts", System.currentTimeMillis())
                                },
                                mode = "sess"
                            )
                            broadcastPresenceNow(channelId)
                            notifyStateListeners()
                        } catch (t: Throwable) {
                            signalingEngine?.send(
                                channelId = channelId,
                                payload = JSONObject().apply {
                                    put("type", "DATA_CONTROL_RESULT")
                                    put("requestId", reqId)
                                    put("action", "set_admin_pin")
                                    put("success", false)
                                    put("error", t.message ?: "Impossible de modifier le code administrateur.")
                                    put("ts", System.currentTimeMillis())
                                },
                                mode = "sess"
                            )
                        }
                    }
                }

                "CMD_SET_CURFEW" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "curfew", false, "Contrôle non autorisé.")
                    } else {
                        prefs.curfewEnabled = msg.optBoolean("enabled", false)
                        prefs.curfewStartMin = msg.optInt("startMin", prefs.curfewStartMin)
                        prefs.curfewEndMin = msg.optInt("endMin", prefs.curfewEndMin)
                        prefs.curfewDaysMask = msg.optInt("daysMask", prefs.curfewDaysMask)
                        prefs.curfewBypassUntilMs = 0L
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog(
                            "security",
                            if (prefs.curfewEnabled) "Couvre-feu activé par ${grant.name}." else "Couvre-feu désactivé par ${grant.name}."
                        )
                        pushScreenTimeAndResult(channelId, reqId, "curfew")
                    }
                }

                "CMD_SET_APP_QUOTA" -> {
                    val reqId = msg.optString("requestId", "")
                    val pkg = msg.optString("packageName", "").trim()
                    val appName = msg.optString("appName", pkg).trim()
                    val limitMin = msg.optInt("dailyLimitMinutes", 0)
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "app_quota", false, "Contrôle non autorisé.")
                    } else if (pkg.isEmpty()) {
                        sendControlResult(channelId, reqId, "app_quota", false, "Application invalide.")
                    } else {
                        prefs.setAppQuota(pkg, appName, limitMin)
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog(
                            "security",
                            if (limitMin > 0) "Quota $appName fixé à $limitMin min/jour par ${grant.name}."
                            else "Quota $appName retiré par ${grant.name}."
                        )
                        pushScreenTimeAndResult(channelId, reqId, "app_quota")
                    }
                }

                "CMD_SAVE_APP_GROUP_QUOTA" -> {
                    val reqId = msg.optString("requestId", "")
                    val id = msg.optString("id", "").trim()
                    val delete = msg.optBoolean("delete", false)
                    val name = msg.optString("name", "").trim()
                    val limitMin = msg.optInt("dailyLimitMinutes", 0)
                    val pkgsArr = msg.optJSONArray("packages")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "app_group_quota", false, "Contrôle non autorisé.")
                    } else if (delete && id.isNotEmpty()) {
                        prefs.deleteAppGroupQuota(id)
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog("security", "Quota de groupe supprimé par ${grant.name}.")
                        pushScreenTimeAndResult(channelId, reqId, "app_group_quota")
                    } else {
                        val pkgs = ArrayList<String>()
                        if (pkgsArr != null) {
                            for (i in 0 until pkgsArr.length()) {
                                val p = pkgsArr.optString(i, "").trim()
                                if (p.isNotEmpty()) pkgs.add(p)
                            }
                        }
                        if (pkgs.isEmpty() || limitMin <= 0) {
                            sendControlResult(
                                channelId,
                                reqId,
                                "app_group_quota",
                                false,
                                "Sélectionnez au moins une application et une durée quotidienne."
                            )
                        } else {
                            val saved = prefs.upsertAppGroupQuota(
                                id = id.takeIf { it.isNotEmpty() },
                                name = name.ifEmpty { "Groupe d’apps" },
                                packages = pkgs,
                                dailyLimitMinutes = limitMin
                            )
                            appLockMonitor?.refreshSchedule()
                            prefs.appendLog(
                                "security",
                                "Quota groupe « ${saved?.name ?: name} » fixé à $limitMin min/jour (${pkgs.size} apps) par ${grant.name}."
                            )
                            pushScreenTimeAndResult(channelId, reqId, "app_group_quota")
                        }
                    }
                }

                "CMD_SET_SCHOOL_MODE" -> {
                    val reqId = msg.optString("requestId", "")
                    val durationMin = msg.optInt("durationMinutes", 0)
                    val allowedArr = msg.optJSONArray("allowedPackages")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "school_mode", false, "Contrôle non autorisé.")
                    } else {
                        if (allowedArr != null) {
                            val pkgs = ArrayList<String>(allowedArr.length())
                            for (i in 0 until allowedArr.length()) {
                                val p = allowedArr.optString(i, "").trim()
                                if (p.isNotEmpty()) pkgs.add(p)
                            }
                            prefs.setSchoolAllowedPackages(pkgs)
                        }
                        if (msg.has("durationMinutes")) {
                            prefs.schoolModeUntilMs = if (durationMin > 0) {
                                System.currentTimeMillis() + durationMin.coerceAtMost(720) * 60_000L
                            } else {
                                0L
                            }
                        }
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog(
                            "security",
                            if (prefs.schoolModeUntilMs > System.currentTimeMillis()) "Mode École activé par ${grant.name}."
                            else "Réglages Mode École mis à jour par ${grant.name}."
                        )
                        pushScreenTimeAndResult(channelId, reqId, "school_mode")
                    }
                }

                "CMD_SET_ANTI_BYPASS" -> {
                    val reqId = msg.optString("requestId", "")
                    val enabled = msg.optBoolean("enabled", false)
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "anti_bypass", false, "Contrôle non autorisé.")
                    } else {
                        prefs.blockSettingsAndStore = enabled
                        if (enabled) prefs.settingsUnlockUntilMs = 0L
                        appLockMonitor?.refreshSchedule()
                        prefs.appendLog(
                            "security",
                            if (enabled) "Anti-contournement (Paramètres/Play Store) activé par ${grant.name}."
                            else "Anti-contournement désactivé par ${grant.name}."
                        )
                        pushScreenTimeAndResult(channelId, reqId, "anti_bypass")
                    }
                }

                "CMD_SET_LOST_MODE" -> {
                    val reqId = msg.optString("requestId", "")
                    val enabled = msg.optBoolean("enabled", false)
                    val message = msg.optString("message", "").trim()
                    val phone = msg.optString("phoneNumber", "").trim()
                    val ringNow = msg.optBoolean("ringNow", false)
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "lost_mode", false, "Contrôle non autorisé.")
                    } else {
                        prefs.lostModeEnabled = enabled
                        if (message.isNotEmpty()) prefs.lostModeMessage = message
                        prefs.lostModePhone = phone
                        appLockMonitor?.refreshSchedule()
                        if (enabled) {
                            if (ringNow) DeviceActionHelper.setRinging(applicationContext, true, 20)
                            prefs.appendSecurityEvent("admin", "Mode Perdu activé", "Déclenché à distance par ${grant.name}.")
                        } else {
                            DeviceActionHelper.setRinging(applicationContext, false)
                            prefs.appendLog("security", "Mode Perdu désactivé par ${grant.name}.")
                        }
                        pushScreenTimeAndResult(channelId, reqId, "lost_mode")
                    }
                }

                "CMD_RESPOND_TIME_REQUEST" -> {
                    val reqId = msg.optString("requestId", "")
                    val targetRequestId = msg.optString("timeRequestId", "")
                    val approve = msg.optBoolean("approve", false)
                    val grantMinutes = msg.optInt("grantMinutes", 15).coerceIn(5, 120)
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "time_request", false, "Contrôle non autorisé.")
                    } else {
                        val removed = prefs.removeTimeExtensionRequest(targetRequestId)
                        if (approve && removed != null) {
                            val now = System.currentTimeMillis()
                            when {
                                removed.packageName == "__global__" -> {
                                    if (prefs.screenPausedUntilMs > now) prefs.screenPausedUntilMs = 0L
                                    if (prefs.isCurfewActiveNow(now)) prefs.curfewBypassUntilMs = now + grantMinutes * 60_000L
                                }
                                removed.packageName == "change:curfew" -> {
                                    prefs.curfewEnabled = false
                                }
                                removed.packageName == "change:school" -> {
                                    prefs.schoolModeUntilMs = 0L
                                }
                                removed.packageName == "change:pause" -> {
                                    prefs.screenPausedUntilMs = 0L
                                }
                                removed.packageName == "change:anti_bypass" -> {
                                    prefs.blockSettingsAndStore = false
                                }
                                removed.packageName == "change:ai_shield" -> {
                                    prefs.aiBlurFaces = false
                                    prefs.aiBlurNsfw = false
                                }
                                removed.packageName == "change:lost_mode" -> {
                                    prefs.lostModeEnabled = false
                                }
                                removed.packageName.startsWith("change:group:") -> {
                                    val gid = removed.packageName.removePrefix("change:group:")
                                    prefs.addDailyBonusMinutes("group:$gid", grantMinutes)
                                }
                                removed.packageName.startsWith("change:app:") -> {
                                    val pkg = removed.packageName.removePrefix("change:app:")
                                    prefs.removeAppLockRule(pkg)
                                    prefs.addDailyBonusMinutes(pkg, grantMinutes)
                                }
                                removed.packageName.startsWith("change:") -> {
                                    // Informational change request approved by parent
                                }
                                else -> {
                                    prefs.removeAppLockRule(removed.packageName)
                                    prefs.addDailyBonusMinutes(removed.packageName, grantMinutes)
                                    if (prefs.schoolModeUntilMs > now) {
                                        val set = prefs.getSchoolAllowedPackages().toMutableSet()
                                        set.add(removed.packageName)
                                        prefs.setSchoolAllowedPackages(set)
                                    }
                                }
                            }
                            appLockMonitor?.refreshSchedule()
                            prefs.appendLog("security", "Demande acceptée (${removed.appName}) par ${grant.name}.")
                        } else if (removed != null) {
                            prefs.appendLog("security", "Demande refusée (${removed.appName}) par ${grant.name}.")
                        }
                        pushScreenTimeAndResult(channelId, reqId, "time_request")
                    }
                }

                "CMD_SAVE_GEOFENCE" -> {
                    val reqId = msg.optString("requestId", "")
                    val delete = msg.optBoolean("delete", false)
                    val geoId = msg.optString("id", "").takeIf { it.isNotBlank() }
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "geofence", false, "Contrôle non autorisé.")
                    } else if (delete && geoId != null) {
                        prefs.deleteGeofence(geoId)
                        prefs.appendLog("security", "Zone GPS supprimée par ${grant.name}.")
                        pushScreenTimeAndResult(channelId, reqId, "geofence")
                    } else {
                        val name = msg.optString("name", "Zone").trim()
                        val lat = msg.optDouble("latitude", Double.NaN)
                        val lng = msg.optDouble("longitude", Double.NaN)
                        val radius = msg.optInt("radiusMeters", 150)
                        if (lat.isNaN() || lng.isNaN()) {
                            sendControlResult(channelId, reqId, "geofence", false, "Coordonnées GPS invalides.")
                        } else {
                            prefs.upsertGeofence(geoId, name, lat, lng, radius)
                            prefs.appendLog("security", "Zone GPS « $name » (${radius}m) enregistrée par ${grant.name}.")
                            pushScreenTimeAndResult(channelId, reqId, "geofence")
                        }
                    }
                }

                "CMD_CLEAR_SECURITY_EVENTS" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "clear_events", false, "Contrôle non autorisé.")
                    } else {
                        prefs.clearSecurityEvents()
                        pushScreenTimeAndResult(channelId, reqId, "clear_events")
                    }
                }

                "CMD_GET_GALLERY" -> {
                    val reqId = msg.optString("requestId", "")
                    signalingEngine?.send(
                        channelId = channelId,
                        payload = JSONObject().apply {
                            put("type", "DATA_GALLERY")
                            put("requestId", reqId)
                            put("error", "Accès Galerie retiré dans cette version.")
                            put("items", org.json.JSONArray())
                            put("albums", org.json.JSONArray())
                            put("totalCount", 0)
                            put("hasMore", false)
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "sess"
                    )
                }

                "CMD_GET_GALLERY_PHOTO" -> {
                    val reqId = msg.optString("requestId", "")
                    val mediaId = msg.optString("mediaId", "")
                    signalingEngine?.send(
                        channelId = channelId,
                        payload = JSONObject().apply {
                            put("type", "DATA_GALLERY_PHOTO")
                            put("requestId", reqId)
                            put("mediaId", mediaId)
                            put("chunkIndex", 0)
                            put("totalChunks", 1)
                            put("data", "")
                            put("error", "Accès Galerie retiré dans cette version.")
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "sess"
                    )
                }

                "CMD_SET_AI_SHIELD" -> {
                    val reqId = msg.optString("requestId", "")
                    sendControlResult(channelId, reqId, "ai_shield", false, "Module IA retiré dans cette version légère.")
                }

                "CMD_SET_REMOTE_POLICY" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "remote_policy", false, "Contrôle non autorisé.")
                    } else {
                        if (msg.has("allowLocation")) {
                            val locOn = msg.optBoolean("allowLocation")
                            prefs.globalAllowLocation = locOn
                            if (!msg.has("allowLocationHistory")) {
                                prefs.globalAllowLocationHistory = locOn
                            }
                        }
                        if (msg.has("allowLocationHistory")) prefs.globalAllowLocationHistory = msg.optBoolean("allowLocationHistory")
                        if (msg.has("gpsTrackingMode")) prefs.gpsTrackingMode = msg.optString("gpsTrackingMode", "eco")
                        if (msg.has("allowContacts")) prefs.globalAllowContacts = msg.optBoolean("allowContacts")
                        if (msg.has("allowSmsRelay")) prefs.globalAllowSmsRelay = msg.optBoolean("allowSmsRelay")
                        if (msg.has("allowGallery")) prefs.globalAllowGallery = msg.optBoolean("allowGallery")
                        if (msg.has("allowIntercom")) prefs.globalAllowIntercom = msg.optBoolean("allowIntercom")
                        if (msg.has("allowDeviceInfo")) prefs.globalAllowDeviceInfo = msg.optBoolean("allowDeviceInfo")
                        if (msg.has("allowScreenShare")) prefs.globalAllowScreenShare = msg.optBoolean("allowScreenShare")
                        syncChannelsHot()
                        prefs.appendLog("security", "Politique d’accès mise à jour à distance par ${grant.name}.")
                        pushScreenTimeAndResult(channelId, reqId, "remote_policy")
                    }
                }

                "CMD_UNPAIR_DECISION" -> {
                    val reqId = msg.optString("requestId", "")
                    val approve = msg.optBoolean("approve", false)
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "unpair_decision", false, "Contrôle non autorisé.")
                    } else if (approve) {
                        // 1. Stop every active remote feature immediately (camera, overlay, ring, torch, GPS)
                        try { webRtcEngine?.stopStream() } catch (_: Throwable) {}
                        timelineActive = false
                        aiShieldActive = false
                        screenProjectionIntent = null
                        mediaProjectionFgsPromoted = false
                        try { FlashOverlayManager.dismissNow() } catch (_: Throwable) {}
                        try { DeviceActionHelper.releaseAll(applicationContext) } catch (_: Throwable) {}
                        try { locationTracker?.configureAndSync(false, "eco") } catch (_: Throwable) {}
                        try { locationStore?.clearAll() } catch (_: Throwable) {}

                        // 2. Remove Device Admin + Accessibility Service so user regains 100% control
                        try {
                            SentinelAccessibilityService.disableServiceOnUnpair()
                        } catch (_: Throwable) {
                        }
                        try {
                            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                            val comp = SentinelDeviceAdminReceiver.getComponentName(applicationContext)
                            if (dpm.isAdminActive(comp)) {
                                dpm.removeActiveAdmin(comp)
                            }
                        } catch (_: Throwable) {
                        }

                        // 3. Confirm to Admin BEFORE destroying the old cryptographic channel
                        sendControlResult(
                            channelId,
                            reqId,
                            "unpair_decision",
                            true,
                            "Appareil délié : tous les droits d’administration ont été retirés."
                        )

                        // 4. Atomically wipe ALL admin rights, rules, quotas, admin PIN, profiles,
                        //    family key & rotate pairing code so old access can NEVER reconnect!
                        serviceScope.launch {
                            delay(480L)
                            try {
                                prefs.revokeAllParentRightsAndReset()
                                appLockMonitor?.refreshSchedule()
                                KeepAliveReceiver.cancelPulse(applicationContext)
                                PortalWatchdogJobService.cancelAll(applicationContext)
                                notifyStateListeners()
                                stopPortal(applicationContext)
                            } catch (_: Throwable) {
                            }
                        }
                    } else {
                        prefs.unpairRequestPending = false
                        prefs.unpairRequestedAt = 0L
                        prefs.appendLog("security", "Demande de dissociation refusée par l’administrateur.")
                        pushScreenTimeAndResult(channelId, reqId, "unpair_decision")
                    }
                }

                "CMD_GET_SMS_THREADS" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_SMS_THREADS")
                                put("requestId", reqId)
                                put("error", "Accès non autorisé.")
                                put("threads", org.json.JSONArray())
                                put("hasReadPermission", false)
                                put("hasSendPermission", false)
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            val resp = SmsInboxHelper.listConversations(applicationContext, 60)
                            resp.put("type", "DATA_SMS_THREADS")
                            resp.put("requestId", reqId)
                            resp.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, resp, mode = "sess")
                        }
                    }
                }

                "CMD_GET_SMS_MESSAGES" -> {
                    val reqId = msg.optString("requestId", "")
                    val threadId = msg.optString("threadId", "")
                    val address = msg.optString("address", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_SMS_MESSAGES")
                                put("requestId", reqId)
                                put("threadId", threadId)
                                put("address", address)
                                put("error", "Accès non autorisé.")
                                put("messages", org.json.JSONArray())
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            val resp = SmsInboxHelper.getThreadMessages(applicationContext, threadId, address, 150)
                            resp.put("type", "DATA_SMS_MESSAGES")
                            resp.put("requestId", reqId)
                            resp.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, resp, mode = "sess")
                        }
                    }
                }

                "CMD_GALLERY_ACTION" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "")
                    sendControlResult(channelId, reqId, "gallery_$action", false, "Accès Galerie retiré dans cette version.")
                }

                "CMD_FLASH_SCREEN" -> {
                    val reqId = msg.optString("requestId", "")
                    val mode = msg.optString("mode", "text")
                    val rawDuration = msg.optInt("durationSec", if (mode == "text") 3 else 5)
                    val durationSec = if (rawDuration <= 0) 0 else rawDuration.coerceIn(1, 86_400)
                    val durLabel = if (durationSec <= 0) "jusqu’à fermeture" else "pendant ${durationSec} s"
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "flash_screen", false, "Contrôle non autorisé.")
                    } else if (mode == "dismiss") {
                        FlashOverlayManager.dismissNow()
                        sendControlResult(channelId, reqId, "flash_screen", true, "Affichage superposé fermé.")
                    } else if (mode == "text") {
                        val text = msg.optString("text", "")
                        serviceScope.launch(Dispatchers.IO) {
                            val (ok, err) = FlashOverlayManager.showTextMessage(applicationContext, text, durationSec)
                            sendControlResult(
                                channelId,
                                reqId,
                                "flash_screen",
                                ok,
                                err ?: "Message affiché $durLabel."
                            )
                        }
                    } else if (mode == "image") {
                        val totalChunks = msg.optInt("totalChunks", 1).coerceIn(1, 64)
                        val chunkIndex = msg.optInt("chunkIndex", 0)
                        val data = msg.optString("data", "")
                        val caption = msg.optString("caption", "")
                        val now = System.currentTimeMillis()
                        // Evict stale incomplete buckets (>30s)
                        flashImageBuckets.entries.removeIf { now - it.value.createdAt > 30_000L }

                        if (totalChunks <= 1) {
                            serviceScope.launch(Dispatchers.IO) {
                                val bytes = try {
                                    Base64.decode(data, Base64.DEFAULT)
                                } catch (_: Throwable) {
                                    ByteArray(0)
                                }
                                val (ok, err) = FlashOverlayManager.showImage(applicationContext, bytes, caption, durationSec)
                                sendControlResult(
                                    channelId,
                                    reqId,
                                    "flash_screen",
                                    ok,
                                    err ?: "Image affichée $durLabel."
                                )
                            }
                        } else {
                            val bucket = flashImageBuckets.getOrPut(reqId) {
                                FlashChunkBucket(totalChunks, durationSec, caption, now)
                            }
                            if (caption.isNotBlank() && bucket.caption.isBlank()) {
                                bucket.caption = caption
                            }
                            bucket.chunks[chunkIndex] = data
                            if (bucket.chunks.size >= bucket.totalChunks) {
                                flashImageBuckets.remove(reqId)
                                serviceScope.launch(Dispatchers.IO) {
                                    val sb = StringBuilder()
                                    for (i in 0 until bucket.totalChunks) {
                                        sb.append(bucket.chunks[i].orEmpty())
                                    }
                                    val bytes = try {
                                        Base64.decode(sb.toString(), Base64.DEFAULT)
                                    } catch (_: Throwable) {
                                        ByteArray(0)
                                    }
                                    val (ok, err) = FlashOverlayManager.showImage(
                                        applicationContext,
                                        bytes,
                                        bucket.caption,
                                        bucket.durationSec
                                    )
                                    sendControlResult(
                                        channelId,
                                        reqId,
                                        "flash_screen",
                                        ok,
                                        err ?: if (bucket.durationSec <= 0) "Image affichée jusqu’à fermeture." else "Image affichée pendant ${bucket.durationSec} s."
                                    )
                                }
                            }
                        }
                    }
                }

                "CMD_GET_CALL_LOG" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        signalingEngine?.send(
                            channelId = channelId,
                            payload = JSONObject().apply {
                                put("type", "DATA_CALL_LOG")
                                put("requestId", reqId)
                                put("error", "Accès non autorisé.")
                                put("calls", org.json.JSONArray())
                                put("blockedNumbers", org.json.JSONArray())
                                put("allowedNumbers", org.json.JSONArray())
                                put("blockUnknownCalls", false)
                                put("callWhitelistOnly", false)
                                put("hasCallLogPermission", false)
                                put("hasCallScreeningRole", false)
                                put("ts", System.currentTimeMillis())
                            },
                            mode = "sess"
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            val resp = CallLogHelper.readCallLogAndBlockConfig(applicationContext, prefs, 120)
                            resp.put("type", "DATA_CALL_LOG")
                            resp.put("requestId", reqId)
                            resp.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, resp, mode = "sess")
                        }
                    }
                }

                "CMD_CALL_BLOCK_RULE" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "")
                    val number = msg.optString("number", "")
                    val label = msg.optString("label", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "call_block", false, "Contrôle non autorisé.")
                    } else {
                        when (action) {
                            "add_block" -> prefs.addBlockedNumber(number, label)
                            "remove_block" -> prefs.removeBlockedNumber(number)
                            "add_allow" -> prefs.addAllowedCallNumber(number, label)
                            "remove_allow" -> prefs.removeAllowedCallNumber(number)
                            "set_flags" -> {
                                if (msg.has("blockUnknownCalls")) {
                                    prefs.blockUnknownCalls = msg.optBoolean("blockUnknownCalls", false)
                                }
                                if (msg.has("callWhitelistOnly")) {
                                    prefs.callWhitelistOnly = msg.optBoolean("callWhitelistOnly", false)
                                }
                            }
                        }
                        serviceScope.launch(Dispatchers.IO) {
                            val resp = CallLogHelper.readCallLogAndBlockConfig(applicationContext, prefs, 120)
                            resp.put("type", "DATA_CALL_LOG")
                            resp.put("requestId", reqId)
                            resp.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, resp, mode = "sess")
                            sendControlResult(channelId, reqId, "call_block", true, "Filtrage d’appels mis à jour.")
                        }
                    }
                }

                "CMD_RECORDING_ACTION" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "list")
                    if (!grant.allowDeviceControl) {
                        sendSessionPayload(
                            channelId,
                            BlackboxRecorderHelper.buildStatusJson(applicationContext, reqId, "Contrôle non autorisé.")
                        )
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            when (action) {
                                "list" -> {
                                    sendSessionPayload(
                                        channelId,
                                        BlackboxRecorderHelper.buildStatusJson(applicationContext, reqId)
                                    )
                                }
                                "start" -> {
                                    val recMode = msg.optString("mode", "audio")
                                    val durSec = msg.optInt(
                                        "durationSec",
                                        (msg.optInt("durationMinutes", 0) * 60).takeIf { it > 0 } ?: 20
                                    ).coerceIn(10, 90)
                                    val facing = msg.optString("facing", "front")
                                    if (recMode == "video" && isStreaming && currentMediaMode == "camera") {
                                        sleepCameraInternal()
                                        delay(200L)
                                    }
                                    val (ok, err) = BlackboxRecorderHelper.startRecording(
                                        context = applicationContext,
                                        mode = recMode,
                                        durationSec = durSec,
                                        facing = facing
                                    ) {
                                        sendSessionPayload(
                                            channelId,
                                            BlackboxRecorderHelper.buildStatusJson(applicationContext, reqId)
                                        )
                                        broadcastPresenceNow(channelId)
                                    }
                                    sendSessionPayload(
                                        channelId,
                                        BlackboxRecorderHelper.buildStatusJson(
                                            applicationContext,
                                            reqId,
                                            if (!ok) err else null
                                        )
                                    )
                                    broadcastPresenceNow(channelId)
                                }
                                "stop" -> {
                                    BlackboxRecorderHelper.stopRecording(applicationContext)
                                    sendSessionPayload(
                                        channelId,
                                        BlackboxRecorderHelper.buildStatusJson(applicationContext, reqId)
                                    )
                                    broadcastPresenceNow(channelId)
                                }
                                "delete" -> {
                                    val clipId = msg.optString("recordingId", "")
                                    BlackboxRecorderHelper.deleteClip(applicationContext, clipId)
                                    sendSessionPayload(
                                        channelId,
                                        BlackboxRecorderHelper.buildStatusJson(applicationContext, reqId)
                                    )
                                }
                                "get_file" -> {
                                    val clipId = msg.optString("recordingId", "")
                                    val (rawBytes, mime, err) = BlackboxRecorderHelper.readClipBytes(applicationContext, clipId)
                                    if (rawBytes == null) {
                                        sendSessionPayload(
                                            channelId,
                                            JSONObject().apply {
                                                put("type", "DATA_RECORDING_FILE")
                                                put("requestId", reqId)
                                                put("recordingId", clipId)
                                                put("mimeType", mime)
                                                put("chunkIndex", 0)
                                                put("totalChunks", 1)
                                                put("data", "")
                                                put("error", err ?: "Clip introuvable.")
                                                put("ts", System.currentTimeMillis())
                                            }
                                        )
                                    } else {
                                        val sentBinary = if (webRtcEngine?.isP2pDataOpen == true && channelId == activeStreamChannelId) {
                                            webRtcEngine?.sendDataChannelBinary(
                                                kind = "recording_file",
                                                requestId = reqId,
                                                itemId = clipId,
                                                mimeType = mime,
                                                rawBytes = rawBytes
                                            ) == true
                                        } else {
                                            false
                                        }
                                        if (!sentBinary) {
                                            val b64 = android.util.Base64.encodeToString(rawBytes, android.util.Base64.NO_WRAP)
                                            val chunkSize = 48_000
                                            val totalChunks = ((b64.length + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                                            for (i in 0 until totalChunks) {
                                                val slice = b64.substring(i * chunkSize, minOf(b64.length, (i + 1) * chunkSize))
                                                signalingEngine?.send(
                                                    channelId = channelId,
                                                    payload = JSONObject().apply {
                                                        put("type", "DATA_RECORDING_FILE")
                                                        put("requestId", reqId)
                                                        put("recordingId", clipId)
                                                        put("mimeType", mime)
                                                        put("chunkIndex", i)
                                                        put("totalChunks", totalChunks)
                                                        put("data", slice)
                                                        put("ts", System.currentTimeMillis())
                                                    },
                                                    mode = "sess"
                                                )
                                                if (totalChunks > 1) delay(35L)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                "CMD_REMOTE_CONTROL" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "remote_control", false, "Contrôle non autorisé.")
                    } else {
                        acquireStreamingLocks()
                        when (action) {
                            "set_touch_mute" -> {
                                val muted = msg.optBoolean("muted", false)
                                ReadOnlyScreenOverlay.setRemoteControlTouchMuted(applicationContext, muted)
                                broadcastPresenceNow(channelId)
                                sendControlResult(
                                    channelId,
                                    reqId,
                                    "remote_control",
                                    true,
                                    if (muted) "Tactile du téléphone coupé." else "Tactile du téléphone rétabli."
                                )
                            }
                            "set_curtain_dim" -> {
                                val dimmed = msg.optBoolean("muted", false)
                                val (ok, infoMsg) = ReadOnlyScreenOverlay.setRemoteCurtainDimmed(applicationContext, dimmed)
                                broadcastPresenceNow(channelId)
                                sendControlResult(channelId, reqId, "remote_control", ok, infoMsg)
                            }
                            "set_stream_push" -> {
                                val enabled = msg.optBoolean("enabled", false)
                                val maxW = msg.optInt("maxWidth", 640).coerceIn(320, 1080)
                                val qual = msg.optInt("quality", 66).coerceIn(42, 88)
                                val forceFresh = msg.optBoolean("forceFresh", false)
                                if (enabled) {
                                    startOrRefreshRemoteScreenPush(
                                        channelId = channelId,
                                        maxWidth = maxW,
                                        quality = qual,
                                        forceFresh = forceFresh
                                    )
                                } else {
                                    stopRemoteScreenPush()
                                }
                            }
                            "set_hd_quality" -> {
                                val mode = msg.optString("mode", "hd")
                                val sharpText = msg.optBoolean("sharpText", false)
                                webRtcEngine?.updateScreenCaptureConfig(mode, sharpText)
                                sendControlResult(
                                    channelId,
                                    reqId,
                                    "remote_control",
                                    true,
                                    "Flux HD ajusté (${mode.uppercase()}${if (sharpText) " · Texte Net" else ""})."
                                )
                            }
                            "inspect_ui_tree" -> {
                                serviceScope.launch(Dispatchers.IO) {
                                    val (appName, appPkg, nodes) = SentinelAccessibilityService.inspectVisibleUiTree()
                                    sendSessionPayload(
                                        channelId,
                                        JSONObject().apply {
                                            put("type", "DATA_REMOTE_UI_TREE")
                                            put("requestId", reqId)
                                            put("activeAppName", appName)
                                            put("activeAppPackage", appPkg)
                                            put("nodes", nodes)
                                            put("ts", System.currentTimeMillis())
                                        }
                                    )
                                }
                            }
                            "get_clipboard" -> {
                                val (clipText, err) = SentinelAccessibilityService.readClipboardDirect()
                                sendSessionPayload(
                                    channelId,
                                    JSONObject().apply {
                                        put("type", "DATA_REMOTE_CLIPBOARD")
                                        put("requestId", reqId)
                                        put("text", clipText)
                                        if (err != null) put("error", err)
                                        put("ts", System.currentTimeMillis())
                                    }
                                )
                                sendControlResult(
                                    channelId,
                                    reqId,
                                    "remote_control",
                                    err == null,
                                    err ?: "Presse-papiers lu (${clipText.length} car.)."
                                )
                            }
                            "get_frame" -> {
                                val maxW = msg.optInt("maxWidth", 640).coerceIn(320, 1080)
                                val qual = msg.optInt("quality", 66).coerceIn(42, 88)
                                val lastHash = msg.optString("lastFrameHash", "0").toLongOrNull() ?: 0L
                                val forceFresh = msg.optBoolean("forceFresh", false)
                                captureAndSendRemoteFrame(
                                    channelId = channelId,
                                    reqId = reqId,
                                    maxWidth = maxW,
                                    quality = qual,
                                    lastHash = lastHash,
                                    forceFresh = forceFresh
                                )
                            }
                            else -> {
                                val ptsList = ArrayList<Pair<Float, Float>>()
                                val ptsArr = msg.optJSONArray("points")
                                if (ptsArr != null) {
                                    val lim = ptsArr.length().coerceAtMost(32)
                                    for (i in 0 until lim) {
                                        val p = ptsArr.optJSONArray(i)
                                        if (p != null && p.length() >= 2) {
                                            ptsList.add(Pair(p.optDouble(0, 0.5).toFloat(), p.optDouble(1, 0.5).toFloat()))
                                        }
                                    }
                                }
                                val (ok, err) = SentinelAccessibilityService.performRemoteControlAction(
                                    action = action,
                                    normX = msg.optDouble("x", 0.5).toFloat(),
                                    normY = msg.optDouble("y", 0.5).toFloat(),
                                    normX2 = msg.optDouble("x2", 0.5).toFloat(),
                                    normY2 = msg.optDouble("y2", 0.5).toFloat(),
                                    durationMs = msg.optLong("durationMs", 60L),
                                    text = msg.optString("text", ""),
                                    points = ptsList,
                                    scale = msg.optDouble("scale", 0.34).toFloat(),
                                    enabled = msg.optBoolean("enabled", false),
                                    value = msg.optInt("value", 50),
                                    mode = msg.optString("mode", ""),
                                    packageName = msg.optString("packageName", "")
                                )
                                remoteScreenPushForceNext = true
                                if (action == "lock") {
                                    stopRemoteScreenPush()
                                }
                                if (action == "wake_screen" || action == "wake_and_curtain" || action == "lock" || action == "unlock_pin" || action == "unlock_pattern") {
                                    serviceScope.launch(Dispatchers.IO) {
                                        delay(if (action == "unlock_pin" || action == "unlock_pattern") 1_800L else 550L)
                                        if (isRunning) broadcastPresenceNow(channelId)
                                    }
                                }
                                if (err != null) {
                                    sendControlResult(channelId, reqId, "remote_control", ok, err)
                                }
                            }
                        }
                    }
                }

                "CMD_FAMILY_CHAT" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "list")
                    when (action) {
                        "send" -> {
                            val text = msg.optString("text", "").trim()
                            if (text.isNotEmpty()) {
                                FamilyChatStore.appendMessage(
                                    context = applicationContext,
                                    sender = "parent",
                                    text = text,
                                    isSos = false
                                )
                                notifyStateListeners()
                            }
                        }
                        "clear" -> {
                            if (grant.allowDeviceControl) {
                                FamilyChatStore.clearAll(applicationContext)
                                notifyStateListeners()
                            }
                        }
                    }
                    sendSessionPayload(
                        channelId,
                        JSONObject().apply {
                            put("type", "DATA_FAMILY_CHAT")
                            put("requestId", reqId)
                            put("messages", FamilyChatStore.listMessages(applicationContext))
                            put("ts", System.currentTimeMillis())
                        }
                    )
                }

                "CMD_LOCAL_AI" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "status")
                    if (!grant.allowDeviceControl && action != "status") {
                        sendControlResult(channelId, reqId, "local_ai", false, "Contrôle non autorisé.")
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            handleLocalAiCommand(channelId, reqId, action, msg)
                        }
                    }
                }

                "CMD_SYSTEM_CONTROL" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "get_status")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "system_control", false, "Contrôle non autorisé.")
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            var opOk = true
                            var opMsg: String? = null
                            when (action) {
                                "set_volume" -> {
                                    val stream = msg.optString("stream", "music")
                                    val pct = msg.optInt("percent", 50)
                                    val (ok, err) = SystemControlHelper.setVolumePercent(applicationContext, stream, pct)
                                    opOk = ok; opMsg = err ?: "Volume mis à jour."
                                }

                                "set_ringer" -> {
                                    val mode = msg.optString("mode", "normal")
                                    val (ok, err) = SystemControlHelper.setRingerMode(applicationContext, mode)
                                    opOk = ok; opMsg = err ?: "Mode sonnerie mis à jour."
                                }

                                "set_brightness" -> {
                                    val pct = msg.optInt("percent", 50)
                                    val (ok, err) = SystemControlHelper.setBrightnessPercent(applicationContext, pct)
                                    opOk = ok; opMsg = err ?: "Luminosité mise à jour."
                                }

                                "launch_app" -> {
                                    val pkg = msg.optString("packageName", "")
                                    val (ok, err) = SystemControlHelper.launchApp(applicationContext, pkg)
                                    opOk = ok; opMsg = err ?: "Application lancée."
                                }

                                "uninstall_app" -> {
                                    val pkg = msg.optString("packageName", "")
                                    val (ok, err) = SystemControlHelper.promptUninstallApp(applicationContext, prefs, pkg)
                                    opOk = ok; opMsg = err ?: "Désinstallation lancée."
                                }

                                "check_update", "install_update", "mdm_check_update", "mdm_force_update" -> {
                                    val forcePrompt = action == "install_update" || action == "mdm_force_update" || action == "check_update"
                                    val (ok, message) = AppUpdateHelper.checkAndDownloadUpdate(
                                        context = applicationContext,
                                        autoPromptInstall = true,
                                        forcePromptIfReady = forcePrompt,
                                        screenInteractive = deviceScreenInteractive
                                    )
                                    opOk = ok
                                    opMsg = message
                                }

                                else -> {
                                    if (action != "get_status") {
                                        opOk = false
                                        opMsg = "Fonction MDM retirée dans cette version."
                                    }
                                }
                            }

                            val snap = SystemControlHelper.readSystemSnapshot(applicationContext)
                            snap.put("type", "DATA_SYSTEM_STATUS")
                            snap.put("requestId", reqId)
                            snap.put("ts", System.currentTimeMillis())
                            signalingEngine?.send(channelId, snap, mode = "sess")

                            if (action != "get_status") {
                                sendControlResult(channelId, reqId, "system_control", opOk, opMsg)
                            }
                        }
                    }
                }

                "CMD_SET_ADVANCED_CONTROLS" -> {
                    val reqId = msg.optString("requestId", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "advanced_controls", false, "Contrôle non autorisé.")
                    } else {
                        val now = System.currentTimeMillis()
                        // 3-mode instant switch: "locked" | "child" | "parent"
                        val deviceMode = msg.optString("deviceMode", "")
                        when (deviceMode) {
                            "locked" -> {
                                prefs.clearTimedFreeMode()
                                val durMin = msg.optInt("lockMinutes", 120).coerceIn(5, 1440)
                                prefs.screenPausedUntilMs = now + durMin * 60_000L
                            }
                            "child" -> {
                                prefs.clearTimedFreeMode()
                                prefs.screenPausedUntilMs = 0L
                                prefs.readOnlyUntilMs = 0L
                                com.sentinelcam.app.control.ReadOnlyScreenOverlay.syncWithUntilMs(applicationContext, 0L)
                                com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
                            }
                            "parent" -> {
                                prefs.screenPausedUntilMs = 0L
                                prefs.readOnlyUntilMs = 0L
                                com.sentinelcam.app.control.ReadOnlyScreenOverlay.syncWithUntilMs(applicationContext, 0L)
                                com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
                                val freeMin = msg.optInt("parentFreeMinutes", 60).coerceIn(5, 1440)
                                prefs.setTimedFreeMode(freeMin, now)
                            }
                        }
                        // #31 Read-Only Screen Freeze (0 = off, >0 = freeze for N minutes)
                        if (msg.has("readOnlyMinutes")) {
                            val roMin = msg.optInt("readOnlyMinutes", 0).coerceIn(0, 240)
                            prefs.readOnlyUntilMs = if (roMin > 0) now + roMin * 60_000L else 0L
                            com.sentinelcam.app.control.ReadOnlyScreenOverlay.syncWithUntilMs(applicationContext, prefs.readOnlyUntilMs)
                        }
                        // #46 Reels / Shorts / TikTok vertical swipe session quota
                        if (msg.has("reelsSwipeLimit")) {
                            prefs.reelsSwipeLimit = msg.optInt("reelsSwipeLimit", 0)
                        }
                        if (msg.has("reelsCooldownMin")) {
                            prefs.reelsCooldownMin = msg.optInt("reelsCooldownMin", 15)
                        }
                        if (msg.optBoolean("resetReelsCooldown", false)) {
                            prefs.reelsCooldownUntilMs = 0L
                            prefs.resetReelsSessionSwipes()
                        }
                        // #11 Browser Incognito & Web Keyword Guard
                        if (msg.has("incognitoBlockEnabled")) {
                            prefs.incognitoBlockEnabled = msg.optBoolean("incognitoBlockEnabled", true)
                        }
                        if (msg.has("webKeywordGuardEnabled")) {
                            prefs.webKeywordGuardEnabled = msg.optBoolean("webKeywordGuardEnabled", true)
                        }
                        // #58, #59, #60, #68 Hors-MDM Hardening Guards
                        if (msg.has("surgicalSettingsPinEnabled")) {
                            prefs.surgicalSettingsPinEnabled = msg.optBoolean("surgicalSettingsPinEnabled", true)
                        }
                        if (msg.has("multiWindowGuardEnabled")) {
                            prefs.multiWindowGuardEnabled = msg.optBoolean("multiWindowGuardEnabled", true)
                        }
                        if (msg.has("quickSettingsGuardEnabled")) {
                            prefs.quickSettingsGuardEnabled = msg.optBoolean("quickSettingsGuardEnabled", true)
                        }
                        if (msg.has("backdoorGuardEnabled")) {
                            prefs.backdoorGuardEnabled = msg.optBoolean("backdoorGuardEnabled", true)
                        }
                        // v29 Global Daily Cap, Instant Bonus/Penalty, Parent Auto-Quarantine, Category Blocker & Mandatory Read-Receipt Message
                        if (msg.has("globalDailyLimitMinutes")) {
                            prefs.globalDailyLimitMinutes = msg.optInt("globalDailyLimitMinutes", 0)
                        }
                        if (msg.has("globalDailyBonusDelta")) {
                            val delta = msg.optInt("globalDailyBonusDelta", 0)
                            if (delta != 0) {
                                prefs.addGlobalDailyBonusMinutes(delta)
                            }
                        }
                        if (msg.has("parentQuarantineNewApps")) {
                            prefs.parentQuarantineNewApps = msg.optBoolean("parentQuarantineNewApps", false)
                        }
                        if (msg.has("blockedAppCategories")) {
                            val arr = msg.optJSONArray("blockedAppCategories")
                            val set = LinkedHashSet<String>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    arr.optString(i, "").trim().lowercase(java.util.Locale.US)
                                        .takeIf { it.isNotEmpty() }?.let { set.add(it) }
                                }
                            }
                            prefs.setBlockedAppCategories(set)
                        }
                        if (msg.has("schedules")) {
                            val arr = msg.optJSONArray("schedules")
                            val list = ArrayList<com.sentinelcam.app.storage.KidsloxSchedule>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val o = arr.optJSONObject(i) ?: continue
                                    val id = o.optString("id", "sch_${now}_$i").trim()
                                    if (id.isEmpty()) continue
                                    list.add(
                                        com.sentinelcam.app.storage.KidsloxSchedule(
                                            id = id,
                                            name = o.optString("name", "Planning").trim(),
                                            mode = o.optString("mode", "locked"),
                                            startMin = o.optInt("startMin", 21 * 60 + 30),
                                            endMin = o.optInt("endMin", 7 * 60),
                                            daysMask = o.optInt("daysMask", 127),
                                            enabled = o.optBoolean("enabled", true)
                                        )
                                    )
                                }
                            }
                            prefs.setKidsloxSchedules(list)
                        }
                        if (msg.optBoolean("clearMandatoryMessage", false)) {
                            prefs.acknowledgeMandatoryMessage()
                            com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
                        } else if (msg.has("mandatoryMessageText")) {
                            val txt = msg.optString("mandatoryMessageText", "").trim()
                            if (txt.isNotEmpty()) {
                                prefs.setMandatoryMessage(txt)
                            }
                        }
                        // v28 Remote DNS/VPN Firewall & In-App Addictive Feed Killer (Parent-managed)
                        val sc = com.sentinelcam.app.selfcontrol.SelfControlStore(applicationContext)
                        var dnsTouched = false
                        if (msg.has("dnsVpnEnabled")) {
                            sc.dnsVpnEnabled = msg.optBoolean("dnsVpnEnabled", false)
                            dnsTouched = true
                        }
                        if (msg.has("dnsCategories")) {
                            val arr = msg.optJSONArray("dnsCategories")
                            val set = LinkedHashSet<String>()
                            if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                            sc.setDnsCategories(set)
                            dnsTouched = true
                        }
                        if (msg.has("dnsForceSafeSearch")) {
                            sc.dnsForceSafeSearch = msg.optBoolean("dnsForceSafeSearch", true)
                            dnsTouched = true
                        }
                        if (msg.has("dnsCoupleAppWeb")) {
                            sc.dnsCoupleAppWeb = msg.optBoolean("dnsCoupleAppWeb", true)
                            dnsTouched = true
                        }
                        if (msg.has("dnsBlacklist")) {
                            val arr = msg.optJSONArray("dnsBlacklist")
                            val set = LinkedHashSet<String>()
                            if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                            sc.setDnsBlacklist(set)
                            dnsTouched = true
                        }
                        if (msg.has("dnsWhitelist")) {
                            val arr = msg.optJSONArray("dnsWhitelist")
                            val set = LinkedHashSet<String>()
                            if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                            sc.setDnsWhitelist(set)
                            dnsTouched = true
                        }
                        if (msg.has("dnsBlockedKeywords")) {
                            val arr = msg.optJSONArray("dnsBlockedKeywords")
                            val set = LinkedHashSet<String>()
                            if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                            sc.setDnsBlockedKeywords(set)
                            dnsTouched = true
                        }
                        if (msg.has("feedKillerTargets")) {
                            val arr = msg.optJSONArray("feedKillerTargets")
                            val set = LinkedHashSet<String>()
                            if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                            sc.setFeedKillerTargets(set)
                        }
                        var customFeedback: String? = null
                        if (dnsTouched || deviceMode.isNotEmpty() || msg.has("schedules") || msg.has("blockedAppCategories")) {
                            if (sc.dnsVpnEnabled) {
                                if (com.sentinelcam.app.vpn.SentinelDnsVpnService.hasVpnConsent(applicationContext)) {
                                    com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(applicationContext)
                                } else if (dnsTouched) {
                                    customFeedback = "Pare-feu DNS enregistré — appuyez 1 fois sur « Filtre DNS » dans AdminHub sur l’appareil géré."
                                }
                            } else if (dnsTouched) {
                                com.sentinelcam.app.vpn.SentinelDnsVpnService.stopService(applicationContext)
                            }
                        }
                        appLockMonitor?.refreshSchedule()
                        if (customFeedback != null) {
                            sendControlResult(channelId, reqId, "advanced_controls", true, customFeedback)
                            serviceScope.launch(Dispatchers.IO) {
                                val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                                report.put("type", "DATA_SCREEN_TIME")
                                report.put("requestId", reqId)
                                report.put("ts", System.currentTimeMillis())
                                signalingEngine?.send(channelId, report, mode = "sess")
                                broadcastPresenceNow(channelId)
                                notifyStateListeners()
                            }
                        } else {
                            pushScreenTimeAndResult(channelId, reqId, "advanced_controls")
                        }
                    }
                }

                "CMD_SOCIAL_ACTION" -> {
                    val reqId = msg.optString("requestId", "")
                    val action = msg.optString("action", "list_threads")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "social_$action", false, "Contrôle non autorisé.")
                    } else {
                        serviceScope.launch(Dispatchers.IO) {
                            when (action) {
                                "list_threads" -> {
                                    val appFilter = msg.optString("appFilter", "")
                                    val resp = SocialMessageStore.listThreadsJson(applicationContext, appFilter)
                                    val kwArr = org.json.JSONArray()
                                    for (k in prefs.getSocialAlertKeywords()) kwArr.put(k)
                                    resp.put("keywords", kwArr)
                                    resp.put(
                                        "hasNotificationAccess",
                                        SentinelNotificationService.isNotificationAccessEnabled(applicationContext)
                                    )
                                    resp.put("type", "DATA_SOCIAL_THREADS")
                                    resp.put("requestId", reqId)
                                    resp.put("ts", System.currentTimeMillis())
                                    signalingEngine?.send(channelId, resp, mode = "sess")
                                }

                                "get_messages" -> {
                                    val threadKey = msg.optString("threadKey", "")
                                    val resp = SocialMessageStore.getThreadMessagesJson(applicationContext, threadKey)
                                    resp.put("type", "DATA_SOCIAL_MESSAGES")
                                    resp.put("requestId", reqId)
                                    resp.put("ts", System.currentTimeMillis())
                                    signalingEngine?.send(channelId, resp, mode = "sess")
                                }

                                "reply" -> {
                                    val threadKey = msg.optString("threadKey", "")
                                    val replyText = msg.optString("body", "")
                                    val (ok, err) = SocialMessageStore.sendDirectReply(applicationContext, threadKey, replyText)
                                    val msgsResp = SocialMessageStore.getThreadMessagesJson(applicationContext, threadKey)
                                    msgsResp.put("type", "DATA_SOCIAL_MESSAGES")
                                    msgsResp.put("requestId", reqId)
                                    msgsResp.put("ts", System.currentTimeMillis())
                                    signalingEngine?.send(channelId, msgsResp, mode = "sess")
                                    sendControlResult(
                                        channelId,
                                        reqId,
                                        "social_reply",
                                        ok,
                                        err ?: "Réponse envoyée directement."
                                    )
                                }

                                "set_keywords" -> {
                                    val arr = msg.optJSONArray("keywords")
                                    val list = ArrayList<String>()
                                    if (arr != null) {
                                        for (i in 0 until arr.length()) {
                                            val k = arr.optString(i, "").trim()
                                            if (k.isNotEmpty()) list.add(k)
                                        }
                                    }
                                    prefs.setSocialAlertKeywords(list)
                                    val resp = SocialMessageStore.listThreadsJson(applicationContext, "")
                                    val kwArr = org.json.JSONArray()
                                    for (k in prefs.getSocialAlertKeywords()) kwArr.put(k)
                                    resp.put("keywords", kwArr)
                                    resp.put(
                                        "hasNotificationAccess",
                                        SentinelNotificationService.isNotificationAccessEnabled(applicationContext)
                                    )
                                    resp.put("type", "DATA_SOCIAL_THREADS")
                                    resp.put("requestId", reqId)
                                    resp.put("ts", System.currentTimeMillis())
                                    signalingEngine?.send(channelId, resp, mode = "sess")
                                    sendControlResult(
                                        channelId,
                                        reqId,
                                        "social_keywords",
                                        true,
                                        "Mots-clés d’alerte mis à jour (${prefs.getSocialAlertKeywords().size})."
                                    )
                                }

                                "clear" -> {
                                    SocialMessageStore.wipeAll(applicationContext)
                                    val resp = SocialMessageStore.listThreadsJson(applicationContext, "")
                                    val kwArr = org.json.JSONArray()
                                    for (k in prefs.getSocialAlertKeywords()) kwArr.put(k)
                                    resp.put("keywords", kwArr)
                                    resp.put(
                                        "hasNotificationAccess",
                                        SentinelNotificationService.isNotificationAccessEnabled(applicationContext)
                                    )
                                    resp.put("type", "DATA_SOCIAL_THREADS")
                                    resp.put("requestId", reqId)
                                    resp.put("ts", System.currentTimeMillis())
                                    signalingEngine?.send(channelId, resp, mode = "sess")
                                    sendControlResult(
                                        channelId,
                                        reqId,
                                        "social_clear",
                                        true,
                                        "Historique réseaux sociaux effacé."
                                    )
                                }
                            }
                        }
                    }
                }

                "CMD_SET_WALLPAPER" -> {
                    val reqId = msg.optString("requestId", "")
                    val target = msg.optString("target", "both")
                    val totalChunks = msg.optInt("totalChunks", 1).coerceIn(1, 80)
                    val chunkIndex = msg.optInt("chunkIndex", 0)
                    val data = msg.optString("data", "")
                    if (!grant.allowDeviceControl) {
                        sendControlResult(channelId, reqId, "set_wallpaper", false, "Contrôle non autorisé.")
                    } else {
                        val now = System.currentTimeMillis()
                        wallpaperBuckets.entries.removeIf { now - it.value.createdAt > 45_000L }

                        if (totalChunks <= 1) {
                            serviceScope.launch(Dispatchers.IO) {
                                val bytes = try {
                                    Base64.decode(data, Base64.DEFAULT)
                                } catch (_: Throwable) {
                                    ByteArray(0)
                                }
                                val (ok, resMsg) = SystemControlHelper.setRemoteWallpaper(applicationContext, bytes, target)
                                if (ok) prefs.appendLog("info", "Fond d’écran modifié à distance par ${grant.name}.")
                                sendControlResult(channelId, reqId, "set_wallpaper", ok, resMsg)
                            }
                        } else {
                            val bucket = wallpaperBuckets.getOrPut(reqId) {
                                WallpaperChunkBucket(totalChunks, target, now)
                            }
                            bucket.chunks[chunkIndex] = data
                            if (bucket.chunks.size >= bucket.totalChunks) {
                                wallpaperBuckets.remove(reqId)
                                serviceScope.launch(Dispatchers.IO) {
                                    val sb = StringBuilder()
                                    for (i in 0 until bucket.totalChunks) {
                                        sb.append(bucket.chunks[i].orEmpty())
                                    }
                                    val bytes = try {
                                        Base64.decode(sb.toString(), Base64.DEFAULT)
                                    } catch (_: Throwable) {
                                        ByteArray(0)
                                    }
                                    val (ok, resMsg) = SystemControlHelper.setRemoteWallpaper(
                                        applicationContext,
                                        bytes,
                                        bucket.target
                                    )
                                    if (ok) prefs.appendLog("info", "Fond d’écran modifié à distance par ${grant.name}.")
                                    sendControlResult(channelId, reqId, "set_wallpaper", ok, resMsg)
                                }
                            }
                        }
                    }
                }

                "CMD_GET_INSIGHTS",
                "CMD_TIMELINE_ACTION",
                "CMD_GET_DRIVING_REPORT" -> {
                    val reqId = msg.optString("requestId", "")
                    sendControlResult(channelId, reqId, msg.optString("type", "disabled").lowercase(), false, "Module retiré dans cette version légère.")
                }

                "SDP_ANSWER" -> {
                    val sessionId = msg.optString("sessionId", "")
                    val sdp = msg.optString("sdp", "")
                    if (sessionId.isNotEmpty() && sdp.isNotEmpty()) {
                        webRtcEngine?.applyRemoteAnswer(sessionId, sdp)
                    }
                }

                "ICE_CANDIDATE" -> {
                    val sessionId = msg.optString("sessionId", "")
                    val candidate = msg.optString("candidate", "")
                    val sdpMid = if (msg.isNull("sdpMid")) null else msg.optString("sdpMid")
                    val sdpMLineIndex = msg.optInt("sdpMLineIndex", 0)
                    if (sessionId.isNotEmpty() && candidate.isNotEmpty()) {
                        webRtcEngine?.addRemoteIceCandidate(sessionId, candidate, sdpMid, sdpMLineIndex)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendControlResult(
        channelId: String,
        reqId: String,
        action: String,
        success: Boolean,
        error: String? = null
    ) {
        signalingEngine?.send(
            channelId = channelId,
            payload = JSONObject().apply {
                put("type", "DATA_CONTROL_RESULT")
                put("requestId", reqId)
                put("action", action)
                put("success", success)
                if (!error.isNullOrEmpty()) put("error", error)
                put("ts", System.currentTimeMillis())
            },
            mode = "sess"
        )
    }

    private fun pushScreenTimeAndResult(channelId: String, reqId: String, action: String) {
        sendControlResult(channelId, reqId, action, true)
        serviceScope.launch(Dispatchers.IO) {
            val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
            report.put("type", "DATA_SCREEN_TIME")
            report.put("requestId", reqId)
            report.put("ts", System.currentTimeMillis())
            signalingEngine?.send(channelId, report, mode = "sess")
            broadcastPresenceNow(channelId)
            notifyStateListeners()
        }
    }

    private fun pushScreenTimeSnapshotToAllControlChannels() {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val report = ScreenTimeHelper.readScreenTimeReport(applicationContext, prefs)
                report.put("type", "DATA_SCREEN_TIME")
                report.put("requestId", "push-${System.currentTimeMillis()}")
                report.put("ts", System.currentTimeMillis())
                for (chId in channelKeysById.keys) {
                    val g = resolveGrant(chId)
                    if (g.allowed && g.allowDeviceControl) {
                        signalingEngine?.send(chId, report, mode = "sess")
                        broadcastPresenceNow(chId)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun recordIntrusionAndCapture(title: String, detail: String) {
        serviceScope.launch(Dispatchers.IO) {
            val photoB64 = if (!isStreaming) {
                DeviceSecurityMonitor.captureFrontSnapshotBase64(applicationContext)
            } else {
                null
            }
            prefs.appendSecurityEvent("intruder", title, detail, photoB64)
            pushScreenTimeSnapshotToAllControlChannels()
            notifyStateListeners()
        }
    }

    private fun handleHelloWake(channelId: String, grant: ResolvedGrant, msg: JSONObject) {
        val keys = channelKeysById[channelId] ?: return
        val now = System.currentTimeMillis()
        val lockoutRem = (prefs.lockoutUntil - now).coerceAtLeast(0L)
        if (lockoutRem > 0L) {
            signalingEngine?.send(
                channelId = channelId,
                payload = JSONObject().apply {
                    put("type", "AUTH_ERR")
                    put("reason", "LOCKED_OUT")
                    put("message", "Temporisation active (${(lockoutRem / 1000L) + 1}s).")
                    put("lockoutRemainingMs", lockoutRem)
                    put("failedAttempts", prefs.failedAttempts)
                    put("ts", now)
                },
                mode = "boot"
            )
            return
        }

        val tokenId = msg.optString("tokenId", "")
        val clientNonce = msg.optString("clientNonce", "")
        val proofHex = msg.optString("proofHex", "")
        val clientEcdhPub = msg.optString("clientEcdhPub", "")
        if (tokenId.isEmpty() || clientNonce.isEmpty() || proofHex.isEmpty()) return

        val expectedProof = CryptoProtocol.computeHelloWakeProof(
            bootstrapAuthRaw = keys.bootstrapAuthKey,
            clientNonce = clientNonce,
            tokenId = tokenId,
            clientEcdhPub = clientEcdhPub
        )

        if (!CryptoProtocol.constantTimeEqualHex(expectedProof, proofHex)) {
            val count = prefs.failedAttempts + 1
            prefs.failedAttempts = count
            val lockMs = CryptoProtocol.calculateLockoutDurationMs(count)
            if (lockMs > 0L) prefs.lockoutUntil = now + lockMs
            prefs.appendLog("warn", "Tentative d’authentification rejetée (#$count).")
            notifyStateListeners()
            return
        }

        val serverNonce = CryptoProtocol.randomHex(20)
        var serverEcdhPub = ""
        var ecdhSecret: ByteArray? = null
        if (clientEcdhPub.isNotEmpty()) {
            val serverEcdh = CryptoProtocol.generateEphemeralEcdh()
            if (serverEcdh != null) {
                val derivedSecret = CryptoProtocol.computeEcdhSharedSecret(serverEcdh.keyPair, clientEcdhPub)
                if (derivedSecret != null) {
                    ecdhSecret = derivedSecret
                    serverEcdhPub = serverEcdh.publicRawBase64
                }
            }
        }
        lastSessionPfs = ecdhSecret != null

        val sessionKey = CryptoProtocol.deriveFastSessionKey(
            bootstrapAuthRaw = keys.bootstrapAuthKey,
            clientNonce = clientNonce,
            serverNonce = serverNonce,
            deviceId = prefs.deviceId,
            ecdhSharedSecret = ecdhSecret
        )
        signalingEngine?.registerSessionKey(channelId, clientNonce, sessionKey)

        val serverProof = CryptoProtocol.computeHelloAckProof(
            bootstrapAuthRaw = keys.bootstrapAuthKey,
            clientNonce = clientNonce,
            serverNonce = serverNonce,
            deviceId = prefs.deviceId,
            serverEcdhPub = serverEcdhPub
        )

        val sas = CryptoProtocol.computeSas(
            normalizedCode = keys.normalizedCode,
            tokenId = tokenId,
            deviceId = prefs.deviceId,
            bootstrapAuthRaw = keys.bootstrapAuthKey
        )

        if (channelId != OWNER_CHANNEL_ID) {
            prefs.touchProfileLastAccess(channelId)
        }

        prefs.pairedTokenId = tokenId
        prefs.sasCode = sas.sasCode
        prefs.sasSymbols = sas.sasSymbols
        prefs.failedAttempts = 0
        prefs.lockoutUntil = 0L

        val bat = readBatteryInfo()
        signalingEngine?.send(
            channelId = channelId,
            payload = JSONObject().apply {
                put("type", "HELLO_ACK")
                put("deviceId", prefs.deviceId)
                put("deviceName", prefs.deviceName)
                put("echoClientNonce", clientNonce)
                put("serverNonce", serverNonce)
                put("serverProofHex", serverProof)
                if (serverEcdhPub.isNotEmpty()) put("serverEcdhPub", serverEcdhPub)
                put("pfsEnabled", lastSessionPfs)
                put("sasCode", sas.sasCode)
                put("sasSymbols", sas.sasSymbols)
                put("portalState", if (isStreaming) "streaming" else "standby")
                put("batteryLevel", bat.first)
                put("isCharging", bat.second)
                put("networkType", readNetworkTypeLabel())
                put("cameraFacing", currentFacing)
                put("mediaMode", currentMediaMode)
                put("micEnabled", currentMic)
                put("uptimeSec", ((now - startedAtMs) / 1000L).coerceAtLeast(0L))
                put("accessRole", grant.role)
                put("accessName", grant.name)
                put("accessExpiresAt", grant.expiresAt ?: JSONObject.NULL)
                put("allowAudio", grant.allowAudio)
                put("allowSwitchCamera", grant.allowSwitchCamera)
                put("allowScreenShare", grant.allowScreenShare)
                put("allowContacts", grant.allowContacts)
                put("allowLocation", grant.allowLocation)
                put("allowDeviceInfo", grant.allowDeviceInfo)
                put("allowIntercom", grant.allowIntercom)
                put("allowSmsRelay", grant.allowSmsRelay)
                put("allowDeviceControl", grant.allowDeviceControl)
                put("intercomActive", intercomActive)
                put("torchEnabled", DeviceActionHelper.torchEnabled)
                put("ringingActive", DeviceActionHelper.ringingActive)
                put("activeAppLocksCount", prefs.getActiveAppLockRules().size)
                put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
                put("adminProtectionEnabled", prefs.adminProtectionEnabled)
                put("hasAdminPin", prefs.hasAdminPin())
                put("deviceAdminActive", ScreenTimeHelper.isDeviceAdminActive(applicationContext))
                put("lostModeEnabled", prefs.lostModeEnabled)
                put("curfewEnabled", prefs.curfewEnabled)
                put("schoolModeUntilMs", prefs.schoolModeUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
                put("blockSettingsAndStore", prefs.blockSettingsAndStore)
                put("pendingRequestsCount", prefs.getPendingTimeRequests().size)
                put("securityAlertsCount", prefs.getSecurityEvents().size)
                put("allowGallery", (prefs.parentManaged || prefs.globalAllowGallery) && GalleryHelper.hasGalleryPermission(applicationContext))
                put("hasGalleryPermission", GalleryHelper.hasGalleryPermission(applicationContext))
                put("aiBlurFaces", false)
                put("aiBlurNsfw", false)
                put("aiNsfwStrict", false)
                put("aiShieldRunning", false)
                put("aiShieldAutonomous", false)
                put("aiShieldNeedsConsent", false)
                put("timelineCaptureEnabled", false)
                put("timelineRunning", false)
                put("timelineNeedsConsent", false)
                put("parentManaged", prefs.parentManaged)
                put("unpairRequestPending", prefs.unpairRequestPending)
                put("unpairRequestedAt", prefs.unpairRequestedAt)
                put("gpsTrackerState", gpsTrackerState)
                put("gpsTrackingMode", prefs.gpsTrackingMode)
                put("gpsPointsCount", gpsPointsCount)
                put("gpsTodayPointsCount", gpsTodayPointsCount)
                put("offlineRecordingActive", false)
                put("offlineRecordingMode", "")
                put("remoteTouchMuted", ReadOnlyScreenOverlay.remoteControlTouchMuted)
                put("remoteCurtainDimmed", ReadOnlyScreenOverlay.remoteCurtainDimmed)
                put("screenInteractive", deviceScreenInteractive)
                put("keyguardLocked", SentinelAccessibilityService.isDeviceKeyguardLocked(applicationContext))
                put("p2pDataOpen", webRtcEngine?.isP2pDataOpen == true)
                put("permissionsHealth", buildPermissionsHealthJson())
                put("ts", now)
            },
            mode = "boot"
        )

        val autoStart = msg.optBoolean("autoStartStream", false)
        val sessionId = msg.optString("sessionId", "")
        if (autoStart && sessionId.isNotEmpty()) {
            val mediaMode = msg.optString("mediaMode", "camera")
            val reqFacing = msg.optString("cameraFacing", "front")
            val reqAudio = msg.optBoolean("enableAudio", false)
            val quality = msg.optString("quality", "hd")
            startRequestedMedia(channelId, grant, sessionId, mediaMode, reqFacing, reqAudio, quality)
        } else if (sessionId.isNotEmpty() && !isStreaming) {
            // #13: Auto-establish zero-camera P2P RTCDataChannel for <25ms commands & 10x faster gallery/videos!
            activeStreamChannelId = channelId
            ensureWebRtcInitialized().startDataOnlyStream(sessionId)
        }

        notifyStateListeners()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Administration de l’appareil",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "Service d’administration actif"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildOngoingNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, StopPortalReceiver::class.java).apply {
            action = StopPortalReceiver.ACTION_USER_STOP_PORTAL
        }
        val stopPi = PendingIntent.getBroadcast(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val viewerLabel = activeViewerName
        val streamKind = when (currentMediaMode) {
            "screen" -> "Partage d’écran"
            "intercom" -> "Haut-parleur"
            else -> "Caméra"
        }
        val title = when {
            prefs.parentManaged && intercomActive -> "Audio administrateur actif"
            prefs.parentManaged && isStreaming -> "$streamKind actif"
            prefs.parentManaged -> "AdminHub · Administration active"
            intercomActive && viewerLabel != null -> "Haut-parleur actif · $viewerLabel"
            intercomActive -> "Haut-parleur actif"
            isStreaming && viewerLabel != null -> "$streamKind en cours · $viewerLabel"
            isStreaming -> "$streamKind en cours"
            else -> "AdminHub actif"
        }

        val subtitle = when {
            prefs.parentManaged -> "Appareil géré par l’administrateur"
            intercomActive -> "Diffusion vocale en direct sur le haut-parleur"
            isStreaming && currentMediaMode == "screen" -> "Votre écran est partagé en direct"
            isStreaming && currentMediaMode == "intercom" -> "Canal haut-parleur ouvert"
            isStreaming -> "Flux direct actif (${if (currentFacing == "front") "Avant" else "Arrière"})"
            else -> "Code : ${prefs.pairingCode} · Administration prête"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentPi)

        if (!prefs.parentManaged) {
            if (isStreaming) {
                val sleepIntent = Intent(this, StopPortalReceiver::class.java).apply {
                    action = StopPortalReceiver.ACTION_USER_SLEEP_CAMERA
                }
                val sleepPi = PendingIntent.getBroadcast(
                    this,
                    102,
                    sleepIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    "Couper le flux",
                    sleepPi
                )
            }

            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Couper le portail",
                stopPi
            )
        }

        return builder.build()
    }

    private fun startInForegroundSafely(promoteCamera: Boolean, promoteScreen: Boolean): Boolean {
        val notification = try {
            buildOngoingNotification()
        } catch (_: Throwable) {
            return false
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return try {
                startForeground(NOTIFICATION_ID, notification)
                true
            } catch (_: Throwable) {
                false
            }
        }

        val appVisible = promoteCamera || promoteScreen || isAppInForeground() || cameraFgsPromoted
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        // Android 12-15 grants background CAMERA/MIC FGS exemptions when Battery Exemption, Overlay, or Device Admin is active!
        val hasBgExemption = try {
            pm.isIgnoringBatteryOptimizations(packageName) ||
                ScreenTimeHelper.hasOverlayPermission(this) ||
                ScreenTimeHelper.isDeviceAdminActive(this)
        } catch (_: Throwable) {
            false
        }
        val canPromoteCam = appVisible || hasBgExemption
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasLoc = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasBgLoc = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        // CRITICAL (Android 14/15): Only hold MEDIA_PROJECTION FGS type while actively using a MediaProjection;
        // autonomous Accessibility mode NEVER requires MEDIA_PROJECTION FGS -> zero notification suppression!
        val needScreenFgs = promoteScreen ||
            (isStreaming && currentMediaMode == "screen")
        val hasScreenConsent = needScreenFgs && (
            screenProjectionIntent != null ||
                (isStreaming && currentMediaMode == "screen")
            )

        val baseSpecial = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        val camBits = (if (canPromoteCam && hasCam) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
            (if (canPromoteCam && hasMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        val screenBits = if (hasScreenConsent) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        val locBits = if (hasLoc && prefs.globalAllowLocation && prefs.globalAllowLocationHistory && (appVisible || hasBgLoc)) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }

        val desiredFull = camBits or screenBits or locBits or baseSpecial
        // Avoid redundant startForeground() calls when the exact same FGS type bitmask is already active
        if (desiredFull != 0 && desiredFull == lastAppliedFgType) {
            return true
        }

        // Progressive priority candidates so enabling Screen or Location NEVER strips CAMERA/MICROPHONE!
        val candidates = linkedSetOf(
            desiredFull,
            camBits or screenBits or baseSpecial,
            camBits or locBits or baseSpecial,
            camBits or baseSpecial,
            screenBits or baseSpecial,
            baseSpecial
        ).filter { it != 0 }

        for (candidate in candidates) {
            try {
                startForeground(NOTIFICATION_ID, notification, candidate)
                lastAppliedFgType = candidate
                if ((candidate and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0) {
                    cameraFgsPromoted = true
                }
                if ((candidate and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) != 0) {
                    mediaProjectionFgsPromoted = true
                }
                return true
            } catch (_: Throwable) {
            }
        }

        return try {
            startForeground(NOTIFICATION_ID, notification)
            lastAppliedFgType = 0
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun updateNotificationAndNotifyListeners() {
        if (isRunning) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildOngoingNotification())
            } catch (_: Throwable) {
            }
        }
        notifyStateListeners()
    }

    private fun startParentPairingInternal(rawTempCode: String) {
        val code = CryptoProtocol.normalizePairingCode(rawTempCode)
        if (code.length != 6) return
        pendingPairJob?.cancel()
        pendingPairCode = code
        pairStatus = "pairing"
        notifyStateListeners()

        pendingPairJob = serviceScope.launch(Dispatchers.IO) {
            try {
                val specs = buildAllChannelSpecs()
                val engine = signalingEngine
                if (engine != null) {
                    engine.setHighAvailabilityMode(true)
                    engine.syncChannels(specs)
                    engine.nudgeReconnect()
                } else {
                    ensureSignalingRunning(forceRebuild = false)
                    signalingEngine?.setHighAvailabilityMode(true)
                }

                // Wait briefly for broker subscribe, then announce PAIR_HELLO every 1.2s for 42s
                delay(700L)
                var attempts = 0
                while (isActive && pendingPairCode == code && attempts < 35) {
                    signalingEngine?.send(
                        channelId = PAIRING_CHANNEL_ID,
                        payload = JSONObject().apply {
                            put("type", "PAIR_HELLO")
                            put("deviceId", prefs.deviceId)
                            put("deviceName", prefs.deviceName)
                            put("ts", System.currentTimeMillis())
                        },
                        mode = "boot"
                    )
                    attempts++
                    delay(1_200L)
                }
                if (pendingPairCode == code) {
                    pendingPairCode = null
                    pairStatus = "timeout"
                    if (!isStreaming) signalingEngine?.setHighAvailabilityMode(false)
                    syncChannelsHot()
                }
            } catch (_: Throwable) {
                if (pendingPairCode == code) {
                    pendingPairCode = null
                    pairStatus = "error"
                    if (!isStreaming) signalingEngine?.setHighAvailabilityMode(false)
                    notifyStateListeners()
                }
            }
        }
    }

    private fun captureAndSendRemoteFrame(
        channelId: String,
        reqId: String,
        maxWidth: Int,
        quality: Int,
        lastHash: Long,
        forceFresh: Boolean,
        onComplete: ((Long) -> Unit)? = null
    ) {
        val useP2pBin = webRtcEngine?.isP2pDataOpen == true && channelId == activeStreamChannelId
        SentinelAccessibilityService.captureRemotePreviewJpeg(
            maxWidth = maxWidth,
            quality = quality,
            clientLastHash = lastHash,
            forceFresh = forceFresh,
            needBase64 = !useP2pBin
        ) { frameRes ->
            val keyguard = SentinelAccessibilityService.isDeviceKeyguardLocked(applicationContext)
            val activePkg = SentinelAccessibilityService.lastWindowPackage.orEmpty()
            val activeApp = if (activePkg.isNotEmpty()) {
                try { ScreenTimeHelper.resolveAppName(packageManager, activePkg) } catch (_: Throwable) { activePkg }
            } else {
                ""
            }
            val brPct = SentinelAccessibilityService.getCurrentBrightnessPct(applicationContext)
            val rotMode = SentinelAccessibilityService.getCurrentRotationMode(applicationContext)
            val keepAwake = SentinelAccessibilityService.remoteKeepAwakeEnabled
            val rawBytes = frameRes.rawBytes
            val nextHash = if (frameRes.frameHash != 0L) frameRes.frameHash else lastHash
            if (useP2pBin && rawBytes != null && !frameRes.unchanged && frameRes.error == null) {
                val sentBin = webRtcEngine?.sendDataChannelBinary(
                    kind = "remote_frame",
                    requestId = reqId,
                    itemId = frameRes.frameHash.toString(),
                    mimeType = frameRes.mimeType,
                    rawBytes = rawBytes,
                    extraMeta = JSONObject().apply {
                        put("w", frameRes.width)
                        put("h", frameRes.height)
                        put("sz", rawBytes.size)
                        put("tm", ReadOnlyScreenOverlay.remoteControlTouchMuted)
                        put("cd", ReadOnlyScreenOverlay.remoteCurtainDimmed)
                        put("si", deviceScreenInteractive)
                        put("kl", keyguard)
                        put("ka", keepAwake)
                        put("br", brPct)
                        put("rot", rotMode)
                        if (activeApp.isNotEmpty()) put("app", activeApp)
                        if (activePkg.isNotEmpty()) put("pkg", activePkg)
                    }
                ) == true
                if (sentBin) {
                    onComplete?.invoke(nextHash)
                    return@captureRemotePreviewJpeg
                }
            }
            val fallbackB64 = frameRes.base64
                ?: rawBytes?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
            sendSessionPayload(
                channelId,
                JSONObject().apply {
                    put("type", "DATA_REMOTE_SCREEN_FRAME")
                    put("requestId", reqId)
                    if (fallbackB64 != null) put("base64", fallbackB64)
                    put("mimeType", frameRes.mimeType)
                    put("width", frameRes.width)
                    put("height", frameRes.height)
                    if (rawBytes != null) put("frameBytes", rawBytes.size)
                    if (frameRes.frameHash != 0L) put("frameHash", frameRes.frameHash.toString())
                    if (frameRes.unchanged) put("unchanged", true)
                    if (frameRes.error != null) put("error", frameRes.error)
                    put("touchMuted", ReadOnlyScreenOverlay.remoteControlTouchMuted)
                    put("curtainDimmed", ReadOnlyScreenOverlay.remoteCurtainDimmed)
                    put("screenInteractive", deviceScreenInteractive)
                    put("keyguardLocked", keyguard)
                    put("keepAwake", keepAwake)
                    put("brightnessPct", brPct)
                    put("rotationMode", rotMode)
                    if (activeApp.isNotEmpty()) put("activeAppName", activeApp)
                    if (activePkg.isNotEmpty()) put("activeAppPackage", activePkg)
                    put("ts", System.currentTimeMillis())
                }
            )
            onComplete?.invoke(nextHash)
        }
    }

    private fun startOrRefreshRemoteScreenPush(
        channelId: String,
        maxWidth: Int,
        quality: Int,
        forceFresh: Boolean
    ) {
        val prevW = remoteScreenPushMaxW
        val prevQ = remoteScreenPushQuality
        remoteScreenPushChannelId = channelId
        remoteScreenPushMaxW = maxWidth
        remoteScreenPushQuality = quality
        remoteScreenPushLeaseUntilMs = System.currentTimeMillis() + 8_000L
        if (forceFresh || prevW != maxWidth || prevQ != quality) {
            remoteScreenPushLastHash = 0L
            remoteScreenPushForceNext = true
        }
        if (remoteScreenPushJob?.isActive == true) return
        remoteScreenPushJob = serviceScope.launch(Dispatchers.IO) {
            while (isRunning && System.currentTimeMillis() < remoteScreenPushLeaseUntilMs) {
                if (isStreaming && currentMediaMode == "screen") {
                    delay(400L)
                    continue
                }
                if (!deviceScreenInteractive) {
                    delay(700L)
                    continue
                }
                val force = remoteScreenPushForceNext
                remoteScreenPushForceNext = false
                val doneSignal = kotlinx.coroutines.CompletableDeferred<Long>()
                captureAndSendRemoteFrame(
                    channelId = remoteScreenPushChannelId,
                    reqId = "push_${System.currentTimeMillis()}",
                    maxWidth = remoteScreenPushMaxW,
                    quality = remoteScreenPushQuality,
                    lastHash = if (force) 0L else remoteScreenPushLastHash,
                    forceFresh = force
                ) { nextH ->
                    doneSignal.complete(nextH)
                }
                val newHash = try {
                    kotlinx.coroutines.withTimeoutOrNull(2_500L) { doneSignal.await() }
                } catch (_: Throwable) {
                    null
                }
                if (newHash != null && newHash != 0L) {
                    remoteScreenPushLastHash = newHash
                }
                delay(1_015L)
            }
        }
    }

    private fun stopRemoteScreenPush() {
        remoteScreenPushLeaseUntilMs = 0L
        remoteScreenPushJob?.cancel()
        remoteScreenPushJob = null
    }

    private fun ensureLocalAiAutonomousLoopRunning() {
        if (localAiLoopJob?.isActive == true) return
        localAiLoopJob = serviceScope.launch(Dispatchers.IO) {
            delay(12_000L)
            while (isActive && isRunning) {
                val store = LocalAiStore(applicationContext)
                val waitSec = store.checkIntervalSec.coerceIn(30, 600)
                if (store.enabled && store.autonomousLoopEnabled) {
                    try {
                        AutonomousHumanAiController.runAutonomousEvaluation(
                            context = applicationContext,
                            trigger = "autonomous",
                            forceNow = false
                        ) {
                            pushLocalAiStatusToActiveChannel()
                            pushScreenTimeSnapshotToAllControlChannels()
                            notifyStateListeners()
                        }
                    } catch (_: Throwable) {
                    }
                }
                delay(waitSec * 1_000L)
            }
        }
    }

    private fun pushLocalAiStatusToActiveChannel(reqId: String = "push") {
        try {
            val payload = LocalAiStore(applicationContext).buildFullStatusJson().apply {
                put("type", "DATA_LOCAL_AI_STATUS")
                put("requestId", reqId)
            }
            sendSessionPayload(activeStreamChannelId, payload)
        } catch (_: Throwable) {
        }
    }

    private fun handleLocalAiCommand(channelId: String, reqId: String, action: String, msg: JSONObject) {
        val store = LocalAiStore(applicationContext)
        val pushStatus: () -> Unit = {
            val payload = store.buildFullStatusJson().apply {
                put("type", "DATA_LOCAL_AI_STATUS")
                put("requestId", reqId)
            }
            sendSessionPayload(channelId, payload)
            notifyStateListeners()
        }

        when (action) {
            "status" -> {
                pushStatus()
            }
            "update_config" -> {
                if (msg.has("enabled")) store.enabled = msg.optBoolean("enabled", store.enabled)
                if (msg.has("autonomousLoopEnabled")) store.autonomousLoopEnabled = msg.optBoolean("autonomousLoopEnabled", store.autonomousLoopEnabled)
                if (msg.has("allowFullControl")) store.allowFullControl = msg.optBoolean("allowFullControl", store.allowFullControl)
                if (msg.has("engineMode")) {
                    val em = msg.optString("engineMode", "").trim()
                    if (em.isNotEmpty()) store.engineMode = em
                }
                if (msg.has("aiName")) {
                    val n = msg.optString("aiName", "").trim()
                    if (n.isNotEmpty()) store.aiName = n
                }
                if (msg.has("cloudProvider")) {
                    val cp = msg.optString("cloudProvider", "").trim()
                    if (cp.isNotEmpty()) store.cloudProvider = cp
                }
                if (msg.has("cloudApiKey")) {
                    store.cloudApiKey = msg.optString("cloudApiKey", "")
                }
                if (msg.has("cloudModel")) {
                    store.cloudModel = msg.optString("cloudModel", "")
                }
                if (msg.has("cloudBaseUrl")) {
                    store.cloudBaseUrl = msg.optString("cloudBaseUrl", "")
                }
                if (msg.has("selectedModelId")) {
                    val mId = msg.optString("selectedModelId", "").trim()
                    if (mId.isNotEmpty()) store.selectedModelId = mId
                }
                if (msg.has("backendPreference")) store.backendPreference = msg.optString("backendPreference", "cpu")
                if (msg.has("personality")) store.personality = msg.optString("personality", "girlfriend")
                if (msg.has("customDirective")) store.customDirective = msg.optString("customDirective", "")
                if (msg.has("checkIntervalSec")) store.checkIntervalSec = msg.optInt("checkIntervalSec", 90)
                if (!store.enabled || store.engineMode != "local_lite") {
                    LocalLlmEngine.unload { pushStatus() }
                }
                if (store.enabled) {
                    ensureLocalAiAutonomousLoopRunning()
                }
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", true, "Configuration IA enregistrée.")
            }
            "test_cloud" -> {
                val (ok, info) = com.sentinelcam.app.ai.CloudLlmClient.testConnection(
                    provider = store.cloudProvider,
                    apiKey = store.cloudApiKey,
                    customBaseUrl = store.cloudBaseUrl,
                    customModel = store.cloudModel
                )
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", ok, info)
            }
            "cleanup_legacy_models" -> {
                val n = LocalAiModelManager.cleanupLegacyHeavyModels(applicationContext)
                pushStatus()
                sendControlResult(
                    channelId,
                    reqId,
                    "local_ai",
                    true,
                    if (n > 0) "$n ancien(s) modèle(s) lourd(s) supprimé(s)." else "Aucun ancien modèle lourd à nettoyer."
                )
            }
            "download_model" -> {
                val modelId = msg.optString("modelId", store.selectedModelId).ifBlank { store.selectedModelId }
                store.selectedModelId = modelId
                val (ok, info) = LocalAiModelManager.startDownload(applicationContext, modelId) {
                    pushStatus()
                }
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", ok, info)
            }
            "cancel_download" -> {
                LocalAiModelManager.cancelDownload()
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", true, "Téléchargement mis en pause.")
            }
            "delete_model" -> {
                val modelId = msg.optString("modelId", store.selectedModelId)
                val (ok, info) = LocalAiModelManager.deleteModel(applicationContext, modelId)
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", ok, info)
            }
            "load_model" -> {
                val modelId = msg.optString("modelId", store.selectedModelId).ifBlank { store.selectedModelId }
                store.selectedModelId = modelId
                val (ok, info) = LocalLlmEngine.ensureLoaded(
                    context = applicationContext,
                    modelId = modelId,
                    backendPref = store.backendPreference
                ) { pushStatus() }
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", ok, info)
            }
            "unload_model" -> {
                LocalLlmEngine.unload { pushStatus() }
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", true, "Modèle déchargé de la RAM.")
            }
            "chat" -> {
                val text = msg.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    AutonomousHumanAiController.handleUserChatMessage(applicationContext, text) {
                        pushStatus()
                        pushScreenTimeSnapshotToAllControlChannels()
                    }
                } else {
                    pushStatus()
                }
            }
            "analyze_now" -> {
                AutonomousHumanAiController.runAutonomousEvaluation(
                    context = applicationContext,
                    trigger = "manual_analyze",
                    forceNow = true
                ) {
                    pushStatus()
                    pushScreenTimeSnapshotToAllControlChannels()
                }
                sendControlResult(channelId, reqId, "local_ai", true, "Analyse IA Locale terminée.")
            }
            "release_all" -> {
                val (ok, info) = AutonomousHumanAiController.releaseAllAiControls(applicationContext) {
                    pushStatus()
                    pushScreenTimeSnapshotToAllControlChannels()
                }
                sendControlResult(channelId, reqId, "local_ai", ok, info)
            }
            "clear_chat" -> {
                store.clearChat()
                pushStatus()
            }
            "clear_decisions" -> {
                store.clearDecisions()
                pushStatus()
            }
            "clear_memory" -> {
                store.clearMemoryNotes()
                store.clearActivePromise()
                store.trustScore = 65
                store.mood = "calme"
                pushStatus()
                sendControlResult(channelId, reqId, "local_ai", true, "Mémoire comportementale réinitialisée.")
            }
            else -> pushStatus()
        }
    }

    private fun readBatteryInfo(): Pair<Int, Boolean> {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            Pair(pct, charging)
        } catch (_: Throwable) {
            Pair(100, false)
        }
    }

    private fun readNetworkTypeLabel(): String {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return "Hors ligne"
            val caps = cm.getNetworkCapabilities(net) ?: return "Réseau actif"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "5G / 4G"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Mobile IP"
            }
        } catch (_: Throwable) {
            "Android IP"
        }
    }

    companion object {
        private const val OWNER_CHANNEL_ID = "owner"
        private const val FAMILY_CHANNEL_ID = "__family__"
        private const val PAIRING_CHANNEL_ID = "__pairing__"
        private const val CHANNEL_ID = "sentinelcam_portal_quiet"
        private const val NOTIFICATION_ID = 4401

        const val ACTION_RESTART_SIGNALING = "com.sentinelcam.app.ACTION_RESTART_SIGNALING"
        const val ACTION_SYNC_CHANNELS = "com.sentinelcam.app.ACTION_SYNC_CHANNELS"
        const val ACTION_NUDGE_NETWORK = "com.sentinelcam.app.ACTION_NUDGE_NETWORK"
        const val ACTION_PROMOTE_MEDIA_PROJECTION = "com.sentinelcam.app.ACTION_PROMOTE_MEDIA_PROJECTION"
        private const val EXTRA_FROM_UI = "extra_from_ui"

        @Volatile
        private var instance: CameraForegroundService? = null

        @Volatile
        private var screenProjectionIntent: Intent? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isStreaming: Boolean = false
            private set

        @Volatile
        var mqttConnected: Boolean = false
            private set

        @Volatile
        var activeBrokerLabel: String = "Connexion..."
            private set

        @Volatile
        var currentFacing: String = "front"
            private set

        @Volatile
        var currentMediaMode: String = "camera"
            private set

        @Volatile
        var currentMic: Boolean = false
            private set

        @Volatile
        var intercomActive: Boolean = false
            private set

        @Volatile
        var aiShieldActive: Boolean = false
            private set

        @Volatile
        var aiShieldAutonomous: Boolean = false
            private set

        @Volatile
        var timelineActive: Boolean = false
            private set

        @Volatile
        var pairStatus: String = "idle"
            private set

        @Volatile
        var activeViewerName: String? = null
            private set

        @Volatile
        var activeViewerRole: String? = null
            private set

        @Volatile
        var activeViewerExpiresAt: Long? = null
            private set

        @Volatile
        var gpsTrackerState: String = "disabled"
            private set

        @Volatile
        var gpsPointsCount: Int = 0
            private set

        @Volatile
        var gpsTodayPointsCount: Int = 0
            private set

        @Volatile
        var gpsLastFixTs: Long = 0L
            private set

        @Volatile
        var lastSessionPfs: Boolean = false
            private set

        fun hasActiveScreenProjectionConsent(): Boolean =
            screenProjectionIntent != null || (isStreaming && currentMediaMode == "screen")

        fun hasCameraFgsPromoted(): Boolean = instance?.cameraFgsPromoted == true

        fun clearLocationHistory(context: Context) {
            try {
                val running = instance
                if (running != null) {
                    running.locationStore?.clearAll()
                    running.refreshGpsStaticState()
                } else {
                    val store = LocationHistoryStore(context.applicationContext)
                    store.clearAll()
                    store.close()
                    gpsPointsCount = 0
                    gpsTodayPointsCount = 0
                    gpsLastFixTs = 0L
                }
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }

        fun addStateListener(listener: () -> Unit) {
            listeners.add(listener)
        }

        fun removeStateListener(listener: () -> Unit) {
            listeners.remove(listener)
        }

        private val listeners = CopyOnWriteArraySet<() -> Unit>()

        private fun notifyStateListeners() {
            for (l in listeners) {
                try { l.invoke() } catch (_: Throwable) {}
            }
        }

        fun isAppInForeground(): Boolean {
            return try {
                val info = ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(info)
                info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND ||
                    info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            } catch (_: Throwable) {
                false
            }
        }

        fun grantScreenShareConsent(context: Context, projectionData: Intent) {
            // Keep the system consent Intent untouched so MediaProjection binder token stays intact on Android 14+
            screenProjectionIntent = projectionData
            try {
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, CameraForegroundService::class.java).apply {
                    action = ACTION_PROMOTE_MEDIA_PROJECTION
                    putExtra(EXTRA_FROM_UI, true)
                }
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Throwable) {
            }
            notifyStateListeners()
        }

        fun revokeScreenShareConsent() {
            screenProjectionIntent = null
            try {
                if (currentMediaMode == "screen") {
                    instance?.sleepCameraInternal()
                } else {
                    instance?.syncChannelsHot()
                    instance?.dropMediaProjectionFgsIfUnused()
                }
            } catch (_: Throwable) {
            }
            notifyStateListeners()
        }

        fun startFromUi(context: Context) {
            try {
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, CameraForegroundService::class.java).apply {
                    putExtra(EXTRA_FROM_UI, true)
                }
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Throwable) {
            }
        }

        fun ensureRunningSafely(context: Context) {
            try {
                val appCtx = context.applicationContext
                if (isRunning) {
                    val running = instance
                    running?.signalingEngine?.nudgeReconnect()
                    if (running != null && !running.cameraFgsPromoted) {
                        running.serviceScope.launch(Dispatchers.Main) {
                            running.startInForegroundSafely(promoteCamera = false, promoteScreen = false)
                        }
                    }
                    return
                }

                val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
                val canStartBg = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    isAppInForeground() ||
                    pm.isIgnoringBatteryOptimizations(appCtx.packageName) ||
                    ScreenTimeHelper.hasOverlayPermission(appCtx) ||
                    ScreenTimeHelper.isDeviceAdminActive(appCtx)

                if (canStartBg) {
                    val intent = Intent(appCtx, CameraForegroundService::class.java)
                    ContextCompat.startForegroundService(appCtx, intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun pairWithParentCode(context: Context, tempCode: String) {
            try {
                val appCtx = context.applicationContext
                val p = PortalPreferences(appCtx)
                p.userManuallyStopped = false
                p.onboardingCompleted = true
                if (!isRunning) {
                    startFromUi(appCtx)
                }
                val running = instance
                if (running != null) {
                    running.startParentPairingInternal(tempCode)
                } else {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        instance?.startParentPairingInternal(tempCode)
                    }, 900L)
                }
            } catch (_: Throwable) {
            }
        }

        fun notifyFreeModeChanged(@Suppress("UNUSED_PARAMETER") context: Context) {
            try {
                val running = instance
                if (running != null) {
                    running.appLockMonitor?.refreshSchedule()
                    running.serviceScope.launch(Dispatchers.IO) {
                        running.pushScreenTimeSnapshotToAllControlChannels()
                        running.broadcastPresenceNow(OWNER_CHANNEL_ID)
                        notifyStateListeners()
                    }
                } else {
                    notifyStateListeners()
                }
            } catch (_: Throwable) {
            }
        }

        fun syncAccessChannels(context: Context) {
            try {
                if (!isRunning) return
                val running = instance
                if (running != null) {
                    running.syncChannelsHot()
                } else {
                    val intent = Intent(context.applicationContext, CameraForegroundService::class.java).apply {
                        action = ACTION_SYNC_CHANNELS
                    }
                    context.applicationContext.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun reloadSignaling(context: Context) {
            try {
                if (!isRunning) {
                    startFromUi(context)
                    return
                }
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, CameraForegroundService::class.java).apply {
                    action = ACTION_RESTART_SIGNALING
                    putExtra(EXTRA_FROM_UI, isAppInForeground())
                }
                appCtx.startService(intent)
            } catch (_: Throwable) {
            }
        }

        fun kickActiveViewer() {
            try {
                instance?.kickActiveViewerInternal()
            } catch (_: Throwable) {
            }
        }

        fun sleepCameraFromNotification(@Suppress("UNUSED_PARAMETER") context: Context) {
            try {
                instance?.sleepCameraInternal()
            } catch (_: Throwable) {
            }
        }

        fun notifyUnpairRequestChanged(context: Context) {
            try {
                if (!isRunning) {
                    ensureRunningSafely(context)
                }
                instance?.pushScreenTimeSnapshotToAllControlChannels()
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }

        fun broadcastFamilyChatExternal(context: Context) {
            try {
                val running = instance
                if (running != null) {
                    val payload = JSONObject().apply {
                        put("type", "DATA_FAMILY_CHAT")
                        put("requestId", "live_push")
                        put("messages", FamilyChatStore.listMessages(context))
                        put("ts", System.currentTimeMillis())
                    }
                    running.sendSessionPayload(OWNER_CHANNEL_ID, payload)
                    running.pushScreenTimeSnapshotToAllControlChannels()
                }
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }

        fun notifySecurityEventExternal() {
            try {
                instance?.pushScreenTimeSnapshotToAllControlChannels()
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }

        fun submitTimeExtensionRequest(
            context: Context,
            packageName: String,
            appName: String,
            requestedMinutes: Int
        ) {
            try {
                val p = PortalPreferences(context)
                p.addTimeExtensionRequest(packageName, appName, requestedMinutes)
                p.appendSecurityEvent(
                    kind = "request",
                    title = "Demande +$requestedMinutes min",
                    detail = "Demande de temps supplémentaire pour $appName."
                )
                instance?.pushScreenTimeSnapshotToAllControlChannels()
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }

        fun reportAdminPinIntrusion(context: Context, attempts: Int, targetLabel: String) {
            try {
                val running = instance
                val title = "Code administrateur erroné ($attempts×)"
                val detail = "Tentative sur $targetLabel."
                if (running != null) {
                    running.recordIntrusionAndCapture(title, detail)
                } else {
                    PortalPreferences(context).appendSecurityEvent("intruder", title, detail)
                }
            } catch (_: Throwable) {
            }
        }

        fun reportLockscreenIntrusion(context: Context, attempts: Int) {
            try {
                val running = instance
                val title = "Échecs déverrouillage ($attempts×)"
                val detail = "Plusieurs codes erronés saisis sur l’écran de verrouillage."
                if (running != null) {
                    running.recordIntrusionAndCapture(title, detail)
                } else {
                    PortalPreferences(context).appendSecurityEvent("intruder", title, detail)
                }
            } catch (_: Throwable) {
            }
        }

        fun performEmergencyLocalExit(context: Context) {
            val appCtx = context.applicationContext
            try {
                val running = instance
                if (running != null) {
                    try { running.webRtcEngine?.stopStream() } catch (_: Throwable) {}
                    running.mediaProjectionFgsPromoted = false
                    try { running.locationTracker?.configureAndSync(false, "eco") } catch (_: Throwable) {}
                    try { running.locationStore?.clearAll() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
            }
            timelineActive = false
            aiShieldActive = false
            screenProjectionIntent = null

            try { FlashOverlayManager.dismissNow() } catch (_: Throwable) {}
            try { DeviceActionHelper.releaseAll(appCtx) } catch (_: Throwable) {}
            try { com.sentinelcam.app.selfcontrol.SelfControlStore(appCtx).forceEmergencyUnseal() } catch (_: Throwable) {}
            try { com.sentinelcam.app.vpn.SentinelDnsVpnService.stopService(appCtx) } catch (_: Throwable) {}
            try { SentinelAccessibilityService.disableServiceOnUnpair() } catch (_: Throwable) {}

            try {
                val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val comp = SentinelDeviceAdminReceiver.getComponentName(appCtx)
                if (dpm.isAdminActive(comp)) {
                    dpm.removeActiveAdmin(comp)
                }
            } catch (_: Throwable) {
            }

            try {
                val p = PortalPreferences(appCtx)
                p.revokeAllParentRightsAndReset()
            } catch (_: Throwable) {
            }
            try { instance?.appLockMonitor?.refreshSchedule() } catch (_: Throwable) {}
            try { KeepAliveReceiver.cancelPulse(appCtx) } catch (_: Throwable) {}
            try { PortalWatchdogJobService.cancelAll(appCtx) } catch (_: Throwable) {}
            stopPortal(appCtx)
        }

        fun stopPortal(context: Context) {
            try {
                val appCtx = context.applicationContext
                KeepAliveReceiver.cancelPulse(appCtx)
                val p = PortalPreferences(appCtx)
                if (p.onboardingCompleted && !p.userManuallyStopped) {
                    PortalWatchdogJobService.scheduleWatchdog(appCtx)
                } else {
                    PortalWatchdogJobService.cancelAll(appCtx)
                }

                isRunning = false
                isStreaming = false
                intercomActive = false
                mqttConnected = false
                screenProjectionIntent = null
                activeViewerName = null
                activeViewerRole = null
                activeViewerExpiresAt = null
                activeBrokerLabel = "En pause"

                appCtx.stopService(Intent(appCtx, CameraForegroundService::class.java))
                notifyStateListeners()
            } catch (_: Throwable) {
            }
        }
    }
}
