package com.sentinelcam.app.coach

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.storage.PortalPreferences
import kotlin.math.sqrt

/**
 * Night Curfew Motion Guard ("Téléphone posé la nuit" - #9, v42):
 * - Runs ONLY during active night curfew hours (zero daytime battery impact!).
 * - Detects physical pickup / handling in bed via low-frequency accelerometer delta (> 2.4 m/s²).
 * - Immediately triggers amber night veil + floating presence warning + SMS nudge + optional screen lock!
 */
object CoachNightMotionGuard {

    @Volatile
    private var active = false
    private var sensorManager: SensorManager? = null
    private var appCtx: Context? = null
    private var lastMag = 9.81f
    private var consecutiveMoves = 0

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ctx = appCtx ?: return
            val vals = event?.values ?: return
            if (vals.size < 3) return
            val mag = sqrt(vals[0] * vals[0] + vals[1] * vals[1] + vals[2] * vals[2])
            val delta = kotlin.math.abs(mag - lastMag)
            lastMag = mag
            if (delta > 2.3f) {
                consecutiveMoves++
                if (consecutiveMoves >= 3) {
                    consecutiveMoves = 0
                    onCurfewMotionDetected(ctx)
                }
            } else if (consecutiveMoves > 0) {
                consecutiveMoves--
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /** Called from the 60s heartbeat to arm/disarm automatically strictly during curfew hours! */
    fun syncWithCurfewState(context: Context, store: CoachStore, prefs: PortalPreferences, nowMs: Long = System.currentTimeMillis()) {
        val shouldRun = store.coachEnabled && store.nightMotionGuardEnabled && prefs.isCurfewActiveNow(nowMs)
        if (shouldRun && !active) {
            startInternal(context.applicationContext)
        } else if (!shouldRun && active) {
            stop()
        }
    }

    private fun startInternal(ctx: Context) {
        appCtx = ctx
        try {
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            consecutiveMoves = 0
            if (sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_NORMAL, 2_000_000)) {
                sensorManager = sm
                active = true
            }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (!active) return
        try { sensorManager?.unregisterListener(listener) } catch (_: Throwable) {}
        active = false
        consecutiveMoves = 0
    }

    private fun onCurfewMotionDetected(ctx: Context) {
        try {
            val store = CoachStore(ctx)
            val prefs = PortalPreferences(ctx)
            val now = System.currentTimeMillis()
            if (!store.coachEnabled || !store.nightMotionGuardEnabled || !prefs.isCurfewActiveNow(now)) return
            if ((now - store.lastNightMotionAlertMs) < 12 * 60_000L) return

            store.lastNightMotionAlertMs = now
            store.adjustMood(+10, "Téléphone manipulé pendant le couvre-feu")
            CoachMemoryEngine.recordBehaviorNow(store, slips = 1, nowMs = now)
            CoachScreenTintOverlay.syncMode(ctx, "amber_night")
            CoachFloatingPresenceOverlay.show(ctx, "Couvre-feu actif. Repose ton téléphone loin du lit maintenant.", 8_000L)

            val u = CoachVoiceStyleEngine.formatUserTag(store)
            val members = CoachCouncilEngine.getActiveMembers(store)
            val wellness = members.firstOrNull { it.roleKey == "wellness" } ?: members.first()
            CoachEventEngine.postProactiveCoachMessage(
                context = ctx,
                store = store,
                body = "J’ai senti que tu as repris ton téléphone en main pendant le couvre-feu$u. Pose-le en charge et dors.",
                notify = true,
                actionsJson = org.json.JSONArray().put("🌙 Mouvement nocturne détecté").toString(),
                speakerId = wellness.id,
                speakerName = wellness.name
            )
            if (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE) {
                ScreenTimeHelper.lockScreenNow(ctx)
            }
        } catch (_: Throwable) {
        }
    }
}
