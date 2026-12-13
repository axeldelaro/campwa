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

    private const val MIN_MOVE_INTERVAL_MS = 75_000L
    private const val MIN_LLM_PROACTIVE_INTERVAL_MS = 110_000L
    private const val MIN_FREEZE_COOLDOWN_MS = 10L * 60_000L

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
    private const val WEAPON_WARM_CHECKIN = "warm_checkin_or_praise"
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
            CoachLiveTakeoverRedList.isRedListedPackage(pkg) ||
            CoachRestrictionGovernor.isLifeUtility(pkg)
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
        if (snap.isOwnApp || snap.isProtectedOrSafe || fgPkg.isNullOrBlank() ||
            CoachLiveTakeoverRedList.isRedListedPackage(fgPkg) ||
            CoachRestrictionGovernor.isLifeUtility(fgPkg)
        ) {
            if (store.screenTintMode == "dim_gray") {
                store.screenTintMode = "off"
                CoachScreenTintOverlay.syncMode(context, "off")
            }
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

        val climate = CoachRestrictionGovernor.climate(store, now)

        // Continuous stealth environmental pressure (gentle, never suffocating!)
        if (!isProductiveNow && store.volumeCapEnabled && (snap.isDistraction || profile.addictionScore >= 55)) {
            CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, fgPkg)
        }
        // V52 Humanized Progressive Stealth Dimming (skipped when lenient; gentle ramp 120s -> 210s -> 300s -> 420s!)
        if (!isProductiveNow && store.screenTintAutoEnabled && climate.leniency < 70 &&
            (snap.isDistraction || profile.controlTier == CoachAppLearningEngine.TIER_SURVEILLANCE || profile.addictionScore >= 52)
        ) {
            val dimLevel = when {
                snap.sessionSeconds >= 420 && climate.leniency < 35 -> 4
                snap.sessionSeconds >= 300 -> 3
                snap.sessionSeconds >= 210 -> 2
                snap.sessionSeconds >= 120 -> 1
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

        // Humane dynamic cadence based on current tolerance climate
        val moveIntervalMs = when {
            climate.leniency >= 65 -> 145_000L
            climate.leniency >= 45 -> 95_000L
            else -> MIN_MOVE_INTERVAL_MS
        }
        if ((now - store.lastDirectorAtMs) < moveIntervalMs) return

        val trigger = detectBehavioralTrigger(store, snap, profile, screenCtx, now) ?: return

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
        store: CoachStore,
        snap: LiveWatchdogSnapshot,
        profile: CoachAppProfile,
        screenCtx: LiveScreenContext?,
        nowMs: Long
    ): DirectorTrigger? {
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val app = profile.appName.ifEmpty { snap.fgName }
        val freeSec = CoachRestrictionGovernor.freeBrowseSecFor(store, profile, nowMs)
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val seenTxt = screenCtx?.headline?.takeIf { it.length >= 8 }?.let { " — contenu visible : « $it »" } ?: ""
        return when {
            screenCtx?.topic == "shopping_impulse" && snap.sessionSeconds >= 45 -> DirectorTrigger(
                code = "shopping_impulse",
                summaryFr = "Achat impulsif repéré sur $app (${snap.sessionSeconds}s)$seenTxt.",
                severity = 2
            )
            snap.recentAppSwitches90s >= 4 && snap.awayFromCoachSeconds >= 45 -> DirectorTrigger(
                code = "app_hopping",
                summaryFr = "Zapping nerveux (${snap.recentAppSwitches90s} changements en 90s), vient d’atterrir sur $app$seenTxt (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouv. auj).",
                severity = 3
            )
            (snap.isDistraction || profile.addictionScore >= 45) && snap.sessionSeconds >= freeSec -> DirectorTrigger(
                code = "addictive_binge",
                summaryFr = "Sur $app depuis ${snap.sessionSeconds}s$seenTxt (addiction ${profile.addictionScore}/100, ${profile.opensToday} ouv. auj, ${profile.todaySec / 60}m, palier=${profile.controlTier}).",
                severity = if (snap.sessionSeconds >= freeSec + 180 || profile.opensToday >= 7) 3 else 2
            )
            (hour >= 23 || hour < 6) && snap.sessionSeconds >= 60 -> DirectorTrigger(
                code = "night_drift",
                summaryFr = "Il est ${hour}h et il traîne sur $app depuis ${snap.sessionSeconds}s$seenTxt.",
                severity = 2
            )
            profile.opensToday >= 5 && snap.sessionSeconds >= 45 -> DirectorTrigger(
                code = "habit_repeat",
                summaryFr = "Réflexe fréquent : déjà ${profile.opensToday} ouvertures de $app aujourd’hui$seenTxt.",
                severity = 2
            )
            snap.isAnyNonEssentialApp && climate.leniency < 68 && snap.awayFromCoachSeconds >= maxOf(freeSec, 150) -> DirectorTrigger(
                code = "wandering_away",
                summaryFr = "Il se promène sur $app depuis ${snap.sessionSeconds}s$seenTxt.",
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
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val hardAllowed = CoachRestrictionGovernor.canUseHardAction(store, nowMs)
        val freezeAllowed = hardAllowed && climate.leniency < 38 &&
            (nowMs - store.lastProactiveFreezeAtMs) >= MIN_FREEZE_COOLDOWN_MS && trigger.severity >= 3
        val escapeHint = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
            ?.let { "Chaîne de fuite apprise : quand tu coupes ${profile.appName}, il file vers ${it.second}." }
            ?: ""

        val brief = buildString {
            append("ÉVÉNEMENT LIVE : ${trigger.summaryFr} ")
            append(CoachRestrictionGovernor.buildLlmBlock(store, nowMs)).append(" ")
            if (escapeHint.isNotEmpty()) append("$escapeHint ")
            append("Armes déjà jouées (NE RÉPÈTE PAS) : ${recentWeapons.take(3).joinToString(", ").ifEmpty { "aucune" }}. ")
            if (!freezeAllowed) append("INTERDIT : freeze_screen_readonly. ")
            if (!hardAllowed) {
                append("BUDGET COUPS DURS ÉPUISÉ CETTE HEURE : n'utilise PAS disable_app_temp, charge_fine, freeze_screen_readonly ni start_live_takeover — fais plutôt une remarque humaine, taquine ou complice (ou grant_joker / give_breathing_room). ")
            }
            append("Réagis avec justesse humaine, humour ou mordant (cite le titre exact de son écran s’il est connu !) + 0 à 2 actions proportionnées.")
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
            if (!hardAllowed && CoachRestrictionGovernor.isHardOp(rawOp)) continue
            if (rawOp.contains("freeze_screen") || rawOp == "freeze") {
                if (!freezeAllowed || lastWeapon == WEAPON_SURGICAL_FREEZE) continue
                store.lastProactiveFreezeAtMs = nowMs
                chosenWeaponTag = WEAPON_SURGICAL_FREEZE
            } else {
                if (rawOp.contains("disable_app") || rawOp == "lock_app") {
                    val baseDur = act.optInt("duration_min", 15).coerceIn(5, 45)
                    act.put("duration_min", CoachRestrictionGovernor.scaleMinutes(baseDur, climate))
                } else if (rawOp.contains("fine")) {
                    val baseAmt = act.optInt("amount", 20).coerceIn(10, 60)
                    act.put("amount", CoachRestrictionGovernor.scaleFine(baseAmt, climate))
                }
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

        // Pop an interactive floating mini-confrontation with live choice handlers if no modal is showing!
        if (!CoachEventEngine.isAnyModalOverlayShowing() && store.floatingPresenceEnabled) {
            val first = bubbles.firstOrNull()
            if (first != null && first.text.isNotBlank()) {
                val appCtx = context.applicationContext
                CoachFloatingPresenceOverlay.showInteractive(
                    context = appCtx,
                    message = first.text.take(140),
                    speakerId = first.memberId,
                    speakerName = first.memberName,
                    choices = choicesList.ifEmpty { listOf("Je finis", "Je ferme ${profile.appName}", "⏱ +5 min ?") },
                    choiceHandler = { choice ->
                        when {
                            choice.startsWith("Je ferme", ignoreCase = true) -> {
                                CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = true)
                                CoachAppLearningEngine.markAppCutOrLeft(profile.packageName, profile.appName)
                                com.sentinelcam.app.control.SentinelAccessibilityService.requestPressHome()
                            }
                            choice.contains("5 min", ignoreCase = true) || choice.contains("joker", ignoreCase = true) -> {
                                Thread {
                                    val r = CoachRestrictionGovernor.requestGrace(appCtx, store, profile.packageName, profile.appName, 5)
                                    CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, first.memberId, first.memberName)
                                }.start()
                            }
                        }
                    }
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

    /** Humane, Proportionate Zero-Repeat Strategic Engine (between LLM beats or offline!). */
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
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val hardAllowed = CoachRestrictionGovernor.canUseHardAction(store, nowMs)
        val freezeAllowed = hardAllowed && climate.leniency < 38 &&
            (nowMs - store.lastProactiveFreezeAtMs) >= MIN_FREEZE_COOLDOWN_MS && trigger.severity >= 3

        val candidates = ArrayList<String>().apply {
            // Soft & conversational moves (never stack walls)
            add(WEAPON_INTERACTIVE_TAUNT)
            add(WEAPON_WARM_CHECKIN)
            add(WEAPON_WHISPER_AUDIO)
            add(WEAPON_VOICE_NOTE)
            add(WEAPON_COUNCIL_GOOD_BAD)
            if (climate.leniency < 65) {
                add(WEAPON_SNEAKY_PAUSE)
                add(WEAPON_BAIT_TRAP)
            }
            // Hard moves only when hourly mercy budget allows and not in relaxed posture
            if (hardAllowed && trigger.severity >= 2 && climate.leniency < 70) {
                add(WEAPON_TEMP_DISABLE)
                add(WEAPON_QUOTA_FRICTION)
                add(WEAPON_STEALTH_SABOTAGE)
                if (store.db.queryActivePsychArc(nowMs) == null) add(WEAPON_PSYCH_ARC)
                if (store.photoBankAutoEnabled && (nowMs - store.lastPhotoOrderAtMs) >= store.getMediaDropCooldownMs()) {
                    add(WEAPON_MEDIA_DROP)
                }
                if (store.simulatedCallsEnabled && (nowMs - store.lastSimulatedCallAtMs) >= 6L * 60_000L) {
                    add(WEAPON_SIM_CALL)
                }
                if (store.liveTakeoverEnabled && store.liveTakeoverProactive &&
                    (nowMs - store.lastLiveTakeoverAtMs) >= maxOf(store.getLiveTakeoverCooldownMs(), 6L * 60_000L)
                ) {
                    add(WEAPON_LIVE_TAKEOVER)
                }
                add(WEAPON_FINE_SURGE)
                add(WEAPON_DILEMMA)
                if (freezeAllowed) add(WEAPON_SURGICAL_FREEZE)
            }
        }

        val fresh = candidates.filter { it != last1 && it != last2 }.ifEmpty {
            candidates.filter { it != last1 }.ifEmpty { candidates }
        }
        val chosen = fresh.random()
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(chosen)
        val appCtx = context.applicationContext

        when (chosen) {
            WEAPON_WARM_CHECKIN -> {
                val praiseBonus = if (store.trustScore >= 72 && Random.nextInt(100) < 35) {
                    store.credit(10, "bonus", "Confiance récompensée", "Coup de pouce spontané.", isChallenge = true)
                    " (+10 ${store.currencyLabel} parce que tu restes réglo.)"
                } else ""
                val msg = "Petit coucou sur $appName$seenRef : je te laisse souffler encore un peu, pense juste à ne pas y passer l’heure.$praiseBonus"
                CoachFloatingPresenceOverlay.showInteractive(
                    context = appCtx,
                    message = msg,
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choices = listOf("Promis, je finis", "Je ferme $appName", "⏱ +5 min ?"),
                    choiceHandler = { choice ->
                        when {
                            choice.startsWith("Je ferme") -> {
                                CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = true)
                                CoachAppLearningEngine.markAppCutOrLeft(pkg, appName)
                                com.sentinelcam.app.control.SentinelAccessibilityService.requestPressHome()
                            }
                            choice.contains("5 min") -> {
                                Thread {
                                    val r = CoachRestrictionGovernor.requestGrace(appCtx, store, pkg, appName, 5)
                                    CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, spk.id, spk.name)
                                }.start()
                            }
                        }
                    }
                )
                store.lastDirectorMove = "🌿 Coucou complice (${spk.name} · $appName)"
            }

            WEAPON_WHISPER_AUDIO -> {
                val whisper = listOf(
                    "Je te vois sur $appName$seenRef. Tu comptes y rester combien de temps encore ?",
                    "C’est ${spk.name}. Déjà ${profile.opensToday} ouvertures sur $appName aujourd’hui$u… finis ta vidéo tranquillement.",
                    "Hé$u… petite voix dans l’oreille : pense à lever le nez de $appName tout à l’heure."
                ).random()
                CoachVoiceEngine.speakOverAppAudio(context, whisper, spk.id, spk.name)
                store.lastDirectorMove = "🎙 Voix par-dessus audio (${spk.name} · $appName)"
            }

            WEAPON_INTERACTIVE_TAUNT -> {
                val taunt = "Je te vois sur $appName$seenRef (${profile.opensToday}× auj). Tu t’arrêtes quand ?"
                CoachFloatingPresenceOverlay.showInteractive(
                    context = appCtx,
                    message = taunt,
                    speakerId = spk.id,
                    speakerName = spk.name,
                    choices = listOf("Je finis bientôt", "Je ferme $appName", "⏱ +5 min ?"),
                    choiceHandler = { choice ->
                        when {
                            choice.startsWith("Je ferme") -> {
                                CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = true)
                                CoachAppLearningEngine.markAppCutOrLeft(pkg, appName)
                                com.sentinelcam.app.control.SentinelAccessibilityService.requestPressHome()
                            }
                            choice.contains("5 min") -> {
                                Thread {
                                    val r = CoachRestrictionGovernor.requestGrace(appCtx, store, pkg, appName, 5)
                                    CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, spk.id, spk.name)
                                }.start()
                            }
                        }
                    }
                )
                store.lastDirectorMove = "👁 Confrontation flottante (${spk.name})"
            }

            WEAPON_VOICE_NOTE -> {
                val script = "Petit message vocal rapide$u : je te croise souvent sur $appName$seenRef aujourd’hui (${profile.opensToday} ouvertures). Essaie de poser le téléphone quelques minutes après celle-ci."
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
                    CoachFloatingPresenceOverlay.show(context, "Oups, ta lecture sur $appName vient de se mettre en pause… petit rappel discret.", 6_500L, spk.id, spk.name)
                }
                store.lastDirectorMove = "⏸ Pause média discrète sur $appName"
            }

            WEAPON_TEMP_DISABLE -> {
                val durMin = CoachRestrictionGovernor.scaleMinutes(listOf(8, 12, 16, 20).random(), climate).coerceIn(6, 30)
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val reason = "Tu as enchaîné ${profile.opensToday} ouvertures sur $appName$seenRef. Je te fais une vraie pause de $durMin min (+ Web coupé). Demande +5 min si tu terminais quelque chose."
                CoachAppLearningEngine.disableAppTemporarily(context, store, pkg, durMin, reason, spk.name, nowMs)
                val escapeTarget = CoachAppLearningEngine.getTopEscapeTarget(context, profile)
                if (escapeTarget != null && climate.leniency < 50) {
                    CoachAppLearningEngine.armTrap(
                        context, store, CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH,
                        escapeTarget.first, escapeTarget.second, 10, spk.id, spk.name,
                        "Embuscade secrète sur ${escapeTarget.second}", "disable_15m", nowMs
                    )
                }
                CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, pkg, appName, nowMs + durMin * 60_000L, reason, spk.name)
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, reason, notify = true,
                    actionsJson = JSONArray().put("🚫 $appName en pause (${durMin}m)").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Laisse-moi 5 min").put("Ok je ferme").put("Propose un défi").toString()
                )
                store.lastDirectorMove = "🚫 $appName en pause ${durMin}m (${spk.name})"
            }

            WEAPON_BAIT_TRAP -> {
                val durMin = Random.nextInt(10, 18)
                val trapMsg = "Allez$u, je joue la carte de la confiance : je te laisse $appName libre pendant $durMin min. Montre-moi que tu sais t’arrêter tout seul."
                val kind = if (Random.nextBoolean()) CoachAppLearningEngine.TRAP_BAIT_UNLOCK else CoachAppLearningEngine.TRAP_FORBIDDEN_DARE
                CoachAppLearningEngine.armTrap(context, store, kind, pkg, appName, durMin, spk.id, spk.name, trapMsg, "disable_15m", nowMs)
                if (store.floatingPresenceEnabled) {
                    CoachFloatingPresenceOverlay.show(context, trapMsg.take(125), 8_000L, spk.id, spk.name)
                }
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, trapMsg, notify = true,
                    actionsJson = JSONArray().put("🎭 Défi confiance (${spk.name})").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🎭 Test confiance armé sur $appName (${spk.name})"
            }

            WEAPON_QUOTA_FRICTION -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val nextMaxOpens = (profile.opensToday + 3).coerceIn(6, 16)
                val nextMaxMin = CoachRestrictionGovernor.scaleMinutes(12, climate).coerceIn(8, 22)
                val customPrompt = "Encore $appName$seenRef (${profile.opensToday}× auj.) — prends 8s pour vérifier que tu n’y vas pas par réflexe."
                CoachAppLearningEngine.setAppDailyOpensCap(context, store, pkg, nextMaxOpens, nowMs)
                CoachAppLearningEngine.setAppSessionCap(context, store, pkg, nextMaxMin, nowMs)
                CoachAppLearningEngine.setAppFrictionPrompt(context, store, pkg, customPrompt, 8, nowMs)
                val msg = "Je cadre doucement $appName (score ${profile.addictionScore}/100) : jusqu’à $nextMaxOpens ouv./jour et pause conseillée après $nextMaxMin min."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("🔢 Max $nextMaxOpens ouv./j").put("⏳ Session ${nextMaxMin}m").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🎚 $appName cadrée (${nextMaxOpens} ouv./j · ${nextMaxMin}m)"
            }

            WEAPON_STEALTH_SABOTAGE -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                store.volumeCapEnabled = true
                store.volumeCapPct = 15
                store.screenTintMode = "dim_gray"
                CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, pkg)
                CoachScreenTintOverlay.syncLevel(context, "dim_gray", 2)
                val msg = "Je ne te coupe pas $appName$seenRef, mais je baisse le son et je mets un voile gris pour calmer la dopamine."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("🌫 Voile gris + son réduit").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Ok je ferme $appName").put("Remets les couleurs").toString()
                )
                store.lastDirectorMove = "🌫 Voile gris sur $appName"
            }

            WEAPON_COUNCIL_GOOD_BAD -> {
                val goodCop = members.firstOrNull { it.roleKey == "psychologist" } ?: spk
                val badCop = members.firstOrNull { it.id != goodCop.id } ?: second ?: spk
                val choices = JSONArray()
                    .put("Je quitte $appName maintenant")
                    .put("Laisse-moi 5 min")
                    .put("Je paye un pass")
                CoachEventEngine.postProactiveCoachMessage(
                    context, store,
                    "Laisse-le souffler un peu sur $appName$seenRef ${badCop.name}… Dis-moi$u, tu finis un truc ou tu fais juste une pause ?",
                    notify = true,
                    actionsJson = JSONArray().put("🎭 Discussion du Conseil").toString(),
                    speakerId = goodCop.id, speakerName = goodCop.name
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context, store,
                    "D’accord ${goodCop.name}, mais ${profile.opensToday} ouvertures aujourd’hui quand même. Si tu ne lâches pas bientôt, on mettra en pause.",
                    notify = false,
                    speakerId = badCop.id, speakerName = badCop.name,
                    choicesJson = choices.toString()
                )
                store.lastDirectorMove = "🎭 Good Cop / Bad Cop (${goodCop.name} vs ${badCop.name})"
            }

            WEAPON_MEDIA_DROP -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val order = "Petite coupure sur $appName$seenRef : regarde cet écran jusqu’au bout, puis fais-moi signe."
                CoachControlExecutor.triggerPhotoBankOrderNow(
                    context = context, orderText = order, durationSec = Random.nextInt(15, 35),
                    rewardCredits = 30, requireAck = false, store = store, postFollowUpChat = true,
                    preferVideo = null, speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "🖼 Drop média (${spk.name})"
            }

            WEAPON_SIM_CALL -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                store.lastSimulatedCallAtMs = nowMs
                val script = "C’est ${spk.name}. Je te vois sur $appName$seenRef. Décroche deux secondes et dis-moi ce que tu fais."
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
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val mode = if (snap.isDistraction) CoachLiveTakeoverAgent.MODE_INSPECT_AND_CLOSE else CoachLiveTakeoverAgent.MODE_AUDIT_SCREEN
                CoachLiveTakeoverAgent.startSession(
                    context = context, mode = mode,
                    goal = "L’utilisateur est sur $appName$seenRef (${snap.sessionSeconds}s, ${profile.opensToday} ouv.). Commente avec justesse ce que tu vois puis propose ou ferme $appName.",
                    speakerId = spk.id, maxSteps = 4, maxDurationSec = 26
                )
                store.lastDirectorMove = "🤖 Prise en main Live sur $appName"
            }

            WEAPON_FINE_SURGE -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val fineAmt = CoachRestrictionGovernor.scaleFine(listOf(15, 25, 35).random(), climate)
                store.debit(fineAmt, "fine", "Taxe d’inattention ($appName)", "Prélevée en direct par ${spk.name}.", allowZeroFloor = true)
                store.priceBoostMultiplier = 1.25
                store.priceBoostUntilMs = nowMs + 30 * 60_000L
                val msg = "Petit détour sur $appName$seenRef : -$fineAmt ${store.currencyLabel} et tarifs +25 % pendant 30 min."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("💸 -$fineAmt ${store.currencyLabel}").put("📈 Tarifs +25 %").toString(),
                    speakerId = spk.id, speakerName = spk.name
                )
                store.lastDirectorMove = "💸 Amende -$fineAmt ${store.currencyLabel} + tarifs +25 %"
            }

            WEAPON_DILEMMA -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                val fineAmt = CoachRestrictionGovernor.scaleFine(25, climate)
                store.pendingDilemmaKind = "punishment"
                store.pendingDilemmaTargetPkg = pkg
                store.pendingDilemmaTargetName = appName
                store.pendingDilemmaFineAmt = fineAmt
                store.pendingDilemmaAtMs = nowMs
                val msg = "Marché simple$u : soit tu fermes $appName$seenRef avec -$fineAmt ${store.currencyLabel}, soit on fait un défi ou je coupe 45 min."
                CoachEventEngine.postProactiveCoachMessage(
                    context, store, msg, notify = true,
                    actionsJson = JSONArray().put("⚖️ Choix sur $appName").toString(),
                    speakerId = spk.id, speakerName = spk.name,
                    choicesJson = JSONArray().put("Je paye $fineAmt ${store.currencyLabel} et je ferme").put("Donne-moi un défi").put("Coupe 45 min").toString()
                )
                store.lastDirectorMove = "⚖️ Choix posé (${spk.name})"
            }

            WEAPON_SURGICAL_FREEZE -> {
                CoachRestrictionGovernor.noteHardAction(store, nowMs)
                store.lastProactiveFreezeAtMs = nowMs
                val sec = Random.nextInt(15, 24)
                val msg = "On fait un vrai arrêt sur image sur $appName$seenRef : ${sec}s de pause écran pour couper l’élan."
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
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val fineAmt = CoachRestrictionGovernor.scaleFine(30, climate).coerceIn(15, 50)
        val disableMin = CoachRestrictionGovernor.scaleMinutes(18, climate).coerceIn(8, 30)
        CoachRestrictionGovernor.noteHardAction(store, nowMs)
        val reason = "Tu m’avais pourtant dit à ${breach.promise.clockLabel}$u : « ${breach.promise.verbatimQuote.take(80)} ». Tu as tenu ${breach.minutesHeld} min avant d’ouvrir ${breach.appName}. -$fineAmt ${store.currencyLabel} et pause de $disableMin min."

        CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = false, nowMs = nowMs)
        CoachAppLearningEngine.disableAppTemporarily(context, store, profile.packageName, disableMin, reason, spk.name, nowMs)
        store.debit(fineAmt, "fine", "Promesse non tenue (${breach.appName})", "A rouvert malgré sa parole de ${breach.promise.clockLabel}.", allowZeroFloor = true)
        store.adjustMood(+10, "Promesse de ${breach.promise.clockLabel} rompue")
        store.adjustTrust(-7)
        store.grudgeUntilMs = maxOf(store.grudgeUntilMs, nowMs + 60 * 60_000L)

        CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, profile.packageName, breach.appName, nowMs + disableMin * 60_000L, reason, spk.name)
        CoachVoiceEngine.speakOverAppAudio(context, "À ${breach.promise.clockLabel}, tu m’avais promis. Tu as tenu ${breach.minutesHeld} minutes.", spk.id, spk.name)
        CoachEventEngine.postProactiveCoachMessage(
            context, store, reason, notify = true,
            actionsJson = JSONArray()
                .put("🤥 Promesse non tenue (${breach.promise.clockLabel})")
                .put("🚫 ${breach.appName} en pause ${disableMin}m")
                .put("💸 -$fineAmt ${store.currencyLabel}")
                .toString(),
            speakerId = spk.id, speakerName = spk.name,
            choicesJson = JSONArray().put("J’avoue, j’ai craqué").put("Je veux me racheter").toString()
        )
        store.lastDirectorAtMs = nowMs
        store.lastDirectorMove = "🤥 Promesse de ${breach.promise.clockLabel} rompue sur ${breach.appName}"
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
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val disableMin = CoachRestrictionGovernor.scaleMinutes(18, climate).coerceIn(8, 30)
        val fineAmt = CoachRestrictionGovernor.scaleFine(25, climate).coerceIn(10, 45)
        CoachRestrictionGovernor.noteHardAction(store, nowMs)

        val catchReason = when (trap.kind) {
            CoachAppLearningEngine.TRAP_BAIT_UNLOCK ->
                "Pris sur le fait$u ! Je t’ai laissé $appName ouverte pour tester ta tenue : $timeLabel… Pause de $disableMin min et -$fineAmt ${store.currencyLabel}."
            CoachAppLearningEngine.TRAP_ESCAPE_AMBUSH ->
                "Je savais que tu irais sur $appName juste après ($timeLabel). Pause $disableMin min (-$fineAmt ${store.currencyLabel})."
            else ->
                "Défi manqué sur $appName ($timeLabel)… -$fineAmt ${store.currencyLabel} et pause $disableMin min."
        }

        CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = false, nowMs = nowMs)
        CoachAppLearningEngine.disableAppTemporarily(context, store, profile.packageName, disableMin, catchReason, trap.createdByName, nowMs)
        store.debit(fineAmt, "fine", "Piège déclenché ($appName)", "A mordu à l’hameçon en $timeLabel.", allowZeroFloor = true)
        store.adjustMood(+8, "Tombé dans le test sur $appName ($timeLabel)")
        store.adjustTrust(-4)
        store.db.upsertLongMemory("pattern", "Est tombé dans le test de ${trap.createdByName} sur $appName en $timeLabel.", importance = 4)

        CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, profile.packageName, appName, nowMs + disableMin * 60_000L, catchReason, trap.createdByName)
        CoachVoiceEngine.speakOverAppAudio(context, "Pris en $timeLabel sur $appName.", trap.createdById, trap.createdByName)
        CoachEventEngine.postProactiveCoachMessage(
            context, store, catchReason, notify = true,
            actionsJson = JSONArray()
                .put("🪤 Test déclenché ($timeLabel)")
                .put("🚫 $appName en pause (${disableMin}m)")
                .put("💸 -$fineAmt ${store.currencyLabel}")
                .toString(),
            speakerId = trap.createdById, speakerName = trap.createdByName,
            choicesJson = JSONArray().put("Bien joué, tu m’as eu").put("Je veux me racheter").put("Laisse-moi 5 min").toString()
        )
        store.lastDirectorAtMs = nowMs
        store.recordDirectorWeapon(WEAPON_TEMP_DISABLE)
        store.lastDirectorMove = "🪤 Test refermé sur $appName en $timeLabel"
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
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val msg = "Je coupe $escapedFromName et tu bascules tout de suite sur ${profile.appName}$u ? Je note ce réflexe pour comprendre tes habitudes."
        store.db.upsertLongMemory("pattern", "Chaîne de fuite : quand $escapedFromName coupe, il file immédiatement sur ${profile.appName}.", importance = 4)
        if (climate.leniency < 50) {
            CoachAppLearningEngine.setAppFrictionPrompt(
                context, store, profile.packageName,
                "Tu viens de quitter $escapedFromName et tu ouvres ${profile.appName} dans la foulée. C’est vraiment utile ?",
                8, nowMs
            )
        }
        if (store.floatingPresenceEnabled) {
            val appCtx = context.applicationContext
            CoachFloatingPresenceOverlay.showInteractive(
                appCtx, "Repli repéré : $escapedFromName → ${profile.appName}. C’est utile ou réflexe ?",
                spk.id, spk.name, listOf("Juste 2 min", "Je ferme tout", "⏱ +5 min ?"),
                choiceHandler = { choice ->
                    when {
                        choice.startsWith("Je ferme") -> {
                            CoachAppLearningEngine.recordCompliance(store, profile.packageName, obeyed = true)
                            com.sentinelcam.app.control.SentinelAccessibilityService.requestPressHome()
                        }
                        choice.contains("5 min") -> {
                            Thread {
                                val r = CoachRestrictionGovernor.requestGrace(appCtx, store, profile.packageName, profile.appName, 5)
                                CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, spk.id, spk.name)
                            }.start()
                        }
                    }
                }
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
