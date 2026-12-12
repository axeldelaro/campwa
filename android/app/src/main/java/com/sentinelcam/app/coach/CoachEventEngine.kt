package com.sentinelcam.app.coach

import android.content.Context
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

    @Volatile
    private var started = false
    private var appCtxRef: Context? = null

    private val recentBlockedBurst = ConcurrentHashMap<String, MutableList<Long>>()
    private var lastLateNightAlertMs: Long = 0L

    fun addStateListener(listener: () -> Unit) {
        stateListeners.add(listener)
    }

    fun removeStateListener(listener: () -> Unit) {
        stateListeners.remove(listener)
    }

    fun notifyCoachStateChanged() {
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
        appCtxRef = context.applicationContext
        if (started) return
        started = true
        mainHandler.removeCallbacks(heartbeatRunnable)
        mainHandler.postDelayed(heartbeatRunnable, 8_000L)
    }

    fun stop() {
        started = false
        mainHandler.removeCallbacks(heartbeatRunnable)
    }

    /**
     * Central SMS Turn Processor: saves user message, calls LLM waterfall / Offline Brain,
     * executes every validated action on Android, saves coach message, and emits live UI refresh.
     */
    fun handleUserMessage(
        context: Context,
        rawUserText: String,
        notifyReply: Boolean = false
    ): CoachChatTurnResult {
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
            engineSource = "user"
        )
        store.db.insertMessage(userMsg)
        notifyCoachStateChanged()

        val decision = CoachLlmClient.generateDecision(appCtx, cleanText)

        // If offline brain already executed a direct quote/challenge confirmation, don't duplicate
        if (decision.engineSource == "offline_handled") {
            notifyCoachStateChanged()
            val lastCoach = store.db.queryRecentMessages(3).lastOrNull { it.sender == "coach" }
            return CoachChatTurnResult(userMsg, lastCoach, lastCoach?.body.orEmpty(), emptyList(), "offline")
        }

        if (decision.moodDelta != 0 || !decision.moodReason.isNullOrBlank()) {
            store.adjustMood(decision.moodDelta, decision.moodReason)
        }
        if (!decision.memoryNote.isNullOrBlank()) {
            store.db.insertMemory(decision.memoryNote, weight = 2)
        }

        val executed = if (decision.actions.length() > 0) {
            CoachControlExecutor.executeActionList(appCtx, decision.actions, store)
        } else {
            emptyList()
        }

        val badgesArr = JSONArray()
        val badgesList = ArrayList<String>()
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

        val coachMsg = CoachMessage(
            id = "c-${CryptoProtocol.randomHex(6)}",
            timestamp = System.currentTimeMillis(),
            sender = "coach",
            body = decision.reply,
            moodState = store.getMoodState(),
            engineSource = decision.engineSource,
            actionsJson = badgesArr.toString(),
            quoteId = createdQuoteId,
            challengeId = createdChallengeId
        )
        store.db.insertMessage(coachMsg)
        notifyCoachStateChanged()

        if (notifyReply && decision.reply.isNotEmpty()) {
            CoachNotificationHelper.showCoachMessageNotification(appCtx, decision.reply, coachMsg.timestamp)
        }
        return CoachChatTurnResult(userMsg, coachMsg, decision.reply, badgesList, decision.engineSource)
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
                        store.adjustMood(+14, "Tentative répétée sur $appName pendant un défi")
                        val txt = CoachOfflineBrain.generateProactiveEventMessage(store, "challenge_failed", appName)
                        postProactiveCoachMessage(appCtx, store, txt, notify = true)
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
        if (!interactive) return

        // 5. Late-night distraction patrol (after 23:15 if user sits on a distraction app)
        if ((hour >= 23 || hour < 5) && (now - lastLateNightAlertMs) > 40 * 60_000L) {
            val fg = ScreenTimeHelper.detectCurrentForegroundPackage(context)
            if (!fg.isNullOrEmpty() && (fg in store.getManagedDistractionPackages() ||
                    ScreenTimeHelper.getAppCategoryForPackage(context, fg) in setOf("social", "video", "games"))
            ) {
                lastLateNightAlertMs = now
                val label = ScreenTimeHelper.resolveAppName(context.packageManager, fg)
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
            put("moodReason", store.moodReason)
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
