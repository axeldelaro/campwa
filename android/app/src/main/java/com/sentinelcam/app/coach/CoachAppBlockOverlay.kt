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
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sentinelcam.app.MainActivity
import com.sentinelcam.app.control.AppBlockActivity
import com.sentinelcam.app.control.SentinelAccessibilityService

/**
 * V50 Unstoppable 0-ms Native `WindowManager` App Disable & Restriction Shield:
 * - Renders via `TYPE_ACCESSIBILITY_OVERLAY` (or `TYPE_APPLICATION_OVERLAY`) so Xiaomi HyperOS,
 *   Samsung One UI & Android 15 BAL can NEVER swallow a temporary app disable or quota cut!
 * - Shows the active Council member's portrait, exact restriction badge, AI's custom sarcastic reason,
 *   live ticking countdown (or step progress), and direct "Négocier" / "Fermer" buttons.
 */
object CoachAppBlockOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var rootView: View? = null
    private var avatarBmp: Bitmap? = null
    private var tickRunnable: Runnable? = null
    private var activePkg: String = ""
    private var activeMode: String = ""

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
        mode: String,
        pkg: String,
        appName: String,
        untilMs: Long,
        customReason: String = "",
        speakerNameOverride: String = ""
    ): Boolean {
        val appCtx = context.applicationContext
        if (!canShow(appCtx)) return false
        if (isShowing && activePkg == pkg && activeMode == mode) return true

        mainHandler.post {
            try {
                dismissImmediateLocked()

                val a11yCtx = SentinelAccessibilityService.getServiceContext()
                val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
                val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
                val uiCtx = if (useA11y) a11yCtx!! else appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val store = CoachStore(appCtx)
                val profile = store.db.getAppProfile(pkg)
                val climate = CoachRestrictionGovernor.climate(store)
                val members = CoachCouncilEngine.getActiveMembers(store)
                val chosenMember = members.firstOrNull {
                    it.name.equals(speakerNameOverride.ifBlank { profile?.disabledBy ?: "" }, ignoreCase = true)
                } ?: members.firstOrNull()
                val spkId = chosenMember?.id ?: "lead"
                val spkName = speakerNameOverride.ifBlank { chosenMember?.name ?: store.coachName }

                val (badgeText, badgeColorHex, defaultReason) = when (mode) {
                    AppBlockActivity.MODE_OPENS -> Triple(
                        "🔢 PAUSE OUVERTURES · $spkName",
                        "#F59E0B",
                        "Tu as déjà ouvert $appName ${profile?.opensToday ?: 0} fois aujourd’hui. On fait une pause jusqu’à demain — ou demande-moi un peu de rab si c’est utile."
                    )
                    AppBlockActivity.MODE_SESSION -> Triple(
                        "⏳ PAUSE SESSION · $spkName",
                        "#FB7185",
                        "Tu as eu une bonne session sur $appName. On souffle quelques minutes avant d’y retourner."
                    )
                    AppBlockActivity.MODE_SCROLL_QUOTA, AppBlockActivity.MODE_REELS -> Triple(
                        "📜 PAUSE SCROLL · $spkName",
                        "#F43F5E",
                        "Tu viens d’enchaîner pas mal de défilement sur $appName. Petite pause pour reposer ton attention — ou demande +5 min."
                    )
                    AppBlockActivity.MODE_DRIP_FEED -> Triple(
                        "💧 COMPTE-GOUTTES · $spkName",
                        "#38BDF8",
                        "Ta dose de $appName pour cette fenêtre est terminée. Prochaine ouverture bientôt, ou négocie un petit rab."
                    )
                    AppBlockActivity.MODE_PICKUP_COOLDOWN -> Triple(
                        "📱 PAUSE RÉFLEXE · $spkName",
                        "#F59E0B",
                        "Tu déverrouilles beaucoup par réflexe. On laisse retomber la pression quelques minutes."
                    )
                    AppBlockActivity.MODE_SEDENTARY -> Triple(
                        "🚶 BOUGE UN PEU · $spkName",
                        "#34D399",
                        "Tu es assis devant l’écran depuis un bon moment. Quelques pas réels et je te rouvre $appName."
                    )
                    AppBlockActivity.MODE_QUARANTINE -> Triple(
                        "🔒 QUARANTAINE · $spkName",
                        "#C084FC",
                        "$appName est en quarantaine pour le moment. Dis-moi dans le chat pourquoi tu en as besoin."
                    )
                    AppBlockActivity.MODE_CURFEW -> Triple(
                        "🌙 MODE NUIT · $spkName",
                        "#818CF8",
                        "Il est tard. $appName attendra demain matin pour préserver ton sommeil."
                    )
                    AppBlockActivity.MODE_DETOX -> Triple(
                        "☣️ DÉTOX TOTALE · $spkName",
                        "#EF4444",
                        "Mode Détox actif : aucune distraction ouverte pendant ce créneau."
                    )
                    else -> Triple(
                        "🚫 EN PAUSE · $spkName",
                        "#FB7185",
                        "J’ai mis $appName en pause pour un moment. Si tu as besoin de finir un truc, demande-moi +5 min."
                    )
                }

                val shownReason = customReason.trim()
                    .ifEmpty { profile?.disabledReason?.trim().orEmpty() }
                    .ifEmpty { defaultReason }

                val root = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.argb(248, 8, 10, 18))
                    setPadding(dp(24), dp(48), dp(24), dp(40))
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                val card = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(22), dp(26), dp(22), dp(22))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#111624"))
                        cornerRadius = dp(24).toFloat()
                        setStroke(dp(1), Color.parseColor("#2A344B"))
                    }
                }

                val avSize = dp(82)
                val rawBytes = if (spkId != "lead") store.getCouncilAvatarBytes(spkId) ?: store.getAvatarBytes() else store.getAvatarBytes()
                val circ = rawBytes?.let { buildCircleBitmap(it, avSize) }
                if (circ != null) {
                    avatarBmp = circ
                    val iv = ImageView(uiCtx).apply {
                        setImageBitmap(circ)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    card.addView(iv, LinearLayout.LayoutParams(avSize, avSize))
                }

                val badgeTv = TextView(uiCtx).apply {
                    text = badgeText
                    setTextColor(Color.parseColor(badgeColorHex))
                    textSize = 11f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(14), 0, dp(6))
                }
                card.addView(badgeTv)

                val appTitleTv = TextView(uiCtx).apply {
                    text = appName
                    setTextColor(Color.WHITE)
                    textSize = 22f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
                card.addView(appTitleTv)

                val reasonTv = TextView(uiCtx).apply {
                    text = "« $shownReason »"
                    setTextColor(Color.parseColor("#CBD5E1"))
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(12), dp(4), dp(14))
                }
                card.addView(reasonTv)

                val countdownTv = TextView(uiCtx).apply {
                    text = formatRemaining(mode, untilMs, store)
                    setTextColor(Color.parseColor("#FB7185"))
                    textSize = 28f
                    setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, dp(18))
                }
                card.addView(countdownTv)

                // Stats pill if learned profile exists
                if (profile != null && (profile.opensToday > 0 || profile.addictionScore > 0)) {
                    val statTv = TextView(uiCtx).apply {
                        text = "${profile.opensToday} ouv. auj · ${profile.todaySec / 60} min · Posture ${climate.stance.labelFr} · Jokers ${climate.jokersLeft}/${climate.jokersMax}"
                        setTextColor(Color.parseColor("#94A3B8"))
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#1E293B"))
                            cornerRadius = dp(10).toFloat()
                        }
                    }
                    card.addView(
                        statTv,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(18)
                        }
                    )
                }

                // 1-tap instant human plea ("+5 min" via joker or discounted credits)
                if (pkg.isNotBlank() && mode !in setOf(
                        AppBlockActivity.MODE_DETOX,
                        AppBlockActivity.MODE_LOST,
                        AppBlockActivity.MODE_MANDATORY_MSG,
                        AppBlockActivity.MODE_SEDENTARY
                    )
                ) {
                    val graceBtn = TextView(uiCtx).apply {
                        text = if (climate.jokersLeft > 0) "⏱ Demander +5 min (joker : ${climate.jokersLeft})" else "⏱ Demander +5 min"
                        setTextColor(Color.WHITE)
                        textSize = 14f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setPadding(dp(18), dp(13), dp(18), dp(13))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#0F766E"))
                            cornerRadius = dp(14).toFloat()
                            setStroke(dp(1), Color.parseColor("#14B8A6"))
                        }
                        setOnClickListener { btn ->
                            btn.isEnabled = false
                            (btn as TextView).text = "Je réfléchis…"
                            Thread {
                                val r = CoachRestrictionGovernor.requestGrace(appCtx, store, pkg, appName, 5)
                                mainHandler.post {
                                    if (r.granted) {
                                        dismissImmediateLocked()
                                        CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, spkId, spkName)
                                        CoachEventEngine.notifyCoachStateChanged()
                                    } else {
                                        reasonTv.text = "« ${r.line} »"
                                        btn.text = "Refusé — négocie dans le chat"
                                        btn.alpha = 0.55f
                                    }
                                }
                            }.start()
                        }
                    }
                    card.addView(
                        graceBtn,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(10)
                        }
                    )
                }

                val negotiateBtn = TextView(uiCtx).apply {
                    text = "💬 Négocier avec $spkName"
                    setTextColor(Color.WHITE)
                    textSize = 14.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(18), dp(14), dp(18), dp(14))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#E11D48"))
                        cornerRadius = dp(14).toFloat()
                    }
                    setOnClickListener {
                        store.pendingNegotiatePkg = pkg
                        store.pendingNegotiateAppName = appName
                        dismissImmediateLocked()
                        try {
                            val launch = Intent(appCtx, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            appCtx.startActivity(launch)
                        } catch (_: Throwable) {
                            SentinelAccessibilityService.requestPressHome()
                        }
                    }
                }
                card.addView(
                    negotiateBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                )

                val closeBtn = TextView(uiCtx).apply {
                    text = "← Fermer $appName"
                    setTextColor(Color.parseColor("#CBD5E1"))
                    textSize = 13.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E293B"))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.parseColor("#334155"))
                    }
                    setOnClickListener {
                        CoachAppLearningEngine.markAppCutOrLeft(pkg, appName)
                        CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = true)
                        dismissImmediateLocked()
                        SentinelAccessibilityService.requestPressHome()
                    }
                }
                card.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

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
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }

                wm.addView(root, lp)
                attachedWm = wm
                rootView = root
                activePkg = pkg
                activeMode = mode
                isShowing = true

                // Also softly send underlying blocked app to background so audio/video stops immediately!
                CoachAudioControlHelper.pauseBackgroundMediaOnly(appCtx)
                SentinelAccessibilityService.requestPressHome()

                val tick = object : Runnable {
                    override fun run() {
                        if (!isShowing) return
                        val now = System.currentTimeMillis()
                        val st = try { CoachStore(appCtx) } catch (_: Throwable) { null }
                        if (st == null || !st.coachEnabled || st.hasActivePassFor(pkg, now)) {
                            dismissImmediateLocked()
                            return
                        }
                        if (mode != AppBlockActivity.MODE_SEDENTARY && untilMs > 0L && now >= untilMs) {
                            dismissImmediateLocked()
                            return
                        }
                        if (mode == AppBlockActivity.MODE_SEDENTARY && !st.sedentaryLockActive) {
                            dismissImmediateLocked()
                            return
                        }
                        countdownTv.text = formatRemaining(mode, untilMs, st)
                        mainHandler.postDelayed(this, 1_000L)
                    }
                }
                tickRunnable = tick
                mainHandler.postDelayed(tick, 1_000L)
            } catch (_: Throwable) {
                dismissImmediateLocked()
            }
        }
        return true
    }

    fun dismissNow() {
        mainHandler.post { dismissImmediateLocked() }
    }

    private fun dismissImmediateLocked() {
        tickRunnable?.let { mainHandler.removeCallbacks(it) }
        tickRunnable = null
        val v = rootView
        val wm = attachedWm
        rootView = null
        attachedWm = null
        activePkg = ""
        activeMode = ""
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
    }

    private fun formatRemaining(mode: String, untilMs: Long, store: CoachStore): String {
        if (mode == AppBlockActivity.MODE_SEDENTARY) {
            return "${store.getSedentaryStepsDone()} / ${store.sedentaryRequiredSteps} pas"
        }
        val remSec = ((untilMs - System.currentTimeMillis()) / 1_000L).coerceAtLeast(0L)
        val h = remSec / 3600L
        val m = (remSec % 3600L) / 60L
        val s = remSec % 60L
        return when {
            h > 0L -> String.format("%dh %02dm %02ds", h, m, s)
            m > 0L -> String.format("%02dm %02ds", m, s)
            else -> "${s}s"
        }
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
