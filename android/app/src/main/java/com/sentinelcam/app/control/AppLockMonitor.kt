package com.sentinelcam.app.control

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.sentinelcam.app.coach.CoachEventEngine
import com.sentinelcam.app.coach.CoachStore
import com.sentinelcam.app.coach.CoachTelemetryAnalyzer
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.storage.PortalPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * #20 Ultra-Low-Power 100% Event-Driven Enforcement Engine (v27):
 * - Zero aggressive polling when Accessibility is active: evaluates instantly on `onWindowChanged()`
 *   and schedules ONE exact quota deadline timer for the foreground app's remaining time!
 * - #59 Multi-Window / Split-Screen / Floating Pop-up inspection across ALL visible `windows`.
 * - #31 Syncs Read-Only Screen Freeze overlay.
 * - #46 Enforces Reels / Shorts / TikTok vertical swipe cooldown pauses.
 * - #58 Respects Surgical Settings PIN Mode (when enabled with Accessibility, lets Wi-Fi/Sound pass
 *   while Accessibility immediately blocks SentinelCam/Admin/A11y/Reset/Date-Time pages).
 * - Kidslox Parent Free Mode (`parentFreeModeUntilMs > now`): temporarily suspends locks cleanly!
 * - 0% CPU when screen is OFF or when no rules are configured.
 */
class AppLockMonitor(
    context: Context,
    private val prefs: PortalPreferences
) {
    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val handler = Handler(Looper.getMainLooper())
    private val scStore = SelfControlStore(appContext)
    private val coachStore = CoachStore(appContext)

    @Volatile
    private var started = false

    @Volatile
    private var screenInteractive = true

    private var lastShieldLaunchMs = 0L
    private var lastFrictionLaunchMs = 0L
    private var receiverRegistered = false
    private var cachedUsageSec: Map<String, Long> = emptyMap()
    private var lastUsageRefreshMs = 0L
    private var lastUsageDayKey = ""
    private var lastObservedFgPkg: String? = null
    private var activeSessionPkg: String? = null
    private var activeSessionStartMs: Long = 0L
    private val lastBypassLogByPkg = HashMap<String, Long>()
    private val lastAttemptLogByPkg = HashMap<String, Long>()
    private var a11yListenerRegistered = false

    private val quotaDeadlineRunnable = Runnable {
        if (!started || !screenInteractive) return@Runnable
        lastUsageRefreshMs = 0L
        evaluateNow()
    }

    private val a11yWindowListener = object : SentinelAccessibilityService.WindowEventListener {
        override fun onWindowChanged(packageName: String) {
            CoachTelemetryAnalyzer.notifyForegroundPackage(packageName)
            if (coachStore.coachEnabled) {
                CoachEventEngine.onLiveForegroundAppChanged(appContext, packageName)
            }
            if (!started || !screenInteractive) return
            handler.removeCallbacks(quotaDeadlineRunnable)
            if (packageName != lastObservedFgPkg || prefs.multiWindowGuardEnabled) {
                handler.removeCallbacks(pollRunnable)
                handler.post(pollRunnable)
            }
        }

        override fun onScrollDeltaPx(deltaYPx: Int) {}
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    lastObservedFgPkg = null
                    activeSessionPkg = null
                    activeSessionStartMs = 0L
                    AccessibilityPinShieldOverlay.hide()
                    ScreenTimeHelper.notifyScreenOff()
                    com.sentinelcam.app.coach.CoachDripFeedEngine.notifyLeftDistraction(System.currentTimeMillis(), coachStore)
                    handler.removeCallbacks(pollRunnable)
                    handler.removeCallbacks(quotaDeadlineRunnable)
                }

                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    refreshSchedule()
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            evaluateNow()
        }
    }

    private fun evaluateNow() {
        if (!started || !screenInteractive) return

        val now = System.currentTimeMillis()
        // #31 Read-Only Screen Freeze overlay sync
        ReadOnlyScreenOverlay.syncWithUntilMs(appContext, prefs.readOnlyUntilMs)

        val lostEnabled = prefs.lostModeEnabled
        val mandatoryPending = prefs.isMandatoryMessagePending()
        val effectiveFreeUntil = prefs.getEffectiveFreeModeUntilMs(now)
        val parentFreeActive = effectiveFreeUntil > now && !lostEnabled && !mandatoryPending && !scStore.selfControlEnabled
        if (parentFreeActive) {
            handler.removeCallbacks(quotaDeadlineRunnable)
            val delay = (effectiveFreeUntil - now).coerceIn(1_000L, 30_000L)
            handler.postDelayed(pollRunnable, delay)
            return
        }
        if (prefs.parentFreeModeUntilMs > 0L && effectiveFreeUntil <= now) {
            prefs.clearTimedFreeMode()
        }

        val pausedUntil = prefs.screenPausedUntilMs.takeIf { it > now } ?: 0L
        val curfewConfigured = prefs.curfewEnabled
        val curfewActive = prefs.isCurfewActiveNow(now)
        val kidsloxSchedules = prefs.getKidsloxSchedules()
        val hasEnabledSchedules = kidsloxSchedules.any { it.enabled }
        val activeKidsloxSchedule = prefs.getActiveKidsloxScheduleNow(now)
        val schoolUntil = prefs.schoolModeUntilMs.takeIf { it > now } ?: 0L
        val reelsCooldownUntil = prefs.reelsCooldownUntilMs.takeIf { it > now } ?: 0L
        val globalCapMin = prefs.globalDailyLimitMinutes
        val blockedCats = prefs.getBlockedAppCategories()
        val rules = prefs.getActiveAppLockRules(now)
        val quotas = prefs.getAppQuotas()
        val groupQuotas = prefs.getAppGroupQuotas()
        val a11yActive = SentinelAccessibilityService.isActiveNow()

        // v28 Self-Control Geo-Vault rules
        val scOn = scStore.selfControlEnabled
        val scSealedLock = scStore.isSettingsProtectedNow(now)
        val scDetoxUntil = if (scOn) scStore.nuclearDetoxUntilMs.takeIf { it > now } ?: 0L else 0L
        val scBedtimeActive = scOn && scStore.isBedtimeActiveNow(now)
        val scBedDetectorUntil = if (scOn) scStore.bedDetectorLockUntilMs.takeIf { it > now } ?: 0L else 0L
        val scMorningPending = scOn && scStore.isMorningChallengePending(now)
        val scActiveSchedule = if (scOn) scStore.getActiveScheduleNow(now) else null
        val scActiveFocusGeo = if (scOn) scStore.getActiveFocusGeofenceMode(now) else null
        val scBlockedPkgs = if (scOn) scStore.getBlockedAppPackages() else emptySet()
        val scQuarantined = if (scOn) scStore.getQuarantinedPackages() else emptySet()
        val scSessionQuotas = if (scOn) scStore.getSessionQuotas() else emptyList()
        val scMaxOpens = if (scOn) scStore.getMaxDailyOpens() else emptyMap()
        val scFrictionPkgs = if (scOn) scStore.getFrictionPackages() else emptySet()
        val scHasAnyWork = scOn && (
            scSealedLock || scDetoxUntil > 0L || scBedtimeActive || scBedDetectorUntil > 0L ||
                scMorningPending || scActiveSchedule != null || scActiveFocusGeo != null ||
                scBlockedPkgs.isNotEmpty() || scQuarantined.isNotEmpty() || scSessionQuotas.isNotEmpty() ||
                scMaxOpens.isNotEmpty() || scFrictionPkgs.isNotEmpty() || scStore.bedtimeEnabled ||
                scStore.getWeeklySchedules().isNotEmpty()
            )

        val v43HasWork = coachStore.coachEnabled

        if (!lostEnabled && !mandatoryPending &&
            pausedUntil == 0L && !curfewConfigured && !hasEnabledSchedules &&
            schoolUntil == 0L && reelsCooldownUntil == 0L && globalCapMin == 0 && blockedCats.isEmpty() &&
            rules.isEmpty() && quotas.isEmpty() && groupQuotas.isEmpty() && !scHasAnyWork && !v43HasWork
        ) {
            return // 0% CPU idle
        }

        // #59: Build the full candidate set of visible packages (Split-Screen / Floating Windows / Foreground)
        // Prioritize instant 0ms Accessibility window detection before slower UsageStats fallback!
        val candidates = LinkedHashSet<String>()
        val a11yPkg = if (a11yActive) SentinelAccessibilityService.lastWindowPackage else null
        if (!a11yPkg.isNullOrEmpty()) {
            candidates.add(a11yPkg)
        }
        if (a11yActive && prefs.multiWindowGuardEnabled) {
            candidates.addAll(SentinelAccessibilityService.lastVisiblePackages)
        }
        val usageFg = if (ScreenTimeHelper.hasUsageAccess(appContext)) {
            ScreenTimeHelper.detectCurrentForegroundPackage(appContext)
        } else {
            null
        }
        if (!usageFg.isNullOrEmpty()) {
            candidates.add(usageFg)
        }
        val detectedFg = a11yPkg?.takeIf { it.isNotEmpty() } ?: usageFg

        // #14 Persistent Audio Volume Cap enforcement at 0ms on foreground app switch
        if (coachStore.coachEnabled && coachStore.volumeCapEnabled) {
            com.sentinelcam.app.coach.CoachAudioControlHelper.enforceVolumeCapIfApplicable(
                appContext,
                coachStore,
                detectedFg.orEmpty()
            )
        }
        if (coachStore.coachEnabled && coachStore.dripFeedEnabled &&
            (detectedFg.isNullOrEmpty() || !coachStore.isDistractionPackage(detectedFg))
        ) {
            com.sentinelcam.app.coach.CoachDripFeedEngine.notifyLeftDistraction(now, coachStore)
        }

        if (lostEnabled) {
            val isCallApp = candidates.any {
                it.contains("dialer", true) || it.contains("telecom", true) || it.contains("incallui", true)
            }
            val onlySelf = candidates.isNotEmpty() && candidates.all { it == appContext.packageName }
            if (!onlySelf && !isCallApp) {
                launchShield(
                    mode = AppBlockActivity.MODE_LOST,
                    pkg = detectedFg.orEmpty(),
                    appName = "Téléphone perdu",
                    untilMs = now + 86_400_000L
                )
            }
            handler.postDelayed(pollRunnable, if (a11yActive) 8_000L else POLL_INTERVAL_MS)
            return
        }

        if (mandatoryPending) {
            val onlySelf = candidates.isNotEmpty() && candidates.all { it == appContext.packageName }
            if (!onlySelf) {
                launchShield(
                    mode = AppBlockActivity.MODE_MANDATORY_MSG,
                    pkg = detectedFg.orEmpty(),
                    appName = "Message de l’administrateur",
                    untilMs = now + 3_600_000L
                )
            }
            handler.postDelayed(pollRunnable, if (a11yActive) 6_000L else POLL_INTERVAL_MS)
            return
        }

        var nextQuotaDeadlineMs: Long? = null

        for (fgPkg in candidates) {
            // v34: NEVER globally block Android Settings or Play Store!
            // Surgical Accessibility guards ONLY AdminHub settings & the Device Admin ("Administrateur") tab!
            if (ScreenTimeHelper.isProtectedSystemPackage(appContext, fgPkg)) continue
            if (ScreenTimeHelper.isSettingsOrStorePackage(fgPkg)) continue

            // Nuclear Detox Mode overrides ALL passes (even paid passes) for non-essential apps!
            if (coachStore.coachEnabled) {
                val coachDetoxUntil = scStore.nuclearDetoxUntilMs
                if (coachDetoxUntil > now && !scStore.getNuclearWhitelistPackages().contains(fgPkg)) {
                    val fgNameDetox = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)
                    launchShield(AppBlockActivity.MODE_DETOX, fgPkg, fgNameDetox, coachDetoxUntil)
                    break
                }
            }

            // v37/v47: Honor active paid/AI-unlocked Coach Passes at 0 ms (bypasses ALL locks, categories, drip-feed, cooldowns & friction!)
            if (coachStore.hasActivePassFor(fgPkg, now)) continue

            // Check explicit App Lock & Blocked Categories BEFORE Drip-Feed so locked apps show the exact right shield!
            val directLockHit = rules.firstOrNull { it.packageName == fgPkg }
            if (directLockHit != null) {
                launchShield(
                    mode = AppBlockActivity.MODE_APP_LOCK,
                    pkg = directLockHit.packageName,
                    appName = directLockHit.appName,
                    untilMs = directLockHit.blockedUntilMs
                )
                break
            }
            if (blockedCats.isNotEmpty()) {
                val directCat = ScreenTimeHelper.getAppCategoryForPackage(appContext, fgPkg)
                if (directCat != null && blockedCats.contains(directCat)) {
                    launchShield(
                        mode = AppBlockActivity.MODE_CATEGORY,
                        pkg = fgPkg,
                        appName = "${ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)} (${ScreenTimeHelper.getCategoryLabelFr(directCat)})",
                        untilMs = endOfTodayMs(now)
                    )
                    break
                }
            }

            // === v50 UNIFIED AUTONOMOUS COACH PER-APP RESTRICTIONS (ALL WORKING AT 0 MS!) ===
            if (coachStore.coachEnabled) {
                val fgNameV50 = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)
                val isDistractionV50 = coachStore.isDistractionPackage(fgPkg)
                val profile = coachStore.db.getAppProfile(fgPkg)

                // A. Temporary App Disable or Quarantine decided by the AI (0 ms native overlay with custom reason!)
                if (profile != null) {
                    if (profile.controlTier == com.sentinelcam.app.coach.CoachAppLearningEngine.TIER_QUARANTINE) {
                        launchShield(
                            mode = AppBlockActivity.MODE_QUARANTINE,
                            pkg = fgPkg,
                            appName = fgNameV50,
                            untilMs = if (profile.disabledUntilMs > now) profile.disabledUntilMs else now + 12L * 3600_000L,
                            customReason = profile.disabledReason,
                            speakerName = profile.disabledBy
                        )
                        break
                    }
                    if (profile.disabledUntilMs > now) {
                        launchShield(
                            mode = AppBlockActivity.MODE_APP_LOCK,
                            pkg = fgPkg,
                            appName = fgNameV50,
                            untilMs = profile.disabledUntilMs,
                            customReason = profile.disabledReason,
                            speakerName = profile.disabledBy
                        )
                        break
                    }
                }

                // A2. V51 Browser App-Mirror Anti-Bypass (e.g. opening youtube.com/tiktok.com in Chrome while app is disabled!)
                if (com.sentinelcam.app.coach.CoachScreenContextSniffer.isBrowserPackage(fgPkg)) {
                    val liveCtx = com.sentinelcam.app.coach.CoachScreenContextSniffer.captureNow(appContext, now)
                    val mirroredPkg = liveCtx?.mirroredAppPkg
                    if (!mirroredPkg.isNullOrBlank() && !coachStore.hasActivePassFor(mirroredPkg, now)) {
                        val mirroredProf = coachStore.db.getAppProfile(mirroredPkg)
                        val mirroredUntil = when {
                            mirroredProf != null && mirroredProf.disabledUntilMs > now -> mirroredProf.disabledUntilMs
                            mirroredProf != null && mirroredProf.sessionCooldownUntilMs > now -> mirroredProf.sessionCooldownUntilMs
                            coachStore.getScrollCooldownUntilMs(mirroredPkg, now) > now -> coachStore.getScrollCooldownUntilMs(mirroredPkg, now)
                            else -> 0L
                        }
                        if (mirroredUntil > now) {
                            val mirroredName = mirroredProf?.appName ?: ScreenTimeHelper.resolveAppName(appContext.packageManager, mirroredPkg)
                            launchShield(
                                mode = AppBlockActivity.MODE_APP_LOCK,
                                pkg = mirroredPkg,
                                appName = "$mirroredName (via $fgNameV50)",
                                untilMs = mirroredUntil,
                                customReason = "Tu pensais contourner la coupure de $mirroredName en passant par $fgNameV50 ? Raté, je bloque aussi la version Web.",
                                speakerName = mirroredProf?.disabledBy.orEmpty()
                            )
                            break
                        }
                    }
                }

                // B. Newly installed app quarantine (works even when legacy scOn == false!)
                if (scStore.getQuarantinedPackages().contains(fgPkg)) {
                    launchShield(
                        mode = AppBlockActivity.MODE_QUARANTINE,
                        pkg = fgPkg,
                        appName = fgNameV50,
                        untilMs = now + 3_600_000L
                    )
                    break
                }

                // C. #3 Anti-Sedentary Guard ("Bouge pour débloquer")
                if (coachStore.sedentaryLockActive && isDistractionV50) {
                    launchShield(AppBlockActivity.MODE_SEDENTARY, fgPkg, fgNameV50, now + 3_600_000L)
                    break
                }

                // D. #18 Hourly / Daily Pickup Quota Automatic Cooldown
                val pickupCool = coachStore.pickupCooldownUntilMs
                if (pickupCool > now && isDistractionV50) {
                    launchShield(AppBlockActivity.MODE_PICKUP_COOLDOWN, fgPkg, fgNameV50, pickupCool)
                    break
                }

                // E. #7 Universal Feed Scroll Quota Cooldown
                val scrollCool = coachStore.getScrollCooldownUntilMs(fgPkg, now)
                if (scrollCool > now) {
                    launchShield(AppBlockActivity.MODE_SCROLL_QUOTA, fgPkg, fgNameV50, scrollCool)
                    break
                }

                // === V52 HUMAN GOVERNOR: warn -> grace -> joker -> explained cut (never an instant robotic wall) ===
                val gov = com.sentinelcam.app.coach.CoachRestrictionGovernor
                val isUtilityApp = gov.isLifeUtility(fgPkg)
                val govClimate = gov.climate(coachStore, now)

                // F. Per-App Max Daily Opens
                if (!isUtilityApp && profile != null && profile.maxDailyOpens > 0 && profile.opensToday > profile.maxDailyOpens) {
                    val v = gov.decideAtLimit(appContext, coachStore, fgPkg, fgNameV50, "opens", endOfTodayMs(now), now)
                    if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.CUT) {
                        launchShield(
                            mode = AppBlockActivity.MODE_OPENS,
                            pkg = fgPkg,
                            appName = fgNameV50,
                            untilMs = endOfTodayMs(now),
                            customReason = v.line
                        )
                        break
                    } else if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.WARN) {
                        if (v.announce) gov.showSoftWarning(appContext, coachStore, fgPkg, fgNameV50, v.line)
                        nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, v.reEvalMs.coerceAtLeast(3_000L))
                    } else if (v.extraMin > 0) {
                        coachStore.db.upsertAppProfile(profile.copy(maxDailyOpens = profile.maxDailyOpens + 1, updatedAt = now))
                        com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.show(appContext, v.line, 7_500L)
                    }
                }

                // G. Per-App Max Session Duration (heads-up 60 s before, grace, joker, then a real pause)
                if (!isUtilityApp && profile != null && profile.maxSessionMin > 0) {
                    if (profile.sessionCooldownUntilMs > now) {
                        launchShield(
                            mode = AppBlockActivity.MODE_SESSION,
                            pkg = fgPkg,
                            appName = fgNameV50,
                            untilMs = profile.sessionCooldownUntilMs,
                            customReason = "Tu as eu ta session de ${profile.maxSessionMin} min sur $fgNameV50 : on fait une pause, tu reprendras après."
                        )
                        break
                    }
                    if (activeSessionPkg != fgPkg) {
                        activeSessionPkg = fgPkg
                        activeSessionStartMs = now
                    }
                    val elapsedMs = now - activeSessionStartMs
                    val maxMs = profile.maxSessionMin * 60_000L
                    if (elapsedMs >= maxMs) {
                        val coolMin = (6 + (100 - govClimate.leniency) / 8).coerceIn(6, 17)
                        val coolUntil = now + coolMin * 60_000L
                        val v = gov.decideAtLimit(appContext, coachStore, fgPkg, fgNameV50, "session", coolUntil, now)
                        if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.CUT) {
                            coachStore.db.upsertAppProfile(profile.copy(sessionCooldownUntilMs = coolUntil, updatedAt = now))
                            activeSessionPkg = null
                            activeSessionStartMs = 0L
                            launchShield(
                                mode = AppBlockActivity.MODE_SESSION,
                                pkg = fgPkg,
                                appName = fgNameV50,
                                untilMs = coolUntil,
                                customReason = v.line
                            )
                            break
                        } else if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.WARN) {
                            if (v.announce) gov.showSoftWarning(appContext, coachStore, fgPkg, fgNameV50, v.line)
                            nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, v.reEvalMs.coerceAtLeast(3_000L))
                        } else if (v.extraMin > 0) {
                            activeSessionStartMs += v.extraMin * 60_000L
                            com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.show(appContext, v.line, 7_500L)
                        }
                    } else {
                        val remMs = maxMs - elapsedMs
                        if (remMs <= 60_000L &&
                            gov.markWarnedOnce("$fgPkg|sess_headsup", 6 * 60_000L, now)
                        ) {
                            gov.showSoftWarning(
                                appContext, coachStore, fgPkg, fgNameV50,
                                "Il te reste environ une minute sur $fgNameV50. Conclus tranquillement, je ne te coupe pas en plein milieu."
                            )
                        }
                        val nextCheck = if (remMs > 65_000L) remMs - 60_000L else remMs
                        nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, nextCheck.coerceIn(3_000L, 600_000L))
                    }
                }

                // H. #12 Drip-Feed ("compte-gouttes") — only for apps the AI deliberately put on that tier
                val shouldDrip = coachStore.dripFeedEnabled && !isUtilityApp && (
                    profile?.controlTier == com.sentinelcam.app.coach.CoachAppLearningEngine.TIER_DRIP_FEED ||
                        profile?.controlTier == com.sentinelcam.app.coach.CoachAppLearningEngine.TIER_QUOTA
                    )
                if (shouldDrip) {
                    val drip = com.sentinelcam.app.coach.CoachDripFeedEngine.evaluateForegroundDistraction(
                        appContext,
                        coachStore,
                        fgPkg,
                        now
                    )
                    if (drip.blocked) {
                        val v = gov.decideAtLimit(appContext, coachStore, fgPkg, fgNameV50, "drip", drip.nextWindowAtMs, now)
                        if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.CUT) {
                            launchShield(
                                mode = AppBlockActivity.MODE_DRIP_FEED,
                                pkg = fgPkg,
                                appName = fgNameV50,
                                untilMs = drip.nextWindowAtMs,
                                customReason = v.line
                            )
                            break
                        } else if (v.act == com.sentinelcam.app.coach.CoachRestrictionGovernor.Act.WARN) {
                            if (v.announce) gov.showSoftWarning(appContext, coachStore, fgPkg, fgNameV50, v.line)
                            nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, v.reEvalMs.coerceAtLeast(3_000L))
                        } else if (v.extraMin > 0) {
                            coachStore.dripUsedSecInWindow = (coachStore.dripUsedSecInWindow - v.extraMin * 60).coerceAtLeast(0)
                            com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.show(appContext, v.line, 7_500L)
                        }
                    } else {
                        if (drip.remainingMs <= 60_000L &&
                            gov.markWarnedOnce("$fgPkg|drip_headsup", 8 * 60_000L, now)
                        ) {
                            gov.showSoftWarning(
                                appContext, coachStore, fgPkg, fgNameV50,
                                "Dernière minute de ta dose de $fgNameV50 pour cette fenêtre. Termine ce que tu fais."
                            )
                        }
                        val nextCheck = if (drip.remainingMs > 65_000L) drip.remainingMs - 60_000L else drip.remainingMs
                        nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, nextCheck.coerceAtLeast(3_000L))
                    }
                }
            }

            // === v28 SELF-CONTROL GEO-VAULT ENFORCEMENT ===
            if (scOn) {
                val essentials = scStore.getNuclearWhitelistPackages()
                val fgLabel = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)

                // A. Bypass Apps Blocker (3rd-party VPNs, Fake GPS, App Cloners/Vaults)
                if (scStore.blockBypassApps && scSealedLock && SelfControlStore.KNOWN_BYPASS_PACKAGES.contains(fgPkg.lowercase(Locale.US))) {
                    recordSelfControlAttemptOnce(fgPkg, "bypass_app")
                    launchShield(AppBlockActivity.MODE_GEO_SEALED, fgPkg, "$fgLabel (Outil de contournement)", now + 3_600_000L)
                    break
                }

                // B. Auto-Quarantined Newly Installed Apps
                if (scQuarantined.contains(fgPkg)) {
                    recordSelfControlAttemptOnce(fgPkg, "quarantine")
                    launchShield(AppBlockActivity.MODE_QUARANTINE, fgPkg, fgLabel, now + 3_600_000L)
                    break
                }

                // C. Nuclear Detox Mode (blocks all non-essential apps!)
                if (scDetoxUntil > now && !essentials.contains(fgPkg)) {
                    recordSelfControlAttemptOnce(fgPkg, "detox")
                    launchShield(AppBlockActivity.MODE_DETOX, fgPkg, fgLabel, scDetoxUntil)
                    break
                }

                // D. Bedtime / Under-Blanket Night Lock
                if ((scBedtimeActive || scBedDetectorUntil > now) && !essentials.contains(fgPkg)) {
                    val endMs = if (scBedDetectorUntil > now) scBedDetectorUntil else scStore.getBedtimeEndTimestampMs(now)
                    recordSelfControlAttemptOnce(fgPkg, if (scBedDetectorUntil > now) "bed_detector" else "bedtime")
                    launchShield(AppBlockActivity.MODE_BED_NIGHT, fgPkg, fgLabel, endMs)
                    break
                }

                // E. Morning Anti-Bed Step Challenge
                if (scMorningPending && (SelfControlStore.DEFAULT_SOCIAL_PACKAGES.contains(fgPkg) || scBlockedPkgs.contains(fgPkg))) {
                    recordSelfControlAttemptOnce(fgPkg, "morning_steps")
                    launchShield(AppBlockActivity.MODE_MORNING_STEPS, fgPkg, fgLabel, now + 3_600_000L)
                    break
                }

                // F. Reverse Auto-Focus Geofences (Work / Library / Night Home)
                if (scActiveFocusGeo != null && !essentials.contains(fgPkg) &&
                    (SelfControlStore.DEFAULT_SOCIAL_PACKAGES.contains(fgPkg) || scBlockedPkgs.contains(fgPkg))
                ) {
                    recordSelfControlAttemptOnce(fgPkg, "focus_geofence")
                    launchShield(AppBlockActivity.MODE_SCHEDULE, fgPkg, "Zone Focus : ${scActiveFocusGeo.name}", now + 1_800_000L)
                    break
                }

                // G. Weekly Multi-Slot Schedules
                if (scActiveSchedule != null && !essentials.contains(fgPkg)) {
                    val hitSch = when (scActiveSchedule.mode) {
                        "focus", "sleep" -> true
                        else -> scActiveSchedule.blockedPackages.contains(fgPkg) || SelfControlStore.DEFAULT_SOCIAL_PACKAGES.contains(fgPkg)
                    }
                    if (hitSch) {
                        recordSelfControlAttemptOnce(fgPkg, "schedule")
                        launchShield(AppBlockActivity.MODE_SCHEDULE, fgPkg, "Créneau : ${scActiveSchedule.name}", now + 1_800_000L)
                        break
                    }
                }

                // H. Permanent Self-Control Blocked Apps
                if (scBlockedPkgs.contains(fgPkg)) {
                    recordSelfControlAttemptOnce(fgPkg, "blocked_app")
                    launchShield(AppBlockActivity.MODE_GEO_SEALED, fgPkg, fgLabel, now + 3_600_000L)
                    break
                }

                // I. Max Daily Opens Quota
                val maxOpens = scMaxOpens[fgPkg]
                if (maxOpens != null && maxOpens > 0) {
                    val switchedIntoApp = fgPkg != lastObservedFgPkg
                    val opensCount = if (switchedIntoApp) scStore.incrementDailyOpen(fgPkg) else scStore.getDailyOpensToday(fgPkg)
                    if (opensCount > maxOpens) {
                        recordSelfControlAttemptOnce(fgPkg, "max_opens")
                        launchShield(AppBlockActivity.MODE_OPENS, fgPkg, "$fgLabel ($maxOpens ouvertures max)", endOfTodayMs(now))
                        break
                    }
                }

                // J. Per-Session Max Duration + Mandatory Cooldown
                val sq = scSessionQuotas.firstOrNull { it.packageName == fgPkg }
                if (sq != null) {
                    val coolUntil = scStore.getSessionCooldownUntilMs(fgPkg)
                    if (coolUntil > now) {
                        recordSelfControlAttemptOnce(fgPkg, "session_cooldown")
                        launchShield(AppBlockActivity.MODE_SESSION, fgPkg, sq.appName, coolUntil)
                        break
                    }
                    if (activeSessionPkg != fgPkg) {
                        activeSessionPkg = fgPkg
                        activeSessionStartMs = now
                    }
                    val elapsedMs = now - activeSessionStartMs
                    val maxMs = sq.maxSessionMin * 60_000L
                    if (elapsedMs >= maxMs) {
                        val until = now + sq.cooldownMin * 60_000L
                        scStore.setSessionCooldownUntilMs(fgPkg, until)
                        activeSessionPkg = null
                        activeSessionStartMs = 0L
                        recordSelfControlAttemptOnce(fgPkg, "session_limit")
                        launchShield(AppBlockActivity.MODE_SESSION, fgPkg, sq.appName, until)
                        break
                    } else {
                        val remMs = (maxMs - elapsedMs).coerceIn(3_000L, 600_000L)
                        nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, remMs)
                    }
                }
            }

            // 2. Global Pause (Kidslox Locked Mode)
            if (pausedUntil > now) {
                launchShield(
                    mode = AppBlockActivity.MODE_PAUSE,
                    pkg = fgPkg,
                    appName = "Appareil",
                    untilMs = pausedUntil
                )
                break
            }

            // 3. Kidslox Scheduled Time Blocks (Bedtime / School / Homework / Custom)
            if (activeKidsloxSchedule != null) {
                launchShield(
                    mode = AppBlockActivity.MODE_SCHEDULE,
                    pkg = fgPkg,
                    appName = activeKidsloxSchedule.name,
                    untilMs = prefs.getKidsloxScheduleEndTimestampMs(activeKidsloxSchedule, now)
                )
                break
            }

            // 3b. Legacy Scheduled Night Curfew
            if (curfewActive) {
                launchShield(
                    mode = AppBlockActivity.MODE_CURFEW,
                    pkg = fgPkg,
                    appName = "Mode Nuit",
                    untilMs = prefs.getCurfewEndTimestampMs(now)
                )
                break
            }

            // 4. School / Homework Whitelist Mode
            if (schoolUntil > now && !prefs.getSchoolAllowedPackages().contains(fgPkg)) {
                val name = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)
                launchShield(
                    mode = AppBlockActivity.MODE_SCHOOL,
                    pkg = fgPkg,
                    appName = name,
                    untilMs = schoolUntil
                )
                break
            }

            // 5. #46 Reels / Shorts Cooldown Pause
            if (reelsCooldownUntil > now && SentinelAccessibilityService.SHORT_VIDEO_PACKAGES.contains(fgPkg.lowercase(Locale.US))) {
                launchShield(
                    mode = AppBlockActivity.MODE_REELS,
                    pkg = fgPkg,
                    appName = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg),
                    untilMs = reelsCooldownUntil
                )
                break
            }

            // 5b. v29 1-Click App Category Blocker (Social / Games / Video / Browsers / Shopping)
            if (blockedCats.isNotEmpty()) {
                val cat = ScreenTimeHelper.getAppCategoryForPackage(appContext, fgPkg)
                if (cat != null && blockedCats.contains(cat)) {
                    launchShield(
                        mode = AppBlockActivity.MODE_CATEGORY,
                        pkg = fgPkg,
                        appName = "${ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)} (${ScreenTimeHelper.getCategoryLabelFr(cat)})",
                        untilMs = endOfTodayMs(now)
                    )
                    break
                }
            }

            // 5c. v29 Global Daily Screen Time Cap across all non-essential apps
            if (globalCapMin > 0) {
                val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
                if (todayKey != lastUsageDayKey || fgPkg != lastObservedFgPkg || (now - lastUsageRefreshMs) > 30_000L) {
                    cachedUsageSec = ScreenTimeHelper.computeTodayUsageSecByPackage(appContext)
                    lastUsageRefreshMs = now
                    lastUsageDayKey = todayKey
                }
                var totalTodaySec = 0L
                for ((p, sec) in cachedUsageSec) {
                    if (!ScreenTimeHelper.isProtectedSystemPackage(appContext, p)) {
                        totalTodaySec += sec
                    }
                }
                val effectiveCapSec = ((globalCapMin + prefs.getGlobalDailyBonusMinutes()).coerceAtLeast(5)) * 60L
                val remSec = effectiveCapSec - totalTodaySec
                if (remSec <= 0L) {
                    launchShield(
                        mode = AppBlockActivity.MODE_DAILY_CAP,
                        pkg = "__global__",
                        appName = "Plafond quotidien (${globalCapMin} min)",
                        untilMs = endOfTodayMs(now)
                    )
                    break
                } else {
                    val remMs = (remSec * 1_000L).coerceIn(5_000L, 600_000L)
                    nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, remMs)
                }
            }

            // 6. Timed Per-App Lock
            val hit = rules.firstOrNull { it.packageName == fgPkg }
            if (hit != null) {
                launchShield(
                    mode = AppBlockActivity.MODE_APP_LOCK,
                    pkg = hit.packageName,
                    appName = hit.appName,
                    untilMs = hit.blockedUntilMs
                )
                break
            }

            // 8. #20 Exact Event-Driven Daily Per-App & Group Quotas (Zero polling loop!)
            if (quotas.isNotEmpty() || groupQuotas.isNotEmpty()) {
                val q = quotas.firstOrNull { it.packageName == fgPkg }
                val gHit = groupQuotas.firstOrNull { it.packages.contains(fgPkg) }
                if (q != null || gHit != null) {
                    val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
                    val switchedApp = fgPkg != lastObservedFgPkg
                    if (todayKey != lastUsageDayKey || switchedApp || (now - lastUsageRefreshMs) > 30_000L) {
                        cachedUsageSec = ScreenTimeHelper.computeTodayUsageSecByPackage(appContext)
                        lastUsageRefreshMs = now
                        lastUsageDayKey = todayKey
                    }

                    var blocked = false
                    val earnedStepBonusMin = if (scOn) scStore.getEarnedBonusMinutesToday() else 0
                    if (q != null) {
                        val usedSec = cachedUsageSec[fgPkg] ?: 0L
                        val allowedSec = (q.dailyLimitMinutes + prefs.getDailyBonusMinutes(fgPkg) + earnedStepBonusMin) * 60L
                        val remSec = allowedSec - usedSec
                        if (remSec <= 0L) {
                            blocked = true
                            launchShield(
                                mode = AppBlockActivity.MODE_QUOTA,
                                pkg = q.packageName,
                                appName = q.appName,
                                untilMs = endOfTodayMs(now)
                            )
                        } else {
                            val remMs = (remSec * 1_000L).coerceIn(4_000L, 600_000L)
                            nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, remMs)
                        }
                    }

                    if (!blocked && gHit != null) {
                        var groupUsedSec = 0L
                        for (p in gHit.packages) groupUsedSec += cachedUsageSec[p] ?: 0L
                        val groupKey = "group:${gHit.id}"
                        val allowedSec = (gHit.dailyLimitMinutes + prefs.getDailyBonusMinutes(groupKey)) * 60L
                        val remSec = allowedSec - groupUsedSec
                        if (remSec <= 0L) {
                            blocked = true
                            launchShield(
                                mode = AppBlockActivity.MODE_QUOTA,
                                pkg = groupKey,
                                appName = "${gHit.name} (groupe)",
                                untilMs = endOfTodayMs(now)
                            )
                        } else {
                            val remMs = (remSec * 1_000L).coerceIn(4_000L, 600_000L)
                            nextQuotaDeadlineMs = minOf(nextQuotaDeadlineMs ?: Long.MAX_VALUE, remMs)
                        }
                    }
                    if (blocked) break
                }
            }

            // #17 Mindful Friction Gate (triggers on friction-tier or high-addiction apps, NOT on silent bait traps!)
            if (coachStore.coachEnabled && coachStore.frictionGateEnabled &&
                !CoachEventEngine.isAnyModalOverlayShowing() &&
                !com.sentinelcam.app.coach.CoachFrictionGateActivity.hasActiveGrace(fgPkg, now) &&
                (now - lastFrictionLaunchMs) > 2_500L
            ) {
                val fProf = coachStore.db.getAppProfile(fgPkg)
                val wantsFriction = fProf?.controlTier == com.sentinelcam.app.coach.CoachAppLearningEngine.TIER_FRICTION ||
                    (fProf != null && fProf.addictionScore >= 50 && fProf.controlTier != com.sentinelcam.app.coach.CoachAppLearningEngine.TIER_OBSERVATION) ||
                    (fProf == null && coachStore.isDistractionPackage(fgPkg))
                if (wantsFriction) {
                    val liveCtx = com.sentinelcam.app.coach.CoachScreenContextSniffer.lastCapturedContext
                        ?.takeIf { it.packageName == fgPkg && (now - it.capturedAtMs) < 60_000L }
                    val plan = com.sentinelcam.app.coach.CoachRestrictionGovernor.frictionPlan(
                        coachStore, fgPkg, fProf, liveCtx, now
                    )
                    if (!plan.skip) {
                        lastFrictionLaunchMs = now
                        val label = ScreenTimeHelper.resolveAppName(appContext.packageManager, fgPkg)
                        com.sentinelcam.app.coach.CoachFrictionGateActivity.launch(
                            appContext,
                            fgPkg,
                            label,
                            plan.seconds
                        )
                        break
                    }
                }
            }
        }

        if (!detectedFg.isNullOrEmpty()) {
            if (detectedFg != activeSessionPkg && detectedFg != appContext.packageName) {
                activeSessionPkg = null
                activeSessionStartMs = 0L
            }
            lastObservedFgPkg = detectedFg
        }

        // #20 Schedule exact single quota deadline timer (cancels redundant UsageStats polling!)
        handler.removeCallbacks(quotaDeadlineRunnable)
        if (nextQuotaDeadlineMs != null) {
            handler.postDelayed(quotaDeadlineRunnable, nextQuotaDeadlineMs)
        }

        // Event-driven eco cadence: 18s safety net when Accessibility gives instant 0ms window triggers!
        val nextDelay = when {
            !lostEnabled && pausedUntil == 0L &&
                !curfewActive && activeKidsloxSchedule == null && schoolUntil == 0L && reelsCooldownUntil == 0L &&
                rules.isEmpty() && quotas.isEmpty() && groupQuotas.isEmpty() && (curfewConfigured || hasEnabledSchedules) -> 30_000L
            a11yActive -> 18_000L
            !lostEnabled && pausedUntil == 0L && !curfewActive && activeKidsloxSchedule == null && schoolUntil == 0L && rules.isEmpty() -> 3_500L
            else -> POLL_INTERVAL_MS
        }
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, nextDelay)
    }

    fun start() {
        if (started) {
            refreshSchedule()
            return
        }
        started = true
        screenInteractive = try {
            powerManager.isInteractive
        } catch (_: Throwable) {
            true
        }
        if (!receiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                appContext.registerReceiver(screenReceiver, filter)
                receiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        if (!a11yListenerRegistered) {
            SentinelAccessibilityService.addWindowListener(a11yWindowListener)
            a11yListenerRegistered = true
        }
        refreshSchedule()
    }

    fun refreshSchedule() {
        handler.removeCallbacks(pollRunnable)
        handler.removeCallbacks(quotaDeadlineRunnable)
        lastUsageRefreshMs = 0L
        ReadOnlyScreenOverlay.syncWithUntilMs(appContext, prefs.readOnlyUntilMs)
        if (!started || !screenInteractive) return
        val now = System.currentTimeMillis()
        val hasWork = prefs.lostModeEnabled ||
            prefs.isMandatoryMessagePending() ||
            prefs.blockSettingsAndStore ||
            prefs.surgicalSettingsPinEnabled ||
            prefs.screenPausedUntilMs > now ||
            prefs.curfewEnabled ||
            prefs.getKidsloxSchedules().any { it.enabled } ||
            prefs.schoolModeUntilMs > now ||
            prefs.reelsCooldownUntilMs > now ||
            prefs.globalDailyLimitMinutes > 0 ||
            prefs.getBlockedAppCategories().isNotEmpty() ||
            prefs.parentFreeModeUntilMs > now ||
            prefs.getActiveAppLockRules(now).isNotEmpty() ||
            prefs.getAppQuotas().isNotEmpty() ||
            prefs.getAppGroupQuotas().isNotEmpty() ||
            scStore.selfControlEnabled ||
            coachStore.coachEnabled
        if (hasWork) {
            handler.post(pollRunnable)
        }
    }

    fun destroy() {
        started = false
        handler.removeCallbacks(pollRunnable)
        handler.removeCallbacks(quotaDeadlineRunnable)
        ReadOnlyScreenOverlay.hide()
        AccessibilityPinShieldOverlay.hide()
        if (a11yListenerRegistered) {
            SentinelAccessibilityService.removeWindowListener(a11yWindowListener)
            a11yListenerRegistered = false
        }
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(screenReceiver)
            } catch (_: Throwable) {
            }
            receiverRegistered = false
        }
    }

    private fun logBlockedOnce(pkg: String, kind: String, title: String, detailPkg: String) {
        val now = System.currentTimeMillis()
        val last = lastBypassLogByPkg[pkg] ?: 0L
        if (now - last < 90_000L) return
        lastBypassLogByPkg[pkg] = now
        val appLabel = ScreenTimeHelper.resolveAppName(appContext.packageManager, detailPkg)
        prefs.appendSecurityEvent(kind, title, "Tentative d’ouverture de $appLabel bloquée.")
    }

    private fun recordSelfControlAttemptOnce(pkg: String, reason: String) {
        val now = System.currentTimeMillis()
        val key = "$pkg:$reason"
        val prev = lastAttemptLogByPkg[key] ?: 0L
        if (now - prev < 60_000L) return
        lastAttemptLogByPkg[key] = now
        scStore.recordReclaimedAction(pkg, reason, estimatedSavedMin = 8)
    }

    private fun launchShield(
        mode: String,
        pkg: String,
        appName: String,
        untilMs: Long,
        customReason: String = "",
        speakerName: String = ""
    ) {
        val now = System.currentTimeMillis()
        if (now - lastShieldLaunchMs < 1_000L) return
        lastShieldLaunchMs = now

        if (coachStore.coachEnabled && mode != AppBlockActivity.MODE_BYPASS && mode != AppBlockActivity.MODE_MANDATORY_MSG) {
            com.sentinelcam.app.coach.CoachAppLearningEngine.markAppCutOrLeft(pkg, appName, now)
            CoachEventEngine.onBlockedAppAttempt(appContext, pkg, appName, mode)
        }

        // V50: In Coach Mode, ALWAYS use our 0-ms OEM-proof `CoachAppBlockOverlay` (works on Xiaomi/Android 15
        // even when BAL kills background Activities, AND displays the AI's custom sarcastic reason + Negotiate button!)
        if (coachStore.coachEnabled &&
            mode != AppBlockActivity.MODE_BYPASS &&
            mode != AppBlockActivity.MODE_MANDATORY_MSG &&
            mode != AppBlockActivity.MODE_LOST
        ) {
            val shown = com.sentinelcam.app.coach.CoachAppBlockOverlay.show(
                context = appContext,
                mode = mode,
                pkg = pkg,
                appName = appName,
                untilMs = untilMs,
                customReason = customReason,
                speakerNameOverride = speakerName
            )
            if (shown) return
        }

        // Legacy / Kidslox Parent Mode / Settings Bypass PIN Shield
        val useOverlayPrimary = SentinelAccessibilityService.isActiveNow() &&
            mode != AppBlockActivity.MODE_LOST &&
            !mode.startsWith("geo_") &&
            mode != AppBlockActivity.MODE_MORNING_STEPS &&
            mode != AppBlockActivity.MODE_BED_NIGHT &&
            mode != AppBlockActivity.MODE_SESSION &&
            mode != AppBlockActivity.MODE_OPENS &&
            mode != AppBlockActivity.MODE_QUARANTINE

        if (useOverlayPrimary) {
            val shown = AccessibilityPinShieldOverlay.show(appContext, mode, pkg, appName, untilMs)
            if (shown) {
                if (mode != AppBlockActivity.MODE_MANDATORY_MSG) {
                    SentinelAccessibilityService.requestPressHome()
                }
                return
            }
        }

        try {
            val intent = Intent(appContext, AppBlockActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
                putExtra(AppBlockActivity.EXTRA_MODE, mode)
                putExtra(AppBlockActivity.EXTRA_PACKAGE, pkg)
                putExtra(AppBlockActivity.EXTRA_APP_NAME, appName)
                putExtra(AppBlockActivity.EXTRA_UNTIL_MS, untilMs)
            }
            appContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun endOfTodayMs(nowMs: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1_200L
    }
}
