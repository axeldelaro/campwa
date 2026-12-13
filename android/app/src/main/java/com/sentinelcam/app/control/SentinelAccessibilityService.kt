package com.sentinelcam.app.control

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.sentinelcam.app.receiver.KeepAliveReceiver
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * High-Power Hors-MDM Android Accessibility Protection Engine (v27):
 * - #11: Browser URL/search inspection, Incognito/Private tab auto-close & sensitive keyword alerts.
 * - #31: Syncs Read-Only Screen Freeze overlay (`TYPE_ACCESSIBILITY_OVERLAY`).
 * - #46: Reels / Shorts / TikTok vertical swipe session quota + automatic cooldown lock.
 * - #58: Surgical Settings PIN Shield (lets Wi-Fi/Bluetooth/Sound work; blocks SentinelCam/Admin/A11y/Reset/Date-Time).
 * - #59: Multi-Window / Split-Screen / Floating Pop-up inspection across ALL visible `windows`.
 * - #60: Quick Settings notification shade auto-dismiss when locked / curfew / school / lost.
 * - #66: Cross-Watchdog that instantly revives `CameraForegroundService` if killed.
 * - #68: Backdoor Guard (launcher App-Info long-press, PackageInstaller uninstall dialogs targeting SentinelCam).
 * - #21: Emits content-change signals so AI Vision only captures when the screen actually updates.
 */
class SentinelAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastContentInspectMs = 0L
    private var lastWatchdogReviveMs = 0L
    private var lastReelsScrollCountMs = 0L
    private var lastScrollFromIndex = -1
    private var lastScrollToIndex = -1
    private var lastShortVideoFingerprint = ""
    private var lastShortVideoPkg = ""
    private var lastFingerprintCheckMs = 0L
    private var lastQuickShadeDismissMs = 0L
    private var lastBypassShieldMs = 0L
    private var lastTamperEventLogMs = 0L
    private var lastIncognitoCloseMs = 0L
    private var lastWebKeywordAlertMs = 0L
    private var lastFeedKillMs = 0L
    private var lastVpnReviveMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        notifyConnectionChanged()
        reviveMainServiceIfNeeded()
        try {
            val prefs = PortalPreferences(applicationContext)
            if (prefs.parentManaged) {
                // v35: Immediately arm Settings & Device Admin protection at 0 ms the instant Accessibility turns ON!
                prefs.settingsUnlockUntilMs = 0L
                ReadOnlyScreenOverlay.syncWithUntilMs(applicationContext, prefs.readOnlyUntilMs)
            }
            val sc = SelfControlStore(applicationContext)
            if (sc.dnsVpnEnabled) {
                SentinelDnsVpnService.ensureRunningIfEnabled(applicationContext)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val now = System.currentTimeMillis()
        val pkg = event.packageName?.toString()?.trim().orEmpty()

        // #66 Cross-Watchdog: silently revive main service & DNS VPN if OEM killed them
        if (!CameraForegroundService.isRunning && now - lastWatchdogReviveMs > 8_000L) {
            lastWatchdogReviveMs = now
            reviveMainServiceIfNeeded()
        }
        if (!SentinelDnsVpnService.isVpnActive && now - lastVpnReviveMs > 12_000L) {
            lastVpnReviveMs = now
            try {
                val sc = SelfControlStore(applicationContext)
                if (sc.dnsVpnEnabled) {
                    SentinelDnsVpnService.ensureRunningIfEnabled(applicationContext)
                }
            } catch (_: Throwable) {
            }
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                val visiblePkgs = collectVisiblePackages()
                lastVisiblePackages = visiblePkgs
                inspectAllVisibleWindowsForTamper(now)
                val topPkg = visiblePkgs.firstOrNull().orEmpty()
                if (topPkg.isNotEmpty()) {
                    for (l in windowListeners) {
                        try { l.onWindowChanged(topPkg) } catch (_: Throwable) {}
                    }
                }
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNotEmpty()) {
                    val lower = pkg.lowercase(Locale.US)
                    val isIme = lower.contains("inputmethod") ||
                        lower.contains("gboard") ||
                        lower.contains("honeyboard") ||
                        lower.contains("swiftkey")

                    // #60 Quick Settings / Notification Shade guard during active locks!
                    if (lower == "com.android.systemui") {
                        checkQuickSettingsGuard(event, now)
                        return
                    }

                    if (!isIme) {
                        if (lastShortVideoPkg != lower) {
                            lastShortVideoPkg = lower
                            lastShortVideoFingerprint = ""
                            lastScrollFromIndex = -1
                            lastScrollToIndex = -1
                        }
                        lastWindowPackage = pkg
                        com.sentinelcam.app.coach.GirlfriendUsageEngine.onForegroundAppChanged(applicationContext, pkg, now)
                        ScreenTimeHelper.notifyAccessibilityWindowChanged(pkg)
                        val visiblePkgs = collectVisiblePackages()
                        lastVisiblePackages = visiblePkgs
                        for (l in windowListeners) {
                            try { l.onWindowChanged(pkg) } catch (_: Throwable) {}
                            try { l.onContentChanged() } catch (_: Throwable) {}
                        }
                        inspectActiveWindowForGuards(pkg, event, now)
                        inspectAllVisibleWindowsForTamper(now)
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (pkg.isNotEmpty() && pkg != applicationContext.packageName) {
                    val lower = pkg.lowercase(Locale.US)
                    if (isSettingsOrInstaller(lower) || isAppStorePkg(lower) || lower == "android") {
                        checkPreemptiveClickGuard(pkg, lower, event, now)
                    }
                }
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val activePkg = pkg.ifEmpty { lastWindowPackage.orEmpty() }
                val activeLower = activePkg.lowercase(Locale.US)
                val isSensitivePkg = activeLower.isNotEmpty() &&
                    activePkg != applicationContext.packageName &&
                    (isSettingsOrInstaller(activeLower) || isAppStorePkg(activeLower) || activeLower == "android")
                val minInterval = if (isSensitivePkg) 60L else 260L
                if (now - lastContentInspectMs >= minInterval) {
                    lastContentInspectMs = now
                    for (l in windowListeners) {
                        try { l.onContentChanged() } catch (_: Throwable) {}
                    }
                    if (activePkg.isNotEmpty()) {
                        if (activeLower == "com.android.systemui") {
                            checkQuickSettingsGuard(event, now)
                        } else {
                            if (isSensitivePkg || isLauncher(activeLower) || isKnownBrowser(activeLower) || isFeedKillerCandidate(activeLower)) {
                                inspectActiveWindowForGuards(activePkg, event, now)
                            }
                            if (isSensitivePkg) {
                                inspectAllVisibleWindowsForTamper(now)
                            }
                            // Engine B for TikTok / Shorts / Reels: detects video-to-video transitions even when
                            // TikTok's custom VerticalViewPager suppresses TYPE_VIEW_SCROLLED completely!
                            if (SHORT_VIDEO_PACKAGES.contains(activeLower) && now - lastFingerprintCheckMs >= 650L) {
                                lastFingerprintCheckMs = now
                                detectShortVideoContentSwipe(activePkg, activeLower, now)
                            }
                        }
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val activePkg = pkg.ifEmpty { lastWindowPackage.orEmpty() }
                val activeLower = activePkg.lowercase(Locale.US)
                val dy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaY else 0
                val fromIdx = event.fromIndex
                val toIdx = event.toIndex
                val indexChanged = (fromIdx >= 0 && fromIdx != lastScrollFromIndex) ||
                    (toIdx >= 0 && toIdx != lastScrollToIndex)
                if (fromIdx >= 0) lastScrollFromIndex = fromIdx
                if (toIdx >= 0) lastScrollToIndex = toIdx

                if (dy != 0) {
                    for (l in windowListeners) {
                        try { l.onScrollDeltaPx(dy) } catch (_: Throwable) {}
                        try { l.onContentChanged() } catch (_: Throwable) {}
                    }
                }
                // Engine A: works for TikTok VerticalViewPager (where scrollDeltaY == 0!) as well as Shorts/Reels!
                val isTikTok = isTikTokPackage(activeLower)
                val meaningfulScroll = abs(dy) >= 60 || indexChanged || (isTikTok && (dy != 0 || event.itemCount > 1 || fromIdx >= 0))
                if (meaningfulScroll && activePkg.isNotEmpty()) {
                    com.sentinelcam.app.coach.GirlfriendUsageEngine.onAppScrollDetected(applicationContext, activePkg, now)
                    trackReelsSwipeIfApplicable(activePkg, now)
                    // #7 Universal Feed Scroll / Swipe Quota (in addition to Shorts/Reels guard!)
                    val scrollHit = com.sentinelcam.app.coach.CoachScrollQuotaEngine.onFeedScrollDetected(
                        applicationContext,
                        activePkg,
                        now
                    )
                    if (scrollHit?.limitReached == true) {
                        launchShieldDirect(
                            mode = AppBlockActivity.MODE_SCROLL_QUOTA,
                            pkg = activePkg,
                            appName = scrollHit.appName,
                            untilMs = scrollHit.cooldownUntilMs
                        )
                    }
                }
            }
        }
    }

    private fun reviveMainServiceIfNeeded() {
        try {
            val prefs = PortalPreferences(applicationContext)
            val sc = SelfControlStore(applicationContext)
            val coachOn = try { com.sentinelcam.app.coach.CoachStore(applicationContext).coachEnabled } catch (_: Throwable) { false }
            if ((prefs.onboardingCompleted || sc.selfControlEnabled || coachOn) && !prefs.userManuallyStopped) {
                CameraForegroundService.ensureRunningSafely(applicationContext)
                KeepAliveReceiver.scheduleImmediateRevive(applicationContext, 2_000L)
            }
        } catch (_: Throwable) {
        }
    }

    /** #59: Collects ALL visible foreground packages across Split-Screen, Floating Popups & PiP! */
    private fun collectVisiblePackages(): Set<String> {
        val out = LinkedHashSet<String>()
        try {
            val winList = windows
            if (!winList.isNullOrEmpty()) {
                for (w in winList) {
                    val root = w.root ?: continue
                    val p = root.packageName?.toString()?.trim().orEmpty()
                    if (p.isNotEmpty() && !isTransientOverlayPkg(p)) {
                        out.add(p)
                    }
                    try { root.recycle() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        }
        lastWindowPackage?.let { if (it.isNotEmpty()) out.add(it) }
        return out
    }

    private fun isTransientOverlayPkg(pkg: String): Boolean {
        val l = pkg.lowercase(Locale.US)
        return l == "com.android.systemui" ||
            l.contains("inputmethod") ||
            l.contains("gboard") ||
            l.contains("swiftkey") ||
            l.contains("honeyboard")
    }

    /** #60: Auto-dismisses Quick Settings / Notification shade when Locked / Curfew / School / Lost Mode! */
    private fun checkQuickSettingsGuard(event: AccessibilityEvent, now: Long) {
        if (now - lastQuickShadeDismissMs < 900L) return
        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        if (!prefs.parentManaged || !prefs.quickSettingsGuardEnabled) return
        if (prefs.getEffectiveFreeModeUntilMs(now) > now || prefs.settingsUnlockUntilMs > now) return

        val strictLockActive = prefs.lostModeEnabled ||
            prefs.screenPausedUntilMs > now ||
            prefs.getActiveKidsloxScheduleNow(now) != null ||
            prefs.isCurfewActiveNow(now) ||
            prefs.schoolModeUntilMs > now ||
            prefs.readOnlyUntilMs > now
        if (!strictLockActive) return

        val cls = event.className?.toString()?.lowercase(Locale.US).orEmpty()
        val txt = event.text?.joinToString(" ")?.lowercase(Locale.FRENCH).orEmpty()
        val isShadeOrQs = cls.contains("qs") ||
            cls.contains("quicksettings") ||
            cls.contains("notificationshade") ||
            cls.contains("statusbar") ||
            txt.contains("mode avion") ||
            txt.contains("airplane") ||
            txt.contains("paramètres") ||
            txt.contains("settings") ||
            txt.contains("wi-fi") ||
            txt.contains("localisation")

        if (isShadeOrQs) {
            lastQuickShadeDismissMs = now
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun isTikTokPackage(lower: String): Boolean =
        lower == "com.zhiliaoapp.musically" ||
            lower == "com.ss.android.ugc.trill" ||
            lower == "com.zhiliaoapp.musically.go" ||
            lower == "com.ss.android.ugc.trill.go" ||
            lower == "com.ss.android.ugc.aweme"

    /**
     * Engine B (v29): Detects video-to-video transitions inside TikTok / Shorts / Reels via
     * live creator/caption text fingerprint changes, catching 100% of swipes even when a custom
     * VerticalViewPager suppresses standard TYPE_VIEW_SCROLLED events!
     */
    private fun detectShortVideoContentSwipe(pkg: String, lower: String, now: Long) {
        if (now - lastReelsScrollCountMs < 1_500L) return
        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        val sc = try { SelfControlStore(applicationContext) } catch (_: Throwable) { null }
        val managedOrSelf = prefs.parentManaged || (sc?.selfControlEnabled == true)
        val gfHasScroll = com.sentinelcam.app.coach.GirlfriendUsageEngine.hasScrollRuleForPackage(applicationContext, pkg)
        if ((!managedOrSelf && !gfHasScroll) || prefs.getEffectiveFreeModeUntilMs(now) > now) return
        if (!gfHasScroll && prefs.reelsSwipeLimit <= 0) return

        val signals = collectScreenSignals(maxNodes = 40)
        if (signals.isEmpty()) return

        val inFeed = when {
            isTikTokPackage(lower) -> true
            lower == "com.google.android.youtube" -> isYouTubeShortsPlayer(signals)
            lower == "com.instagram.android" -> isInstagramReelsPlayer(signals)
            lower == "com.snapchat.android" -> isSnapSpotlightPlayer(signals)
            lower == "com.facebook.katana" -> isFacebookReelsPlayer(signals)
            else -> false
        }
        if (!inFeed) {
            lastShortVideoFingerprint = ""
            return
        }

        // Build a compact signature from meaningful creator/caption tokens (ignore numeric counters like "12.4K" or timestamps)
        val fp = signals
            .split(' ')
            .asSequence()
            .filter { it.length in 4..32 && !it.all { ch -> ch.isDigit() || ch == ':' || ch == '.' || ch == ',' || ch == 'k' || ch == 'm' } }
            .filterNot { it.startsWith("com.") || it.contains("button") || it.contains("container") || it.contains("layout") }
            .distinct()
            .take(10)
            .joinToString("|")

        if (fp.length < 12) return
        if (lastShortVideoFingerprint.isEmpty()) {
            lastShortVideoFingerprint = fp
            return
        }
        if (fp != lastShortVideoFingerprint) {
            val prevTokens = lastShortVideoFingerprint.split('|').toSet()
            val curTokens = fp.split('|').toSet()
            val common = prevTokens.intersect(curTokens).size
            val union = prevTokens.union(curTokens).size.coerceAtLeast(1)
            val similarity = common.toFloat() / union.toFloat()
            lastShortVideoFingerprint = fp
            // Distinct new video (< 55% token overlap) -> count swipe!
            if (similarity < 0.55f) {
                com.sentinelcam.app.coach.GirlfriendUsageEngine.onAppScrollDetected(applicationContext, pkg, now)
                recordConfirmedShortVideoSwipe(prefs, pkg, now)
            }
        }
    }

    /** #46: Counts vertical video swipes in TikTok / YouTube Shorts / Instagram Reels / Snapchat Spotlight! */
    private fun trackReelsSwipeIfApplicable(pkg: String, now: Long) {
        if (pkg.isEmpty() || now - lastReelsScrollCountMs < 1_350L) return
        val lower = pkg.lowercase(Locale.US)
        val isShortVideoApp = SHORT_VIDEO_PACKAGES.any { lower == it }
        if (!isShortVideoApp) return

        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        val sc = try { SelfControlStore(applicationContext) } catch (_: Throwable) { null }
        val managedOrSelf = prefs.parentManaged || (sc?.selfControlEnabled == true)
        val gfHasScroll = com.sentinelcam.app.coach.GirlfriendUsageEngine.hasScrollRuleForPackage(applicationContext, pkg)
        if ((!managedOrSelf && !gfHasScroll) || prefs.getEffectiveFreeModeUntilMs(now) > now) return
        if (!gfHasScroll && prefs.reelsSwipeLimit <= 0) return

        // If YouTube or Instagram, verify user is actually inside full-screen Shorts / Reels player
        val isAlwaysShortFeed = isTikTokPackage(lower)
        if (!isAlwaysShortFeed) {
            val signals = collectScreenSignals(maxNodes = 36)
            val inShortsOrReels = when (lower) {
                "com.google.android.youtube" -> isYouTubeShortsPlayer(signals)
                "com.instagram.android" -> isInstagramReelsPlayer(signals)
                "com.snapchat.android" -> isSnapSpotlightPlayer(signals)
                "com.facebook.katana" -> isFacebookReelsPlayer(signals)
                else -> false
            }
            if (!inShortsOrReels) return
        }

        recordConfirmedShortVideoSwipe(prefs, pkg, now)
    }

    private fun recordConfirmedShortVideoSwipe(prefs: PortalPreferences, pkg: String, now: Long) {
        val limit = prefs.reelsSwipeLimit
        if (limit <= 0) return
        lastReelsScrollCountMs = now
        val (sessionCount, todayCount) = prefs.incrementReelsSwipe()
        if (sessionCount >= limit) {
            val cooldownMs = prefs.reelsCooldownMin * 60_000L
            val untilMs = now + cooldownMs
            prefs.reelsCooldownUntilMs = untilMs
            prefs.resetReelsSessionSwipes()
            prefs.appendSecurityEvent(
                kind = "quota",
                title = "Quota Reels / Shorts / TikTok atteint ($limit swipes)",
                detail = "$todayCount vidéos courtes vues aujourd’hui · pause de ${prefs.reelsCooldownMin} min déclenchée."
            )
            CameraForegroundService.notifySecurityEventExternal()
            val shortAppName = ScreenTimeHelper.resolveAppName(packageManager, pkg)
            com.sentinelcam.app.coach.CoachEventEngine.onReelsCooldownTriggered(applicationContext, shortAppName, limit)
            launchShieldDirect(
                mode = AppBlockActivity.MODE_REELS,
                pkg = pkg,
                appName = shortAppName,
                untilMs = untilMs
            )
        }
    }

    /**
     * Surgical, Zero-Gap Pre-Emptive Click Guard (v35):
     * - Collects text from event + source AND descendant nodes (catches Xiaomi MIUI / Samsung / AOSP
     *   RecyclerView rows where the clicked LinearLayout has null text and child TextViews hold "AdminHub").
     * - NEVER blocks general Settings or Play Store for other apps!
     * - Blocks at 0 ms ONLY clicks targeting AdminHub/SentinelCam OR the Device Admin ("Administrateur") tab!
     */
    private fun checkPreemptiveClickGuard(pkg: String, lower: String, event: AccessibilityEvent, now: Long) {
        if (AccessibilityPinShieldOverlay.isShowing) return
        if (AccessibilityPinShieldOverlay.isInPostDismissGrace(now)) return
        if (pkg == applicationContext.packageName) return
        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        if (!prefs.parentManaged) return
        if (prefs.settingsUnlockUntilMs > now) return

        val clickedText = collectClickedNodeText(event)
        if (clickedText.isBlank()) return

        val hitsManagedAppClick = mentionsManagedApp(clickedText)
        val hitsDeviceAdminClick = DEVICE_ADMIN_TERMS.any { clickedText.contains(it) }
        val hitsDestructiveClick = SETTINGS_DESTRUCTIVE_TERMS.any { clickedText.contains(it) }

        if (isAppStorePkg(lower)) {
            if (hitsDestructiveClick) {
                val fullText = collectCompactScreenText(maxNodes = 160)
                if (mentionsManagedApp(fullText)) {
                    ejectAndRequirePin(prefs, pkg, "Protection Play Store (AdminHub)", now)
                }
            }
            return
        }

        // In Settings / MIUI SecurityCenter / PowerKeeper / PermissionController / PackageInstaller / VpnDialogs / System Dialogs:
        // Block ONLY clicks on AdminHub/SentinelCam OR on the Device Admin ("Administrateur") tab!
        if (hitsManagedAppClick) {
            ejectAndRequirePin(prefs, pkg, "Réglages AdminHub protégés", now)
        } else if (hitsDeviceAdminClick) {
            ejectAndRequirePin(prefs, pkg, "Administrateur de l’appareil", now)
        } else if (hitsDestructiveClick) {
            val fullText = collectCompactScreenText(maxNodes = 180)
            if (mentionsManagedApp(fullText) || DEVICE_ADMIN_TERMS.any { fullText.contains(it) }) {
                ejectAndRequirePin(prefs, pkg, "Protection AdminHub", now)
            }
        }
    }

    /** Scans ALL visible application windows (Full-Screen, MIUI AlertDialogs, Split-Screen & Floating Windows)! */
    private fun inspectAllVisibleWindowsForTamper(now: Long) {
        if (AccessibilityPinShieldOverlay.isShowing) return
        if (AccessibilityPinShieldOverlay.isInPostDismissGrace(now)) return
        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        if (!prefs.parentManaged) return
        if (prefs.settingsUnlockUntilMs > now) return

        try {
            val winList = windows ?: return
            for (w in winList) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = w.root ?: continue
                try {
                    if (!root.isVisibleToUser) continue
                    val wPkg = root.packageName?.toString()?.trim().orEmpty()
                    if (wPkg.isEmpty() || wPkg == applicationContext.packageName) continue
                    val lower = wPkg.lowercase(Locale.US)
                    if (isSettingsOrInstaller(lower) || isAppStorePkg(lower) || lower == "android") {
                        if (evaluateWindowRootForSurgicalTamper(prefs, wPkg, lower, root, "", now)) {
                            return
                        }
                    }
                } finally {
                    try { root.recycle() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Surgical, Zero-Gap Accessibility Protection (v35.1):
     * - Leaves Home Screen / Launcher, general Settings (Wi-Fi, Sound, Display, Battery, other apps) & Play Store 100% OPEN!
     * - Filters out invisible/off-screen views (`isVisibleToUser`) so MIUI Launcher hidden drop-targets NEVER false-trigger!
     * - Strictly blocks with 0-ms TYPE_ACCESSIBILITY_OVERLAY PIN Shield + BACK + HOME ONLY:
     *   1) Settings / App Info / Accessibility / VPN / Usage / Overlay / Battery / Permissions / Uninstall screens targeting AdminHub.
     *   2) The "Administrateur de l’appareil" (Device Admin) tab & deactivation dialogs in Settings.
     *   3) Explicit uninstall confirmation popups targeting AdminHub on Launcher / PackageInstaller / Play Store.
     *   4) Incognito / Private browser tabs when enabled (paused during Free Mode).
     */
    private fun inspectActiveWindowForGuards(pkg: String, event: AccessibilityEvent, now: Long) {
        val prefs = try { PortalPreferences(applicationContext) } catch (_: Throwable) { return }
        if (!prefs.parentManaged) return
        val lower = pkg.lowercase(Locale.US)
        val freeModeActive = prefs.getEffectiveFreeModeUntilMs(now) > now
        val parentActive = !freeModeActive
        val settingsUnlocked = prefs.settingsUnlockUntilMs > now

        // 1) Surgical Anti-Tamper (AdminHub settings & Device Admin tab ONLY — never locks general Settings or Play Store!)
        if (!settingsUnlocked && !AccessibilityPinShieldOverlay.isShowing && !AccessibilityPinShieldOverlay.isInPostDismissGrace(now)) {
            val root = try { rootInActiveWindow } catch (_: Throwable) { null }
            if (root != null) {
                try {
                    val actualPkg = root.packageName?.toString()?.trim().orEmpty().ifEmpty { pkg }
                    if (actualPkg != applicationContext.packageName) {
                        val actualLower = actualPkg.lowercase(Locale.US)
                        if (isSettingsOrInstaller(actualLower) || isAppStorePkg(actualLower) || isLauncher(actualLower) || actualLower == "android") {
                            val clsLower = event.className?.toString()?.lowercase(Locale.US).orEmpty()
                            if (evaluateWindowRootForSurgicalTamper(prefs, actualPkg, actualLower, root, clsLower, now)) {
                                return
                            }
                        }
                    }
                } finally {
                    try { root.recycle() } catch (_: Throwable) {}
                }
            }
        }

        // 2) #11: Browser Incognito Blocker & Sensitive Web Keyword Inspector (paused during Free Mode)
        val incognitoActive = parentActive && prefs.incognitoBlockEnabled
        if (isKnownBrowser(lower) && (incognitoActive || (parentActive && prefs.webKeywordGuardEnabled))) {
            val browserSignals = collectScreenSignals(maxNodes = 44)
            if (browserSignals.isNotEmpty()) {
                // Close Incognito / Private Browsing tabs immediately (banner / viewId only — zero false positives on normal web pages!)
                if (incognitoActive && now - lastIncognitoCloseMs > 3_000L) {
                    val isPrivateTab = INCOGNITO_STRICT_SIGNALS.any { browserSignals.contains(it) }
                    if (isPrivateTab) {
                        lastIncognitoCloseMs = now
                        val browserName = ScreenTimeHelper.resolveAppName(packageManager, pkg)
                        prefs.appendSecurityEvent(
                            kind = "bypass",
                            title = "Navigation privée bloquée",
                            detail = "Onglet incognito détecté et fermé dans $browserName."
                        )
                        CameraForegroundService.notifySecurityEventExternal()
                        com.sentinelcam.app.coach.CoachEventEngine.onIncognitoBlocked(applicationContext, browserName)
                        try {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                            performGlobalAction(GLOBAL_ACTION_HOME)
                        } catch (_: Throwable) {}
                        return
                    }
                }

                // Real-time Sensitive Web Keyword Alert!
                if (parentActive && prefs.webKeywordGuardEnabled && now - lastWebKeywordAlertMs > 18_000L) {
                    val keywords = prefs.getSocialAlertKeywords()
                    val normScreen = normalizeText(browserSignals)
                    val matched = keywords.firstOrNull { kw ->
                        val clean = normalizeText(kw)
                        clean.length >= 3 && normScreen.contains(clean)
                    }
                    if (matched != null) {
                        lastWebKeywordAlertMs = now
                        val appLabel = ScreenTimeHelper.resolveAppName(packageManager, pkg)
                        prefs.appendSecurityEvent(
                            kind = "keyword",
                            title = "Recherche web sensible ($appLabel)",
                            detail = "Mot-clé « $matched » repéré dans le navigateur."
                        )
                        CameraForegroundService.notifySecurityEventExternal()
                    }
                }
            }
        }

        // 3) V41 Surgical In-App Anti-Dopamine Killer (YouTube Shorts ONLY, Instagram Reels ONLY, Snap Spotlight) & Coach Keyword Guard!
        if (parentActive) {
            val coachStore = try { com.sentinelcam.app.coach.CoachStore(applicationContext) } catch (_: Throwable) { null }
            if (coachStore != null && coachStore.coachEnabled) {
                if (isFeedKillerCandidate(lower) && now - lastFeedKillMs > 1_800L) {
                    val targets = LinkedHashSet<String>()
                    if (coachStore.blockYoutubeShorts) targets.add("yt_shorts")
                    if (coachStore.blockInstagramReels) targets.add("ig_reels")
                    if (coachStore.blockSnapSpotlight) targets.add("snap_spotlight")
                    if (targets.isNotEmpty()) {
                        val killed = checkAndKillAddictiveFeed(lower, targets)
                        if (killed != null) {
                            lastFeedKillMs = now
                            try {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                            } catch (_: Throwable) {}
                            val feedLabel = when (killed) {
                                "yt_shorts" -> "YouTube Shorts"
                                "ig_reels" -> "Instagram Reels"
                                "snap_spotlight" -> "Snapchat Spotlight"
                                else -> "Fil court"
                            }
                            com.sentinelcam.app.coach.CoachEventEngine.onSurgicalFeedBlocked(applicationContext, feedLabel)
                            return
                        }
                    }
                }

                // Personal Coach Search Keyword Guard (works in browsers & YouTube!)
                val coachKeywords = coachStore.getCoachBlockedKeywords()
                if (coachKeywords.isNotEmpty() && (isKnownBrowser(lower) || lower == "com.google.android.youtube") &&
                    now - lastWebKeywordAlertMs > 6_000L
                ) {
                    val signals = collectScreenSignals(maxNodes = 44)
                    if (signals.isNotEmpty()) {
                        val normScreen = normalizeText(signals)
                        val hit = coachKeywords.firstOrNull { kw ->
                            val clean = normalizeText(kw)
                            clean.length >= 3 && normScreen.contains(clean)
                        }
                        if (hit != null) {
                            lastWebKeywordAlertMs = now
                            try {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                            } catch (_: Throwable) {}
                            val appLabel = ScreenTimeHelper.resolveAppName(packageManager, pkg)
                            com.sentinelcam.app.coach.CoachEventEngine.onCoachKeywordBlocked(applicationContext, hit, appLabel)
                            return
                        }
                    }
                }
            }
        }
    }

    private fun isYouTubeShortsPlayer(signals: String): Boolean =
        signals.contains("reel_player") ||
            signals.contains("reel_watch") ||
            signals.contains("reel_recycler") ||
            signals.contains("shorts_video") ||
            signals.contains("shorts_pivot") ||
            signals.contains("reel_pivot") ||
            signals.contains("remix ce short") ||
            signals.contains("remix this short")

    private fun isInstagramReelsPlayer(signals: String): Boolean =
        signals.contains("clips_viewer") ||
            signals.contains("clips_video") ||
            signals.contains("clips_tab_root") ||
            (signals.contains("audio d'origine") && signals.contains("reels")) ||
            (signals.contains("original audio") && signals.contains("reels"))

    private fun isSnapSpotlightPlayer(signals: String): Boolean =
        signals.contains("spotlight_opera") ||
            signals.contains("spotlight_feed") ||
            (signals.contains("spotlight") && signals.contains("remix"))

    private fun isFacebookReelsPlayer(signals: String): Boolean =
        signals.contains("fb_shorts") ||
            signals.contains("reels_viewer") ||
            (signals.contains("reels") && (signals.contains("audio d'origine") || signals.contains("original audio")))

    private fun checkAndKillAddictiveFeed(pkgLower: String, targets: Set<String>): String? {
        val signals = collectScreenSignals(maxNodes = 42)
        if (signals.isEmpty()) return null
        return when {
            isTikTokPackage(pkgLower) && "tiktok_feed" in targets -> "tiktok_feed"
            pkgLower == "com.google.android.youtube" && "yt_shorts" in targets ->
                if (isYouTubeShortsPlayer(signals)) "yt_shorts" else null
            pkgLower == "com.instagram.android" && "ig_reels" in targets ->
                if (isInstagramReelsPlayer(signals)) "ig_reels" else null
            pkgLower == "com.snapchat.android" && "snap_spotlight" in targets ->
                if (isSnapSpotlightPlayer(signals)) "snap_spotlight" else null
            pkgLower == "com.facebook.katana" && "fb_reels" in targets ->
                if (isFacebookReelsPlayer(signals)) "fb_reels" else null
            pkgLower == "com.twitter.android" && "x_foryou" in targets -> {
                val isForYou = signals.contains("pour vous") && signals.contains("abonnements")
                if (isForYou) "x_foryou" else null
            }
            else -> null
        }
    }

    /** Collects text from event + source + up to 18 descendants (crucial for MIUI/OneUI RecyclerView rows!). */
    private fun collectClickedNodeText(event: AccessibilityEvent): String {
        val sb = StringBuilder(128)
        event.text.forEach { sb.append(it.toString()).append(' ') }
        event.contentDescription?.let { sb.append(it.toString()).append(' ') }
        val src = try { event.source } catch (_: Throwable) { null }
        if (src != null) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(src)
            var visited = 0
            try {
                while (queue.isNotEmpty() && visited < 18) {
                    val n = queue.removeFirst()
                    visited++
                    n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 }?.let {
                        sb.append(it).append(' ')
                    }
                    n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 }?.let {
                        sb.append(it).append(' ')
                    }
                    val cc = n.childCount.coerceAtMost(8)
                    for (i in 0 until cc) {
                        n.getChild(i)?.let { queue.addLast(it) }
                    }
                    if (n !== src) try { n.recycle() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
            } finally {
                while (queue.isNotEmpty()) {
                    val rem = queue.removeFirst()
                    if (rem !== src) try { rem.recycle() } catch (_: Throwable) {}
                }
                try { src.recycle() } catch (_: Throwable) {}
            }
        }
        return cleanUiText(sb.toString())
    }

    /**
     * Single-source-of-truth surgical window inspector (v35):
     * - Scans up to 220 nodes (reaches MIUI bottom action bar + confirmation dialogs).
     * - Reads toolbar header OUTSIDE RecyclerView/ListView (zero false positives on A-Z All Apps lists!).
     * - Leaves General Settings (Wi-Fi, Bluetooth, Sound, Display, other apps) & Play Store 100% OPEN!
     */
    private fun evaluateWindowRootForSurgicalTamper(
        prefs: PortalPreferences,
        pkg: String,
        lower: String,
        root: AccessibilityNodeInfo,
        clsLower: String,
        now: Long
    ): Boolean {
        val screenText = collectCompactTextFromRoot(root, maxNodes = 220)
        if (screenText.isEmpty()) return false

        val targetsSentinel = mentionsManagedApp(screenText)
        val hasLauncherDestructiveMenu = LAUNCHER_DESTRUCTIVE_TERMS.any { screenText.contains(it) }
        val hasSettingsDestructiveAction = SETTINGS_DESTRUCTIVE_TERMS.any { screenText.contains(it) }

        // 1) Play Store / OEM Store: 100% OPEN — ONLY block uninstalling AdminHub itself!
        if (isAppStorePkg(lower)) {
            if (targetsSentinel && hasSettingsDestructiveAction) {
                ejectAndRequirePin(prefs, pkg, "Protection Play Store (AdminHub)", now)
                return true
            }
            return false
        }

        // 2) Launcher: NEVER trigger on idle Home Screen (even if AdminHub icon & hidden MIUI DeleteZone exist!).
        //    ONLY block an EXPLICIT uninstall confirmation popup sentence targeting AdminHub!
        if (isLauncher(lower)) {
            val hasExplicitUninstallPrompt = LAUNCHER_UNINSTALL_CONFIRM_PHRASES.any { screenText.contains(it) }
            if (targetsSentinel && hasExplicitUninstallPrompt) {
                ejectAndRequirePin(prefs, pkg, "Protection anti-désinstallation (AdminHub)", now)
                return true
            }
            return false
        }

        // 3) PackageInstaller: ONLY block uninstalling AdminHub itself!
        if (lower.contains("packageinstaller")) {
            if (targetsSentinel) {
                ejectAndRequirePin(prefs, pkg, "Protection anti-désinstallation (AdminHub)", now)
                return true
            }
            return false
        }

        // 4) Android VPN Disconnect Dialog: block disconnecting AdminHub's active DNS VPN!
        if (lower.contains("vpndialogs")) {
            val isDisconnect = screenText.contains("déconnecter") || screenText.contains("disconnect")
            if (targetsSentinel || (SentinelDnsVpnService.isVpnActive && isDisconnect)) {
                ejectAndRequirePin(prefs, pkg, "Protection filtre DNS (AdminHub)", now)
                return true
            }
            return false
        }

        // 5) System AlertDialog ("android"): catch OS/MIUI confirmation popups targeting AdminHub or Device Admin!
        if (lower == "android") {
            if (DEVICE_ADMIN_BODY_TERMS.any { screenText.contains(it) }) {
                ejectAndRequirePin(prefs, pkg, "Administrateur de l’appareil", now)
                return true
            }
            val isStopOrDisable = hasSettingsDestructiveAction ||
                screenText.contains("arrêter") ||
                screenText.contains("stop") ||
                screenText.contains("désactiver") ||
                screenText.contains("turn off")
            if (targetsSentinel && isStopOrDisable) {
                ejectAndRequirePin(prefs, pkg, "Réglages AdminHub protégés", now)
                return true
            }
            return false
        }

        // 6) Settings / MIUI SecurityCenter / PowerKeeper / PermissionController / LBE:
        val headerText = collectToolbarHeaderTextFromRoot(root, maxTexts = 8)

        // (A) Device Admin ("Administrateur de l’appareil") tab / screen / deactivation dialog
        val isDeviceAdminClass = DEVICE_ADMIN_CLASS_HINTS.any { clsLower.contains(it) }
        val isDeviceAdminHeader = headerText.isNotEmpty() && DEVICE_ADMIN_TERMS.any { headerText.contains(it) }
        val isDeviceAdminBody = DEVICE_ADMIN_BODY_TERMS.any { screenText.contains(it) }
        val isDeviceAdminWithApp = targetsSentinel && DEVICE_ADMIN_TERMS.any { screenText.contains(it) }
        if (isDeviceAdminClass || isDeviceAdminHeader || isDeviceAdminBody || isDeviceAdminWithApp) {
            ejectAndRequirePin(prefs, pkg, "Administrateur de l’appareil", now)
            return true
        }

        // (B) Any Settings / App Info / Accessibility / Usage / Overlay / Battery / Permission / VPN page targeting AdminHub
        // Strictly avoids false-triggering when scrolling past AdminHub in the A-Z "Gérer les applications" list!
        if (targetsSentinel) {
            val headerMentionsApp = mentionsManagedApp(headerText)
            val isManagedDetailOrDialogClass = MANAGED_APP_DETAIL_CLASS_HINTS.any { clsLower.contains(it) }
            val hasSingleAppAnchor = MANAGED_SINGLE_APP_ANCHORS.any { screenText.contains(it) }
            val isPermissionOrBatteryApp = lower.contains("permissioncontroller") ||
                lower.contains("lbe.security") ||
                lower.contains("powerkeeper") ||
                lower.contains("permcenter")
            if (headerMentionsApp || isManagedDetailOrDialogClass || hasSingleAppAnchor ||
                (isPermissionOrBatteryApp && (screenText.contains("autoriser") || screenText.contains("refuser") || screenText.contains("restreindre") || screenText.contains("allow") || screenText.contains("deny")))
            ) {
                ejectAndRequirePin(prefs, pkg, "Réglages AdminHub protégés", now)
                return true
            }
        }
        return false
    }

    /**
     * Collects ONLY toolbar / header texts OUTSIDE RecyclerView / ListView subtrees!
     * This prevents "AdminHub" (row #1 in A-Z All Apps) from being mistaken for the page header.
     */
    private fun collectToolbarHeaderTextFromRoot(root: AccessibilityNodeInfo, maxTexts: Int): String {
        val sb = StringBuilder(160)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var textsFound = 0
        try {
            while (queue.isNotEmpty() && visited < 48 && textsFound < maxTexts) {
                val n = queue.removeFirst()
                visited++
                if (n !== root && !n.isVisibleToUser) {
                    try { n.recycle() } catch (_: Throwable) {}
                    continue
                }
                val nodeCls = n.className?.toString()?.lowercase(Locale.US).orEmpty()
                // Skip scrollable app lists & editable search boxes so list items never masquerade as page titles!
                if (nodeCls.contains("recyclerview") || nodeCls.contains("listview") || nodeCls.contains("edittext")) {
                    if (n !== root) try { n.recycle() } catch (_: Throwable) {}
                    continue
                }
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && t.length <= 80) {
                    sb.append(t).append(' ')
                    textsFound++
                }
                val childCount = n.childCount.coerceAtMost(10)
                for (i in 0 until childCount) {
                    n.getChild(i)?.let { queue.addLast(it) }
                }
                if (n !== root) try { n.recycle() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        } finally {
            while (queue.isNotEmpty()) {
                val rem = queue.removeFirst()
                if (rem !== root) try { rem.recycle() } catch (_: Throwable) {}
            }
        }
        return cleanUiText(sb.toString())
    }

    private fun ejectGeoSealed(sc: SelfControlStore, pkg: String, label: String, now: Long) {
        if (now - lastBypassShieldMs < 1_200L) return
        lastBypassShieldMs = now
        try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Throwable) {}
        sc.recordReclaimedAction(pkg, "geo_tamper_blocked", estimatedSavedMin = 5)
        sc.notifyPartnerIfConfigured("Tentative de modification bloquée", "Accès bloqué hors zone carte : $label")
        launchShieldDirect(
            mode = AppBlockActivity.MODE_GEO_SEALED,
            pkg = pkg,
            appName = label,
            untilMs = now + 3_600_000L
        )
    }

    private fun collectScreenSignals(maxNodes: Int): String {
        val root = try { rootInActiveWindow } catch (_: Throwable) { null } ?: return ""
        val sb = StringBuilder(384)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val n = queue.removeFirst()
                visited++
                val vid = n.viewIdResourceName?.lowercase(Locale.US)
                if (!vid.isNullOrEmpty()) {
                    sb.append(vid.substringAfterLast('/')).append(' ')
                }
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && t.length <= 80) {
                    sb.append(t.lowercase(Locale.FRENCH)).append(' ')
                }
                val cd = n.contentDescription?.toString()?.trim()
                if (!cd.isNullOrEmpty() && cd.length <= 80) {
                    sb.append(cd.lowercase(Locale.FRENCH)).append(' ')
                }
                val childCount = n.childCount.coerceAtMost(10)
                for (i in 0 until childCount) {
                    n.getChild(i)?.let { queue.addLast(it) }
                }
                if (n !== root) try { n.recycle() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        } finally {
            while (queue.isNotEmpty()) {
                val rem = queue.removeFirst()
                if (rem !== root) try { rem.recycle() } catch (_: Throwable) {}
            }
            try { root.recycle() } catch (_: Throwable) {}
        }
        return sb.toString()
    }

    private fun isFeedKillerCandidate(lower: String): Boolean =
        isTikTokPackage(lower) ||
            lower == "com.google.android.youtube" ||
            lower == "com.instagram.android" ||
            lower == "com.snapchat.android" ||
            lower == "com.facebook.katana" ||
            lower == "com.twitter.android"

    private fun ejectAndRequirePin(prefs: PortalPreferences, pkg: String, label: String, now: Long) {
        val overlayAlreadyUp = AccessibilityPinShieldOverlay.isShowing
        if (overlayAlreadyUp && now - lastBypassShieldMs < 1_200L) return
        if (!overlayAlreadyUp && now - lastBypassShieldMs < 350L) return
        lastBypassShieldMs = now

        // 1) Instant 0-ms opaque TYPE_ACCESSIBILITY_OVERLAY interactive PIN shield (unblockable on Xiaomi MIUI/HyperOS!)
        val overlayShown = AccessibilityPinShieldOverlay.showSettingsShield(applicationContext, pkg, label)
        com.sentinelcam.app.coach.CoachEventEngine.onTamperAttempt(applicationContext, label)

        // 2) Immediately evict the protected Settings / Device Admin screen behind the shield
        try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Throwable) {}
        mainHandler.postDelayed({
            try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Throwable) {}
        }, 90L)

        // 3) Throttled security event + live parent notification
        if (now - lastTamperEventLogMs > 15_000L) {
            lastTamperEventLogMs = now
            prefs.appendSecurityEvent(
                kind = "bypass",
                title = "Accès protégé bloqué",
                detail = "Tentative bloquée : $label ($pkg)."
            )
            CameraForegroundService.notifySecurityEventExternal()
        }

        // 4) Activity fallback only if overlay could not attach
        if (!overlayShown) {
            launchShieldDirect(
                mode = AppBlockActivity.MODE_BYPASS,
                pkg = pkg,
                appName = label,
                untilMs = now + 3_600_000L
            )
        }
    }

    private fun launchShieldDirect(mode: String, pkg: String, appName: String, untilMs: Long) {
        try {
            val intent = Intent(applicationContext, AppBlockActivity::class.java).apply {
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
            startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun collectCompactScreenText(maxNodes: Int): String {
        val root = try { rootInActiveWindow } catch (_: Throwable) { null } ?: return ""
        return try {
            collectCompactTextFromRoot(root, maxNodes)
        } finally {
            try { root.recycle() } catch (_: Throwable) {}
        }
    }

    private fun collectCompactTextFromRoot(root: AccessibilityNodeInfo, maxNodes: Int): String {
        val sb = StringBuilder(256)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val n = queue.removeFirst()
                visited++
                // v35.1: Skip invisible / off-screen views (e.g., MIUI Launcher's hidden DeleteZone or background fragments!)
                if (n !== root && !n.isVisibleToUser) {
                    try { n.recycle() } catch (_: Throwable) {}
                    continue
                }
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && t.length <= 160) {
                    sb.append(t.lowercase(Locale.FRENCH)).append(' ')
                }
                val cd = n.contentDescription?.toString()?.trim()
                if (!cd.isNullOrEmpty() && cd.length <= 120) {
                    sb.append(cd.lowercase(Locale.FRENCH)).append(' ')
                }
                val childCount = n.childCount.coerceAtMost(12)
                for (i in 0 until childCount) {
                    n.getChild(i)?.let { queue.addLast(it) }
                }
                if (n !== root) {
                    try { n.recycle() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        } finally {
            while (queue.isNotEmpty()) {
                val rem = queue.removeFirst()
                if (rem !== root) try { rem.recycle() } catch (_: Throwable) {}
            }
        }
        return cleanUiText(sb.toString())
    }

    private fun cleanUiText(raw: String): String =
        raw.lowercase(Locale.FRENCH)
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('\u02BC', '\'')

    private fun mentionsManagedApp(text: String): Boolean =
        text.contains("adminhub") || text.contains("sentinelcam") || text.contains("com.sentinelcam")

    private fun normalizeText(raw: String): String {
        val nfd = Normalizer.normalize(raw.lowercase(Locale.FRENCH), Normalizer.Form.NFD)
        return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun isSettingsOrInstaller(lower: String): Boolean =
        lower.contains("settings") ||
            lower.contains("packageinstaller") ||
            lower.contains("permissioncontroller") ||
            lower.contains("securitycenter") ||
            lower.contains("lbe.security") ||
            lower.contains("miui.permcenter") ||
            lower.contains("miui.powerkeeper") ||
            lower.contains("vpndialogs") ||
            lower.contains("safecenter") ||
            lower.contains("securitypermission") ||
            lower.contains("oplus.battery") ||
            lower.contains("samsung.android.lool") ||
            lower.contains("huawei.systemmanager") ||
            lower.contains("iqoo.secure") ||
            lower.contains("vivo.permissionmanager")

    private fun isAppStorePkg(lower: String): Boolean =
        lower == "com.android.vending" ||
            lower.contains("galaxyapps") ||
            lower.contains("appmarket") ||
            lower.contains("xiaomi.market") ||
            lower.contains("heytap.market")

    private fun isLauncher(lower: String): Boolean =
        lower.contains("launcher") || lower.contains("miui.home") || lower.contains("trebuchet")

    private fun isKnownBrowser(lower: String): Boolean =
        KNOWN_BROWSERS.any { lower == it } || lower.contains("browser")

    override fun onInterrupt() {
        // Nothing to interrupt
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeInstance === this) {
            activeInstance = null
            notifyConnectionChanged()
        }
        // Self-Defense Tamper Alert: if Accessibility was disabled unexpectedly while managed/sealed, lock & alert Parent!
        try {
            val prefs = PortalPreferences(applicationContext)
            val sc = SelfControlStore(applicationContext)
            val now = System.currentTimeMillis()
            val protectedNow = prefs.parentManaged && prefs.settingsUnlockUntilMs <= now
            if (protectedNow) {
                ScreenTimeHelper.lockScreenNow(applicationContext)
                prefs.appendSecurityEvent(
                    kind = "intruder",
                    title = "Service d’accessibilité désactivé !",
                    detail = "La protection écran a été coupée sans autorisation — verrouillage renforcé activé."
                )
                sc.notifyPartnerIfConfigured(
                    "Service d’accessibilité désactivé",
                    "La protection Accessibilité a été coupée sous Pacte scellé."
                )
                CameraForegroundService.reportAdminPinIntrusion(applicationContext, 1, "Accessibilité désactivée")
                com.sentinelcam.app.coach.CoachEventEngine.onTamperAttempt(applicationContext, "Service d’accessibilité désactivé")
            }
        } catch (_: Throwable) {
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
            notifyConnectionChanged()
        }
        super.onDestroy()
    }

    interface WindowEventListener {
        fun onWindowChanged(packageName: String)
        fun onScrollDeltaPx(deltaYPx: Int)
        fun onContentChanged() {}
    }

    data class LiveUiElement(
        val idx: Int,
        val label: String,
        val centerXNorm: Int,
        val centerYNorm: Int,
        val centerXPx: Float,
        val centerYPx: Float,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean
    )

    data class LiveUiSnapshot(
        val packageName: String,
        val appName: String,
        val screenWidthPx: Int,
        val screenHeightPx: Int,
        val redListReason: String?,
        val hasPasswordField: Boolean,
        val elements: List<LiveUiElement>,
        val readableLines: List<String>
    )

    companion object {
        @Volatile
        private var activeInstance: SentinelAccessibilityService? = null

        @Volatile
        var lastWindowPackage: String? = null
            private set

        fun requestPressHome(): Boolean {
            return try {
                activeInstance?.performGlobalAction(GLOBAL_ACTION_HOME) == true
            } catch (_: Throwable) {
                false
            }
        }

        @Volatile
        var lastVisiblePackages: Set<String> = emptySet()
            private set

        @Volatile
        private var lastScreenshotAtMs: Long = 0L

        private val captureInFlight = AtomicBoolean(false)
        private val captureExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "SentinelA11yShot").apply { isDaemon = true }
        }
        private val windowListeners = CopyOnWriteArraySet<WindowEventListener>()
        private val connectionListeners = CopyOnWriteArraySet<() -> Unit>()

        val SHORT_VIDEO_PACKAGES = setOf(
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically.go",
            "com.ss.android.ugc.trill.go",
            "com.ss.android.ugc.aweme",
            "com.google.android.youtube",
            "com.instagram.android",
            "com.snapchat.android",
            "com.facebook.katana"
        )

        private val KNOWN_BROWSERS = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
            "com.brave.browser",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.sec.android.app.sbrowser",
            "com.duckduckgo.mobile.android"
        )

        private val LAUNCHER_UNINSTALL_CONFIRM_PHRASES = listOf(
            "voulez-vous désinstaller", "do you want to uninstall",
            "désinstaller adminhub", "uninstall adminhub",
            "désinstaller cette application", "uninstall this app",
            "supprimer définitivement adminhub"
        )

        private val LAUNCHER_DESTRUCTIVE_TERMS = listOf(
            "infos sur l'appli", "informations sur l'application", "info appli", "app info",
            "désinstaller", "uninstall", "supprimer l'appli", "remove app",
            "forcer l'arrêt", "force stop"
        )

        private val SETTINGS_DESTRUCTIVE_TERMS = listOf(
            "désinstaller", "uninstall", "forcer l'arrêt", "force stop",
            "effacer les données", "clear storage", "clear data",
            "désactiver l'appli", "disable app", "désactiver cette appli"
        )

        /** Strictly matches ONLY the Device Admin ("Administrateur de l'appareil") Settings tab/screens. */
        private val DEVICE_ADMIN_CLASS_HINTS = listOf(
            "deviceadmin", "deviceadminsettings", "deviceadminadd", "adminapps"
        )

        private val DEVICE_ADMIN_TERMS = listOf(
            "administrateur de l'appareil", "administrateurs de l'appareil",
            "administrateur d'appareil", "administrateurs d'appareil",
            "applications d'administration", "applis d'administration",
            "application d'administration", "appli d'administration",
            "applis d'admin", "admin. de l'appareil",
            "device admin", "device administrators", "admin apps",
            "désactiver cette application d'administration",
            "deactivate this device admin",
            "désactiver l'appli d'administration"
        )

        private val DEVICE_ADMIN_BODY_TERMS = listOf(
            "désactiver cette application d'administration",
            "deactivate this device admin",
            "désactiver l'application d'administration",
            "désactiver et désinstaller",
            "remove active admin",
            "supprimer l'administrateur"
        )

        /** Detail / Dialog Activity classes that target a single app (never A-Z All Apps lists). */
        private val MANAGED_APP_DETAIL_CLASS_HINTS = listOf(
            "installedappdetails", "applicationsdetails", "appdetails",
            "toggleaccessibility", "accessibilityservice",
            "usageaccessdetails", "drawoverlaydetails",
            "hiddenappsconfig", "powerdetail",
            "appstorage", "appnotification", "alertdialog", "dialog"
        )

        /**
         * Single-app control / info anchors ONLY present on an app's detail/toggle/uninstall page
         * (never on the A-Z "Gérer les applications" list!).
         */
        private val MANAGED_SINGLE_APP_ANCHORS = listOf(
            "forcer l'arrêt", "force stop",
            "effacer les données", "clear storage", "clear data",
            "utiliser adminhub", "use adminhub",
            "utiliser le service", "use service",
            "arrêter le service", "stop service",
            "raccourci adminhub", "adminhub shortcut",
            "raccourci d'accessibilité", "accessibility shortcut",
            "arrêter adminhub", "stop adminhub",
            "désactiver adminhub", "turn off adminhub",
            "désinstaller adminhub", "uninstall adminhub",
            "voulez-vous désinstaller", "do you want to uninstall",
            "désinstaller cette application", "uninstall this app",
            "infos sur l'appli", "informations sur l'application", "infos appli", "app info",
            "démarrage automatique", "autostart",
            "économiseur de batterie", "battery saver",
            "aucune restriction", "restreindre l'activité",
            "autoriser l'accès aux données d'utilisation", "permit usage access",
            "autoriser la superposition", "allow display over other apps",
            "déconnecter le vpn", "disconnect vpn", "oublier le vpn", "forget vpn"
        )

        private val INCOGNITO_STRICT_SIGNALS = listOf(
            "vous êtes passé en mode navigation privée",
            "you've gone incognito",
            "fermer les onglets de navigation privée",
            "close incognito tabs",
            "close all incognito tabs",
            "onglet de navigation privée",
            "incognito_tab",
            "new_incognito_tab",
            "vous naviguez en mode inprivate",
            "navigation inprivate",
            "mode secret activé",
            "fermer les onglets secrets"
        )

        fun isActiveNow(): Boolean = activeInstance != null

        fun canCaptureAutonomously(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activeInstance != null

        fun getServiceContext(): Context? = activeInstance

        fun getOverlayWindowManager(): WindowManager? {
            return try {
                activeInstance?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            } catch (_: Throwable) {
                null
            }
        }

        fun addWindowListener(listener: WindowEventListener) {
            windowListeners.add(listener)
        }

        fun removeWindowListener(listener: WindowEventListener) {
            windowListeners.remove(listener)
        }

        fun addConnectionListener(listener: () -> Unit) {
            connectionListeners.add(listener)
        }

        fun removeConnectionListener(listener: () -> Unit) {
            connectionListeners.remove(listener)
        }

        private fun notifyConnectionChanged() {
            for (l in connectionListeners) {
                try { l.invoke() } catch (_: Throwable) {}
            }
        }

        fun isAccessibilityEnabled(context: Context): Boolean {
            if (activeInstance != null) return true
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                val expected = ComponentName(context, SentinelAccessibilityService::class.java).flattenToString()
                val shortExpected = ComponentName(context, SentinelAccessibilityService::class.java).flattenToShortString()
                enabled.contains(expected, ignoreCase = true) ||
                    enabled.contains(shortExpected, ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }

        fun captureScreenBitmap(
            maxWidth: Int = 540,
            onResult: (Bitmap?) -> Unit
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                onResult(null)
                return
            }
            val svc = activeInstance
            if (svc == null) {
                onResult(null)
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastScreenshotAtMs < 1_020L) {
                onResult(null)
                return
            }
            if (!captureInFlight.compareAndSet(false, true)) {
                onResult(null)
                return
            }
            lastScreenshotAtMs = now
            try {
                svc.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    captureExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            var hwBmp: Bitmap? = null
                            var softBmp: Bitmap? = null
                            var finalBmp: Bitmap? = null
                            try {
                                val buffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace
                                try {
                                    hwBmp = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                } finally {
                                    try { buffer.close() } catch (_: Throwable) {}
                                }
                                if (hwBmp != null) {
                                    softBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false)
                                    hwBmp.recycle()
                                    hwBmp = null
                                }
                                if (softBmp != null) {
                                    val w = softBmp.width
                                    val h = softBmp.height
                                    if (w > maxWidth && w > 0 && h > 0) {
                                        val ratio = maxWidth.toFloat() / w.toFloat()
                                        val tw = (w * ratio).toInt().coerceAtLeast(160)
                                        val th = (h * ratio).toInt().coerceAtLeast(240)
                                        finalBmp = Bitmap.createScaledBitmap(softBmp, tw, th, true)
                                        softBmp.recycle()
                                        softBmp = null
                                    } else {
                                        finalBmp = softBmp
                                        softBmp = null
                                    }
                                }
                            } catch (_: Throwable) {
                                try { hwBmp?.recycle() } catch (_: Throwable) {}
                                try { softBmp?.recycle() } catch (_: Throwable) {}
                                try { finalBmp?.recycle() } catch (_: Throwable) {}
                                finalBmp = null
                            } finally {
                                captureInFlight.set(false)
                            }
                            onResult(finalBmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            captureInFlight.set(false)
                            onResult(null)
                        }
                    }
                )
            } catch (_: Throwable) {
                captureInFlight.set(false)
                onResult(null)
            }
        }

        /**
         * Safely reads the active window UI tree for Live Screen Takeover (v44):
         * - Hard-enforces Red-List packages & password nodes (immediately flags if sensitive!).
         * - Excludes any node whose label/desc/id matches a sending, payment, or destructive button.
         */
        fun extractStructuredUiSnapshot(): LiveUiSnapshot? {
            val svc = activeInstance ?: return null
            val dm = svc.resources.displayMetrics
            val sw = dm.widthPixels.coerceAtLeast(360)
            val sh = dm.heightPixels.coerceAtLeast(640)
            val root = try { svc.rootInActiveWindow } catch (_: Throwable) { null } ?: return null
            return try {
                val pkg = root.packageName?.toString()?.trim().orEmpty().ifEmpty { lastWindowPackage.orEmpty() }
                val appName = if (pkg.isNotEmpty()) ScreenTimeHelper.resolveAppName(svc.packageManager, pkg) else "Écran"
                val redReason = com.sentinelcam.app.coach.CoachLiveTakeoverRedList.getRedListReason(pkg)
                if (redReason != null) {
                    return LiveUiSnapshot(pkg, appName, sw, sh, redReason, false, emptyList(), emptyList())
                }

                var hasPassword = false
                val elements = ArrayList<LiveUiElement>()
                val lines = LinkedHashSet<String>()
                val queue = ArrayDeque<AccessibilityNodeInfo>()
                queue.add(root)
                var visited = 0
                val rect = android.graphics.Rect()

                while (queue.isNotEmpty() && visited < 110) {
                    val node = queue.removeFirst()
                    visited++
                    try {
                        if (node.isPassword) {
                            hasPassword = true
                            break
                        }
                        val txt = node.text?.toString()?.trim().orEmpty()
                        val desc = node.contentDescription?.toString()?.trim().orEmpty()
                        val vid = node.viewIdResourceName?.toString().orEmpty()
                        val label = when {
                            txt.isNotEmpty() -> txt
                            desc.isNotEmpty() -> desc
                            else -> ""
                        }
                        if (label.length in 2..120) {
                            lines.add(label)
                        }

                        val forbidden = com.sentinelcam.app.coach.CoachLiveTakeoverRedList.isForbiddenButtonLabel(txt, desc, vid)
                        if (!forbidden && (node.isClickable || node.isEditable || node.isScrollable) && elements.size < 28) {
                            node.getBoundsInScreen(rect)
                            if (rect.width() >= 24 && rect.height() >= 24 && rect.centerY() in (sh / 14)..(sh * 13 / 14)) {
                                val cx = rect.centerX().toFloat().coerceIn(20f, sw - 20f)
                                val cy = rect.centerY().toFloat().coerceIn(80f, sh - 80f)
                                val safeLbl = label.take(48).ifEmpty {
                                    when {
                                        node.isEditable -> "[Champ texte]"
                                        node.isScrollable -> "[Liste scrollable]"
                                        else -> "[Bouton]"
                                    }
                                }
                                elements.add(
                                    LiveUiElement(
                                        idx = elements.size,
                                        label = safeLbl,
                                        centerXNorm = ((cx / sw) * 1000f).toInt().coerceIn(0, 1000),
                                        centerYNorm = ((cy / sh) * 1000f).toInt().coerceIn(0, 1000),
                                        centerXPx = cx,
                                        centerYPx = cy,
                                        clickable = node.isClickable,
                                        editable = node.isEditable,
                                        scrollable = node.isScrollable
                                    )
                                )
                            }
                        }

                        val childCount = node.childCount.coerceAtMost(24)
                        for (i in 0 until childCount) {
                            val ch = node.getChild(i)
                            if (ch != null) queue.add(ch)
                        }
                    } catch (_: Throwable) {
                    }
                }
                LiveUiSnapshot(
                    packageName = pkg,
                    appName = appName,
                    screenWidthPx = sw,
                    screenHeightPx = sh,
                    redListReason = null,
                    hasPasswordField = hasPassword,
                    elements = if (hasPassword) emptyList() else elements,
                    readableLines = if (hasPassword) emptyList() else lines.take(20)
                )
            } catch (_: Throwable) {
                null
            }
        }

        /** Executes a safe synthetic tap gesture at (xPx, yPx), blocked on Red-List packages. */
        fun dispatchSafeTap(xPx: Float, yPx: Float): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            val svc = activeInstance ?: return false
            val curPkg = lastWindowPackage.orEmpty()
            if (com.sentinelcam.app.coach.CoachLiveTakeoverRedList.isRedListedPackage(curPkg)) return false

            val dm = svc.resources.displayMetrics
            val safeX = xPx.coerceIn(24f, (dm.widthPixels - 24).coerceAtLeast(30).toFloat())
            val safeY = yPx.coerceIn(90f, (dm.heightPixels - 90).coerceAtLeast(100).toFloat())

            val path = android.graphics.Path().apply { moveTo(safeX, safeY) }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 65L)
            val gesture = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
            val latch = java.util.concurrent.CountDownLatch(1)
            var ok = false
            svc.mainHandler.post {
                try {
                    val dispatched = svc.dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                ok = true
                                latch.countDown()
                            }
                            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                ok = false
                                latch.countDown()
                            }
                        },
                        null
                    )
                    if (!dispatched) latch.countDown()
                } catch (_: Throwable) {
                    latch.countDown()
                }
            }
            try { latch.await(1_200L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
            return ok
        }

        /** Executes a safe synthetic swipe/scroll gesture, blocked on Red-List packages. */
        fun dispatchSafeSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 380L): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            val svc = activeInstance ?: return false
            val curPkg = lastWindowPackage.orEmpty()
            if (com.sentinelcam.app.coach.CoachLiveTakeoverRedList.isRedListedPackage(curPkg)) return false

            val dm = svc.resources.displayMetrics
            val maxW = (dm.widthPixels - 24).coerceAtLeast(40).toFloat()
            val maxH = (dm.heightPixels - 90).coerceAtLeast(120).toFloat()
            val sx1 = x1.coerceIn(24f, maxW)
            val sy1 = y1.coerceIn(90f, maxH)
            val sx2 = x2.coerceIn(24f, maxW)
            val sy2 = y2.coerceIn(90f, maxH)

            val path = android.graphics.Path().apply {
                moveTo(sx1, sy1)
                lineTo(sx2, sy2)
            }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(
                path,
                0L,
                durationMs.coerceIn(180L, 700L)
            )
            val gesture = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
            val latch = java.util.concurrent.CountDownLatch(1)
            var ok = false
            svc.mainHandler.post {
                try {
                    val dispatched = svc.dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                ok = true
                                latch.countDown()
                            }
                            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                                ok = false
                                latch.countDown()
                            }
                        },
                        null
                    )
                    if (!dispatched) latch.countDown()
                } catch (_: Throwable) {
                    latch.countDown()
                }
            }
            try { latch.await(1_600L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
            return ok
        }

        /**
         * Types text progressively into an editable field ONLY inside explicitly safe Notes / To-Do apps!
         * Physically refuses to type inside messaging, email, banking, password, or browser login fields.
         */
        fun performSafeTypeIntoEditableField(text: String, shouldContinue: () -> Boolean): Boolean {
            val svc = activeInstance ?: return false
            val root = try { svc.rootInActiveWindow } catch (_: Throwable) { null } ?: return false
            val pkg = root.packageName?.toString()?.trim().orEmpty()
            if (!com.sentinelcam.app.coach.CoachLiveTakeoverRedList.isSafeWritingPackage(pkg)) return false

            // Find a non-password editable node
            var target: AccessibilityNodeInfo? = null
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 80) {
                val n = queue.removeFirst()
                visited++
                try {
                    if (n.isPassword) return false
                    if (n.isEditable && target == null) {
                        target = n
                    }
                    for (i in 0 until n.childCount.coerceAtMost(20)) {
                        n.getChild(i)?.let { queue.add(it) }
                    }
                } catch (_: Throwable) {
                }
            }
            val editNode = target ?: return false
            try {
                editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } catch (_: Throwable) {
            }

            val existing = editNode.text?.toString().orEmpty()
            val prefix = if (existing.isNotBlank() && !existing.endsWith("\n")) "$existing\n\n" else existing
            val clean = text.trim().take(360)
            // Progressive chunk typing (looks live & natural inside the Notes app!)
            var i = 0
            val chunkSize = 3
            while (i < clean.length && shouldContinue()) {
                val nextEnd = (i + chunkSize).coerceAtMost(clean.length)
                val args = android.os.Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        prefix + clean.substring(0, nextEnd)
                    )
                }
                val setOk = try {
                    editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                } catch (_: Throwable) {
                    false
                }
                if (!setOk) return false
                i = nextEnd
                try { Thread.sleep(75L) } catch (_: Throwable) { break }
            }
            return true
        }

        fun performSafeGlobalAction(action: Int): Boolean {
            val svc = activeInstance ?: return false
            return try {
                svc.performGlobalAction(action)
            } catch (_: Throwable) {
                false
            }
        }

        fun disableServiceOnUnpair() {
            ReadOnlyScreenOverlay.hide()
            AccessibilityPinShieldOverlay.hide()
            com.sentinelcam.app.coach.CoachLiveTakeoverOverlay.hide()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    activeInstance?.disableSelf()
                }
            } catch (_: Throwable) {
            }
            activeInstance = null
        }
    }
}
