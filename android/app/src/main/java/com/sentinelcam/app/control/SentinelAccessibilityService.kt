@file:Suppress("DEPRECATION")

package com.sentinelcam.app.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.sentinelcam.app.receiver.KeepAliveReceiver
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService
import java.io.ByteArrayOutputStream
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
    @Volatile
    private var cachedPrefs: PortalPreferences? = null
    @Volatile
    private var cachedScStore: SelfControlStore? = null

    private fun obtainPrefs(): PortalPreferences? {
        cachedPrefs?.let { return it }
        return try {
            PortalPreferences(applicationContext).also { cachedPrefs = it }
        } catch (_: Throwable) {
            null
        }
    }

    private fun obtainScStore(): SelfControlStore? {
        cachedScStore?.let { return it }
        return try {
            SelfControlStore(applicationContext).also { cachedScStore = it }
        } catch (_: Throwable) {
            null
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        notifyConnectionChanged()
        reviveMainServiceIfNeeded()
        try {
            val prefs = obtainPrefs()
            if (prefs?.parentManaged == true) {
                // v35 + v75: Immediately arm Settings & Device Admin protection at 0 ms AND scan any
                // already-open Settings window (e.g. opened right after reboot before Accessibility bound!)
                prefs.settingsUnlockUntilMs = 0L
                ReadOnlyScreenOverlay.syncWithUntilMs(applicationContext, prefs.readOnlyUntilMs)
                inspectAllVisibleWindowsForTamper(System.currentTimeMillis())
                mainHandler.postDelayed({
                    inspectAllVisibleWindowsForTamper(System.currentTimeMillis())
                }, 350L)
            }
            val sc = obtainScStore()
            if (sc?.dnsVpnEnabled == true) {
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
                val sc = obtainScStore()
                if (sc?.dnsVpnEnabled == true) {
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
                    trackReelsSwipeIfApplicable(activePkg, now)
                }
            }
        }
    }

    private fun reviveMainServiceIfNeeded() {
        try {
            val prefs = obtainPrefs() ?: return
            val sc = obtainScStore()
            if ((prefs.onboardingCompleted || sc?.selfControlEnabled == true) && !prefs.userManuallyStopped) {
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
        val prefs = obtainPrefs() ?: return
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
        val txt = event.text.joinToString(" ").lowercase(Locale.FRENCH)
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
        val prefs = obtainPrefs() ?: return
        val sc = obtainScStore()
        val managedOrSelf = prefs.parentManaged || (sc?.selfControlEnabled == true)
        if (!managedOrSelf || prefs.getEffectiveFreeModeUntilMs(now) > now) return
        if (prefs.reelsSwipeLimit <= 0) return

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

        val prefs = obtainPrefs() ?: return
        val sc = obtainScStore()
        val managedOrSelf = prefs.parentManaged || (sc?.selfControlEnabled == true)
        if (!managedOrSelf || prefs.getEffectiveFreeModeUntilMs(now) > now) return
        if (prefs.reelsSwipeLimit <= 0) return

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
            launchShieldDirect(
                mode = AppBlockActivity.MODE_REELS,
                pkg = pkg,
                appName = ScreenTimeHelper.resolveAppName(packageManager, pkg),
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
        val prefs = obtainPrefs() ?: return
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
        val prefs = obtainPrefs() ?: return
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
        val prefs = obtainPrefs() ?: return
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
                        prefs.appendSecurityEvent(
                            kind = "bypass",
                            title = "Navigation privée bloquée",
                            detail = "Onglet incognito détecté et fermé dans ${ScreenTimeHelper.resolveAppName(packageManager, pkg)}."
                        )
                        CameraForegroundService.notifySecurityEventExternal()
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
        // v75.0: Block Android Settings & OEM Security/System settings behind Admin PIN (never locks normal apps!),
        // except during timed Parent Free Mode or a verified AdminHub OTA self-update window.
        val inFreeMode = prefs.getEffectiveFreeModeUntilMs(now) > now
        if (prefs.parentManaged && !inFreeMode && ScreenTimeHelper.isSettingsControlPackage(lower)) {
            if (!com.sentinelcam.app.service.AppUpdateHelper.isSelfUpdateWindowActive(now)) {
                ejectAndRequirePin(prefs, pkg, "Réglages protégés", now)
                return true
            }
        }

        val screenText = collectCompactTextFromRoot(root, maxNodes = 220)
        if (screenText.isEmpty()) return false

        val targetsSentinel = mentionsManagedApp(screenText)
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

        // 3) PackageInstaller: ALWAYS block uninstalling AdminHub, while allowing verified AdminHub UPDATES
        //    (Android OS mathematically enforces matching RSA signing certificate + >= versionCode on updates!)
        if (lower.contains("packageinstaller") || com.sentinelcam.app.service.AppUpdateHelper.isPackageInstallerPkg(lower)) {
            if (targetsSentinel) {
                val isUninstallScreen = clsLower.contains("uninstall") ||
                    screenText.contains("désinstaller") ||
                    screenText.contains("uninstall") ||
                    screenText.contains("supprimer") ||
                    screenText.contains("remove") ||
                    screenText.contains("effacer")
                val isUpdateInstallScreen = !isUninstallScreen && (
                    com.sentinelcam.app.service.AppUpdateHelper.isSelfUpdateWindowActive(now) ||
                        clsLower.contains("install") ||
                        screenText.contains("mettre à jour") ||
                        screenText.contains("mise à jour") ||
                        screenText.contains("installer") ||
                        screenText.contains("update") ||
                        screenText.contains("install") ||
                        screenText.contains("mise à niveau")
                    )
                if (isUpdateInstallScreen) {
                    return false
                }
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
            // Allow "Install unknown apps" toggle ONLY during a verified self-update permission grant window
            if (com.sentinelcam.app.service.AppUpdateHelper.isSelfUpdateWindowActive(now) &&
                (clsLower.contains("external") ||
                    clsLower.contains("unknown") ||
                    screenText.contains("sources inconnues") ||
                    screenText.contains("applis inconnues") ||
                    screenText.contains("unknown apps"))
            ) {
                return false
            }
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
        ScreenTimeHelper.isSettingsControlPackage(lower) ||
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
            val prefs = obtainPrefs() ?: return super.onUnbind(intent)
            val sc = obtainScStore()
            val now = System.currentTimeMillis()
            val protectedNow = prefs.parentManaged && prefs.settingsUnlockUntilMs <= now
            if (protectedNow) {
                ScreenTimeHelper.lockScreenNow(applicationContext)
                prefs.appendSecurityEvent(
                    kind = "intruder",
                    title = "Service d’accessibilité désactivé !",
                    detail = "La protection écran a été coupée sans autorisation — verrouillage renforcé activé."
                )
                sc?.notifyPartnerIfConfigured(
                    "Service d’accessibilité désactivé",
                    "La protection Accessibilité a été coupée sous Pacte scellé."
                )
                CameraForegroundService.reportAdminPinIntrusion(applicationContext, 1, "Accessibilité désactivée")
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

        @Volatile
        private var lastCachedFrameBytes: ByteArray? = null
        @Volatile
        private var lastCachedFrameB64: String? = null
        @Volatile
        private var lastCachedFrameMime: String = "image/webp"
        @Volatile
        private var lastCachedFrameHash: Long = 0L
        @Volatile
        private var lastCachedFrameW: Int = 0
        @Volatile
        private var lastCachedFrameH: Int = 0
        @Volatile
        private var lastCachedFrameAtMs: Long = 0L
        @Volatile
        private var lastRemoteGestureAtMs: Long = 0L
        @Volatile
        private var pendingRemoteCaptureRunnable: Runnable? = null
        @Volatile
        var remoteKeepAwakeEnabled: Boolean = false
            private set

        @Volatile
        private var lastRemoteWakeAcquireMs: Long = 0L
        @Volatile
        private var cachedBrightnessPct: Int = 50
        @Volatile
        private var cachedRotationMode: String = "auto"
        @Volatile
        private var cachedKeyguardLocked: Boolean = false
        @Volatile
        private var lastDisplayMetaReadMs: Long = 0L

        private const val OS_MIN_SCREENSHOT_INTERVAL_MS = 1_005L

        fun msUntilNextScreenshot(): Long {
            val elapsed = System.currentTimeMillis() - lastScreenshotAtMs
            return (OS_MIN_SCREENSHOT_INTERVAL_MS - elapsed).coerceAtLeast(0L)
        }

        fun invalidateDisplayMetaCache() {
            lastDisplayMetaReadMs = 0L
        }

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

        private fun isDeviceScreenInteractive(context: Context): Boolean {
            return try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isInteractive ?: true
            } catch (_: Throwable) {
                true
            }
        }

        private fun captureScreenBitmapWithError(
            maxWidth: Int = 540,
            minIntervalMs: Long = OS_MIN_SCREENSHOT_INTERVAL_MS,
            onResult: (bitmap: Bitmap?, errorCode: Int, errorMsg: String?) -> Unit
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                onResult(null, -1, "Aperçu silencieux requis Android 11+ ou autorisez le Flux HD.")
                return
            }
            val svc = activeInstance
            if (svc == null) {
                onResult(null, -2, "Service d’accessibilité inactif sur l’appareil.")
                return
            }
            if (!isDeviceScreenInteractive(svc)) {
                onResult(null, -3, "Écran du téléphone éteint — cliquez sur « Réveiller » pour l’allumer.")
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastScreenshotAtMs < minIntervalMs) {
                onResult(null, ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT, null)
                return
            }
            if (!captureInFlight.compareAndSet(false, true)) {
                onResult(null, ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT, null)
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
                            var copyError: String? = null
                            try {
                                val buffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace
                                // CRITICAL: Keep HardwareBuffer open UNTIL AFTER hwBmp.copy() completes!
                                try {
                                    hwBmp = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                    if (hwBmp != null) {
                                        softBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false)
                                    } else {
                                        copyError = "Impossible d’envelopper le tampon écran."
                                    }
                                } finally {
                                    try { hwBmp?.recycle() } catch (_: Throwable) {}
                                    hwBmp = null
                                    try { buffer.close() } catch (_: Throwable) {}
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
                                } else if (copyError == null) {
                                    copyError = "Conversion image écran impossible."
                                }
                            } catch (t: Throwable) {
                                copyError = "Erreur capture : ${t.javaClass.simpleName}"
                                try { hwBmp?.recycle() } catch (_: Throwable) {}
                                try { softBmp?.recycle() } catch (_: Throwable) {}
                                try { finalBmp?.recycle() } catch (_: Throwable) {}
                                finalBmp = null
                            } finally {
                                captureInFlight.set(false)
                            }
                            onResult(finalBmp, if (finalBmp != null) 0 else -4, copyError)
                        }

                        override fun onFailure(errorCode: Int) {
                            captureInFlight.set(false)
                            if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                                // NEVER overwrite lastScreenshotAtMs with now() — no screenshot was taken!
                                // Push a tiny 160 ms safety floor so retry succeeds right when OS cooldown lifts.
                                val minNextFloor = System.currentTimeMillis() - OS_MIN_SCREENSHOT_INTERVAL_MS + 160L
                                if (lastScreenshotAtMs < minNextFloor) {
                                    lastScreenshotAtMs = minNextFloor
                                }
                                onResult(null, errorCode, null)
                                return
                            }
                            val msg = when (errorCode) {
                                ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                                    "Autorisation capture non chargée (code 2) : désactivez puis réactivez le service d’accessibilité AdminHub une fois dans les Paramètres."
                                6 -> // ERROR_TAKE_SCREENSHOT_SECURE_WINDOW (API 34+)
                                    "Application protégée par Android (FLAG_SECURE) — les clics et touches Retour/Accueil restent actifs."
                                ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR ->
                                    if (!isDeviceScreenInteractive(svc)) {
                                        "Écran du téléphone éteint — cliquez sur « Réveiller » pour l’allumer."
                                    } else {
                                        "Capture en transition (code 1) — nouvelle tentative automatique…"
                                    }
                                ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY,
                                ERROR_TAKE_SCREENSHOT_INVALID_WINDOW ->
                                    "Transition d’écran en cours (code $errorCode)…"
                                else ->
                                    "Capture momentanément indisponible (code $errorCode)."
                            }
                            onResult(null, errorCode, msg)
                        }
                    }
                )
            } catch (t: Throwable) {
                captureInFlight.set(false)
                onResult(null, -5, "Exception capture : ${t.message ?: t.javaClass.simpleName}")
            }
        }

        fun captureScreenBitmap(
            maxWidth: Int = 540,
            minIntervalMs: Long = OS_MIN_SCREENSHOT_INTERVAL_MS,
            onResult: (Bitmap?) -> Unit
        ) {
            captureScreenBitmapWithError(maxWidth = maxWidth, minIntervalMs = minIntervalMs) { bmp, _, _ ->
                onResult(bmp)
            }
        }

        /** Fast 14x14 pixel-grid FNV-1a perceptual hash (~0.08 ms) catches tiny UI/typing/toggle changes while skipping truly static frames. */
        private fun computeFastFrameHash(bmp: Bitmap): Long {
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return 0L
            var hash = -3750763034362895579L // FNV offset basis
            hash = (hash xor w.toLong()) * 1099511628211L
            hash = (hash xor h.toLong()) * 1099511628211L
            val grid = 14
            val stepX = (w / (grid + 1)).coerceAtLeast(1)
            val stepY = (h / (grid + 1)).coerceAtLeast(1)
            for (gy in 1..grid) {
                val py = (gy * stepY).coerceAtMost(h - 1)
                for (gx in 1..grid) {
                    val px = (gx * stepX).coerceAtMost(w - 1)
                    val argb = bmp.getPixel(px, py)
                    // Quantize 5-bit per channel so minor compression jitter doesn't break match
                    val q = (argb and 0xF8F8F8).toLong()
                    hash = (hash xor q) * 1099511628211L
                }
            }
            return if (hash == 0L) 1L else hash
        }

        data class RemoteFrameResult(
            val rawBytes: ByteArray? = null,
            val base64: String? = null,
            val mimeType: String = "image/webp",
            val width: Int = 0,
            val height: Int = 0,
            val frameHash: Long = 0L,
            val unchanged: Boolean = false,
            val error: String? = null
        )

        fun captureRemotePreviewJpeg(
            maxWidth: Int = 640,
            quality: Int = 66,
            clientLastHash: Long = 0L,
            forceFresh: Boolean = false,
            needBase64: Boolean = true,
            retryDepth: Int = 0,
            onResult: (RemoteFrameResult) -> Unit
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                onResult(RemoteFrameResult(error = "Aperçu silencieux requis Android 11+ ou autorisez le partage d’écran."))
                return
            }
            val svc = activeInstance
            if (svc == null) {
                onResult(RemoteFrameResult(error = "Service d’accessibilité inactif sur l’appareil."))
                return
            }
            if (!isDeviceScreenInteractive(svc)) {
                onResult(RemoteFrameResult(error = "Écran du téléphone éteint — cliquez sur « Réveiller » pour l’allumer."))
                return
            }

            val now = System.currentTimeMillis()
            val elapsed = now - lastScreenshotAtMs
            val cacheInvalidatedByGesture = forceFresh || lastRemoteGestureAtMs > lastCachedFrameAtMs
            if (captureInFlight.get() || elapsed < OS_MIN_SCREENSHOT_INTERVAL_MS) {
                val cachedBytes = lastCachedFrameBytes
                if (!cacheInvalidatedByGesture && cachedBytes != null && now - lastCachedFrameAtMs < 2_200L && retryDepth == 0) {
                    if (clientLastHash != 0L && clientLastHash == lastCachedFrameHash) {
                        onResult(
                            RemoteFrameResult(
                                mimeType = lastCachedFrameMime,
                                width = lastCachedFrameW,
                                height = lastCachedFrameH,
                                frameHash = lastCachedFrameHash,
                                unchanged = true
                            )
                        )
                    } else {
                        val b64 = if (needBase64) {
                            lastCachedFrameB64 ?: Base64.encodeToString(cachedBytes, Base64.NO_WRAP).also { lastCachedFrameB64 = it }
                        } else null
                        onResult(
                            RemoteFrameResult(
                                rawBytes = cachedBytes,
                                base64 = b64,
                                mimeType = lastCachedFrameMime,
                                width = lastCachedFrameW,
                                height = lastCachedFrameH,
                                frameHash = lastCachedFrameHash
                            )
                        )
                    }
                    return
                }
                if (retryDepth == 0) {
                    val waitMs = (OS_MIN_SCREENSHOT_INTERVAL_MS - elapsed).coerceIn(50L, 1_015L)
                    pendingRemoteCaptureRunnable?.let { svc.mainHandler.removeCallbacks(it) }
                    val r = Runnable {
                        pendingRemoteCaptureRunnable = null
                        captureRemotePreviewJpeg(maxWidth, quality, clientLastHash, forceFresh, needBase64, 1, onResult)
                    }
                    pendingRemoteCaptureRunnable = r
                    svc.mainHandler.postDelayed(r, waitMs)
                    return
                }
            }

            captureScreenBitmapWithError(
                maxWidth = maxWidth,
                minIntervalMs = OS_MIN_SCREENSHOT_INTERVAL_MS
            ) { bmp, errorCode, errMsg ->
                if (bmp == null) {
                    if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                        val cachedBytes = lastCachedFrameBytes
                        if (!cacheInvalidatedByGesture && cachedBytes != null) {
                            if (clientLastHash != 0L && clientLastHash == lastCachedFrameHash) {
                                onResult(
                                    RemoteFrameResult(
                                        mimeType = lastCachedFrameMime,
                                        width = lastCachedFrameW,
                                        height = lastCachedFrameH,
                                        frameHash = lastCachedFrameHash,
                                        unchanged = true
                                    )
                                )
                            } else {
                                val b64 = if (needBase64) {
                                    lastCachedFrameB64 ?: Base64.encodeToString(cachedBytes, Base64.NO_WRAP).also { lastCachedFrameB64 = it }
                                } else null
                                onResult(
                                    RemoteFrameResult(
                                        rawBytes = cachedBytes,
                                        base64 = b64,
                                        mimeType = lastCachedFrameMime,
                                        width = lastCachedFrameW,
                                        height = lastCachedFrameH,
                                        frameHash = lastCachedFrameHash
                                    )
                                )
                            }
                        } else if (retryDepth == 0) {
                            svc.mainHandler.postDelayed({
                                captureRemotePreviewJpeg(maxWidth, quality, clientLastHash, forceFresh, needBase64, 1, onResult)
                            }, 200L)
                        } else {
                            onResult(RemoteFrameResult())
                        }
                        return@captureScreenBitmapWithError
                    }
                    onResult(RemoteFrameResult(error = errMsg ?: "Capture indisponible (code $errorCode)."))
                    return@captureScreenBitmapWithError
                }
                try {
                    val w = bmp.width
                    val h = bmp.height
                    val hash = computeFastFrameHash(bmp)
                    if (!forceFresh && clientLastHash != 0L && hash == clientLastHash) {
                        lastCachedFrameAtMs = System.currentTimeMillis()
                        onResult(
                            RemoteFrameResult(
                                mimeType = lastCachedFrameMime,
                                width = w,
                                height = h,
                                frameHash = hash,
                                unchanged = true
                            )
                        )
                        return@captureScreenBitmapWithError
                    }
                    val out = ByteArrayOutputStream(24_000)
                    val qClamped = quality.coerceIn(42, 86)
                    // SIMD libjpeg-turbo JPEG encodes in ~12-25ms vs ~180-350ms for CPU WEBP_LOSSY!
                    bmp.compress(Bitmap.CompressFormat.JPEG, qClamped, out)
                    val mime = "image/jpeg"
                    val raw = out.toByteArray()
                    val b64 = if (needBase64) Base64.encodeToString(raw, Base64.NO_WRAP) else null
                    lastCachedFrameBytes = raw
                    lastCachedFrameB64 = b64
                    lastCachedFrameMime = mime
                    lastCachedFrameHash = hash
                    lastCachedFrameW = w
                    lastCachedFrameH = h
                    lastCachedFrameAtMs = System.currentTimeMillis()
                    onResult(
                        RemoteFrameResult(
                            rawBytes = raw,
                            base64 = b64,
                            mimeType = mime,
                            width = w,
                            height = h,
                            frameHash = hash
                        )
                    )
                } catch (t: Throwable) {
                    onResult(RemoteFrameResult(error = t.message))
                } finally {
                    try { bmp.recycle() } catch (_: Throwable) {}
                }
            }
        }

        @Volatile
        private var remoteWakeLock: PowerManager.WakeLock? = null

        fun isDeviceKeyguardLocked(context: Context): Boolean {
            refreshDisplayMetaIfStale(context)
            return cachedKeyguardLocked
        }

        private fun refreshDisplayMetaIfStale(context: Context) {
            val now = System.currentTimeMillis()
            if (now - lastDisplayMetaReadMs < 2_200L) return
            lastDisplayMetaReadMs = now
            try {
                val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                cachedKeyguardLocked = km?.isKeyguardLocked == true
            } catch (_: Throwable) {
            }
            try {
                val v = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                cachedBrightnessPct = ((v.coerceIn(1, 255) * 100) / 255).coerceIn(1, 100)
            } catch (_: Throwable) {
            }
            try {
                val auto = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
                cachedRotationMode = if (auto == 1) {
                    "auto"
                } else {
                    val rot = Settings.System.getInt(context.contentResolver, Settings.System.USER_ROTATION, 0)
                    if (rot == 1 || rot == 3) "landscape" else "portrait"
                }
            } catch (_: Throwable) {
            }
        }

        private fun releaseRemoteWakeLockOnly() {
            try {
                val wl = remoteWakeLock
                remoteWakeLock = null
                if (wl != null && wl.isHeld) {
                    wl.release()
                }
            } catch (_: Throwable) {
            }
        }

        fun acquireRemoteScreenWake(context: Context, durationMs: Long = 90_000L): Boolean {
            return try {
                val now = System.currentTimeMillis()
                val existing = remoteWakeLock
                if (existing != null && existing.isHeld && (now - lastRemoteWakeAcquireMs) < 25_000L) {
                    return true
                }
                releaseRemoteWakeLockOnly()
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "AdminHub:RemoteWake"
                )
                wl.setReferenceCounted(false)
                wl.acquire(durationMs.coerceIn(5_000L, 120_000L))
                remoteWakeLock = wl
                lastRemoteWakeAcquireMs = now
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun releaseRemoteScreenWake() {
            remoteKeepAwakeEnabled = false
            lastRemoteWakeAcquireMs = 0L
            releaseRemoteWakeLockOnly()
        }

        fun getCurrentBrightnessPct(context: Context): Int {
            refreshDisplayMetaIfStale(context)
            return cachedBrightnessPct
        }

        fun getCurrentRotationMode(context: Context): String {
            refreshDisplayMetaIfStale(context)
            return cachedRotationMode
        }

        fun readClipboardDirect(): Pair<String, String?> {
            val svc = activeInstance ?: return Pair("", "Service d’accessibilité inactif.")
            return try {
                val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip
                val clipText = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0)?.coerceToText(svc)?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
                if (clipText.isEmpty()) {
                    Pair("", "Presse-papiers vide ou protégé en arrière-plan par Android.")
                } else {
                    Pair(clipText.take(2_000), null)
                }
            } catch (t: Throwable) {
                Pair("", "Lecture presse-papiers bloquée : ${t.message}")
            }
        }

        /**
         * Inspects visible interactive Accessibility nodes (clickable, editable, scrollable) with normalized [0..1]
         * screen coordinates. Works EVEN on FLAG_SECURE windows (redacting all password fields for safety).
         */
        fun inspectVisibleUiTree(): Triple<String, String, org.json.JSONArray> {
            val svc = activeInstance ?: return Triple("", "", org.json.JSONArray())
            val (screenW, screenH) = readRealDisplaySize(svc)
            val arr = org.json.JSONArray()
            val seenBounds = HashSet<String>()
            val pkg = lastWindowPackage.orEmpty()
            val appName = if (pkg.isNotEmpty()) {
                try { ScreenTimeHelper.resolveAppName(svc.packageManager, pkg) } catch (_: Throwable) { pkg }
            } else {
                ""
            }
            val roots = ArrayList<AccessibilityNodeInfo>()
            try {
                svc.windows?.forEach { w ->
                    if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                        w.type == AccessibilityWindowInfo.TYPE_SYSTEM ||
                        w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                    ) {
                        w.root?.let { roots.add(it) }
                    }
                }
                if (roots.isEmpty()) svc.rootInActiveWindow?.let { roots.add(it) }

                val rect = android.graphics.Rect()
                for (r in roots) {
                    val queue = ArrayDeque<AccessibilityNodeInfo>()
                    queue.add(r)
                    var visited = 0
                    while (queue.isNotEmpty() && visited < 260 && arr.length() < 48) {
                        val n = queue.removeFirst()
                        visited++
                        try {
                            if (n.isVisibleToUser) {
                                val interactive = n.isClickable || n.isEditable || n.isCheckable || n.isLongClickable
                                val rawText = if (n.isPassword) {
                                    "•••"
                                } else {
                                    val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.hintText?.toString().orEmpty() else ""
                                    val txt = n.text?.toString()?.trim().orEmpty()
                                    val desc = n.contentDescription?.toString()?.trim().orEmpty()
                                    when {
                                        txt.isNotEmpty() -> txt
                                        desc.isNotEmpty() -> desc
                                        hint.isNotEmpty() -> hint
                                        else -> ""
                                    }
                                }
                                if (interactive || (rawText.isNotEmpty() && rawText.length <= 42)) {
                                    n.getBoundsInScreen(rect)
                                    val rw = rect.width()
                                    val rh = rect.height()
                                    if (rw >= 24 && rh >= 24 && rect.right > 0 && rect.bottom > 0 &&
                                        rect.left < screenW && rect.top < screenH &&
                                        !(rw > screenW * 0.96f && rh > screenH * 0.92f)
                                    ) {
                                        val nx = (rect.left.toFloat() / screenW.toFloat()).coerceIn(0f, 1f)
                                        val ny = (rect.top.toFloat() / screenH.toFloat()).coerceIn(0f, 1f)
                                        val nw = (rw.toFloat() / screenW.toFloat()).coerceIn(0.02f, 1f - nx)
                                        val nh = (rh.toFloat() / screenH.toFloat()).coerceIn(0.015f, 1f - ny)
                                        val bKey = "${(nx * 25).toInt()}_${(ny * 25).toInt()}_${(nw * 20).toInt()}_${(nh * 20).toInt()}"
                                        if (interactive && seenBounds.add(bKey)) {
                                            val lbl = rawText.ifEmpty {
                                                n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.take(22) ?: ""
                                            }
                                            if (lbl.isNotEmpty() || n.isEditable) {
                                                arr.put(org.json.JSONObject().apply {
                                                    put("label", lbl.ifEmpty { "Champ" }.take(38))
                                                    put("x", (nx * 1000).toInt() / 1000.0)
                                                    put("y", (ny * 1000).toInt() / 1000.0)
                                                    put("w", (nw * 1000).toInt() / 1000.0)
                                                    put("h", (nh * 1000).toInt() / 1000.0)
                                                    if (n.isClickable) put("clickable", true)
                                                    if (n.isEditable) put("editable", true)
                                                    if (n.isScrollable) put("scrollable", true)
                                                    if (n.isCheckable && n.isChecked) put("checked", true)
                                                })
                                            }
                                        }
                                    }
                                }
                            }
                            val cc = n.childCount.coerceAtMost(28)
                            for (i in 0 until cc) {
                                n.getChild(i)?.let { queue.addLast(it) }
                            }
                        } catch (_: Throwable) {
                        } finally {
                            if (n !== r) try { @Suppress("DEPRECATION") n.recycle() } catch (_: Throwable) {}
                        }
                    }
                    while (queue.isNotEmpty()) {
                        val rem = queue.removeFirst()
                        if (rem !== r) try { @Suppress("DEPRECATION") rem.recycle() } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {
            } finally {
                for (r in roots) {
                    try { @Suppress("DEPRECATION") r.recycle() } catch (_: Throwable) {}
                }
            }
            return Triple(appName, pkg, arr)
        }

        private fun readEditableRealText(node: AccessibilityNodeInfo): String {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
                return ""
            }
            return node.text?.toString().orEmpty()
        }

        private fun dispatchGestureWithPassthrough(
            svc: SentinelAccessibilityService,
            gesture: GestureDescription,
            totalDurationMs: Long
        ) {
            ReadOnlyScreenOverlay.runWithGesturePassthrough(totalDurationMs) { onDone ->
                val dispatched = try {
                    svc.dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                onDone()
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                onDone()
                            }
                        },
                        null
                    )
                } catch (_: Throwable) {
                    false
                }
                if (!dispatched) {
                    onDone()
                }
            }
        }

        private fun locateLockPatternBounds(svc: SentinelAccessibilityService): android.graphics.Rect? {
            val roots = ArrayList<AccessibilityNodeInfo>()
            try {
                svc.windows?.forEach { w -> w.root?.let { roots.add(it) } }
                if (roots.isEmpty()) svc.rootInActiveWindow?.let { roots.add(it) }
                for (r in roots) {
                    val found = findNodeMatchingPredicate(r) { node ->
                        if (!node.isVisibleToUser) return@findNodeMatchingPredicate false
                        val cls = node.className?.toString()?.lowercase(Locale.US).orEmpty()
                        val resId = node.viewIdResourceName?.lowercase(Locale.US).orEmpty()
                        cls.contains("lockpatternview") ||
                            resId.contains("lockpatternview") ||
                            resId.contains("lock_pattern") ||
                            resId.contains("pattern_view")
                    }
                    if (found != null) {
                        val rect = android.graphics.Rect()
                        found.getBoundsInScreen(rect)
                        try { @Suppress("DEPRECATION") found.recycle() } catch (_: Throwable) {}
                        if (rect.width() >= 180 && rect.height() >= 180) {
                            return rect
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                for (r in roots) {
                    try { @Suppress("DEPRECATION") r.recycle() } catch (_: Throwable) {}
                }
            }
            return null
        }

        fun performRemoteControlAction(
            action: String,
            normX: Float = 0.5f,
            normY: Float = 0.5f,
            normX2: Float = 0.5f,
            normY2: Float = 0.5f,
            durationMs: Long = 60L,
            text: String = "",
            points: List<Pair<Float, Float>> = emptyList(),
            scale: Float = 0.34f,
            enabled: Boolean = false,
            value: Int = 50,
            mode: String = "",
            packageName: String = ""
        ): Pair<Boolean, String?> {
            val svc = activeInstance
                ?: return Pair(false, "Activez le Service d’accessibilité sur l’appareil pour utiliser la télécommande.")

            lastRemoteGestureAtMs = System.currentTimeMillis()
            if (remoteKeepAwakeEnabled && action != "lock" && action != "set_keep_awake") {
                acquireRemoteScreenWake(svc, 120_000L)
            }
            when (action) {
                "set_keep_awake" -> {
                    remoteKeepAwakeEnabled = enabled
                    if (enabled) {
                        acquireRemoteScreenWake(svc, 120_000L)
                        return Pair(true, "Écran maintenu éveillé pendant le contrôle.")
                    } else {
                        releaseRemoteScreenWake()
                        return Pair(true, "Veille écran normale rétablie.")
                    }
                }
                "wake_screen" -> {
                    val ok = acquireRemoteScreenWake(svc, 120_000L)
                    return if (ok) Pair(true, null) else Pair(false, "Réveil écran impossible.")
                }
                "wake_and_curtain" -> {
                    val ok = acquireRemoteScreenWake(svc, 120_000L)
                    ReadOnlyScreenOverlay.setRemoteCurtainDimmed(svc.applicationContext, true)
                    return if (ok) {
                        Pair(true, "Écran réveillé en Mode Rideau (luminosité minimale).")
                    } else {
                        Pair(false, "Réveil écran impossible.")
                    }
                }
                "set_brightness" -> {
                    val appCtx = svc.applicationContext
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(appCtx)) {
                        return Pair(false, "Autorisez « Luminosité & paramètres système » sur l’appareil.")
                    }
                    return try {
                        val pct = value.coerceIn(1, 100)
                        val raw = ((pct * 255) / 100).coerceIn(1, 255)
                        val cr = appCtx.contentResolver
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, raw)
                        Pair(true, "Luminosité réglée à $pct %.")
                    } catch (t: Throwable) {
                        Pair(false, "Réglage luminosité impossible : ${t.message}")
                    }
                }
                "set_rotation" -> {
                    val appCtx = svc.applicationContext
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(appCtx)) {
                        return Pair(false, "Autorisez « Luminosité & paramètres système » pour contrôler la rotation.")
                    }
                    return try {
                        val cr = appCtx.contentResolver
                        when (mode.lowercase(Locale.US)) {
                            "portrait" -> {
                                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                                Settings.System.putInt(cr, Settings.System.USER_ROTATION, 0)
                                Pair(true, "Orientation verrouillée en Portrait.")
                            }
                            "landscape" -> {
                                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                                Settings.System.putInt(cr, Settings.System.USER_ROTATION, 1)
                                Pair(true, "Orientation verrouillée en Paysage.")
                            }
                            else -> {
                                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1)
                                Pair(true, "Rotation automatique activée.")
                            }
                        }
                    } catch (t: Throwable) {
                        Pair(false, "Rotation impossible : ${t.message}")
                    }
                }
                "launch_app" -> {
                    val pkg = packageName.trim().ifEmpty { text.trim() }
                    if (pkg.isEmpty()) return Pair(false, "Application non précisée.")
                    return try {
                        val intent = svc.packageManager.getLaunchIntentForPackage(pkg)
                            ?: return Pair(false, "Application introuvable ($pkg).")
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        svc.startActivity(intent)
                        val appLabel = ScreenTimeHelper.resolveAppName(svc.packageManager, pkg)
                        Pair(true, "Ouverture de $appLabel…")
                    } catch (t: Throwable) {
                        Pair(false, "Lancement impossible : ${t.message}")
                    }
                }
                "show_pointer" -> {
                    ReadOnlyScreenOverlay.showRemoteLaserPointer(svc.applicationContext, normX, normY)
                    return Pair(true, null)
                }
                "unlock_pattern" -> {
                    val seq = text.filter { it in '1'..'9' }.toList().distinct()
                    if (seq.size < 4) {
                        return Pair(false, "Schéma invalide (4 points minimum entre 1 et 9).")
                    }
                    acquireRemoteScreenWake(svc, 120_000L)
                    if (!isDeviceKeyguardLocked(svc)) {
                        return Pair(true, "Écran déjà déverrouillé.")
                    }
                    Thread {
                        try {
                            Thread.sleep(280L)
                            performRemoteControlAction(action = "swipe_unlock")
                            Thread.sleep(580L)
                            val (sw, sh) = readRealDisplaySize(svc)
                            val bounds = locateLockPatternBounds(svc)
                            val left = bounds?.left?.toFloat() ?: (sw * 0.14f)
                            val top = bounds?.top?.toFloat() ?: (sh * 0.48f)
                            val width = bounds?.width()?.toFloat() ?: (sw * 0.72f)
                            val height = bounds?.height()?.toFloat() ?: (sw * 0.72f)
                            val patPts = seq.map { ch ->
                                val idx = ch - '1'
                                val col = idx % 3
                                val row = idx / 3
                                val px = left + width * ((col + 0.5f) / 3f)
                                val py = top + height * ((row + 0.5f) / 3f)
                                Pair((px / sw.toFloat()).coerceIn(0.02f, 0.98f), (py / sh.toFloat()).coerceIn(0.02f, 0.98f))
                            }
                            performRemoteControlAction(
                                action = "path_gesture",
                                points = patPts,
                                durationMs = (seq.size * 115L).coerceIn(420L, 1_150L)
                            )
                        } catch (_: Throwable) {
                        }
                    }.start()
                    return Pair(true, "Tracé du schéma de déverrouillage en cours…")
                }
                "unlock_pin" -> {
                    val pinDigits = text.filter { it.isDigit() }.take(12)
                    if (pinDigits.length < 4) {
                        return Pair(false, "Code PIN de déverrouillage invalide (4 chiffres minimum).")
                    }
                    acquireRemoteScreenWake(svc, 120_000L)
                    if (!isDeviceKeyguardLocked(svc)) {
                        return Pair(true, "Écran déjà déverrouillé.")
                    }
                    Thread {
                        try {
                            Thread.sleep(280L)
                            // 1) Swipe up to reveal the OEM PIN keypad
                            performRemoteControlAction(action = "swipe_unlock")
                            Thread.sleep(560L)
                            // 2) Tap each PIN digit via live Accessibility node tree (resolution & OEM independent)
                            for (ch in pinDigits) {
                                clickKeyguardButton(svc, ch.toString())
                                Thread.sleep(135L)
                            }
                            // 3) Click Confirm/Enter if keypad doesn't auto-submit
                            Thread.sleep(160L)
                            if (isDeviceKeyguardLocked(svc)) {
                                clickKeyguardConfirm(svc)
                            }
                        } catch (_: Throwable) {
                        }
                    }.start()
                    return Pair(true, "Déverrouillage assisté en cours…")
                }
                "back" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_BACK)
                    return Pair(true, null)
                }
                "home" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_HOME)
                    return Pair(true, null)
                }
                "recents" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_RECENTS)
                    return Pair(true, null)
                }
                "notifications" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                    return Pair(true, null)
                }
                "quick_settings" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                    return Pair(true, null)
                }
                "dismiss_shade" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        svc.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                    } else {
                        svc.performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    return Pair(true, null)
                }
                "power_dialog" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                    return Pair(true, null)
                }
                "split_screen" -> {
                    svc.performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                    return Pair(true, null)
                }
                "take_system_screenshot" -> {
                    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        svc.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                        Pair(true, "Capture d’écran enregistrée sur l’appareil.")
                    } else {
                        Pair(false, "Capture système requiert Android 9+.")
                    }
                }
                "lock" -> {
                    releaseRemoteScreenWake()
                    ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(svc.applicationContext)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                        return Pair(true, "Écran verrouillé et mis en veille.")
                    }
                    return ScreenTimeHelper.lockScreenNow(svc.applicationContext)
                }
                "media_play_pause", "media_next", "media_prev" -> {
                    return try {
                        val am = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        val keyCode = when (action) {
                            "media_next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                            "media_prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        }
                        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                        Pair(true, null)
                    } catch (t: Throwable) {
                        Pair(false, "Contrôle média indisponible : ${t.message}")
                    }
                }
                "volume_up", "volume_down", "volume_mute" -> {
                    return try {
                        val am = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        when (action) {
                            "volume_up" -> am.adjustStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                AudioManager.ADJUST_RAISE,
                                AudioManager.FLAG_SHOW_UI
                            )
                            "volume_down" -> am.adjustStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                AudioManager.ADJUST_LOWER,
                                AudioManager.FLAG_SHOW_UI
                            )
                            "volume_mute" -> {
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                                am.setStreamVolume(AudioManager.STREAM_RING, 0, 0)
                                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
                            }
                        }
                        Pair(true, null)
                    } catch (t: Throwable) {
                        Pair(false, "Réglage volume impossible : ${t.message}")
                    }
                }
                "open_url" -> {
                    val trimmed = text.trim()
                    val candidate = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                        trimmed
                    } else if (trimmed.contains('.') && !trimmed.contains("://") && !trimmed.contains(' ')) {
                        "https://$trimmed"
                    } else {
                        ""
                    }
                    val parsed = try { Uri.parse(candidate) } catch (_: Throwable) { null }
                    val scheme = parsed?.scheme?.lowercase(Locale.US).orEmpty()
                    if (parsed == null || (scheme != "http" && scheme != "https") || parsed.host.isNullOrBlank()) {
                        return Pair(false, "URL invalide (seuls http:// et https:// sont autorisés).")
                    }
                    return try {
                        val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        svc.startActivity(intent)
                        Pair(true, "Lien ouvert : ${parsed.host}")
                    } catch (t: Throwable) {
                        Pair(false, "Impossible d’ouvrir le lien : ${t.message}")
                    }
                }
                "set_clipboard" -> {
                    if (text.isEmpty()) return Pair(false, "Texte vide.")
                    return try {
                        val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("adminhub", text.take(4_000)))
                        Pair(true, "Copié dans le presse-papiers de l’appareil.")
                    } catch (t: Throwable) {
                        Pair(false, "Presse-papiers indisponible : ${t.message}")
                    }
                }
                "get_clipboard" -> {
                    return try {
                        val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip
                        val clipText = if (clip != null && clip.itemCount > 0) {
                            clip.getItemAt(0)?.coerceToText(svc)?.toString()?.trim().orEmpty()
                        } else {
                            ""
                        }
                        if (clipText.isEmpty()) {
                            Pair(true, "Presse-papiers vide ou protégé en arrière-plan par Android.")
                        } else {
                            Pair(true, "Presse-papiers : ${clipText.take(360)}")
                        }
                    } catch (t: Throwable) {
                        Pair(false, "Lecture presse-papiers bloquée : ${t.message}")
                    }
                }
                "key_enter" -> {
                    val focused = try {
                        svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            ?: findFirstEditableNode(svc.rootInActiveWindow)
                    } catch (_: Throwable) {
                        null
                    }
                    if (focused != null) {
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                                    return Pair(true, null)
                                }
                            }
                            val existing = readEditableRealText(focused)
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    "$existing\n"
                                )
                            }
                            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            return Pair(true, null)
                        } finally {
                            try { @Suppress("DEPRECATION") focused.recycle() } catch (_: Throwable) {}
                        }
                    }
                    return Pair(false, "Aucun champ texte actif.")
                }
                "key_select_all", "key_copy", "key_cut", "key_paste", "key_tab" -> {
                    val focused = try {
                        svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            ?: findFirstEditableNode(svc.rootInActiveWindow)
                    } catch (_: Throwable) {
                        null
                    }
                    if (focused != null) {
                        try {
                            val ok = when (action) {
                                "key_select_all" -> {
                                    val len = readEditableRealText(focused).length
                                    val args = Bundle().apply {
                                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                                    }
                                    focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                                }
                                "key_copy" -> focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
                                "key_cut" -> focused.performAction(AccessibilityNodeInfo.ACTION_CUT)
                                "key_paste" -> focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                                "key_tab" -> {
                                    val next = focused.focusSearch(android.view.View.FOCUS_FORWARD)
                                    if (next != null) {
                                        try {
                                            next.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                                                next.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                        } finally {
                                            try { @Suppress("DEPRECATION") next.recycle() } catch (_: Throwable) {}
                                        }
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            }
                            return if (ok) Pair(true, null) else Pair(false, "Action clavier indisponible sur ce champ.")
                        } finally {
                            try { @Suppress("DEPRECATION") focused.recycle() } catch (_: Throwable) {}
                        }
                    }
                    return Pair(false, "Touchez d’abord un champ texte à l’écran.")
                }
                "key_backspace", "key_clear", "input_append" -> {
                    val focused = try {
                        svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            ?: findFirstEditableNode(svc.rootInActiveWindow)
                    } catch (_: Throwable) {
                        null
                    }
                    if (focused != null) {
                        try {
                            val existing = readEditableRealText(focused)
                            val nextText = when (action) {
                                "key_clear" -> ""
                                "key_backspace" -> if (existing.isNotEmpty()) existing.dropLast(1) else ""
                                else -> existing + text
                            }
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    nextText
                                )
                            }
                            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                                return Pair(true, null)
                            }
                        } finally {
                            try { @Suppress("DEPRECATION") focused.recycle() } catch (_: Throwable) {}
                        }
                    }
                    return Pair(false, "Touchez d’abord un champ texte à l’écran.")
                }
                "input_text" -> {
                    if (text.isEmpty()) return Pair(false, "Texte vide.")
                    val focused = try {
                        svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            ?: findFirstEditableNode(svc.rootInActiveWindow)
                    } catch (_: Throwable) {
                        null
                    }
                    if (focused != null) {
                        try {
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    text
                                )
                            }
                            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                                return Pair(true, null)
                            }
                            val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("adminhub", text))
                            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                                return Pair(true, null)
                            }
                        } finally {
                            try { @Suppress("DEPRECATION") focused.recycle() } catch (_: Throwable) {}
                        }
                    }
                    return Pair(false, "Touchez d’abord un champ de saisie à l’écran.")
                }
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                return Pair(false, "Gestes à distance requis Android 7.0+.")
            }

            val (screenW, screenH) = readRealDisplaySize(svc)

            // Native single-command Double-Tap (zero inter-tap network jitter!)
            if (action == "double_tap") {
                val tx = normX.coerceIn(0.005f, 0.995f) * screenW
                val ty = normY.coerceIn(0.005f, 0.995f) * screenH
                val p1 = Path().apply { moveTo(tx, ty) }
                val p2 = Path().apply { moveTo(tx, ty) }
                val dtGesture = try {
                    GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(p1, 0L, 30L))
                        .addStroke(GestureDescription.StrokeDescription(p2, 85L, 30L))
                        .build()
                } catch (t: Throwable) {
                    return Pair(false, t.message)
                }
                dispatchGestureWithPassthrough(svc, dtGesture, 130L)
                return Pair(true, null)
            }

            // Arbitrary Multi-Point Curved Path Gesture (freehand drag, scrub, drawing, unlock pattern)
            if (action == "path_gesture" && points.size >= 2) {
                val poly = Path()
                val first = points.first()
                poly.moveTo(
                    first.first.coerceIn(0.005f, 0.995f) * screenW,
                    first.second.coerceIn(0.005f, 0.995f) * screenH
                )
                for (i in 1 until points.size) {
                    val pt = points[i]
                    poly.lineTo(
                        pt.first.coerceIn(0.005f, 0.995f) * screenW,
                        pt.second.coerceIn(0.005f, 0.995f) * screenH
                    )
                }
                val polyDur = durationMs.coerceIn(140L, 1_400L)
                val polyGesture = try {
                    GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(poly, 0L, polyDur))
                        .build()
                } catch (t: Throwable) {
                    return Pair(false, t.message)
                }
                dispatchGestureWithPassthrough(svc, polyGesture, polyDur)
                return Pair(true, null)
            }

            // Native Hold-and-Drag (520 ms long-press followed seamlessly by drag along path — move icons, select text!)
            if (action == "hold_drag") {
                val pathPts = if (points.size >= 2) {
                    points
                } else {
                    listOf(Pair(normX, normY), Pair(normX2, normY2))
                }
                val sx = pathPts.first().first.coerceIn(0.005f, 0.995f) * screenW
                val sy = pathPts.first().second.coerceIn(0.005f, 0.995f) * screenH
                val dragPath = Path().apply {
                    moveTo(sx, sy)
                    for (i in 1 until pathPts.size) {
                        lineTo(
                            pathPts[i].first.coerceIn(0.005f, 0.995f) * screenW,
                            pathPts[i].second.coerceIn(0.005f, 0.995f) * screenH
                        )
                    }
                }
                val holdMs = 520L
                val dragMs = durationMs.coerceIn(220L, 1_200L)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val holdPath = Path().apply { moveTo(sx, sy) }
                    val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, holdMs, true)
                    val dragStroke = holdStroke.continueStroke(dragPath, 0L, dragMs, false)
                    val holdGesture = try {
                        GestureDescription.Builder().addStroke(holdStroke).build()
                    } catch (t: Throwable) {
                        return Pair(false, t.message)
                    }
                    val dragGesture = try {
                        GestureDescription.Builder().addStroke(dragStroke).build()
                    } catch (t: Throwable) {
                        return Pair(false, t.message)
                    }
                    ReadOnlyScreenOverlay.runWithGesturePassthrough(holdMs + dragMs + 120L) { onDone ->
                        val ok1 = try {
                            svc.dispatchGesture(
                                holdGesture,
                                object : GestureResultCallback() {
                                    override fun onCompleted(gestureDescription: GestureDescription?) {
                                        val ok2 = try {
                                            svc.dispatchGesture(
                                                dragGesture,
                                                object : GestureResultCallback() {
                                                    override fun onCompleted(g: GestureDescription?) { onDone() }
                                                    override fun onCancelled(g: GestureDescription?) { onDone() }
                                                },
                                                null
                                            )
                                        } catch (_: Throwable) {
                                            false
                                        }
                                        if (!ok2) onDone()
                                    }
                                    override fun onCancelled(gestureDescription: GestureDescription?) {
                                        onDone()
                                    }
                                },
                                null
                            )
                        } catch (_: Throwable) {
                            false
                        }
                        if (!ok1) onDone()
                    }
                    return Pair(true, null)
                }
                val fallback = try {
                    GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(dragPath, 0L, holdMs + dragMs))
                        .build()
                } catch (t: Throwable) {
                    return Pair(false, t.message)
                }
                dispatchGestureWithPassthrough(svc, fallback, holdMs + dragMs)
                return Pair(true, null)
            }

            // Simultaneous 2-finger Pinch-to-Zoom centered at exact target (normX, normY)!
            if (action == "pinch_out" || action == "pinch_in") {
                val cx = normX.coerceIn(0.15f, 0.85f) * screenW
                val cy = normY.coerceIn(0.15f, 0.85f) * screenH
                val spreadFactor = scale.coerceIn(0.16f, 0.44f)
                val nearDx = screenW * 0.06f
                val farDx = (screenW * spreadFactor).coerceAtMost(minOf(cx - 12f, screenW - cx - 12f)).coerceAtLeast(nearDx + 24f)
                val nearDy = screenH * 0.04f
                val farDy = (screenH * (spreadFactor * 0.55f)).coerceAtMost(minOf(cy - 12f, screenH - cy - 12f)).coerceAtLeast(nearDy + 24f)

                val p1 = Path().apply {
                    if (action == "pinch_out") {
                        moveTo(cx - nearDx, cy - nearDy)
                        lineTo(cx - farDx, cy - farDy)
                    } else {
                        moveTo(cx - farDx, cy - farDy)
                        lineTo(cx - nearDx, cy - nearDy)
                    }
                }
                val p2 = Path().apply {
                    if (action == "pinch_out") {
                        moveTo(cx + nearDx, cy + nearDy)
                        lineTo(cx + farDx, cy + farDy)
                    } else {
                        moveTo(cx + farDx, cy + farDy)
                        lineTo(cx + nearDx, cy + nearDy)
                    }
                }
                val pinchDuration = durationMs.coerceIn(220L, 480L)
                val pinchGesture = try {
                    GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(p1, 0L, pinchDuration))
                        .addStroke(GestureDescription.StrokeDescription(p2, 0L, pinchDuration))
                        .build()
                } catch (t: Throwable) {
                    return Pair(false, t.message)
                }
                dispatchGestureWithPassthrough(svc, pinchGesture, pinchDuration)
                return Pair(true, null)
            }

            // Assisted Wake + Swipe-Up Unlock gesture
            val effAction = if (action == "swipe_unlock") "swipe" else action
            val x1 = ((if (action == "swipe_unlock") 0.5f else normX).coerceIn(0.005f, 0.995f) * screenW)
            val y1 = ((if (action == "swipe_unlock") 0.86f else normY).coerceIn(0.005f, 0.995f) * screenH)
            val x2 = ((if (action == "swipe_unlock") 0.5f else normX2).coerceIn(0.005f, 0.995f) * screenW)
            val y2 = ((if (action == "swipe_unlock") 0.22f else normY2).coerceIn(0.005f, 0.995f) * screenH)

            val path = Path().apply {
                moveTo(x1, y1)
                if (effAction == "swipe") {
                    lineTo(x2, y2)
                }
            }
            val strokeDuration = when (effAction) {
                "long_press" -> durationMs.coerceIn(480L, 1_500L)
                "swipe" -> if (action == "swipe_unlock") 240L else durationMs.coerceIn(100L, 750L)
                else -> 32L
            }

            val gesture = try {
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, strokeDuration))
                    .build()
            } catch (t: Throwable) {
                return Pair(false, t.message)
            }

            // VSync-synchronized passthrough so remote gesture NEVER gets eaten by the physical touch-freeze overlay!
            ReadOnlyScreenOverlay.runWithGesturePassthrough(strokeDuration) { onDone ->
                val dispatched = try {
                    svc.dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                onDone()
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                onDone()
                            }
                        },
                        null
                    )
                } catch (_: Throwable) {
                    false
                }
                if (!dispatched) {
                    onDone()
                }
            }
            return Pair(true, null)
        }

        private fun readRealDisplaySize(context: Context): Pair<Int, Int> {
            return try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = wm.maximumWindowMetrics.bounds
                    Pair(b.width().coerceAtLeast(360), b.height().coerceAtLeast(640))
                } else {
                    val dm = android.util.DisplayMetrics()
                    @Suppress("DEPRECATION")
                    wm.defaultDisplay.getRealMetrics(dm)
                    Pair(dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(640))
                }
            } catch (_: Throwable) {
                val dm = context.resources.displayMetrics
                Pair(dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(640))
            }
        }

        private fun findFirstEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (root == null) return null
            if (root.isEditable && root.isVisibleToUser) return root
            for (i in 0 until root.childCount) {
                val child = root.getChild(i) ?: continue
                val hit = findFirstEditableNode(child)
                if (hit != null) {
                    if (hit !== child) {
                        try { @Suppress("DEPRECATION") child.recycle() } catch (_: Throwable) {}
                    }
                    return hit
                }
                try { @Suppress("DEPRECATION") child.recycle() } catch (_: Throwable) {}
            }
            return null
        }

        private fun clickKeyguardButton(svc: SentinelAccessibilityService, digit: String): Boolean {
            val roots = ArrayList<AccessibilityNodeInfo>()
            try {
                svc.windows?.forEach { w -> w.root?.let { roots.add(it) } }
                if (roots.isEmpty()) svc.rootInActiveWindow?.let { roots.add(it) }
                for (r in roots) {
                    val found = findNodeMatchingPredicate(r) { node ->
                        if (!node.isVisibleToUser) return@findNodeMatchingPredicate false
                        val txt = node.text?.toString()?.trim().orEmpty()
                        val desc = node.contentDescription?.toString()?.trim().orEmpty()
                        val resId = node.viewIdResourceName?.lowercase(Locale.US).orEmpty()
                        txt == digit ||
                            desc == digit ||
                            resId.endsWith("key$digit") ||
                            resId.endsWith("digit_$digit") ||
                            resId.endsWith("num_$digit") ||
                            resId.endsWith("btn_$digit")
                    }
                    if (found != null) {
                        val clicked = found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        if (!clicked) {
                            val rect = android.graphics.Rect()
                            found.getBoundsInScreen(rect)
                            if (rect.width() > 0 && rect.height() > 0) {
                                val (sw, sh) = readRealDisplaySize(svc)
                                performRemoteControlAction(
                                    action = "tap",
                                    normX = rect.centerX().toFloat() / sw.toFloat(),
                                    normY = rect.centerY().toFloat() / sh.toFloat()
                                )
                            }
                        }
                        try { @Suppress("DEPRECATION") found.recycle() } catch (_: Throwable) {}
                        return true
                    }
                }
            } catch (_: Throwable) {
            } finally {
                for (r in roots) {
                    try { @Suppress("DEPRECATION") r.recycle() } catch (_: Throwable) {}
                }
            }
            return false
        }

        private fun clickKeyguardConfirm(svc: SentinelAccessibilityService): Boolean {
            val roots = ArrayList<AccessibilityNodeInfo>()
            try {
                svc.windows?.forEach { w -> w.root?.let { roots.add(it) } }
                if (roots.isEmpty()) svc.rootInActiveWindow?.let { roots.add(it) }
                for (r in roots) {
                    val found = findNodeMatchingPredicate(r) { node ->
                        if (!node.isVisibleToUser) return@findNodeMatchingPredicate false
                        val txt = node.text?.toString()?.trim()?.lowercase(Locale.FRENCH).orEmpty()
                        val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.FRENCH).orEmpty()
                        val resId = node.viewIdResourceName?.lowercase(Locale.US).orEmpty()
                        resId.contains("key_enter") ||
                            resId.contains("confirm") ||
                            resId.endsWith(":id/ok") ||
                            txt == "ok" ||
                            txt == "valider" ||
                            desc.contains("entrer") ||
                            desc.contains("enter") ||
                            desc.contains("valider") ||
                            desc.contains("confirm")
                    }
                    if (found != null) {
                        val clicked = found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        if (!clicked) {
                            val rect = android.graphics.Rect()
                            found.getBoundsInScreen(rect)
                            if (rect.width() > 0 && rect.height() > 0) {
                                val (sw, sh) = readRealDisplaySize(svc)
                                performRemoteControlAction(
                                    action = "tap",
                                    normX = rect.centerX().toFloat() / sw.toFloat(),
                                    normY = rect.centerY().toFloat() / sh.toFloat()
                                )
                            }
                        }
                        try { @Suppress("DEPRECATION") found.recycle() } catch (_: Throwable) {}
                        return true
                    }
                }
            } catch (_: Throwable) {
            } finally {
                for (r in roots) {
                    try { @Suppress("DEPRECATION") r.recycle() } catch (_: Throwable) {}
                }
            }
            return false
        }

        private fun findNodeMatchingPredicate(
            root: AccessibilityNodeInfo?,
            predicate: (AccessibilityNodeInfo) -> Boolean
        ): AccessibilityNodeInfo? {
            if (root == null) return null
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            try {
                while (queue.isNotEmpty() && visited < 180) {
                    val n = queue.removeFirst()
                    visited++
                    if (predicate(n)) {
                        while (queue.isNotEmpty()) {
                            val rem = queue.removeFirst()
                            if (rem !== root) try { @Suppress("DEPRECATION") rem.recycle() } catch (_: Throwable) {}
                        }
                        return n
                    }
                    val count = n.childCount.coerceAtMost(24)
                    for (i in 0 until count) {
                        n.getChild(i)?.let { queue.addLast(it) }
                    }
                    if (n !== root) try { @Suppress("DEPRECATION") n.recycle() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
            } finally {
                while (queue.isNotEmpty()) {
                    val rem = queue.removeFirst()
                    if (rem !== root) try { @Suppress("DEPRECATION") rem.recycle() } catch (_: Throwable) {}
                }
            }
            return null
        }

        fun disableServiceOnUnpair() {
            ReadOnlyScreenOverlay.hide()
            AccessibilityPinShieldOverlay.hide()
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
