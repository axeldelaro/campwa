package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

data class EscapeChainEdge(
    val fromPkg: String,
    val fromName: String,
    val toPkg: String,
    val toName: String,
    val count: Int
)

data class AppEntryLearningResult(
    val profile: CoachAppProfile,
    val escapeFromPkg: String?,
    val escapeFromName: String?,
    val sprungTrap: CoachActiveTrap?
)

/**
 * V50 Continuous App Learning, Dynamic Tiering & Active Psychological Traps Engine:
 * - Profiles every non-essential app in real time: daily/total opens, active seconds, longest binge,
 *   scroll intensity, peak vulnerability hour, escape chains (A blocked/left -> B opened within 90s),
 *   compliance score, and evolving Addiction Score (0..100).
 * - Replaces blanket "lock everything at minute 0" with 7 AI-controlled dynamic per-app tiers:
 *   `observation` -> `surveillance` -> `friction` -> `drip_feed` -> `quota` -> `disabled_temp` -> `quarantine`.
 * - Tracks live psychological traps (`bait_unlock`, `forbidden_dare`, `escape_ambush`) at 0 ms.
 */
object CoachAppLearningEngine {

    const val TIER_OBSERVATION = "observation"
    const val TIER_SURVEILLANCE = "surveillance"
    const val TIER_FRICTION = "friction"
    const val TIER_DRIP_FEED = "drip_feed"
    const val TIER_QUOTA = "quota"
    const val TIER_DISABLED_TEMP = "disabled_temp"
    const val TIER_QUARANTINE = "quarantine"

    const val TRAP_BAIT_UNLOCK = "bait_unlock"
    const val TRAP_FORBIDDEN_DARE = "forbidden_dare"
    const val TRAP_ESCAPE_AMBUSH = "escape_ambush"

    private val lock = Any()
    @Volatile
    private var lastRestrictedOrClosedPkg: String? = null
    @Volatile
    private var lastRestrictedOrClosedName: String? = null
    @Volatile
    private var lastRestrictedOrClosedAtMs: Long = 0L

    fun tierLabelFr(tier: String): String = when (tier) {
        TIER_OBSERVATION -> "Observation silencieuse"
        TIER_SURVEILLANCE -> "Surveillance active"
        TIER_FRICTION -> "Sas de friction"
        TIER_DRIP_FEED -> "Compte-gouttes"
        TIER_QUOTA -> "Quota serré"
        TIER_DISABLED_TEMP -> "Désactivée temp."
        TIER_QUARANTINE -> "Quarantaine stricte"
        else -> "Surveillance"
    }

    /** Seeds smart graduated initial profiles for installed non-essential apps (never bricking everything at once!). */
    fun seedInitialProfilesIfNeeded(context: Context, store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        val existing = store.db.queryAppProfiles(10)
        if (existing.size >= 4) return
        val dayKey = store.todayDateKey()
        val apps = CoachControlExecutor.listInstalledUserApps(context)
        val usageMap = try {
            ScreenTimeHelper.computeTodayUsageSecByPackage(context)
        } catch (_: Throwable) {
            emptyMap()
        }
        var seededCount = 0
        for (app in apps) {
            if (CoachRestrictionGovernor.isLifeUtility(app.packageName)) continue
            if (store.db.getAppProfile(app.packageName) != null) continue
            val cat = ScreenTimeHelper.getAppCategoryForPackage(context, app.packageName) ?: "other"
            val usedToday = (usageMap[app.packageName] ?: 0L).toInt().coerceAtLeast(0)
            val isShortVideo = app.packageName.contains("musically", true) ||
                app.packageName.contains("trill", true) ||
                app.packageName.contains("instagram", true) ||
                app.packageName.contains("snapchat", true)
            val initialTier = if (isShortVideo) TIER_SURVEILLANCE else TIER_OBSERVATION
            val initialAddiction = when {
                isShortVideo -> 38
                cat == "social" || cat == "video" -> 28
                cat == "games" || cat == "shopping" -> 20
                usedToday >= 600 -> 28
                else -> 12
            }
            val initialMaxOpens = if (isShortVideo) 12 else 0
            val initialMaxSession = when {
                isShortVideo -> 15
                cat == "social" || cat == "video" -> 20
                else -> 0
            }
            val prompt = when {
                isShortVideo || cat == "social" -> "Tu passes sur ${app.appName} pour quelque chose de précis, ou juste par réflexe ?"
                else -> ""
            }
            store.db.upsertAppProfile(
                CoachAppProfile(
                    packageName = app.packageName,
                    appName = app.appName,
                    category = cat,
                    opensToday = if (usedToday > 0) 1 else 0,
                    opensTotal = if (usedToday > 0) 1 else 0,
                    dayKey = dayKey,
                    totalSec7d = usedToday,
                    todaySec = usedToday,
                    longestSessionSec = usedToday.coerceAtMost(900),
                    swipesTotal = 0,
                    complianceScore = 50,
                    addictionScore = initialAddiction,
                    peakHour = -1,
                    escapeToJson = "{}",
                    controlTier = initialTier,
                    disabledUntilMs = 0L,
                    disabledReason = "",
                    disabledBy = "",
                    maxDailyOpens = initialMaxOpens,
                    maxSessionMin = initialMaxSession,
                    sessionCooldownUntilMs = 0L,
                    frictionPrompt = prompt,
                    lastOpenedAt = 0L,
                    lastClosedAt = 0L,
                    updatedAt = nowMs
                )
            )
            seededCount++
            if (seededCount >= 35) break
        }
    }

    fun getOrCreateProfile(context: Context, store: CoachStore, pkg: String, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val dayKey = store.todayDateKey()
        val existing = store.db.getAppProfile(pkg)
        if (existing != null) {
            return if (existing.dayKey != dayKey) {
                val decayedAddiction = (existing.addictionScore - 6).coerceAtLeast(10)
                val steppedTier = if (existing.complianceScore >= 60) {
                    stepTierDown(existing.controlTier)
                } else {
                    existing.controlTier
                }
                val rolled = existing.copy(
                    dayKey = dayKey,
                    opensToday = 0,
                    todaySec = 0,
                    totalSec7d = (existing.totalSec7d * 6) / 7,
                    addictionScore = decayedAddiction,
                    controlTier = if (CoachRestrictionGovernor.isLifeUtility(pkg)) TIER_OBSERVATION else steppedTier,
                    updatedAt = nowMs
                )
                store.db.upsertAppProfile(rolled)
                rolled
            } else {
                existing
            }
        }
        val appName = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
        val cat = ScreenTimeHelper.getAppCategoryForPackage(context, pkg) ?: "other"
        val isUtil = CoachRestrictionGovernor.isLifeUtility(pkg)
        val tier = when {
            isUtil -> TIER_OBSERVATION
            cat == "social" -> TIER_SURVEILLANCE
            else -> TIER_OBSERVATION
        }
        val created = CoachAppProfile(
            packageName = pkg,
            appName = appName,
            category = cat,
            opensToday = 0,
            opensTotal = 0,
            dayKey = dayKey,
            totalSec7d = 0,
            todaySec = 0,
            longestSessionSec = 0,
            swipesTotal = 0,
            complianceScore = 50,
            addictionScore = when {
                isUtil -> 5
                cat == "social" || cat == "video" -> 28
                else -> 12
            },
            peakHour = -1,
            escapeToJson = "{}",
            controlTier = tier,
            disabledUntilMs = 0L,
            disabledReason = "",
            disabledBy = "",
            maxDailyOpens = if (!isUtil && cat == "social") 12 else 0,
            maxSessionMin = if (!isUtil && (cat == "social" || cat == "video")) 18 else 0,
            sessionCooldownUntilMs = 0L,
            frictionPrompt = "",
            lastOpenedAt = 0L,
            lastClosedAt = 0L,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(created)
        return created
    }

    /** Records that the user was just kicked/restricted on `pkg` so we detect which escape app he runs to next! */
    fun markAppCutOrLeft(pkg: String, appName: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            lastRestrictedOrClosedPkg = pkg
            lastRestrictedOrClosedName = appName
            lastRestrictedOrClosedAtMs = nowMs
        }
    }

    /** Called at 0 ms whenever user enters a non-essential foreground app. Learns opens, escape chains & catches traps! */
    fun onAppEntered(
        context: Context,
        store: CoachStore,
        pkg: String,
        nowMs: Long = System.currentTimeMillis()
    ): AppEntryLearningResult {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val debounceOpen = (nowMs - base.lastOpenedAt) < 12_000L
        val nextOpensToday = if (debounceOpen) base.opensToday else base.opensToday + 1
        val nextOpensTotal = if (debounceOpen) base.opensTotal else base.opensTotal + 1

        // Detect escape chain (e.g. blocked/cut on TikTok -> jumps to Instagram within 90s!)
        var escFromPkg: String? = null
        var escFromName: String? = null
        synchronized(lock) {
            val prevPkg = lastRestrictedOrClosedPkg
            if (!prevPkg.isNullOrBlank() && prevPkg != pkg && (nowMs - lastRestrictedOrClosedAtMs) in 1_000L..90_000L) {
                escFromPkg = prevPkg
                escFromName = lastRestrictedOrClosedName ?: ScreenTimeHelper.resolveAppName(context.packageManager, prevPkg)
                lastRestrictedOrClosedAtMs = 0L
            }
        }
        if (escFromPkg != null) {
            val prevProf = getOrCreateProfile(context, store, escFromPkg!!, nowMs)
            val obj = try { JSONObject(prevProf.escapeToJson) } catch (_: Throwable) { JSONObject() }
            obj.put(pkg, obj.optInt(pkg, 0) + 1)
            store.db.upsertAppProfile(prevProf.copy(escapeToJson = obj.toString(), updatedAt = nowMs))
        }

        // Auto-clear expired temporary disable cleanly
        val stillDisabled = base.disabledUntilMs > nowMs
        val cleanTier = if (base.controlTier == TIER_DISABLED_TEMP && !stillDisabled) {
            if (base.addictionScore >= 55) TIER_FRICTION else TIER_SURVEILLANCE
        } else {
            base.controlTier
        }

        val updatedScore = computeAddictionScore(
            opensToday = nextOpensToday,
            todaySec = base.todaySec,
            longestSessionSec = base.longestSessionSec,
            swipesTotal = base.swipesTotal,
            complianceScore = base.complianceScore,
            isLateNight = hour >= 22 || hour < 6,
            isDistractionCat = base.category in setOf("social", "video", "games", "shopping")
        )

        val updated = base.copy(
            opensToday = nextOpensToday,
            opensTotal = nextOpensTotal,
            peakHour = if (base.peakHour < 0 || nextOpensToday >= 2) hour else base.peakHour,
            addictionScore = updatedScore,
            controlTier = cleanTier,
            disabledUntilMs = if (stillDisabled) base.disabledUntilMs else 0L,
            lastOpenedAt = nowMs,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)

        // Check active psychological traps at 0 ms!
        val armed = store.db.queryArmedTraps(nowMs)
        val sprung = armed.firstOrNull { trap ->
            trap.targetPkg == pkg || (trap.targetPkg == "__any_distraction__" && store.isDistractionPackage(pkg))
        }?.let { hit ->
            val delaySec = ((nowMs - hit.armedAt) / 1_000L).toInt().coerceAtLeast(1)
            val marked = hit.copy(status = "sprung", triggeredAt = nowMs, triggerDelaySec = delaySec)
            store.db.upsertTrap(marked)
            marked
        }

        return AppEntryLearningResult(
            profile = updated,
            escapeFromPkg = escFromPkg,
            escapeFromName = escFromName,
            sprungTrap = sprung
        )
    }

    /** Called every 3 seconds while the user stays inside a non-essential app. */
    fun onAppHeartbeat(
        context: Context,
        store: CoachStore,
        pkg: String,
        deltaSec: Int,
        currentSessionSec: Int,
        nowMs: Long = System.currentTimeMillis()
    ): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val nextToday = base.todaySec + deltaSec.coerceIn(0, 15)
        val next7d = base.totalSec7d + deltaSec.coerceIn(0, 15)
        val nextLongest = maxOf(base.longestSessionSec, currentSessionSec)
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val isUtil = CoachRestrictionGovernor.isLifeUtility(pkg)
        val score = if (isUtil) {
            5
        } else {
            computeAddictionScore(
                opensToday = base.opensToday,
                todaySec = nextToday,
                longestSessionSec = nextLongest,
                swipesTotal = base.swipesTotal,
                complianceScore = base.complianceScore,
                isLateNight = hour >= 22 || hour < 6,
                isDistractionCat = base.category in setOf("social", "video", "games", "shopping")
            )
        }
        // Organic learning: promote only on genuinely high repetitive addiction (never harass utility apps)
        val autoTier = when {
            isUtil -> TIER_OBSERVATION
            base.controlTier == TIER_OBSERVATION && score >= 58 -> TIER_SURVEILLANCE
            base.controlTier == TIER_SURVEILLANCE && score >= 78 -> TIER_FRICTION
            else -> base.controlTier
        }
        val updated = base.copy(
            todaySec = nextToday,
            totalSec7d = next7d,
            longestSessionSec = nextLongest,
            addictionScore = score,
            controlTier = autoTier,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        return updated
    }

    fun onAppScrolled(context: Context, store: CoachStore, pkg: String, nowMs: Long = System.currentTimeMillis()) {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val nextSwipes = base.swipesTotal + 1
        val nextScore = (base.addictionScore + if (nextSwipes % 5 == 0) 2 else 0).coerceAtMost(100)
        store.db.upsertAppProfile(base.copy(swipesTotal = nextSwipes, addictionScore = nextScore, updatedAt = nowMs))
    }

    fun recordCompliance(store: CoachStore, pkg: String, obeyed: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val base = store.db.getAppProfile(pkg) ?: return
        val delta = if (obeyed) +6 else -8
        store.db.upsertAppProfile(
            base.copy(
                complianceScore = (base.complianceScore + delta).coerceIn(0, 100),
                updatedAt = nowMs
            )
        )
    }

    /** Temporarily disables a specific app via the 0-ms native overlay with a custom AI reason! */
    fun disableAppTemporarily(
        context: Context,
        store: CoachStore,
        pkg: String,
        durationMin: Int,
        reason: String,
        byName: String,
        nowMs: Long = System.currentTimeMillis()
    ): CoachAppProfile {
        val safeMin = durationMin.coerceIn(5, 720)
        val until = nowMs + safeMin * 60_000L
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val updated = base.copy(
            controlTier = TIER_DISABLED_TEMP,
            disabledUntilMs = until,
            disabledReason = reason.trim().ifEmpty { "Désactivée temporairement par $byName." }.take(220),
            disabledBy = byName.trim().ifEmpty { store.coachName }.take(40),
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        markAppCutOrLeft(pkg, updated.appName, nowMs)
        // Also cancel any active pass on this app if AI deliberately disables it!
        store.db.deletePassesForTarget(pkg)
        CameraForegroundService.syncAccessChannels(context)
        com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(context)
        return updated
    }

    fun enableAppNow(context: Context, store: CoachStore, pkg: String, nextTier: String = TIER_SURVEILLANCE, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val updated = base.copy(
            controlTier = nextTier,
            disabledUntilMs = 0L,
            disabledReason = "",
            sessionCooldownUntilMs = 0L,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CoachRestrictionGovernor.clearForPackage(pkg)
        CameraForegroundService.syncAccessChannels(context)
        com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(context)
        return updated
    }

    private fun stepTierDown(tier: String): String = when (tier) {
        TIER_QUARANTINE -> TIER_QUOTA
        TIER_DISABLED_TEMP -> TIER_SURVEILLANCE
        TIER_QUOTA -> TIER_DRIP_FEED
        TIER_DRIP_FEED -> TIER_FRICTION
        TIER_FRICTION -> TIER_SURVEILLANCE
        TIER_SURVEILLANCE -> TIER_OBSERVATION
        else -> TIER_OBSERVATION
    }

    /** V52 migration helper: lifts overly tight v50 caps without resetting learned history or trust. */
    fun humanizeExistingProfilesV52(store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        for (p in store.db.queryAppProfiles(60)) {
            if (CoachRestrictionGovernor.isLifeUtility(p.packageName)) {
                store.db.upsertAppProfile(
                    p.copy(
                        controlTier = TIER_OBSERVATION,
                        addictionScore = 5,
                        maxDailyOpens = 0,
                        maxSessionMin = 0,
                        disabledUntilMs = 0L,
                        disabledReason = "",
                        sessionCooldownUntilMs = 0L,
                        updatedAt = nowMs
                    )
                )
                continue
            }
            val nextOpens = if (p.maxDailyOpens in 1..10) 12 else p.maxDailyOpens
            val nextSession = if (p.maxSessionMin in 1..12) 15 else p.maxSessionMin
            val nextTier = if (p.controlTier in setOf(TIER_FRICTION, TIER_DRIP_FEED, TIER_QUOTA) && p.addictionScore < 65) {
                TIER_SURVEILLANCE
            } else {
                p.controlTier
            }
            if (nextOpens != p.maxDailyOpens || nextSession != p.maxSessionMin || nextTier != p.controlTier || p.sessionCooldownUntilMs > 0L) {
                store.db.upsertAppProfile(
                    p.copy(
                        maxDailyOpens = nextOpens,
                        maxSessionMin = nextSession,
                        controlTier = nextTier,
                        sessionCooldownUntilMs = 0L,
                        updatedAt = nowMs
                    )
                )
            }
        }
    }

    /** Deliberately relaxes one app by one control tier (used by the AI `relax_app_tier` tool). */
    fun relaxAppTierOneStep(context: Context, store: CoachStore, pkg: String, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val nextTier = stepTierDown(base.controlTier)
        val updated = base.copy(
            controlTier = nextTier,
            disabledUntilMs = 0L,
            disabledReason = "",
            sessionCooldownUntilMs = 0L,
            maxDailyOpens = if (base.maxDailyOpens > 0) (base.maxDailyOpens + 4).coerceAtMost(30) else 0,
            maxSessionMin = if (base.maxSessionMin > 0) (base.maxSessionMin + 5).coerceAtMost(45) else 0,
            addictionScore = (base.addictionScore - 8).coerceAtLeast(10),
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CoachRestrictionGovernor.clearForPackage(pkg)
        CameraForegroundService.syncAccessChannels(context)
        com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(context)
        return updated
    }

    /** Organic de-escalation: rewards sustained good behavior by stepping down tightened apps automatically. */
    fun relaxProfilesOnGoodBehavior(store: CoachStore, nowMs: Long = System.currentTimeMillis()): List<String> {
        if (!store.canRunScenario("v52_organic_relax", 6L * 3600_000L, nowMs)) return emptyList()
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        if (climate.leniency < 58 && store.trustScore < 65) return emptyList()
        store.markScenarioRan("v52_organic_relax", nowMs)

        val candidates = store.db.queryAppProfiles(24).filter {
            !CoachRestrictionGovernor.isLifeUtility(it.packageName) &&
                it.disabledUntilMs <= nowMs &&
                it.controlTier in setOf(TIER_QUARANTINE, TIER_QUOTA, TIER_DRIP_FEED, TIER_FRICTION)
        }.take(2)

        val relaxedNames = ArrayList<String>()
        for (p in candidates) {
            val nextTier = stepTierDown(p.controlTier)
            store.db.upsertAppProfile(
                p.copy(
                    controlTier = nextTier,
                    addictionScore = (p.addictionScore - 6).coerceAtLeast(12),
                    complianceScore = (p.complianceScore + 3).coerceAtMost(100),
                    updatedAt = nowMs
                )
            )
            relaxedNames.add(p.appName)
        }
        return relaxedNames
    }

    fun setAppTier(
        context: Context,
        store: CoachStore,
        pkg: String,
        tier: String,
        reason: String = "",
        byName: String = store.coachName,
        nowMs: Long = System.currentTimeMillis()
    ): CoachAppProfile {
        val cleanTier = when (tier.lowercase(Locale.US)) {
            TIER_OBSERVATION, "libre" -> TIER_OBSERVATION
            TIER_SURVEILLANCE -> TIER_SURVEILLANCE
            TIER_FRICTION, "sas" -> TIER_FRICTION
            TIER_DRIP_FEED, "compte_gouttes" -> TIER_DRIP_FEED
            TIER_QUOTA -> TIER_QUOTA
            TIER_DISABLED_TEMP, "desactivee", "disabled" -> TIER_DISABLED_TEMP
            TIER_QUARANTINE, "quarantaine" -> TIER_QUARANTINE
            else -> TIER_SURVEILLANCE
        }
        if (cleanTier == TIER_DISABLED_TEMP) {
            return disableAppTemporarily(context, store, pkg, 45, reason, byName, nowMs)
        }
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val updated = base.copy(
            controlTier = cleanTier,
            disabledUntilMs = if (cleanTier == TIER_QUARANTINE) nowMs + 24L * 3600_000L else 0L,
            disabledReason = if (reason.isNotBlank()) reason.take(220) else base.disabledReason,
            disabledBy = byName.take(40),
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CameraForegroundService.syncAccessChannels(context)
        return updated
    }

    fun setAppDailyOpensCap(context: Context, store: CoachStore, pkg: String, maxOpens: Int, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val clean = maxOpens.coerceIn(0, 50)
        val updated = base.copy(
            maxDailyOpens = clean,
            controlTier = if (clean > 0 && base.controlTier == TIER_OBSERVATION) TIER_QUOTA else base.controlTier,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CameraForegroundService.syncAccessChannels(context)
        return updated
    }

    fun setAppSessionCap(context: Context, store: CoachStore, pkg: String, maxMin: Int, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        val clean = maxMin.coerceIn(0, 60)
        val updated = base.copy(
            maxSessionMin = clean,
            controlTier = if (clean > 0 && base.controlTier == TIER_OBSERVATION) TIER_QUOTA else base.controlTier,
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CameraForegroundService.syncAccessChannels(context)
        return updated
    }

    fun setAppFrictionPrompt(context: Context, store: CoachStore, pkg: String, prompt: String, seconds: Int = 0, nowMs: Long = System.currentTimeMillis()): CoachAppProfile {
        val base = getOrCreateProfile(context, store, pkg, nowMs)
        if (seconds > 0) store.frictionGateSec = seconds.coerceIn(5, 30)
        val updated = base.copy(
            controlTier = if (base.controlTier == TIER_DISABLED_TEMP) base.controlTier else TIER_FRICTION,
            frictionPrompt = prompt.trim().take(200),
            updatedAt = nowMs
        )
        store.db.upsertAppProfile(updated)
        CameraForegroundService.syncAccessChannels(context)
        return updated
    }

    /**
     * Arms a REAL psychological trap watched at 0 ms:
     * - `bait_unlock`: temporarily unlocks/lifts restriction on a tempting app to test if he falls for the bait!
     * - `forbidden_dare`: challenges him NOT to touch a tempting app for X minutes.
     * - `escape_ambush`: secretly watches his learned #1 escape app after restricting another app.
     */
    fun armTrap(
        context: Context,
        store: CoachStore,
        kind: String,
        targetPkg: String,
        targetName: String,
        durationMin: Int,
        speakerId: String,
        speakerName: String,
        setupMessage: String,
        punishmentHint: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): CoachActiveTrap {
        val cleanKind = when (kind.lowercase(Locale.US)) {
            TRAP_BAIT_UNLOCK, "bait", "appat" -> TRAP_BAIT_UNLOCK
            TRAP_ESCAPE_AMBUSH, "ambush", "embuscade" -> TRAP_ESCAPE_AMBUSH
            else -> TRAP_FORBIDDEN_DARE
        }
        val safeMin = durationMin.coerceIn(3, 60)
        if (cleanKind == TRAP_BAIT_UNLOCK && targetPkg != "__any_distraction__") {
            // Deliberately open the door so the bait is 100% real and tempting!
            enableAppNow(context, store, targetPkg, TIER_OBSERVATION, nowMs)
            val prefs = PortalPreferences(context)
            prefs.removeAppLockRule(targetPkg)
            store.setScrollCooldownUntilMs(targetPkg, 0L)
            CoachFrictionGateActivity.grantGrace(targetPkg, nowMs + safeMin * 60_000L)
        }
        val trap = CoachActiveTrap(
            id = "trap-${CryptoProtocol.randomHex(5)}",
            kind = cleanKind,
            targetPkg = targetPkg,
            targetName = targetName,
            createdById = speakerId,
            createdByName = speakerName,
            setupMessage = setupMessage.take(240),
            armedAt = nowMs,
            expiresAt = nowMs + safeMin * 60_000L,
            status = "armed",
            triggeredAt = 0L,
            triggerDelaySec = 0,
            punishmentHint = punishmentHint.take(160)
        )
        store.db.upsertTrap(trap)
        CameraForegroundService.syncAccessChannels(context)
        return trap
    }

    fun getTopEscapeTarget(context: Context, profile: CoachAppProfile): Pair<String, String>? {
        return try {
            val obj = JSONObject(profile.escapeToJson)
            var bestPkg: String? = null
            var bestCnt = 0
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val c = obj.optInt(k, 0)
                if (c > bestCnt) {
                    bestCnt = c
                    bestPkg = k
                }
            }
            if (bestPkg != null && bestCnt >= 1) {
                Pair(bestPkg, ScreenTimeHelper.resolveAppName(context.packageManager, bestPkg))
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Rich compact intelligence dossier injected directly into the LLM System Prompt! */
    fun buildLlmIntelligenceDossier(
        context: Context,
        store: CoachStore,
        currentFgPkg: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val profiles = store.db.queryAppProfiles(12)
        if (profiles.isEmpty()) return "Apprentissage des applis en cours (aucune appli profilée encore)."

        val sb = StringBuilder()
        sb.append("APPRENTISSAGE DES APPLIS EN TEMPS RÉEL (top habitudes apprises) :\n")
        for (p in profiles.take(7)) {
            val disabledRem = if (p.disabledUntilMs > nowMs) {
                " [DÉSACTIVÉE encore ${(p.disabledUntilMs - nowMs) / 60_000L + 1}m]"
            } else ""
            val esc = getTopEscapeTarget(context, p)?.let { " · fuit vers ${it.second}" } ?: ""
            val peak = if (p.peakHour in 0..23) " · pic ${p.peakHour}h" else ""
            val curMark = if (p.packageName == currentFgPkg) " ◀ EN COURS" else ""
            sb.append("  • ${p.appName} (${p.category}) : addiction ${p.addictionScore}/100, ${p.opensToday} ouv. auj (${p.todaySec / 60}m), palier=${p.controlTier}$disabledRem$peak$esc$curMark\n")
        }

        val disabled = profiles.filter { it.disabledUntilMs > nowMs }
        if (disabled.isNotEmpty()) {
            sb.append("APPLIS TEMPORAIREMENT DÉSACTIVÉES PAR TOI : ")
            sb.append(disabled.joinToString(", ") { "${it.appName} (${((it.disabledUntilMs - nowMs) / 60_000L) + 1}m : « ${it.disabledReason.take(55)} »)" })
            sb.append("\n")
        }

        val traps = store.db.queryArmedTraps(nowMs)
        if (traps.isNotEmpty()) {
            sb.append("PIÈGES PSYCHOLOGIQUES ACTUELLEMENT ARMÉS (SECRETS — ne révèle jamais que c’est un piège tant qu’il n’a pas mordu !) :\n")
            for (t in traps) {
                val remMin = ((t.expiresAt - nowMs) / 60_000L).coerceAtLeast(1L)
                sb.append("  • [${t.kind}] sur ${t.targetName} par ${t.createdByName} (${remMin}m rest.) — ${t.setupMessage.take(90)}\n")
            }
        }
        return sb.toString().trim()
    }

    private fun computeAddictionScore(
        opensToday: Int,
        todaySec: Int,
        longestSessionSec: Int,
        swipesTotal: Int,
        complianceScore: Int,
        isLateNight: Boolean,
        isDistractionCat: Boolean
    ): Int {
        var score = if (isDistractionCat) 28 else 10
        score += (opensToday * 5).coerceAtMost(28)
        score += (todaySec / 120).coerceAtMost(24)
        score += (longestSessionSec / 180).coerceAtMost(14)
        score += (swipesTotal / 15).coerceAtMost(14)
        if (isLateNight) score += 8
        score += ((50 - complianceScore) / 5).coerceIn(-8, 12)
        return score.coerceIn(5, 100)
    }
}
