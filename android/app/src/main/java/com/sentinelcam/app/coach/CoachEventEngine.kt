package com.sentinelcam.app.coach

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.random.Random

data class CoachChatTurnResult(
    val userMessage: CoachMessage,
    val coachMessage: CoachMessage?,
    val replyBody: String,
    val executedBadges: List<String>,
    val engineSource: String
)

/**
 * Autonomous Real-Time Coach Engine (v37):
 * - Processes user SMS messages (Cloud Gemini/Groq -> Seamless Offline Brain -> Deterministic Kotlin Executor).
 * - Runs a lightweight 60-second heartbeat inside `CameraForegroundService`:
 *   1) Automatic Monthly Salary Payday + Weekly +5% Savings Bonus
 *   2) Active Paid Pass 5-min warnings & exact auto-relock on expiry
 *   3) Active Challenge auto-verification (reward on completion, instant catch on forbidden-app violation!)
 *   4) Real-time blocked-app burst detection -> mood spike + proactive SMS notification / flash
 *   5) Late-night distraction patrol + Morning/Evening check-ins + Organic mood swings ("sautes d'humeur")
 * - Zero battery drain when screen is off or Coach Mode is inactive.
 */
object CoachEventEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateListeners = CopyOnWriteArraySet<() -> Unit>()
    private val messageTurnLock = Any()
    private val recentBlockedWeb = ConcurrentHashMap<String, MutableList<Long>>()

    @Volatile
    private var started = false
    @Volatile
    var isCoachTyping: Boolean = false
    private var appCtxRef: Context? = null

    private val recentBlockedBurst = ConcurrentHashMap<String, MutableList<Long>>()
    private var lastLateNightAlertMs: Long = 0L
    private var unlockReceiverRegistered = false

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context?.applicationContext ?: appCtxRef ?: return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    CoachTelemetryAnalyzer.notifyScreenOff()
                }
                Intent.ACTION_USER_PRESENT -> {
                    scope.launch {
                        try {
                            val store = CoachStore(ctx)
                            if (!store.coachEnabled) return@launch
                            val count = store.incrementPickupsToday()
                            val now = System.currentTimeMillis()
                            CoachScenarioEngine.recordUnlockAndCheckBurst(ctx, store, now)
                            val lim = store.dailyPickupLimit
                            if (lim > 0 && (now - store.lastPickupAlertAtMs) > 2L * 3600_000L) {
                                if (count >= lim) {
                                    store.lastPickupAlertAtMs = now
                                    store.adjustMood(+10, "$count déverrouillages aujourd’hui (plafond $lim)")
                                    val msg = "Tu viens d’atteindre $count déverrouillages aujourd’hui (limite : $lim). Tu prends ton téléphone par pur réflexe — pose-le."
                                    postProactiveCoachMessage(
                                        ctx,
                                        store,
                                        msg,
                                        notify = true,
                                        actionsJson = JSONArray().put("📱 $count/$lim déverrouillages").toString()
                                    )
                                } else if (count == (lim * 80) / 100 && store.proactivityLevel >= 2) {
                                    store.lastPickupAlertAtMs = now
                                    val msg = "Déjà $count déverrouillages aujourd’hui sur ton plafond de $lim. Ralentis ce réflexe."
                                    postProactiveCoachMessage(ctx, store, msg, notify = true)
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    fun addStateListener(listener: () -> Unit) {
        stateListeners.add(listener)
    }

    fun removeStateListener(listener: () -> Unit) {
        stateListeners.remove(listener)
    }

    fun notifyCoachStateChanged() {
        CameraForegroundService.refreshNotificationExternal()
        mainHandler.post {
            for (l in stateListeners) {
                try { l.invoke() } catch (_: Throwable) {}
            }
        }
    }

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!started) return
            val ctx = appCtxRef ?: return
            scope.launch {
                try {
                    runPeriodicTick(ctx)
                } catch (_: Throwable) {
                }
            }
            mainHandler.postDelayed(this, 60_000L)
        }
    }

    fun start(context: Context) {
        val appCtx = context.applicationContext
        appCtxRef = appCtx
        if (!unlockReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }
                appCtx.registerReceiver(screenUnlockReceiver, filter)
                unlockReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        if (started) return
        started = true
        mainHandler.removeCallbacks(heartbeatRunnable)
        mainHandler.postDelayed(heartbeatRunnable, 8_000L)
    }

    fun stop() {
        started = false
        mainHandler.removeCallbacks(heartbeatRunnable)
        if (unlockReceiverRegistered) {
            try {
                appCtxRef?.unregisterReceiver(screenUnlockReceiver)
            } catch (_: Throwable) {
            }
            unlockReceiverRegistered = false
        }
    }

    /**
     * Central SMS Turn Processor: saves user message, calls LLM waterfall / Offline Brain,
     * executes every validated action on Android, saves coach message, and emits live UI refresh.
     */
    fun handleUserMessage(
        context: Context,
        rawUserText: String,
        notifyReply: Boolean = false
    ): CoachChatTurnResult = synchronized(messageTurnLock) {
        val appCtx = context.applicationContext
        val store = CoachStore(appCtx)
        val cleanText = rawUserText.trim().take(1200)
        val now = System.currentTimeMillis()

        // Ensure payday/savings are up to date right when user interacts
        store.checkAndProcessPaydayIfDue(now)
        store.checkAndProcessSavingsBonusIfDue(now)

        val userMsg = CoachMessage(
            id = "u-${CryptoProtocol.randomHex(6)}",
            timestamp = now,
            sender = "user",
            body = cleanText,
            moodState = store.getMoodState(),
            engineSource = "user",
            readAt = 0L
        )
        store.db.insertMessage(userMsg)
        store.lastUserMessageAtMs = now
        notifyCoachStateChanged()

        val decisionStartMs = System.currentTimeMillis()
        val decision = CoachLlmClient.generateDecision(appCtx, cleanText)

        // Realistic human "Envoyé -> Vu" beat (slightly longer when in tension / Inflexible mood!)
        val grudgeActive = store.grudgeUntilMs > now
        val targetReadDelay = CoachHumanPresenceEngine.computeReadReceiptDelayMs(store.getMoodState(), grudgeActive)
        val elapsedMs = System.currentTimeMillis() - decisionStartMs
        if (elapsedMs < targetReadDelay) {
            try {
                Thread.sleep((targetReadDelay - elapsedMs).coerceAtMost(2_000L))
            } catch (_: Throwable) {
            }
        }
        store.db.markMessageRead(userMsg.id, System.currentTimeMillis())

        val userNorm = CoachControlExecutor.normalize(cleanText)
        val isManipSignal = decision.trustDelta <= -8 ||
            (decision.moodReason?.contains("manipulation", ignoreCase = true) == true)
        val reaction = decision.userReaction?.trim()?.take(8)?.takeIf { it.isNotEmpty() }
            ?: CoachHumanPresenceEngine.pickAutoReaction(userNorm, decision.moodDelta, decision.trustDelta, isManipSignal)
        if (!reaction.isNullOrEmpty()) {
            store.db.setMessageReaction(userMsg.id, reaction)
        }

        // If offline brain already executed a direct quote/challenge confirmation, don't duplicate
        if (decision.engineSource == "offline_handled") {
            store.lastCoachMessageAtMs = System.currentTimeMillis()
            notifyCoachStateChanged()
            val lastCoach = store.db.queryRecentMessages(3).lastOrNull { it.sender == "coach" }
            return@synchronized CoachChatTurnResult(userMsg, lastCoach, lastCoach?.body.orEmpty(), emptyList(), "offline")
        }

        var lastCoachMsg: CoachMessage? = null
        val badgesList = ArrayList<String>()
        var combinedReply = decision.reply

        isCoachTyping = true
        notifyCoachStateChanged()
        try {
            if (decision.moodDelta != 0 || !decision.moodReason.isNullOrBlank()) {
                store.adjustMood(decision.moodDelta, decision.moodReason)
            }
            if (decision.trustDelta != 0) {
                store.adjustTrust(decision.trustDelta)
            }
            if (!decision.memoryNote.isNullOrBlank()) {
                store.db.insertMemory(decision.memoryNote, weight = 2)
            }

            // Emotional momentum carryover ("grudge" vs "softSpot") across turns
            val postNow = System.currentTimeMillis()
            when {
                decision.moodDelta >= 10 || decision.trustDelta <= -6 -> {
                    store.grudgeUntilMs = maxOf(store.grudgeUntilMs, postNow + 90 * 60_000L)
                    store.lastInteractionTone = "tense"
                }
                decision.trustDelta >= 5 || decision.moodDelta <= -6 -> {
                    store.softSpotUntilMs = maxOf(store.softSpotUntilMs, postNow + 120 * 60_000L)
                    store.grudgeUntilMs = 0L
                    store.lastInteractionTone = "warm"
                }
                else -> {
                    store.lastInteractionTone = "neutral"
                }
            }

            val looksLikeUnlock = listOf("debloqu", "ouvre", "ouvrir", "pass", "acces", "laisse moi", "laisse-moi")
                .any { userNorm.contains(it) }
            if (decision.engineSource != "offline") {
                if (looksLikeUnlock) store.unlockRequestsInRow += 1 else store.unlockRequestsInRow = 0
            } else if (!looksLikeUnlock && !store.hasPendingJustification(postNow)) {
                store.unlockRequestsInRow = 0
            }

            val executed = if (decision.actions.length() > 0) {
                CoachControlExecutor.executeActionList(appCtx, decision.actions, store)
            } else {
                emptyList()
            }

            val badgesArr = JSONArray()
            var createdQuoteId: String? = null
            var createdChallengeId: String? = null
            for (ex in executed) {
                if (ex.badge.isNotEmpty()) {
                    badgesArr.put(ex.badge)
                    badgesList.add(ex.badge)
                }
                if (ex.createdQuoteId != null) createdQuoteId = ex.createdQuoteId
                if (ex.createdChallengeId != null) createdChallengeId = ex.createdChallengeId
            }

            val bubbles = CoachHumanPresenceEngine.toHumanBubbles(
                decision.reply,
                decision.bubbles.takeIf { it.isNotEmpty() }
            ).ifEmpty {
                listOf(CoachHumanPresenceEngine.cleanSingleBubble(decision.reply)).filter { it.isNotEmpty() }
            }
            combinedReply = bubbles.joinToString("\n")
            val currentMood = store.getMoodState()

            for ((idx, bubbleText) in bubbles.withIndex()) {
                val typingMs = CoachHumanPresenceEngine.computeBubbleTypingDelayMs(bubbleText, idx, currentMood)
                try {
                    Thread.sleep(typingMs)
                } catch (_: Throwable) {
                }
                val isLast = idx == bubbles.lastIndex
                val ts = System.currentTimeMillis()
                val coachMsg = CoachMessage(
                    id = "c-${CryptoProtocol.randomHex(6)}",
                    timestamp = ts,
                    sender = "coach",
                    body = bubbleText,
                    moodState = currentMood,
                    engineSource = decision.engineSource,
                    actionsJson = if (isLast) badgesArr.toString() else "[]",
                    quoteId = if (isLast) createdQuoteId else null,
                    challengeId = if (isLast) createdChallengeId else null
                )
                store.db.insertMessage(coachMsg)
                store.lastCoachMessageAtMs = ts
                lastCoachMsg = coachMsg
                if (isLast) {
                    isCoachTyping = false
                }
                notifyCoachStateChanged()
            }
        } finally {
            if (isCoachTyping) {
                isCoachTyping = false
                notifyCoachStateChanged()
            }
        }

        if (notifyReply && combinedReply.isNotEmpty()) {
            CoachNotificationHelper.showCoachMessageNotification(
                appCtx,
                combinedReply,
                lastCoachMsg?.timestamp ?: System.currentTimeMillis()
            )
        }
        CoachChatTurnResult(userMsg, lastCoachMsg, combinedReply, badgesList, decision.engineSource)
    }

    /* ==================== V39 REAL-TIME SECURITY & BYPASS EVENT HOOKS ==================== */

    fun onTamperAttempt(context: Context, reason: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                CoachScenarioEngine.handleSecurityTamperEscalation(appCtx, store, reason)
            } catch (_: Throwable) {}
        }
    }

    fun onVpnRevoked(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                CoachScenarioEngine.handleSecurityTamperEscalation(appCtx, store, "Pare-feu DNS/VPN coupé")
            } catch (_: Throwable) {}
        }
    }

    fun onIncognitoBlocked(context: Context, browserName: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val now = System.currentTimeMillis()
                if (!store.canRunScenario("incognito_react", 5 * 60_000L, now)) return@launch
                store.markScenarioRan("incognito_react", now)
                store.adjustMood(+10, "Navigation privée sur $browserName")
                store.adjustTrust(-8)
                store.db.insertMemory("A essayé d’ouvrir un onglet de navigation privée sur $browserName.", weight = 3)
                val u = CoachVoiceStyleEngine.formatUserTag(store)
                postProactiveCoachMessage(
                    appCtx,
                    store,
                    "Onglet privé sur $browserName$u ? Je viens de le fermer. Ne cherche pas à contourner mon cadre par la porte de derrière.",
                    notify = true,
                    actionsJson = JSONArray().put("🛡 Navigation privée fermée").toString()
                )
            } catch (_: Throwable) {}
        }
    }

    fun onNewAppInstalled(context: Context, pkg: String, appName: String, quarantined: Boolean) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                store.adjustMood(if (quarantined) +8 else +3, "Nouvelle appli installée : $appName")
                if (quarantined) {
                    val managed = store.getManagedDistractionPackages().toMutableSet()
                    managed.add(pkg)
                    store.setManagedDistractionPackages(managed)
                }
                val u = CoachVoiceStyleEngine.formatUserTag(store)
                val msg = if (quarantined) {
                    "Tu viens d’installer $appName$u ? Mise en quarantaine directe. Si tu la veux vraiment, tu viens m’expliquer pourquoi ici."
                } else {
                    "J’ai vu que tu viens d’installer $appName$u. Je la garde à l’œil."
                }
                postProactiveCoachMessage(
                    appCtx,
                    store,
                    msg,
                    notify = true,
                    actionsJson = JSONArray().put(if (quarantined) "🔒 $appName en quarantaine" else "👀 $appName repérée").toString()
                )
            } catch (_: Throwable) {}
        }
    }

    fun onBlockedWebDomain(context: Context, domain: String, category: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val now = System.currentTimeMillis()
                val key = domain.lowercase()
                val list = recentBlockedWeb.getOrPut(key) { mutableListOf() }
                val hits = synchronized(list) {
                    list.removeAll { (now - it) > 12 * 60_000L }
                    list.add(now)
                    list.size
                }
                if (hits >= 3 && store.canRunScenario("web_bypass_react", 15 * 60_000L, now)) {
                    store.markScenarioRan("web_bypass_react", now)
                    store.adjustMood(+10, "Tentative Web sur $domain ($category)")
                    store.adjustTrust(-6)
                    val u = CoachVoiceStyleEngine.formatUserTag(store)
                    postProactiveCoachMessage(
                        appCtx,
                        store,
                        "Tu essaies d’aller sur $domain via le navigateur$u ? Le pare-feu DNS l’a coupé aussi. Arrête de tourner autour du pot.",
                        notify = true,
                        actionsJson = JSONArray().put("🌐 $domain bloqué").toString()
                    )
                }
            } catch (_: Throwable) {}
        }
    }

    fun onReelsCooldownTriggered(context: Context, appName: String, swipesLimit: Int) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val now = System.currentTimeMillis()
                if (!store.canRunScenario("reels_react", 12 * 60_000L, now)) return@launch
                store.markScenarioRan("reels_react", now)
                store.adjustMood(+7, "Scroll infini coupé sur $appName ($swipesLimit vidéos)")
                val u = CoachVoiceStyleEngine.formatUserTag(store)
                postProactiveCoachMessage(
                    appCtx,
                    store,
                    "$swipesLimit vidéos courtes d’affilée sur $appName$u : j’ai coupé le fil. Reprends ton souffle et passe à autre chose.",
                    notify = true,
                    actionsJson = JSONArray().put("🎬 Anti-scroll déclenché ($appName)").toString()
                )
            } catch (_: Throwable) {}
        }
    }

    /**
     * Real-time hook called by `AppLockMonitor` whenever a blocked app shield triggers!
     * Detects repeated insistence bursts, spikes mood, catches broken abstinence challenges,
     * and fires proactive SMS notifications or flash nudges!
     */
    fun onBlockedAppAttempt(context: Context, pkg: String, appName: String, mode: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                if (pkg.isEmpty() || pkg == "__global__") return@launch
                val now = System.currentTimeMillis()
                store.incrementBlockedAttemptsToday()

                // Track 15-min burst window per app
                val list = recentBlockedBurst.getOrPut(pkg) { mutableListOf() }
                synchronized(list) {
                    list.removeAll { (now - it) > 15 * 60_000L }
                    // Deduplicate ultra-rapid triggers (<20s apart)
                    if (list.isNotEmpty() && (now - list.last()) < 20_000L) return@launch
                    list.add(now)
                }
                val burstCount = synchronized(list) { list.size }

                // Check active abstinence challenge violation!
                val activeChal = store.db.queryChallenges(5).firstOrNull { it.status == "active" && it.verifyMode == "app_abstinence" }
                if (activeChal != null && (now - activeChal.startedAt) > 60_000L) {
                    val forbidden = try { JSONArray(activeChal.forbiddenPkgsJson) } catch (_: Throwable) { JSONArray() }
                    var hitForbidden = false
                    for (i in 0 until forbidden.length()) {
                        if (forbidden.optString(i) == pkg) { hitForbidden = true; break }
                    }
                    if (hitForbidden && burstCount >= 2) {
                        store.db.upsertChallenge(activeChal.copy(status = "failed"))
                        val isWager = activeChal.category == "double_or_nothing"
                        if (isWager) {
                            val stake = store.activeWagerStake.coerceAtLeast(25)
                            store.activeWagerChallengeId = ""
                            store.activeWagerStake = 0
                            store.wagersLost += 1
                            store.addDisciplineXp(-20)
                            store.debit(stake, "fine", "Quitte ou Double PERDU", "Tentative sur $appName pendant le pari.", allowZeroFloor = true)
                            store.adjustMood(+20, "Quitte ou Double perdu sur $appName")
                            store.adjustTrust(-10)
                            val lockActions = JSONArray().put(JSONObject().apply {
                                put("tool", "manage_app_access")
                                put("op", "lock_all_distractions")
                                put("duration_min", 120)
                            })
                            CoachControlExecutor.executeActionList(appCtx, lockActions, store)
                            val txt = "Quitte ou Double perdu sur $appName. Je te prélève $stake ${store.currencyLabel} et je verrouille tes distractions 2 heures. Tu avais signé."
                            postProactiveCoachMessage(
                                appCtx,
                                store,
                                txt,
                                notify = true,
                                actionsJson = JSONArray()
                                    .put("🎲 Pari perdu (-$stake ${store.currencyLabel})")
                                    .put("🔒 Distractions verrouillées 2h")
                                    .toString()
                            )
                        } else {
                            store.adjustMood(+14, "Tentative répétée sur $appName pendant un défi")
                            store.adjustTrust(-6)
                            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "challenge_failed", appName)
                            postProactiveCoachMessage(appCtx, store, txt, notify = true)
                        }
                        return@launch
                    }
                }

                // Burst >= 2 attempts in 15 min -> Mood spike + real-time reaction!
                if (burstCount >= 2 && (now - store.lastProactiveMsgAtMs) > 4 * 60_000L) {
                    val delta = if (burstCount >= 3) 14 else 8
                    store.adjustMood(delta, "$burstCount tentatives sur $appName")

                    // In INFLEXIBLE/SEVERITE mode on 3rd attempt: drop a Photo Bank overlay + discipline order (or price boost + flash)!
                    val badges = JSONArray()
                    if (burstCount >= 3 && (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE || store.getMoodState() == CoachStore.MOOD_SEVERITE)) {
                        store.priceBoostMultiplier = 1.6
                        store.priceBoostUntilMs = now + 90 * 60_000L
                        badges.put("📈 Tarifs +60% (1h30)")
                        val canDropPhoto = store.photoBankAutoEnabled &&
                            store.photoBankFolderPath.isNotEmpty() &&
                            (now - store.lastPhotoOrderAtMs) > 45 * 60_000L
                        if (canDropPhoto) {
                            val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
                            val durSec = store.pickRandomOrderDurationSec()
                            val res = CoachControlExecutor.triggerPhotoBankOrderNow(
                                context = appCtx,
                                orderText = order,
                                durationSec = durSec,
                                rewardCredits = 35,
                                requireAck = store.getMoodState() == CoachStore.MOOD_INFLEXIBLE,
                                store = store,
                                postFollowUpChat = true
                            )
                            if (res.badge.isNotEmpty()) badges.put(res.badge)
                        } else {
                            val flashText = "Tu insistes trop sur $appName. Pose ce téléphone."
                            val avatarBytes = store.getAvatarBytes()
                            if (avatarBytes != null) {
                                FlashOverlayManager.showImage(appCtx, avatarBytes, "${store.coachName} : $flashText", 4)
                            } else {
                                FlashOverlayManager.showTextMessage(appCtx, "${store.coachName}\n\n$flashText", 4)
                            }
                        }
                    }

                    // Use LLM occasionally for ultra-human proactive reactions (max 1 proactive API call / 25 min)
                    val useCloud = (now - store.lastProactiveApiAtMs) > 25 * 60_000L &&
                        store.preferredProvider != "offline" &&
                        (store.geminiApiKey.isNotEmpty() || store.groqApiKey.isNotEmpty())
                    val text = if (useCloud) {
                        store.lastProactiveApiAtMs = now
                        CoachLlmClient.generateDecision(
                            appCtx,
                            "",
                            isProactiveTrigger = true,
                            proactiveEventDescription = "L'utilisateur vient d'essayer d'ouvrir $appName pour la ${burstCount}e fois en 15 minutes alors qu'elle est verrouillée. Réagis en 1 ou 2 phrases sèches et naturelles."
                        ).reply
                    } else {
                        CoachOfflineBrain.generateProactiveEventMessage(store, "blocked_burst", appName)
                    }
                    postProactiveCoachMessage(appCtx, store, text, notify = true, actionsJson = badges.toString())
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Periodic 60-second autonomous tick (payday, passes, challenges, mood swings, morning/evening). */
    private fun runPeriodicTick(context: Context) {
        val store = CoachStore(context)
        if (!store.coachEnabled) return
        val prefs = PortalPreferences(context)
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val todayKey = store.todayDateKey()

        // 0. Daily streak update
        if (store.lastStreakDayKey.isNotEmpty() && store.lastStreakDayKey != todayKey) {
            store.streakDays += 1
            store.lastStreakDayKey = todayKey
            // Slight natural daily calm-down toward baseline
            val base = CoachStore.defaultMoodForStrictness(store.baseStrictness)
            if (store.moodScore > base) store.adjustMood(-6, "Nouvelle journée propre")
        }

        // 1. Automatic Monthly Fixed Salary Payday
        val paydayTx = store.checkAndProcessPaydayIfDue(now)
        if (paydayTx != null) {
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "payday")
            postProactiveCoachMessage(
                context,
                store,
                txt,
                notify = true,
                actionsJson = JSONArray().put("💰 +${paydayTx.amount} ${store.currencyLabel}").toString()
            )
        }

        // 2. Weekly +5% Savings Bonus
        val savTx = store.checkAndProcessSavingsBonusIfDue(now)
        if (savTx != null) {
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "savings_bonus")
            postProactiveCoachMessage(
                context,
                store,
                txt,
                notify = true,
                actionsJson = JSONArray().put("🏦 +${savTx.amount} ${store.currencyLabel} intérêts").toString()
            )
        }

        // 3. Active Pass 5-min Warnings & Exact Expiry Re-Lock!
        val activePasses = store.db.queryActivePasses(now)
        for (pass in activePasses) {
            val remMs = pass.expiresAt - now
            if (!pass.warned5m && remMs in 1L..(5 * 60_000L)) {
                store.db.markPassWarned5m(pass.id)
                val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "pass_warn_5m", pass.targetName)
                postProactiveCoachMessage(context, store, txt, notify = true)
            }
        }
        val expiredPasses = store.db.queryRecentlyExpiredPasses(now)
        if (expiredPasses.isNotEmpty()) {
            for (ep in expiredPasses) {
                store.db.deletePass(ep.id)
                val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "pass_expired", ep.targetName)
                postProactiveCoachMessage(
                    context,
                    store,
                    txt,
                    notify = true,
                    actionsJson = JSONArray().put("🔒 ${ep.targetName} refermée").toString()
                )
            }
            CameraForegroundService.syncAccessChannels(context)
        }

        // 4. Auto-Complete Elapsed Active Abstinence Challenges!
        val activeChals = store.db.queryChallenges(6).filter { it.status == "active" }
        for (ch in activeChals) {
            if (ch.verifyMode == "app_abstinence" && now >= ch.expiresAt) {
                CoachControlExecutor.completeChallengeNow(context, ch.id)
                val last = store.db.queryRecentMessages(2).lastOrNull { it.sender == "coach" }
                if (last != null) {
                    CoachNotificationHelper.showCoachMessageNotification(context, last.body, last.timestamp)
                }
            }
        }

        // Only do interactive screen checks & mood swings when screen is ON
        val interactive = try {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        } catch (_: Throwable) {
            true
        }

        // 4b. Fire Scheduled Self-Check-Ins ("Je reviens vérifier dans 30 min") EVEN IF screen just woke!
        val duePings = store.db.popDueScheduledPings(now)
        for (ping in duePings) {
            store.pendingCheckinQuestion = ping.promptText
            store.pendingCheckinDeadlineMs = now + 15 * 60_000L
            CoachControlExecutor.vibratePattern(context, "strict_double")
            postProactiveCoachMessage(
                context = context,
                store = store,
                body = ping.promptText,
                notify = true,
                actionsJson = JSONArray().put("📋 Vérification prévue").toString()
            )
        }

        // 4c. Ignored Mandatory Check-In Enforcement!
        if (store.pendingCheckinQuestion.isNotEmpty() && store.pendingCheckinDeadlineMs > 0L && now > store.pendingCheckinDeadlineMs) {
            store.clearPendingCheckin()
            store.adjustMood(+14, "Pointage ignoré")
            store.adjustTrust(-8)
            val fine = 15
            store.debit(fine, "fine", "Pointage ignoré", "Aucune réponse dans le délai imparti.", allowZeroFloor = true)
            store.spendingFreezeUntilMs = maxOf(store.spendingFreezeUntilMs, now + 25 * 60_000L)
            postProactiveCoachMessage(
                context = context,
                store = store,
                body = "Tu m’ignores quand je te demande un point ? Très bien : -$fine ${store.currencyLabel} et tes achats sont gelés 25 minutes. Quand je t’écris, tu réponds.",
                notify = true,
                actionsJson = JSONArray()
                    .put("⚡ -$fine ${store.currencyLabel} (pointage ignoré)")
                    .put("❄ Achats gelés 25 min")
                    .toString()
            )
        }

        if (!interactive) return

        val telemetry = CoachTelemetryAnalyzer.captureLiveTelemetry(context, store, prefs)

        // 4c-bis. Run Deep Real-World Scenario Engine (Morning/Lunch/Evening/Budget/Battery/Milestones/Graduation)
        CoachScenarioEngine.evaluatePeriodicScenarios(context, store, prefs, telemetry, now)
        CoachHumanPresenceEngine.checkSilenceGhosting(context, store, now)

        // 4d. Real-Time Continuous Foreground Session Patrol (catches doomscrolling on ANY distraction app!)
        val sessLim = store.continuousSessionLimitMin
        val fgPkg = telemetry.currentFgPkg
        val isDistractingFg = !fgPkg.isNullOrEmpty() && (
            fgPkg in store.getManagedDistractionPackages() ||
                ScreenTimeHelper.getAppCategoryForPackage(context, fgPkg) in setOf("social", "video", "games", "shopping")
            )
        if (sessLim > 0 && isDistractingFg && telemetry.currentSessionMinutes >= sessLim &&
            (now - store.lastSessionAlertAtMs) > 35 * 60_000L
        ) {
            store.lastSessionAlertAtMs = now
            store.adjustMood(+8, "${telemetry.currentSessionMinutes} min d’affilée sur ${telemetry.currentFgName}")
            val badges = JSONArray().put("⏱ ${telemetry.currentSessionMinutes} min d’affilée")
            if (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE || store.getMoodState() == CoachStore.MOOD_SEVERITE) {
                val muteAct = JSONArray().put(JSONObject().put("tool", "manage_device_discipline").put("op", "mute_media"))
                CoachControlExecutor.executeActionList(context, muteAct, store)
                badges.put("🔇 Son média coupé")
                if (store.photoBankAutoEnabled && store.photoBankFolderPath.isNotEmpty() &&
                    (now - store.lastPhotoOrderAtMs) > 50 * 60_000L
                ) {
                    val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
                    val res = CoachControlExecutor.triggerPhotoBankOrderNow(
                        context = context,
                        orderText = order,
                        durationSec = store.pickRandomOrderDurationSec(),
                        rewardCredits = 35,
                        requireAck = false,
                        store = store,
                        postFollowUpChat = false
                    )
                    if (res.badge.isNotEmpty()) badges.put(res.badge)
                }
            }
            val msg = "Ça fait ${telemetry.currentSessionMinutes} minutes d’affilée que tu es scotché sur ${telemetry.currentFgName}. Décroche maintenant avant que je coupe l’accès."
            postProactiveCoachMessage(context, store, msg, notify = true, actionsJson = badges.toString())
        }

        // 4e. Real-Time 7-Day Rolling Average Overshoot / Reciprocity Patrol!
        if (telemetry.avg7DayMinutes >= 20 && telemetry.todayTotalMinutes >= 40 &&
            (now - store.lastAvgAlertAtMs) > 3L * 3600_000L && hour in 10..22
        ) {
            if (telemetry.deltaVsAvgPct >= 25) {
                store.lastAvgAlertAtMs = now
                store.adjustMood(+11, "+${telemetry.deltaVsAvgPct}% au-dessus de ta moyenne 7j")
                store.adjustTrust(-4)
                val badges = JSONArray().put("📊 +${telemetry.deltaVsAvgPct}% vs moy. 7j")
                val msg = "Je regarde ton rythme : ${CoachControlExecutor.formatMin(telemetry.todayTotalMinutes)} d’écran aujourd’hui, c’est +${telemetry.deltaVsAvgPct} % au-dessus de ta moyenne des 7 derniers jours. Je resserre la vis."
                postProactiveCoachMessage(context, store, msg, notify = true, actionsJson = badges.toString())
            } else if (hour in 19..21 && telemetry.deltaVsAvgPct <= -20 && store.trustScore >= 62 &&
                (now - store.lastSpontaneousRewardAtMs) > 18L * 3600_000L
            ) {
                store.lastAvgAlertAtMs = now
                store.adjustMood(-8, "Nettement sous ta moyenne 7j (${telemetry.deltaVsAvgPct}%)")
                store.adjustTrust(+6)
                val rewAct = JSONArray().put(JSONObject().put("tool", "manage_device_discipline").put("op", "grant_mystery_reward"))
                val res = CoachControlExecutor.executeActionList(context, rewAct, store)
                val b = JSONArray().apply {
                    put("📊 ${telemetry.deltaVsAvgPct}% vs moy. 7j")
                    res.firstOrNull()?.badge?.takeIf { it.isNotEmpty() }?.let { put(it) }
                }
                val msg = "Tu es à ${telemetry.deltaVsAvgPct} % sous ta moyenne de la semaine aujourd’hui. Quand tu es carré comme ça, je sais récompenser : je te glisse une surprise sur ton compte."
                postProactiveCoachMessage(context, store, msg, notify = true, actionsJson = b.toString())
            }
        }

        // 4f. Spontaneous Human Check-Ins (frequency scales with proactivityLevel 1..3!)
        val minCheckinGapMs = when (store.proactivityLevel) {
            3 -> 2L * 3600_000L
            2 -> 4L * 3600_000L
            else -> 7L * 3600_000L
        }
        if (hour in 9..21 && !store.hasPendingCheckin(now) &&
            (now - store.lastSpontaneousCheckinAtMs) > minCheckinGapMs &&
            (now - store.lastProactiveMsgAtMs) > 45 * 60_000L
        ) {
            val chance = when (store.proactivityLevel) {
                3 -> 16
                2 -> 9
                else -> 4
            }
            if (Random.nextInt(100) < chance) {
                store.lastSpontaneousCheckinAtMs = now
                val prompts = listOf(
                    "Point rapide : tu es en train de faire quoi de concret là ? Réponds-moi dans les 12 minutes.",
                    "Contrôle surprise. Dis-moi honnêtement : tu avances sur ce qui compte ou tu traînes ?",
                    "Je passe vérifier où tu en es. Quelle est ta seule priorité de l’heure qui vient ?",
                    "Tu es à ${CoachControlExecutor.formatMin(telemetry.todayTotalMinutes)} d’écran et ${telemetry.pickupsToday} déverrouillages. Fais-moi un point franc en une phrase."
                )
                val q = prompts[Random.nextInt(prompts.size)]
                store.pendingCheckinQuestion = q
                store.pendingCheckinDeadlineMs = now + 12 * 60_000L
                CoachControlExecutor.vibratePattern(context, "strict_double")
                postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = q,
                    notify = true,
                    actionsJson = JSONArray().put("📋 Pointage demandé (12 min)").toString()
                )
            }
        }

        // 5. Late-night distraction patrol (after 23:15 if user sits on a distraction app)
        if ((hour >= 23 || hour < 5) && (now - lastLateNightAlertMs) > 40 * 60_000L) {
            if (!fgPkg.isNullOrEmpty() && isDistractingFg) {
                lastLateNightAlertMs = now
                val label = ScreenTimeHelper.resolveAppName(context.packageManager, fgPkg)
                store.adjustMood(+12, "Usage nocturne sur $label")
                val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "late_night_usage", label)
                postProactiveCoachMessage(context, store, txt, notify = true)
            }
        }

        // 6. Organic Mood Swing ("Saute d'humeur") during daytime when volatility == 3
        if (store.moodVolatility == 3 && hour in 9..22 &&
            (now - store.lastRandomMoodSwingAtMs) > 4L * 3600_000L &&
            (now - store.lastProactiveMsgAtMs) > 90 * 60_000L
        ) {
            if (Random.nextInt(100) < 12) {
                store.lastRandomMoodSwingAtMs = now
                val currentMood = store.getMoodState()
                if (currentMood != CoachStore.MOOD_INFLEXIBLE) {
                    store.adjustMood(+18, "Saute d’humeur exigeante")
                    val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "mood_swing_strict")
                    val badges = JSONArray().put("🔥 Humeur : ${store.getMoodLabelFr()}")
                    if (store.photoBankAutoEnabled && store.photoBankFolderPath.isNotEmpty() &&
                        (now - store.lastPhotoOrderAtMs) > 90 * 60_000L
                    ) {
                        val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
                        val durSec = store.pickRandomOrderDurationSec()
                        val res = CoachControlExecutor.triggerPhotoBankOrderNow(
                            context = context,
                            orderText = order,
                            durationSec = durSec,
                            rewardCredits = 40,
                            requireAck = false,
                            store = store,
                            postFollowUpChat = true
                        )
                        if (res.badge.isNotEmpty()) badges.put(res.badge)
                    }
                    postProactiveCoachMessage(
                        context,
                        store,
                        txt,
                        notify = true,
                        actionsJson = badges.toString()
                    )
                }
            }
        }

        // 7. Morning briefing (around 08:30–10:30)
        if (hour in 8..10 && store.lastMorningBriefDay != todayKey) {
            store.lastMorningBriefDay = todayKey
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "morning")
            postProactiveCoachMessage(context, store, txt, notify = true)
        }

        // 8. Evening recap (around 21:00–22:30)
        if (hour in 21..22 && store.lastEveningBriefDay != todayKey) {
            store.lastEveningBriefDay = todayKey
            val usageMap = ScreenTimeHelper.computeTodayUsageSecByPackage(context)
            var totalMin = 0L
            for ((p, s) in usageMap) {
                if (!ScreenTimeHelper.isProtectedSystemPackage(context, p)) totalMin += s / 60L
            }
            val summary = "${CoachControlExecutor.formatMin(totalMin.toInt())} d’écran et ${store.getBlockedAttemptsToday()} tentative(s) bloquée(s)"
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "evening", extraInfo = summary)
            postProactiveCoachMessage(context, store, txt, notify = true)
        }
    }

    fun postProactiveCoachMessage(
        context: Context,
        store: CoachStore,
        body: String,
        notify: Boolean = true,
        actionsJson: String = "[]",
        quoteId: String? = null,
        challengeId: String? = null
    ) {
        val now = System.currentTimeMillis()
        store.lastProactiveMsgAtMs = now
        store.lastCoachMessageAtMs = now
        val msg = CoachMessage(
            id = "p-${CryptoProtocol.randomHex(6)}",
            timestamp = now,
            sender = "coach",
            body = body,
            moodState = store.getMoodState(),
            engineSource = "offline",
            actionsJson = actionsJson,
            quoteId = quoteId,
            challengeId = challengeId
        )
        store.db.insertMessage(msg)
        notifyCoachStateChanged()
        if (notify) {
            CoachNotificationHelper.showCoachMessageNotification(context, body, now)
        }
    }

    /** Builds the complete live JSON state snapshot sent to React via Capacitor bridge. */
    fun buildCoachStateJson(context: Context): JSONObject {
        val store = CoachStore(context)
        val prefs = PortalPreferences(context)
        val scStore = SelfControlStore(context)
        val now = System.currentTimeMillis()

        val msgsArr = JSONArray()
        for (m in store.db.queryRecentMessages(80)) {
            msgsArr.put(JSONObject().apply {
                put("id", m.id)
                put("timestamp", m.timestamp)
                put("sender", m.sender)
                put("body", m.body)
                put("moodState", m.moodState)
                put("engineSource", m.engineSource)
                put("actions", try { JSONArray(m.actionsJson) } catch (_: Throwable) { JSONArray() })
                put("quoteId", m.quoteId ?: JSONObject.NULL)
                put("challengeId", m.challengeId ?: JSONObject.NULL)
                put("reaction", m.reaction ?: JSONObject.NULL)
                put("readAt", m.readAt)
            })
        }

        val quotesArr = JSONArray()
        for (q in store.db.queryRecentQuotes(25)) {
            val effStatus = if (q.status == "pending" && q.expiresAt <= now) "expired" else q.status
            quotesArr.put(JSONObject().apply {
                put("id", q.id)
                put("timestamp", q.timestamp)
                put("expiresAt", q.expiresAt)
                put("kind", q.kind)
                put("targetPkg", q.targetPkg)
                put("targetName", q.targetName)
                put("durationMin", q.durationMin)
                put("price", q.price)
                put("status", effStatus)
            })
        }

        val chalsArr = JSONArray()
        for (c in store.db.queryChallenges(20)) {
            chalsArr.put(JSONObject().apply {
                put("id", c.id)
                put("timestamp", c.timestamp)
                put("expiresAt", c.expiresAt)
                put("title", c.title)
                put("description", c.description)
                put("category", c.category)
                put("durationMin", c.durationMin)
                put("rewardCredits", c.rewardCredits)
                put("status", c.status)
                put("startedAt", c.startedAt)
                put("verifyMode", c.verifyMode)
            })
        }

        val passesArr = JSONArray()
        for (p in store.db.queryActivePasses(now)) {
            passesArr.put(JSONObject().apply {
                put("id", p.id)
                put("targetPkg", p.targetPkg)
                put("targetName", p.targetName)
                put("grantedAt", p.grantedAt)
                put("expiresAt", p.expiresAt)
            })
        }

        val txArr = JSONArray()
        for (t in store.db.queryRecentTransactions(50)) {
            txArr.put(JSONObject().apply {
                put("id", t.id)
                put("timestamp", t.timestamp)
                put("kind", t.kind)
                put("amount", t.amount)
                put("balanceAfter", t.balanceAfter)
                put("title", t.title)
                put("detail", t.detail)
            })
        }

        val locksArr = JSONArray()
        for (r in prefs.getActiveAppLockRules(now)) {
            locksArr.put(JSONObject().apply {
                put("packageName", r.packageName)
                put("appName", r.appName)
                put("blockedUntilMs", r.blockedUntilMs)
            })
        }

        val quotasArr = JSONArray()
        val usageMap = ScreenTimeHelper.computeTodayUsageSecByPackage(context)
        for (q in prefs.getAppQuotas()) {
            quotasArr.put(JSONObject().apply {
                put("packageName", q.packageName)
                put("appName", q.appName)
                put("dailyLimitMinutes", q.dailyLimitMinutes)
                put("usedMinutes", ((usageMap[q.packageName] ?: 0L) / 60L).toInt())
            })
        }

        val topAppsArr = JSONArray()
        usageMap.entries
            .filter { !ScreenTimeHelper.isProtectedSystemPackage(context, it.key) && it.value >= 60L }
            .sortedByDescending { it.value }
            .take(12)
            .forEach { (pkg, sec) ->
                topAppsArr.put(JSONObject().apply {
                    put("packageName", pkg)
                    put("appName", ScreenTimeHelper.resolveAppName(context.packageManager, pkg))
                    put("usedMinutes", (sec / 60L).toInt())
                })
            }

        val schedulesArr = JSONArray()
        for (s in prefs.getKidsloxSchedules()) {
            schedulesArr.put(JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("startMin", s.startMin)
                put("endMin", s.endMin)
                put("daysMask", s.daysMask)
                put("enabled", s.enabled)
            })
        }

        val memArr = JSONArray()
        for (mem in store.db.queryMemories(10)) {
            memArr.put(mem.fact)
        }

        val rulesArr = JSONArray()
        for (r in store.db.queryRules(10)) {
            rulesArr.put(JSONObject().apply {
                put("id", r.id)
                put("timestamp", r.timestamp)
                put("text", r.text)
                put("violations", r.violations)
            })
        }

        val pingsArr = JSONArray()
        for (p in store.db.queryUpcomingPings(now)) {
            pingsArr.put(JSONObject().apply {
                put("id", p.id)
                put("triggerAt", p.triggerAt)
                put("promptText", p.promptText)
                put("kind", p.kind)
            })
        }

        val liveTel = CoachTelemetryAnalyzer.captureLiveTelemetry(context, store, prefs)
        val (budgetSpentPct, budgetMonthPct, budgetHealth) = store.getBudgetHealthStatus(now)
        val posture = CoachVoiceStyleEngine.resolvePosture(store)

        return JSONObject().apply {
            put("coachEnabled", store.coachEnabled)
            put("coachName", store.coachName)
            put("userName", store.userName)
            put("hasAvatar", store.hasAvatar())
            put("avatarDataUrl", store.getAvatarDataUrl() ?: JSONObject.NULL)
            put("baseStrictness", store.baseStrictness)
            put("moodVolatility", store.moodVolatility)
            put("moodScore", store.moodScore)
            put("moodState", store.getMoodState())
            put("moodLabel", store.getMoodLabelFr())
            put("postureLabel", posture.labelFr)
            put("isCoachTyping", isCoachTyping)
            put("presenceStatus", CoachHumanPresenceEngine.resolveLivePresenceStatus(store, isCoachTyping, now))
            put("voiceStyle", store.voiceStyle)
            put("customBio", store.customBio)
            put("grudgeActive", store.grudgeUntilMs > now)
            put("softSpotActive", store.softSpotUntilMs > now)
            put("awaitingJustification", store.hasPendingJustification(now))
            put("moodReason", store.moodReason)
            put("trustScore", store.trustScore)
            put("trustLabel", store.getTrustLabelFr())
            put("proactivityLevel", store.proactivityLevel)
            put("manipulationCountToday", store.getManipulationCountToday())
            put("disciplineXp", store.disciplineXp)
            put("rankName", store.getRankNameFr())
            put("nextRankXp", store.getNextRankXpTarget())
            put("wagersWon", store.wagersWon)
            put("wagersLost", store.wagersLost)
            put("escalationLevelToday", store.getEscalationLevelToday())
            put("ritualMorningDone", store.isRitualDoneToday("morning"))
            put("ritualFocusDone", store.isRitualDoneToday("focus"))
            put("ritualEveningDone", store.isRitualDoneToday("evening"))
            put("savingsLockedUntilMs", store.savingsLockedUntilMs.takeIf { it > now } ?: 0L)
            put("loyaltyDiscountPct", if (store.loyaltyDiscountUntilMs > now) store.loyaltyDiscountPct else 0)
            put("loyaltyDiscountUntilMs", store.loyaltyDiscountUntilMs.takeIf { it > now } ?: 0L)
            put("budgetSpentPct", budgetSpentPct)
            put("budgetMonthPct", budgetMonthPct)
            put("budgetHealth", budgetHealth)
            put("geminiCooldownSec", ((store.geminiCooldownUntilMs - now).coerceAtLeast(0L) / 1000L).toInt())
            put("groqCooldownSec", ((store.groqCooldownUntilMs - now).coerceAtLeast(0L) / 1000L).toInt())
            put("todayTotalMinutes", liveTel.todayTotalMinutes)
            put("avg7DayMinutes", liveTel.avg7DayMinutes)
            put("deltaVsAvgPct", liveTel.deltaVsAvgPct)
            put("pickupsToday", liveTel.pickupsToday)
            put("dailyPickupLimit", store.dailyPickupLimit)
            put("continuousSessionLimitMin", store.continuousSessionLimitMin)
            put("reelsSwipesToday", liveTel.reelsSwipesToday)
            put("pendingCheckinQuestion", store.pendingCheckinQuestion.takeIf { store.hasPendingCheckin(now) } ?: "")
            put("pendingCheckinDeadlineMs", if (store.hasPendingCheckin(now)) store.pendingCheckinDeadlineMs else 0L)
            put("rules", rulesArr)
            put("upcomingPings", pingsArr)
            put("commitmentDays", store.commitmentDays)
            put("commitmentStartMs", store.commitmentStartMs)
            put("commitmentEndMs", store.commitmentEndMs)

            put("monthlySalary", store.monthlySalary)
            put("currencyLabel", store.currencyLabel)
            put("balance", store.balance)
            put("savingsBalance", store.savingsBalance)
            put("pendingAdvanceDebt", store.pendingAdvanceDebt)
            put("nextPaydayMs", store.nextPaydayMs)
            put("spendingFreezeUntilMs", store.spendingFreezeUntilMs.takeIf { it > now } ?: 0L)
            put("priceMultiplier", store.getMoodPriceMultiplier())
            put("basePass15Price", store.computePassPrice(15, "", now))
            put("streakDays", store.streakDays)
            put("blockedAttemptsToday", store.getBlockedAttemptsToday())
            put("dailyChallengeEarnedToday", store.getDailyChallengeEarnedToday())
            put("dailyChallengeEarnCap", store.getDailyChallengeEarnCap())

            put("hasGeminiKey", store.geminiApiKey.isNotEmpty())
            put("hasGroqKey", store.groqApiKey.isNotEmpty())
            put("preferredProvider", store.preferredProvider)
            put("lastEngineUsed", store.lastEngineUsed)
            put("apiCallsToday", store.getApiCallsToday())

            put("pendingNegotiatePkg", store.pendingNegotiatePkg)
            put("pendingNegotiateAppName", store.pendingNegotiateAppName)

            put("photoBankFolderPath", store.photoBankFolderPath)
            put("photoBankAutoEnabled", store.photoBankAutoEnabled)
            put("photoBankMinSec", store.photoBankMinSec)
            put("photoBankMaxSec", store.photoBankMaxSec)
            put(
                "photoBankCount",
                if (store.photoBankFolderPath.isNotEmpty()) {
                    CoachPhotoBankHelper.countImagesRecursive(store.photoBankFolderPath)
                } else 0
            )

            put("managedPackages", JSONArray(store.getManagedDistractionPackages().toList()))
            put("blockedCategories", JSONArray(prefs.getBlockedAppCategories().toList()))
            put("dnsCategories", JSONArray(scStore.getDnsCategories().toList()))
            put("dnsBlacklist", JSONArray(scStore.getDnsBlacklist().toList()))
            put("dnsVpnEnabled", scStore.dnsVpnEnabled)
            put("globalDailyLimitMinutes", prefs.globalDailyLimitMinutes)
            put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > now } ?: 0L)
            put("curfewEnabled", prefs.curfewEnabled)
            put("curfewStartMin", prefs.curfewStartMin)
            put("curfewEndMin", prefs.curfewEndMin)

            put("messages", msgsArr)
            put("quotes", quotesArr)
            put("challenges", chalsArr)
            put("activePasses", passesArr)
            put("transactions", txArr)
            put("activeLocks", locksArr)
            put("appQuotas", quotasArr)
            put("topUsageToday", topAppsArr)
            put("schedules", schedulesArr)
            put("memories", memArr)
        }
    }
}
