package com.sentinelcam.app.coach

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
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
    @Volatile
    var isCouncilDeliberating: Boolean = false
    @Volatile
    var deliberationStatusLabel: String = ""
    @Volatile
    var lastLiveWatchdogTickMs: Long = 0L
    @Volatile
    var lastLiveWatchedAppName: String = ""
    @Volatile
    var lastLiveAwaySec: Int = 0
    private val watchdogBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var appCtxRef: Context? = null

    private val recentBlockedBurst = ConcurrentHashMap<String, MutableList<Long>>()
    private var lastLateNightAlertMs: Long = 0L
    private var unlockReceiverRegistered = false

    fun isAnyModalOverlayShowing(): Boolean =
        ReadOnlyScreenOverlay.isShowing ||
            FlashOverlayManager.isShowing ||
            CoachSimulatedCallOverlay.isShowing ||
            CoachFrictionOverlay.isShowing ||
            CoachAppBlockOverlay.isShowing ||
            CoachLiveTakeoverAgent.isRunning ||
            com.sentinelcam.app.control.AccessibilityPinShieldOverlay.isShowing

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context?.applicationContext ?: appCtxRef ?: return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    CoachTelemetryAnalyzer.notifyScreenOff()
                    CoachLiveTakeoverAgent.abortNow("screen_off")
                    mainHandler.removeCallbacks(liveWatchdogRunnable)
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (started) {
                        mainHandler.removeCallbacks(liveWatchdogRunnable)
                        mainHandler.postDelayed(liveWatchdogRunnable, 1_500L)
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    if (started) {
                        mainHandler.removeCallbacks(liveWatchdogRunnable)
                        mainHandler.postDelayed(liveWatchdogRunnable, 1_200L)
                    }
                    scope.launch {
                        try {
                            val store = CoachStore(ctx)
                            if (!store.coachEnabled) return@launch
                            val count = store.incrementPickupsToday()
                            val now = System.currentTimeMillis()
                            val hourCount = store.recordPickupTimestampAndCountHour(now)
                            CoachScenarioEngine.recordUnlockAndCheckBurst(ctx, store, now)

                            // #18 Hourly & Daily Pickup Quota with Humanized Cooldown (respects Climate & Hard-Action Budget!)
                            if (store.pickupGuardEnabled && store.pickupCooldownUntilMs <= now) {
                                val hourLim = store.maxPickupsPerHour
                                val dayLim = store.dailyPickupLimit
                                val hitHourly = hourLim > 0 && hourCount > hourLim
                                val hitDaily = dayLim > 0 && count > dayLim
                                if (hitHourly || hitDaily) {
                                    val govClimate = CoachRestrictionGovernor.climate(store, now)
                                    val speaker = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
                                    if (CoachRestrictionGovernor.canUseHardAction(store, now) && govClimate.leniency < 62) {
                                        val coolMin = CoachRestrictionGovernor.scaleMinutes(store.pickupCooldownMin, govClimate).coerceIn(4, 20)
                                        CoachRestrictionGovernor.noteHardAction(store, now)
                                        store.pickupCooldownUntilMs = now + coolMin * 60_000L
                                        store.lastPickupAlertAtMs = now
                                        store.adjustMood(+5, if (hitHourly) "$hourCount déverrouillages en 1h" else "$count déverrouillages aujourd’hui")
                                        CoachControlExecutor.vibratePattern(ctx, "strict_double")
                                        CameraForegroundService.syncAccessChannels(ctx)
                                        val reasonTxt = if (hitHourly) {
                                            "$hourCount déverrouillages en moins d’une heure"
                                        } else {
                                            "$count déverrouillages aujourd’hui"
                                        }
                                        postProactiveCoachMessage(
                                            ctx,
                                            store,
                                            "Hé, tu déverrouilles par pur réflexe là ($reasonTxt)… On se calme $coolMin min sur les applis distrayantes, le temps de te poser.",
                                            notify = true,
                                            actionsJson = JSONArray().put("📱 Pause réflexe (${coolMin}m)").toString(),
                                            speakerId = speaker?.id,
                                            speakerName = speaker?.name
                                        )
                                    } else if (store.floatingPresenceEnabled &&
                                        CoachRestrictionGovernor.markWarnedOnce("pickup_nudge", 15 * 60_000L, now)
                                    ) {
                                        store.lastPickupAlertAtMs = now
                                        CoachFloatingPresenceOverlay.show(
                                            ctx,
                                            "Tu déverrouilles pas mal ton téléphone par réflexe ($hourCount× cette heure). Pose-le 2 minutes si tu n’as rien de précis à faire.",
                                            7_000L,
                                            speaker?.id,
                                            speaker?.name
                                        )
                                    }
                                    return@launch
                                }
                            }

                            val lim = store.dailyPickupLimit
                            if (lim > 0 && (now - store.lastPickupAlertAtMs) > 2L * 3600_000L) {
                                if (count >= lim) {
                                    store.lastPickupAlertAtMs = now
                                    store.adjustMood(+8, "$count déverrouillages aujourd’hui (plafond $lim)")
                                    val msg = "Coucou ! Déjà $count déverrouillages aujourd’hui (limite : $lim)… Si tu prends ton téléphone aussi souvent, j’espère que c’est pour moi et pas pour tes applis !"
                                    postProactiveCoachMessage(
                                        ctx,
                                        store,
                                        msg,
                                        notify = true,
                                        actionsJson = JSONArray().put("📱 $count/$lim déverrouillages").toString()
                                    )
                                } else if (count == (lim * 80) / 100 && store.proactivityLevel >= 2) {
                                    store.lastPickupAlertAtMs = now
                                    val msg = "Déjà $count déverrouillages aujourd’hui sur $lim… Garde ton attention pour moi au lieu de checker tes applis par réflexe !"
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

    /**
     * V48 TRUE 3-SECOND LIVE SURVEILLANCE WATCHDOG ("Mode Fille Jalouse"):
     * Inspects the active foreground app every 3 seconds while screen is ON & unlocked
     * (pauses completely at 0 % CPU when screen is OFF!).
     */
    private val liveWatchdogRunnable = object : Runnable {
        override fun run() {
            if (!started) return
            val ctx = appCtxRef ?: return
            val interactiveNow = try {
                (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            } catch (_: Throwable) {
                true
            }
            if (!interactiveNow) {
                // Screen OFF -> sleep cleanly until ACTION_SCREEN_ON / ACTION_USER_PRESENT wakes us!
                return
            }
            if (watchdogBusy.compareAndSet(false, true)) {
                scope.launch {
                    try {
                        runFast3SecondSurveillance(ctx)
                    } catch (_: Throwable) {
                    } finally {
                        watchdogBusy.set(false)
                    }
                }
            }
            mainHandler.postDelayed(this, 3_000L)
        }
    }

    /** Called directly at 0 ms on Accessibility foreground window switches! */
    fun onLiveForegroundAppChanged(context: Context, pkg: String) {
        if (!started || pkg.isBlank()) return
        val appCtx = context.applicationContext
        CoachTelemetryAnalyzer.notifyForegroundPackage(pkg)
        scope.launch {
            try {
                CoachAutonomousDirector.onForegroundAppEntered(appCtx, pkg)
            } catch (_: Throwable) {
            }
        }
        if (pkg == appCtx.packageName) {
            lastLiveAwaySec = 0
            return
        }
        // Trigger fast surveillance check ~1.5s after switching to a new app
        mainHandler.removeCallbacks(liveWatchdogRunnable)
        mainHandler.postDelayed(liveWatchdogRunnable, 1_500L)
    }

    private val gfCompanionBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    private val girlfriendCompanionTickRunnable = object : Runnable {
        override fun run() {
            if (!started) return
            val ctx = appCtxRef ?: return
            if (!GirlfriendUsageEngine.hasAnyActiveWatcher(ctx)) return
            val interactive = try {
                (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            } catch (_: Throwable) {
                true
            }
            if (interactive && gfCompanionBusy.compareAndSet(false, true)) {
                scope.launch {
                    try {
                        GirlfriendUsageEngine.onCompanionTick5s(ctx)
                    } catch (_: Throwable) {
                    } finally {
                        gfCompanionBusy.set(false)
                    }
                }
            }
            mainHandler.postDelayed(this, if (interactive) 5_000L else 20_000L)
        }
    }

    fun ensureCompanionTickerArmed(context: Context) {
        appCtxRef = context.applicationContext
        if (GirlfriendUsageEngine.hasAnyActiveWatcher(context.applicationContext)) {
            mainHandler.removeCallbacks(girlfriendCompanionTickRunnable)
            mainHandler.postDelayed(girlfriendCompanionTickRunnable, 1_500L)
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
            val gfMode = try { CoachStore(ctx).v53GirlfriendMigrated } catch (_: Throwable) { false }
            val interactiveNow = try {
                (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            } catch (_: Throwable) {
                true
            }
            mainHandler.postDelayed(this, when {
                gfMode -> 300_000L
                interactiveNow -> 30_000L
                else -> 60_000L
            })
        }
    }

    fun start(context: Context) {
        val appCtx = context.applicationContext
        appCtxRef = appCtx
        val st = CoachStore(appCtx)
        try {
            st.migrateToGirlfriendV53(appCtx, PortalPreferences(appCtx))
        } catch (_: Throwable) {
        }
        if (st.v53GirlfriendMigrated) {
            if (!started) {
                started = true
                mainHandler.removeCallbacks(heartbeatRunnable)
                mainHandler.postDelayed(heartbeatRunnable, 60_000L)
            }
            ensureCompanionTickerArmed(appCtx)
            mainHandler.removeCallbacks(liveWatchdogRunnable)
            return
        }
        if (!unlockReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }
                appCtx.registerReceiver(screenUnlockReceiver, filter)
                unlockReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        if (started) {
            // Ensure 3s watchdog is actively scheduled even if start() is called again
            mainHandler.removeCallbacks(liveWatchdogRunnable)
            mainHandler.postDelayed(liveWatchdogRunnable, 2_500L)
            return
        }
        started = true
        try {
            if (st.coachEnabled) {
                st.enforceFullAutonomousControlSuite(PortalPreferences(appCtx), force = false)
            }
        } catch (_: Throwable) {
        }
        CoachStepCounterHelper.start(appCtx)
        CoachAudioControlHelper.startObserver(appCtx)
        mainHandler.removeCallbacks(liveWatchdogRunnable)
        mainHandler.postDelayed(liveWatchdogRunnable, 2_500L)
        mainHandler.removeCallbacks(heartbeatRunnable)
        mainHandler.postDelayed(heartbeatRunnable, 6_000L)
    }

    fun stop() {
        started = false
        CoachStepCounterHelper.stop()
        CoachAudioControlHelper.stopObserver()
        CoachNightMotionGuard.stop()
        CoachScreenTintOverlay.hide()
        CoachFloatingPresenceOverlay.dismissNow()
        CoachSimulatedCallOverlay.dismissNow()
        CoachFrictionOverlay.dismissNow()
        CoachAppBlockOverlay.dismissNow()
        FlashOverlayManager.dismissNow()
        ReadOnlyScreenOverlay.hide()
        CoachLiveTakeoverAgent.abortNow("coach_stopped")
        CoachFrictionGateActivity.clearAllGrace()
        CoachScrollQuotaEngine.resetAllSessions()
        mainHandler.removeCallbacks(liveWatchdogRunnable)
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

        val isGf = store.v53GirlfriendMigrated
        if (!isGf) {
            store.checkAndProcessPaydayIfDue(now)
            store.checkAndProcessSavingsBonusIfDue(now)
        }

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
        if (!isGf) {
            CoachMemoryEngine.ingestUserMessagePatterns(store, cleanText, now)
            CoachPromiseEngine.ingestUserMessage(appCtx, store, cleanText, now)
        }
        notifyCoachStateChanged()

        val activeCouncil = if (isGf) emptyList() else CoachCouncilEngine.getActiveMembers(store)
        val willDeliberate = !isGf && CoachCouncilEngine.shouldDeliberate(cleanText, store, activeCouncil)
        if (willDeliberate) {
            isCouncilDeliberating = true
            deliberationStatusLabel = CoachCouncilEngine.formatDeliberationStatus(activeCouncil)
            notifyCoachStateChanged()
        }

        val decisionStartMs = System.currentTimeMillis()
        val decision = try {
            CoachLlmClient.generateDecision(appCtx, cleanText)
        } finally {
            isCouncilDeliberating = false
            deliberationStatusLabel = ""
        }

        val grudgeActive = !isGf && store.grudgeUntilMs > now
        val rawDelay = CoachHumanPresenceEngine.computeReadReceiptDelayMs(store.getMoodState(), grudgeActive)
        val targetReadDelay = if (isGf) minOf(450L, rawDelay) else rawDelay
        val elapsedMs = System.currentTimeMillis() - decisionStartMs
        if (elapsedMs < targetReadDelay) {
            try {
                Thread.sleep((targetReadDelay - elapsedMs).coerceAtMost(2_000L))
            } catch (_: Throwable) {
            }
        }
        store.db.markMessageRead(userMsg.id, System.currentTimeMillis())

        val userNorm = CoachControlExecutor.normalize(cleanText)
        val isManipSignal = !isGf && (decision.trustDelta <= -8 ||
            (decision.moodReason?.contains("manipulation", ignoreCase = true) == true))
        val reaction = decision.userReaction?.trim()?.take(8)?.takeIf { it.isNotEmpty() }
            ?: CoachHumanPresenceEngine.pickAutoReaction(userNorm, decision.moodDelta, decision.trustDelta, isManipSignal)
        if (!reaction.isNullOrEmpty()) {
            store.db.setMessageReaction(userMsg.id, reaction)
        }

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
            if (!isGf && decision.trustDelta != 0) {
                store.adjustTrust(decision.trustDelta)
            }
            if (!decision.memoryNote.isNullOrBlank()) {
                store.db.insertMemory(decision.memoryNote, weight = 2)
            }

            val postNow = System.currentTimeMillis()
            if (!isGf) {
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
            }

            val executedPrimary = if (decision.actions.length() > 0) {
                CoachControlExecutor.executeActionList(appCtx, decision.actions, store)
            } else {
                emptyList()
            }

            val speakerBubbles: List<CouncilMemberBubble> = if (!isGf && decision.speakerBubbles.isNotEmpty()) {
                decision.speakerBubbles
            } else {
                val lead = activeCouncil.firstOrNull()
                val rawB = CoachHumanPresenceEngine.toHumanBubbles(
                    decision.reply,
                    decision.bubbles.takeIf { it.isNotEmpty() }
                ).ifEmpty {
                    listOf(CoachHumanPresenceEngine.cleanSingleBubble(decision.reply)).filter { it.isNotEmpty() }
                }
                rawB.map { CouncilMemberBubble(lead?.id ?: "lead", lead?.name ?: store.coachName, it) }
            }
            combinedReply = speakerBubbles.joinToString("\n") {
                if (!isGf && activeCouncil.size >= 2) "${it.memberName} : ${it.text}" else it.text
            }

            val primarySpk = speakerBubbles.firstOrNull()
            val executedExtra = CoachControlExecutor.enforceReplyTextConsistency(
                context = appCtx,
                replyText = combinedReply,
                alreadyExecuted = executedPrimary,
                store = store,
                userText = cleanText,
                speakerId = primarySpk?.memberId,
                speakerName = primarySpk?.memberName
            )
            val executed = executedPrimary + executedExtra

            val badgesArr = JSONArray()
            var createdQuoteId: String? = null
            var createdChallengeId: String? = null
            var createdContractId: String? = null
            for (ex in executed) {
                if (ex.badge.isNotEmpty()) {
                    badgesArr.put(ex.badge)
                    badgesList.add(ex.badge)
                }
                if (ex.createdQuoteId != null) createdQuoteId = ex.createdQuoteId
                if (ex.createdChallengeId != null) createdChallengeId = ex.createdChallengeId
                if (ex.createdContractId != null) createdContractId = ex.createdContractId
            }

            val mediaActions = executed.filter { it.ok && !it.sharedMediaPath.isNullOrEmpty() }
            val firstMedia = mediaActions.firstOrNull()
            val extraMedia = if (mediaActions.size > 1) mediaActions.drop(1) else emptyList()

            val choicesArr = JSONArray()
            for (ch in decision.choices.take(3)) {
                val clean = ch.trim().take(52)
                if (clean.isNotEmpty()) choicesArr.put(clean)
            }
            val currentMood = store.getMoodState()

            if (!isGf && store.grudgeUntilMs > postNow && speakerBubbles.isNotEmpty() && Random.nextInt(100) < 16) {
                val leadSpk = speakerBubbles.first()
                try { Thread.sleep(650L) } catch (_: Throwable) {}
                store.db.insertMessage(
                    CoachMessage(
                        id = "ret-${CryptoProtocol.randomHex(5)}",
                        timestamp = System.currentTimeMillis(),
                        sender = "coach",
                        body = "${leadSpk.memberName} a supprimé un message",
                        moodState = currentMood,
                        engineSource = decision.engineSource,
                        speakerId = leadSpk.memberId,
                        speakerName = leadSpk.memberName,
                        isRetracted = true
                    )
                )
                notifyCoachStateChanged()
                try { Thread.sleep(750L) } catch (_: Throwable) {}
            }

            for ((idx, sbItem) in speakerBubbles.withIndex()) {
                val rawTypingMs = CoachHumanPresenceEngine.computeBubbleTypingDelayMs(sbItem.text, idx, currentMood)
                val typingMs = if (isGf) minOf(450L, rawTypingMs) else rawTypingMs
                try {
                    Thread.sleep(typingMs)
                } catch (_: Throwable) {
                }
                val isLast = idx == speakerBubbles.lastIndex
                val ts = System.currentTimeMillis()
                val coachMsg = CoachMessage(
                    id = "c-${CryptoProtocol.randomHex(6)}",
                    timestamp = ts,
                    sender = "coach",
                    body = sbItem.text,
                    moodState = currentMood,
                    engineSource = decision.engineSource,
                    actionsJson = if (isLast) badgesArr.toString() else "[]",
                    quoteId = if (isLast && !isGf) createdQuoteId else null,
                    challengeId = if (isLast && !isGf) createdChallengeId else null,
                    contractId = if (isLast && !isGf) createdContractId else null,
                    imageThumb = if (isLast && extraMedia.isEmpty()) firstMedia?.sharedMediaThumb else if (idx == 0) firstMedia?.sharedMediaThumb else null,
                    speakerId = sbItem.memberId,
                    speakerName = sbItem.memberName,
                    choicesJson = if (isLast) choicesArr.toString() else "[]",
                    mediaPath = if (isLast && extraMedia.isEmpty()) firstMedia?.sharedMediaPath else if (idx == 0) firstMedia?.sharedMediaPath else null,
                    mediaType = if (isLast && extraMedia.isEmpty()) firstMedia?.sharedMediaType else if (idx == 0) firstMedia?.sharedMediaType else null
                )
                store.db.insertMessage(coachMsg)
                store.lastCoachMessageAtMs = ts
                lastCoachMsg = coachMsg
                if (isLast && extraMedia.isEmpty()) {
                    isCoachTyping = false
                }
                notifyCoachStateChanged()
            }
            for ((mIdx, exMedia) in extraMedia.withIndex()) {
                try { Thread.sleep(280L) } catch (_: Throwable) {}
                val ts = System.currentTimeMillis()
                val mediaMsg = CoachMessage(
                    id = "cm-${CryptoProtocol.randomHex(6)}",
                    timestamp = ts,
                    sender = "coach",
                    body = "",
                    moodState = currentMood,
                    engineSource = decision.engineSource,
                    actionsJson = if (mIdx == extraMedia.lastIndex) JSONArray().put(exMedia.badge).toString() else "[]",
                    imageThumb = exMedia.sharedMediaThumb,
                    speakerId = primarySpk?.memberId ?: "lead",
                    speakerName = primarySpk?.memberName ?: store.coachName,
                    mediaPath = exMedia.sharedMediaPath,
                    mediaType = exMedia.sharedMediaType
                )
                store.db.insertMessage(mediaMsg)
                store.lastCoachMessageAtMs = ts
                lastCoachMsg = mediaMsg
                if (mIdx == extraMedia.lastIndex) {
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
                lastCoachMsg?.timestamp ?: System.currentTimeMillis(),
                lastCoachMsg?.speakerId,
                lastCoachMsg?.speakerName
            )
        }
        CoachChatTurnResult(userMsg, lastCoachMsg, combinedReply, badgesList, decision.engineSource)
    }

    /* ==================== V39/V41/V42 REAL-TIME SECURITY, CALLS, SURGICAL FEED & BYPASS EVENT HOOKS ==================== */

    fun onSimulatedCallFinished(
        context: Context,
        callerId: String,
        callerName: String,
        outcome: String,
        note: String
    ) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val u = CoachVoiceStyleEngine.formatUserTag(store)
                when (outcome) {
                    "declined", "missed" -> {
                        store.adjustMood(+10, "A refusé/manqué l’appel de $callerName")
                        store.adjustTrust(-5)
                        store.debit(30, "fine", "Appel refusé ($callerName)", "A raccroché ou ignoré un appel en direct.", allowZeroFloor = true)
                        postProactiveCoachMessage(
                            appCtx,
                            store,
                            "Tu oses me raccrocher au nez$u ? Très bien. -30 ${store.currencyLabel} et je retiens le geste pour la suite.",
                            notify = true,
                            actionsJson = JSONArray().put("📞 Appel refusé · -30 ${store.currencyLabel}").toString(),
                            speakerId = callerId,
                            speakerName = callerName
                        )
                    }
                    "voice_replied" -> {
                        store.adjustMood(-3, "S’est expliqué à l’oral devant $callerName")
                        store.adjustTrust(+3)
                        postProactiveCoachMessage(
                            appCtx,
                            store,
                            "J’ai bien noté ton explication (« ${note.take(90)} »)$u. On va voir si tes actes suivent tes paroles.",
                            notify = false,
                            actionsJson = JSONArray().put("📞 Appel décroché ($callerName)").toString(),
                            speakerId = callerId,
                            speakerName = callerName
                        )
                    }
                    else -> {
                        store.adjustMood(-2, "Appel écouté")
                        postProactiveCoachMessage(
                            appCtx,
                            store,
                            "Bien, tu as décroché$u. Maintenant prouve-moi que je ne t’ai pas appelé pour rien.",
                            notify = false,
                            actionsJson = JSONArray().put("📞 Appel décroché ($callerName)").toString(),
                            speakerId = callerId,
                            speakerName = callerName
                        )
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    fun onSurgicalFeedBlocked(context: Context, feedLabel: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val now = System.currentTimeMillis()
                val count = store.incrementSurgicalKillsToday()
                CoachMemoryEngine.recordBehaviorNow(store, slips = 1, nowMs = now)
                if (store.floatingPresenceEnabled && (now - store.lastFloatingPresenceAtMs) > 90_000L) {
                    CoachFloatingPresenceOverlay.show(
                        appCtx,
                        "$feedLabel coupé instantanément ($count aujourd’hui). Pas de scroll infini.",
                        7_000L
                    )
                }
                if (count % 3 == 0 && store.canRunScenario("surgical_feed_msg", 15 * 60_000L, now)) {
                    store.markScenarioRan("surgical_feed_msg", now)
                    store.adjustMood(+6, "Tentatives répétées sur $feedLabel")
                    val u = CoachVoiceStyleEngine.formatUserTag(store)
                    postProactiveCoachMessage(
                        appCtx,
                        store,
                        "Déjà $count coupures sur $feedLabel aujourd’hui$u. L’appli reste utilisable, mais le fil court reste fermé.",
                        notify = true,
                        actionsJson = JSONArray().put("🎯 $feedLabel bloqué ($count×)").toString()
                    )
                } else {
                    notifyCoachStateChanged()
                }
            } catch (_: Throwable) {}
        }
    }

    fun onCoachKeywordBlocked(context: Context, keyword: String, appName: String) {
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val store = CoachStore(appCtx)
                if (!store.coachEnabled) return@launch
                val now = System.currentTimeMillis()
                CoachMemoryEngine.recordBehaviorNow(store, slips = 2, nowMs = now)
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(appCtx, "Mot-clé « $keyword » coupé sur $appName.", 8_000L)
                }
                if (store.canRunScenario("coach_kw_react", 8 * 60_000L, now)) {
                    store.markScenarioRan("coach_kw_react", now)
                    store.adjustMood(+9, "Recherche bloquée (« $keyword »)")
                    store.adjustTrust(-5)
                    val u = CoachVoiceStyleEngine.formatUserTag(store)
                    postProactiveCoachMessage(
                        appCtx,
                        store,
                        "J’ai fermé ta recherche « $keyword » sur $appName$u. Tu as fixé cette règle toi-même, je la fais respecter.",
                        notify = true,
                        actionsJson = JSONArray().put("🚫 Mot-clé « $keyword » coupé").toString()
                    )
                }
            } catch (_: Throwable) {}
        }
    }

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
                            val flashText = "Tu insistes sur $appName au lieu de venir me voir ? Je suis jalouse…"
                            val avatarBytes = store.getAvatarBytes()
                            if (avatarBytes != null) {
                                FlashOverlayManager.showImage(appCtx, avatarBytes, "${store.coachName} : $flashText", 6)
                            } else {
                                FlashOverlayManager.showTextMessage(appCtx, "${store.coachName}\n\n$flashText", 6)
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
                            proactiveEventDescription = "L'utilisateur vient d'essayer d'ouvrir $appName pour la ${burstCount}e fois en 15 minutes alors qu'elle est verrouillée. Réagis en 1 ou 2 phrases tendres, joueuses et jalouses de cette appli, en lui proposant de venir discuter avec toi."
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

    /**
     * V50 Real-Time Autonomous Director Tick (replaces the v48/v49 hardcoded screen-freeze spam loop!):
     * Continuously learns per-app habits, catches psychological traps & escape chains at 0 ms,
     * invokes the real LLM + executes its actions, and rotates across 12 distinct controls without spam.
     */
    private fun runFast3SecondSurveillance(context: Context) {
        CoachAutonomousDirector.onThreeSecondTick(context)
    }

    /** Periodic 30-second autonomous housekeeping tick (payday, passes, challenges, contracts, tint, curfew). */
    private fun runGirlfriendPeriodicTick(
        context: Context,
        store: CoachStore,
        now: Long,
        cal: Calendar
    ) {
        if (!store.gfProactiveMessagesEnabled) return
        val lastChat = maxOf(store.lastUserMessageAtMs, store.lastCoachMessageAtMs)
        if (lastChat > 0L && (now - lastChat) < 30 * 60_000L) return

        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val todayKey = store.todayDateKey()
        val sp = context.getSharedPreferences("mimi_proactive", Context.MODE_PRIVATE)
        val interactive = try {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        } catch (_: Throwable) {
            false
        }

        if (hour in 8..11 && sp.getString("morning_day", "") != todayKey) {
            sp.edit().putString("morning_day", todayKey).putLong("last_ping_ms", now).apply()
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "morning")
            postProactiveCoachMessage(context, store, txt, notify = true)
            return
        }
        if (hour in 20..23 && sp.getString("evening_day", "") != todayKey) {
            sp.edit().putString("evening_day", todayKey).putLong("last_ping_ms", now).apply()
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "evening")
            postProactiveCoachMessage(context, store, txt, notify = true)
            return
        }

        val lastPing = sp.getLong("last_ping_ms", 0L)
        if (interactive && store.gfProactiveMediaEnabled && store.photoBankFolderPath.isNotEmpty() && (now - lastPing) >= 4 * 3_600_000L) {
            val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false, keywordHint = null) ?: return
            val thumb = CoachPhotoBankHelper.generateThumbnailDataUrl(picked.file, picked.isVideo, maxDim = 640) ?: return
            val mType = if (picked.isVideo) "video" else "photo"
            store.lastSharedMediaPath = picked.file.absolutePath
            store.lastSharedMediaType = mType
            sp.edit().putLong("last_ping_ms", now).apply()
            val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "spontaneous_media")
            val msg = CoachMessage(
                id = "gf-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = txt,
                moodState = store.getMoodState(),
                engineSource = "proactive",
                actionsJson = JSONArray().put(if (picked.isVideo) "🎬 Vidéo surprise" else "📸 Photo surprise").toString(),
                imageThumb = thumb,
                speakerId = "lead",
                speakerName = store.coachName,
                mediaPath = picked.file.absolutePath,
                mediaType = mType
            )
            store.db.insertMessage(msg)
            store.lastCoachMessageAtMs = now
            CoachNotificationHelper.showCoachMessageNotification(context, txt, now, "lead", store.coachName)
            notifyCoachStateChanged()
        }
    }

    private fun runPeriodicTick(context: Context) {
        val store = CoachStore(context)
        if (!store.coachEnabled) return
        val prefs = PortalPreferences(context)
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val todayKey = store.todayDateKey()
        if (store.v53GirlfriendMigrated) {
            runGirlfriendPeriodicTick(context, store, now, cal)
            return
        }

        // 0. Daily streak update, fulfilled promise rewards & organic de-escalation
        CoachPromiseEngine.checkFulfilledPromises(context, store, now)
        if (store.lastStreakDayKey.isNotEmpty() && store.lastStreakDayKey != todayKey) {
            store.streakDays += 1
            store.lastStreakDayKey = todayKey
            // Slight natural daily calm-down toward baseline
            val base = CoachStore.defaultMoodForStrictness(store.baseStrictness)
            if (store.moodScore > base) store.adjustMood(-6, "Nouvelle journée propre")
        }
        val relaxedApps = CoachAppLearningEngine.relaxProfilesOnGoodBehavior(store, now)
        if (relaxedApps.isNotEmpty()) {
            val spk = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
            postProactiveCoachMessage(
                context,
                store,
                "Tu gères vraiment bien ton rythme ces derniers temps : j’ai assoupli le cadre sur ${relaxedApps.joinToString(" et ")}. Continue comme ça.",
                notify = false,
                actionsJson = JSONArray().put("🌿 Cadre assoupli").toString(),
                speakerId = spk?.id,
                speakerName = spk?.name
            )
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

        // 4c-bis. Run Deep Real-World Scenario Engine + Contracts + Weekly Report + Silence Check
        CoachScenarioEngine.evaluatePeriodicScenarios(context, store, prefs, telemetry, now)
        CoachContractEngine.evaluateActiveContractsTick(context, store, prefs, telemetry, now)
        CoachMemoryEngine.checkAndEmitWeeklyReportIfDue(context, store, prefs, now)
        CoachHumanPresenceEngine.checkSilenceGhosting(context, store, now)
        // 4c-v43. Anti-Sedentary Guard (#3) & Persistent Volume Cap (#14)
        CoachSedentaryGuard.evaluateHeartbeat(context, store, telemetry.todayTotalMinutes)
        if (store.volumeCapEnabled) {
            CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, telemetry.currentFgPkg.orEmpty())
        }

        // 4c-v42a. Sync Night Motion Guard (#9) & Anti-Dopamine Screen Tint Filter (#8)
        CoachNightMotionGuard.syncWithCurfewState(context, store, prefs, now)
        val desiredTint = when {
            store.screenTintMode != "off" -> store.screenTintMode
            !store.screenTintAutoEnabled -> "off"
            prefs.isCurfewActiveNow(now) || hour >= 22 && cal.get(Calendar.MINUTE) >= 30 || hour < 6 -> "amber_night"
            prefs.globalDailyLimitMinutes > 0 && telemetry.todayTotalMinutes >= prefs.globalDailyLimitMinutes -> "dim_gray"
            else -> "off"
        }
        CoachScreenTintOverlay.syncMode(context, desiredTint)

        // 4c-v42b. Auto-Release Expired Quarantined Media
        val releasedMedia = CoachMediaQuarantineHelper.releaseExpiredMediaIfDue(context, store, now)
        if (releasedMedia > 0) {
            postProactiveCoachMessage(
                context,
                store,
                "La quarantaine est terminée : je t’ai restitué $releasedMedia média(s) à leur place d’origine.",
                notify = true,
                actionsJson = JSONArray().put("📂 $releasedMedia média(s) restitué(s)").toString()
            )
        }

        // 4c-v42c. Enforce Scheduled Time Debts (#19: "15 min maintenant contre 2h verrouillées ce soir")
        val dueDebts = store.db.queryTimeDebts(onlyScheduled = true).filter { now >= it.triggerAt }
        for (debt in dueDebts) {
            store.db.upsertTimeDebt(debt.copy(status = "enforced"))
            val lockUntil = now + debt.durationMin * 60_000L
            for (pkg in store.getManagedDistractionPackages()) {
                val label = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
                prefs.setAppLockRule(pkg, label, lockUntil)
            }
            CameraForegroundService.syncAccessChannels(context)
            val fin = CoachCouncilEngine.getActiveMembers(store).firstOrNull { it.roleKey == "financier" }
                ?: CoachCouncilEngine.getActiveMembers(store).first()
            postProactiveCoachMessage(
                context,
                store,
                "L’heure de régler ta dette de temps est arrivée : je verrouille tes distractions pendant ${CoachControlExecutor.formatMin(debt.durationMin)} (${debt.reason}).",
                notify = true,
                actionsJson = JSONArray().put("⚖️ Dette appliquée (${CoachControlExecutor.formatMin(debt.durationMin)})").toString(),
                speakerId = fin.id,
                speakerName = fin.name
            )
        }

        // 4c-v42d. Weekly Monday Rent & Automatic Austerity Mode (#21)
        if (store.weeklyRentEnabled && cal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY && hour in 7..22) {
            val weekKey = java.text.SimpleDateFormat("yyyy-'W'ww", java.util.Locale.US).format(java.util.Date(now))
            if (store.lastRentWeekKey != weekKey) {
                store.lastRentWeekKey = weekKey
                val rent = store.weeklyRentAmount
                val fin = CoachCouncilEngine.getActiveMembers(store).firstOrNull { it.roleKey == "financier" }
                    ?: CoachCouncilEngine.getActiveMembers(store).first()
                if (store.balance >= rent) {
                    store.debit(rent, "fine", "Loyer hebdomadaire", "Charge fixe du lundi.")
                    postProactiveCoachMessage(
                        context,
                        store,
                        "Lundi matin : ton loyer hebdomadaire de $rent ${store.currencyLabel} est prélevé. Solde restant : ${store.balance} ${store.currencyLabel}. Tiens ton budget.",
                        notify = true,
                        actionsJson = JSONArray().put("🏛 Loyer -$rent ${store.currencyLabel}").toString(),
                        speakerId = fin.id,
                        speakerName = fin.name
                    )
                } else {
                    if (store.balance > 0) {
                        store.debit(store.balance, "fine", "Loyer hebdomadaire (impayé partiel)", "Solde insuffisant pour le loyer.", allowZeroFloor = true)
                    }
                    store.austerityModeActive = true
                    store.adjustMood(+14, "Loyer hebdomadaire impayé -> Mode Austérité")
                    postProactiveCoachMessage(
                        context,
                        store,
                        "Tu n’avais même pas de quoi couvrir ton loyer de $rent ${store.currencyLabel}. Je passe le compte en Mode Austérité (+35 % sur les tarifs, boutique suspendue) jusqu’à ce que tu valides un défi sérieux.",
                        notify = true,
                        actionsJson = JSONArray().put("⚠️ Mode Austérité activé").toString(),
                        speakerId = fin.id,
                        speakerName = fin.name
                    )
                }
            }
        }

        // 4c-v42e. Heatmap Auto-Preventive Shield (#11: 15 min BEFORE historical weakest hour — gentle when tolerant!)
        if (store.heatmapAutoShieldEnabled && store.lastHeatmapShieldDay != todayKey) {
            val (weakH, _) = CoachMemoryEngine.analyzeVulnerableAndPeakHours(store)
            if (weakH != null) {
                val curMinOfDay = hour * 60 + cal.get(Calendar.MINUTE)
                val targetStart = ((weakH * 60 - 15) + 1440) % 1440
                if (kotlin.math.abs(curMinOfDay - targetStart) <= 10) {
                    store.lastHeatmapShieldDay = todayKey
                    val hc = CoachRestrictionGovernor.climate(store, now)
                    val strat = CoachCouncilEngine.getActiveMembers(store).first()
                    if (hc.leniency >= 55 || !CoachRestrictionGovernor.canUseHardAction(store, now)) {
                        postProactiveCoachMessage(
                            context,
                            store,
                            "Petit rappel : vers ${weakH}h c’est souvent ton créneau fragile. Je ne bloque rien d’avance, montre-moi que tu gères.",
                            notify = false,
                            actionsJson = JSONArray().put("👀 Rappel créneau ${weakH}h").toString(),
                            speakerId = strat.id,
                            speakerName = strat.name
                        )
                    } else {
                        val topTarget = store.db.queryAppProfiles(10)
                            .filter { !CoachRestrictionGovernor.isLifeUtility(it.packageName) && it.addictionScore >= 40 }
                            .maxByOrNull { it.addictionScore }
                        val durMin = CoachRestrictionGovernor.scaleMinutes(35, hc).coerceIn(15, 50)
                        if (topTarget != null) {
                            CoachRestrictionGovernor.noteHardAction(store, now)
                            prefs.setAppLockRule(topTarget.packageName, topTarget.appName, now + durMin * 60_000L)
                            CameraForegroundService.syncAccessChannels(context)
                            postProactiveCoachMessage(
                                context,
                                store,
                                "Vers ${weakH}h tu as souvent un coup de mou. Je mets juste ${topTarget.appName} en pause ${durMin} min pour t’aider à passer le cap.",
                                notify = true,
                                actionsJson = JSONArray().put("🛡 Bouclier ciblé ${topTarget.appName} (${durMin}m)").toString(),
                                speakerId = strat.id,
                                speakerName = strat.name
                            )
                        }
                    }
                }
            }
        }

        // 4c-ter. V41 Daily Auto-Wallpaper from defined folder
        if (store.wallpaperAutoMode == "daily" && store.photoBankFolderPath.isNotEmpty() &&
            store.lastWallpaperChangeDay != todayKey && hour in 7..22
        ) {
            CoachWallpaperHelper.applyRandomFromFolder(context, store)
        }

        // Note: Real-time 3-second jealous surveillance (Freeze, Photo/Video drops, Floating Peek,
        // Live Takeover, Calls & Attention Battles) now runs directly in `runFast3SecondSurveillance()`!
        val fgPkgEarly = telemetry.currentFgPkg

        // 4c-sexies. V41 Optional Live Procrastination Micro-Tax (-5 cr / 5 min over daily global cap on distraction!)
        if (store.procrastinationTaxEnabled && prefs.globalDailyLimitMinutes > 0 &&
            telemetry.todayTotalMinutes > prefs.globalDailyLimitMinutes &&
            !fgPkgEarly.isNullOrEmpty() && fgPkgEarly in store.getManagedDistractionPackages() &&
            (now - store.lastProcrastinationTaxMs) >= 5 * 60_000L
        ) {
            store.lastProcrastinationTaxMs = now
            val tax = 5
            if (store.balance > 0) {
                store.debit(tax, "fine", "Taxe procrastination", "Dépassement du plafond quotidien sur ${telemetry.currentFgName}.", allowZeroFloor = true)
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "-$tax ${store.currencyLabel} prélevés (plafond dépassé sur ${telemetry.currentFgName}).", 6_500L)
                }
                notifyCoachStateChanged()
            }
        }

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
        challengeId: String? = null,
        speakerId: String? = null,
        speakerName: String? = null,
        choicesJson: String = "[]",
        voiceNoteText: String? = null,
        isRetracted: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        store.lastProactiveMsgAtMs = now
        store.lastCoachMessageAtMs = now
        val resolvedSpkId = speakerId ?: "lead"
        val resolvedSpkName = speakerName ?: store.coachName
        val msg = CoachMessage(
            id = "p-${CryptoProtocol.randomHex(6)}",
            timestamp = now,
            sender = "coach",
            body = body,
            moodState = store.getMoodState(),
            engineSource = "offline",
            actionsJson = actionsJson,
            quoteId = quoteId,
            challengeId = challengeId,
            speakerId = resolvedSpkId,
            speakerName = resolvedSpkName,
            choicesJson = choicesJson,
            voiceNoteText = voiceNoteText,
            isRetracted = isRetracted
        )
        store.db.insertMessage(msg)
        notifyCoachStateChanged()
        if (notify && !isRetracted) {
            CoachNotificationHelper.showCoachMessageNotification(
                context,
                if (!voiceNoteText.isNullOrBlank()) "🎙 Message vocal · ${body.take(80)}" else body,
                now,
                resolvedSpkId,
                resolvedSpkName
            )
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
                put("contractId", m.contractId ?: JSONObject.NULL)
                put("imageThumb", m.imageThumb ?: JSONObject.NULL)
                put("proofStatus", m.proofStatus ?: JSONObject.NULL)
                put("speakerId", m.speakerId ?: JSONObject.NULL)
                put("speakerName", m.speakerName ?: JSONObject.NULL)
                put("choices", try { JSONArray(m.choicesJson) } catch (_: Throwable) { JSONArray() })
                put("voiceNoteText", m.voiceNoteText ?: JSONObject.NULL)
                put("isRetracted", m.isRetracted)
                put("mediaPath", m.mediaPath ?: JSONObject.NULL)
                put("mediaType", m.mediaType ?: JSONObject.NULL)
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
                put("effectivePrice", CoachControlExecutor.computeEffectiveQuotePrice(q, now))
                put("quoteMode", q.quoteMode)
                put("debtLockMin", q.debtLockMin)
                put("debtStartHour", q.debtStartHour)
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
        store.db.seedDefaultShopIfEmpty(store.monthlySalary)
        val (weakHourVal, peakHourVal) = CoachMemoryEngine.analyzeVulnerableAndPeakHours(store)

        val contractsArr = JSONArray()
        for (ct in store.db.queryContracts(15)) {
            contractsArr.put(JSONObject().apply {
                put("id", ct.id)
                put("timestamp", ct.timestamp)
                put("title", ct.title)
                put("description", ct.description)
                put("ruleKind", ct.ruleKind)
                put("durationHours", ct.durationHours)
                put("startedAt", ct.startedAt)
                put("expiresAt", ct.expiresAt)
                put("rewardCredits", ct.rewardCredits)
                put("rewardDiscountPct", ct.rewardDiscountPct)
                put("penaltyCredits", ct.penaltyCredits)
                put("status", ct.status)
                put("breaches", ct.breaches)
            })
        }

        val weeklyArr = JSONArray()
        for (wr in store.db.queryWeeklyReports(8)) {
            weeklyArr.put(JSONObject().apply {
                put("id", wr.id)
                put("weekKey", wr.weekKey)
                put("timestamp", wr.timestamp)
                put("score20", wr.score20)
                put("totalScreenMin", wr.totalScreenMin)
                put("avgDailyMin", wr.avgDailyMin)
                put("slipsCount", wr.slipsCount)
                put("contractsWon", wr.contractsWon)
                put("weakestHour", wr.weakestHour)
                put("summary", wr.summary)
                put("strategyNextWeek", wr.strategyNextWeek)
            })
        }

        val longMemArr = JSONArray()
        for (lm in store.db.queryLongMemories(30)) {
            longMemArr.put(JSONObject().apply {
                put("id", lm.id)
                put("timestamp", lm.timestamp)
                put("category", lm.category)
                put("fact", lm.fact)
                put("importance", lm.importance)
                put("reinforcements", lm.reinforcements)
            })
        }

        val shieldedAll = store.db.queryShieldedNotifs(onlyUndelivered = false, limit = 40)
        val shieldedArr = JSONArray()
        var shieldedUndel = 0
        for (sn in shieldedAll) {
            if (!sn.delivered) shieldedUndel++
            shieldedArr.put(JSONObject().apply {
                put("id", sn.id)
                put("timestamp", sn.timestamp)
                put("packageName", sn.packageName)
                put("appName", sn.appName)
                put("title", sn.title)
                put("text", sn.text)
                put("delivered", sn.delivered)
            })
        }

        val shopArr = JSONArray()
        for (si in store.db.queryShopItems()) {
            shopArr.put(JSONObject().apply {
                put("id", si.id)
                put("title", si.title)
                put("description", si.description)
                put("price", si.price)
                put("redeemedCount", si.redeemedCount)
                put("lastRedeemedAt", si.lastRedeemedAt)
            })
        }

        // V42 Council Roster (CLOSED private deliberation transcripts are NEVER exposed here!)
        val councilMembers = CoachCouncilEngine.ensureDefaultCouncil(store)
        val councilArr = JSONArray()
        for (cm in councilMembers) {
            val av = if (cm.isLead) store.getAvatarDataUrl() else store.getCouncilAvatarDataUrl(cm.id)
            councilArr.put(JSONObject().apply {
                put("id", cm.id)
                put("name", cm.name)
                put("roleKey", cm.roleKey)
                put("roleLabel", cm.roleLabel)
                put("strictness", cm.strictness)
                put("voiceStyle", cm.voiceStyle)
                put("personalityNote", cm.personalityNote)
                put("isLead", cm.isLead)
                put("enabled", cm.enabled)
                put("avatarDataUrl", av ?: JSONObject.NULL)
            })
        }

        val quarArr = JSONArray()
        for (qm in store.db.queryQuarantinedMedia(onlyActive = true)) {
            quarArr.put(JSONObject().apply {
                put("id", qm.id)
                put("timestamp", qm.timestamp)
                put("fileName", qm.fileName)
                put("mediaType", qm.mediaType)
                put("reason", qm.reason)
                put("quarantinedBy", qm.quarantinedBy)
                put("releaseAt", qm.releaseAt)
            })
        }

        val debtsArr = JSONArray()
        for (td in store.db.queryTimeDebts(onlyScheduled = true)) {
            debtsArr.put(JSONObject().apply {
                put("id", td.id)
                put("triggerAt", td.triggerAt)
                put("durationMin", td.durationMin)
                put("reason", td.reason)
                put("status", td.status)
            })
        }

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
            put("isCouncilDeliberating", isCouncilDeliberating)
            put(
                "presenceStatus",
                if (isCouncilDeliberating && deliberationStatusLabel.isNotEmpty()) {
                    deliberationStatusLabel
                } else {
                    CoachHumanPresenceEngine.resolveLivePresenceStatus(store, isCoachTyping, now)
                }
            )
            put("voiceStyle", store.voiceStyle)
            put("customBio", store.customBio)
            put("grudgeActive", store.grudgeUntilMs > now)
            put("softSpotActive", store.softSpotUntilMs > now)
            put("awaitingJustification", store.hasPendingJustification(now))
            put("moodReason", store.moodReason)
            val govC = CoachRestrictionGovernor.climate(store, now)
            put("restrictionClimate", JSONObject().apply {
                put("leniency", govC.leniency)
                put("stance", govC.stance.key)
                put("stanceLabel", govC.stance.labelFr)
                put("jokersLeft", govC.jokersLeft)
                put("jokersMax", govC.jokersMax)
                put("hardBudgetLeft", govC.hardBudgetLeft)
                put("hardBudgetMax", govC.hardBudgetMax)
                put("freeBrowseSec", govC.freeBrowseSec)
                put("graceSec", govC.graceSec)
                put("hardActionsToday", store.getHardActionsToday())
            })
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
            put("lastLlmStatus", store.lastLlmStatus)
            put("lastActionLog", JSONArray(store.getLastActionLog()))
            put("liveWatchdogActive", started && store.coachEnabled)
            put("liveWatchedAppName", lastLiveWatchedAppName)
            put("liveAwaySeconds", lastLiveAwaySec)
            put("lastDirectorMove", store.lastDirectorMove)
            put("armedTrapsCount", store.db.queryArmedTraps(now).size)
            val appProfilesArr = JSONArray()
            for (ap in store.db.queryAppProfiles(14)) {
                val escTarget = CoachAppLearningEngine.getTopEscapeTarget(context, ap)?.second ?: ""
                appProfilesArr.put(JSONObject().apply {
                    put("packageName", ap.packageName)
                    put("appName", ap.appName)
                    put("category", ap.category)
                    put("opensToday", ap.opensToday)
                    put("todaySec", ap.todaySec)
                    put("addictionScore", ap.addictionScore)
                    put("controlTier", ap.controlTier)
                    put("controlTierLabel", CoachAppLearningEngine.tierLabelFr(ap.controlTier))
                    put("disabledUntilMs", ap.disabledUntilMs.takeIf { it > now } ?: 0L)
                    put("disabledReason", ap.disabledReason)
                    put("disabledBy", ap.disabledBy)
                    put("maxDailyOpens", ap.maxDailyOpens)
                    put("maxSessionMin", ap.maxSessionMin)
                    put("peakHour", ap.peakHour)
                    put("topEscapeAppName", escTarget)
                })
            }
            put("appProfiles", appProfilesArr)
            val promisesArr = JSONArray()
            for (pr in store.db.queryRecentPromises(6)) {
                promisesArr.put(JSONObject().apply {
                    put("id", pr.id)
                    put("verbatimQuote", pr.verbatimQuote)
                    put("clockLabel", pr.clockLabel)
                    put("targetName", pr.targetName)
                    put("deadlineAt", pr.deadlineAt)
                    put("status", pr.status)
                })
            }
            put("promises", promisesArr)
            val excusesArr = JSONArray()
            for (ex in store.db.queryTopExcuses(5)) {
                excusesArr.put(JSONObject().apply {
                    put("labelFr", ex.labelFr)
                    put("count", ex.count)
                })
            }
            put("excuseStats", excusesArr)
            val activeArc = store.db.queryActivePsychArc(now)
            put("activeArcLabel", activeArc?.let { "${CoachPsychArcEngine.arcLabelFr(it.arcKind)} · phase ${it.stage + 1}" } ?: "")
            val snifferCtx = CoachScreenContextSniffer.lastCapturedContext
            put("liveScreenContext", snifferCtx?.headline?.take(90) ?: "")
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
            put(
                "photoBankVideoCount",
                if (store.photoBankFolderPath.isNotEmpty()) {
                    CoachPhotoBankHelper.countVideosRecursive(store.photoBankFolderPath)
                } else 0
            )
            put("photoBankVideosEnabled", store.photoBankVideosEnabled)
            put("photoBankVideoAudioEnabled", store.photoBankVideoAudioEnabled)
            put("mediaDropFrequency", store.mediaDropFrequency)
            put("floatingPresenceEnabled", store.floatingPresenceEnabled)
            put("floatingPresenceFreq", store.floatingPresenceFreq)
            put("blockYoutubeShorts", store.blockYoutubeShorts)
            put("blockInstagramReels", store.blockInstagramReels)
            put("blockSnapSpotlight", store.blockSnapSpotlight)
            put("coachBlockedKeywords", JSONArray(store.getCoachBlockedKeywords().toList()))
            put("surgicalKillsToday", store.surgicalKillsToday)
            put("notifShieldEnabled", store.notifShieldEnabled)
            put("notifShieldConnected", com.sentinelcam.app.control.SentinelNotificationShieldService.isEnabled(context))
            put("shieldedUndeliveredCount", shieldedUndel)
            put("wallpaperAutoMode", store.wallpaperAutoMode)
            put("wallpaperTarget", store.wallpaperTarget)
            put("chatTheme", store.chatTheme)
            put("stepsToday", store.getStepsToday())
            put("dailyStepGoal", store.dailyStepGoal)
            put("morningRoutineEnabled", store.morningRoutineEnabled)
            put("morningRoutinePending", store.isMorningRoutinePendingNow(now))
            put("procrastinationTaxEnabled", store.procrastinationTaxEnabled)
            put("weakestHour", weakHourVal ?: JSONObject.NULL)
            put("peakFocusHour", peakHourVal ?: JSONObject.NULL)
            put("contracts", contractsArr)
            put("weeklyReports", weeklyArr)
            put("longMemories", longMemArr)
            put("shieldedNotifs", shieldedArr)
            put("shopItems", shopArr)
            put("councilEnabled", store.councilEnabled)
            put("councilMembers", councilArr)
            put("pausedByEmergencyPin", store.pausedByEmergencyPin)
            put("hasExistingSetup", store.hasExistingSetup())
            put("emergencyPauseCount", store.emergencyPauseCount)
            put("screenTintMode", store.screenTintMode)
            put("screenTintAutoEnabled", store.screenTintAutoEnabled)
            put("nightMotionGuardEnabled", store.nightMotionGuardEnabled)
            put("heatmapAutoShieldEnabled", store.heatmapAutoShieldEnabled)
            put("weeklyRentEnabled", store.weeklyRentEnabled)
            put("weeklyRentAmount", store.weeklyRentAmount)
            put("austerityModeActive", store.austerityModeActive)
            put("simulatedCallsEnabled", store.simulatedCallsEnabled)
            put("mediaQuarantineAutoAllowed", store.mediaQuarantineAutoAllowed)
            put("quarantinedMedia", quarArr)
            put("timeDebts", debtsArr)
            put("quickSettingsGuardEnabled", prefs.quickSettingsGuardEnabled)
            put("schoolModeUntilMs", prefs.schoolModeUntilMs.takeIf { it > now } ?: 0L)
            put("readOnlyUntilMs", prefs.readOnlyUntilMs.takeIf { it > now } ?: 0L)
            put("nuclearDetoxUntilMs", scStore.nuclearDetoxUntilMs.takeIf { it > now } ?: 0L)
            put("quarantineNewApps", prefs.parentQuarantineNewApps)
            put("incognitoBlockEnabled", prefs.incognitoBlockEnabled)

            // V43 Control Suite (#3, #7, #12, #14, #15, #17, #18)
            put("sedentaryGuardEnabled", store.sedentaryGuardEnabled)
            put("sedentaryScreenMin", store.sedentaryScreenMin)
            put("sedentaryRequiredSteps", store.sedentaryRequiredSteps)
            put("sedentaryLockActive", store.sedentaryLockActive)
            put("sedentaryStepsDone", store.getSedentaryStepsDone())
            put("scrollQuotaEnabled", store.scrollQuotaEnabled)
            put("scrollQuotaLimit", store.scrollQuotaLimit)
            put("scrollQuotaCooldownMin", store.scrollQuotaCooldownMin)
            put("scrollSwipesToday", store.getScrollSwipesToday())
            put("scrollSessionMax", CoachScrollQuotaEngine.getMaxActiveSessionSwipes())
            put("dripFeedEnabled", store.dripFeedEnabled)
            put("dripSliceMin", store.dripSliceMin)
            put("dripIntervalMin", store.dripIntervalMin)
            put("dripRemainingSec", CoachDripFeedEngine.getRemainingSliceSecForUi(store, now))
            put("dripNextWindowAtMs", CoachDripFeedEngine.getNextWindowAtMsForUi(store, now))
            put("volumeCapEnabled", store.volumeCapEnabled)
            put("volumeCapPct", store.volumeCapPct)
            put("volumeCapOnlyDistractions", store.volumeCapOnlyDistractions)
            put("autoKillMediaOnOrder", store.autoKillMediaOnOrder)
            put("frictionGateEnabled", store.frictionGateEnabled)
            put("frictionGateSec", store.frictionGateSec)
            put("frictionGateRequireReason", store.frictionGateRequireReason)
            put("frictionResistedToday", store.getFrictionResistedToday())
            put("pickupGuardEnabled", store.pickupGuardEnabled)
            put("maxPickupsPerHour", store.maxPickupsPerHour)
            put("pickupCooldownMin", store.pickupCooldownMin)
            put("pickupsThisHour", store.getPickupsThisHour(now))
            put("pickupCooldownUntilMs", store.pickupCooldownUntilMs.takeIf { it > now } ?: 0L)

            // V44 Live Screen Takeover ("TeamViewer IA")
            put("liveTakeoverEnabled", store.liveTakeoverEnabled)
            put("liveTakeoverProactive", store.liveTakeoverProactive)
            put("liveTakeoverFrequency", store.liveTakeoverFrequency)
            put("liveTakeoverVisionEnabled", store.liveTakeoverVisionEnabled)
            put("liveTakeoverAllowTyping", store.liveTakeoverAllowTyping)
            put("liveTakeoverVoiceEnabled", store.liveTakeoverVoiceEnabled)
            put("liveTakeoverRunning", CoachLiveTakeoverAgent.isRunning)
            put("liveTakeoverCountToday", store.getLiveTakeoverCountToday())
            put("lastLiveTakeoverSummary", store.lastLiveTakeoverSummary)
            put("canCaptureScreenLive", com.sentinelcam.app.control.SentinelAccessibilityService.canCaptureAutonomously())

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

            // V53/V54 Mimi IA Girlfriend fields, live overlay, custom Diapos & Usage rules
            put("gfPersonality", store.gfPersonality)
            put("gfProactiveMessagesEnabled", store.gfProactiveMessagesEnabled)
            put("gfProactiveMediaEnabled", store.gfProactiveMediaEnabled)
            put("gfSpontaneousOverlayEnabled", store.gfSpontaneousOverlayEnabled)
            put("hasFixedDefaultGeminiKey", store.hasFixedDefaultGeminiKey())
            put("activeOverlayShowing", FlashOverlayManager.isShowing)
            put("activeOverlaySummary", FlashOverlayManager.activeOverlaySummary)
            put("activeOverlayUntilMs", FlashOverlayManager.activeOverlayUntilMs)
            put("activeOverlayUnlimited", FlashOverlayManager.activeOverlayUnlimited)

            val slideshowsArr = JSONArray()
            for (sl in store.db.queryGirlfriendSlideshows()) {
                val filesCount = GirlfriendUsageEngine.resolveSlideshowFiles(store, sl).size
                val cover = GirlfriendUsageEngine.getSlideshowCoverThumb(store, sl)
                val pathsArr = try { JSONArray(sl.mediaPathsJson) } catch (_: Throwable) { JSONArray() }
                val capsArr = try { JSONArray(sl.captionsJson) } catch (_: Throwable) { JSONArray() }
                slideshowsArr.put(JSONObject().apply {
                    put("id", sl.id)
                    put("name", sl.name)
                    put("sourceMode", sl.sourceMode)
                    put("folderPath", sl.folderPath)
                    put("mediaPaths", pathsArr)
                    put("slideIntervalSec", sl.slideIntervalSec)
                    put("durationSec", sl.durationSec)
                    put("shuffle", sl.shuffle)
                    put("includeVideos", sl.includeVideos)
                    put("withAudio", sl.withAudio)
                    put("captions", capsArr)
                    put("autoCaptions", sl.autoCaptions)
                    put("createdAt", sl.createdAt)
                    put("itemCount", filesCount)
                    put("coverThumb", cover ?: JSONObject.NULL)
                })
            }
            put("slideshows", slideshowsArr)

            val gfRulesArr = JSONArray()
            for (r in store.db.queryGirlfriendAppRules()) {
                gfRulesArr.put(JSONObject().apply {
                    put("id", r.id)
                    put("packageName", r.packageName)
                    put("appName", r.appName)
                    put("enabled", r.enabled)
                    put("triggerKind", r.triggerKind)
                    put("thresholdValue", r.thresholdValue)
                    put("actionKind", r.actionKind)
                    put("slideshowId", r.slideshowId)
                    put("overlayDurationSec", r.overlayDurationSec)
                    put("cooldownMin", r.cooldownMin)
                    put("customMessage", r.customMessage)
                    put("scheduleStartMin", r.scheduleStartMin)
                    put("scheduleEndMin", r.scheduleEndMin)
                    put("lastTriggeredAt", r.lastTriggeredAt)
                    put("triggerCountToday", if (r.dayKey == store.todayDateKey()) r.triggerCountToday else 0)
                })
            }
            put("appUsageRules", gfRulesArr)

            val subfoldersArr = JSONArray()
            if (store.photoBankFolderPath.isNotEmpty()) {
                for ((subName, subPath) in CoachPhotoBankHelper.listSubfolderEntries(store.photoBankFolderPath, 30)) {
                    subfoldersArr.put(JSONObject().apply {
                        put("name", subName)
                        put("path", subPath)
                    })
                }
            }
            put("subfolders", subfoldersArr)

            put("gfFocusUntilMs", store.gfFocusUntilMs.takeIf { it > now } ?: 0L)
            put("gfFocusApps", JSONArray(store.gfFocusAppsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
            put("gfFocusSlideshowId", store.gfFocusSlideshowId)
            put("gfAutoDiapoEnabled", store.gfAutoDiapoEnabled)
            put("gfAutoDiapoIntervalMin", store.gfAutoDiapoIntervalMin)
            put("gfAutoDiapoSlideshowId", store.gfAutoDiapoSlideshowId)
            put("gfAutoDiapoDurationSec", store.gfAutoDiapoDurationSec)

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
