package com.sentinelcam.app.coach

import android.content.Context
import android.content.Intent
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
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sentinelcam.app.MainActivity
import com.sentinelcam.app.control.SentinelAccessibilityService
import kotlin.math.abs

/**
 * Floating Coach Presence Mascot Overlay ("Petit Diable / Présence Live" - v41):
 * - Pops up organically over apps for 7–11 seconds with her circular portrait, mood aura ring,
 *   and a sharp 1-line comment ("Je te vois sur YouTube...", "15 min que tu traînes...").
 * - Smoothly draggable anywhere on screen, tap to open SMS chat immediately, tap × to dismiss.
 * - Auto-dismisses cleanly with zero permanent obstruction or memory leaks!
 */
object CoachFloatingPresenceOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeWm: WindowManager? = null
    private var activeBmp: Bitmap? = null
    private var autoDismissRunnable: Runnable? = null

    fun canShow(context: Context): Boolean {
        val hasA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            SentinelAccessibilityService.getServiceContext() != null &&
            SentinelAccessibilityService.getOverlayWindowManager() != null
        return hasA11y || Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun show(
        context: Context,
        message: String,
        durationMs: Long = 9_000L,
        speakerId: String? = null,
        speakerName: String? = null
    ): Boolean = showInteractive(context, message, speakerId, speakerName, emptyList(), durationMs)

    /**
     * V51 Interactive Floating Mini-Confrontation Overlay:
     * Pops over any app with her circular portrait, sharp comment, AND optional 2–3 live
     * tappable reply buttons that immediately dispatch the user's choice to the AI without leaving the app!
     */
    fun showInteractive(
        context: Context,
        message: String,
        speakerId: String? = null,
        speakerName: String? = null,
        choices: List<String> = emptyList(),
        durationMs: Long = 11_000L,
        choiceHandler: ((String) -> Unit)? = null
    ): Boolean {
        val appCtx = context.applicationContext
        if (!canShow(appCtx)) return false
        val store = CoachStore(appCtx)
        val cleanText = message.trim().take(150)
        if (cleanText.isEmpty()) return false
        val activeName = speakerName?.trim().orEmpty().ifEmpty { store.coachName }
        val cleanChoices = choices.map { it.trim().take(34) }.filter { it.isNotEmpty() }.take(3)

        mainHandler.post {
            try {
                dismissLocked()
                val a11yCtx = SentinelAccessibilityService.getServiceContext()
                val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
                val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
                val uiCtx = if (useA11y) a11yCtx!! else appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val moodColor = Color.parseColor("#F43F5E")

                val root = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(248, 13, 16, 28))
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1.5f.toInt().coerceAtLeast(1)), moodColor)
                    }
                    elevation = dp(14).toFloat()
                    alpha = 0f
                }

                val topRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                // Circular portrait avatar of the speaking Council member!
                val avatarSize = dp(44)
                val avatarBytes = if (!speakerId.isNullOrBlank() && speakerId != "lead") {
                    store.getCouncilAvatarBytes(speakerId) ?: store.getAvatarBytes()
                } else {
                    store.getAvatarBytes()
                }
                val circBmp = avatarBytes?.let { buildCircularAvatar(it, avatarSize) }
                if (circBmp != null) {
                    activeBmp = circBmp
                    val iv = ImageView(uiCtx).apply {
                        setImageBitmap(circBmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    topRow.addView(iv, LinearLayout.LayoutParams(avatarSize, avatarSize))
                } else {
                    val badge = TextView(uiCtx).apply {
                        text = activeName.take(1).uppercase()
                        setTextColor(Color.WHITE)
                        textSize = 16f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(moodColor)
                        }
                    }
                    topRow.addView(badge, LinearLayout.LayoutParams(avatarSize, avatarSize))
                }

                // Coach Name + Sharp Comment
                val textCol = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, dp(8), 0)
                }
                val titleTv = TextView(uiCtx).apply {
                    text = "👁️ $activeName · En direct"
                    setTextColor(Color.parseColor("#FDA4AF"))
                    textSize = 11f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                val bodyTv = TextView(uiCtx).apply {
                    text = cleanText
                    setTextColor(Color.WHITE)
                    textSize = 12.8f
                    maxLines = 3
                    maxWidth = dp(228)
                }
                textCol.addView(titleTv)
                textCol.addView(bodyTv)
                topRow.addView(textCol)

                // Quick dismiss × button
                val closeTv = TextView(uiCtx).apply {
                    text = "✕"
                    setTextColor(Color.argb(180, 255, 255, 255))
                    textSize = 14f
                    setPadding(dp(8), dp(6), dp(4), dp(6))
                    setOnClickListener { dismissNow() }
                }
                topRow.addView(closeTv)
                root.addView(topRow)

                // Optional live tappable reply chips right over the active app!
                if (cleanChoices.isNotEmpty()) {
                    val chipsRow = LinearLayout(uiCtx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    for ((idx, ch) in cleanChoices.withIndex()) {
                        val chip = TextView(uiCtx).apply {
                            text = ch
                            setTextColor(Color.WHITE)
                            textSize = 11f
                            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            setPadding(dp(10), dp(7), dp(10), dp(7))
                            background = GradientDrawable().apply {
                                setColor(if (idx == 0) Color.parseColor("#BE123C") else Color.parseColor("#1E293B"))
                                cornerRadius = dp(12).toFloat()
                                setStroke(dp(1), if (idx == 0) Color.parseColor("#FB7185") else Color.parseColor("#334155"))
                            }
                            setOnClickListener {
                                dismissNow()
                                if (choiceHandler != null) {
                                    try { choiceHandler(ch) } catch (_: Throwable) {}
                                    return@setOnClickListener
                                }
                                val normChoice = CoachControlExecutor.normalize(ch)
                                if (normChoice.contains("ferme") || normChoice.contains("quitte") || normChoice.contains("pose")) {
                                    SentinelAccessibilityService.requestPressHome()
                                }
                                Thread {
                                    try {
                                        CoachEventEngine.handleUserMessage(appCtx, ch, notifyReply = true)
                                    } catch (_: Throwable) {}
                                }.start()
                            }
                        }
                        chipsRow.addView(
                            chip,
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (idx > 0) leftMargin = dp(6)
                            }
                        )
                    }
                    root.addView(chipsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                }

                val type = when {
                    useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                }
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = dp(14)
                    y = dp(92)
                }

                // Draggable + Tap to open chat directly!
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var dragged = false
                root.setOnTouchListener { _, ev ->
                    when (ev.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.rawX
                            downY = ev.rawY
                            startX = params.x
                            startY = params.y
                            dragged = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (ev.rawX - downX).toInt()
                            val dy = (ev.rawY - downY).toInt()
                            if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                                dragged = true
                                params.x = startX + dx
                                params.y = startY + dy
                                try { wm.updateViewLayout(root, params) } catch (_: Throwable) {}
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!dragged) {
                                dismissNow()
                                try {
                                    val launch = Intent(appCtx, MainActivity::class.java).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                    }
                                    appCtx.startActivity(launch)
                                } catch (_: Throwable) {}
                            }
                            true
                        }
                        else -> false
                    }
                }

                wm.addView(root, params)
                activeView = root
                activeWm = wm
                store.lastFloatingPresenceAtMs = System.currentTimeMillis()
                root.animate().alpha(1f).setDuration(220L).start()

                val dismissTask = Runnable { dismissLocked() }
                autoDismissRunnable = dismissTask
                mainHandler.postDelayed(dismissTask, durationMs.coerceIn(4_000L, 15_000L))
            } catch (_: Throwable) {
                dismissLocked()
            }
        }
        return true
    }

    fun dismissNow() {
        mainHandler.post { dismissLocked() }
    }

    private fun dismissLocked() {
        autoDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        autoDismissRunnable = null
        val v = activeView
        val wm = activeWm
        activeView = null
        activeWm = null
        if (v != null && wm != null) {
            try { wm.removeViewImmediate(v) } catch (_: Throwable) {
                try { wm.removeView(v) } catch (_: Throwable) {}
            }
        }
        val b = activeBmp
        activeBmp = null
        if (b != null) {
            try { if (!b.isRecycled) b.recycle() } catch (_: Throwable) {}
        }
    }

    private fun buildCircularAvatar(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(src.width, src.height)
            val cropped = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            if (cropped !== src) src.recycle()
            val scaled = Bitmap.createScaledBitmap(cropped, sizePx, sizePx, true)
            if (scaled !== cropped) cropped.recycle()

            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val r = sizePx / 2f
            canvas.drawCircle(r, r, r, paint)
            scaled.recycle()
            out
        } catch (_: Throwable) {
            null
        }
    }
}
