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
 * #31 & #1: Mode « Écran Congelé / Tactile Coupé Télécommande » (100% Hors-MDM):
 * - Transparent full-screen touch shield (`TYPE_ACCESSIBILITY_OVERLAY` or `TYPE_APPLICATION_OVERLAY`)
 *   that absorbs 100% of physical finger touches on the phone.
 * - Supports sub-millisecond `FLAG_NOT_TOUCHABLE` passthrough windows during remote `dispatchGesture`
 *   injection so the administrator controls the entire phone while physical touches remain blocked.
 */
object ReadOnlyScreenOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var overlayRoot: FrameLayout? = null
    private var overlayLp: WindowManager.LayoutParams? = null
    private var pillTv: TextView? = null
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
        setPassthroughInternal(false)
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
     * Bulletproof VSync-synchronized passthrough for remote `dispatchGesture`:
     * 1. Shrinks & hides the touch shield (`width=0, height=0, View.GONE, FLAG_NOT_TOUCHABLE`) so
     *    Android `InputDispatcher` drops the touchable region completely (even on HyperOS/OneUI & Android 12+ anti-tapjacking).
     * 2. Waits 55 ms (~2 VSync frames) so SurfaceFlinger/InputDispatcher commit before `ACTION_DOWN`.
     * 3. Restores the full-screen physical touch shield 45 ms after `ACTION_UP` once all rapid gestures finish.
     */
    fun runWithGesturePassthrough(
        gestureDurationMs: Long,
        dispatch: (onDone: () -> Unit) -> Unit
    ) {
        mainHandler.post {
            if (!isShowing || overlayRoot == null) {
                dispatch {}
                return@post
            }
            activePassthroughCount++
            setPassthroughInternal(true)
            mainHandler.removeCallbacks(restoreTouchShieldRunnable)
            val failsafeMs = (gestureDurationMs + 420L).coerceIn(500L, 2_400L)
            mainHandler.postDelayed(restoreTouchShieldRunnable, failsafeMs)

            var doneCalled = false
            val onDone = {
                mainHandler.post innerDone@{
                    if (doneCalled) return@innerDone
                    doneCalled = true
                    activePassthroughCount = (activePassthroughCount - 1).coerceAtLeast(0)
                    if (activePassthroughCount == 0) {
                        mainHandler.removeCallbacks(restoreTouchShieldRunnable)
                        mainHandler.postDelayed(restoreTouchShieldRunnable, 45L)
                    }
                }
            }

            // Wait 55 ms (~2 VSync frames) so InputDispatcher commits the non-touchable state before ACTION_DOWN
            mainHandler.postDelayed({
                dispatch(onDone)
            }, 55L)
        }
    }

    fun beginGesturePassthrough(maxWindowMs: Long = 380L) {
        if (!isShowing) return
        mainHandler.post {
            activePassthroughCount++
            setPassthroughInternal(true)
            mainHandler.removeCallbacks(restoreTouchShieldRunnable)
            mainHandler.postDelayed(restoreTouchShieldRunnable, maxWindowMs)
        }
    }

    fun endGesturePassthrough() {
        mainHandler.post {
            activePassthroughCount = (activePassthroughCount - 1).coerceAtLeast(0)
            if (activePassthroughCount == 0) {
                mainHandler.removeCallbacks(restoreTouchShieldRunnable)
                mainHandler.postDelayed(restoreTouchShieldRunnable, 45L)
            }
        }
    }

    private fun setPassthroughInternal(passthrough: Boolean) {
        val root = overlayRoot ?: return
        val wm = attachedWm ?: return
        val lp = overlayLp ?: return
        val targetFlags = if (passthrough) {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        val targetW = if (passthrough) 0 else WindowManager.LayoutParams.MATCH_PARENT
        val targetH = if (passthrough) 0 else WindowManager.LayoutParams.MATCH_PARENT
        val targetVis = if (passthrough) View.GONE else View.VISIBLE

        if (targetFlags != lp.flags || lp.width != targetW || lp.height != targetH || root.visibility != targetVis) {
            lp.flags = targetFlags
            lp.width = targetW
            lp.height = targetH
            root.visibility = targetVis
            try {
                wm.updateViewLayout(root, lp)
            } catch (_: Throwable) {
            }
        }
    }

    fun show(context: Context, untilMs: Long) {
        activeUntilMs = untilMs
        mainHandler.post {
            if (isShowing && overlayRoot != null) {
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

            val root = FrameLayout(uiCtx).apply {
                setBackgroundColor(Color.argb(8, 37, 99, 235))
                isClickable = true
                isFocusable = false
                setOnTouchListener { _, _ -> true }
            }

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
            val lpPill = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = (36 * dp).toInt()
            }
            root.addView(pill, lpPill)

            val winType = when {
                useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            }

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }

            try {
                wm.addView(root, lp)
                attachedWm = wm
                overlayRoot = root
                overlayLp = lp
                pillTv = pill
                isShowing = true
                updatePillText(System.currentTimeMillis())
                mainHandler.removeCallbacks(tickRunnable)
                mainHandler.postDelayed(tickRunnable, 1_000L)
            } catch (_: Throwable) {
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
            val root = overlayRoot
            val wm = attachedWm
            overlayRoot = null
            overlayLp = null
            pillTv = null
            attachedWm = null
            isShowing = false
            if (root != null && wm != null) {
                try {
                    wm.removeViewImmediate(root)
                } catch (_: Throwable) {
                    try { wm.removeView(root) } catch (_: Throwable) {}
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
        tv.text = "Écran gelé (tactile bloqué)$suffix"
    }
}
