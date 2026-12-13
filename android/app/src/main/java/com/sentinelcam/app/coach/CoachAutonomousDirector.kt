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
 * V51 Ultimate Real-Time Autonomous Manipulative AI Director:
 * - 0-ms Foreground Entry catches: (0) Active Psychological Traps, (1) Broken Verifiable Promises
 *   (quoting exact verbatim text + clock time!), (2) Escape Chains (App A cut -> App B fled to!).
 * - 0-ms RAM-Only Screen Context Sniffer (`CoachScreenContextSniffer`): sees exact YouTube video title,
 *   TikTok caption, Chrome URL/search, shopping product — skips `productive_work` and cites real titles!
 * - Multi-Stage Psychological Arcs (`CoachPsychArcEngine`): Honey Trap, Council Triangle, Slow Squeeze, Debt Spiral.
 * - Fastest natural rhythm (`22s` tactical cadence, `38s` Fast Tactical 4-Model LLM ~0.5–1.0s) with
 *   STRICT anti-repeat rotation across 15 distinct real weapons (surgical freeze strictly >= 4 min cooldown!).
 */
object CoachAutonomousDirector {

    private const val MIN_MOVE_INTERVAL_MS = 22_000L
    private const val MIN_LLM_PROACTIVE_INTERVAL_MS = 38_000L
    private const val MIN_FREEZE_COOLDOWN_MS = 4L * 60_000L

    private const val WEAPON_TEMP_DISABLE = "temp_disable_app"
    private const val WEAPON_BAIT_TRAP = "arm_bait_trap"
    private const val WEAPON_QUOTA_FRICTION = "tighten_quota_friction"
    private const val WEAPON_STEALTH_SABOTAGE = "stealth_sabotage"
    private const val WEAPON_WHISPER_AUDIO = "whisper_over_audio"
    private const val WEAPON_INTERACTIVE_TAUNT = "interactive_floating_taunt"
    private const val WEAPON_VOICE_NOTE = "voice_note_drop"
    private const val WEAPON_PSYCH_ARC = "psych_arc_launch"
    private const val WEAPON_SNEAKY_PAUSE = "sneaky_media_pause"
    private const val WEAPON_COUNCIL_GOOD_BAD = "council_goodcop_badcop"
    private const val WEAPON_MEDIA_DROP = "media_drop"
    private const val WEAPON_SIM_CALL = "simulated_call"
    private const val WEAPON_LIVE_TAKEOVER = "live_takeover"
    private const val WEAPON_FINE_SURGE = "fine_or_price_surge"
    private const val WEAPON_DILEMMA = "dilemma_ultimatum"
    private const val WEAPON_SURGICAL_FREEZE = "surgical_freeze"

    @Volatile
    private var lastTrackedPkg: String? = null
    @Volatile
    private var lastHeartbeatAtMs: Long = 0L

    /** Called at 0 ms from Accessibility on foreground package switch! */
    fun onForegroundAppEntered(context: Context, pkg: String, nowMs: Long = System.currentTimeMillis()) {
        val store = CoachStore(context)
        if (!store.coachEnabled) return
        if (pkg == context.packageName ||
            ScreenTimeHelper.isProtectedSystemPackage(context, pkg) ||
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

        // PRIORITY #0A: Active psychological trap sprung at 0 ms!
        if (entry.sprungTrap != null) {
            handleSprungTrap(context, store, entry.profile, entry.sprungTrap, nowMs)
            return
        }

        // PRIORITY #0B: Verifiable Promise Breach caught at 0 ms!
        val promiseBreach = CoachPromiseEngine.checkBreachOnAppEntered(store, pkg, entry.profile.appName, nowMs)
        if (promiseBreach != null) {
            handlePromiseBreachCaught(context, store, entry.profile, promiseBreach, nowMs)
            return
        }

        // PRIORITY #1: Escape-chain caught red-handed (left/cut App A -> fled straight to App B!)
        if (entry.escapeFromPkg != null && entry.escapeFromName != null &&
            !CoachEventEngine.isAnyModalOverlayShowing() &&
            (nowMs - store.lastDirectorAtMs) >= 16_000L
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
        if (CoachLiveTakeoverRedList.isRedListedPackage(fgPkg)) {
            lastHeartbeatAtMs = now
            return
        }

        // 0-ms RAM-only live screen content context (video title, Chrome URL/search, shopping item!)
        val screenCtx = CoachScreenContextSniffer.captureNow(context, now)

        // Continuous App Learning heartbeat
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

        // Respect genuine productive work (coding, docs, notes, Wikipedia, study)!
        val isProductiveNow = screenCtx?.topic == "productive_work" && !snap.isDistraction

        // Save recurring distracting content headlines into long-term memory occasionally
        if (screenCtx != null && screenCtx.headline.length >= 12 && !isProductiveNow &&
            snap.sessionSeconds in 30..36 && store.canRunScenario("mem_screen_${fgPkg}", 25 * 60_000L, now)
        ) {
            store.markScenarioRan("mem_screen_${fgPkg}", now)
            store.db.upsertLongMemory(
                category = "trigger",
                fact = "Consultait « ${screenCtx.headline.take(80)} » sur ${profile.appName}.",
                importance = 2
            )
        }

        // Continuous stealth environmental pressure (NO spam blocking!)
        if (!isProductiveNow && store.volumeCapEnabled && (snap.isDistraction || profile.addictionScore >= 52)) {
            CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, fgPkg)
        }
        // V51 Progressive Stealth Dimming & Desaturation Ramp (level 1 -> 2 -> 3 -> 4 as binge drags on!)
        if (!isProductiveNow && store.screenTintAutoEnabled &&
            (snap.isDistraction || profile.controlTier == CoachAppLearningEngine.TIER_SURVEILLANCE || profile.addictionScore >= 48)
        ) {
            val dimLevel = when {
                snap.sessionSeconds >= 165 -> 4
                snap.sessionSeconds >= 115 -> 3
                snap.sessionSeconds >= 70 -> 2
                snap.sessionSeconds >= 40 -> 1
                else -> 0
            }
            if (dimLevel > 0) {
                store.screenTintMode = "dim_gray"
                CoachScreenTintOverlay.syncLevel(context, "dim_gray", dimLevel)
            }
        }

        if (CoachEventEngine.isAnyModalOverlayShowing()) return
        if (isProductiveNow) return

        // Advance active Multi-Stage Psychological Arc if due!
        if (CoachPsychArcEngine.advanceActiveArcIfDue(context, store, fgPkg, screenCtx, now)) {
            store.lastDirectorAtMs = now
            CoachEventEngine.notifyCoachStateChanged()
            return
        }

        // Fast human cadence (~22s between distinct moves)
        if ((now - store.lastDirectorAtMs) < MIN_MOVE_INTERVAL_MS) return

        val trigger = detectBehavioralTrigger(snap, profile, screenCtx, now) ?: return

        // Fast Tactical 4-Model LLM (~0.5–1.0s, 70 % cheaper on free quotas!)
        val hasApiKey = store.preferredProvider != "offline" &&
            (store.geminiApiKey.isNotEmpty() || store.groqApiKey.isNotEmpty())
        val llmReady = hasApiKey && (now - store.lastDirectorLlmAtMs) >= MIN_LLM_PROACTIVE_INTERVAL_MS

        if (llmReady) {
            if (runFastLlmDirectorTurn(context, store, profile, screenCtx, trigger, now)) return
        }

        runVariedStrategicMove(context, store, snap, profile, screenCtx, trigger, now)
    }

    private data class DirectorTrigger(
        val code: String,
        val summaryFr: String,
        val severity: Int
    )

    private fun detectBehavioralTrigger(
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        screenCtx: LiveScreenContext?,
        nowMs: Long
    ): DirectorTrigger? {
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val app = profile.appName.ifEmpty { snap.fgName }
        val seenTxt = screenCtx?.headline?.takeIf { it.length >= 8 }?.let { " — contenu visible : « $it »" } ?: ""
        return when {
            screenCtx?.topic == "shopping_impulse" && snap.sessionSeconds >= 15 -> DirectorTrigger(
                code = "shopping_impulse",
                summaryFr = "Achat impulsif repéré sur $app (${snap.sessionSeconds}s)$seenTxt.",
                severity = 2
            )
            snap.recentAppSwitches90s >= 3 && snap.awayFromCoachSeconds >= 15 -> DirectorTrigger(
                code = "app_hopping",
                summaryFr = "Zapping nerveux (${snap.recentAppSwitches90s} changements en 90s), vient d’atterrir sur $app$seenTxt (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouv. auj).",
                severity = 3
            )
            (snap.isDistraction || profile.addictionScore >= 42) && snap.sessionSeconds >= 18 -> DirectorTrigger(
                code = "addictive_binge",
                summaryFr = "Scotché sur $app depuis ${snap.sessionSeconds}s$seenTxt (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouv. auj, ${profile.todaySec / 60}m, palier=${profile.controlTier}).",
                severity = if (snap.sessionSeconds >= 80 || profile.opensToday >= 4) 3 else 2
            )
            (hour >= 22 || hour < 6) && snap.awayFromCoachSeconds >= 20 -> DirectorTrigger(
                code = "night_drift",
                summaryFr = "Il est ${hour}h et il traîne sur $app depuis ${snap.sessionSeconds}s$seenTxt.",
                severity = 2
            )
            profile.opensToday >= 3 && snap.sessionSeconds >= 10 -> DirectorTrigger(
                code = "habit_repeat",
                summaryFr = "Réflexe compulsif : déjà ${profile.opensToday} ouvertures de $app aujourd’hui$seenTxt.",
                severity = 2
            )
            snap.isAnyNonEssentialApp && snap.awayFromCoachSeconds >= 32 -> DirectorTrigger(
                code = "wandering_away",
                summaryFr = "Il se promène sur $app depuis ${snap.sessionSeconds}s$seenTxt (${snap.awayFromCoachSeconds}s loin du chat).",
                severity = 1
            )
            else -> null
        }
    }

    /** Calls our ultra-fast ~600-token 4-model Tactical LLM and executes its chosen real actions! */
    private fun runFastLlmDirectorTurn(
        context: Context,
        store: CoachStore,
        profile: CoachAppProfile,
        screenCtx: LiveScreenContext?,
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
            append("ÉVÉNEMENT LIVE : ${trigger.summaryFr} ")
            if (escapeHint.isNotEmpty()) append("$escapeHint ")
            append("Armes déjà jouées (NE RÉPÈTE PAS) : ${recentWeapons.take(3).joinToString(", ").ifEmpty { "aucune" }}. ")
            if (!freezeAllowed) append("INTERDIT : freeze_screen_readonly. ")
            append("Choisis une réaction vicieuse, humaine et imprévisible (cite le titre exact de son écran s’il est connu !) + 1 ou 2 actions concrètes.")
        }

        store.lastDirectorLlmAtMs = nowMs
        store.lastDirectorAtMs = nowMs

        val decision = try {
            CoachLlmClient.generateFastTacticalDecision(context, brief, screenCtx)
        } catch (_: Throwable) {
            null
        } ?: return false

        val sanitizedActions = JSONArray()
        var chosenWeaponTag = "llm_tactical"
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
        } else emptyList()

        if (decision.moodDelta != 0) store.adjustMood(decision.moodDelta, decision.moodReason)
        if (decision.trustDelta != 0) store.adjustTrust(decision.trustDelta)
        if (!decision.memoryNote.isNullOrBlank()) store.db.insertMemory(decision.memoryNote, weight = 2)

        val badgesArr = JSONArray()
        for (ex in executed) if (ex.badge.isNotEmpty()) badgesArr.put(ex.badge)
        if (badgesArr.length() == 0) badgesArr.put("🧠 IA Live · ${profile.appName}")

        val choicesList = decision.choices.filter { it.isNotBlank() }.take(3)
        val choicesArr = JSONArray().apply { choicesList.forEach { put(it.take(48)) } }
        val bubbles = decision.speakerBubbles.ifEmpty {
            val lead = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
            listOf(CouncilMemberBubble(lead?.id ?: "lead", lead?.name ?: store.coachName, decision.reply))
        }

        // Pop an interactive floating mini-confrontation if no full-screen overlay is showing!
        if (!CoachEventEngine.isAnyModalOverlayShowing() && store.floatingPresenceEnabled) {
            val first = bubbles.firstOrNull()
            if (first != null && first.text.isNotBlank()) {
                CoachFloatingPresenceOverlay.showInteractive(
                    context = context,
                    message = first.text.take(140),
                    speakerId = first.memberId,
                    speakerName = first.memberName,
                    choices = choicesList.ifEmpty { listOf("Je ferme", "5 min contre crédit") }
                )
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
        store.lastDirectorMove = "⚡ IA (${decision.engineSource}) → $chosenWeaponTag sur ${profile.appName}"
        CoachEventEngine.notifyCoachStateChanged()
        return true
    }

    /** 15-Weapon Zero-Repeat Manipulative Strategic Engine (between LLM beats or offline!). */
    private fun runVariedStrategicMove(
        context: Context,
        store: CoachStore,
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        screenCtx: LiveScreenContext?,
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
        val seenRef = screenCtx?.headline?.takeIf { it.length >= 8 }?.let { " (« ${it.take(55)} »)" } ?: ""
        val freezeAllowed = (nowMs - store.lastProactiveFreezeAtMs) >= MIN_FREEZE_COOLDOWN_MS && trigger.severity >= 3

        val candidates = ArrayList<String>().apply {
            add(WEAPON_TEMP_DISABLE)
            add(WEAPON_WHISPER_AUDIO)
            add(WEAPON_INTERACTIVE_TAUNT)
            add(WEAPON_VOICE_NOTE)
            add(WEAPON_SNEAKY_PAUSE)
            add(WEAPON_BAIT_TRAP)
            add(WEAPON_QUOTA_FRICTION)
            add(WEAPON_STEALTH_SABOTAGE)
            add(WEAPON_COUNCIL_GOOD_BAD)
            if (store.db.queryActivePsychArc(nowMs) == null) add(WEAPON_PSYCH_ARC)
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

        val fresh = candidates.filter { it != last1 && it != last2 }.ifEmpty {
            candidates.filter { it != last1 }.ifEmpty { candidates }
        }
        val chosen = fresh.random()
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(chosen)

        when (chosen) {
            WEAPON_WHISPER_AUDIO -> {
                val whisper = listOf(
                    "Je te vois sur $appName$seenRef. Tu comptes perdre combien de minutes encore ?",
                    "C’est ${spk.name}. Déjà ${profile.opensToday} ouvertures sur $appName aujourd’hui$u… pose ça avant que je coupe.",
                    "Ne fais pas semblant de ne pas m’entendre$u. Ce que tu regardes sur $appName$seenRef n’en vaut pas la peine."
                ).random()
                CoachVoiceEngine.speakOverAppAudio(context, whisper, spk.id, spk.name)
                store.lastDirectorMove = "🎙 Voix par-dessus audio (${spk.name} · $appName)"
            }

            WEAPON_INTERACTIVE_TAUNT -> {
                val taunt = "Je vois ton écran sur $appName$seenRef (${profile.opensToday}× auj). Choisis maintenant :"
                CoachFloatingPresenceOverlay.showInteractive(
                    context = context,
                    message = taunt,
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choices = listOf("Je ferme $appName", "5 min (je paie)", "Tends-moi un pari")
                )
                store.lastDirectorMove = "👁 Confrontation flottante (${spk.name})"
            }

            WEAPON_VOICE_NOTE -> {
                val script = "Petit message vocal rapide$u : je viens de te repérer sur $appName$seenRef. Score d’addiction ${profile.addictionScore} sur 100. Viens dans le chat qu’on mette les choses au clair."
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = script,
                    notify = true,
                    actionsJson = JSONArray().put("🎙 Message vocal (${spk.name})").toString(),
                    speakerId = spk.id,
                    speakerName = spk.name,
                    voiceNoteText = script
                )
                store.lastDirectorMove = "🎙 Note vocale envoyée (${spk.name})"
            }

            WEAPON_PSYCH_ARC -> {
                val arc = CoachPsychArcEngine.startArc(context, store, CoachPsychArcEngine.pickAutoArcKind(), pkg, appName, nowMs)
                store.lastDirectorMove = "🎭 Arc ${CoachPsychArcEngine.arcLabelFr(arc.arcKind)} sur $appName"
            }

            WEAPON_SNEAKY_PAUSE -> {
                CoachAudioControlHelper.sabotageMediaPulse(context)
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, "Oups, ta lecture sur $appName vient de se mettre en pause toute seule… bizarre, non ?", 6_500L, spk.id, spk.name)
                }
                store.lastDirectorMove = "⏸ Sabotage lecture discret sur $appName"
            }

            WEAPON_TEMP_DISABLE -> {
                val durMin = listOf(10, 15, 25, 35).random()
                val reason = "Déjà ${profile.opensToday} ouvertures sur $appName$seenRef. Je te la désactive $durMin min (+ version Web bloquée). Viens négocier si ça te manque déjà."
                CoachAppLearningEngine.disableAppTemporarily(context, store, pkg, durMin, reason, spk.name, nowMs)
                val escapeTarget = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
                if (escapeTarget != null) {
                    CoachAppLearningEngine.armTrap(
                        context, store, CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH,
                        escapeTarget.first, escapeTarget.second, 10, spk.id, spk.name,
                        "Embuscade secrète sur ${escapeTarget.second}", "disable_30m", nowMs
                    )
                }
                CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, pkg, appName, nowMs + durMin * 60_000L, reason, spk.name)
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, reason, notify = true,
                    actionsJson = JSONArray().put("🚫 $appName + Web coupés (${durMin}m)").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Rends-moi $appName, je négocie").put("Ok je ferme").put("Propose un défi").toString()
                )
                store.lastDirectorMove = "🚫 $appName + Web désactivés ${durMin}m (${spk.name})"
            }

            WEAPON_BAIT_TRAP -> {
                val durMin = Random.nextInt(8, 15)
                val trapMsg = "Allez$u, je joue la sympa : je te laisse $appName libre pendant $durMin min. Voyons si tu es capable de te contrôler tout seul ou si tu mords à l’hameçon."
                val kind = if (Random.nextBoolean()) CoachAppLearningEngine.TRAP_BAIT_UNLOCK else CoachAppLearningEngine.TRAP_FORBIDDEN_DARE
                CoachAppLearningEngine.armTrap(context, store, kind, pkg, appName, durMin, spk.id, spk.name, trapMsg, "disable_45m_fine_60", nowMs)
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, trapMsg.take(125), 8_000L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, trapMsg, notify = true,
                    actionsJson = JSONArray().put("🎭 Test psychologique (${spk.name})").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🎭 Piège armé sur $appName (${spk.name})"
            }

            WEAPON_QUOTA_FRICTION -> {
                val nextMaxOpens = (profile.opensToday + 1).coerceIn(2, 8)
                val nextMaxMin = listOf(3, 4, 5).random()
                val customPrompt = "Encore $appName$seenRef (${profile.opensToday}× auj.) ? Avoue que tu n’arrives pas à t’en passer."
                CoachAppLearningEngine.setAppDailyOpensCap(context, store, pkg, nextMaxOpens, nowMs)
                CoachAppLearningEngine.setAppSessionCap(context, store, pkg, nextMaxMin, nowMs)
                CoachAppLearningEngine.setAppFrictionPrompt(context, store, pkg, customPrompt, 12, nowMs)
                val msg = "J’ai analysé ton profil sur $appName (risque ${profile.addictionScore}/100). Désormais : max $nextMaxOpens ouv./jour et coupure automatique après $nextMaxMin min."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("🔢 Max $nextMaxOpens ouv./j").put("⏳ Session ${nextMaxMin}m").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🎚 $appName bridée (${nextMaxOpens} ouv./j · ${nextMaxMin}m)"
            }

            WEAPON_STEALTH_SABOTAGE -> {
                store.volumeCapEnabled = true
                store.volumeCapPct = 0
                store.screenTintMode = "dim_gray"
                CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, pkg)
                CoachScreenTintOverlay.syncLevel(context, "dim_gray", 3)
                val msg = "Je ne ferme même pas $appName$seenRef… Je coupe le son et je t’assombris l’écran. Profite bien de ta vidéo en gris muet."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("🌫 Sabotage gris + muet").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Ok je ferme $appName").put("Remets les couleurs").toString()
                )
                store.lastDirectorMove = "🌫 Sabotage gris+muet sur $appName"
            }

            WEAPON_COUNCIL_GOOD_BAD -> {
                val goodCop = members.firstOrNull { it.roleKey == "psychologist" } ?: spk
                val badCop = members.firstOrNull { it.id != goodCop.id } ?: second ?: spk
                val choices = JSONArray()
                    .put("Je quitte $appName maintenant")
                    .put("${goodCop.name}, négocie 10 min")
                    .put("Je paye un pass")
                CoachEventEngine.postProactiveCoachMessage(
                    context, store,
                    "Laisse-le tranquille 2 min sur $appName$seenRef ${badCop.name}… Dis-moi la vérité$u, t’avais juste besoin de souffler non ?",
                    notify = true,
                    actionsJson = JSONArray().put("🎭 Conseil en embuscade").toString(),
                    speakerId = goodCop.id, speakerName = goodCop.name
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context, store,
                    "Arrête ton cinéma ${goodCop.name} : déjà ${profile.opensToday} ouvertures aujourd’hui. S’il ne ferme pas dans 30s, je désactive $appName 1 heure.",
                    notify = false,
                    speakerId = badCop.id, speakerName = badCop.name,
                    choicesJson = choices.toString()
                )
                store.lastDirectorMove = "🎭 Good Cop / Bad Cop (${goodCop.name} vs ${badCop.name})"
            }

            WEAPON_MEDIA_DROP -> {
                val order = "Tu croyais passer entre les mailles sur $appName$seenRef ? Regarde cet écran jusqu’au bout, puis viens te justifier."
                CoachControlExecutor.triggerPhotoBankOrderNow(
                    context = context, orderText = order, durationSec = Random.nextInt(15, 38),
                    rewardCredits = 30, requireAck = false, store = store, postFollowUpChat = true,
                    preferVideo = null, speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🖼 Drop média imposé (${spk.name})"
            }

            WEAPON_SIM_CALL -> {
                store.lastSimulatedCallAtMs = nowMs
                val script = "C’est ${spk.name}. Je te vois sur $appName$seenRef. Décroche et explique-toi à voix haute tout de suite, ou je coupe l’appli."
                CoachControlExecutor.executeActionList(
                    context,
                    JSONArray().put(
                        JSONObject().put("tool", "manage_device_discipline").put("op", "trigger_simulated_call")
                            .put("caller_id", spk.id).put("script", script)
                    ),
                    store
                )
                store.lastDirectorMove = "📞 Appel interactif (${spk.name})"
            }

            WEAPON_LIVE_TAKEOVER -> {
                val mode = if (snap.isDistraction) CoachLiveTakeoverAgent.MODE_INSPECT_AND_CLOSE else CoachLiveTakeoverAgent.MODE_AUDIT_SCREEN
                CoachLiveTakeoverAgent.startSession(
                    context = context, mode = mode,
                    goal = "L’utilisateur est sur $appName$seenRef (${snap.sessionSeconds}s, ${profile.opensToday} ouv.). Commente avec ironie froide ce que tu vois puis ferme $appName.",
                    speakerId = spk.id, maxSteps = 4, maxDurationSec = 28
                )
                store.lastDirectorMove = "🤖 Prise en main Live sur $appName"
            }

            WEAPON_FINE_SURGE -> {
                val fineAmt = listOf(25, 40, 55).random()
                store.debit(fineAmt, "fine", "Taxe d’inattention ($appName)", "Prélevée en direct par ${spk.name}.", allowZeroFloor = true)
                store.priceBoostMultiplier = 1.5
                store.priceBoostUntilMs = nowMs + 60 * 60_000L
                val msg = "Ton petit détour sur $appName$seenRef vient de te coûter -$fineAmt ${store.currencyLabel} et +50 % sur mes tarifs pendant 1 heure."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("💸 -$fineAmt ${store.currencyLabel}").put("📈 Tarifs +50 %").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "💸 Amende -$fineAmt ${store.currencyLabel} + tarifs +50 %"
            }

            WEAPON_DILEMMA -> {
                val fineAmt = 45
                store.pendingDilemmaKind = "punishment"
                store.pendingDilemmaTargetPkg = pkg
                store.pendingDilemmaTargetName = appName
                store.pendingDilemmaFineAmt = fineAmt
                store.pendingDilemmaAtMs = nowMs
                val msg = "Marché simple$u : soit tu fermes $appName$seenRef maintenant et tu payes $fineAmt ${store.currencyLabel}, soit je te la désactive 3 heures."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("⚖️ Ultimatum sur $appName").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Je paye $fineAmt ${store.currencyLabel} et je ferme").put("Tant pis, coupe 3h").put("Donne-moi un défi").toString()
                )
                store.lastDirectorMove = "⚖️ Ultimatum vicieux (${spk.name})"
            }

            WEAPON_SURGICAL_FREEZE -> {
                store.lastProactiveFreezeAtMs = nowMs
                val sec = Random.nextInt(18, 28)
                val msg = "Là tu abuses franchement sur $appName$seenRef. Je gèle rarement ton écran : profite de ces ${sec}s de silence forcé."
                val until = nowMs + sec * 1_000L
                PortalPreferences(context).readOnlyUntilMs = until
                ReadOnlyScreenOverlay.showIntenseFreeze(context, until, spk.id, spk.name, msg, appName)
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("🧊 Gel chirurgical (${sec}s)").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🧊 Gel chirurgical rare (${sec}s)"
            }
        }
        CoachEventEngine.notifyCoachStateChanged()
    }

    /** Instant 0-ms catch when user breaks a verbatim promise made earlier in chat! */
    private fun handlePromiseBreachCaught(
        context: Context,
        store: CoachStore,
        profile: CoachAppProfile,
        breach: PromiseBreachCatch,
        nowMs: Long
    ) {
        val spk = CoachCouncilEngine.getActiveMembers(store).first()
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val fineAmt = 55
        val disableMin = 40
        val reason = "Mensonge pris sur le fait$u ! À ${breach.promise.clockLabel} tu m’as écrit mot pour mot : « ${breach.promise.verbatimQuote.take(80)} ». Tu as tenu ${breach.minutesHeld} min avant d’ouvrir ${breach.appName}. -$fineAmt ${store.currencyLabel} et appli désactivée $disableMin min."

        CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = false, nowMs = nowMs)
        CoachAppLearningEngine.disableAppTemporarily(context, store, profile.packageName, disableMin, reason, spk.name, nowMs)
        store.debit(fineAmt, "fine", "Promesse brisée (${breach.appName})", "A trahi sa parole de ${breach.promise.clockLabel}.", allowZeroFloor = true)
        store.adjustMood(+15, "Promesse de ${breach.promise.clockLabel} brisée")
        store.adjustTrust(-10)
        store.grudgeUntilMs = maxOf(store.grudgeUntilMs, nowMs + 120 * 60_000L)

        CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, profile.packageName, breach.appName, nowMs + disableMin * 60_000L, reason, spk.name)
        CoachVoiceEngine.speakOverAppAudio(context, "À ${breach.promise.clockLabel}, tu m’as promis. Tu n’as même pas tenu ${breach.minutesHeld} minutes.", spk.id, spk.name)
        CoachEventEngine.postProactiveCoachMessage(
            context, store, reason, notify = true,
            actionsJson = JSONArray()
                .put("🤥 Mensonge démasqué (${breach.promise.clockLabel})")
                .put("🚫 ${breach.appName} coupée ${disableMin}m")
                .put("💸 -$fineAmt ${store.currencyLabel}")
                .toString(),
            speakerId = spk.id, speakerName = spk.name,
            choicesJson = JSONArray().put("J’avoue, j’ai craqué").put("Je veux me racheter").toString()
        )
        store.lastDirectorAtMs = nowMs
        store.lastDirectorMove = "🤥 Promesse de ${breach.promise.clockLabel} brisée sur ${breach.appName} !"
        CoachEventEngine.notifyCoachStateChanged()
    }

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
                "Piège refermé$u ! Je t’ai laissé $appName ouverte exprès pour chronométrer ta faiblesse : $timeLabel… Je te la désactive $disableMin min (+ Web bloqué) et je prends $fineAmt ${store.currencyLabel}."
            CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH ->
                "Je savais que tu fuirais vers $appName ! $timeLabel pile après la coupure précédente. Embuscade réussie : $appName désactivée $disableMin min (-$fineAmt ${store.currencyLabel})."
            else ->
                "Tu n’as même pas tenu mon défi sur $appName ($timeLabel)… -$fineAmt ${store.currencyLabel} et $appName coupée $disableMin min."
        }

        CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = false, nowMs = nowMs)
        CoachAppLearningEngine.disableAppTemporarily(context, store, profile.packageName, disableMin, catchReason, trap.createdByName, nowMs)
        store.debit(fineAmt, "fine", "Piège déclenché ($appName)", "A mordu à l’hameçon en $timeLabel.", allowZeroFloor = true)
        store.adjustMood(+12, "Tombé dans le piège sur $appName ($timeLabel)")
        store.adjustTrust(-6)
        store.db.upsertLongMemory("pattern", "Est tombé dans le piège de ${trap.createdByName} sur $appName en $timeLabel.", importance = 4)

        CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, profile.packageName, appName, nowMs + disableMin * 60_000L, catchReason, trap.createdByName)
        CoachVoiceEngine.speakOverAppAudio(context, "Piège refermé en $timeLabel sur $appName. Trop facile.", trap.createdById, trap.createdByName)
        CoachEventEngine.postProactiveCoachMessage(
            context, store, catchReason, notify = true,
            actionsJson = JSONArray()
                .put("🪤 Piège déclenché ($timeLabel)")
                .put("🚫 $appName + Web coupés (${disableMin}m)")
                .put("💸 -$fineAmt ${store.currencyLabel}")
                .toString(),
            speakerId = trap.createdById, speakerName = trap.createdByName,
            choicesJson = JSONArray().put("Bien joué, tu m’as piégé").put("Je veux me racheter").put("Rends-moi $appName contre un gage").toString()
        )
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(WEAPON_TEMP_DISABLE)
        store.lastDirectorMove = "🪤 Piège refermé sur $appName en $timeLabel !"
        CoachEventEngine.notifyCoachStateChanged()
    }

    private fun handleEscapeChainCaught(
        context: Context,
        store: CoachStore,
        profile: CoachAppProfile,
        escapedFromName: String,
        nowMs: Long
    ) {
        val spk = CoachCouncilEngine.getActiveMembers(store).random()
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val msg = "Je coupe $escapedFromName et tu cours immédiatement sur ${profile.appName}$u ? Chaîne de fuite enregistrée dans ton dossier. Tu es tellement prévisible."
        store.db.upsertLongMemory("pattern", "Chaîne de fuite : quand $escapedFromName coupe, il file immédiatement sur ${profile.appName}.", importance = 4)
        CoachAppLearningEngine.setAppFrictionPrompt(
            context, store, profile.packageName,
            "Tu fuis encore $escapedFromName pour te réfugier sur ${profile.appName} ? Je connais ton réflexe par cœur.",
            14, nowMs
        )
        if (store.floatingPresenceEnabled) {
            CoachFloatingPresenceOverlay.showInteractive(
                context, "Fuite repérée : $escapedFromName → ${profile.appName}. Tu assumes ?",
                spk.id, spk.name, listOf("Je ferme tout", "Laisse-moi 5 min")
            )
        }
        CoachEventEngine.postProactiveCoachMessage(
            context, store, msg, notify = true,
            actionsJson = JSONArray().put("🔗 Chaîne apprise : $escapedFromName → ${profile.appName}").toString(),
            speakerId = spk.id, speakerName = spk.name
        )
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(WEAPON_INTERACTIVE_TAUNT)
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
                context, store,
                "Tiens$u… tu n’as pas mordu à mon piège sur ${t.targetName}. Intéressant. +25 ${store.currencyLabel} — je monte le niveau la prochaine fois.",
                notify = false,
                actionsJson = JSONArray().put("✓ Piège déjoué (+25 ${store.currencyLabel})").toString(),
                speakerId = t.createdById, speakerName = t.createdByName
            )
        }
    }

    private fun mapOpToWeaponTag(op: String): String = when {
        op.contains("disable_app") || op == "lock_app" -> WEAPON_TEMP_DISABLE
        op.contains("whisper") -> WEAPON_WHISPER_AUDIO
        op.contains("voice_note") -> WEAPON_VOICE_NOTE
        op.contains("psych_arc") -> WEAPON_PSYCH_ARC
        op.contains("interactive_taunt") || op.contains("floating") -> WEAPON_INTERACTIVE_TAUNT
        op.contains("sneaky") -> WEAPON_SNEAKY_PAUSE
        op.contains("trap") -> WEAPON_BAIT_TRAP
        op.contains("opens") || op.contains("session") || op.contains("friction") || op.contains("tier") -> WEAPON_QUOTA_FRICTION
        op.contains("sabotage") || op.contains("volume") || op.contains("tint") || op.contains("dim") -> WEAPON_STEALTH_SABOTAGE
        op.contains("photo") || op.contains("video") || op.contains("media") -> WEAPON_MEDIA_DROP
        op.contains("call") -> WEAPON_SIM_CALL
        op.contains("takeover") -> WEAPON_LIVE_TAKEOVER
        op.contains("fine") || op.contains("price") -> WEAPON_FINE_SURGE
        else -> "llm_tactical"
    }
}
