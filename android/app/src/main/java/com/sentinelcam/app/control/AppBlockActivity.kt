package com.sentinelcam.app.control

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences

/**
 * Unified Fullscreen Parental Control & Lost Mode Lock Shield (v13):
 * - Timed app lock, daily quota, global pause, scheduled night curfew, school whitelist,
 *   anti-bypass (Settings/Play Store), and Lost Mode with emergency call button.
 * - Supports "+15 min" parent extension requests and Admin PIN unlock with intruder capture.
 */
class AppBlockActivity : AppCompatActivity() {

    private lateinit var prefs: PortalPreferences
    private lateinit var scStore: SelfControlStore
    private val handler = Handler(Looper.getMainLooper())

    private var blockMode: String = MODE_APP_LOCK
    private var blockedPackage: String = ""
    private var blockedAppName: String = ""
    private var blockedUntilMs: Long = 0L
    private var wrongPinAttempts = 0

    private lateinit var badgeView: TextView
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var countdownView: TextView
    private lateinit var callOwnerBtn: Button
    private lateinit var requestMoreBtn: Button
    private lateinit var homeBtn: Button
    private lateinit var pinRow: LinearLayout
    private lateinit var pinInput: EditText
    private lateinit var pinErrorView: TextView

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val stillBlocked = when (blockMode) {
                MODE_GEO_SEALED -> scStore.selfControlEnabled && !scStore.canWeakenRulesNow(now)
                MODE_DETOX -> {
                    blockedUntilMs = scStore.nuclearDetoxUntilMs
                    blockedUntilMs > now
                }
                MODE_SESSION -> {
                    blockedUntilMs = scStore.getSessionCooldownUntilMs(blockedPackage)
                    blockedUntilMs > now
                }
                MODE_OPENS -> {
                    val maxO = scStore.getMaxDailyOpens()[blockedPackage] ?: 0
                    maxO > 0 && scStore.getDailyOpensToday(blockedPackage) > maxO
                }
                MODE_QUARANTINE -> scStore.getQuarantinedPackages().contains(blockedPackage)
                MODE_MORNING_STEPS -> scStore.isMorningChallengePending(now)
                MODE_BED_NIGHT -> {
                    if (scStore.bedDetectorLockUntilMs > now) {
                        blockedUntilMs = scStore.bedDetectorLockUntilMs
                        true
                    } else if (scStore.isBedtimeActiveNow(now)) {
                        blockedUntilMs = scStore.getBedtimeEndTimestampMs(now)
                        true
                    } else {
                        false
                    }
                }
                MODE_SCHEDULE -> {
                    val activeKidslox = prefs.getActiveKidsloxScheduleNow(now)
                    if (prefs.getEffectiveFreeModeUntilMs(now) <= now && activeKidslox != null) {
                        blockedUntilMs = prefs.getKidsloxScheduleEndTimestampMs(activeKidslox, now)
                        true
                    } else {
                        scStore.getActiveScheduleNow(now) != null || scStore.getActiveFocusGeofenceMode(now) != null
                    }
                }
                MODE_LOST -> prefs.lostModeEnabled
                MODE_MANDATORY_MSG -> prefs.isMandatoryMessagePending()
                MODE_CATEGORY -> {
                    val cat = ScreenTimeHelper.getAppCategoryForPackage(applicationContext, blockedPackage)
                    cat != null && prefs.getBlockedAppCategories().contains(cat) && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                MODE_DAILY_CAP -> {
                    if (prefs.globalDailyLimitMinutes <= 0 || prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else {
                        val map = ScreenTimeHelper.computeTodayUsageSecByPackage(applicationContext)
                        var sum = 0L
                        for ((p, s) in map) if (!ScreenTimeHelper.isProtectedSystemPackage(applicationContext, p)) sum += s
                        val capSec = ((prefs.globalDailyLimitMinutes + prefs.getGlobalDailyBonusMinutes()).coerceAtLeast(5)) * 60L
                        sum >= capSec
                    }
                }
                MODE_BYPASS -> {
                    // Anti-uninstall & Device Admin surgical shield remains active until unlocked via Admin PIN!
                    prefs.settingsUnlockUntilMs <= now
                }
                MODE_REELS -> {
                    blockedUntilMs = prefs.reelsCooldownUntilMs
                    blockedUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                MODE_SEDENTARY -> {
                    val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                    if (cs.sedentaryLockActive) {
                        val done = cs.getSedentaryStepsDone()
                        val req = cs.sedentaryRequiredSteps
                        subtitleView.text = "Progression : $done / $req pas réels. Lève-toi et marche pour débloquer automatiquement tes distractions."
                        done < req
                    } else {
                        false
                    }
                }
                MODE_SCROLL_QUOTA -> {
                    val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                    blockedUntilMs = cs.getScrollCooldownUntilMs(blockedPackage, now)
                    blockedUntilMs > now
                }
                MODE_DRIP_FEED -> {
                    val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                    if (!cs.dripFeedEnabled) {
                        false
                    } else {
                        val nextWin = com.sentinelcam.app.coach.CoachDripFeedEngine.getNextWindowAtMsForUi(cs, now)
                        val remSlice = com.sentinelcam.app.coach.CoachDripFeedEngine.getRemainingSliceSecForUi(cs, now)
                        blockedUntilMs = nextWin
                        remSlice <= 0 && nextWin > now
                    }
                }
                MODE_PICKUP_COOLDOWN -> {
                    val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                    blockedUntilMs = cs.pickupCooldownUntilMs
                    blockedUntilMs > now
                }
                MODE_PAUSE -> {
                    blockedUntilMs = prefs.screenPausedUntilMs
                    blockedUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                MODE_CURFEW -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) <= now && prefs.isCurfewActiveNow(now)) {
                        blockedUntilMs = prefs.getCurfewEndTimestampMs(now)
                        true
                    } else {
                        false
                    }
                }
                MODE_SCHOOL -> {
                    blockedUntilMs = prefs.schoolModeUntilMs
                    blockedUntilMs > now && prefs.getEffectiveFreeModeUntilMs(now) <= now
                }
                MODE_QUOTA -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else if (blockedPackage.startsWith("group:")) {
                        val gid = blockedPackage.removePrefix("group:")
                        val g = prefs.getAppGroupQuotas().firstOrNull { it.id == gid }
                        if (g == null) {
                            false
                        } else {
                            val map = ScreenTimeHelper.computeTodayUsageSecByPackage(applicationContext)
                            var sum = 0L
                            for (p in g.packages) sum += map[p] ?: 0L
                            val allowed = (g.dailyLimitMinutes + prefs.getDailyBonusMinutes(blockedPackage)) * 60L
                            sum >= allowed
                        }
                    } else {
                        val q = prefs.getAppQuotas().firstOrNull { it.packageName == blockedPackage }
                        if (q == null) {
                            false
                        } else {
                            val used = ScreenTimeHelper.computeTodayUsageSecByPackage(applicationContext)[blockedPackage] ?: 0L
                            val allowed = (q.dailyLimitMinutes + prefs.getDailyBonusMinutes(blockedPackage)) * 60L
                            used >= allowed
                        }
                    }
                }
                else -> {
                    if (prefs.getEffectiveFreeModeUntilMs(now) > now) {
                        false
                    } else {
                        blockedUntilMs = prefs.getActiveAppLockRules(now)
                            .firstOrNull { it.packageName == blockedPackage }?.blockedUntilMs ?: 0L
                        blockedUntilMs > now
                    }
                }
            }

            if (!stillBlocked || (blockMode != MODE_BYPASS && blockMode != MODE_MANDATORY_MSG &&
                    com.sentinelcam.app.coach.CoachStore(applicationContext).hasActivePassFor(blockedPackage, now))
            ) {
                finish()
                return
            }

            if (blockMode == MODE_LOST || blockMode == MODE_MANDATORY_MSG || blockMode == MODE_BYPASS || blockMode == MODE_GEO_SEALED ||
                blockMode == MODE_QUARANTINE || blockMode == MODE_MORNING_STEPS || blockMode == MODE_CATEGORY ||
                blockMode == MODE_SEDENTARY
            ) {
                countdownView.visibility = View.GONE
            } else {
                countdownView.visibility = View.VISIBLE
                countdownView.text = formatRemainingTime((blockedUntilMs - now).coerceAtLeast(0L))
            }

            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PortalPreferences(this)
        scStore = SelfControlStore(this)
        readIntentExtras(intent)
        setContentView(buildUi())
        refreshVisualState()
        handler.post(tickRunnable)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntentExtras(intent)
        refreshVisualState()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android API 33")
    override fun onBackPressed() {
        if (blockMode != MODE_LOST && blockMode != MODE_MANDATORY_MSG) {
            goHome()
        }
    }

    private fun readIntentExtras(src: Intent?) {
        blockMode = src?.getStringExtra(EXTRA_MODE).orEmpty().ifBlank { MODE_APP_LOCK }
        blockedPackage = src?.getStringExtra(EXTRA_PACKAGE).orEmpty()
        blockedAppName = src?.getStringExtra(EXTRA_APP_NAME).orEmpty()
        blockedUntilMs = src?.getLongExtra(EXTRA_UNTIL_MS, 0L) ?: 0L
    }

    private fun isSelfControlSealedMode(): Boolean =
        !prefs.parentManaged && blockMode in setOf(
            MODE_GEO_SEALED, MODE_DETOX, MODE_SESSION, MODE_OPENS,
            MODE_QUARANTINE, MODE_MORNING_STEPS, MODE_BED_NIGHT, MODE_SCHEDULE
        )

    private fun refreshVisualState() {
        val label = blockedAppName.ifBlank { "Application" }
        val zoneLabel = scStore.unlockZoneLabel.ifBlank { "votre zone carte" }
        when (blockMode) {
            MODE_GEO_SEALED -> {
                badgeView.text = "PACTE GEO-VAULT SCELLÉ"
                badgeView.setTextColor(Color.parseColor("#0284C7"))
                titleView.text = "$label verrouillé"
                subtitleView.text = "Règle scellée par votre Pacte. Rendez-vous physiquement dans « $zoneLabel » pour modifier ou débloquer."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_DETOX -> {
                badgeView.text = "CURE DÉTOX NUCLÉAIRE"
                badgeView.setTextColor(Color.parseColor("#059669"))
                titleView.text = "$label en pause Détox"
                subtitleView.text = "Seuls les outils essentiels (Téléphone, SMS, Cartes, Banque, Santé) restent accessibles pendant la cure."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_SESSION -> {
                badgeView.text = "PAUSE DE SESSION"
                badgeView.setTextColor(Color.parseColor("#D97706"))
                titleView.text = "Session terminée sur $label"
                subtitleView.text = "Vous avez atteint votre durée maximale par session. Revenez après la pause obligatoire."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_OPENS -> {
                badgeView.text = "LIMITE D’OUVERTURES"
                badgeView.setTextColor(Color.parseColor("#EA580C"))
                titleView.text = "$label épuisée aujourd’hui"
                subtitleView.text = "Vous avez atteint votre nombre maximal d’ouvertures quotidiennes. Retour demain à minuit."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_QUARANTINE -> {
                badgeView.text = "QUARANTAINE NOUVELLE APP"
                badgeView.setTextColor(Color.parseColor("#7C3AED"))
                titleView.text = "$label en quarantaine"
                subtitleView.text = "Les applications installées sous Pacte scellé sont bloquées automatiquement jusqu’à validation dans « $zoneLabel »."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_MORNING_STEPS -> {
                val cur = scStore.getStepsToday()
                val req = scStore.morningStepsRequired
                badgeView.text = "DÉFI RÉVEIL SANS LIT"
                badgeView.setTextColor(Color.parseColor("#0D9488"))
                titleView.text = "Marchez $req pas pour débloquer"
                subtitleView.text = "Progression du matin : $cur / $req pas. Levez-vous pour démarrer votre journée sans scroll !"
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_BED_NIGHT -> {
                badgeView.text = "SOMMEIL PROTÉGÉ"
                badgeView.setTextColor(Color.parseColor("#4F46E5"))
                titleView.text = "Bonne nuit — écran en repos"
                subtitleView.text = "Couvre-feu sommeil ou détection sous la couette actif. Reposez vos yeux jusqu’au matin."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_SCHEDULE -> {
                badgeView.text = "CRÉNEAU FOCUS ACTIF"
                badgeView.setTextColor(Color.parseColor("#2563EB"))
                titleView.text = "$label"
                subtitleView.text = "Mode Deep Work / Zone Focus actif. Gardez votre concentration !"
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_MANDATORY_MSG -> {
                badgeView.text = "MESSAGE DE L’ADMINISTRATEUR"
                badgeView.setTextColor(Color.parseColor("#0284C7"))
                titleView.text = "Message important à lire"
                subtitleView.text = prefs.mandatoryMessageText.ifBlank { "L’administrateur vous a envoyé un message important." }
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.text = "J’ai lu et compris ✓"
                callOwnerBtn.visibility = View.VISIBLE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.GONE
            }

            MODE_CATEGORY -> {
                badgeView.text = "CATÉGORIE BLOQUÉE"
                badgeView.setTextColor(Color.parseColor("#7C3AED"))
                titleView.text = "$label bloquée"
                subtitleView.text = "Cette catégorie d’applications est restreinte par l’administrateur."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander l’accès à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_DAILY_CAP -> {
                badgeView.text = "PLAFOND QUOTIDIEN"
                badgeView.setTextColor(Color.parseColor("#EA580C"))
                titleView.text = "Temps d’écran du jour épuisé"
                subtitleView.text = "La limite quotidienne définie par l’administrateur est atteinte jusqu’à minuit."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_LOST -> {
                badgeView.text = "MODE PERDU"
                badgeView.setTextColor(Color.parseColor("#FB7185"))
                titleView.text = "Téléphone verrouillé"
                subtitleView.text = prefs.lostModeMessage.ifBlank {
                    "Cet appareil a été déclaré perdu. Merci de contacter le propriétaire."
                }
                subtitleView.visibility = View.VISIBLE
                val phone = prefs.lostModePhone.trim()
                if (phone.isNotEmpty()) {
                    callOwnerBtn.text = "Appeler $phone"
                    callOwnerBtn.visibility = View.VISIBLE
                } else {
                    callOwnerBtn.visibility = View.GONE
                }
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.GONE
            }

            MODE_BYPASS -> {
                badgeView.text = "PROTECTION"
                badgeView.setTextColor(Color.parseColor("#FBBF24"))
                titleView.text = "$label protégé"
                subtitleView.text = "Le code administrateur est requis pour accéder à ces réglages."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_CURFEW -> {
                badgeView.text = "RESTRICTION HORAIRE"
                badgeView.setTextColor(Color.parseColor("#818CF8"))
                titleView.text = "Appareil verrouillé"
                subtitleView.text = "L’appareil sera de nouveau disponible à la fin de la plage horaire."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_SCHOOL -> {
                badgeView.text = "ACCÈS RESTREINT"
                badgeView.setTextColor(Color.parseColor("#38BDF8"))
                titleView.text = "$label en pause"
                subtitleView.text = "Seules les applications autorisées par l’administrateur sont accessibles."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander l’accès (+15 min)"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_QUOTA -> {
                badgeView.text = "QUOTA ATTEINT"
                badgeView.setTextColor(Color.parseColor("#FB923C"))
                titleView.text = "Temps épuisé sur $label"
                subtitleView.text = "La limite quotidienne définie par l’administrateur est atteinte jusqu’à minuit."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_REELS -> {
                badgeView.text = "PAUSE"
                badgeView.setTextColor(Color.parseColor("#D97706"))
                titleView.text = "Accès en pause"
                subtitleView.text = "Limite temporaire atteinte."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            MODE_SEDENTARY -> {
                val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                val done = cs.getSedentaryStepsDone()
                val req = cs.sedentaryRequiredSteps
                badgeView.text = "ANTI-SÉDENTARITÉ"
                badgeView.setTextColor(Color.parseColor("#10B981"))
                titleView.text = "Marche $req pas pour débloquer"
                subtitleView.text = "Progression : $done / $req pas réels. Lève-toi et marche pour débloquer automatiquement tes distractions."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_SCROLL_QUOTA -> {
                badgeView.text = "QUOTA DE SWIPES ATTEINT"
                badgeView.setTextColor(Color.parseColor("#E11D48"))
                titleView.text = "Pause scroll sur $label"
                subtitleView.text = "Tu as atteint ton quota de scrolls autorisés. Reviens après la pause imposée par le Conseil."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_DRIP_FEED -> {
                val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                badgeView.text = "MODE COMPTE-GOUTTES"
                badgeView.setTextColor(Color.parseColor("#0EA5E9"))
                titleView.text = "Tranche de ${cs.dripSliceMin} min épuisée"
                subtitleView.text = "Tes distractions sont distribuées au compte-gouttes (${cs.dripSliceMin} min / ${cs.dripIntervalMin} min). Prochaine ouverture à la fin du chrono."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_PICKUP_COOLDOWN -> {
                badgeView.text = "QUOTA DÉVERROUILLAGES"
                badgeView.setTextColor(Color.parseColor("#F59E0B"))
                titleView.text = "Trop d’ouvertures réflexes"
                subtitleView.text = "Tu déverrouilles ton téléphone trop souvent. Pose-le pendant le cooldown avant de reprendre tes distractions."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.GONE
                homeBtn.visibility = View.VISIBLE
            }

            MODE_PAUSE -> {
                badgeView.text = "APPAREIL VERROUILLÉ"
                badgeView.setTextColor(Color.parseColor("#34D399"))
                titleView.text = "Appareil verrouillé par l’administrateur"
                subtitleView.visibility = View.GONE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }

            else -> {
                badgeView.text = "VERROUILLÉ"
                badgeView.setTextColor(Color.parseColor("#34D399"))
                titleView.text = "$label verrouillée"
                subtitleView.text = "Application restreinte par l’administrateur."
                subtitleView.visibility = View.VISIBLE
                callOwnerBtn.visibility = View.GONE
                requestMoreBtn.visibility = View.VISIBLE
                requestMoreBtn.text = "Demander +15 min à l’administrateur"
                requestMoreBtn.isEnabled = true
                homeBtn.visibility = View.VISIBLE
            }
        }
    }

    private fun buildUi(): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F4F7FB"))
            setPadding(dp(24), dp(36), dp(24), dp(36))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            elevation = dp(6).toFloat()
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }

        badgeView = TextView(this).apply {
            textSize = 11f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F1F5F9"))
                cornerRadius = dp(99).toFloat()
            }
        }
        card.addView(badgeView)

        titleView = TextView(this).apply {
            textSize = 21f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(6))
        }
        card.addView(titleView)

        subtitleView = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(14))
        }
        card.addView(subtitleView)

        countdownView = TextView(this).apply {
            textSize = 28f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(20))
        }
        card.addView(countdownView)

        callOwnerBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#09090B"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#34D399"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(20), dp(13), dp(20), dp(13))
            visibility = View.GONE
            setOnClickListener {
                if (blockMode == MODE_MANDATORY_MSG) {
                    prefs.acknowledgeMandatoryMessage()
                    prefs.appendSecurityEvent(
                        kind = "admin",
                        title = "Message administrateur lu et validé",
                        detail = "Lecture confirmée : « ${prefs.mandatoryMessageText.take(90)} »"
                    )
                    CameraForegroundService.notifySecurityEventExternal()
                    finish()
                    return@setOnClickListener
                }
                val phone = prefs.lostModePhone.trim()
                if (phone.isNotEmpty()) {
                    try {
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        card.addView(
            callOwnerBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        homeBtn = Button(this).apply {
            text = "Retour à l’accueil"
            isAllCaps = false
            textSize = 14f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0EA5E9"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setOnClickListener { goHome() }
        }
        card.addView(
            homeBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        requestMoreBtn = Button(this).apply {
            text = "Demander +15 min à l’administrateur"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F1F5F9"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            setPadding(dp(18), dp(11), dp(18), dp(11))
            setOnClickListener {
                val targetPkg = if (blockMode == MODE_PAUSE || blockMode == MODE_CURFEW) {
                    "__global__"
                } else {
                    blockedPackage.ifBlank { "__global__" }
                }
                val targetName = if (blockMode == MODE_PAUSE || blockMode == MODE_CURFEW) {
                    "Appareil"
                } else {
                    blockedAppName.ifBlank { "Application" }
                }
                CameraForegroundService.submitTimeExtensionRequest(
                    applicationContext,
                    targetPkg,
                    targetName,
                    15
                )
                isEnabled = false
                text = "Demande envoyée à l’administrateur ✓"
            }
        }
        card.addView(
            requestMoreBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        if (prefs.hasAdminPin() && !isSelfControlSealedMode()) {
            val unlockLink = TextView(this).apply {
                text = "Déverrouiller avec le code administrateur"
                textSize = 12f
                setTextColor(Color.parseColor("#475569"))
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(4))
                setOnClickListener {
                    pinRow.visibility = if (pinRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
            card.addView(unlockLink)

            pinRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(0, dp(12), 0, 0)
            }

            pinInput = EditText(this).apply {
                hint = "Code administrateur"
                setHintTextColor(Color.parseColor("#94A3B8"))
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 14f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F8FAFC"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
            }
            pinRow.addView(
                pinInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            pinErrorView = TextView(this).apply {
                textSize = 11f
                setTextColor(Color.parseColor("#FB7185"))
                visibility = View.GONE
                setPadding(0, dp(6), 0, 0)
            }
            pinRow.addView(pinErrorView)

            val confirmBtn = Button(this).apply {
                text = "Débloquer"
                isAllCaps = false
                textSize = 13f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#10B981"))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    val code = pinInput.text?.toString().orEmpty()
                    if (prefs.verifyAdminPin(code)) {
                        wrongPinAttempts = 0
                        val now = System.currentTimeMillis()
                        when (blockMode) {
                            MODE_LOST -> prefs.lostModeEnabled = false
                            MODE_BYPASS -> prefs.settingsUnlockUntilMs = now + 5 * 60_000L
                            MODE_PAUSE -> prefs.screenPausedUntilMs = 0L
                            MODE_SCHEDULE,
                            MODE_CURFEW -> prefs.curfewBypassUntilMs = now + 30 * 60_000L
                            MODE_DAILY_CAP -> prefs.addGlobalDailyBonusMinutes(30)
                            MODE_SCHOOL -> prefs.schoolModeUntilMs = 0L
                            MODE_REELS -> {
                                prefs.reelsCooldownUntilMs = 0L
                                prefs.resetReelsSessionSwipes()
                            }
                            MODE_SEDENTARY -> {
                                com.sentinelcam.app.coach.CoachStore(applicationContext).clearSedentaryLock()
                            }
                            MODE_SCROLL_QUOTA -> {
                                val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                                if (blockedPackage.isNotEmpty()) cs.setScrollCooldownUntilMs(blockedPackage, 0L)
                                else cs.clearAllScrollCooldowns()
                            }
                            MODE_DRIP_FEED -> {
                                val cs = com.sentinelcam.app.coach.CoachStore(applicationContext)
                                cs.dripWindowStartMs = now
                                cs.dripUsedSecInWindow = 0
                            }
                            MODE_PICKUP_COOLDOWN -> {
                                com.sentinelcam.app.coach.CoachStore(applicationContext).pickupCooldownUntilMs = 0L
                            }
                            MODE_QUOTA -> if (blockedPackage.isNotEmpty()) prefs.addDailyBonusMinutes(blockedPackage, 30)
                            else -> if (blockedPackage.isNotEmpty()) prefs.removeAppLockRule(blockedPackage)
                        }
                        CameraForegroundService.syncAccessChannels(applicationContext)
                        finish()
                    } else {
                        wrongPinAttempts++
                        pinErrorView.text = "Code administrateur incorrect."
                        pinErrorView.visibility = View.VISIBLE
                        if (wrongPinAttempts >= 2) {
                            CameraForegroundService.reportAdminPinIntrusion(
                                applicationContext,
                                wrongPinAttempts,
                                blockedAppName.ifBlank { blockMode }
                            )
                        }
                    }
                }
            }
            pinRow.addView(
                confirmBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
            card.addView(
                pinRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            pinRow = LinearLayout(this).apply { visibility = View.GONE }
            pinInput = EditText(this)
            pinErrorView = TextView(this)
        }

        root.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return root
    }

    private fun goHome() {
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

    private fun formatRemainingTime(ms: Long): String {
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

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_PACKAGE = "extra_pkg"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_UNTIL_MS = "extra_until_ms"

        const val MODE_APP_LOCK = "app_lock"
        const val MODE_QUOTA = "quota"
        const val MODE_PAUSE = "pause"
        const val MODE_CURFEW = "curfew"
        const val MODE_SCHOOL = "school"
        const val MODE_BYPASS = "bypass"
        const val MODE_LOST = "lost"
        const val MODE_MANDATORY_MSG = "mandatory_msg"
        const val MODE_CATEGORY = "category"
        const val MODE_DAILY_CAP = "daily_cap"
        const val MODE_REELS = "reels"
        const val MODE_GEO_SEALED = "geo_sealed"
        const val MODE_DETOX = "detox"
        const val MODE_SESSION = "session"
        const val MODE_OPENS = "opens"
        const val MODE_QUARANTINE = "quarantine"
        const val MODE_MORNING_STEPS = "morning_steps"
        const val MODE_BED_NIGHT = "bed_night"
        const val MODE_SCHEDULE = "schedule"
        const val MODE_SEDENTARY = "sedentary"
        const val MODE_SCROLL_QUOTA = "scroll_quota"
        const val MODE_DRIP_FEED = "drip_feed"
        const val MODE_PICKUP_COOLDOWN = "pickup_cooldown"
    }
}
