package com.sentinelcam.app.coach

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import com.sentinelcam.app.control.SentinelAccessibilityService

/**
 * Non-Blocking Anti-Dopamine Visual Screen Filter (#8, v42):
 * - Applies an ultra-lightweight, 100% touch-passthrough (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`)
 *   translucent screen veil that reduces visual color stimulation without ever blocking taps or typing!
 * - Modes:
 *   - "off": removed immediately
 *   - "dim_gray": muted cool slate veil (reduces saturated feed appeal when over quota)
 *   - "amber_night": warm low-blue amber veil (after 22h30 or during curfew)
 */
object CoachScreenTintOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeWm: WindowManager? = null
    private var currentMode: String = "off"
    private var currentLevel: Int = 2

    fun syncMode(context: Context, mode: String) {
        syncLevel(context, mode, if (mode == "off") 0 else 2)
    }

    /** V51 Progressive Stealth Dimming & Desaturation Ramp (`level 1..4`: subtle -> heavy). */
    fun syncLevel(context: Context, mode: String, level: Int) {
        val clean = when (mode) {
            "dim_gray", "amber_night" -> mode
            else -> "off"
        }
        val safeLevel = level.coerceIn(1, 4)
        val appCtx = context.applicationContext
        mainHandler.post {
            if (clean == "off") {
                removeLocked()
                return@post
            }
            val color = if (clean == "amber_night") {
                val a = when (safeLevel) { 1 -> 58; 2 -> 92; 3 -> 125; else -> 155 }
                Color.argb(a, 180, 75, 10)
            } else {
                val a = when (safeLevel) { 1 -> 44; 2 -> 88; 3 -> 132; else -> 174 }
                Color.argb(a, 18, 22, 32)
            }
            if (clean == currentMode && activeView != null) {
                if (currentLevel != safeLevel) {
                    currentLevel = safeLevel
                    try { activeView?.setBackgroundColor(color) } catch (_: Throwable) {}
                }
                return@post
            }
            removeLocked()

            val a11yCtx = SentinelAccessibilityService.getServiceContext()
            val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
            val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
            if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
                return@post
            }

            try {
                val uiCtx = if (useA11y) a11yCtx!! else appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val v = View(uiCtx).apply { setBackgroundColor(color) }
                val type = when {
                    useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                }
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                )
                wm.addView(v, params)
                activeView = v
                activeWm = wm
                currentMode = clean
                currentLevel = safeLevel
            } catch (_: Throwable) {
                removeLocked()
            }
        }
    }

    fun hide() {
        mainHandler.post { removeLocked() }
    }

    private fun removeLocked() {
        val v = activeView
        val wm = activeWm
        activeView = null
        activeWm = null
        currentMode = "off"
        if (v != null && wm != null) {
            try { wm.removeViewImmediate(v) } catch (_: Throwable) {
                try { wm.removeView(v) } catch (_: Throwable) {}
            }
        }
    }
}
