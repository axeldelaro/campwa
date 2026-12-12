package com.sentinelcam.app.coach

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.storage.SentinelStoreDb
import java.util.Calendar
import kotlin.math.roundToInt

data class CoachLiveTelemetry(
    val todayTotalMinutes: Int,
    val avg7DayMinutes: Int,
    val deltaVsAvgPct: Int, // e.g. +32 or -18
    val distractionMinutesToday: Int,
    val pickupsToday: Int,
    val reelsSwipesToday: Int,
    val currentFgPkg: String?,
    val currentFgName: String,
    val currentSessionMinutes: Int,
    val batteryPct: Int,
    val isCharging: Boolean,
    val topPeakWeaknessHour: Int?,
    val topDistractionAppName: String,
    val topDistractionAppMin: Int,
    val currentSessionSeconds: Int = 0,
    val distractionStreakSeconds: Int = 0,
    val awayFromCoachSeconds: Int = 0,
    val recentAppSwitches90s: Int = 0
)

data class LiveWatchdogSnapshot(
    val fgPkg: String?,
    val fgName: String,
    val isOwnApp: Boolean,
    val isProtectedOrSafe: Boolean,
    val isDistraction: Boolean,
    val isAnyNonEssentialApp: Boolean,
    val sessionSeconds: Int,
    val distractionStreakSeconds: Int,
    val awayFromCoachSeconds: Int,
    val recentAppSwitches90s: Int
)

/**
 * Real-Time Behavioral & Screen-Time Telemetry Engine (v48):
 * - Computes live today screen time vs rolling 7-day daily average via `UsageStatsManager`.
 * - Ultra-lightweight 3-second live foreground watchdog (`captureFastWatchdogSnapshot`) prioritizing
 *   0-ms Accessibility events before UsageStats fallback, ignoring systemui/IME/permission noise.
 * - Tracks continuous foreground session, distraction streak, total continuous seconds spent away
 *   from the Coach on other apps (`awayFromCoachSeconds`), and rapid app-hopping (`recentAppSwitches90s`).
 */
object CoachTelemetryAnalyzer {

    private val lock = Any()
    private var cachedAvg7dMin: Int = 0
    private var cachedAvg7dAtMs: Long = 0L

    @Volatile
    private var trackedFgPkg: String? = null

    @Volatile
    private var trackedFgStartMs: Long = 0L

    @Volatile
    private var distractionStreakStartMs: Long = 0L

    @Volatile
    private var distractionLastSeenMs: Long = 0L

    @Volatile
    private var awayStreakStartMs: Long = 0L

    @Volatile
    private var awayLastSeenMs: Long = 0L

    private val recentSwitchTimestamps = ArrayList<Long>()

    private fun isTransientNoisePkg(pkg: String): Boolean {
        val l = pkg.lowercase(java.util.Locale.US)
        return l == "com.android.systemui" ||
            l == "android" ||
            l.contains("inputmethod") ||
            l.contains("gboard") ||
            l.contains("honeyboard") ||
            l.contains("swiftkey") ||
            l.contains("permissioncontroller") ||
            l.contains("statusbar")
    }

    fun notifyForegroundPackage(pkg: String?, nowMs: Long = System.currentTimeMillis()) {
        if (pkg.isNullOrBlank() || isTransientNoisePkg(pkg)) return
        synchronized(lock) {
            if (pkg != trackedFgPkg) {
                if (trackedFgPkg != null) {
                    recentSwitchTimestamps.removeAll { (nowMs - it) > 90_000L }
                    recentSwitchTimestamps.add(nowMs)
                }
                trackedFgPkg = pkg
                trackedFgStartMs = nowMs
            } else if (trackedFgStartMs == 0L) {
                trackedFgStartMs = nowMs
            }
        }
    }

    fun notifyScreenOff() {
        synchronized(lock) {
            trackedFgPkg = null
            trackedFgStartMs = 0L
            distractionStreakStartMs = 0L
            distractionLastSeenMs = 0L
            awayStreakStartMs = 0L
            awayLastSeenMs = 0L
            recentSwitchTimestamps.clear()
        }
    }

    /**
     * Ultra-lightweight 3-second snapshot used by `CoachEventEngine.liveWatchdogRunnable`.
     * Uses 0-ms Accessibility foreground package first (avoiding heavy UsageStats full-day scans every 3s!).
     */
    fun captureFastWatchdogSnapshot(
        context: Context,
        store: CoachStore = CoachStore(context),
        nowMs: Long = System.currentTimeMillis()
    ): LiveWatchdogSnapshot {
        val a11yPkg = com.sentinelcam.app.control.SentinelAccessibilityService.lastWindowPackage
            ?.takeIf { it.isNotBlank() && !isTransientNoisePkg(it) }
        val fgPkg = a11yPkg ?: ScreenTimeHelper.detectCurrentForegroundPackage(context)
            ?.takeIf { it.isNotBlank() && !isTransientNoisePkg(it) }
        if (!fgPkg.isNullOrBlank()) {
            notifyForegroundPackage(fgPkg, nowMs)
        }

        val ownPkg = context.packageName
        val (curPkg, sessSec, distSec, awaySec, switches90s) = synchronized(lock) {
            val p = fgPkg ?: trackedFgPkg
            val isOwn = p == ownPkg
            val isLauncherOrSys = p.isNullOrBlank() || ScreenTimeHelper.isProtectedSystemPackage(context, p)
            val isSettingsOrStore = !p.isNullOrBlank() && ScreenTimeHelper.isSettingsOrStorePackage(p)
            val isDist = !p.isNullOrBlank() && store.isDistractionPackage(p)
            val isAway = !p.isNullOrBlank() && !isOwn && !isSettingsOrStore && !isEmergencyDialer(p) && !isLauncherOrSys

            val sSec = if (p != null && p == trackedFgPkg && trackedFgStartMs > 0L) {
                ((nowMs - trackedFgStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0

            if (isDist) {
                if (distractionStreakStartMs == 0L || (nowMs - distractionLastSeenMs) > 60_000L) {
                    distractionStreakStartMs = if (p == trackedFgPkg && trackedFgStartMs > 0L) trackedFgStartMs else nowMs
                }
                distractionLastSeenMs = nowMs
            } else if (distractionLastSeenMs > 0L && (nowMs - distractionLastSeenMs) > 60_000L) {
                distractionStreakStartMs = 0L
                distractionLastSeenMs = 0L
            }

            if (isOwn) {
                awayStreakStartMs = 0L
                awayLastSeenMs = 0L
                recentSwitchTimestamps.clear()
            } else if (isAway) {
                if (awayStreakStartMs == 0L || (nowMs - awayLastSeenMs) > 45_000L) {
                    awayStreakStartMs = if (p == trackedFgPkg && trackedFgStartMs > 0L) trackedFgStartMs else nowMs
                }
                awayLastSeenMs = nowMs
            } else if (awayLastSeenMs > 0L && (nowMs - awayLastSeenMs) > 45_000L) {
                awayStreakStartMs = 0L
                awayLastSeenMs = 0L
            }

            recentSwitchTimestamps.removeAll { (nowMs - it) > 90_000L }
            val dSec = if (isDist && distractionStreakStartMs > 0L) {
                ((nowMs - distractionStreakStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0
            val aSec = if (isAway && awayStreakStartMs > 0L) {
                ((nowMs - awayStreakStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0

            FiveTuple(p, sSec, dSec, aSec, recentSwitchTimestamps.size)
        }

        val isOwn = curPkg == ownPkg
        val isProtOrSafe = curPkg.isNullOrBlank() ||
            ScreenTimeHelper.isProtectedSystemPackage(context, curPkg) ||
            ScreenTimeHelper.isSettingsOrStorePackage(curPkg) ||
            isEmergencyDialer(curPkg)
        val isDist = !curPkg.isNullOrBlank() && store.isDistractionPackage(curPkg)
        val isNonEssential = !curPkg.isNullOrBlank() && !isOwn && !isProtOrSafe && !isEssentialSafePackage(curPkg)
        val fgName = if (!curPkg.isNullOrBlank()) {
            ScreenTimeHelper.resolveAppName(context.packageManager, curPkg)
        } else ""

        return LiveWatchdogSnapshot(
            fgPkg = curPkg,
            fgName = fgName,
            isOwnApp = isOwn,
            isProtectedOrSafe = isProtOrSafe,
            isDistraction = isDist,
            isAnyNonEssentialApp = isNonEssential || isDist,
            sessionSeconds = sessSec,
            distractionStreakSeconds = distSec,
            awayFromCoachSeconds = awaySec,
            recentAppSwitches90s = switches90s
        )
    }

    private data class FiveTuple<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

    private fun isEmergencyDialer(pkg: String): Boolean {
        val l = pkg.lowercase(java.util.Locale.US)
        return l.contains("dialer") || l.contains("telecom") || l.contains("incallui") || l.contains("emergency")
    }

    fun computeRolling7DayAvgMinutes(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        synchronized(lock) {
            if (cachedAvg7dAtMs > 0L && (nowMs - cachedAvg7dAtMs) < 30 * 60_000L && cachedAvg7dMin > 0) {
                return cachedAvg7dMin
            }
        }
        if (!ScreenTimeHelper.hasUsageAccess(context)) return 0
        val avgMin = try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val calEnd = Calendar.getInstance().apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val endOfYesterday = calEnd.timeInMillis
            val start7dAgo = endOfYesterday - 7L * 24L * 3600_000L
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start7dAgo, endOfYesterday)
            if (stats.isNullOrEmpty()) {
                0
            } else {
                var totalMs = 0L
                val daysSeen = HashSet<String>()
                val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                for (st in stats) {
                    val pkg = st.packageName ?: continue
                    val fgMs = st.totalTimeInForeground
                    if (fgMs <= 0L) continue
                    if (ScreenTimeHelper.isProtectedSystemPackage(context, pkg)) continue
                    totalMs += fgMs
                    if (st.firstTimeStamp > 0L) {
                        daysSeen.add(dayFmt.format(java.util.Date(st.firstTimeStamp)))
                    }
                }
                val divDays = daysSeen.size.coerceIn(1, 7)
                ((totalMs / 60_000L) / divDays).toInt().coerceIn(0, 960)
            }
        } catch (_: Throwable) {
            0
        }
        synchronized(lock) {
            cachedAvg7dMin = avgMin
            cachedAvg7dAtMs = nowMs
        }
        return avgMin
    }

    fun captureLiveTelemetry(
        context: Context,
        store: CoachStore = CoachStore(context),
        prefs: PortalPreferences = PortalPreferences(context)
    ): CoachLiveTelemetry {
        val now = System.currentTimeMillis()
        val usageMap = ScreenTimeHelper.computeTodayUsageSecByPackage(context)
        val managed = store.getManagedDistractionPackages()

        var totalSec = 0L
        var distractionSec = 0L
        var topDistPkg = ""
        var topDistSec = 0L

        for ((pkg, sec) in usageMap) {
            if (ScreenTimeHelper.isProtectedSystemPackage(context, pkg)) continue
            totalSec += sec
            val cat = ScreenTimeHelper.getAppCategoryForPackage(context, pkg)
            val isDistraction = pkg in managed || cat in setOf("social", "video", "games", "shopping")
            if (isDistraction) {
                distractionSec += sec
                if (sec > topDistSec) {
                    topDistSec = sec
                    topDistPkg = pkg
                }
            }
        }

        val todayMin = (totalSec / 60L).toInt()
        val distMin = (distractionSec / 60L).toInt()
        val avg7d = computeRolling7DayAvgMinutes(context, now)

        // Compare proportionally to current hour of day if avg7d > 0 so 10:00 AM doesn't look falsely low
        // and 14:00 exceeding full-day average is caught immediately!
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val dayProgress = ((cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)).coerceAtLeast(60)) / 1440.0
        val expectedByNow = (avg7d * dayProgress.coerceIn(0.18, 1.0)).roundToInt().coerceAtLeast(15)
        val deltaPct = if (avg7d >= 15) {
            (((todayMin - expectedByNow).toDouble() / expectedByNow.toDouble()) * 100.0).roundToInt().coerceIn(-90, 300)
        } else {
            0
        }

        val fgPkg = ScreenTimeHelper.detectCurrentForegroundPackage(context)
        if (!fgPkg.isNullOrBlank() && !isTransientNoisePkg(fgPkg)) {
            notifyForegroundPackage(fgPkg, now)
        }
        val (curPkg, curSessionSec, distStreakSec) = synchronized(lock) {
            val p = fgPkg?.takeIf { !isTransientNoisePkg(it) } ?: trackedFgPkg
            val sec = if (p != null && p == trackedFgPkg && trackedFgStartMs > 0L) {
                ((now - trackedFgStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0
            val onDist = !p.isNullOrBlank() && store.isDistractionPackage(p)
            if (onDist) {
                if (distractionStreakStartMs == 0L || (now - distractionLastSeenMs) > 60_000L) {
                    distractionStreakStartMs = if (p == trackedFgPkg && trackedFgStartMs > 0L) trackedFgStartMs else now
                }
                distractionLastSeenMs = now
            } else if (distractionLastSeenMs > 0L && (now - distractionLastSeenMs) > 60_000L) {
                distractionStreakStartMs = 0L
                distractionLastSeenMs = 0L
            }
            val dSec = if (onDist && distractionStreakStartMs > 0L) {
                ((now - distractionStreakStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0
            Triple(p, sec, dSec)
        }
        val curSessionMin = curSessionSec / 60
        val curFgName = if (!curPkg.isNullOrBlank()) {
            ScreenTimeHelper.resolveAppName(context.packageManager, curPkg)
        } else ""

        // Battery & charging
        val batIntent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        // 7-day hourly weakness peak from SentinelStoreDb
        val heatmap = try { SentinelStoreDb.get(context).queryHourlyWeaknessHeatmap(7) } catch (_: Throwable) { IntArray(24) }
        var peakH: Int? = null
        var peakCount = 0
        for (h in 0..23) {
            if (heatmap[h] > peakCount) {
                peakCount = heatmap[h]
                peakH = h
            }
        }

        val topDistName = if (topDistPkg.isNotEmpty()) {
            ScreenTimeHelper.resolveAppName(context.packageManager, topDistPkg)
        } else ""

        return CoachLiveTelemetry(
            todayTotalMinutes = todayMin,
            avg7DayMinutes = avg7d,
            deltaVsAvgPct = deltaPct,
            distractionMinutesToday = distMin,
            pickupsToday = store.getPickupsToday(),
            reelsSwipesToday = prefs.getReelsSwipesToday(),
            currentFgPkg = curPkg,
            currentFgName = curFgName,
            currentSessionMinutes = curSessionMin,
            batteryPct = batteryPct,
            isCharging = charging,
            topPeakWeaknessHour = if (peakCount >= 2) peakH else null,
            topDistractionAppName = topDistName,
            topDistractionAppMin = (topDistSec / 60L).toInt(),
            currentSessionSeconds = curSessionSec,
            distractionStreakSeconds = distStreakSec,
            awayFromCoachSeconds = if (awayStreakStartMs > 0L && curPkg != context.packageName) {
                ((now - awayStreakStartMs) / 1_000L).toInt().coerceAtLeast(0)
            } else 0,
            recentAppSwitches90s = synchronized(lock) {
                recentSwitchTimestamps.removeAll { (now - it) > 90_000L }
                recentSwitchTimestamps.size
            }
        )
    }

    /** Essential apps that stay open by default even in Total Control mode. */
    fun isEssentialSafePackage(pkg: String): Boolean {
        val l = pkg.lowercase(java.util.Locale.US)
        return l.contains("dialer") ||
            l.contains("phone") ||
            l.contains("contacts") ||
            l.contains("messaging") ||
            l.contains("mms") ||
            l.contains("clock") ||
            l.contains("deskclock") ||
            l.contains("alarm") ||
            l.contains("calculator") ||
            l.contains("calendar") ||
            l.contains("maps") ||
            l.contains("waze") ||
            l.contains("camera") ||
            l.contains("gallery") ||
            l.contains("photos") ||
            l.contains("files") ||
            l.contains("documentsui") ||
            l.contains("settings") ||
            l.contains("vending") ||
            l.contains("banking") ||
            l.contains("banque") ||
            l.contains("bourso") ||
            l.contains("revolut") ||
            l.contains("paypal") ||
            l.contains("lydia") ||
            l.contains("sncf") ||
            l.contains("ratp") ||
            l.contains("uber") ||
            l.contains("doctolib") ||
            l.contains("ameli") ||
            l.contains("impots") ||
            l.contains("authenticator") ||
            l.contains("bitwarden") ||
            l.contains("1password")
    }
}
