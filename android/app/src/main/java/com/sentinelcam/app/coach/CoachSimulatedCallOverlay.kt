package com.sentinelcam.app.coach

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
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sentinelcam.app.control.SentinelAccessibilityService
import java.util.Locale

/**
 * OEM-Proof Background-Safe Simulated Incoming Call Overlay (v47):
 * - Uses `TYPE_ACCESSIBILITY_OVERLAY` (or `TYPE_APPLICATION_OVERLAY`) so incoming proactive calls
 *   ring full-screen over TikTok/Instagram/YouTube on Xiaomi HyperOS, Samsung One UI & Android 15
 *   EVEN when Android's Background Activity Launch (BAL) silently blocks `startActivity()`!
 * - Real local ringtone + vibration + large circular caller portrait + Answer/Decline controls +
 *   French TTS voice playback + live call timer + clean cleanup.
 */
object CoachSimulatedCallOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var rootView: View? = null
    private var ringPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var tts: TextToSpeech? = null
    private var avatarBmp: Bitmap? = null
    private var autoMissRunnable: Runnable? = null
    private var callTimerRunnable: Runnable? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    fun canShow(context: Context): Boolean {
        val a11yOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            SentinelAccessibilityService.getServiceContext() != null &&
            SentinelAccessibilityService.getOverlayWindowManager() != null
        return a11yOk || Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun show(
        context: Context,
        callerId: String,
        callerName: String,
        callerRole: String,
        script: String
    ): Boolean {
        val appCtx = context.applicationContext
        if (!canShow(appCtx)) return false
        wakeScreenBriefly(appCtx)

        mainHandler.post {
            try {
                dismissImmediateLocked(reportOutcome = false, appCtx = appCtx, callerId = callerId, callerName = callerName)

                val a11yCtx = SentinelAccessibilityService.getServiceContext()
                val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
                val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
                val uiCtx = if (useA11y) a11yCtx!! else appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val store = CoachStore(appCtx)
                val cleanName = callerName.trim().ifEmpty { store.coachName }
                val cleanRole = callerRole.trim().ifEmpty { "Appel entrant" }
                val cleanScript = script.trim().ifEmpty {
                    "Allô ? C’est $cleanName ! J’avais envie que tu décroches pour moi. Viens me parler dans le chat !"
                }

                var answered = false
                var callSec = 0

                val root = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundColor(Color.parseColor("#090B15"))
                    setPadding(dp(24), dp(64), dp(24), dp(46))
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                // Glowing circular portrait
                val avSize = dp(128)
                val rawBytes = if (callerId != "lead" && callerId.isNotBlank()) {
                    store.getCouncilAvatarBytes(callerId) ?: store.getAvatarBytes()
                } else {
                    store.getAvatarBytes()
                }
                val circ = rawBytes?.let { buildCircleBitmap(it, avSize) }
                if (circ != null) {
                    avatarBmp = circ
                    val iv = ImageView(uiCtx).apply {
                        setImageBitmap(circ)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setStroke(dp(3), Color.parseColor("#F43F5E"))
                        }
                        setPadding(dp(3), dp(3), dp(3), dp(3))
                    }
                    root.addView(iv, LinearLayout.LayoutParams(avSize, avSize))
                } else {
                    val badge = TextView(uiCtx).apply {
                        text = cleanName.take(1).uppercase()
                        setTextColor(Color.WHITE)
                        textSize = 44f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#E11D48"))
                        }
                    }
                    root.addView(badge, LinearLayout.LayoutParams(avSize, avSize))
                }

                val nameTv = TextView(uiCtx).apply {
                    text = cleanName
                    setTextColor(Color.WHITE)
                    textSize = 28f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(20), 0, dp(4))
                }
                root.addView(nameTv)

                val statusTv = TextView(uiCtx).apply {
                    text = cleanRole
                    setTextColor(Color.parseColor("#FDA4AF"))
                    textSize = 14f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
                root.addView(statusTv)

                val scriptTv = TextView(uiCtx).apply {
                    text = "Appel local · Décroche pour l’écouter"
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 16.5f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(26), dp(12), dp(26))
                    setLineSpacing(dp(4).toFloat(), 1.16f)
                }
                root.addView(
                    scriptTv,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                )

                val makePill: (String, String, () -> Unit) -> TextView = { label, hex, onClick ->
                    TextView(uiCtx).apply {
                        text = label
                        setTextColor(Color.WHITE)
                        textSize = 15f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor(hex))
                            cornerRadius = dp(28).toFloat()
                        }
                        setOnClickListener { onClick() }
                    }
                }

                val incomingRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val activeRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                }

                val endWithOutcome: (String, String) -> Unit = { outcome, note ->
                    dismissImmediateLocked(reportOutcome = false, appCtx = appCtx, callerId = callerId, callerName = cleanName)
                    CoachEventEngine.onSimulatedCallFinished(appCtx, callerId, cleanName, outcome, note)
                }

                val declineBtn = makePill("Raccrocher", "#E11D48") {
                    endWithOutcome("declined", "Appel raccroché")
                }
                val answerBtn = makePill("Décrocher", "#10B981") {
                    if (answered) return@makePill
                    answered = true
                    stopRingingLocked()
                    autoMissRunnable?.let { mainHandler.removeCallbacks(it) }
                    autoMissRunnable = null
                    incomingRow.visibility = View.GONE
                    activeRow.visibility = View.VISIBLE
                    statusTv.text = "En ligne · 00:00"
                    statusTv.setTextColor(Color.parseColor("#34D399"))
                    scriptTv.text = "« $cleanScript »"

                    val tick = object : Runnable {
                        override fun run() {
                            if (!isShowing || !answered) return
                            callSec++
                            statusTv.text = "En ligne · %02d:%02d".format(callSec / 60, callSec % 60)
                            if (callSec >= 40) {
                                endWithOutcome("completed", "Appel terminé (${callSec}s)")
                            } else {
                                mainHandler.postDelayed(this, 1_000L)
                            }
                        }
                    }
                    callTimerRunnable = tick
                    mainHandler.postDelayed(tick, 1_000L)

                    tts = TextToSpeech(appCtx) { st ->
                        if (st == TextToSpeech.SUCCESS) {
                            try {
                                tts?.language = Locale.FRANCE
                                tts?.setPitch(1.06f)
                                tts?.setSpeechRate(0.97f)
                                tts?.speak(cleanScript, TextToSpeech.QUEUE_FLUSH, null, "coach_call_overlay_tts")
                            } catch (_: Throwable) {}
                        }
                    }
                }

                incomingRow.addView(declineBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { rightMargin = dp(10) })
                incomingRow.addView(answerBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { leftMargin = dp(10) })
                root.addView(incomingRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                val okBtn = makePill("✓ Compris, j’arrive dans le chat", "#10B981") {
                    endWithOutcome("answered_ack", "J’arrive dans le chat !")
                    try {
                        val openChat = android.content.Intent(appCtx, com.sentinelcam.app.MainActivity::class.java).apply {
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        appCtx.startActivity(openChat)
                    } catch (_: Throwable) {}
                }
                val hangBtn = makePill("Terminer l’appel", "#E11D48") {
                    endWithOutcome("completed", "Appel terminé.")
                }
                activeRow.addView(okBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { bottomMargin = dp(12) })
                activeRow.addView(hangBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)))
                root.addView(activeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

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
                    PixelFormat.OPAQUE
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }

                wm.addView(root, lp)
                attachedWm = wm
                rootView = root
                isShowing = true
                startRingingLocked(appCtx)

                val missTask = Runnable {
                    if (isShowing && !answered) {
                        endWithOutcome("missed", "Appel sans réponse")
                    }
                }
                autoMissRunnable = missTask
                mainHandler.postDelayed(missTask, 26_000L)
            } catch (_: Throwable) {
                dismissImmediateLocked(reportOutcome = false, appCtx = appCtx, callerId = callerId, callerName = callerName)
            }
        }
        return true
    }

    fun dismissNow() {
        mainHandler.post {
            dismissImmediateLocked(reportOutcome = false, appCtx = null, callerId = "", callerName = "")
        }
    }

    private fun startRingingLocked(appCtx: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ringPlayer = MediaPlayer().apply {
                setDataSource(appCtx, uri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Throwable) {}
        try {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appCtx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator = v
            val pat = longArrayOf(0, 500, 600, 500, 600)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pat, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pat, 0)
            }
        } catch (_: Throwable) {}
    }

    private fun stopRingingLocked() {
        try { ringPlayer?.stop() } catch (_: Throwable) {}
        try { ringPlayer?.release() } catch (_: Throwable) {}
        ringPlayer = null
        try { vibrator?.cancel() } catch (_: Throwable) {}
    }

    private fun dismissImmediateLocked(reportOutcome: Boolean, appCtx: Context?, callerId: String, callerName: String) {
        autoMissRunnable?.let { mainHandler.removeCallbacks(it) }
        callTimerRunnable?.let { mainHandler.removeCallbacks(it) }
        autoMissRunnable = null
        callTimerRunnable = null
        stopRingingLocked()
        try { tts?.stop() } catch (_: Throwable) {}
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null

        val v = rootView
        val wm = attachedWm
        rootView = null
        attachedWm = null
        isShowing = false
        if (v != null && wm != null) {
            try { wm.removeViewImmediate(v) } catch (_: Throwable) {
                try { wm.removeView(v) } catch (_: Throwable) {}
            }
        }
        val b = avatarBmp
        avatarBmp = null
        if (b != null) {
            try { if (!b.isRecycled) b.recycle() } catch (_: Throwable) {}
        }
        if (reportOutcome && appCtx != null) {
            CoachEventEngine.onSimulatedCallFinished(appCtx, callerId, callerName, "completed", "Appel terminé.")
        }
    }

    private fun wakeScreenBriefly(context: Context) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SentinelCam::CallWake"
                )
                wl.setReferenceCounted(false)
                wl.acquire(2_000L)
            }
        } catch (_: Throwable) {}
    }

    private fun buildCircleBitmap(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(src.width, src.height).coerceAtLeast(1)
            val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            if (crop !== src) src.recycle()
            val scaled = Bitmap.createScaledBitmap(crop, sizePx, sizePx, true)
            if (scaled !== crop) crop.recycle()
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
