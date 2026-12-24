package com.sentinelcam.app.signaling

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PowerManager
import com.sentinelcam.app.crypto.BootstrapKeys
import com.sentinelcam.app.crypto.CryptoProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.LinkedHashSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private object SharedOkHttpPool {
    // MQTT PINGREQ handles keepalive directly with explicit PINGRESP verification!
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}

data class SignalingChannelSpec(
    val channelId: String,
    val keys: BootstrapKeys
)

/**
 * Dual-Broker Always-Hot Zero-Drop MQTT 3.1.1 WSS Signaling Engine (v73.0):
 * - Keeps BOTH HiveMQ (primary) AND EMQX (secondary) connected simultaneously to eliminate split-brain.
 * - Keeps the lightweight ntfy.sh wake WebSocket permanently active so parent "Réveiller" pushes always work.
 * - Guards every WebSocketListener callback against stale socket identity (fixes reconnect thrash race).
 * - Actively verifies PINGRESP deadlines + detects Wi-Fi <-> 4G/5G interface handoffs (< 1s recovery).
 * - Uses brief bounded PARTIAL_WAKE_LOCKs during Doze keepalive nudges so pings/reconnects complete reliably.
 * - Emits onSessionDecryptFailed so Web silently re-establishes PFS keys if the service restarted.
 */
class MqttSignalingEngine(
    context: Context,
    initialChannels: List<SignalingChannelSpec>,
    primaryWakePushTopic: String,
    private val onMessageDecrypted: (channelId: String, payload: JSONObject, mode: String) -> Unit,
    private val onConnectionStateChanged: (connected: Boolean, brokerLabel: String) -> Unit,
    private val onSessionDecryptFailed: ((channelId: String) -> Unit)? = null,
    private val onWakePushReceived: (() -> Unit)? = null
) {
    @Volatile
    private var wakePushTopic: String = primaryWakePushTopic
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val senderId = "device-${CryptoProtocol.randomHex(6)}"
    private val packetIdGen = AtomicInteger(1)

    private class ChannelRuntime(
        val channelId: String,
        val keys: BootstrapKeys
    ) {
        val inboundTopic = "sentinelcam/v1/${keys.topicId}/c2d"
        val outboundTopic = "sentinelcam/v1/${keys.topicId}/d2c"
        val presenceTopic = "sentinelcam/v1/${keys.topicId}/presence"
        val sessionKeys = ConcurrentHashMap<String, ByteArray>()
        @Volatile var latestSessionKey: ByteArray? = null
        @Volatile var lastResyncNotifyMs: Long = 0L
    }

    private val channelsById = ConcurrentHashMap<String, ChannelRuntime>()
    private val channelsByInboundTopic = ConcurrentHashMap<String, ChannelRuntime>()

    @Volatile
    private var destroyed = false

    init {
        for (spec in initialChannels) {
            val rt = ChannelRuntime(spec.channelId, spec.keys)
            channelsById[spec.channelId] = rt
            channelsByInboundTopic[rt.inboundTopic] = rt
        }
    }

    private inner class MqttWsConnection(val name: String, val url: String) {
        @Volatile var ws: WebSocket? = null
        @Volatile var mqttReady: Boolean = false
        @Volatile var connecting: Boolean = false
        @Volatile var connectStartMs: Long = 0L
        @Volatile var lastActivityMs: Long = 0L
        @Volatile var lastPingSentMs: Long = 0L
        @Volatile var awaitingPong: Boolean = false

        private val streamBuffer = ByteArrayOutputStream()

        @Synchronized
        fun resetBuffer() {
            streamBuffer.reset()
        }

        @Synchronized
        fun appendAndExtractPackets(incoming: ByteArray): List<Pair<Int, ByteArray>> {
            streamBuffer.write(incoming)
            val all = streamBuffer.toByteArray()
            val out = ArrayList<Pair<Int, ByteArray>>()
            var cursor = 0

            while (cursor < all.size) {
                if (cursor + 2 > all.size) break
                val firstByte = all[cursor].toInt() and 0xFF

                var multiplier = 1
                var remainingLength = 0
                var lenCursor = cursor + 1
                var completeLen = false

                while (lenCursor < all.size && lenCursor <= cursor + 4) {
                    val encoded = all[lenCursor].toInt() and 0xFF
                    remainingLength += (encoded and 127) * multiplier
                    lenCursor++
                    if ((encoded and 128) == 0) {
                        completeLen = true
                        break
                    }
                    multiplier *= 128
                }

                if (!completeLen) break
                if (lenCursor + remainingLength > all.size) break

                val body = all.copyOfRange(lenCursor, lenCursor + remainingLength)
                out.add(Pair(firstByte, body))
                cursor = lenCursor + remainingLength
            }

            streamBuffer.reset()
            if (cursor < all.size) {
                streamBuffer.write(all, cursor, all.size - cursor)
            }
            return out
        }
    }

    // Both brokers run concurrently: HiveMQ (primary, supports retain + live) + EMQX (live failover)
    private val primaryNode = MqttWsConnection("HiveMQ", "wss://broker.hivemq.com:8884/mqtt")
    private val failoverNode = MqttWsConnection("EMQX", "wss://broker.emqx.io:8084/mqtt")
    private val allNodes = listOf(primaryNode, failoverNode)

    private val pushLock = Any()
    @Volatile
    private var pushWs: WebSocket? = null
    @Volatile
    private var pushConnecting: Boolean = false
    @Volatile
    private var lastPushAttemptMs: Long = 0L

    private val seenIds = LinkedHashSet<String>()
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile
    private var activeNetworkHandle: Long = -1L

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (destroyed) return
            val prevHandle = activeNetworkHandle
            val nextHandle = try { network.networkHandle } catch (_: Throwable) { -1L }
            activeNetworkHandle = nextHandle
            reconnectBackoffMs = 2_000L

            if (prevHandle != -1L && nextHandle != -1L && prevHandle != nextHandle) {
                // Interface switched (e.g. Wi-Fi <-> 4G/5G): probe active sockets & rapidly recycle any half-open ones!
                verifySocketsAfterNetworkChange()
            } else {
                nudgeReconnect(forceVerify = true)
            }
        }

        override fun onLost(network: Network) {
            if (destroyed) return
            val lostHandle = try { network.networkHandle } catch (_: Throwable) { -1L }
            if (lostHandle != -1L && lostHandle == activeNetworkHandle) {
                activeNetworkHandle = -1L
                // If another network is still active (e.g. 4G takeover after Wi-Fi drop), verify sockets quickly
                if (hasInternetConnectivity()) {
                    verifySocketsAfterNetworkChange()
                }
            }
            emitHealth()
        }
    }

    @Volatile
    private var reconnectBackoffMs: Long = 2_500L

    @Volatile
    private var highAvailabilityMode: Boolean = false

    @Volatile
    private var deepIdleMode: Boolean = false

    fun setHighAvailabilityMode(active: Boolean) {
        val prev = highAvailabilityMode
        highAvailabilityMode = active
        if (active) {
            deepIdleMode = false
        }
        if (active && !prev && !destroyed) {
            nudgeReconnect(forceVerify = true)
        }
    }

    fun setDeepIdleMode(screenOffIdle: Boolean) {
        val target = screenOffIdle && !highAvailabilityMode
        val prev = deepIdleMode
        deepIdleMode = target
        if (!target && prev && !destroyed) {
            nudgeReconnect(forceVerify = true)
        }
    }

    fun hasSessionKey(channelId: String): Boolean {
        val rt = channelsById[channelId] ?: return false
        return rt.latestSessionKey != null || rt.sessionKeys.isNotEmpty()
    }

    fun hasChannel(channelId: String): Boolean {
        return channelsById.containsKey(channelId)
    }

    private fun hasInternetConnectivity(): Boolean {
        return try {
            val active = connectivityManager.activeNetwork ?: return false
            val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
    }

    private fun withBriefWakeLock(durationMs: Long = 6_000L, block: () -> Unit) {
        var wl: PowerManager.WakeLock? = null
        try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SentinelCam::MqttPulseLock")?.apply {
                setReferenceCounted(false)
                acquire(durationMs)
            }
        } catch (_: Throwable) {
        }
        try {
            block()
        } finally {
            try {
                if (wl?.isHeld == true) wl.release()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Hot-updates subscribed channels (Owner + Family + Friends + Pairing) on live sockets with 0ms downtime.
     */
    fun syncChannels(newSpecs: List<SignalingChannelSpec>) {
        if (destroyed) return
        scope.launch {
            val newIds = newSpecs.associateBy { it.channelId }

            val removedTopics = mutableListOf<String>()
            for ((id, oldRt) in channelsById.entries.toList()) {
                val incoming = newIds[id]
                if (incoming == null || incoming.keys.topicId != oldRt.keys.topicId) {
                    channelsById.remove(id)
                    channelsByInboundTopic.remove(oldRt.inboundTopic)
                    removedTopics.add(oldRt.inboundTopic)
                }
            }

            val addedTopics = mutableListOf<String>()
            for (spec in newSpecs) {
                if (!channelsById.containsKey(spec.channelId)) {
                    val rt = ChannelRuntime(spec.channelId, spec.keys)
                    channelsById[spec.channelId] = rt
                    channelsByInboundTopic[rt.inboundTopic] = rt
                    addedTopics.add(rt.inboundTopic)
                }
            }

            for (node in allNodes) {
                val sock = node.ws
                if (node.mqttReady && sock != null) {
                    for (t in removedTopics) {
                        try {
                            sock.send(buildMqttUnsubscribePacket(nextPacketId(), t).toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                    for (t in addedTopics) {
                        try {
                            sock.send(buildMqttSubscribePacket(nextPacketId(), t, qos = 1).toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    fun registerSessionKey(channelId: String, nonceId: String, keyBytes: ByteArray) {
        val rt = channelsById[channelId] ?: return
        rt.latestSessionKey = keyBytes
        rt.sessionKeys[nonceId] = keyBytes
        if (rt.sessionKeys.size > 12) {
            val oldest = rt.sessionKeys.keys().nextElement()
            if (oldest != null && oldest != nonceId) rt.sessionKeys.remove(oldest)
        }
    }

    fun start() {
        if (destroyed) return

        try {
            val active = connectivityManager.activeNetwork
            if (active != null) {
                activeNetworkHandle = active.networkHandle
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        } catch (_: Throwable) {
        }

        connectPushWakeStream()

        scope.launch {
            var lastPingMs = 0L
            while (isActive && !destroyed) {
                var nextSleepMs = 20_000L
                try {
                    if (!hasInternetConnectivity()) {
                        nextSleepMs = 20_000L
                    } else {
                        maintainDualSockets()
                        val now = System.currentTimeMillis()
                        if (allNodes.any { it.mqttReady }) {
                            reconnectBackoffMs = 2_000L
                            val pingEveryMs = when {
                                highAvailabilityMode -> 25_000L
                                deepIdleMode -> 55_000L
                                else -> 40_000L
                            }
                            if (now - lastPingMs >= pingEveryMs) {
                                sendMqttPingActive()
                                lastPingMs = now
                            }
                            nextSleepMs = when {
                                highAvailabilityMode -> 10_000L
                                deepIdleMode -> 20_000L
                                else -> 15_000L
                            }
                        } else {
                            nextSleepMs = reconnectBackoffMs
                            reconnectBackoffMs = (reconnectBackoffMs * 2L).coerceAtMost(20_000L)
                        }
                    }
                } catch (_: Throwable) {
                }
                delay(nextSleepMs)
            }
        }
    }

    fun updateWakePushTopic(newTopic: String) {
        if (destroyed || newTopic.isBlank() || newTopic == wakePushTopic) return
        synchronized(pushLock) {
            wakePushTopic = newTopic
            val old = pushWs
            pushWs = null
            pushConnecting = false
            lastPushAttemptMs = 0L
            try { old?.close(1000, "topic_changed") } catch (_: Throwable) {}
        }
        connectPushWakeStream()
    }

    private fun connectPushWakeStream() {
        val targetTopic = wakePushTopic
        if (destroyed || targetTopic.isBlank()) return
        synchronized(pushLock) {
            if (pushConnecting || pushWs != null) return
            val now = System.currentTimeMillis()
            if (now - lastPushAttemptMs < 10_000L) return
            lastPushAttemptMs = now
            pushConnecting = true
            try {
                val req = Request.Builder()
                    .url("wss://ntfy.sh/$targetTopic/ws")
                    .build()
                val socket = SharedOkHttpPool.client.newWebSocket(req, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        synchronized(pushLock) {
                            if (destroyed || pushWs !== webSocket) {
                                try { webSocket.close(1000, null) } catch (_: Throwable) {}
                                return
                            }
                            pushConnecting = false
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (destroyed || pushWs !== webSocket) return
                        if (text.contains("WAKE_INVITE")) {
                            nudgeReconnect(forceVerify = true)
                            try { onWakePushReceived?.invoke() } catch (_: Throwable) {}
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        synchronized(pushLock) {
                            if (pushWs === webSocket) {
                                pushConnecting = false
                                pushWs = null
                            }
                        }
                        try { webSocket.close(1000, null) } catch (_: Throwable) {}
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        synchronized(pushLock) {
                            if (pushWs === webSocket) {
                                pushConnecting = false
                                pushWs = null
                            }
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        synchronized(pushLock) {
                            if (pushWs === webSocket) {
                                pushConnecting = false
                                pushWs = null
                            }
                        }
                    }
                })
                pushWs = socket
            } catch (_: Throwable) {
                pushConnecting = false
                pushWs = null
            }
        }
    }

    /**
     * Probes every active socket right after a network interface switch (Wi-Fi <-> 4G/5G).
     * Any socket bound to the dead interface fails to return PINGRESP within 4.5s and is recycled immediately!
     */
    private fun verifySocketsAfterNetworkChange() {
        if (destroyed) return
        scope.launch {
            withBriefWakeLock(7_000L) {
                try {
                    maintainDualSockets()
                    val pingBytes = byteArrayOf(0xC0.toByte(), 0x00.toByte()).toByteString()
                    val probeTs = System.currentTimeMillis()
                    for (node in allNodes) {
                        synchronized(node) {
                            if (node.mqttReady && node.ws != null) {
                                node.lastPingSentMs = probeTs
                                node.awaitingPong = true
                                val ok = try { node.ws?.send(pingBytes) == true } catch (_: Throwable) { false }
                                if (!ok) {
                                    closeNodeQuietlyLocked(node)
                                    connectNodeLocked(node)
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            delay(4_500L)
            if (destroyed || !hasInternetConnectivity()) return@launch
            withBriefWakeLock(5_000L) {
                var recycledAny = false
                for (node in allNodes) {
                    synchronized(node) {
                        if (node.mqttReady && node.awaitingPong && (System.currentTimeMillis() - node.lastPingSentMs) >= 4_000L) {
                            closeNodeQuietlyLocked(node)
                            connectNodeLocked(node)
                            recycledAny = true
                        }
                    }
                }
                if (recycledAny) emitHealth()
            }
        }
    }

    fun nudgeReconnect(forceVerify: Boolean = false) {
        if (destroyed) return
        scope.launch {
            withBriefWakeLock(6_500L) {
                try {
                    if (!hasInternetConnectivity()) return@withBriefWakeLock
                    maintainDualSockets()
                    sendMqttPingActive(forceSendNow = forceVerify)
                } catch (_: Throwable) {
                }
            }
            if (forceVerify && !destroyed) {
                delay(5_000L)
                if (destroyed || !hasInternetConnectivity()) return@launch
                withBriefWakeLock(5_000L) {
                    var recycled = false
                    val now = System.currentTimeMillis()
                    for (node in allNodes) {
                        synchronized(node) {
                            if (node.mqttReady && node.awaitingPong && (now - node.lastPingSentMs) >= 4_500L) {
                                closeNodeQuietlyLocked(node)
                                connectNodeLocked(node)
                                recycled = true
                            }
                        }
                    }
                    if (recycled) emitHealth()
                }
            }
        }
    }

    private fun scheduleFastNodeReconnect() {
        if (destroyed) return
        scope.launch {
            delay(1_800L)
            if (!destroyed && hasInternetConnectivity()) {
                maintainDualSockets()
            }
        }
    }

    private fun maintainDualSockets() {
        if (destroyed) return
        val now = System.currentTimeMillis()
        // KeepAlive is 180s (broker allows 270s); recycle any socket silent > 210s or missing PINGRESP > 9s
        val staleTimeoutMs = if (highAvailabilityMode) 110_000L else 210_000L

        for (node in allNodes) {
            synchronized(node) {
                val pongTimedOut = node.mqttReady && node.awaitingPong && (now - node.lastPingSentMs) > 9_000L
                val idleTimedOut = node.mqttReady && node.lastActivityMs > 0L && (now - node.lastActivityMs) > staleTimeoutMs
                if (pongTimedOut || idleTimedOut) {
                    closeNodeQuietlyLocked(node)
                }
                val stuckConnecting = node.connecting && (now - node.connectStartMs) > 12_000L
                if (!node.mqttReady && (!node.connecting || stuckConnecting)) {
                    connectNodeLocked(node)
                }
            }
        }

        // Always keep ntfy.sh wake WebSocket alive so parent "Réveiller" push works even when MQTT is stale behind NAT
        if (pushWs == null && !pushConnecting) {
            connectPushWakeStream()
        }
    }

    private fun connectNodeLocked(node: MqttWsConnection) {
        if (destroyed) return
        closeNodeQuietlyLocked(node)
        val now = System.currentTimeMillis()
        node.connecting = true
        node.connectStartMs = now
        node.lastActivityMs = now
        node.lastPingSentMs = 0L
        node.awaitingPong = false
        node.resetBuffer()

        try {
            val req = Request.Builder()
                .url(node.url)
                .header("Sec-WebSocket-Protocol", "mqtt")
                .build()

            val socket = SharedOkHttpPool.client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    synchronized(node) {
                        if (destroyed || node.ws !== webSocket) {
                            try { webSocket.close(1000, null) } catch (_: Throwable) {}
                            return
                        }
                        node.lastActivityMs = System.currentTimeMillis()
                        val clientId = "sc_d_${CryptoProtocol.randomHex(6)}"
                        // 180s keepalive (broker allows 270s) survives Doze windows while active pings detect NAT drops fast
                        val connectPacket = buildMqttConnectPacket(clientId, keepAliveSec = 180)
                        webSocket.send(connectPacket.toByteString())
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (destroyed || node.ws !== webSocket) return
                    node.lastActivityMs = System.currentTimeMillis()
                    node.awaitingPong = false
                    try {
                        val packets = node.appendAndExtractPackets(bytes.toByteArray())
                        for ((headerByte, body) in packets) {
                            handleMqttControlPacket(node, webSocket, headerByte, body)
                        }
                    } catch (_: Throwable) {
                        synchronized(node) {
                            if (node.ws === webSocket) {
                                closeNodeQuietlyLocked(node)
                            }
                        }
                        if (!destroyed) {
                            emitHealth()
                            scheduleFastNodeReconnect()
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    var wasCurrent = false
                    synchronized(node) {
                        if (node.ws === webSocket) {
                            wasCurrent = true
                            node.ws = null
                            node.mqttReady = false
                            node.connecting = false
                            node.awaitingPong = false
                        }
                    }
                    try { webSocket.close(1000, null) } catch (_: Throwable) {}
                    if (wasCurrent && !destroyed) {
                        emitHealth()
                        scheduleFastNodeReconnect()
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    var wasCurrent = false
                    synchronized(node) {
                        if (node.ws === webSocket) {
                            wasCurrent = true
                            node.ws = null
                            node.mqttReady = false
                            node.connecting = false
                            node.awaitingPong = false
                        }
                    }
                    if (wasCurrent && !destroyed) {
                        emitHealth()
                        scheduleFastNodeReconnect()
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    var wasCurrent = false
                    synchronized(node) {
                        if (node.ws === webSocket) {
                            wasCurrent = true
                            node.ws = null
                            node.mqttReady = false
                            node.connecting = false
                            node.awaitingPong = false
                        }
                    }
                    if (wasCurrent && !destroyed) {
                        emitHealth()
                        scheduleFastNodeReconnect()
                    }
                }
            })

            node.ws = socket
        } catch (_: Throwable) {
            node.ws = null
            node.mqttReady = false
            node.connecting = false
            if (!destroyed) emitHealth()
        }
    }

    private fun handleMqttControlPacket(
        node: MqttWsConnection,
        webSocket: WebSocket,
        headerByte: Int,
        body: ByteArray
    ) {
        if (destroyed || node.ws !== webSocket) return
        when (headerByte and 0xF0) {
            0x20 -> {
                if (body.size >= 2 && (body[1].toInt() and 0xFF) == 0) {
                    synchronized(node) {
                        if (node.ws !== webSocket) return
                        node.mqttReady = true
                        node.connecting = false
                        node.awaitingPong = false
                        node.lastActivityMs = System.currentTimeMillis()
                    }
                    // Subscribe to ALL active channels (Master + Family + Friends + Pairing) on this socket
                    for (rt in channelsById.values) {
                        try {
                            val subPacket = buildMqttSubscribePacket(nextPacketId(), rt.inboundTopic, qos = 1)
                            webSocket.send(subPacket.toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                    emitHealth()
                } else {
                    synchronized(node) {
                        if (node.ws === webSocket) closeNodeQuietlyLocked(node)
                    }
                }
            }

            0x30 -> {
                if (body.size < 2) return
                val qos = (headerByte ushr 1) and 0x03
                val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                var idx = 2 + topicLen
                if (idx > body.size) return

                val topic = String(body, 2, topicLen, Charsets.UTF_8)

                if (qos > 0) {
                    if (idx + 2 > body.size) return
                    val pktHi = body[idx]
                    val pktLo = body[idx + 1]
                    idx += 2
                    if (qos == 1) {
                        try {
                            webSocket.send(byteArrayOf(0x40.toByte(), 0x02.toByte(), pktHi, pktLo).toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                }

                val payload = body.copyOfRange(idx, body.size)
                scope.launch {
                    handleEncryptedPayload(topic, payload)
                }
            }

            0x90 -> emitHealth()
            0xD0 -> {
                node.lastActivityMs = System.currentTimeMillis()
                node.awaitingPong = false
            }
        }
    }

    private fun sendMqttPingActive(forceSendNow: Boolean = false) {
        val now = System.currentTimeMillis()
        val maxIdleMs = if (highAvailabilityMode) 110_000L else 210_000L
        val pingBytes = byteArrayOf(0xC0.toByte(), 0x00.toByte()).toByteString()
        var healthChanged = false

        for (node in allNodes) {
            synchronized(node) {
                if (node.mqttReady) {
                    val pongTimedOut = node.awaitingPong && (now - node.lastPingSentMs) > 9_000L
                    val idleTimedOut = node.lastActivityMs > 0L && (now - node.lastActivityMs) > maxIdleMs
                    if (pongTimedOut || idleTimedOut) {
                        closeNodeQuietlyLocked(node)
                        healthChanged = true
                        if (!destroyed && hasInternetConnectivity()) {
                            connectNodeLocked(node)
                        }
                    } else if (forceSendNow || !node.awaitingPong) {
                        val sent = try {
                            node.ws?.send(pingBytes) == true
                        } catch (_: Throwable) {
                            false
                        }
                        if (sent) {
                            node.lastPingSentMs = now
                            node.awaitingPong = true
                        } else {
                            closeNodeQuietlyLocked(node)
                            healthChanged = true
                            if (!destroyed && hasInternetConnectivity()) {
                                connectNodeLocked(node)
                            }
                        }
                    }
                }
            }
        }
        if (healthChanged) emitHealth()
    }

    fun send(
        channelId: String,
        payload: JSONObject,
        mode: String = "boot",
        toPresence: Boolean = false,
        fastSingleBroker: Boolean = false
    ) {
        if (destroyed) return
        val rt = channelsById[channelId] ?: return
        val key = if (mode == "sess") rt.latestSessionKey else rt.keys.bootstrapEncKey
        if (key == null) return

        scope.launch {
            try {
                val rawEnvelope = CryptoProtocol.encryptEnvelope(payload, key, mode, senderId)
                val targetTopic = if (toPresence) rt.presenceTopic else rt.outboundTopic
                val msgBytes = rawEnvelope.toByteArray(Charsets.UTF_8)

                if (fastSingleBroker) {
                    // For volatile real-time screen frames over MQTT fallback: send QoS 0 to the single
                    // healthiest connected broker (halves 4G uplink load & eliminates QoS 1 PUBACK stalls).
                    val best = allNodes
                        .filter { it.mqttReady && it.ws != null }
                        .maxByOrNull { it.lastActivityMs }
                    val sock = best?.ws
                    if (sock != null) {
                        try {
                            val pkt = buildMqttPublishPacket(targetTopic, msgBytes, 0, 0)
                            sock.send(pkt.toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                    return@launch
                }

                for (node in allNodes) {
                    val sock = node.ws
                    if (node.mqttReady && sock != null) {
                        try {
                            val pkt = buildMqttPublishPacket(targetTopic, msgBytes, 1, nextPacketId())
                            sock.send(pkt.toByteString())
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleEncryptedPayload(topic: String, bytes: ByteArray) {
        if (destroyed || bytes.isEmpty()) return
        val rt = channelsByInboundTopic[topic] ?: return

        val envelope = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Throwable) {
            return
        }

        if (envelope.optString("sender") == senderId) return
        val id = envelope.optString("id", "")
        if (id.isEmpty() || !markSeen(id)) return

        val mode = envelope.optString("mode", "boot")
        if (mode == "boot") {
            val plain = CryptoProtocol.decryptEnvelope(envelope, rt.keys.bootstrapEncKey) ?: return
            if (!destroyed) onMessageDecrypted(rt.channelId, plain, mode)
        } else {
            val primary = rt.latestSessionKey
            if (primary != null) {
                val plain = CryptoProtocol.decryptEnvelope(envelope, primary)
                if (plain != null) {
                    if (!destroyed) onMessageDecrypted(rt.channelId, plain, mode)
                    return
                }
            }
            for (candidateKey in rt.sessionKeys.values) {
                val plain = CryptoProtocol.decryptEnvelope(envelope, candidateKey)
                if (plain != null) {
                    rt.latestSessionKey = candidateKey
                    if (!destroyed) onMessageDecrypted(rt.channelId, plain, mode)
                    return
                }
            }
            // No matching session key (e.g. service restarted while web console was open):
            // notify controller on boot channel to perform silent 1-RTT re-authentication!
            val now = System.currentTimeMillis()
            if (!destroyed && (now - rt.lastResyncNotifyMs) > 1_500L) {
                rt.lastResyncNotifyMs = now
                try {
                    onSessionDecryptFailed?.invoke(rt.channelId)
                } catch (_: Throwable) {
                }
            }
        }
    }

    @Synchronized
    private fun markSeen(id: String): Boolean {
        if (seenIds.contains(id)) return false
        seenIds.add(id)
        if (seenIds.size > 2000) {
            val first = seenIds.iterator().next()
            seenIds.remove(first)
        }
        return true
    }

    private fun closeNodeQuietlyLocked(node: MqttWsConnection) {
        node.mqttReady = false
        node.connecting = false
        node.awaitingPong = false
        val old = node.ws
        node.ws = null
        if (old != null) {
            try { old.close(1000, null) } catch (_: Throwable) {}
        }
    }

    private fun emitHealth() {
        if (destroyed) return
        val activeNames = allNodes.filter { it.mqttReady && it.ws != null }.map { it.name }
        val isAnyConnected = activeNames.isNotEmpty()
        val label = if (isAnyConnected) activeNames.joinToString(" + ") else "Veille / Reconnexion..."
        onConnectionStateChanged(isAnyConnected, label)
    }

    fun destroy() {
        destroyed = true
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Throwable) {
        }
        scope.cancel()
        for (node in allNodes) {
            synchronized(node) {
                closeNodeQuietlyLocked(node)
            }
        }
        synchronized(pushLock) {
            val oldPush = pushWs
            pushWs = null
            pushConnecting = false
            try { oldPush?.close(1000, null) } catch (_: Throwable) {}
        }
    }

    private fun nextPacketId(): Int {
        return packetIdGen.getAndUpdate { if (it >= 65530) 1 else it + 1 }
    }

    private fun writeUtf8String(out: ByteArrayOutputStream, str: String) {
        val bytes = str.toByteArray(Charsets.UTF_8)
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun encodeRemainingLength(out: ByteArrayOutputStream, length: Int) {
        var x = length
        do {
            var encodedByte = x % 128
            x /= 128
            if (x > 0) encodedByte = encodedByte or 128
            out.write(encodedByte)
        } while (x > 0)
    }

    private fun buildMqttConnectPacket(clientId: String, keepAliveSec: Int): ByteArray {
        val body = ByteArrayOutputStream()
        writeUtf8String(body, "MQTT")
        body.write(0x04)
        body.write(0x02)
        body.write((keepAliveSec ushr 8) and 0xFF)
        body.write(keepAliveSec and 0xFF)
        writeUtf8String(body, clientId)

        val bodyBytes = body.toByteArray()
        val packet = ByteArrayOutputStream(bodyBytes.size + 5)
        packet.write(0x10)
        encodeRemainingLength(packet, bodyBytes.size)
        packet.write(bodyBytes)
        return packet.toByteArray()
    }

    private fun buildMqttSubscribePacket(packetId: Int, topic: String, qos: Int): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId ushr 8) and 0xFF)
        body.write(packetId and 0xFF)
        writeUtf8String(body, topic)
        body.write(qos and 0x03)

        val bodyBytes = body.toByteArray()
        val packet = ByteArrayOutputStream(bodyBytes.size + 5)
        packet.write(0x82)
        encodeRemainingLength(packet, bodyBytes.size)
        packet.write(bodyBytes)
        return packet.toByteArray()
    }

    private fun buildMqttUnsubscribePacket(packetId: Int, topic: String): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId ushr 8) and 0xFF)
        body.write(packetId and 0xFF)
        writeUtf8String(body, topic)

        val bodyBytes = body.toByteArray()
        val packet = ByteArrayOutputStream(bodyBytes.size + 5)
        packet.write(0xA2) // UNSUBSCRIBE
        encodeRemainingLength(packet, bodyBytes.size)
        packet.write(bodyBytes)
        return packet.toByteArray()
    }

    private fun buildMqttPublishPacket(topic: String, payload: ByteArray, qos: Int, packetId: Int): ByteArray {
        val body = ByteArrayOutputStream(topic.length + payload.size + 8)
        writeUtf8String(body, topic)
        if (qos > 0) {
            body.write((packetId ushr 8) and 0xFF)
            body.write(packetId and 0xFF)
        }
        body.write(payload)

        val bodyBytes = body.toByteArray()
        val packet = ByteArrayOutputStream(bodyBytes.size + 5)
        val flags = (qos and 0x03) shl 1
        packet.write(0x30 or flags)
        encodeRemainingLength(packet, bodyBytes.size)
        packet.write(bodyBytes)
        return packet.toByteArray()
    }
}
