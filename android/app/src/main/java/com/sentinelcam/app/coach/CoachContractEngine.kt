package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import java.util.Calendar

/**
 * Signed Multi-Day Discipline Contracts Engine (v41):
 * - Allows the Coach (or User) to propose formal 24h–7d contracts directly inside the SMS thread.
 * - Signing activates immediate Android enforcement + clear reward/penalty clauses.
 * - Continuously verified inside the 60s heartbeat & real-time app-lock / surgical feed hooks!
 */
object CoachContractEngine {

    const val RULE_MONK_MODE = "monk_mode"
    const val RULE_NO_SOCIAL_BEFORE_18 = "no_social_before_18"
    const val RULE_STRICT_SLEEP_23 = "strict_sleep_23"
    const val RULE_ZERO_SHORTS = "zero_shorts"
    const val RULE_DAILY_CAP_90 = "daily_cap_90"

    fun buildContractTemplate(ruleKind: String, durationHours: Int, store: CoachStore): CoachContractItem {
        val now = System.currentTimeMillis()
        val id = "ctr-${CryptoProtocol.randomHex(5)}"
        val hours = durationHours.coerceIn(12, 168)
        val salaryScale = (store.monthlySalary / 1000.0).coerceIn(0.6, 3.0)

        return when (ruleKind) {
            RULE_MONK_MODE -> CoachContractItem(
                id = id,
                timestamp = now,
                title = "Contrat Mode Moine (${hours}h)",
                description = "Toutes les distractions restent verrouillées pendant ${hours}h. Zéro pass social autorisé.",
                ruleKind = RULE_MONK_MODE,
                durationHours = hours,
                startedAt = 0L,
                expiresAt = 0L,
                rewardCredits = (160 * salaryScale).toInt().coerceIn(80, 500),
                rewardDiscountPct = 25,
                penaltyCredits = (90 * salaryScale).toInt().coerceIn(45, 280),
                status = "proposed",
                breaches = 0
            )
            RULE_NO_SOCIAL_BEFORE_18 -> CoachContractItem(
                id = id,
                timestamp = now,
                title = "Zéro Réseau avant 18h (${hours / 24}j)",
                description = "Aucun réseau social ni vidéo distractive avant 18h00 chaque jour du contrat.",
                ruleKind = RULE_NO_SOCIAL_BEFORE_18,
                durationHours = hours,
                startedAt = 0L,
                expiresAt = 0L,
                rewardCredits = (140 * salaryScale).toInt().coerceIn(70, 420),
                rewardDiscountPct = 20,
                penaltyCredits = (75 * salaryScale).toInt().coerceIn(40, 220),
                status = "proposed",
                breaches = 0
            )
            RULE_STRICT_SLEEP_23 -> CoachContractItem(
                id = id,
                timestamp = now,
                title = "Sommeil Strict 23h (${hours / 24}j)",
                description = "Couvre-feu strict dès 23h00 jusqu’à 7h00 : zéro écran distractif la nuit.",
                ruleKind = RULE_STRICT_SLEEP_23,
                durationHours = hours,
                startedAt = 0L,
                expiresAt = 0L,
                rewardCredits = (130 * salaryScale).toInt().coerceIn(65, 380),
                rewardDiscountPct = 15,
                penaltyCredits = (70 * salaryScale).toInt().coerceIn(35, 200),
                status = "proposed",
                breaches = 0
            )
            RULE_ZERO_SHORTS -> CoachContractItem(
                id = id,
                timestamp = now,
                title = "Zéro Shorts & Reels (${hours / 24}j)",
                description = "Blocage chirurgical permanent YouTube Shorts, Instagram Reels & Spotlight.",
                ruleKind = RULE_ZERO_SHORTS,
                durationHours = hours,
                startedAt = 0L,
                expiresAt = 0L,
                rewardCredits = (150 * salaryScale).toInt().coerceIn(75, 450),
                rewardDiscountPct = 20,
                penaltyCredits = (70 * salaryScale).toInt().coerceIn(35, 200),
                status = "proposed",
                breaches = 0
            )
            else -> CoachContractItem(
                id = id,
                timestamp = now,
                title = "Plafond 90 min / jour (${hours / 24}j)",
                description = "Temps d’écran global plafonné à 90 minutes par jour pendant toute la durée.",
                ruleKind = RULE_DAILY_CAP_90,
                durationHours = hours,
                startedAt = 0L,
                expiresAt = 0L,
                rewardCredits = (145 * salaryScale).toInt().coerceIn(70, 420),
                rewardDiscountPct = 20,
                penaltyCredits = (75 * salaryScale).toInt().coerceIn(40, 220),
                status = "proposed",
                breaches = 0
            )
        }
    }

    fun proposeContractInChat(
        context: Context,
        store: CoachStore,
        ruleKind: String,
        durationHours: Int,
        introMessage: String? = null
    ): CoachContractItem {
        val contract = buildContractTemplate(ruleKind, durationHours, store)
        store.db.upsertContract(contract)
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val body = introMessage ?: "Je te propose un vrai engagement$u : « ${contract.title} ». " +
            "Si tu tiens jusqu’au bout : +${contract.rewardCredits} ${store.currencyLabel} et -${contract.rewardDiscountPct}% de remise fidélité. " +
            "Si tu craques : -${contract.penaltyCredits} ${store.currencyLabel}. Tu signes ?"
        val now = System.currentTimeMillis()
        store.db.insertMessage(
            CoachMessage(
                id = "cc-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = body,
                moodState = store.getMoodState(),
                engineSource = "offline",
                actionsJson = JSONArray().put("📜 Contrat proposé").toString(),
                contractId = contract.id
            )
        )
        store.lastCoachMessageAtMs = now
        CoachEventEngine.notifyCoachStateChanged()
        return contract
    }

    fun signContract(context: Context, contractId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val prefs = PortalPreferences(context)
        val c = store.db.getContractById(contractId) ?: return Pair(false, "Contrat introuvable.")
        if (c.status != "proposed") return Pair(false, "Ce contrat n’est plus en attente de signature.")

        val now = System.currentTimeMillis()
        val exp = now + c.durationHours * 3_600_000L
        val active = c.copy(status = "active", startedAt = now, expiresAt = exp)
        store.db.upsertContract(active)

        // Apply real Android enforcement matching the signed contract!
        val badges = JSONArray().put("✍️ Contrat signé : ${c.title}")
        when (c.ruleKind) {
            RULE_MONK_MODE -> {
                for (pkg in store.getManagedDistractionPackages()) {
                    val label = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
                    prefs.setAppLockRule(pkg, label, exp)
                }
                store.spendingFreezeUntilMs = maxOf(store.spendingFreezeUntilMs, exp)
                badges.put("🔒 Distractions scellées (${c.durationHours}h)")
            }
            RULE_STRICT_SLEEP_23 -> {
                prefs.curfewEnabled = true
                prefs.curfewStartMin = 23 * 60
                prefs.curfewEndMin = 7 * 60
                prefs.curfewDaysMask = 127
                badges.put("🌙 Couvre-feu 23h–7h activé")
            }
            RULE_ZERO_SHORTS -> {
                store.blockYoutubeShorts = true
                store.blockInstagramReels = true
                store.blockSnapSpotlight = true
                badges.put("🎯 Anti-Shorts & Reels verrouillé")
            }
            RULE_DAILY_CAP_90 -> {
                prefs.globalDailyLimitMinutes = 90
                badges.put("⏱ Plafond global 90m/j")
            }
            RULE_NO_SOCIAL_BEFORE_18 -> {
                val cal = Calendar.getInstance().apply { timeInMillis = now }
                if (cal.get(Calendar.HOUR_OF_DAY) < 18) {
                    val lockUntil18 = (cal.clone() as Calendar).apply {
                        set(Calendar.HOUR_OF_DAY, 18)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                    }.timeInMillis
                    for (pkg in store.getManagedDistractionPackages()) {
                        val label = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
                        prefs.setAppLockRule(pkg, label, lockUntil18)
                    }
                }
                badges.put("🚫 Réseaux bloqués avant 18h")
            }
        }

        // Optional wallpaper switch if auto wallpaper mode is enabled
        if (store.wallpaperAutoMode == "mood" && store.photoBankFolderPath.isNotEmpty()) {
            CoachWallpaperHelper.applyRandomFromFolder(context, store)
        }

        CameraForegroundService.syncAccessChannels(context)
        store.adjustMood(-6, "A signé le contrat ${c.title}")
        store.adjustTrust(+5)
        store.db.upsertLongMemory("goal", "A signé le contrat « ${c.title} ».", importance = 4)

        val u = CoachVoiceStyleEngine.formatUserTag(store)
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = "C’est signé$u. « ${c.title} » est actif maintenant. Je veille dessus jusqu’au bout — ne me déçois pas.",
            notify = false,
            actionsJson = badges.toString()
        )
        return Pair(true, "Contrat signé et activé.")
    }

    fun declineContract(context: Context, contractId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val c = store.db.getContractById(contractId) ?: return Pair(false, "Contrat introuvable.")
        if (c.status != "proposed") return Pair(false, "Contrat déjà traité.")
        store.db.upsertContract(c.copy(status = "declined"))
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = "Pas prêt pour « ${c.title} » ? Soit. On verra quand tu auras plus de cran.",
            notify = false
        )
        return Pair(true, "Contrat refusé.")
    }

    /** Called every 60s inside `CoachEventEngine.runPeriodicTick` to settle finished contracts or enforce breaches! */
    fun evaluateActiveContractsTick(
        context: Context,
        store: CoachStore,
        prefs: PortalPreferences,
        telemetry: CoachLiveTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val actives = store.db.queryContracts(10).filter { it.status == "active" }
        if (actives.isEmpty()) return
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)

        for (c in actives) {
            if (nowMs >= c.expiresAt) {
                // CONTRACT COMPLETED! Grant massive reward + loyalty discount + XP!
                store.db.upsertContract(c.copy(status = "completed"))
                store.credit(c.rewardCredits, "bonus", "Contrat honoré : ${c.title}", "Engagement respecté jusqu’au terme.")
                store.loyaltyDiscountPct = maxOf(store.loyaltyDiscountPct, c.rewardDiscountPct)
                store.loyaltyDiscountUntilMs = maxOf(store.loyaltyDiscountUntilMs, nowMs + 48 * 3_600_000L)
                store.addDisciplineXp(85)
                store.adjustMood(-12, "Contrat « ${c.title} » honoré !")
                store.adjustTrust(+10)
                store.db.upsertLongMemory("victory", "A tenu le contrat « ${c.title} » jusqu’au bout.", importance = 5)
                CoachMemoryEngine.recordBehaviorNow(store, focusWins = 3, nowMs = nowMs)
                val u = CoachVoiceStyleEngine.formatUserTag(store)
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Chapeau$u. Contrat « ${c.title} » tenu jusqu’à la dernière seconde ! Je te verse +${c.rewardCredits} ${store.currencyLabel}, +85 XP et -${c.rewardDiscountPct}% de remise pendant 48h.",
                    notify = true,
                    actionsJson = JSONArray()
                        .put("🏆 Contrat honoré")
                        .put("💰 +${c.rewardCredits} ${store.currencyLabel}")
                        .put("🏷 -${c.rewardDiscountPct}% (48h)")
                        .toString()
                )
                continue
            }

            // Re-arm daily rules (e.g. No Social Before 18h each morning)
            if (c.ruleKind == RULE_NO_SOCIAL_BEFORE_18 && hour in 6..17) {
                val lockUntil18 = (cal.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, 18)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                }.timeInMillis
                var changed = false
                for (pkg in store.getManagedDistractionPackages()) {
                    val activeLock = prefs.getActiveAppLockRules(nowMs).any { it.packageName == pkg }
                    if (!activeLock) {
                        val label = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
                        prefs.setAppLockRule(pkg, label, lockUntil18)
                        changed = true
                    }
                }
                if (changed) CameraForegroundService.syncAccessChannels(context)
            }

            // Daily Cap 90 breach check
            if (c.ruleKind == RULE_DAILY_CAP_90 && telemetry.todayTotalMinutes > 100 && c.breaches == 0) {
                triggerContractBreach(context, store, c, "Plafond 90 min dépassé (${telemetry.todayTotalMinutes} min)", nowMs)
            }
        }
    }

    fun triggerContractBreach(context: Context, store: CoachStore, contract: CoachContractItem, reason: String, nowMs: Long = System.currentTimeMillis()) {
        store.db.upsertContract(contract.copy(status = "broken", breaches = contract.breaches + 1))
        store.debit(contract.penaltyCredits, "fine", "Contrat rompu : ${contract.title}", reason, allowZeroFloor = true)
        store.adjustMood(+18, "Contrat rompu : $reason")
        store.adjustTrust(-12)
        store.addDisciplineXp(-25)
        store.db.upsertLongMemory("excuse", "A rompu le contrat « ${contract.title} » ($reason).", importance = 4)
        CoachMemoryEngine.recordBehaviorNow(store, slips = 3, nowMs = nowMs)
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = "Contrat « ${contract.title} » rompu$u ($reason). J’applique la clause : -${contract.penaltyCredits} ${store.currencyLabel}. Tu avais signé.",
            notify = true,
            actionsJson = JSONArray()
                .put("📜 Contrat rompu")
                .put("⚡ -${contract.penaltyCredits} ${store.currencyLabel}")
                .toString()
        )
    }

    fun hasActiveMonkOrStrictContract(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Boolean =
        store.db.queryContracts(8).any { it.status == "active" && it.expiresAt > nowMs && it.ruleKind == RULE_MONK_MODE }
}
