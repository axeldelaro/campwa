package com.sentinelcam.app.coach

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.sentinelcam.app.control.SentinelAccessibilityService

/**
 * TeamViewer-Style Live Screen Takeover Visual Overlay (v44):
 * - Luminous border frame + touch-freeze shield (with instant `FLAG_NOT_TOUCHABLE` passthrough
 *   during programmatic `dispatchGesture()` so synthetic gestures hit the underlying app cleanly!).
 * - Smoothly animated visible remote cursor (arrow pointer + halo + tap ripple + speaker tag).
 * - Live top status pill with Council member avatar, live commentary, countdown, and an always-available
 *   "✕ Reprendre" emergency abort button so the user is NEVER trapped.
 * - Built-in "Ghost-Typing" live notepad card that types directives character-by-character on screen.
 */
object CoachLiveTakeoverOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var rootLayout: FrameLayout? = null
    private var windowLp: WindowManager.LayoutParams? = null

    private var statusTextTv: TextView? = null
    private var timerTv: TextView? = null
    private var cursorContainer: LinearLayout? = null
    private var rippleView: View? = null
    private var notepadCard: LinearLayout? = null
    private var notepadTitleTv: TextView? = null
    private var notepadBodyTv: TextView? = null
    private var notepadScroll: ScrollView? = null
    private var avatarBmp: Bitmap? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    private var deadlineMs: Long = 0L
    private var abortCallback: (() -> Unit)? = null
    private var curX: Float = 360f
    private var curY: Float = 640f

    private val timerTick = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val remSec = ((deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L).toInt()
            timerTv?.text = "${remSec}s"
            if (remSec > 0) {
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    fun show(
        context: Context,
        speakerId: String,
        speakerName: String,
        initialComment: String,
        maxDurationSec: Int,
        onAbortByUser: () -> Unit
    ): Boolean {
        val appCtx = context.applicationContext
        val a11yCtx = SentinelAccessibilityService.getServiceContext()
        val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
        val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
        if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
            return false
        }

        abortCallback = onAbortByUser
        deadlineMs = System.currentTimeMillis() + maxDurationSec * 1_000L

        val latch = java.util.concurrent.CountDownLatch(1)
        var addedOk = false

        mainHandler.post {
            try {
                dismissImmediateOnMain()

                val uiCtx = a11yCtx ?: appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val dm = uiCtx.resources.displayMetrics
                val d = dm.density
                val dp: (Int) -> Int = { v -> (v * d).toInt() }

                curX = dm.widthPixels * 0.5f
                curY = dm.heightPixels * 0.45f

                // Root FrameLayout: intense glowing crimson perimeter border + touch freeze
                val root = FrameLayout(uiCtx).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.argb(46, 12, 10, 22))
                        setStroke(dp(5), Color.argb(245, 244, 63, 94))
                    }
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true } // Swallows user finger touches while frozen!
                }

                // 1. Top TeamViewer Control Bar (Avatar + Speaker + Live Commentary + Timer + Abort button)
                val topBar = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(Color.argb(242, 15, 23, 42))
                        setStroke(dp(1), Color.argb(170, 244, 63, 94))
                    }
                    elevation = 10 * d
                }

                val store = CoachStore(appCtx)
                val avSize = dp(34)
                val rawBytes = if (speakerId != "lead") {
                    store.getCouncilAvatarBytes(speakerId) ?: store.getAvatarBytes()
                } else {
                    store.getAvatarBytes()
                }
                val circ = rawBytes?.let { buildCircleBitmap(it, avSize) }
                if (circ != null) {
                    avatarBmp = circ
                    val iv = ImageView(uiCtx).apply {
                        setImageBitmap(circ)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    topBar.addView(iv, LinearLayout.LayoutParams(avSize, avSize).apply { rightMargin = dp(8) })
                } else {
                    val badge = TextView(uiCtx).apply {
                        text = speakerName.take(1).uppercase()
                        setTextColor(Color.WHITE)
                        textSize = 14f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#E11D48"))
                        }
                    }
                    topBar.addView(badge, LinearLayout.LayoutParams(avSize, avSize).apply { rightMargin = dp(8) })
                }

                val textCol = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val headerRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val nameTv = TextView(uiCtx).apply {
                    text = "● $speakerName a la main"
                    setTextColor(Color.parseColor("#FDA4AF"))
                    textSize = 10.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                val tTv = TextView(uiCtx).apply {
                    text = "${maxDurationSec}s"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 10.5f
                    setPadding(dp(6), 0, 0, 0)
                }
                timerTv = tTv
                headerRow.addView(nameTv)
                headerRow.addView(tTv)
                textCol.addView(headerRow)

                val sTv = TextView(uiCtx).apply {
                    text = initialComment
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    maxLines = 2
                }
                statusTextTv = sTv
                textCol.addView(sTv)
                topBar.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                // Always-clickable emergency abort button so user is NEVER stuck!
                val abortBtn = TextView(uiCtx).apply {
                    text = "✕ Reprendre"
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#E11D48"))
                    }
                    setOnClickListener {
                        abortCallback?.invoke()
                    }
                }
                topBar.addView(
                    abortBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(8) }
                )

                val topLp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP
                ).apply {
                    topMargin = dp(34)
                    leftMargin = dp(12)
                    rightMargin = dp(12)
                }
                root.addView(topBar, topLp)

                // 2. Ghost-Typing Live Notepad Card (hidden until AI writes on screen!)
                val noteCard = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                    setPadding(dp(16), dp(14), dp(16), dp(16))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(Color.argb(244, 15, 23, 42))
                        setStroke(dp(1), Color.argb(200, 129, 140, 248))
                    }
                    elevation = 12 * d
                }
                val nTitle = TextView(uiCtx).apply {
                    text = "✍️ $speakerName écrit en direct..."
                    setTextColor(Color.parseColor("#A5B4FC"))
                    textSize = 11.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(0, 0, 0, dp(8))
                }
                notepadTitleTv = nTitle
                noteCard.addView(nTitle)

                val nScroll = ScrollView(uiCtx).apply {
                    isVerticalScrollBarEnabled = false
                }
                val nBody = TextView(uiCtx).apply {
                    text = ""
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    setLineSpacing(dp(4).toFloat(), 1.18f)
                }
                notepadBodyTv = nBody
                nScroll.addView(nBody)
                notepadScroll = nScroll
                noteCard.addView(
                    nScroll,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(190))
                )
                notepadCard = noteCard
                val noteLp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply {
                    leftMargin = dp(20)
                    rightMargin = dp(20)
                }
                root.addView(noteCard, noteLp)

                // 3. Expanding Tap Ripple Ring (behind cursor)
                val rSize = dp(44)
                val ripple = View(uiCtx).apply {
                    alpha = 0f
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.argb(70, 244, 63, 94))
                        setStroke(dp(2), Color.parseColor("#FB7185"))
                    }
                }
                rippleView = ripple
                root.addView(ripple, FrameLayout.LayoutParams(rSize, rSize, Gravity.TOP or Gravity.START))

                // 4. Animated TeamViewer Remote Cursor (Arrow Pointer + Floating Name Pill)
                val cWrap = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    translationX = curX
                    translationY = curY
                    elevation = 16 * d
                }
                val pointerView = CursorPointerView(uiCtx, dp(24))
                cWrap.addView(pointerView, LinearLayout.LayoutParams(dp(24), dp(28)))

                val tagPill = TextView(uiCtx).apply {
                    text = speakerName
                    setTextColor(Color.WHITE)
                    textSize = 10f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(99).toFloat()
                        setColor(Color.parseColor("#E11D48"))
                        setStroke(dp(1), Color.WHITE)
                    }
                }
                cWrap.addView(
                    tagPill,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(2); topMargin = dp(10) }
                )
                cursorContainer = cWrap
                root.addView(
                    cWrap,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    )
                )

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

                wm.addView(root, lp)
                attachedWm = wm
                rootLayout = root
                windowLp = lp
                isShowing = true
                addedOk = true
                mainHandler.removeCallbacks(timerTick)
                mainHandler.post(timerTick)
            } catch (_: Throwable) {
                isShowing = false
                addedOk = false
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(1_500L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
        return addedOk
    }

    fun updateCommentary(text: String) {
        mainHandler.post {
            if (!isShowing) return@post
            statusTextTv?.text = text.take(150)
        }
    }

    /** Temporarily makes the overlay non-touchable so `dispatchGesture()` hits the underlying app cleanly. */
    fun setPassThroughForGesture(passThrough: Boolean) {
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            try {
                val root = rootLayout
                val wm = attachedWm
                val lp = windowLp
                if (isShowing && root != null && wm != null && lp != null) {
                    if (passThrough) {
                        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    } else {
                        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    }
                    wm.updateViewLayout(root, lp)
                }
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(400L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
    }

    /** Hides the overlay visuals momentarily (80ms) right before `takeScreenshot()` for clean Vision framing. */
    fun setVisualsVisible(visible: Boolean) {
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            try {
                rootLayout?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(300L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
    }

    /** Smoothly glides the TeamViewer cursor pointer to exact screen coordinates. */
    fun moveCursorTo(targetX: Float, targetY: Float, durationMs: Long = 440L) {
        mainHandler.post {
            val c = cursorContainer ?: return@post
            if (!isShowing) return@post
            curX = targetX
            curY = targetY
            c.animate()
                .translationX(targetX)
                .translationY(targetY)
                .setDuration(durationMs.coerceIn(120L, 1200L))
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Plays a crisp tap ripple animation at the current cursor tip. */
    fun playTapRipple(x: Float = curX, y: Float = curY) {
        mainHandler.post {
            val r = rippleView ?: return@post
            if (!isShowing) return@post
            val half = (r.width.takeIf { it > 0 } ?: 80) / 2f
            r.translationX = x - half
            r.translationY = y - half
            r.scaleX = 0.3f
            r.scaleY = 0.3f
            r.alpha = 0.95f
            val sx = ObjectAnimator.ofFloat(r, View.SCALE_X, 0.3f, 1.55f)
            val sy = ObjectAnimator.ofFloat(r, View.SCALE_Y, 0.3f, 1.55f)
            val al = ObjectAnimator.ofFloat(r, View.ALPHA, 0.95f, 0f)
            AnimatorSet().apply {
                playTogether(sx, sy, al)
                duration = 380L
                start()
            }
        }
    }

    /** Displays the live Ghost-Typing notepad card and streams text character-by-character! */
    fun streamGhostTypingNote(
        title: String,
        fullText: String,
        shouldContinue: () -> Boolean
    ) {
        mainHandler.post {
            if (!isShowing) return@post
            notepadTitleTv?.text = title
            notepadBodyTv?.text = "▌"
            notepadCard?.visibility = View.VISIBLE
        }
        val clean = fullText.trim().take(480)
        val sb = StringBuilder()
        for (idx in clean.indices) {
            if (!isShowing || !shouldContinue()) break
            sb.append(clean[idx])
            val snap = sb.toString() + if (idx < clean.lastIndex) "▌" else ""
            mainHandler.post {
                notepadBodyTv?.text = snap
                notepadScroll?.fullScroll(View.FOCUS_DOWN)
            }
            val delay = when (clean[idx]) {
                '\n' -> 130L
                '.', '!', '?' -> 95L
                ',' -> 65L
                else -> 32L
            }
            try { Thread.sleep(delay) } catch (_: Throwable) { break }
        }
    }

    fun hideGhostNotepad() {
        mainHandler.post {
            notepadCard?.visibility = View.GONE
        }
    }

    fun hide() {
        mainHandler.post {
            dismissImmediateOnMain()
        }
    }

    private fun dismissImmediateOnMain() {
        mainHandler.removeCallbacks(timerTick)
        val root = rootLayout
        val wm = attachedWm
        rootLayout = null
        attachedWm = null
        windowLp = null
        statusTextTv = null
        timerTv = null
        cursorContainer = null
        rippleView = null
        notepadCard = null
        notepadTitleTv = null
        notepadBodyTv = null
        notepadScroll = null
        isShowing = false
        try { avatarBmp?.recycle() } catch (_: Throwable) {}
        avatarBmp = null
        if (root != null && wm != null) {
            try { wm.removeViewImmediate(root) } catch (_: Throwable) {
                try { wm.removeView(root) } catch (_: Throwable) {}
            }
        }
    }

    /** Crisp custom vector cursor arrow drawn natively on Canvas. */
    private class CursorPointerView(context: Context, private val sizePx: Int) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E11D48")
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (sizePx * 0.11f).coerceAtLeast(2.5f)
            strokeJoin = Paint.Join.ROUND
        }
        private val arrowPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(sizePx.toFloat())
            val h = height.toFloat().coerceAtLeast(sizePx.toFloat())
            arrowPath.reset()
            arrowPath.moveTo(w * 0.12f, h * 0.06f)
            arrowPath.lineTo(w * 0.12f, h * 0.86f)
            arrowPath.lineTo(w * 0.36f, h * 0.64f)
            arrowPath.lineTo(w * 0.56f, h * 0.94f)
            arrowPath.lineTo(w * 0.70f, h * 0.86f)
            arrowPath.lineTo(w * 0.50f, h * 0.58f)
            arrowPath.lineTo(w * 0.88f, h * 0.56f)
            arrowPath.close()
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
        }
    }

    private fun buildCircleBitmap(raw: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
            val minSide = minOf(src.width, src.height)
            val x = (src.width - minSide) / 2
            val y = (src.height - minSide) / 2
            val sq = Bitmap.createBitmap(src, x, y, minSide, minSide)
            val scaled = Bitmap.createScaledBitmap(sq, sizePx, sizePx, true)
            if (sq !== src) sq.recycle()
            src.recycle()
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, p)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            c.drawBitmap(scaled, Rect(0, 0, sizePx, sizePx), Rect(0, 0, sizePx, sizePx), p)
            scaled.recycle()
            out
        } catch (_: Throwable) {
            null
        }
    }
}
