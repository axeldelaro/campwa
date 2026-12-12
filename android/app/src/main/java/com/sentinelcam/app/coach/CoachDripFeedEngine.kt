package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import org.json.JSONArray

/**
 * #12 Drip-Feed Access Mode ("Compte-gouttes" - v43):
 * Instead of letting the user burn their entire leisure budget in one sitting,
 * allows only `dripSliceMin` (e.g. 5 min) per `dripIntervalMin` window (e.g. every 120 min).
 * Accrues real foreground time on distraction apps and returns the exact millisecond deadline
 * for `AppLockMonitor` to close the app right on time.
 */
object CoachDripFeedEngine {

    @Volatile
    private var activeTrackedPkg: String? = null
    @Volatile
    private var lastAccrualMs: Long = 0L
    @Volatile
    private var lastBlockedNotifyMs: Long = 0L

    data class DripDecision(
        val blocked: Boolean,
        val remainingMs: Long,
        val nextWindowAtMs: Long,
        val usedSec: Int,
        val sliceSec: Int
    )

    fun notifyLeftDistraction(nowMs: Long = System.currentTimeMillis(), store: CoachStore? = null) {
        val prevPkg = activeTrackedPkg
        val prevMs = lastAccrualMs
        activeTrackedPkg = null
        lastAccrualMs = 0L
        if (prevPkg != null && prevMs > 0L && store != null && store.dripFeedEnabled) {
            val deltaSec = ((nowMs - prevMs).coerceIn(0L, 120_000L) / 1000L).toInt()
            if (deltaSec > 0) {
                ensureWindowFresh(store, nowMs)
                store.dripUsedSecInWindow = store.dripUsedSecInWindow + deltaSec
            }
        }
    }

    fun ensureWindowFresh(store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        val intervalMs = store.dripIntervalMin * 60_000L
        val start = store.dripWindowStartMs
        if (start <= 0L || (nowMs - start) >= intervalMs) {
            store.dripWindowStartMs = nowMs
            store.dripUsedSecInWindow = 0
        }
    }

    /**
     * Called by `AppLockMonitor` whenever a distraction app is in foreground (and no paid Coach Pass overrides it).
     */
    fun evaluateForegroundDistraction(
        context: Context,
        store: CoachStore,
        fgPkg: String,
        nowMs: Long = System.currentTimeMillis()
    ): DripDecision {
        if (!store.coachEnabled || !store.dripFeedEnabled || !store.isDistractionPackage(fgPkg)) {
            return DripDecision(false, Long.MAX_VALUE, 0L, 0, 0)
        }
        ensureWindowFresh(store, nowMs)

        val intervalMs = store.dripIntervalMin * 60_000L
        val sliceSec = store.dripSliceMin * 60
        val nextWindowAt = store.dripWindowStartMs + intervalMs

        // Accrue elapsed seconds if we were already tracking a distraction app
        if (activeTrackedPkg != null && lastAccrualMs > 0L) {
            val deltaSec = ((nowMs - lastAccrualMs).coerceIn(0L, 60_000L) / 1000L).toInt()
            if (deltaSec > 0) {
                store.dripUsedSecInWindow = store.dripUsedSecInWindow + deltaSec
            }
        }
        activeTrackedPkg = fgPkg
        lastAccrualMs = nowMs

        val used = store.dripUsedSecInWindow
        val remSec = (sliceSec - used).coerceAtLeast(0)
        if (remSec <= 0) {
            activeTrackedPkg = null
            lastAccrualMs = 0L
            if (nowMs - lastBlockedNotifyMs > 5 * 60_000L) {
                lastBlockedNotifyMs = nowMs
                val appName = ScreenTimeHelper.resolveAppName(context.packageManager, fgPkg)
                val waitMin = (((nextWindowAt - nowMs).coerceAtLeast(60_000L)) / 60_000L).toInt()
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Tranche compte-gouttes (${store.dripSliceMin} min) terminée sur $appName. Prochaine fenêtre disponible dans ${CoachControlExecutor.formatMin(waitMin)}.",
                    notify = false,
                    actionsJson = JSONArray().put("💧 Compte-gouttes : pause ${CoachControlExecutor.formatMin(waitMin)}").toString()
                )
            }
            return DripDecision(true, 0L, nextWindowAt, used, sliceSec)
        }

        return DripDecision(
            blocked = false,
            remainingMs = (remSec * 1000L).coerceIn(3_000L, 600_000L),
            nextWindowAtMs = nextWindowAt,
            usedSec = used,
            sliceSec = sliceSec
        )
    }

    /** Computes current remaining seconds in the active drip window for UI display. */
    fun getRemainingSliceSecForUi(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Int {
        if (!store.dripFeedEnabled) return 0
        val intervalMs = store.dripIntervalMin * 60_000L
        val start = store.dripWindowStartMs
        val sliceSec = store.dripSliceMin * 60
        if (start <= 0L || (nowMs - start) >= intervalMs) return sliceSec
        return (sliceSec - store.dripUsedSecInWindow).coerceAtLeast(0)
    }

    fun getNextWindowAtMsForUi(store: CoachStore, nowMs: Long = System.currentTimeMillis()): Long {
        if (!store.dripFeedEnabled) return 0L
        val intervalMs = store.dripIntervalMin * 60_000L
        val start = store.dripWindowStartMs
        if (start <= 0L || (nowMs - start) >= intervalMs) return 0L
        return start + intervalMs
    }
}
