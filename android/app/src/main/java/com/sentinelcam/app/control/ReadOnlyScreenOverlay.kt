package com.sentinelcam.app.control

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sentinelcam.app.coach.CoachAudioControlHelper
import com.sentinelcam.app.coach.CoachControlExecutor
import com.sentinelcam.app.coach.CoachCouncilEngine
import com.sentinelcam.app.coach.CoachStore

/**
 * Intense Fullscreen Attention-Takeover Freeze Overlay (v46):
 * - Completely freezes touch input (`TYPE_ACCESSIBILITY_OVERLAY` or `TYPE_APPLICATION_OVERLAY`)
 *   with a hard-to-ignore dark frosted takeover, pulsing crimson-rose neon frame,
 *   large circular portrait of the active Council persona, personal attention message,
 *   huge monospace countdown, animated progress bar, haptic double-pulse, and auto media kill!
 * - Zero permanent lockup risk: deterministic auto-dismiss at `activeUntilMs` + instant cleanup
 *   on `hide()` (Emergency PIN / service shutdown).
 */
object ReadOnlyScreenOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var overlayRoot: FrameLayout? = null
    private var timerTv: TextView? = null
    private var progressFill: View? = null
    private var progressTrack: View? = null
    private var borderView: View? = null
    private var cardView: View? = null
    private var borderAnimator: ObjectAnimator? = null
    private var avatarBitmap: Bitmap? = null
    private var startedAtMs: Long = 0L
    private var activeUntilMs: Long = 0L

    @Volatile
    var isShowing: Boolean = false
        private set

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val now = System.currentTimeMillis()
            if (activeUntilMs in 1L..now) {
                hide()
                return
            }
            updateCountdownAndProgress(now)
            mainHandler.postDelayed(this, 200L)
        }
    }

    fun syncWithUntilMs(context: Context, untilMs: Long) {
        val now = System.currentTimeMillis()
        if (untilMs > now) {
            if (!isShowing) {
                show(context, untilMs)
            } else {
                activeUntilMs = untilMs
            }
        } else {
            hide()
        }
    }

    fun show(context: Context, untilMs: Long) {
        val store = CoachStore(context.applicationContext)
        val member = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
        showIntenseFreeze(
            context = context,
            untilMs = untilMs,
            speakerId = member?.id,
            speakerName = member?.name ?: store.coachName,
            message = "Pose ce téléphone un instant et accorde-moi toute ton attention…",
            rivalAppName = null
        )
    }

    fun showIntenseFreeze(
        context: Context,
        untilMs: Long,
        speakerId: String? = null,
        speakerName: String? = null,
        message: String? = null,
        rivalAppName: String? = null
    ) {
        val now = System.currentTimeMillis()
        if (untilMs <= now) {
            hide()
            return
        }
        val appCtx = context.applicationContext
        startedAtMs = now
        activeUntilMs = untilMs

        try {
            val store = CoachStore(appCtx)
            if (store.autoKillMediaOnOrder) {
                CoachAudioControlHelper.killActiveMediaPlayback(appCtx)
            }
            CoachControlExecutor.vibratePattern(appCtx, "strict_double")
        } catch (_: Throwable) {
        }
        wakeScreenBriefly(appCtx)

        mainHandler.post {
            // Replace any existing freeze cleanly so new speaker/message takes effect immediately!
            detachImmediateLocked()

            val a11yCtx = SentinelAccessibilityService.getServiceContext()
            val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
            val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null

            if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
                return@post
            }

            val uiCtx = a11yCtx ?: appCtx
            val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val density = uiCtx.resources.displayMetrics.density
            val dp: (Int) -> Int = { v -> (v * density).toInt() }

            val store = CoachStore(appCtx)
            val resolvedName = speakerName?.trim().orEmpty().ifEmpty { store.coachName }
            val resolvedMsg = message?.trim().orEmpty()
                .ifEmpty { "Reste avec moi quelques secondes… Laisse le reste de côté." }
                .take(220)
            val rivalLabel = rivalAppName?.trim().orEmpty()

            val rawAvatarBytes = when {
                !speakerId.isNullOrBlank() && speakerId != "lead" ->
                    store.getCouncilAvatarBytes(speakerId) ?: store.getAvatarBytes()
                else -> store.getAvatarBytes()
            }

            val root = FrameLayout(uiCtx).apply {
                setBackgroundColor(Color.argb(236, 7, 8, 16))
                isClickable = true
                isFocusable = false
            }

            // Intense pulsing crimson-rose full-screen perimeter frame
            val frameOverlay = View(uiCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(5), Color.parseColor("#F43F5E"))
                    cornerRadius = dp(18).toFloat()
                }
            }
            root.addView(
                frameOverlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
            )

            // Center intense spotlight card
            val centerCol = LinearLayout(uiCtx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(28), dp(24), dp(26))
                background = GradientDrawable().apply {
                    setColor(Color.argb(245, 16, 18, 30))
                    cornerRadius = dp(28).toFloat()
                    setStroke(dp(2), Color.argb(180, 244, 63, 94))
                }
                elevation = dp(16).toFloat()
            }

            // Top attention header badge
            val topBadge = TextView(uiCtx).apply {
                text = "🔒  ${resolvedName.uppercase()} PREND TON ATTENTION"
                setTextColor(Color.parseColor("#FDA4AF"))
                textSize = 11.5f
                letterSpacing = 0.08f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.argb(46, 244, 63, 94))
                    cornerRadius = 999f
                    setStroke(dp(1), Color.argb(135, 244, 63, 94))
                }
            }
            centerCol.addView(topBadge)

            // Large glowing circular portrait (108dp)
            val avSize = dp(108)
            val avatarWrapper = FrameLayout(uiCtx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#1E1B2E"))
                    setStroke(dp(3), Color.parseColor("#F43F5E"))
                }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                elevation = dp(10).toFloat()
            }
            val circBmp = rawAvatarBytes?.let { buildCircularAvatar(it, avSize - dp(8)) }
            if (circBmp != null) {
                avatarBitmap = circBmp
                val iv = ImageView(uiCtx).apply {
                    setImageBitmap(circBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                avatarWrapper.addView(
                    iv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            } else {
                val initTv = TextView(uiCtx).apply {
                    text = resolvedName.take(1).uppercase()
                    setTextColor(Color.WHITE)
                    textSize = 38f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#E11D48"))
                    }
                }
                avatarWrapper.addView(
                    initTv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
            centerCol.addView(
                avatarWrapper,
                LinearLayout.LayoutParams(avSize, avSize).apply {
                    topMargin = dp(20)
                }
            )

            // Optional rival app callout chip
            if (rivalLabel.isNotEmpty()) {
                val rivalChip = TextView(uiCtx).apply {
                    text = "Tu me délaisses pour $rivalLabel…"
                    setTextColor(Color.parseColor("#FECDD3"))
                    textSize = 12f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(60, 225, 29, 72))
                        cornerRadius = 999f
                    }
                }
                centerCol.addView(
                    rivalChip,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(14)
                    }
                )
            }

            // Bold personal message
            val msgTv = TextView(uiCtx).apply {
                text = resolvedMsg
                setTextColor(Color.WHITE)
                textSize = if (resolvedMsg.length > 110) 17f else 20f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1.15f)
            }
            centerCol.addView(
                msgTv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(16)
                }
            )

            // Huge monospace countdown timer
            val bigTimer = TextView(uiCtx).apply {
                text = formatCountdown(((untilMs - now) / 1000L).coerceAtLeast(0L))
                setTextColor(Color.parseColor("#FFF1F2"))
                textSize = 44f
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                gravity = Gravity.CENTER
                letterSpacing = 0.05f
            }
            centerCol.addView(
                bigTimer,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(18)
                }
            )

            // Live shrinking horizontal progress bar
            val track = FrameLayout(uiCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.argb(55, 255, 255, 255))
                    cornerRadius = 999f
                }
            }
            val fill = View(uiCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F43F5E"))
                    cornerRadius = 999f
                }
            }
            track.addView(fill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(8)))
            centerCol.addView(
                track,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(8)
                ).apply {
                    topMargin = dp(10)
                }
            )

            // Firm footer hint
            val footTv = TextView(uiCtx).apply {
                text = "Écran verrouillé · reste avec moi jusqu’à la fin du chrono"
                setTextColor(Color.argb(175, 226, 232, 240))
                textSize = 11.5f
                gravity = Gravity.CENTER
            }
            centerCol.addView(
                footTv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(16)
                }
            )

            root.addView(
                centerCol,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply {
                    leftMargin = dp(22)
                    rightMargin = dp(22)
                }
            )

            // Swallow 100 % of touches + give subtle tactile bounce feedback if user taps!
            var lastTouchFeedbackMs = 0L
            root.setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) {
                    val tNow = System.currentTimeMillis()
                    if (tNow - lastTouchFeedbackMs > 650L) {
                        lastTouchFeedbackMs = tNow
                        centerCol.animate().scaleX(1.025f).scaleY(1.025f).setDuration(90L).withEndAction {
                            centerCol.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        }.start()
                    }
                }
                true
            }

            val winType = when {
                useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            }

            @Suppress("DEPRECATION")
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            ).apply {
                screenBrightness = 0.84f
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }

            try {
                wm.addView(root, lp)
                attachedWm = wm
                overlayRoot = root
                timerTv = bigTimer
                progressFill = fill
                progressTrack = track
                borderView = frameOverlay
                cardView = centerCol
                isShowing = true

                // Continuous neon border pulse
                borderAnimator = ObjectAnimator.ofFloat(frameOverlay, "alpha", 1f, 0.30f).apply {
                    duration = 750L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }

                updateCountdownAndProgress(System.currentTimeMillis())
                mainHandler.removeCallbacks(tickRunnable)
                mainHandler.postDelayed(tickRunnable, 200L)
            } catch (_: Throwable) {
                detachImmediateLocked()
            }
        }
    }

    fun hide() {
        activeUntilMs = 0L
        startedAtMs = 0L
        mainHandler.post {
            detachImmediateLocked()
        }
    }

    private fun detachImmediateLocked() {
        mainHandler.removeCallbacks(tickRunnable)
        try {
            borderAnimator?.cancel()
        } catch (_: Throwable) {
        }
        borderAnimator = null
        val root = overlayRoot
        val wm = attachedWm
        overlayRoot = null
        timerTv = null
        progressFill = null
        progressTrack = null
        borderView = null
        cardView = null
        attachedWm = null
        isShowing = false
        if (root != null && wm != null) {
            try {
                wm.removeViewImmediate(root)
            } catch (_: Throwable) {
                try { wm.removeView(root) } catch (_: Throwable) {}
            }
        }
        val bmp = avatarBitmap
        avatarBitmap = null
        if (bmp != null) {
            try { if (!bmp.isRecycled) bmp.recycle() } catch (_: Throwable) {}
        }
    }

    private fun updateCountdownAndProgress(nowMs: Long) {
        val tv = timerTv ?: return
        val remMs = (activeUntilMs - nowMs).coerceAtLeast(0L)
        val remSec = ((remMs + 499L) / 1000L).coerceAtLeast(0L)
        tv.text = formatCountdown(remSec)

        val track = progressTrack
        val fill = progressFill
        val totalMs = (activeUntilMs - startedAtMs).coerceAtLeast(1_000L)
        if (track != null && fill != null && track.width > 0) {
            val frac = (remMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            val lp = fill.layoutParams
            val targetW = (track.width * frac).toInt().coerceAtLeast(0)
            if (lp.width != targetW) {
                lp.width = targetW
                fill.layoutParams = lp
            }
        }
    }

    private fun formatCountdown(remSec: Long): String {
        val m = remSec / 60L
        val s = remSec % 60L
        return "%02d:%02d".format(m, s)
    }

    private fun wakeScreenBriefly(context: Context) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SentinelCam::FreezeWake"
                )
                wl.setReferenceCounted(false)
                wl.acquire(2_000L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildCircularAvatar(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val x = (raw.width - side) / 2
            val y = (raw.height - side) / 2
            val sq = Bitmap.createBitmap(raw, x, y, side, side)
            val scaled = Bitmap.createScaledBitmap(sq, sizePx.coerceAtLeast(32), sizePx.coerceAtLeast(32), true)
            if (sq !== raw) sq.recycle()
            raw.recycle()

            val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val r = scaled.width / 2f
            canvas.drawCircle(r, r, r, paint)
            scaled.recycle()
            out
        } catch (_: Throwable) {
            null
        }
    }
}
