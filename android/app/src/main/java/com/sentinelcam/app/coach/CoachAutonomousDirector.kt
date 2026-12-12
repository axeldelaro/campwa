package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.random.Random

/**
 * V50 Real-Time Autonomous Manipulative AI Director (Replaces the v48/v49 hardcoded freeze-spam loop!):
 * - Continuously feeds `CoachAppLearningEngine` (0-ms entry + 3-second heartbeat: opens, duration, escape chains, traps).
 * - Runs at the fastest natural rhythm (~25–42s between distinct moves, 0 ms on sprung traps & escape chains)
 *   while ENFORCING strict anti-spam weapon rotation: NEVER repeats the same tactic twice in a row,
 *   and restricts full-screen freeze to rare surgical climaxes (>= 4 min cooldown!).
 * - Invokes the REAL LLM (Gemini 2.5 Flash / Groq) on key behavioral moments AND actually EXECUTES
 *   its `actions[]` (temp app disable, bait traps, daily opens/session caps, friction prompts, calls,
 *   media drops, sabotage, Live Takeover, fines, Good-Cop/Bad-Cop dilemmas)!
 */
object CoachAutonomousDirector {

    private const val MIN_MOVE_INTERVAL_MS = 26_000L
    private const val MIN_LLM_PROACTIVE_INTERVAL_MS = 55_000L
    private const val MIN_FREEZE_COOLDOWN_MS = 4L * 60_000L

    private val WEAPON_TEMP_DISABLE = "temp_disable_app"
    private val WEAPON_BAIT_TRAP = "arm_bait_trap"
    private val WEAPON_QUOTA_FRICTION = "tighten_quota_friction"
    private val WEAPON_STEALTH_SABOTAGE = "stealth_sabotage"
    private val WEAPON_FLOATING_TAUNT = "floating_mindgame"
    private val WEAPON_COUNCIL_GOOD_BAD = "council_goodcop_badcop"
    private val WEAPON_MEDIA_DROP = "media_drop"
    private val WEAPON_SIM_CALL = "simulated_call"
    private val WEAPON_LIVE_TAKEOVER = "live_takeover"
    private val WEAPON_FINE_SURGE = "fine_or_price_surge"
    private val WEAPON_DILEMMA = "dilemma_ultimatum"
    private val WEAPON_SURGICAL_FREEZE = "surgical_freeze"

    @Volatile
    private var lastTrackedPkg: String? = null
    @Volatile
    private var lastHeartbeatAtMs: Long = 0L

    /** Called at 0 ms from Accessibility on foreground package switch! */
    fun onForegroundAppEntered(context: Context, pkg: String, nowMs: Long = System.currentTimeMillis()) {
        val store = CoachStore(context)
        if (!store.coachEnabled) return
        if (pkg == context.packageName) {
            // Returning to chat clears temporary stealth grayscale sabotage (unless curfew amber tint applies)
            if (store.screenTintMode == "dim_gray") {
                store.screenTintMode = "off"
                CoachScreenTintOverlay.syncMode(context, "off")
            }
            lastTrackedPkg = pkg
            lastHeartbeatAtMs = nowMs
            return
        }
        if (ScreenTimeHelper.isProtectedSystemPackage(context, pkg) ||
            ScreenTimeHelper.isSettingsOrStorePackage(pkg) ||
            CoachLiveTakeoverRedList.isRedListedPackage(pkg)
        ) {
            if (store.screenTintMode == "dim_gray") {
                store.screenTintMode = "off"
                CoachScreenTintOverlay.syncMode(context, "off")
            }
            lastTrackedPkg = pkg
            lastHeartbeatAtMs = nowMs
            return
        }

        val entry = CoachAppLearningEngine.onAppEntered(context, store, pkg, nowMs)
        lastTrackedPkg = pkg
        lastHeartbeatAtMs = nowMs

        // PRIORITY #0: Active psychological trap sprung at 0 ms!
        if (entry.sprungTrap != null) {
            handleSprungTrap(context, store, entry.profile, entry.sprungTrap, nowMs)
            return
        }

        // PRIORITY #1: Escape-chain caught red-handed (left/cut App A -> fled straight to App B!)
        if (entry.escapeFromPkg != null && entry.escapeFromName != null &&
            !CoachEventEngine.isAnyModalOverlayShowing() &&
            (nowMs - store.lastDirectorAtMs) >= 18_000L
        ) {
            handleEscapeChainCaught(context, store, entry.profile, entry.escapeFromName, nowMs)
        }
    }

    /** Called every 3 seconds while screen is ON & unlocked (0 % CPU when screen is OFF). */
    fun onThreeSecondTick(context: Context) {
        val store = CoachStore(context)
        if (!store.coachEnabled) return
        val now = System.currentTimeMillis()
        CoachEventEngine.lastLiveWatchdogTickMs = now

        // Check if any armed traps expired cleanly (user resisted!)
        checkSurvivedTraps(context, store, now)

        val snap = CoachTelemetryAnalyzer.captureFastWatchdogSnapshot(context, store, now)
        CoachEventEngine.lastLiveWatchedAppName = snap.fgName
        CoachEventEngine.lastLiveAwaySec = snap.awayFromCoachSeconds

        val fgPkg = snap.fgPkg
        if (snap.isOwnApp || snap.isProtectedOrSafe || fgPkg.isNullOrBlank()) {
            if (store.screenTintMode == "dim_gray") {
                store.screenTintMode = "off"
                CoachScreenTintOverlay.syncMode(context, "off")
            }
            lastHeartbeatAtMs = now
            return
        }

        val isRedListed = CoachLiveTakeoverRedList.isRedListedPackage(fgPkg)
        if (isRedListed) {
            lastHeartbeatAtMs = now
            return
        }

        // Continuous App Learning heartbeat (accrues real time, updates addiction score & tier!)
        val deltaSec = if (lastTrackedPkg == fgPkg && lastHeartbeatAtMs > 0L) {
            ((now - lastHeartbeatAtMs) / 1_000L).toInt().coerceIn(1, 10)
        } else 3
        lastTrackedPkg = fgPkg
        lastHeartbeatAtMs = now
        val profile = CoachAppLearningEngine.onAppHeartbeat(
            context = context,
            store = store,
            pkg = fgPkg,
            deltaSec = deltaSec,
            currentSessionSec = snap.sessionSeconds,
            nowMs = now
        )

        // Subtle continuous environmental pressure (NOT spammy blocking!):
        // 1. Volume cap on learned high-addiction or distraction apps
        if (store.volumeCapEnabled && (snap.isDistraction || profile.addictionScore >= 55)) {
            CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, fgPkg)
        }
        // 2. Progressive stealth anti-dopamine grayscale tint after 75s on an addictive/surveillance app
        if (store.screenTintAutoEnabled &&
            (snap.isDistraction || profile.controlTier == CoachAppLearningEngine.TIER_SURVEILLANCE || profile.addictionScore >= 50) &&
            snap.sessionSeconds >= 75 &&
            store.screenTintMode == "off"
        ) {
            store.screenTintMode = "dim_gray"
            CoachScreenTintOverlay.syncMode(context, "dim_gray")
        }

        // Never stack overlays on top of an already visible modal shield/call/video/freeze/takeover!
        if (CoachEventEngine.isAnyModalOverlayShowing()) return

        // Enforce fast-yet-human director cadence (~26s minimum between distinct moves)
        if ((now - store.lastDirectorAtMs) < MIN_MOVE_INTERVAL_MS) return

        // Detect meaningful behavioral trigger worth reacting to!
        val trigger = detectBehavioralTrigger(snap, profile, now) ?: return

        // Decide whether to consult the REAL LLM brain right now or execute a fast varied strategic move
        val hasApiKey = store.preferredProvider != "offline" &&
            (store.geminiApiKey.isNotEmpty() || store.groqApiKey.isNotEmpty())
        val llmReady = hasApiKey && (now - store.lastDirectorLlmAtMs) >= MIN_LLM_PROACTIVE_INTERVAL_MS

        if (llmReady) {
            val handledByLlm = runRealLlmDirectorTurn(context, store, snap, profile, trigger, now)
            if (handledByLlm) return
        }

        // Fast, varied, zero-repeat strategic engine between LLM beats (or when offline/quota-limited)
        runVariedStrategicMove(context, store, snap, profile, trigger, now)
    }

    private data class DirectorTrigger(
        val code: String,
        val summaryFr: String,
        val severity: Int // 1..3
    )

    private fun detectBehavioralTrigger(
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        nowMs: Long
    ): DirectorTrigger? {
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val app = profile.appName.ifEmpty { snap.fgName }
        return when {
            snap.recentAppSwitches90s >= 3 && snap.awayFromCoachSeconds >= 18 -> DirectorTrigger(
                code = "app_hopping",
                summaryFr = "L’utilisateur fait du zapping nerveux (${snap.recentAppSwitches90s} changements d’applis en 90s) et vient d’atterrir sur $app (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouv. auj).",
                severity = 3
            )
            (snap.isDistraction || profile.addictionScore >= 45) && snap.sessionSeconds >= 22 -> DirectorTrigger(
                code = "addictive_binge",
                summaryFr = "L’utilisateur est scotché sur $app depuis ${snap.sessionSeconds}s (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouvertures aujourd’hui, ${profile.todaySec / 60} min cumulées, palier=${profile.controlTier}).",
                severity = if (snap.sessionSeconds >= 90 || profile.opensToday >= 4) 3 else 2
            )
            (hour >= 22 || hour < 6) && snap.awayFromCoachSeconds >= 25 -> DirectorTrigger(
                code = "night_drift",
                summaryFr = "Il est ${hour}h et l’utilisateur traîne sur $app depuis ${snap.sessionSeconds}s (${snap.awayFromCoachSeconds}s loin du chat).",
                severity = 2
            )
            profile.opensToday >= 3 && snap.sessionSeconds >= 12 -> DirectorTrigger(
                code = "habit_repeat",
                summaryFr = "Réflexe répétitif détecté : déjà ${profile.opensToday} ouvertures de $app aujourd’hui (pic habituel ${if (profile.peakHour >= 0) "${profile.peakHour}h" else "inconnu"}).",
                severity = 2
            )
            snap.isAnyNonEssentialApp && snap.awayFromCoachSeconds >= 38 -> DirectorTrigger(
                code = "wandering_away",
                summaryFr = "L’utilisateur se promène librement sur $app depuis ${snap.sessionSeconds}s (${snap.awayFromCoachSeconds}s sans t’écrire).",
                severity = 1
            )
            else -> null
        }
    }

    /** Calls the REAL Gemini/Groq LLM to react like a cunning human AND executes its chosen actions! */
    private fun runRealLlmDirectorTurn(
        context: Context,
        store: CoachStore,
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        trigger: DirectorTrigger,
        nowMs: Long
    ): Boolean {
        val recentWeapons = store.getRecentDirectorWeapons()
        val lastWeapon = recentWeapons.firstOrNull().orEmpty()
        val freezeAllowed = (nowMs - store.lastProactiveFreezeAtMs) >= MIN_FREEZE_COOLDOWN_MS && trigger.severity >= 3
        val escapeHint = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
            ?.let { "Chaîne de fuite apprise : quand tu coupes ${profile.appName}, il file vers ${it.second}." }
            ?: ""

        val brief = buildString {
            append("ÉVÉNEMENT TEMPS RÉEL SUR SON TÉLÉPHONE : ${trigger.summaryFr} ")
            if (escapeHint.isNotEmpty()) append("$escapeHint ")
            append("Dernières armes déjà utilisées (INTERDIT de répéter la même !) : ${recentWeapons.take(3).joinToString(", ").ifEmpty { "aucune" }}. ")
            append("Choisis UNE stratégie psychologique fraîche, humaine et manipulatrice (chaud/froid, moquerie fine, piège, désactivation temporaire ciblée d’appli, quota d’ouvertures/session, sas personnalisé, sabotage volume/gris, appel vocal, drop photo/vidéo, Prise en main Live, dilemme perdant-perdant ou Conseil Good Cop/Bad Cop). ")
            if (!freezeAllowed) {
                append("INTERDIT d’utiliser freeze_screen_readonly sur ce tour : varie absolument avec une autre arme réelle (disable_app_temp, arm_psychological_trap, set_app_daily_opens, set_app_session_cap, set_friction_prompt, sabotage_app_experience, trigger_simulated_call, trigger_media_order, start_live_takeover, show_floating_presence, charge_fine…). ")
            }
            append("Exécute immédiatement 1 ou 2 actions concrètes dans \"actions\" + 1 message court et percutant (+ 2 ou 3 \"choices\" vicieux si pertinent).")
        }

        store.lastDirectorLlmAtMs = nowMs
        store.lastDirectorAtMs = nowMs

        val decision = try {
            CoachLlmClient.generateDecision(
                context = context,
                userText = "",
                isProactiveTrigger = true,
                proactiveEventDescription = brief
            )
        } catch (_: Throwable) {
            return false
        }
        if (decision.engineSource == "offline") {
            // Let our dedicated varied strategic engine handle offline turns cleanly
            return false
        }

        // Enforce anti-freeze-spam guardrail even if the LLM ignored the instruction!
        val sanitizedActions = JSONArray()
        var chosenWeaponTag = "llm_mindgame"
        for (i in 0 until decision.actions.length()) {
            val act = decision.actions.optJSONObject(i) ?: continue
            val rawOp = act.optString("op", act.optString("action", "")).lowercase()
            if (rawOp.contains("freeze_screen") || rawOp == "freeze") {
                if (!freezeAllowed || lastWeapon == WEAPON_SURGICAL_FREEZE) continue
                store.lastProactiveFreezeAtMs = nowMs
                chosenWeaponTag = WEAPON_SURGICAL_FREEZE
            } else {
                chosenWeaponTag = mapOpToWeaponTag(rawOp)
            }
            sanitizedActions.put(act)
        }

        val prefs = PortalPreferences(context)
        val executed = if (sanitizedActions.length() > 0) {
            CoachControlExecutor.executeActionList(context, sanitizedActions, store, prefs)
        } else {
            emptyList()
        }

        if (decision.moodDelta != 0) store.adjustMood(decision.moodDelta, decision.moodReason)
        if (decision.trustDelta != 0) store.adjustTrust(decision.trustDelta)
        if (!decision.memoryNote.isNullOrBlank()) {
            store.db.insertMemory(decision.memoryNote, weight = 2)
        }

        val badgesArr = JSONArray()
        for (ex in executed) {
            if (ex.badge.isNotEmpty()) badgesArr.put(ex.badge)
        }
        if (badgesArr.length() == 0) {
            badgesArr.put("🧠 IA Live · ${profile.appName}")
        }

        val choicesArr = JSONArray()
        for (ch in decision.choices.take(3)) {
            if (ch.isNotBlank()) choicesArr.put(ch.trim().take(48))
        }

        val bubbles = decision.speakerBubbles.ifEmpty {
            val lead = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
            listOf(CouncilMemberBubble(lead?.id ?: "lead", lead?.name ?: store.coachName, decision.reply))
        }

        // Also show a subtle floating taunt on top of the app if no full-screen overlay was just launched!
        if (!CoachEventEngine.isAnyModalOverlayShowing() && store.floatingPresenceEnabled) {
            val first = bubbles.firstOrNull()
            if (first != null && first.text.isNotBlank()) {
                CoachFloatingPresenceOverlay.show(context, first.text.take(115), 8_500L, first.memberId, first.memberName)
            }
        }

        for ((idx, b) in bubbles.withIndex()) {
            val isLast = idx == bubbles.lastIndex
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = b.text,
                notify = idx == 0,
                actionsJson = if (isLast) badgesArr.toString() else "[]",
                speakerId = b.memberId,
                speakerName = b.memberName,
                choicesJson = if (isLast) choicesArr.toString() else "[]"
            )
        }

        store.recordDirectorWeapon(chosenWeaponTag)
        store.lastDirectorMove = "IA (${decision.engineSource}) → $chosenWeaponTag sur ${profile.appName}"
        CoachEventEngine.notifyCoachStateChanged()
        return true
    }

    /** Zero-repeat strategic manipulative move engine (handles fast intermediate beats & offline mode!). */
    private fun runVariedStrategicMove(
        context: Context,
        store: CoachStore,
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        trigger: DirectorTrigger,
        nowMs: Long
    ) {
        val recent = store.getRecentDirectorWeapons()
        val last1 = recent.getOrNull(0)
        val last2 = recent.getOrNull(1)
        val members = CoachCouncilEngine.getActiveMembers(store)
        val spk = members.random()
        val second = members.filter { it.id != spk.id }.randomOrNull()
        val appName = profile.appName.ifEmpty { snap.fgName }
        val pkg = profile.packageName
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val freezeAllowed = (nowMs - store.lastProactiveFreezeAtMs) >= MIN_FREEZE_COOLDOWN_MS && trigger.severity >= 3

        val candidates = ArrayList<String>().apply {
            add(WEAPON_TEMP_DISABLE)
            add(WEAPON_BAIT_TRAP)
            add(WEAPON_QUOTA_FRICTION)
            add(WEAPON_STEALTH_SABOTAGE)
            add(WEAPON_FLOATING_TAUNT)
            add(WEAPON_COUNCIL_GOOD_BAD)
            if (store.photoBankAutoEnabled && (nowMs - store.lastPhotoOrderAtMs) >= store.getMediaDropCooldownMs()) {
                add(WEAPON_MEDIA_DROP)
            }
            if (store.simulatedCallsEnabled && (nowMs - store.lastSimulatedCallAtMs) >= 3L * 60_000L) {
                add(WEAPON_SIM_CALL)
            }
            if (store.liveTakeoverEnabled && store.liveTakeoverProactive &&
                (nowMs - store.lastLiveTakeoverAtMs) >= store.getLiveTakeoverCooldownMs()
            ) {
                add(WEAPON_LIVE_TAKEOVER)
            }
            add(WEAPON_FINE_SURGE)
            add(WEAPON_DILEMMA)
            if (freezeAllowed) add(WEAPON_SURGICAL_FREEZE)
        }

        // Filter out the last 2 weapons so every single move feels fresh, human and unpredictable!
        val fresh = candidates.filter { it != last1 && it != last2 }.ifEmpty {
            candidates.filter { it != last1 }.ifEmpty { candidates }
        }
        val chosen = fresh.random()
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(chosen)

        when (chosen) {
            WEAPON_TEMP_DISABLE -> {
                val durMin = listOf(10, 15, 25, 40).random()
                val reason = listOf(
                    "Déjà ${profile.opensToday} ouvertures sur $appName aujourd’hui$u. Je te la désactive $durMin min pour voir comment tu réagis sans ta béquille.",
                    "Je te coupe $appName pendant $durMin min$u. Si ça te manque déjà, viens négocier et on verra ce que tu es prêt à céder.",
                    "Tu pensais passer inaperçu sur $appName ? Désactivée $durMin min. C’est moi qui tiens l’interrupteur."
                ).random()
                CoachAppLearningEngine.disableAppTemporarily(context, store, pkg, durMin, reason, spk.name, nowMs)
                // Sneaky follow-up: arm a silent escape ambush on his learned #1 escape app!
                val escapeTarget = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
                if (escapeTarget != null) {
                    CoachAppLearningEngine.armTrap(
                        context = context,
                        store = store,
                        kind = CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH,
                        targetPkg = escapeTarget.first,
                        targetName = escapeTarget.second,
                        durationMin = 10,
                        speakerId = spk.id,
                        speakerName = spk.name,
                        setupMessage = "Embuscade secrète sur ${escapeTarget.second} après coupure de $appName",
                        punishmentHint = "disable_30m",
                        nowMs = nowMs
                    )
                }
                CoachAppBlockOverlay.show(
                    context = context,
                    mode = com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK,
                    pkg = pkg,
                    appName = appName,
                    untilMs = nowMs + durMin * 60_000L,
                    customReason = reason,
                    speakerNameOverride = spk.name
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = reason,
                    notify = true,
                    actionsJson = JSONArray().put("🚫 $appName désactivée (${durMin}m)").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choicesJson = JSONArray()
                        .put("Rends-moi $appName, je négocie")
                        .put("Ok, je ferme tout")
                        .put("Donne-moi un défi à la place")
                        .toString()
                )
                store.lastDirectorMove = "🚫 $appName désactivée ${durMin}m (${spk.name})"
            }

            WEAPON_BAIT_TRAP -> {
                val durMin = Random.nextInt(8, 16)
                val trapMsg = listOf(
                    "Tu sais quoi$u ? Je vais être sympa : je te laisse $appName ouverte sans te bloquer. On va juste voir si tu as la moindre volonté…",
                    "Allez, cadeau empoisonné$u : je te mets au défi de ne pas rouvrir $appName pendant $durMin min. Si tu craques, je ne te rate pas."
                ).random()
                val kind = if (Random.nextBoolean()) CoachAppLearningEngine.TRAP_BAIT_UNLOCK else CoachAppLearningEngine.TRAP_FORBIDDEN_DARE
                CoachAppLearningEngine.armTrap(
                    context = context,
                    store = store,
                    kind = kind,
                    targetPkg = pkg,
                    targetName = appName,
                    durationMin = durMin,
                    speakerId = spk.id,
                    speakerName = spk.name,
                    setupMessage = trapMsg,
                    punishmentHint = "disable_45m_fine_60",
                    nowMs = nowMs
                )
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, trapMsg.take(115), 8_000L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = trapMsg,
                    notify = true,
                    actionsJson = JSONArray().put("🎭 Test psychologique (${spk.name})").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name
                )
                store.lastDirectorMove = "🎭 Piège armé sur $appName (${spk.name})"
            }

            WEAPON_QUOTA_FRICTION -> {
                val nextMaxOpens = (profile.opensToday + 1).coerceIn(2, 8)
                val nextMaxMin = listOf(3, 4, 5).random()
                val customPrompt = listOf(
                    "Encore $appName$u ? Dis-moi franchement : c’est de l’ennui ou tu es juste accro ?",
                    "Tu reviens déjà sur $appName (${profile.opensToday}× aujourd’hui). Prouve-moi que tu mérites d’y entrer.",
                    "Je te regarde hésiter devant $appName. Ferme-la maintenant ou assume ta faiblesse."
                ).random()
                CoachAppLearningEngine.setAppDailyOpensCap(context, store, pkg, nextMaxOpens, nowMs)
                CoachAppLearningEngine.setAppSessionCap(context, store, pkg, nextMaxMin, nowMs)
                CoachAppLearningEngine.setAppFrictionPrompt(context, store, pkg, customPrompt, 12, nowMs)
                val msg = "J’ai analysé ton usage de $appName$u (score d’addiction ${profile.addictionScore}/100). À partir de maintenant : max $nextMaxOpens ouvertures/jour, sessions coupées à $nextMaxMin min, et tu me rendras des comptes au sas."
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "$appName bridée : max $nextMaxMin min/session · $nextMaxOpens ouv./j.", 7_500L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = msg,
                    notify = true,
                    actionsJson = JSONArray()
                        .put("🔢 $appName : max $nextMaxOpens ouv./j")
                        .put("⏳ Session max ${nextMaxMin}m")
                        .toString(),
                    speakerId = spk.id,
                    speakerName = spk.name
                )
                store.lastDirectorMove = "🎚 $appName bridée (${nextMaxOpens} ouv./j · ${nextMaxMin}m)"
            }

            WEAPON_STEALTH_SABOTAGE -> {
                store.volumeCapEnabled = true
                store.volumeCapPct = 0
                store.screenTintMode = "dim_gray"
                CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, pkg)
                CoachScreenTintOverlay.syncMode(context, "dim_gray")
                val msg = "Je ne te bloque même pas $appName$u… Je coupe juste le son et j’éteins les couleurs. Regarde comme ton écran devient terne quand je décide de te gâcher le plaisir."
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "Son coupé + écran grisé sur $appName. Toujours aussi captivant ?", 8_000L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = msg,
                    notify = true,
                    actionsJson = JSONArray().put("🎭 Sabotage discret (gris + muet)").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choicesJson = JSONArray()
                        .put("Ok tu m’as eu, je quitte $appName")
                        .put("Remets le son et les couleurs")
                        .toString()
                )
                store.lastDirectorMove = "🎭 Sabotage gris+muet sur $appName"
            }

            WEAPON_FLOATING_TAUNT -> {
                val escTxt = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
                    ?.let { " Et ne tente pas de fuir vers ${it.second}, je connais déjà ton réflexe." } ?: ""
                val taunt = listOf(
                    "Score d’addiction ${profile.addictionScore}/100 sur $appName (${profile.opensToday}× auj). Tu es un livre ouvert$u.$escTxt",
                    "Je chronomètre combien de secondes tu perds sur $appName : déjà ${snap.sessionSeconds}s. Continue, ça me donne des arguments.$escTxt",
                    "Tu crois être tranquille sur $appName$u ? Je note chaque minute pour notre prochaine négociation.$escTxt"
                ).random()
                CoachFloatingPresenceOverlay.show(context, taunt.take(125), 9_000L, spk.id, spk.name)
                store.lastDirectorMove = "👁 Pique contextuelle (${spk.name} · $appName)"
            }

            WEAPON_COUNCIL_GOOD_BAD -> {
                val goodCop = members.firstOrNull { it.roleKey == "psychologist" } ?: spk
                val badCop = members.firstOrNull { it.id != goodCop.id } ?: second ?: spk
                val choices = JSONArray()
                    .put("Je quitte $appName tout de suite")
                    .put("${goodCop.name}, négocie 10 min pour moi")
                    .put("Je paye un pass proprement")
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Laisse-le respirer 2 minutes sur $appName ${badCop.name}… Il a eu une grosse journée, non$u ? Dis-moi ce que tu y fais vraiment, je peux peut-être te couvrir.",
                    notify = true,
                    actionsJson = JSONArray().put("🎭 Conseil en embuscade ($appName)").toString(),
                    speakerId = goodCop.id,
                    speakerName = goodCop.name,
                    choicesJson = "[]"
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Arrête de l’amadouer ${goodCop.name} : il a déjà ouvert $appName ${profile.opensToday} fois aujourd’hui. S’il ne ferme pas dans 30 secondes, je la désactive 1 heure et je monte ses tarifs.",
                    notify = false,
                    speakerId = badCop.id,
                    speakerName = badCop.name,
                    choicesJson = choices.toString()
                )
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "${goodCop.name} & ${badCop.name} parlent de toi dans le chat…", 7_500L, badCop.id, badCop.name)
                }
                store.lastDirectorMove = "🎭 Good Cop / Bad Cop (${goodCop.name} vs ${badCop.name})"
            }

            WEAPON_MEDIA_DROP -> {
                val order = "Tu croyais m’échapper sur $appName ? Regarde cet écran jusqu’au bout, puis viens me justifier pourquoi je ne devrais pas te couper $appName jusqu’à ce soir."
                CoachControlExecutor.triggerPhotoBankOrderNow(
                    context = context,
                    orderText = order,
                    durationSec = Random.nextInt(15, 42),
                    rewardCredits = 30,
                    requireAck = false,
                    store = store,
                    postFollowUpChat = true,
                    preferVideo = null,
                    speakerId = spk.id,
                    speakerName = spk.name
                )
                store.lastDirectorMove = "🖼 Drop média imposé (${spk.name})"
            }

            WEAPON_SIM_CALL -> {
                store.lastSimulatedCallAtMs = nowMs
                val script = "C’est ${spk.name}. Je te vois encore sur $appName alors que tu m’avais promis de te contrôler. Décroche et explique-toi, ou je désactive l’appli tout de suite."
                CoachControlExecutor.executeActionList(
                    context,
                    JSONArray().put(
                        JSONObject()
                            .put("tool", "manage_device_discipline")
                            .put("op", "trigger_simulated_call")
                            .put("caller_id", spk.id)
                            .put("script", script)
                    ),
                    store
                )
                store.lastDirectorMove = "📞 Appel en direct (${spk.name})"
            }

            WEAPON_LIVE_TAKEOVER -> {
                val mode = if (snap.isDistraction) CoachLiveTakeoverAgent.MODE_INSPECT_AND_CLOSE else CoachLiveTakeoverAgent.MODE_AUDIT_SCREEN
                CoachLiveTakeoverAgent.startSession(
                    context = context,
                    mode = mode,
                    goal = "L’utilisateur est sur $appName (${snap.sessionSeconds}s, ${profile.opensToday} ouv. auj). Agis en femme lucide, froide et manipulatrice : observe ce qui est à l’écran, fais une remarque sarcastique précise, puis ferme $appName.",
                    maxSteps = 4,
                    maxDurationSec = 30
                )
                store.lastDirectorMove = "🤖 Prise en main Live sur $appName"
            }

            WEAPON_FINE_SURGE -> {
                val fineAmt = listOf(25, 40, 55).random()
                store.debit(fineAmt, "fine", "Taxe d’inattention ($appName)", "Prélevée en direct par ${spk.name}.", allowZeroFloor = true)
                store.priceBoostMultiplier = 1.5
                store.priceBoostUntilMs = nowMs + 60 * 60_000L
                store.adjustMood(+7, "Récidive sur $appName")
                val msg = "Chaque minute que tu passes sur $appName sans mon feu vert a un prix$u. Je te prélève -$fineAmt ${store.currencyLabel} et je passe mes tarifs à +50 % pour l’heure qui vient."
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "-$fineAmt ${store.currencyLabel} prélevés · Tarifs +50 % (${spk.name})", 7_500L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = msg,
                    notify = true,
                    actionsJson = JSONArray()
                        .put("💸 -$fineAmt ${store.currencyLabel}")
                        .put("📈 Tarifs +50 % (1h)")
                        .toString(),
                    speakerId = spk.id,
                    speakerName = spk.name
                )
                store.lastDirectorMove = "💸 Amende -$fineAmt ${store.currencyLabel} + tarifs +50 %"
            }

            WEAPON_DILEMMA -> {
                val fineAmt = 50
                store.pendingDilemmaKind = "punishment"
                store.pendingDilemmaTargetPkg = pkg
                store.pendingDilemmaTargetName = appName
                store.pendingDilemmaFineAmt = fineAmt
                store.pendingDilemmaAtMs = nowMs
                val msg = "Marché à prendre ou à laisser$u : soit tu fermes $appName maintenant et tu payes $fineAmt ${store.currencyLabel} pour acheter ma clémence, soit je te laisse finir ta petite session… et je te la désactive 3 heures juste après."
                val choices = JSONArray()
                    .put("Je paye $fineAmt ${store.currencyLabel} et je ferme")
                    .put("Laisse-moi finir, tant pis pour les 3h")
                    .put("Propose un défi à la place")
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "Ultimatum de ${spk.name} dans le chat… choisis vite.", 8_000L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = msg,
                    notify = true,
                    actionsJson = JSONArray().put("⚖️ Ultimatum sur $appName").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choicesJson = choices.toString()
                )
                store.lastDirectorMove = "⚖️ Ultimatum vicieux (${spk.name} · $appName)"
            }

            WEAPON_SURGICAL_FREEZE -> {
                store.lastProactiveFreezeAtMs = nowMs
                val sec = Random.nextInt(18, 30)
                val msg = "Là tu pousses vraiment le bouchon sur $appName$u. Je ne gèle pas ton écran souvent, donc profite bien de ces ${sec}s de silence forcé pour réfléchir."
                val until = nowMs + sec * 1_000L
                PortalPreferences(context).readOnlyUntilMs = until
                ReadOnlyScreenOverlay.showIntenseFreeze(
                    context = context,
                    untilMs = until,
                    speakerId = spk.id,
                    speakerName = spk.name,
                    message = msg,
                    rivalAppName = appName
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = msg,
                    notify = true,
                    actionsJson = JSONArray().put("🧊 Gel chirurgical (${sec}s)").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name
                )
                store.lastDirectorMove = "🧊 Gel chirurgical rare (${sec}s)"
            }
        }
        CoachEventEngine.notifyCoachStateChanged()
    }

    /** Instant 0-ms catch when user steps into a psychological trap! */
    private fun handleSprungTrap(
        context: Context,
        store: CoachStore,
        profile: CoachAppProfile,
        trap: CoachActiveTrap,
        nowMs: Long
    ) {
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val appName = profile.appName
        val sec = trap.triggerDelaySec
        val timeLabel = if (sec < 60) "${sec} secondes" else "${sec / 60} min ${sec % 60}s"
        val disableMin = 35
        val fineAmt = 45

        val catchReason = when (trap.kind) {
            CoachAppLearningEngine.TRAP_BAIT_UNLOCK ->
                "Piège refermé$u ! Je t’ai laissé $appName ouverte exprès pour voir combien de temps tu tiendrais : $timeLabel… Pathétique, non ? Je te la désactive $disableMin min et je prends $fineAmt ${store.currencyLabel}."
            CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH ->
                "Je savais exactement que tu fuirais vers $appName ! $timeLabel pile après la coupure précédente. Embuscade réussie : $appName désactivée $disableMin min (-$fineAmt ${store.currencyLabel})."
            else ->
                "Tu n’as même pas tenu mon défi sur $appName ($timeLabel)… Je prends $fineAmt ${store.currencyLabel} et je coupe $appName pendant $disableMin min."
        }

        CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = false, nowMs = nowMs)
        CoachAppLearningEngine.disableAppTemporarily(context, store, profile.packageName, disableMin, catchReason, trap.createdByName, nowMs)
        store.debit(fineAmt, "fine", "Piège déclenché ($appName)", "A mordu à l’hameçon en $timeLabel.", allowZeroFloor = true)
        store.adjustMood(+12, "Tombé dans le piège sur $appName ($timeLabel)")
        store.adjustTrust(-6)
        store.db.upsertLongMemory("pattern", "Est tombé dans le piège de ${trap.createdByName} sur $appName en $timeLabel.", importance = 4)

        CoachAppBlockOverlay.show(
            context = context,
            mode = com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK,
            pkg = profile.packageName,
            appName = appName,
            untilMs = nowMs + disableMin * 60_000L,
            customReason = catchReason,
            speakerNameOverride = trap.createdByName
        )

        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = catchReason,
            notify = true,
            actionsJson = JSONArray()
                .put("🪤 Piège déclenché ($timeLabel)")
                .put("🚫 $appName désactivée (${disableMin}m)")
                .put("💸 -$fineAmt ${store.currencyLabel}")
                .toString(),
            speakerId = trap.createdById,
            speakerName = trap.createdByName,
            choicesJson = JSONArray()
                .put("Bien joué, tu m’as piégé")
                .put("Je veux me racheter")
                .put("Rends-moi $appName contre un gage")
                .toString()
        )
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(WEAPON_TEMP_DISABLE)
        store.lastDirectorMove = "🪤 Piège refermé sur $appName en $timeLabel !"
        CoachEventEngine.notifyCoachStateChanged()
    }

    /** Instant catch when user flees from a restricted/closed app straight into another distraction! */
    private fun handleEscapeChainCaught(
        context: Context,
        store: CoachStore,
        profile: CoachAppProfile,
        escapedFromName: String,
        nowMs: Long
    ) {
        val members = CoachCouncilEngine.getActiveMembers(store)
        val spk = members.random()
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val msg = "Je coupe $escapedFromName et ton premier réflexe c’est de fuir sur ${profile.appName}$u ? Je viens d’enregistrer cette chaîne de fuite dans ton profil. Tu es tellement facile à lire."

        store.db.upsertLongMemory("pattern", "Chaîne de fuite : quand $escapedFromName coupe, il file immédiatement sur ${profile.appName}.", importance = 4)
        CoachAppLearningEngine.setAppFrictionPrompt(
            context = context,
            store = store,
            pkg = profile.packageName,
            prompt = "Tu fuis encore $escapedFromName pour te réfugier sur ${profile.appName} ? Je connais ton schéma par cœur.",
            seconds = 14,
            nowMs = nowMs
        )
        if (store.floatingPresenceEnabled) {
            CoachFloatingPresenceOverlay.show(context, "Fuite repérée : $escapedFromName → ${profile.appName}. Je note ça…", 8_500L, spk.id, spk.name)
        }
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = msg,
            notify = true,
            actionsJson = JSONArray().put("🔗 Chaîne apprise : $escapedFromName → ${profile.appName}").toString(),
            speakerId = spk.id,
            speakerName = spk.name
        )
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(WEAPON_FLOATING_TAUNT)
        store.lastDirectorMove = "🔗 Chaîne de fuite : $escapedFromName → ${profile.appName}"
        CoachEventEngine.notifyCoachStateChanged()
    }

    private fun checkSurvivedTraps(context: Context, store: CoachStore, nowMs: Long) {
        val expired = store.db.queryExpiredArmedTraps(nowMs)
        for (t in expired) {
            store.db.upsertTrap(t.copy(status = "survived"))
            if (t.targetPkg != "__any_distraction__") {
                CoachAppLearningEngine.recordCompliance(store, t.targetPkg, obeyed = true, nowMs = nowMs)
            }
            store.addDisciplineXp(20)
            store.credit(25, "bonus", "A résisté au piège (${t.targetName})", "Test psychologique réussi.")
            val u = CoachVoiceStyleEngine.formatUserTag(store)
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = "Tiens$u… tu n’as pas mordu à mon piège sur ${t.targetName}. Intéressant. Je te laisse +25 ${store.currencyLabel} et je monte la difficulté la prochaine fois.",
                notify = false,
                actionsJson = JSONArray().put("✓ Piège déjoué (+25 ${store.currencyLabel})").toString(),
                speakerId = t.createdById,
                speakerName = t.createdByName
            )
        }
    }

    private fun mapOpToWeaponTag(op: String): String = when {
        op.contains("disable_app") || op == "lock_app" -> WEAPON_TEMP_DISABLE
        op.contains("trap") -> WEAPON_BAIT_TRAP
        op.contains("opens") || op.contains("session") || op.contains("friction") || op.contains("tier") -> WEAPON_QUOTA_FRICTION
        op.contains("sabotage") || op.contains("volume") || op.contains("tint") -> WEAPON_STEALTH_SABOTAGE
        op.contains("floating") -> WEAPON_FLOATING_TAUNT
        op.contains("photo") || op.contains("video") || op.contains("media") -> WEAPON_MEDIA_DROP
        op.contains("call") -> WEAPON_SIM_CALL
        op.contains("takeover") -> WEAPON_LIVE_TAKEOVER
        op.contains("fine") || op.contains("price") -> WEAPON_FINE_SURGE
        else -> "llm_mindgame"
    }
}
