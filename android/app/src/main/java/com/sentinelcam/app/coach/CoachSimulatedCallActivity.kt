package com.sentinelcam.app.coach

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * Local Simulated Audio Coach Call ("Coup de fil de recadrage" - #2, v42):
 * - Full-screen native incoming call screen with the calling Coach / Council member's portrait,
 *   local ringtone + vibration pattern, Answer & Hang-up controls.
 * - On Answer: speaks her live reprimand / check-in via Android TextToSpeech (French voice tuned to
 *   her mood), displays live call timer, and lets user answer via mic or quick-ack buttons.
 * - Reports outcome cleanly back into the SMS thread (answered / hung up / replied).
 * - 100% local & private: ZERO carrier phone calls!
 */
class CoachSimulatedCallActivity : AppCompatActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var ringPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var tts: TextToSpeech? = null
    private var avatarBmp: Bitmap? = null

    private var callerId: String = "lead"
    private var callerName: String = "Claire"
    private var callerRole: String = "Appel entrant · Recadrage"
    private var speechScript: String = ""
    private var answered = false
    private var callSec = 0
    private var outcomeReported = false

    private lateinit var statusTv: TextView
    private lateinit var scriptTv: TextView
    private lateinit var incomingRow: LinearLayout
    private lateinit var activeRow: LinearLayout

    private val timerTick = object : Runnable {
        override fun run() {
            if (!answered || isFinishing) return
            callSec++
            val m = callSec / 60
            val s = callSec % 60
            statusTv.text = "En ligne · %02d:%02d".format(m, s)
            if (callSec >= 45) {
                finishCall("completed", "Appel terminé après ${callSec}s.")
            } else {
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        val store = CoachStore(applicationContext)
        callerId = intent.getStringExtra(EXTRA_CALLER_ID)?.takeIf { it.isNotBlank() } ?: "lead"
        callerName = intent.getStringExtra(EXTRA_CALLER_NAME)?.takeIf { it.isNotBlank() } ?: store.coachName
        callerRole = intent.getStringExtra(EXTRA_CALLER_ROLE)?.takeIf { it.isNotBlank() } ?: "Appel entrant"
        speechScript = intent.getStringExtra(EXTRA_SCRIPT)?.takeIf { it.isNotBlank() }
            ?: "Allô ? C’est $callerName. Tu as décroché, c’est déjà ça. Pose ton téléphone maintenant et reviens sur ce qui compte."

        buildUi(store)
        startRinging()

        // Auto-miss after 28 seconds if unanswered
        mainHandler.postDelayed({
            if (!answered && !isFinishing) {
                finishCall("missed", "Appel sans réponse")
            }
        }, 28_000L)
    }

    private fun buildUi(store: CoachStore) {
        val d = resources.displayMetrics.density
        val dp: (Int) -> Int = { v -> (v * d).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0B0F19"))
            setPadding(dp(24), dp(64), dp(24), dp(44))
        }

        // Caller Portrait
        val avSize = dp(126)
        val rawBytes = if (callerId != "lead") {
            store.getCouncilAvatarBytes(callerId) ?: store.getAvatarBytes()
        } else {
            store.getAvatarBytes()
        }
        val circ = rawBytes?.let { buildCircleBitmap(it, avSize) }
        if (circ != null) {
            avatarBmp = circ
            val iv = ImageView(this).apply {
                setImageBitmap(circ)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            root.addView(iv, LinearLayout.LayoutParams(avSize, avSize))
        } else {
            val badge = TextView(this).apply {
                text = callerName.take(1).uppercase()
                setTextColor(Color.WHITE)
                textSize = 42f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#E11D48"))
                }
            }
            root.addView(badge, LinearLayout.LayoutParams(avSize, avSize))
        }

        val nameTv = TextView(this).apply {
            text = callerName
            setTextColor(Color.WHITE)
            textSize = 28f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, dp(4))
        }
        root.addView(nameTv)

        statusTv = TextView(this).apply {
            text = callerRole
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 14f
            gravity = Gravity.CENTER
        }
        root.addView(statusTv)

        scriptTv = TextView(this).apply {
            text = "Appel local sécurisé · Décroche pour l’écouter"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 15.5f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(28), dp(14), dp(28))
            setLineSpacing(dp(4).toFloat(), 1.15f)
        }
        root.addView(
            scriptTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Incoming buttons: Decline (Red) / Answer (Green)
        incomingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val declineBtn = makeCallPill("Raccrocher", "#E11D48", dp) {
            finishCall("declined", "Appel raccroché au nez")
        }
        val answerBtn = makeCallPill("Décrocher", "#10B981", dp) {
            onAnswerCall(store)
        }
        incomingRow.addView(declineBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { rightMargin = dp(12) })
        incomingRow.addView(answerBtn, LinearLayout.LayoutParams(0, dp(56), 1f).apply { leftMargin = dp(12) })
        root.addView(incomingRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Active in-call controls: Mic Reply + Ack + Hang up
        activeRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val micBtn = makeCallPill("🎤 Répondre", "#2563EB", dp) {
            launchMicReply()
        }
        val okBtn = makeCallPill("✓ Compris", "#10B981", dp) {
            finishCall("answered_ack", "Compris, je raccroche et je m’y remets.")
        }
        quickRow.addView(micBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        quickRow.addView(okBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(8) })
        activeRow.addView(quickRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) })

        val hangBtn = makeCallPill("Raccrocher", "#E11D48", dp) {
            finishCall("completed", "Appel terminé.")
        }
        activeRow.addView(hangBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)))
        root.addView(activeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        setContentView(root)
    }

    private fun makeCallPill(label: String, hex: String, dp: (Int) -> Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hex))
                cornerRadius = dp(28).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun startRinging() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ringPlayer = MediaPlayer().apply {
                setDataSource(applicationContext, uri)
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
        } catch (_: Throwable) {
        }
        try {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator = v
            val pattern = longArrayOf(0, 600, 700, 600, 700)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun stopRinging() {
        try { ringPlayer?.stop() } catch (_: Throwable) {}
        try { ringPlayer?.release() } catch (_: Throwable) {}
        ringPlayer = null
        try { vibrator?.cancel() } catch (_: Throwable) {}
    }

    private fun onAnswerCall(store: CoachStore) {
        if (answered) return
        answered = true
        stopRinging()
        incomingRow.visibility = View.GONE
        activeRow.visibility = View.VISIBLE
        statusTv.text = "En ligne · 00:00"
        statusTv.setTextColor(Color.parseColor("#34D399"))
        scriptTv.text = "« $speechScript »"
        mainHandler.postDelayed(timerTick, 1_000L)

        // Speak via French Android TTS modulated by mood!
        val mood = store.getMoodState()
        tts = TextToSpeech(applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) {
                try {
                    tts?.language = Locale.FRANCE
                    tts?.setPitch(if (mood == CoachStore.MOOD_INFLEXIBLE) 0.96f else 1.06f)
                    tts?.setSpeechRate(if (mood == CoachStore.MOOD_INFLEXIBLE) 1.02f else 0.96f)
                    tts?.speak(speechScript, TextToSpeech.QUEUE_FLUSH, null, "coach_call_tts")
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun launchMicReply() {
        try {
            tts?.stop()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Réponds à $callerName...")
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_MIC)
        } catch (_: Throwable) {
            finishCall("answered_ack", "J’ai bien noté.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MIC && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                finishCall("voice_replied", spoken)
            }
        }
    }

    private fun finishCall(outcome: String, note: String) {
        if (!outcomeReported) {
            outcomeReported = true
            CoachEventEngine.onSimulatedCallFinished(applicationContext, callerId, callerName, outcome, note)
        }
        cleanup()
        finish()
    }

    private fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        stopRinging()
        try { tts?.stop() } catch (_: Throwable) {}
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
        avatarBmp?.let { try { if (!it.isRecycled) it.recycle() } catch (_: Throwable) {} }
        avatarBmp = null
    }

    override fun onDestroy() {
        if (!outcomeReported) {
            outcomeReported = true
            CoachEventEngine.onSimulatedCallFinished(
                applicationContext,
                callerId,
                callerName,
                if (answered) "completed" else "declined",
                if (answered) "Appel terminé." else "Appel fermé."
            )
        }
        cleanup()
        super.onDestroy()
    }

    private fun buildCircleBitmap(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(src.width, src.height)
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

    companion object {
        private const val REQ_MIC = 9421
        const val EXTRA_CALLER_ID = "caller_id"
        const val EXTRA_CALLER_NAME = "caller_name"
        const val EXTRA_CALLER_ROLE = "caller_role"
        const val EXTRA_SCRIPT = "speech_script"

        fun launch(
            context: Context,
            callerId: String,
            callerName: String,
            callerRole: String,
            script: String
        ): Boolean {
            // V47: Prefer OEM-proof full-screen Overlay so calls NEVER fail silently from background on Xiaomi/Android 15!
            if (CoachSimulatedCallOverlay.canShow(context)) {
                return CoachSimulatedCallOverlay.show(context, callerId, callerName, callerRole, script)
            }
            return try {
                val intent = Intent(context.applicationContext, CoachSimulatedCallActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(EXTRA_CALLER_ID, callerId)
                    putExtra(EXTRA_CALLER_NAME, callerName)
                    putExtra(EXTRA_CALLER_ROLE, callerRole)
                    putExtra(EXTRA_SCRIPT, script)
                }
                context.applicationContext.startActivity(intent)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
