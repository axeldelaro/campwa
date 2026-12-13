package com.sentinelcam.app.coach

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * #17 Mindful Friction Gate (10-30s Breathing & Justification before opening a distraction app - v43):
 * Intercepts an allowed leisure app ONCE per 15-minute window:
 * - Shows active Council member's portrait & calm breathing countdown (`frictionGateSec`: 10..30s)
 * - Offers an instant green button: "Finalement je ferme (+15 XP)" -> sends user Home & rewards discipline!
 * - Unlocks "Ouvrir quand même (15 min)" ONLY when countdown hits 0 AND (if enabled) a short justification
 *   is chosen/typed, which is recorded in long-term memory so the Council remembers recurring excuses!
 */
class CoachFrictionGateActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var targetPkg: String = ""
    private var targetAppName: String = ""
    private var speakerName: String = ""
    private var speakerId: String = "lead"
    private var totalSeconds: Int = 15
    private var secondsLeft: Int = 15
    private var requireReason: Boolean = true
    private var selectedQuickReason: String = ""
    private var avatarBmp: Bitmap? = null

    private lateinit var timerTv: TextView
    private lateinit var breathHintTv: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var reasonInput: EditText
    private lateinit var proceedBtn: Button
    private val chipViews = ArrayList<Pair<String, TextView>>()

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (isFinishing) return
            if (secondsLeft > 0) {
                secondsLeft--
                updateCountdownUi()
                handler.postDelayed(this, 1_000L)
            } else {
                updateCountdownUi()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = CoachStore(applicationContext)
        targetPkg = intent.getStringExtra(EXTRA_PKG).orEmpty()
        targetAppName = intent.getStringExtra(EXTRA_APP_NAME)?.ifBlank { "cette appli" } ?: "cette appli"
        totalSeconds = intent.getIntExtra(EXTRA_SECONDS, store.frictionGateSec).coerceIn(5, 30)
        secondsLeft = totalSeconds
        requireReason = store.frictionGateRequireReason && CoachRestrictionGovernor.climate(store).leniency < 58

        val members = CoachCouncilEngine.getActiveMembers(store)
        val speaker = members.firstOrNull()
        speakerId = speaker?.id ?: "lead"
        speakerName = speaker?.name ?: store.coachName

        buildUi(store)
        updateCountdownUi()
        handler.postDelayed(tickRunnable, 1_000L)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        try { avatarBmp?.recycle() } catch (_: Throwable) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        onResistAndClose()
    }

    private fun buildUi(store: CoachStore) {
        val d = resources.displayMetrics.density
        val dp: (Int) -> Int = { v -> (v * d).toInt() }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#0B1120"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(48), dp(22), dp(36))
        }

        val avSize = dp(82)
        val rawBytes = if (speakerId != "lead") {
            store.getCouncilAvatarBytes(speakerId) ?: store.getAvatarBytes()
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
                text = speakerName.take(1).uppercase()
                setTextColor(Color.WHITE)
                textSize = 28f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#6366F1"))
                }
            }
            root.addView(badge, LinearLayout.LayoutParams(avSize, avSize))
        }

        val pill = TextView(this).apply {
            text = "SAS DE FRICTION · ${speakerName.uppercase()}"
            setTextColor(Color.parseColor("#A5B4FC"))
            textSize = 11f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(16), 0, dp(6))
        }
        root.addView(pill)

        val titleTv = TextView(this).apply {
            text = "Pourquoi tu ouvres $targetAppName maintenant ?"
            setTextColor(Color.WHITE)
            textSize = 21f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(14))
        }
        root.addView(titleTv)

        timerTv = TextView(this).apply {
            text = "${secondsLeft}s"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 42f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(timerTv)

        breathHintTv = TextView(this).apply {
            text = "Inspire lentement… prends 2 secondes pour décider vraiment."
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(14))
        }
        root.addView(breathHintTv)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = totalSeconds
            progress = 0
        }
        root.addView(
            progressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8)).apply {
                bottomMargin = dp(20)
            }
        )

        // Optional mandatory quick justification
        if (requireReason) {
            val qLabel = TextView(this).apply {
                text = "Ta vraie raison (enregistrée pour le Conseil) :"
                setTextColor(Color.parseColor("#CBD5E1"))
                textSize = 12f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setPadding(0, 0, 0, dp(8))
            }
            root.addView(qLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            val quickReasons = listOf(
                "Message ou info précise",
                "Courte pause consciente",
                "Ennui / pur réflexe"
            )
            val chipsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            for (qr in quickReasons) {
                val tv = TextView(this).apply {
                    text = qr
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 13f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    background = makeChipBg(false, dp)
                    setOnClickListener {
                        selectedQuickReason = qr
                        reasonInput.setText(qr)
                        refreshChipStyles(dp)
                        updateCountdownUi()
                    }
                }
                chipViews.add(Pair(qr, tv))
                chipsBox.addView(
                    tv,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
            root.addView(chipsBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            reasonInput = EditText(this).apply {
                hint = "Ou écris ta raison en 3 mots..."
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                textSize = 13.5f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor("#334155"))
                }
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        updateCountdownUi()
                    }
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
            }
            root.addView(
                reasonInput,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(20)
                }
            )
        } else {
            reasonInput = EditText(this).apply { visibility = View.GONE }
        }

        // Primary Green Button: Resist right now (+15 XP!)
        val resistBtn = Button(this).apply {
            text = "✓ Finalement je ferme (+15 XP)"
            isAllCaps = false
            textSize = 14.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#10B981"))
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener { onResistAndClose() }
        }
        root.addView(
            resistBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        // Secondary Proceed Button (unlocked at 0s + reason)
        proceedBtn = Button(this).apply {
            text = "Patiente (${secondsLeft}s)…"
            isAllCaps = false
            textSize = 13.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { onProceedAnyway() }
        }
        root.addView(
            proceedBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeChipBg(selected: Boolean, dp: (Int) -> Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(if (selected) Color.parseColor("#312E81") else Color.parseColor("#1E293B"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), if (selected) Color.parseColor("#818CF8") else Color.parseColor("#334155"))
        }
    }

    private fun refreshChipStyles(dp: (Int) -> Int) {
        for ((txt, tv) in chipViews) {
            tv.background = makeChipBg(txt == selectedQuickReason, dp)
        }
    }

    private fun updateCountdownUi() {
        val elapsed = (totalSeconds - secondsLeft).coerceIn(0, totalSeconds)
        progressBar.progress = elapsed
        timerTv.text = if (secondsLeft > 0) "${secondsLeft}s" else "Prêt"
        breathHintTv.text = when {
            secondsLeft > totalSeconds / 2 -> "Inspire calmement… est-ce vraiment utile maintenant ?"
            secondsLeft > 0 -> "Expire doucement… tu peux encore fermer et garder le contrôle."
            else -> "Pause terminée. Choisis consciemment."
        }
        val reasonOk = !requireReason || (reasonInput.text?.toString()?.trim()?.length ?: 0) >= 3
        val canOpen = secondsLeft <= 0 && reasonOk
        val graceMin = (CoachRestrictionGovernor.frictionGraceMs(CoachStore(applicationContext)) / 60_000L).toInt().coerceAtLeast(10)
        proceedBtn.isEnabled = canOpen
        proceedBtn.alpha = if (canOpen) 1f else 0.48f
        proceedBtn.text = when {
            secondsLeft > 0 -> "Ouvrir $targetAppName (${secondsLeft}s)…"
            !reasonOk -> "Indique ta raison ci-dessus…"
            else -> "Ouvrir $targetAppName ($graceMin min)"
        }
    }

    private fun onResistAndClose() {
        try {
            val store = CoachStore(applicationContext)
            val resisted = store.incrementFrictionResistedToday()
            store.addDisciplineXp(15)
            store.adjustMood(-3, "A fermé $targetAppName au sas de friction")
            store.adjustTrust(+2)
            if (resisted == 1 || resisted % 3 == 0) {
                CoachEventEngine.postProactiveCoachMessage(
                    context = applicationContext,
                    store = store,
                    body = "Bien joué : tu as refermé $targetAppName devant le sas de friction ($resisted× résisté aujourd’hui, +15 XP).",
                    notify = false,
                    actionsJson = JSONArray().put("🧘 Impulsion maîtrisée (+15 XP)").toString(),
                    speakerId = speakerId,
                    speakerName = speakerName
                )
            } else {
                CoachEventEngine.notifyCoachStateChanged()
            }
        } catch (_: Throwable) {
        }
        try {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(home)
        } catch (_: Throwable) {
        }
        finish()
    }

    private fun onProceedAnyway() {
        if (secondsLeft > 0) return
        val reason = reasonInput.text?.toString()?.trim().orEmpty().take(90)
        if (requireReason && reason.length < 3) return
        val now = System.currentTimeMillis()
        val store = CoachStore(applicationContext)
        grantGrace(targetPkg, now + CoachRestrictionGovernor.frictionGraceMs(store, now))
        try {
            if (reason.isNotEmpty()) {
                store.db.insertMemory("Ouverture $targetAppName justifiée par : « $reason ».", weight = 1)
                if (reason.contains("réflexe", ignoreCase = true) || reason.contains("ennui", ignoreCase = true)) {
                    store.adjustMood(+4, "Ouverture par pur réflexe sur $targetAppName")
                }
            }
            CoachEventEngine.notifyCoachStateChanged()
        } catch (_: Throwable) {
        }
        finish()
    }

    private fun buildCircleBitmap(raw: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
            val minSide = minOf(src.width, src.height)
            val x = (src.width - minSide) / 2
            val y = (src.height - minSide) / 2
            val sq = Bitmap.createBitmap(src, x, y, minSide, minSide)
            val scaled = Bitmap.createScaledBitmap(sq, sizePx, sizePx, true)
            if (sq != src) sq.recycle()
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

    companion object {
        private const val EXTRA_PKG = "friction_pkg"
        private const val EXTRA_APP_NAME = "friction_app_name"
        private const val EXTRA_SECONDS = "friction_seconds"

        private val graceUntilByPkg = ConcurrentHashMap<String, Long>()
        @Volatile
        private var lastLaunchMs: Long = 0L

        fun hasActiveGrace(pkg: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            val until = graceUntilByPkg[pkg] ?: 0L
            return until > nowMs
        }

        fun grantGrace(pkg: String, untilMs: Long) {
            if (pkg.isNotEmpty()) graceUntilByPkg[pkg] = untilMs
        }

        fun clearAllGrace() {
            graceUntilByPkg.clear()
        }

        fun launch(context: Context, pkg: String, appName: String, seconds: Int): Boolean {
            val now = System.currentTimeMillis()
            if (now - lastLaunchMs < 2_500L) return false
            lastLaunchMs = now
            // V47: Prefer OEM-proof full-screen Overlay so Friction Gate works 100 % from background on Xiaomi/Android 15!
            if (CoachFrictionOverlay.canShow(context)) {
                return CoachFrictionOverlay.show(context, pkg, appName, seconds.coerceIn(5, 30))
            }
            return try {
                val i = Intent(context.applicationContext, CoachFrictionGateActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                    putExtra(EXTRA_PKG, pkg)
                    putExtra(EXTRA_APP_NAME, appName)
                    putExtra(EXTRA_SECONDS, seconds.coerceIn(5, 30))
                }
                context.applicationContext.startActivity(i)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
