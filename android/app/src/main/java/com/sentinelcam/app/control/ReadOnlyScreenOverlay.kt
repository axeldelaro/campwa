package com.sentinelcam.app.control

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * #31 & #1: Mode « Écran Congelé / Tactile Coupé Télécommande » (Architecture Double-Fenêtre):
 * - Fenêtre 1 (`pillRoot`, `FLAG_NOT_TOUCHABLE`): bandeau discret en haut, ne bloque JAMAIS aucun geste
 *   et ne clignote jamais.
 * - Fenêtre 2 (`shieldRoot`, transparent plein écran): absorbe 100 % des touches physiques de l’enfant.
 *   Lors de chaque geste distant du parent (`runWithGesturePassthrough`), le bouclier est détaché de manière
 *   synchrone via `wm.removeViewImmediate(shield)` (retrait garanti de l’InputChannel dans InputDispatcher
 *   sur Xiaomi HyperOS, Samsung OneUI et Android 12+ anti-tapjacking), puis réattaché 60 ms après ACTION_UP.
 */
object ReadOnlyScreenOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var shieldRoot: View? = null
    private var shieldLp: WindowManager.LayoutParams? = null
    private var shieldAttached: Boolean = false

    private var pillRoot: FrameLayout? = null
    private var pillTv: TextView? = null
    private var pillAttached: Boolean = false

    private var pointerView: View? = null
    private var pointerWm: WindowManager? = null
    private var pointerAttached: Boolean = false
    private val hidePointerRunnable = Runnable {
        hidePointerInternal()
    }

    private var activeUntilMs: Long = 0L

    @Volatile
    var remoteControlTouchMuted: Boolean = false
        private set

    @Volatile
    var remoteCurtainDimmed: Boolean = false
        private set

    private var savedBrightnessMode: Int = -1
    private var savedBrightnessValue: Int = -1

    @Volatile
    var isShowing: Boolean = false
        private set

    private var activePassthroughCount: Int = 0

    private val restoreTouchShieldRunnable = Runnable {
        activePassthroughCount = 0
        reattachShieldInternal()
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val now = System.currentTimeMillis()
            val timedActive = activeUntilMs > now
            if (!timedActive && !remoteControlTouchMuted) {
                activeUntilMs = 0L
                hideInternal()
                return
            }
            updatePillText(now)
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    fun syncWithUntilMs(context: Context, untilMs: Long) {
        activeUntilMs = untilMs
        val now = System.currentTimeMillis()
        if (untilMs > now || remoteControlTouchMuted) {
            show(context, untilMs)
        } else {
            hideInternal()
        }
    }

    fun setRemoteControlTouchMuted(context: Context, muted: Boolean) {
        remoteControlTouchMuted = muted
        val now = System.currentTimeMillis()
        if (muted || activeUntilMs > now) {
            show(context, activeUntilMs)
        } else {
            hideInternal()
        }
    }

    /**
     * #1 AnyDesk Pro Curtain Mode: dims the physical OLED/LCD panel brightness to minimum (1/255)
     * while the remote framebuffer captured by WebRTC / takeScreenshot remains 100% full color & bright.
     * Restores exact previous brightness & auto-mode automatically on disable or dead-man disconnect.
     */
    fun setRemoteCurtainDimmed(context: Context, dimmed: Boolean): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(appCtx)) {
            if (!dimmed) {
                remoteCurtainDimmed = false
                return Pair(true, "Luminosité rétablie.")
            }
            return Pair(false, "Autorisez « Luminosité & paramètres système » sur l’appareil pour le Mode Rideau.")
        }
        return try {
            val cr = appCtx.contentResolver
            if (dimmed) {
                if (!remoteCurtainDimmed) {
                    savedBrightnessMode = try {
                        Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE)
                    } catch (_: Throwable) {
                        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    }
                    savedBrightnessValue = try {
                        Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS)
                    } catch (_: Throwable) {
                        120
                    }
                }
                Settings.System.putInt(
                    cr,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, 1)
                remoteCurtainDimmed = true
                Pair(true, "Mode Rideau actif (luminosité minimale).")
            } else {
                if (remoteCurtainDimmed) {
                    if (savedBrightnessValue in 1..255) {
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, savedBrightnessValue)
                    }
                    if (savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC ||
                        savedBrightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                    ) {
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, savedBrightnessMode)
                    }
                }
                remoteCurtainDimmed = false
                savedBrightnessMode = -1
                savedBrightnessValue = -1
                Pair(true, "Luminosité de l’appareil rétablie.")
            }
        } catch (t: Throwable) {
            remoteCurtainDimmed = false
            Pair(false, "Mode Rideau indisponible : ${t.message}")
        }
    }

    fun releaseAllRemoteAssistSafety(context: Context) {
        if (remoteControlTouchMuted) {
            setRemoteControlTouchMuted(context, false)
        }
        if (remoteCurtainDimmed) {
            setRemoteCurtainDimmed(context, false)
        }
    }

    /**
     * Synchronous InputChannel detach/reattach for 100% reliable remote gestures while child touch stays blocked:
     * 1. Synchronously removes the transparent fullscreen touch shield via `wm.removeViewImmediate(shield)`.
     * 2. Waits 40 ms (1 VSync safety margin) so zero overlay exists in InputDispatcher during `ACTION_DOWN`.
     * 3. Reattaches the touch shield 60 ms after `ACTION_UP` once all rapid parent gestures finish.
     */
    fun runWithGesturePassthrough(
        gestureDurationMs: Long,
        dispatch: (onDone: () -> Unit) -> Unit
    ) {
        mainHandler.post {
            if (!isShowing || shieldRoot == null) {
                dispatch {}
                return@post
            }
            activePassthroughCount++
            val wasAttached = shieldAttached
            if (wasAttached) {
                detachShieldTemporarilyInternal()
            }
            mainHandler.removeCallbacks(restoreTouchShieldRunnable)
            val failsafeMs = (gestureDurationMs + 480L).coerceIn(550L, 2_500L)
            mainHandler.postDelayed(restoreTouchShieldRunnable, failsafeMs)

            var doneCalled = false
            val onDone = {
                mainHandler.post innerDone@{
                    if (doneCalled) return@innerDone
                    doneCalled = true
                    activePassthroughCount = (activePassthroughCount - 1).coerceAtLeast(0)
                    if (activePassthroughCount == 0) {
                        mainHandler.removeCallbacks(restoreTouchShieldRunnable)
                        // Brief 180 ms grace window so consecutive parent taps run with 0 ms passthrough delay
                        mainHandler.postDelayed(restoreTouchShieldRunnable, 180L)
                    }
                }
            }

            if (wasAttached) {
                mainHandler.postDelayed({
                    dispatch(onDone)
                }, 22L)
            } else {
                // Shield already detached from previous gesture -> 0 ms dispatch!
                dispatch(onDone)
            }
        }
    }

    private fun detachShieldTemporarilyInternal() {
        val shield = shieldRoot ?: return
        val wm = attachedWm ?: return
        if (!shieldAttached) return
        shieldAttached = false
        try {
            wm.removeViewImmediate(shield)
        } catch (_: Throwable) {
            try { wm.removeView(shield) } catch (_: Throwable) {}
        }
    }

    private fun reattachShieldInternal() {
        if (!isShowing) return
        val shield = shieldRoot ?: return
        val wm = attachedWm ?: return
        val lp = shieldLp ?: return
        if (shieldAttached) return
        try {
            wm.addView(shield, lp)
            shieldAttached = true
        } catch (_: Throwable) {
            shieldAttached = false
        }
    }

    fun show(context: Context, untilMs: Long) {
        activeUntilMs = untilMs
        mainHandler.post {
            if (isShowing && shieldRoot != null) {
                if (activePassthroughCount == 0 && !shieldAttached) {
                    reattachShieldInternal()
                }
                updatePillText(System.currentTimeMillis())
                return@post
            }
            val a11yCtx = SentinelAccessibilityService.getServiceContext()
            val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
            val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null

            val appCtx = context.applicationContext
            if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
                return@post
            }

            val uiCtx = a11yCtx ?: appCtx
            val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dp = uiCtx.resources.displayMetrics.density

            val winType = when {
                useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            }

            // Window 1: Pure transparent fullscreen child-touch absorber (0 visual flash when detaching for remote taps)
            val shield = View(uiCtx).apply {
                setBackgroundColor(Color.TRANSPARENT)
                isClickable = true
                isFocusable = false
                setOnTouchListener { _, _ -> true }
            }
            val lpShield = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            // Window 2: Non-touchable floating top status pill (never intercepts any touch, never flickers)
            val pillContainer = FrameLayout(uiCtx)
            val pill = TextView(uiCtx).apply {
                setTextColor(Color.WHITE)
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                val px = (13 * dp).toInt()
                val py = (6 * dp).toInt()
                setPadding(px, py, px, py)
                background = GradientDrawable().apply {
                    cornerRadius = 999f
                    setColor(Color.argb(225, 15, 23, 42))
                    setStroke((1 * dp).toInt().coerceAtLeast(1), Color.argb(120, 255, 255, 255))
                }
                elevation = 6 * dp
            }
            pillContainer.addView(
                pill,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            val lpPill = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (36 * dp).toInt()
            }

            try {
                wm.addView(shield, lpShield)
                shieldAttached = true
                try {
                    wm.addView(pillContainer, lpPill)
                    pillAttached = true
                } catch (_: Throwable) {
                    pillAttached = false
                }
                attachedWm = wm
                shieldRoot = shield
                shieldLp = lpShield
                pillRoot = pillContainer
                pillTv = pill
                activePassthroughCount = 0
                isShowing = true
                updatePillText(System.currentTimeMillis())
                mainHandler.removeCallbacks(tickRunnable)
                mainHandler.postDelayed(tickRunnable, 1_000L)
            } catch (_: Throwable) {
                try { if (shieldAttached) wm.removeViewImmediate(shield) } catch (_: Throwable) {}
                try { if (pillAttached) wm.removeViewImmediate(pillContainer) } catch (_: Throwable) {}
                shieldAttached = false
                pillAttached = false
                isShowing = false
            }
        }
    }

    fun hide() {
        activeUntilMs = 0L
        remoteControlTouchMuted = false
        hideInternal()
    }

    private fun hideInternal() {
        mainHandler.post {
            mainHandler.removeCallbacks(tickRunnable)
            mainHandler.removeCallbacks(restoreTouchShieldRunnable)
            val shield = shieldRoot
            val pill = pillRoot
            val wm = attachedWm
            val wasShieldAttached = shieldAttached
            val wasPillAttached = pillAttached
            shieldRoot = null
            shieldLp = null
            shieldAttached = false
            pillRoot = null
            pillTv = null
            pillAttached = false
            attachedWm = null
            activePassthroughCount = 0
            isShowing = false
            if (wm != null) {
                if (shield != null && wasShieldAttached) {
                    try {
                        wm.removeViewImmediate(shield)
                    } catch (_: Throwable) {
                        try { wm.removeView(shield) } catch (_: Throwable) {}
                    }
                }
                if (pill != null && wasPillAttached) {
                    try {
                        wm.removeViewImmediate(pill)
                    } catch (_: Throwable) {
                        try { wm.removeView(pill) } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    private fun updatePillText(nowMs: Long) {
        val tv = pillTv ?: return
        if (remoteControlTouchMuted) {
            tv.text = "Assistance administrateur — tactile coupé"
            return
        }
        val remSec = ((activeUntilMs - nowMs) / 1000L).coerceAtLeast(0L)
        val suffix = if (activeUntilMs > nowMs && remSec < 86_400L) {
            val m = remSec / 60L
            val s = remSec % 60L
            " · ${m}m${s.toString().padStart(2, '0')}s"
        } else {
            ""
        }
        tv.text = "Écran verrouillé par l’administrateur$suffix"
    }

    /**
     * Non-touchable glowing remote laser pointer ring for live co-assistance pointing
     * (never intercepts touch, auto-hides after 950 ms).
     */
    fun showRemoteLaserPointer(context: Context, normX: Float, normY: Float) {
        mainHandler.post {
            hidePointerInternal()
            val a11yCtx = SentinelAccessibilityService.getServiceContext()
            val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
            val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
            val appCtx = context.applicationContext
            if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
                return@post
            }
            val uiCtx = a11yCtx ?: appCtx
            val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = uiCtx.resources.displayMetrics
            val dp = dm.density
            val screenW: Int
            val screenH: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                screenW = b.width().coerceAtLeast(360)
                screenH = b.height().coerceAtLeast(640)
            } else {
                val realDm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(realDm)
                screenW = realDm.widthPixels.coerceAtLeast(360)
                screenH = realDm.heightPixels.coerceAtLeast(640)
            }

            val sizePx = (44 * dp).toInt().coerceAtLeast(36)
            val ring = View(uiCtx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(72, 56, 189, 248))
                    setStroke((3.5f * dp).toInt().coerceAtLeast(3), Color.argb(245, 56, 189, 248))
                }
            }
            val winType = when {
                useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            }
            val lp = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (normX.coerceIn(0.01f, 0.99f) * screenW - sizePx / 2f).toInt()
                y = (normY.coerceIn(0.01f, 0.99f) * screenH - sizePx / 2f).toInt()
            }
            try {
                wm.addView(ring, lp)
                pointerView = ring
                pointerWm = wm
                pointerAttached = true
                mainHandler.removeCallbacks(hidePointerRunnable)
                mainHandler.postDelayed(hidePointerRunnable, 950L)
            } catch (_: Throwable) {
                pointerView = null
                pointerWm = null
                pointerAttached = false
            }
        }
    }

    private fun hidePointerInternal() {
        mainHandler.removeCallbacks(hidePointerRunnable)
        val v = pointerView
        val wm = pointerWm
        val wasAttached = pointerAttached
        pointerView = null
        pointerWm = null
        pointerAttached = false
        if (v != null && wm != null && wasAttached) {
            try {
                wm.removeViewImmediate(v)
            } catch (_: Throwable) {
                try { wm.removeView(v) } catch (_: Throwable) {}
            }
        }
    }
}
