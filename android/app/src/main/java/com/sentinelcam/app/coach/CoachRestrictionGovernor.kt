package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.storage.PortalPreferences
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * V52 Human Restriction Governor — the single decision layer between every automatic rule
 * (session cap, daily opens, drip-feed, scroll quota, friction, pickups…) and what the user actually feels.
 *
 * A strict robot cuts the instant a counter hits a number. A human:
 *  - looks at the person's TRUST, MOOD, STREAK and the TIME OF DAY (-> `leniency` 5..95, 4 stances),
 *  - gives a WARNING and a short GRACE ("finis ce que tu regardes") before cutting,
 *  - hands out a few JOKERS per day when he has been good ("je ferme les yeux cette fois"),
 *  - never cuts life-utility apps (messages, maps, banking, calls, work tools) nor genuine productive screens,
 *  - limits herself to a HARD-ACTION BUDGET per hour (mercy: no stacking of cuts, fines, freezes),
 *  - can be NEGOTIATED instantly on-device (`requestGrace`): joker, credit price, or an honest refusal with a counter-offer,
 *  - scales every duration/fine to her current stance and explains herself in plain, warm-but-firm French.
 */
object CoachRestrictionGovernor {

    enum class Stance(val labelFr: String, val key: String) {
        DETENDUE("Détendue", "relaxed"),
        JUSTE("Juste", "fair"),
        FERME("Ferme", "firm"),
        SEVERE("Sévère", "severe")
    }

    data class Climate(
        val leniency: Int,
        val stance: Stance,
        val jokersLeft: Int,
        val jokersMax: Int,
        val hardBudgetLeft: Int,
        val hardBudgetMax: Int,
        val freeBrowseSec: Int,
        val graceSec: Int
    )

    enum class Act { ALLOW, WARN, CUT }

    data class Verdict(
        val act: Act,
        val announce: Boolean,
        val graceSec: Int,
        val extraMin: Int,
        val line: String,
        val reEvalMs: Long
    )

    data class FrictionPlan(val skip: Boolean, val seconds: Int)

    data class GraceResult(val granted: Boolean, val minutes: Int, val price: Int, val usedJoker: Boolean, val line: String)

    private val UTILITY_TOKENS = listOf(
        "whatsapp", "telegram", "org.thoughtcrime.securesms", "messaging", ".mms", "dialer", "incallui", "telecom",
        "maps", "waze", "calendar", "deskclock", "clock", "alarm", "calculator", "camera", "uber", "bolt", "blablacar",
        "sncf", "ratp", "doctolib", "ameli", "impots", "authenticator", "bitwarden", "lastpass", "1password",
        "bank", "banque", "bourso", "revolut", "paypal", "lydia", "n26", "boursorama", "creditagricole",
        "com.google.android.gm", "outlook", "proton", "translate", "classroom", "teams", "slack", "zoom", "meet",
        "docs", "sheets", "drive", "notion", "obsidian", "keep", "anki", "duolingo", "contacts", "files", "documentsui"
    )

    private val cutUntil = ConcurrentHashMap<String, Long>()
    private val graceDeadline = ConcurrentHashMap<String, Long>()
    private val warnedAt = ConcurrentHashMap<String, Long>()
    private val jokerUsedKeys = ConcurrentHashMap<String, String>()

    @Volatile
    private var cachedClimate: Climate? = null
    @Volatile
    private var cachedClimateAt: Long = 0L

    fun isLifeUtility(pkg: String): Boolean {
        val low = pkg.lowercase(Locale.US)
        return low.isNotEmpty() && UTILITY_TOKENS.any { low.contains(it) }
    }

    /** Current "climate" — how tolerant she is right now. Cached for 4 s (called from the polling loop). */
    fun climate(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Climate {
        val cached = cachedClimate
        if (cached != null && nowMs - cachedClimateAt < 4_000L) return cached

        var s = 50.0
        s += (store.trustScore - 50) * 0.35
        s -= (store.moodScore - 45) * 0.30
        s += minOf(store.streakDays, 10) * 1.5
        if (store.grudgeUntilMs > nowMs) s -= 14.0
        if (store.softSpotUntilMs > nowMs) s += 12.0
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        if (hour >= 23 || hour < 6) s -= 10.0
        // Mercy: she has already been hard on him a lot today -> she softens (a human doesn't punish endlessly).
        val cutsToday = store.getHardActionsToday()
        if (cutsToday >= 6) s += 12.0 else if (cutsToday >= 4) s += 6.0
        val leniency = s.toInt().coerceIn(5, 95)

        val stance = when {
            leniency >= 68 -> Stance.DETENDUE
            leniency >= 45 -> Stance.JUSTE
            leniency >= 28 -> Stance.FERME
            else -> Stance.SEVERE
        }
        val hardMax = when (stance) {
            Stance.DETENDUE -> 2
            Stance.JUSTE -> 3
            Stance.FERME -> 4
            Stance.SEVERE -> 5
        }
        val hardLeft = (hardMax - store.countHardActionsLastHour(nowMs)).coerceAtLeast(0)
        val jokersMax = (2 + (if (store.streakDays >= 3) 1 else 0) + (if (store.trustScore >= 70) 1 else 0) + store.getBonusJokersToday()).coerceIn(2, 6)
        val jokersLeft = (jokersMax - store.getJokersUsedToday()).coerceAtLeast(0)
        val c = Climate(
            leniency = leniency,
            stance = stance,
            jokersLeft = jokersLeft,
            jokersMax = jokersMax,
            hardBudgetLeft = hardLeft,
            hardBudgetMax = hardMax,
            freeBrowseSec = (90 + leniency * 3).coerceIn(90, 330),
            graceSec = (20 + leniency / 2).coerceIn(25, 70)
        )
        cachedClimate = c
        cachedClimateAt = nowMs
        return c
    }

    fun invalidateClimate() {
        cachedClimate = null
    }

    fun scaleMinutes(base: Int, c: Climate): Int =
        (base * (1.35 - c.leniency / 100.0 * 0.85)).toInt().coerceAtLeast(5)

    fun scaleFine(base: Int, c: Climate): Int =
        (base * (1.30 - c.leniency / 100.0 * 0.80)).toInt().coerceAtLeast(10)

    /** Hard actions (cut an app, fine, freeze, takeover…) are rationed so restrictions never pile up. */
    fun canUseHardAction(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Boolean {
        val c = climate(store, nowMs)
        if (c.hardBudgetLeft <= 0) return false
        val minGapMs = 60_000L + c.leniency * 1_500L
        return (nowMs - store.lastHardActionAtMs) >= minGapMs
    }

    fun noteHardAction(store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        store.recordHardAction(nowMs)
        store.bumpHardActionsToday()
        store.lastHardActionAtMs = nowMs
        invalidateClimate()
    }

    val HARD_OPS: Set<String> = setOf(
        "disable_app_temp", "lock_app", "charge_fine", "freeze_screen_readonly", "lock_all_distractions",
        "activate_nuclear_detox", "pause_device", "impose_bedtime_now", "impose_cooldown_freeze",
        "quarantine_media", "lock_category", "lock_browsers_temp", "start_live_takeover", "trigger_simulated_call"
    )

    fun isHardOp(op: String): Boolean = HARD_OPS.contains(op.lowercase(Locale.US))

    /**
     * How long he may browse a distracting app before she even starts to react (a human lets you breathe).
     * Productive screens and life-utility apps are never "reacted to".
     */
    fun freeBrowseSecFor(store: CoachStore, profile: CoachAppProfile?, nowMs: Long = System.currentTimeMillis()): Int {
        val c = climate(store, nowMs)
        var sec = c.freeBrowseSec
        val addiction = profile?.addictionScore ?: 30
        // The more addictive the app is for HIM, the shorter the leash — but never below 60 s.
        sec -= ((addiction - 40).coerceAtLeast(0) * 1.5).toInt()
        return sec.coerceIn(60, 330)
    }

    fun frictionPlan(store: CoachStore, pkg: String, profile: CoachAppProfile?, screenCtx: LiveScreenContext?, nowMs: Long = System.currentTimeMillis()): FrictionPlan {
        val c = climate(store, nowMs)
        if (isLifeUtility(pkg)) return FrictionPlan(true, 0)
        if (screenCtx?.topic == "productive_work") return FrictionPlan(true, 0)
        val addiction = profile?.addictionScore ?: 30
        if (addiction < 35) return FrictionPlan(true, 0)
        if (c.leniency >= 65 && addiction < 70) return FrictionPlan(true, 0)
        val sec = (4 + (100 - c.leniency) / 12).coerceIn(6, 12)
        return FrictionPlan(false, sec)
    }

    fun frictionGraceMs(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Long =
        (10 + climate(store, nowMs).leniency / 6).coerceIn(10, 26) * 60_000L

    /**
     * Called each time a rule's LIMIT is reached (and while it stays reached).
     * Returns ALLOW (joker / utility / pass), WARN (grace period, no block) or CUT (really block).
     */
    fun decideAtLimit(
        context: Context,
        store: CoachStore,
        pkg: String,
        appName: String,
        kind: String,
        cutUntilMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Verdict {
        val key = "$pkg|$kind"
        val standing = cutUntil[key] ?: 0L
        if (standing > nowMs) {
            return Verdict(Act.CUT, false, 0, 0, cutLine(kind, appName, standing, climate(store, nowMs)), 0L)
        } else if (standing != 0L) {
            cutUntil.remove(key)
        }
        if (isLifeUtility(pkg) || store.hasActivePassFor(pkg, nowMs)) {
            return Verdict(Act.ALLOW, false, 0, 0, "", 0L)
        }
        val c = climate(store, nowMs)
        val today = store.todayDateKey()

        // 1) Joker — first limit hit of the day on this app/rule, when he has been decent.
        if (jokerUsedKeys[key] != today && c.jokersLeft > 0 && c.leniency >= 45) {
            jokerUsedKeys[key] = today
            store.incrementJokersUsedToday()
            invalidateClimate()
            val extra = if (c.leniency >= 68) 8 else 5
            val left = (c.jokersLeft - 1).coerceAtLeast(0)
            return Verdict(
                Act.ALLOW, true, 0, extra,
                jokerLine(kind, appName, extra, left),
                0L
            )
        }

        // 2) Grace window: warn first, cut only if he ignores it.
        val deadline = graceDeadline[key]
        if (deadline == null) {
            val d = nowMs + c.graceSec * 1_000L
            graceDeadline[key] = d
            return Verdict(Act.WARN, true, c.graceSec, 0, warnLine(kind, appName, c), c.graceSec * 1_000L)
        }
        if (nowMs < deadline) {
            return Verdict(Act.WARN, false, ((deadline - nowMs) / 1_000L).toInt(), 0, "", deadline - nowMs)
        }

        // 3) Grace consumed -> a real, explained cut (and it counts against her hourly hard budget).
        graceDeadline.remove(key)
        cutUntil[key] = cutUntilMs
        noteHardAction(store, nowMs)
        return Verdict(Act.CUT, true, 0, 0, cutLine(kind, appName, cutUntilMs, c), 0L)
    }

    fun clearForPackage(pkg: String) {
        val prefix = "$pkg|"
        cutUntil.keys.filter { it.startsWith(prefix) }.forEach { cutUntil.remove(it) }
        graceDeadline.keys.filter { it.startsWith(prefix) }.forEach { graceDeadline.remove(it) }
    }

    fun markWarnedOnce(key: String, ttlMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = warnedAt[key] ?: 0L
        if (nowMs - last < ttlMs) return false
        warnedAt[key] = nowMs
        if (warnedAt.size > 120) warnedAt.clear()
        return true
    }

    private fun warnLine(kind: String, app: String, c: Climate): String {
        val tail = when (c.stance) {
            Stance.DETENDUE -> "Pas de panique, prends ton temps pour finir."
            Stance.JUSTE -> "Conclus tranquillement."
            else -> "Ne me fais pas répéter."
        }
        return when (kind) {
            "session" -> listOf(
                "Ça fait un moment que tu es sur $app. Termine ce que tu regardes, dans ~${c.graceSec}s je te demande de lever le nez. $tail",
                "Petite pause en vue sur $app dans ~${c.graceSec}s. Finis ta vidéo, pas besoin d’en lancer une autre. $tail"
            ).random()
            "opens" -> listOf(
                "Tu rouvres encore $app… Je te laisse finir cette fois, mais c’est la dernière avant que je t’arrête pour aujourd’hui. $tail",
                "Ça commence à faire beaucoup d’ouvertures de $app aujourd’hui. Je te laisse ${c.graceSec}s pour conclure. $tail"
            ).random()
            "drip" -> listOf(
                "Ta dose de $app touche à sa fin. Conclus, je coupe dans ~${c.graceSec}s. $tail",
                "Dernière minute sur $app pour cette fenêtre. Termine ce que tu fais. $tail"
            ).random()
            else -> "Je vais bientôt te demander de lâcher $app. $tail"
        }
    }

    private fun jokerLine(kind: String, app: String, extraMin: Int, jokersLeft: Int): String {
        val base = listOf(
            "Bon… tu as été correct aujourd’hui, je ferme les yeux ${extraMin} min de plus sur $app.",
            "Allez, je suis de bonne humeur : +${extraMin} min sur $app. Ne t’habitue pas.",
            "Ok, ${extraMin} minutes de rab sur $app, c’est un joker que tu as mérité."
        ).random()
        return "$base (Il t’en reste $jokersLeft aujourd’hui.)"
    }

    private fun cutLine(kind: String, app: String, untilMs: Long, c: Climate): String {
        val min = (((untilMs - System.currentTimeMillis()) / 60_000L).toInt()).coerceAtLeast(1)
        val dur = if (min >= 90) "jusqu’à demain" else "pendant ~$min min"
        val ask = "Si c’est vraiment important, dis-le moi : on peut s’arranger."
        return when (kind) {
            "session" -> when (c.stance) {
                Stance.DETENDUE -> "Voilà, on fait une pause sur $app $dur. Respire, bois un verre d’eau, tu reviens après. $ask"
                Stance.JUSTE -> "Tu as eu ta session sur $app. Pause $dur, ça te fera du bien. $ask"
                else -> "Session terminée sur $app : coupée $dur. Je t’avais prévenu. $ask"
            }
            "opens" -> when (c.stance) {
                Stance.DETENDUE, Stance.JUSTE -> "Tu as déjà beaucoup ouvert $app aujourd’hui. On s’arrête là jusqu’à demain, c’est mieux pour toi. $ask"
                else -> "Trop d’ouvertures de $app aujourd’hui. Fermé jusqu’à demain. $ask"
            }
            "drip" -> "Ta dose de $app est consommée. La prochaine fenêtre s’ouvre $dur. $ask"
            else -> "$app est mis en pause $dur. $ask"
        }
    }

    /** Non-blocking floating warning with 3 live buttons (finish / close / ask for more). */
    fun showSoftWarning(context: Context, store: CoachStore, pkg: String, appName: String, line: String) {
        if (line.isBlank()) return
        val members = CoachCouncilEngine.getActiveMembers(store)
        val spk = members.firstOrNull()
        val appCtx = context.applicationContext
        CoachFloatingPresenceOverlay.showInteractive(
            context = appCtx,
            message = line,
            speakerId = spk?.id,
            speakerName = spk?.name,
            choices = listOf("Je finis", "Je ferme $appName", "⏱ +5 min ?"),
            durationMs = 10_000L,
            choiceHandler = { choice ->
                when {
                    choice.startsWith("Je ferme") -> {
                        CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = true)
                        CoachAppLearningEngine.markAppCutOrLeft(pkg, appName)
                        SentinelAccessibilityService.requestPressHome()
                    }
                    choice.startsWith("⏱") -> {
                        Thread {
                            val r = requestGrace(appCtx, store, pkg, appName, 5)
                            CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, spk?.id, spk?.name)
                        }.start()
                    }
                    else -> Unit
                }
            }
        )
    }

    /**
     * Instant on-device negotiation (no LLM round-trip): a joker if she is in a good place,
     * a discounted credit price if he can pay, or an honest refusal with a counter-offer.
     */
    fun requestGrace(
        context: Context,
        store: CoachStore,
        pkg: String,
        appName: String,
        requestedMin: Int,
        nowMs: Long = System.currentTimeMillis()
    ): GraceResult {
        val c = climate(store, nowMs)
        val minutes = requestedMin.coerceIn(3, 30)
        val cur = store.currencyLabel

        val brokeRecently = try {
            store.db.queryRecentPromises(4).any {
                it.status == "broken" && it.brokenAt > 0L && (nowMs - it.brokenAt) < 40 * 60_000L &&
                    (it.targetPkg == pkg || it.targetPkg == "__any_distraction__")
            }
        } catch (_: Throwable) {
            false
        }
        if (brokeRecently && c.leniency < 62) {
            return GraceResult(false, 0, 0, false, "Pas tout de suite : tu as brisé ta promesse il n’y a pas longtemps. Laisse passer un peu de temps et redemande-moi.")
        }

        if (c.jokersLeft > 0 && c.leniency >= 42) {
            store.incrementJokersUsedToday()
            invalidateClimate()
            applyGrant(context, store, pkg, appName, minutes, nowMs)
            val left = (c.jokersLeft - 1).coerceAtLeast(0)
            return GraceResult(true, minutes, 0, true, "Allez, $minutes min offertes sur $appName. C’est un joker (il t’en reste $left aujourd’hui).")
        }

        val factor = when {
            c.leniency >= 60 -> 0.5
            c.leniency >= 40 -> 0.8
            else -> 1.1
        }
        val price = (store.computePassPrice(minutes, pkg, nowMs) * factor).toInt().coerceAtLeast(5)
        if (store.balance >= price) {
            store.debit(price, "pass", "Rab négocié ($appName)", "$minutes min obtenues en demandant poliment.", allowZeroFloor = true)
            applyGrant(context, store, pkg, appName, minutes, nowMs)
            store.adjustTrust(+1)
            return GraceResult(true, minutes, price, false, "D’accord pour $minutes min sur $appName. Ça fait $price $cur, et on est quittes.")
        }
        return GraceResult(false, 0, price, false, "Je veux bien, mais il te faudrait $price $cur et tu n’as pas assez. Fais un petit défi ou une pause de 5 min, et on en reparle.")
    }

    private fun applyGrant(context: Context, store: CoachStore, pkg: String, appName: String, minutes: Int, nowMs: Long) {
        store.grantTimedPass(pkg, appName, minutes, nowMs)
        try { PortalPreferences(context).removeAppLockRule(pkg) } catch (_: Throwable) {}
        CoachAppLearningEngine.enableAppNow(context, store, pkg, CoachAppLearningEngine.TIER_SURVEILLANCE, nowMs)
        store.setScrollCooldownUntilMs(pkg, 0L)
        CoachFrictionGateActivity.grantGrace(pkg, nowMs + minutes * 60_000L)
        clearForPackage(pkg)
        CoachAppBlockOverlay.dismissNow()
        com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
        com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(context)
    }

    fun buildLlmBlock(store: CoachStore, nowMs: Long = System.currentTimeMillis()): String {
        val c = climate(store, nowMs)
        return "POSTURE DE CONTRÔLE ACTUELLE : ${c.stance.labelFr} (tolérance ${c.leniency}/100) | jokers restants ${c.jokersLeft}/${c.jokersMax} | coups durs encore permis cette heure ${c.hardBudgetLeft}/${c.hardBudgetMax} | temps libre avant de réagir ≈ ${c.freeBrowseSec / 60} min ${c.freeBrowseSec % 60}s | coups durs aujourd’hui ${store.getHardActionsToday()}"
    }
}
