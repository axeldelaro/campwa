package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.random.Random

/**
 * Autonomous Real-World Scenario & Escalation Engine (v39):
 * Evaluates 15+ contextual daily scenarios in background without user prompts:
 * - Morning anti-bed-scroll patrol & Morning Ritual auto-award
 * - Lunch verdict (reward clean morning vs tighten sloppy morning)
 * - Afternoon rapid-pickup burst detector (5+ unlocks in 15 min)
 * - Evening wind-down (auto-dim brightness + mute media 30m before curfew)
 * - Post-midnight owl catch + Low-battery doomscroll catch + Plugged-in bedtime catch
 * - Budget burn-rate financial guardian (mid-month overspend warning & low-balance emergency)
 * - Streak milestones (3, 7, 14, 21, 30 days) + Discipline Rank promotions
 * - Contract graduation report when commitment period finishes
 * - Progressive 4-level Daily Escalation Ladder for tamper/bypass/relapse events
 */
object CoachScenarioEngine {

    private val recentUnlockTimestamps = ArrayList<Long>()

    fun recordUnlockAndCheckBurst(context: Context, store: CoachStore, now: Long = System.currentTimeMillis()) {
        val burstCount = synchronized(recentUnlockTimestamps) {
            recentUnlockTimestamps.removeAll { (now - it) > 15 * 60_000L }
            recentUnlockTimestamps.add(now)
            recentUnlockTimestamps.size
        }
        if (burstCount >= 6 && store.proactivityLevel >= 2 && store.canRunScenario("pickup_burst", 90 * 60_000L, now)) {
            store.markScenarioRan("pickup_burst", now)
            store.adjustMood(+7, "$burstCount déverrouillages en 15 min")
            val u = CoachVoiceStyleEngine.formatUserTag(store)
            val msg = CoachVoiceStyleEngine.pickFresh(
                store,
                "scen_burst",
                listOf(
                    "Tu viens de déverrouiller ton téléphone $burstCount fois en 15 minutes$u. Pose-le loin de ta main pendant 20 minutes.",
                    "$burstCount ouvertures en un quart d’heure$u : c’est un pur réflexe nerveux. Je coupe le bruit, pose cet écran."
                )
            )
            CoachControlExecutor.vibratePattern(context, "strict_double")
            CoachEventEngine.postProactiveCoachMessage(
                context,
                store,
                msg,
                notify = true,
                actionsJson = JSONArray().put("📱 Rafale : $burstCount ouvertures / 15m").toString()
            )
        }
    }

    /** Called every 60 seconds during active Coach heartbeat. */
    fun evaluatePeriodicScenarios(
        context: Context,
        store: CoachStore,
        prefs: PortalPreferences,
        tel: CoachLiveTelemetry,
        now: Long = System.currentTimeMillis()
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val nowMin = hour * 60 + minute
        val isWeekend = cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val cur = store.currencyLabel
        val fgPkg = tel.currentFgPkg
        val isDistractingFg = !fgPkg.isNullOrEmpty() && (
            fgPkg in store.getManagedDistractionPackages() ||
                ScreenTimeHelper.getAppCategoryForPackage(context, fgPkg) in setOf("social", "video", "games", "shopping")
            )

        // 1. Contract Graduation Celebration when commitment period ends!
        if (store.commitmentEndMs > 0L && now >= store.commitmentEndMs &&
            store.graduationAnnouncedForEndMs != store.commitmentEndMs
        ) {
            store.graduationAnnouncedForEndMs = store.commitmentEndMs
            store.addDisciplineXp(100)
            val msg = "Ton engagement de ${store.commitmentDays} jours arrive à terme$u ! Bilan final : rang « ${store.getRankNameFr()} », série de ${store.streakDays} jours, solde ${store.balance} $cur et ${store.savingsBalance} $cur épargnés. Tu peux prolonger avec moi ou arrêter librement dans Profil."
            CoachEventEngine.postProactiveCoachMessage(
                context,
                store,
                msg,
                notify = true,
                actionsJson = JSONArray().put("🏆 Contrat terminé · Rang ${store.getRankNameFr()}").toString()
            )
            return
        }

        // 2. Streak Milestone Celebration (3, 7, 14, 21, 30 days)
        val milestone = store.streakDays
        if (milestone in setOf(3, 7, 14, 21, 30) && store.canRunScenario("milestone_$milestone", 26L * 3600_000L, now)) {
            store.markScenarioRan("milestone_$milestone", now)
            val bonus = (milestone * 5).coerceIn(20, 80)
            val tx = store.credit(bonus, "bonus", "Cap des $milestone jours", "Prime de constance accordée par ${store.coachName}.")
            val (_, rankedUp) = store.addDisciplineXp(milestone * 8)
            store.adjustTrust(+7)
            store.adjustMood(-8, "Série de $milestone jours tenue")
            val rankNote = if (rankedUp) " Tu passes au rang « ${store.getRankNameFr()} » !" else ""
            val msg = "$milestone jours d’affilée sous contrôle$u. Je te verse +${tx?.amount ?: bonus} $cur de prime de constance.$rankNote Garde cette tenue."
            CoachEventEngine.postProactiveCoachMessage(
                context,
                store,
                msg,
                notify = true,
                actionsJson = JSONArray().put("🔥 Cap $milestone jours (+${tx?.amount ?: bonus} $cur)").toString()
            )
        }

        // 3. Auto-Complete Morning Ritual (at 09:45+ if distraction screen time < 10 min & 0 blocked bursts!)
        if (hour >= 10 && !store.isRitualDoneToday("morning") &&
            tel.distractionMinutesToday <= 10 && store.getBlockedAttemptsToday() <= 1
        ) {
            if (store.markRitualDoneToday("morning")) {
                val (_, rankedUp) = store.addDisciplineXp(25)
                store.adjustTrust(+4)
                val tx = store.credit(20, "bonus", "Rituel Matinal réussi", "Matinée propre sans distractions.", isChallenge = true)
                val extra = if (rankedUp) " Rang « ${store.getRankNameFr()} » atteint !" else ""
                val msg = "Matinée propre validée$u (moins de 10 min de distractions avant 10h) : +${tx?.amount ?: 0} $cur et +25 XP.$extra"
                CoachEventEngine.postProactiveCoachMessage(
                    context,
                    store,
                    msg,
                    notify = store.proactivityLevel >= 2,
                    actionsJson = JSONArray().put("☀ Rituel Matinal validé").toString()
                )
            }
        }

        // 4. Morning Anti-Bed-Scroll Catch (06:00 - 09:15 on distracting app!)
        if (hour in 6..8 && isDistractingFg && tel.currentSessionMinutes >= 6 &&
            store.canRunScenario("morning_scroll", 12L * 3600_000L, now)
        ) {
            store.markScenarioRan("morning_scroll", now)
            store.adjustMood(+9, "Scroll matinal sur ${tel.currentFgName}")
            val msg = "Déjà ${tel.currentSessionMinutes} minutes sur ${tel.currentFgName} à peine réveillé$u ? Pose ce téléphone et démarre ta journée comme quelqu’un de discipliné."
            CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true)
        }

        // 5. Lunch Break Verdict (12:15 - 13:45)
        if (!isWeekend && hour == 12 && minute >= 15 && store.proactivityLevel >= 2 &&
            store.canRunScenario("lunch_verdict", 20L * 3600_000L, now)
        ) {
            store.markScenarioRan("lunch_verdict", now)
            if (tel.distractionMinutesToday <= 15 && store.getBlockedAttemptsToday() <= 1) {
                store.loyaltyDiscountPct = 20
                store.loyaltyDiscountUntilMs = now + 2L * 3600_000L
                val msg = "Matinée très propre$u (${tel.distractionMinutesToday} min de distractions). Pour ta pause midi, je t’active -20 % sur les pass pendant 2 heures si tu veux souffler."
                CoachEventEngine.postProactiveCoachMessage(
                    context,
                    store,
                    msg,
                    notify = true,
                    actionsJson = JSONArray().put("🏷 Remise fidélité -20% (2h)").toString()
                )
            } else if (tel.distractionMinutesToday >= 45) {
                store.adjustMood(+8, "Matinée trop distraite (${tel.distractionMinutesToday} min)")
                val msg = "Déjà ${tel.distractionMinutesToday} minutes grillées sur tes applis avant midi$u… Si tu continues à ce rythme, je vais commencer à désactiver tes applis préférées une par une."
                CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true)
            }
        }

        // 5b. V51 Physical Bed-Trap & Low-Battery Doomscroll Catch
        if (isDistractingFg && ((hour >= 22 || hour < 6) && tel.isCharging || tel.batteryPct in 1..14) &&
            store.canRunScenario("bed_battery_catch", 120 * 60_000L, now)
        ) {
            store.markScenarioRan("bed_battery_catch", now)
            val spk = CoachCouncilEngine.getActiveMembers(store).randomOrNull()
            val body = if (tel.batteryPct in 1..14) {
                "Il te reste ${tel.batteryPct} % de batterie et tu les brûles sur ${tel.currentFgName}$u… Je baisse le son et je t’observe."
            } else {
                "Branché sur secteur à ${hour}h${minute.toString().padStart(2, '0')} sur ${tel.currentFgName}$u ? Classique piège du lit. Ferme ça avant que je coupe jusqu’à demain."
            }
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = body,
                notify = true,
                actionsJson = JSONArray().put("🔋 Détection contexte physique").toString(),
                speakerId = spk?.id,
                speakerName = spk?.name
            )
        }

        // 6. Budget Burn-Rate Guardian (spending too fast before mid-month!)
        val (spentPct, monthPct, budgetHealth) = store.getBudgetHealthStatus(now)
        if ((budgetHealth == "CRITIQUE" || budgetHealth == "RAPIDE") && hour in 10..21 &&
            store.canRunScenario("budget_burn", 24L * 3600_000L, now)
        ) {
            store.markScenarioRan("budget_burn", now)
            if (budgetHealth == "CRITIQUE") {
                val chalAct = JSONArray().put(JSONObject().apply {
                    put("tool", "manage_challenges")
                    put("op", "propose_challenge")
                    put("title", "Coup de pouce budget : 45 min Focus")
                    put("description", "Tiens 45 min loin des distractions pour gagner +70 $cur.")
                    put("category", "focus")
                    put("duration_min", 45)
                    put("reward_credits", 70)
                })
                val res = CoachControlExecutor.executeActionList(context, chalAct, store)
                val msg = "Petit point budget$u : il ne te reste que ${store.balance} $cur à $monthPct % du mois. Je t’ai préparé un super défi pour regagner +70 $cur facilement !"
                CoachEventEngine.postProactiveCoachMessage(
                    context,
                    store,
                    msg,
                    notify = true,
                    actionsJson = JSONArray().put("⚠ Budget critique (${store.balance} $cur)").toString(),
                    challengeId = res.firstOrNull()?.createdChallengeId
                )
            } else {
                store.priceBoostMultiplier = 1.25
                store.priceBoostUntilMs = now + 4L * 3600_000L
                val msg = "Tu dépenses trop vite$u : $spentPct % de ton salaire mensuel déjà partis à $monthPct % du mois. Je majore les pass de +25 % pendant 4h pour te calmer."
                CoachEventEngine.postProactiveCoachMessage(
                    context,
                    store,
                    msg,
                    notify = true,
                    actionsJson = JSONArray().put("📈 Frein budgétaire +25% (4h)").toString()
                )
            }
        }

        // 7. Evening Wind-Down 30 min before Night Curfew (auto-dim + mute media!)
        if (prefs.curfewEnabled) {
            val minsBeforeCurfew = (prefs.curfewStartMin - nowMin + 1440) % 1440
            if (minsBeforeCurfew in 15..32 && store.canRunScenario("evening_winddown", 18L * 3600_000L, now)) {
                store.markScenarioRan("evening_winddown", now)
                val windActs = JSONArray().apply {
                    put(JSONObject().put("tool", "manage_device_discipline").put("op", "mute_media"))
                    put(JSONObject().put("tool", "manage_device_discipline").put("op", "set_brightness").put("percent", 18))
                }
                val executed = CoachControlExecutor.executeActionList(context, windActs, store, prefs)
                val badges = JSONArray().apply {
                    for (ex in executed) if (ex.ok && ex.badge.isNotEmpty()) put(ex.badge)
                }
                val msg = "Mode Nuit dans $minsBeforeCurfew minutes$u. J’ai baissé l’ambiance : finis ce que tu fais proprement et prépare-toi à lâcher le téléphone."
                CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true, actionsJson = badges.toString())
            }
        }

        // 8. Low-Battery Doomscroll Catch (< 18% battery, not charging, on distraction app!)
        if (tel.batteryPct in 3..17 && !tel.isCharging && isDistractingFg &&
            store.canRunScenario("low_bat_scroll", 6L * 3600_000L, now)
        ) {
            store.markScenarioRan("low_bat_scroll", now)
            val msg = "${tel.batteryPct} % de batterie et tu traînes encore sur ${tel.currentFgName}$u ? Branche ton téléphone et lâche-le."
            CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true)
        }

        // 9. Plugged-In Bedtime Catch (charging after 22:45 while still active on screen!)
        if (tel.isCharging && (hour >= 23 || (hour == 22 && minute >= 45)) &&
            store.canRunScenario("bed_charge_scroll", 10L * 3600_000L, now)
        ) {
            store.markScenarioRan("bed_charge_scroll", now)
            val msg = "Ton téléphone est branché et il est tard$u. Laisse-le charger loin du lit et va dormir."
            CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true)
        }
    }

    /** Progressive Escalation Ladder (Levels 1..4) for tamper, VPN kill, incognito, or repeated bypasses! */
    fun handleSecurityTamperEscalation(context: Context, store: CoachStore, reason: String) {
        val now = System.currentTimeMillis()
        if (!store.canRunScenario("tamper_react", 60_000L, now)) return
        store.markScenarioRan("tamper_react", now)

        val level = store.bumpEscalationToday()
        store.adjustMood(+18, reason)
        store.adjustTrust(-14)
        store.addDisciplineXp(-25)
        store.db.insertMemory("A tenté un contournement : $reason.", weight = 4)

        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val cur = store.currencyLabel
        val badges = JSONArray()
        val fine = (15 * level).coerceIn(15, 60)
        store.debit(fine, "fine", "Sanction · $reason", "Échelle d’escalade niveau $level.", allowZeroFloor = true)
        badges.put("⚡ -$fine $cur")

        val actions = JSONArray()
        actions.put(JSONObject().put("tool", "manage_device_discipline").put("op", "haptic_pattern").put("pattern", "warning_triple"))
        if (level >= 2) {
            actions.put(JSONObject().put("tool", "manage_wallet").put("op", "freeze_spending").put("duration_min", 45 * level))
            actions.put(JSONObject().put("tool", "manage_app_access").put("op", "lock_all_distractions").put("duration_min", 120))
        }
        if (level >= 3 && store.photoBankFolderPath.isNotEmpty()) {
            val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
            actions.put(JSONObject().apply {
                put("tool", "manage_nudges_and_presence")
                put("op", "trigger_photo_order")
                put("duration_sec", store.pickRandomOrderDurationSec().coerceAtLeast(25))
                put("order_text", order)
                put("reward_credits", 30)
                put("require_ack", true)
            })
        }
        val executed = CoachControlExecutor.executeActionList(context, actions, store)
        for (ex in executed) if (ex.ok && ex.badge.isNotEmpty()) badges.put(ex.badge)

        val msg = when {
            level >= 3 -> "Encore une tentative de contournement ($reason)$u ? Niveau d’alerte $level : -$fine $cur, distractions verrouillées et achats gelés. Arrête de te saboter."
            level == 2 -> "Je t’ai vu venir ($reason)$u. -$fine $cur, achats gelés et distractions fermées 2 heures. Ne recommence pas."
            else -> "J’ai bloqué ta tentative ($reason)$u. -$fine $cur pour le principe et ta confiance chute. Tu m’as confié ce cadre, assume-le."
        }
        CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true, actionsJson = badges.toString())
    }
}
