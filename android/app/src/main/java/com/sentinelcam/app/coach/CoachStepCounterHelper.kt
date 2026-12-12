package com.sentinelcam.app.coach

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Zero-Battery Hardware Step Counter Anchor (v41):
 * Uses Android's hardware `Sensor.TYPE_STEP_COUNTER` (batched in the sensor hub) to track
 * daily physical activity privately on-device for the Coach's real-life discipline checks.
 */
object CoachStepCounterHelper {

    @Volatile
    private var registered = false
    private var sensorManager: SensorManager? = null
    private var appCtx: Context? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ctx = appCtx ?: return
            val total = event?.values?.firstOrNull()?.toInt() ?: return
            try {
                val store = CoachStore(ctx)
                if (!store.coachEnabled) return
                val steps = store.updateSensorStepCounter(total)
                // #3 Auto-unlock Anti-Sedentary Guard the instant user walks required real steps!
                if (store.sedentaryLockActive) {
                    CoachSedentaryGuard.checkAndUnlockIfStepsMet(ctx, store, steps)
                }
                // Auto-clear morning anti-snooze gate once user walks >= 35 steps!
                if (store.isMorningRoutinePendingNow() && steps >= 35) {
                    store.markMorningRoutineDone()
                    CoachEventEngine.postProactiveCoachMessage(
                        context = ctx,
                        store = store,
                        body = "Bien joué, tu es debout et en mouvement ($steps pas). Ta routine matinale est validée — bonne journée !",
                        notify = true,
                        actionsJson = org.json.JSONArray().put("☀️ Routine matinale validée").toString()
                    )
                }
            } catch (_: Throwable) {
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (registered) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }
        try {
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
            if (sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 60_000_000)) {
                sensorManager = sm
                registered = true
            }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (!registered) return
        try {
            sensorManager?.unregisterListener(listener)
        } catch (_: Throwable) {
        }
        registered = false
    }
}
