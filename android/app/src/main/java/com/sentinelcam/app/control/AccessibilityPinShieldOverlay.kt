package com.sentinelcam.app.control

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.sentinelcam.app.MainActivity
import com.sentinelcam.app.coach.CoachEventEngine
import com.sentinelcam.app.coach.CoachNotificationHelper
import com.sentinelcam.app.coach.CoachStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences

/**
 * Unstoppable 0-ms Native `TYPE_ACCESSIBILITY_OVERLAY` Interactive PIN Shield (v35):
 * - Works on Xiaomi MIUI / HyperOS, Samsung One UI, Pixel, Oppo, Vivo & Huawei EVEN when OEMs
 *   silently block background `startActivity()` (`OP_BACKGROUND_START_ACTIVITY`)!
 * - Built-in tactile 0–9 numeric PIN keypad (no soft-keyboard focus quirks inside WindowManager overlays)
 *   plus optional alphanumeric text input fallback.
 * - Used for BOTH:
 *   1) Surgical AdminHub Settings & Device Admin ("Administrateur") lock (`MODE_BYPASS`),
 *   2) App Locks, Schedules, Daily Cap, Category Locks & Pause screens on Xiaomi/OEMs.
 */
object AccessibilityPinShieldOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var overlayRoot: View? = null
    private var activeMode: String = ""
    private var activePkg: String = ""
    private var activeLabel: String = ""
    private var activeUntilMs: Long = 0L
    private var countdownTv: TextView? = null
    private var wrongAttempts: Int = 0
    private var appCtxRef: Context? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    @Volatile
    private var lastHomeDismissAtMs: Long = 0L

    fun isInPostDismissGrace(now: Long): Boolean =
        lastHomeDismissAtMs > 0L && (now - lastHomeDismissAtMs) < 1_200L

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val ctx = appCtxRef ?: return
            val now = System.currentTimeMillis()
            val prefs = try {
                PortalPreferences(ctx)
            } catch (_: Throwable) {
                return
            }

            val coach = try { CoachStore(ctx) } catch (_: Throwable) { null }
            if (!prefs.parentManaged && coach?.coachEnabled != true) {
                hide()
                return
            }
            if (coach?.coachEnabled == true && activeMode != AppBlockActivity.MODE_BYPASS && activeMode != AppBlockActivity.MODE_MANDATORY_MSG &&
                coach.hasActivePassFor(activePkg, now)
            ) {
                hide()
                return
            }

            val stillBlocked = when (activeMode) {
                AppBlockActivity.MODE_BYPASS -> prefs.settingsUnlockUntilMs <= now
                AppBlockActivity.MODE_MANDATORY_MSG -> prefs.isMandatoryMessagePending()
                AppBlockActivity.MODE_DETOX -> {
                    val sc = try { com.sentinelcam.app.selfcontrol.SelfControlStore(ctx) } catch (_: Throwable) { null }
                    activeUntilMs = sc?.nuclearDetoxUntilMs ?: 0L
                    activeUntilMs > now
                }
                AppBlockActivity.MODE_SEDENTARY -> {
                    val c = coach
                    if (c != null && c.coachEnabled && c.sedentaryLockActive) {
                        val done = c.getSedentaryStepsDone()
                        val req = c.sedentaryRequiredSteps
                        countdownTv?.text = "$done / $req pas"
                        done < req
                    } else {
                        false
                    }
                }
                AppBlockActivity.MODE_PICKUP_COOLDOWN -> {
                    activeUntilMs = coach?.pickupCooldownUntilMs ?: 0L
                    coach?.coachEnabled == true && activeUntilMs > now
                }
                AppBlockActivity.MODE_SCROLL_QUOTA -> {
                    activeUntilMs = coach?.getScrollCooldownUntilMs(activePkg, now) ?: 0L
                    coach?.coachEnabled == true && activeUntilMs > now
                }
                AppBlockActivity.MODE_DRIP_FEED -> {
                    val c = coach
                    if (c != null && c.coachEnabled && c.dripFeedEnabled) {
                        val rem = com.sentinelcam.app.coach.CoachDripFeedEngine.getRemainingSliceSecForUi(c, now)
                        activeUntilMs = com.sentinelcam.app.coach.CoachDripFeedEngine.getNextWindowAtMsForUi(c, now)
                        rem <= 0 && activeUntilMs > now
                    } else {
                        false
                    }
                }
                AppBlockActivity.MODE_PAUSE -> {
                    activeUntilMs = prefs.screenPausedUntilMs
                    activeUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                AppBlockActivity.MODE_SCHEDULE -> {
                    val activeSch = prefs.getActiveKidsloxScheduleNow(now)
                    if (prefs.getEffectiveFreeModeUntilMs(now) <= now && activeSch != null) {
                        activeUntilMs = prefs.getKidsloxScheduleEndTimestampMs(activeSch, now)
                        true
                    } else {
                        false
                    }
                }
                AppBlockActivity.MODE_CURFEW -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) <= now && prefs.isCurfewActiveNow(now)) {
                        activeUntilMs = prefs.getCurfewEndTimestampMs(now)
                        true
                    } else {
                        false
                    }
                }
                AppBlockActivity.MODE_DAILY_CAP -> {
                    if (prefs.globalDailyLimitMinutes <= 0 || prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else {
                        val map = ScreenTimeHelper.computeTodayUsageSecByPackage(ctx)
                        var sum = 0L
                        for ((p, s) in map) {
                            if (!ScreenTimeHelper.isProtectedSystemPackage(ctx, p)) sum += s
                        }
                        val capSec = ((prefs.globalDailyLimitMinutes + prefs.getGlobalDailyBonusMinutes()).coerceAtLeast(5)) * 60L
                        sum >= capSec
                    }
                }
                AppBlockActivity.MODE_CATEGORY -> {
                    val cat = ScreenTimeHelper.getAppCategoryForPackage(ctx, activePkg)
                    cat != null && prefs.getBlockedAppCategories().contains(cat) && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                AppBlockActivity.MODE_REELS -> {
                    activeUntilMs = prefs.reelsCooldownUntilMs
                    activeUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                AppBlockActivity.MODE_SCHOOL -> {
                    activeUntilMs = prefs.schoolModeUntilMs
                    activeUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now &&
                        !prefs.getSchoolAllowedPackages().contains(activePkg)
                }
                AppBlockActivity.MODE_QUOTA -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else {
                        val q = prefs.getAppQuotas().firstOrNull { it.packageName == activePkg }
                        if (q == null) {
                            false
                        } else {
                            val used = ScreenTimeHelper.computeTodayUsageSecByPackage(ctx)[activePkg] ?: 0L
                            val allowed = (q.dailyLimitMinutes + prefs.getDailyBonusMinutes(activePkg)) * 60L
                            used >= allowed
                        }
                    }
                }
                else -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else {
                        activeUntilMs = prefs.getActiveAppLockRules(now)
                            .firstOrNull { it.packageName == activePkg }?.blockedUntilMs ?: 0L
                        activeUntilMs > now
                    }
                }
            }

            if (!stillBlocked) {
                hide()
                return
            }

            val tv = countdownTv
            if (tv != null && tv.visibility == View.VISIBLE && activeMode != AppBlockActivity.MODE_SEDENTARY && activeUntilMs > now) {
                tv.text = formatRemaining((activeUntilMs - now).coerceAtLeast(0L))
            }
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    fun showSettingsShield(context: Context, pkg: String, reasonTitle: String): Boolean {
        return show(
            context = context,
            mode = AppBlockActivity.MODE_BYPASS,
            pkg = pkg,
            label = reasonTitle,
            untilMs = System.currentTimeMillis() + 3_600_000L
        )
    }

    fun show(
        context: Context,
        mode: String,
        pkg: String,
        label: String,
        untilMs: Long
    ): Boolean {
        val a11yCtx = SentinelAccessibilityService.getServiceContext()
        val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
        val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
        val appCtx = context.applicationContext
        if (!useA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
            return false
        }

        mainHandler.post {
            attachOnMainThread(appCtx, a11yCtx, a11yWm, useA11y, mode, pkg, label, untilMs)
        }
        return true
    }

    private fun attachOnMainThread(
        appCtx: Context,
        a11yCtx: Context?,
        a11yWm: WindowManager?,
        useA11y: Boolean,
        mode: String,
        pkg: String,
        label: String,
        untilMs: Long
    ) {
        if (isShowing && activeMode == mode && activePkg == pkg && activeLabel == label && overlayRoot != null) {
            activeUntilMs = untilMs
            return
        }
        removeExistingNow()

        val uiCtx = a11yCtx ?: appCtx
        val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val prefs = PortalPreferences(appCtx)
        val coach = CoachStore(appCtx)
        val coachActive = coach.coachEnabled
        val coachName = coach.coachName
        val density = uiCtx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        appCtxRef = appCtx
        activeMode = mode
        activePkg = pkg
        activeLabel = label
        activeUntilMs = untilMs
        wrongAttempts = 0

        val isBypassMode = mode == AppBlockActivity.MODE_BYPASS
        val isMandatoryMode = mode == AppBlockActivity.MODE_MANDATORY_MSG
        val hasPin = prefs.hasAdminPin()

        val root = object : FrameLayout(uiCtx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (!isMandatoryMode) goHomeAndHide()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val scroll = ScrollView(uiCtx).apply {
            isFillViewport = true
        }

        val outer = LinearLayout(uiCtx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(42), dp(20), dp(32))
        }

        val card = LinearLayout(uiCtx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            elevation = dp(8).toFloat()
            setPadding(dp(22), dp(24), dp(22), dp(22))
        }

        val (badgeText, badgeColor, titleText, subtitleText, showCountdown) = when (mode) {
            AppBlockActivity.MODE_MANDATORY_MSG -> ShieldCopy(
                badge = "MESSAGE DE L’ADMINISTRATEUR",
                color = "#0284C7",
                title = "Message important à lire",
                subtitle = prefs.mandatoryMessageText.ifBlank { "L’administrateur vous a envoyé un message important." },
                showTimer = false
            )
            AppBlockActivity.MODE_BYPASS -> ShieldCopy(
                badge = "PROTECTION ADMINISTRATEUR",
                color = "#D97706",
                title = label.ifBlank { "Réglages protégés" },
                subtitle = if (hasPin) {
                    "Saisissez le code PIN administrateur pour modifier ce réglage (accès 5 min)."
                } else {
                    "Cet accès est protégé. Définissez un code PIN depuis la console Web (Plus → Sécurité) pour le déverrouiller."
                },
                showTimer = false
            )
            AppBlockActivity.MODE_PAUSE -> ShieldCopy(
                badge = "MODE VERROUILLÉ",
                color = "#E11D48",
                title = "Appareil verrouillé",
                subtitle = "L’administrateur a mis cet appareil en pause.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_SCHEDULE -> ShieldCopy(
                badge = "PLANNING ACTIF",
                color = "#4F46E5",
                title = label.ifBlank { "Plage horaire active" },
                subtitle = "L’accès aux applications reprendra automatiquement à la fin du planning.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_DAILY_CAP -> ShieldCopy(
                badge = "LIMITE QUOTIDIENNE",
                color = "#EA580C",
                title = "Temps d’écran épuisé",
                subtitle = "La limite quotidienne définie par l’administrateur est atteinte jusqu’à minuit.",
                showTimer = false
            )
            AppBlockActivity.MODE_CATEGORY -> ShieldCopy(
                badge = "CATÉGORIE BLOQUÉE",
                color = "#7C3AED",
                title = "${label.ifBlank { "Application" }} bloquée",
                subtitle = "Cette catégorie d’applications est bloquée par l’administrateur.",
                showTimer = false
            )
            AppBlockActivity.MODE_QUOTA -> ShieldCopy(
                badge = "QUOTA ATTEINT",
                color = "#EA580C",
                title = "Temps épuisé sur ${label.ifBlank { "l’application" }}",
                subtitle = "La limite quotidienne de cette application est atteinte.",
                showTimer = false
            )
            AppBlockActivity.MODE_SCHOOL -> ShieldCopy(
                badge = "MODE FOCUS ACTIF",
                color = "#0284C7",
                title = "${label.ifBlank { "Application" }} en pause Focus",
                subtitle = "Seules les applications essentielles restent ouvertes pendant cette session Focus.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_REELS -> ShieldCopy(
                badge = "PAUSE ANTI-SCROLL",
                color = "#D97706",
                title = "Pause vidéos courtes sur ${label.ifBlank { "l’application" }}",
                subtitle = "Limite de vidéos courtes atteinte. Prends quelques minutes pour décrocher !",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_DETOX -> ShieldCopy(
                badge = "DÉTOX NUCLÉAIRE",
                color = "#E11D48",
                title = "Détox en cours",
                subtitle = "Toutes les applis non essentielles sont mises en pause jusqu’à la fin de la détox.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_SEDENTARY -> ShieldCopy(
                badge = "PAUSE MOUVEMENT",
                color = "#0D9488",
                title = "Marche un peu pour rouvrir !",
                subtitle = "Lève-toi et fais tes ${coach.sedentaryRequiredSteps} pas réels (${coach.getSedentaryStepsDone()}/${coach.sedentaryRequiredSteps} faits) — ça rouvre automatiquement.",
                showTimer = true
            )
            AppBlockActivity.MODE_PICKUP_COOLDOWN -> ShieldCopy(
                badge = "PAUSE DÉVERROUILLAGES",
                color = "#D97706",
                title = "Trop d’ouvertures cette heure",
                subtitle = "Petite pause de quelques minutes pour souffler loin des distractions.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_SCROLL_QUOTA -> ShieldCopy(
                badge = "QUOTA SWIPES ATTEINT",
                color = "#DB2777",
                title = "Pause scroll sur ${label.ifBlank { "l’application" }}",
                subtitle = "Tu as atteint ta limite de swipes ! Reviens nous voir dans le chat ou fais une pause.",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_DRIP_FEED -> ShieldCopy(
                badge = "MODE COMPTE-GOUTTES",
                color = "#0284C7",
                title = "Tranche terminée sur ${label.ifBlank { "l’application" }}",
                subtitle = "Ta tranche de ${coach.dripSliceMin} min est écoulée. Viens négocier un pass dans le chat ou attends la prochaine fenêtre !",
                showTimer = untilMs > System.currentTimeMillis()
            )
            AppBlockActivity.MODE_CURFEW -> ShieldCopy(
                badge = "MODE NUIT",
                color = "#4338CA",
                title = "Bonne nuit · Mode Nuit actif",
                subtitle = "Les distractions dorment jusqu’à demain matin. Tu peux toujours venir nous écrire dans le chat !",
                showTimer = untilMs > System.currentTimeMillis()
            )
            else -> ShieldCopy(
                badge = "APPLICATION VERROUILLÉE",
                color = "#2563EB",
                title = "${label.ifBlank { "Application" }} verrouillée",
                subtitle = if (coachActive) "Viens m’écrire dans le chat si tu veux que je te l’ouvre !" else "Application restreinte par l’administrateur.",
                showTimer = untilMs > System.currentTimeMillis()
            )
        }

        val badgeView = TextView(uiCtx).apply {
            text = if (coachActive && !isBypassMode) {
                "${coachName.uppercase()} · ${coach.getMoodLabelFr().uppercase()}"
            } else {
                badgeText
            }
            textSize = 11f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor(badgeColor))
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FAFC"))
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
        }
        if (coachActive) {
            val rawBmp = coach.loadAvatarBitmap(220)
            if (rawBmp != null) {
                val circ = CoachNotificationHelper.toCircularBitmap(rawBmp)
                if (circ !== rawBmp) {
                    try { rawBmp.recycle() } catch (_: Throwable) {}
                }
                val avatarIv = ImageView(uiCtx).apply {
                    setImageBitmap(circ)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                card.addView(
                    avatarIv,
                    LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                        bottomMargin = dp(12)
                    }
                )
            }
        }
        card.addView(badgeView)

        val titleView = TextView(uiCtx).apply {
            text = titleText
            textSize = 20f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(6))
        }
        card.addView(titleView)

        val coachSubtitle = if (coachActive && !isBypassMode && !isMandatoryMode) {
            when (coach.getMoodState()) {
                CoachStore.MOOD_INFLEXIBLE -> "$coachName verrouille cet accès. Pas de passe-droit — viens négocier ou passe à autre chose."
                CoachStore.MOOD_SEVERITE -> "$coachName garde cet accès fermé pour le moment. Solde disponible : ${coach.balance} ${coach.currencyLabel}."
                else -> "Accès contrôlé par $coachName. Tu peux lui demander un pass dans le chat (solde : ${coach.balance} ${coach.currencyLabel})."
            }
        } else {
            subtitleText
        }

        val subtitleView = TextView(uiCtx).apply {
            text = coachSubtitle
            textSize = 13f
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(14))
        }
        card.addView(subtitleView)

        val timerView = TextView(uiCtx).apply {
            textSize = 26f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(14))
            visibility = if (showCountdown) View.VISIBLE else View.GONE
            if (showCountdown) {
                text = formatRemaining((untilMs - System.currentTimeMillis()).coerceAtLeast(0L))
            }
        }
        countdownTv = timerView
        card.addView(timerView)

        // Primary Action Button: Ack for Mandatory Message, or Return to Home for Locks!
        if (isMandatoryMode) {
            val ackBtn = Button(uiCtx).apply {
                text = "J’ai lu et compris ✓"
                isAllCaps = false
                textSize = 15f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#10B981"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(18), dp(13), dp(18), dp(13))
                setOnClickListener {
                    prefs.acknowledgeMandatoryMessage()
                    prefs.appendSecurityEvent(
                        kind = "admin",
                        title = "Message administrateur lu et validé",
                        detail = "Lecture confirmée : « ${prefs.mandatoryMessageText.take(90)} »"
                    )
                    CameraForegroundService.notifySecurityEventExternal()
                    hide()
                }
            }
            card.addView(
                ackBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            val homeBtn = Button(uiCtx).apply {
                text = "Retour à l’accueil"
                isAllCaps = false
                textSize = 14f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(18), dp(12), dp(18), dp(12))
                setOnClickListener { goHomeAndHide() }
            }
            card.addView(
                homeBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        // Negotiate with Coach (or "+15 min" in Legacy Parent Console mode)
        if (!isBypassMode && !isMandatoryMode) {
            val reqBtn = Button(uiCtx).apply {
                text = if (coachActive) "Négocier avec $coachName" else "Demander +15 min à l’administrateur"
                isAllCaps = false
                textSize = 13f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.parseColor(if (coachActive) "#FFFFFF" else "#0F172A"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (coachActive) "#0F172A" else "#F1F5F9"))
                    cornerRadius = dp(12).toFloat()
                    if (!coachActive) setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
                setPadding(dp(16), dp(11), dp(16), dp(11))
                setOnClickListener {
                    if (coachActive) {
                        val targetPkg = if (mode == AppBlockActivity.MODE_PAUSE || mode == AppBlockActivity.MODE_SCHEDULE) {
                            "__global__"
                        } else {
                            pkg.ifBlank { "__global__" }
                        }
                        val targetName = if (mode == AppBlockActivity.MODE_PAUSE || mode == AppBlockActivity.MODE_SCHEDULE) {
                            "l’appareil"
                        } else {
                            label.ifBlank { "cette appli" }
                        }
                        coach.pendingNegotiatePkg = targetPkg
                        coach.pendingNegotiateAppName = targetName
                        CoachEventEngine.notifyCoachStateChanged()
                        hide()
                        try {
                            val chatIntent = Intent(appCtx, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                putExtra("open_coach_chat", true)
                            }
                            appCtx.startActivity(chatIntent)
                        } catch (_: Throwable) {
                        }
                    } else {
                        val targetPkg = if (mode == AppBlockActivity.MODE_PAUSE || mode == AppBlockActivity.MODE_SCHEDULE) {
                            "__global__"
                        } else {
                            pkg.ifBlank { "__global__" }
                        }
                        val targetName = if (mode == AppBlockActivity.MODE_PAUSE || mode == AppBlockActivity.MODE_SCHEDULE) {
                            "Appareil"
                        } else {
                            label.ifBlank { "Application" }
                        }
                        CameraForegroundService.submitTimeExtensionRequest(appCtx, targetPkg, targetName, 15)
                        isEnabled = false
                        text = "Demande envoyée ✓"
                    }
                }
            }
            card.addView(
                reqBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
        }

        // Tactile Built-in PIN Keypad (on Settings anti-tamper, or legacy parent console locks)
        if (hasPin && !isMandatoryMode && (!coachActive || isBypassMode)) {
            val pinSection = LinearLayout(uiCtx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                visibility = if (isBypassMode) View.VISIBLE else View.GONE
                setPadding(0, dp(16), 0, 0)
            }

            if (!isBypassMode) {
                val togglePinTv = TextView(uiCtx).apply {
                    text = "Déverrouiller avec le code PIN administrateur"
                    textSize = 12f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setTextColor(Color.parseColor("#475569"))
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(14), dp(8), dp(4))
                    setOnClickListener {
                        pinSection.visibility = if (pinSection.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                }
                card.addView(togglePinTv)
            }

            val enteredDigits = StringBuilder()
            val pinDisplay = TextView(uiCtx).apply {
                text = "○  ○  ○  ○"
                textSize = 20f
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F8FAFC"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
            }
            pinSection.addView(
                pinDisplay,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )

            val errorTv = TextView(uiCtx).apply {
                textSize = 11.5f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.parseColor("#E11D48"))
                gravity = Gravity.CENTER
                visibility = View.GONE
                setPadding(0, 0, 0, dp(8))
            }
            pinSection.addView(errorTv)

            fun updateDots() {
                val len = enteredDigits.length
                if (len == 0) {
                    pinDisplay.text = "○  ○  ○  ○"
                    pinDisplay.setTextColor(Color.parseColor("#94A3B8"))
                } else {
                    val dots = "●".repeat(len) + if (len < 4) "○".repeat(4 - len) else ""
                    pinDisplay.text = dots.toCharArray().joinToString("  ")
                    pinDisplay.setTextColor(Color.parseColor("#0F172A"))
                }
            }

            fun verifyAndUnlock(candidate: String) {
                if (candidate.length < 4) {
                    errorTv.text = "Saisissez au moins 4 caractères."
                    errorTv.visibility = View.VISIBLE
                    return
                }
                if (prefs.verifyAdminPin(candidate)) {
                    wrongAttempts = 0
                    val now = System.currentTimeMillis()
                    when (mode) {
                        AppBlockActivity.MODE_BYPASS -> {
                            prefs.settingsUnlockUntilMs = now + 5 * 60_000L
                            prefs.appendSecurityEvent(
                                kind = "admin",
                                title = "Accès réglages déverrouillé",
                                detail = "Code PIN administrateur validé (5 min) pour : ${label.ifBlank { pkg }}."
                            )
                            CameraForegroundService.notifySecurityEventExternal()
                        }
                        AppBlockActivity.MODE_PAUSE -> prefs.screenPausedUntilMs = 0L
                        AppBlockActivity.MODE_SCHEDULE,
                        AppBlockActivity.MODE_CURFEW -> prefs.curfewBypassUntilMs = now + 30 * 60_000L
                        AppBlockActivity.MODE_DAILY_CAP -> prefs.addGlobalDailyBonusMinutes(30)
                        AppBlockActivity.MODE_REELS -> {
                            prefs.reelsCooldownUntilMs = 0L
                            prefs.resetReelsSessionSwipes()
                        }
                        AppBlockActivity.MODE_QUOTA -> if (pkg.isNotEmpty()) prefs.addDailyBonusMinutes(pkg, 30)
                        AppBlockActivity.MODE_CATEGORY -> {
                            val cat = ScreenTimeHelper.getAppCategoryForPackage(appCtx, pkg)
                            if (cat != null) {
                                val nextCats = prefs.getBlockedAppCategories().toMutableSet()
                                nextCats.remove(cat)
                                prefs.setBlockedAppCategories(nextCats)
                            }
                        }
                        else -> if (pkg.isNotEmpty()) prefs.removeAppLockRule(pkg)
                    }
                    CameraForegroundService.syncAccessChannels(appCtx)
                    hide()
                } else {
                    wrongAttempts++
                    enteredDigits.clear()
                    updateDots()
                    errorTv.text = "Code PIN administrateur incorrect."
                    errorTv.visibility = View.VISIBLE
                    if (wrongAttempts >= 2) {
                        CameraForegroundService.reportAdminPinIntrusion(appCtx, wrongAttempts, label.ifBlank { mode })
                    }
                }
            }

            // 3x4 Tactile Keypad Grid
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("⌫", "0", "OK")
            )
            for (rowKeys in rows) {
                val rowLayout = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                for (key in rowKeys) {
                    val isOk = key == "OK"
                    val isDel = key == "⌫"
                    val btn = Button(uiCtx).apply {
                        text = key
                        isAllCaps = false
                        textSize = if (isOk) 14f else 18f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        setTextColor(
                            when {
                                isOk -> Color.WHITE
                                isDel -> Color.parseColor("#E11D48")
                                else -> Color.parseColor("#0F172A")
                            }
                        )
                        background = GradientDrawable().apply {
                            setColor(
                                when {
                                    isOk -> Color.parseColor("#10B981")
                                    isDel -> Color.parseColor("#FFF1F2")
                                    else -> Color.parseColor("#F8FAFC")
                                }
                            )
                            cornerRadius = dp(12).toFloat()
                            if (!isOk) {
                                setStroke(dp(1), Color.parseColor(if (isDel) "#FECDD3" else "#E2E8F0"))
                            }
                        }
                        setOnClickListener {
                            errorTv.visibility = View.GONE
                            when (key) {
                                "⌫" -> {
                                    if (enteredDigits.isNotEmpty()) {
                                        enteredDigits.deleteCharAt(enteredDigits.length - 1)
                                        updateDots()
                                    }
                                }
                                "OK" -> verifyAndUnlock(enteredDigits.toString())
                                else -> {
                                    if (enteredDigits.length < 12) {
                                        enteredDigits.append(key)
                                        updateDots()
                                        // Auto-unlock smoothly on exact match once >= 4 digits
                                        if (enteredDigits.length >= 4 && prefs.verifyAdminPin(enteredDigits.toString())) {
                                            verifyAndUnlock(enteredDigits.toString())
                                        }
                                    }
                                }
                            }
                        }
                    }
                    rowLayout.addView(
                        btn,
                        LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            setMargins(dp(4), dp(4), dp(4), dp(4))
                        }
                    )
                }
                pinSection.addView(
                    rowLayout,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            // Optional alphanumeric fallback input (for text Admin PINs)
            val textRow = LinearLayout(uiCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                visibility = View.GONE
                setPadding(0, dp(10), 0, 0)
            }
            val textInput = EditText(uiCtx).apply {
                hint = "Code alphanumérique"
                textSize = 13f
                setTextColor(Color.parseColor("#0F172A"))
                setHintTextColor(Color.parseColor("#94A3B8"))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F8FAFC"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
            }
            val textOk = Button(uiCtx).apply {
                text = "OK"
                isAllCaps = false
                textSize = 13f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#10B981"))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener { verifyAndUnlock(textInput.text?.toString().orEmpty()) }
            }
            textRow.addView(textInput, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) })
            textRow.addView(textOk, LinearLayout.LayoutParams(dp(64), dp(44)))

            val alphaToggle = TextView(uiCtx).apply {
                text = "Code avec lettres ? Utiliser le clavier"
                textSize = 11f
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
                setOnClickListener {
                    textRow.visibility = if (textRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
            pinSection.addView(alphaToggle)
            pinSection.addView(
                textRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            card.addView(
                pinSection,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        outer.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        scroll.addView(outer)
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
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
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        try {
            wm.addView(root, lp)
            attachedWm = wm
            overlayRoot = root
            isShowing = true
            mainHandler.removeCallbacks(tickRunnable)
            mainHandler.postDelayed(tickRunnable, 1_000L)
        } catch (_: Throwable) {
            isShowing = false
            attachedWm = null
            overlayRoot = null
        }
    }

    private fun goHomeAndHide() {
        lastHomeDismissAtMs = System.currentTimeMillis()
        SentinelAccessibilityService.requestPressHome()
        mainHandler.postDelayed({ hide() }, 180L)
    }

    fun hide() {
        mainHandler.post {
            removeExistingNow()
        }
    }

    private fun removeExistingNow() {
        mainHandler.removeCallbacks(tickRunnable)
        val root = overlayRoot
        val wm = attachedWm
        overlayRoot = null
        attachedWm = null
        countdownTv = null
        isShowing = false
        activeMode = ""
        activePkg = ""
        activeLabel = ""
        if (root != null && wm != null) {
            try {
                wm.removeViewImmediate(root)
            } catch (_: Throwable) {
                try { wm.removeView(root) } catch (_: Throwable) {}
            }
        }
    }

    private fun formatRemaining(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format("%dh %02dm %02ds", h, m, s)
        } else {
            String.format("%02dm %02ds", m, s)
        }
    }

    private data class ShieldCopy(
        val badge: String,
        val color: String,
        val title: String,
        val subtitle: String,
        val showTimer: Boolean
    )
}
