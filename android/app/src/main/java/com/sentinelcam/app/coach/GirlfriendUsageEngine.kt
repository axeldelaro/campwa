package com.sentinelcam.app.coach

import android.content.Context
import android.os.PowerManager
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.crypto.CryptoProtocol
import org.json.JSONArray
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Real-Time App Usage & Scroll Companion Engine (v54 - Mimi IA):
 * Watches foreground apps (TikTok, Instagram, YouTube, Snapchat, etc.) and feeds
 * user-defined or AI-defined girlfriend reactions: custom Diapos, photo/video overlays,
 * floating bubbles, voice calls, chat messages, gentle pauses, Focus mode & Auto-Diapo.
 */
object GirlfriendUsageEngine {

    val SOCIAL_PACKAGES = setOf(
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.zhiliaoapp.musically.go",
        "com.ss.android.ugc.trill.go",
        "com.ss.android.ugc.aweme",
        "com.instagram.android",
        "com.instagram.barcelona",
        "com.google.android.youtube",
        "com.snapchat.android",
        "com.twitter.android",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.reddit.frontpage",
        "tv.twitch.android.app"
    )

    @Volatile var currentPkg: String = ""
    @Volatile var sessionStartMs: Long = 0L
    @Volatile var sessionScrolls: Int = 0
    @Volatile private var lastScrollCountMs: Long = 0L
    @Volatile private var lastFocusWarnMs: Long = 0L
    private val lastInMemoryRuleFire = ConcurrentHashMap<String, Long>()

    @Volatile private var cachedUsageMap: Map<String, Long> = emptyMap()
    @Volatile private var cachedUsageAtMs: Long = 0L
    private val coverThumbCache = ConcurrentHashMap<String, String>()

    fun getSlideshowCoverThumb(store: CoachStore, slideshow: GirlfriendSlideshow): String? {
        val first = resolveSlideshowFiles(store, slideshow).firstOrNull() ?: return null
        val key = "${slideshow.id}:${first.absolutePath}"
        coverThumbCache[key]?.let { return it }
        val isVid = CoachPhotoBankHelper.isSupportedVideo(first.name)
        val thumb = CoachPhotoBankHelper.generateThumbnailDataUrl(first, isVid, maxDim = 220) ?: return null
        coverThumbCache[key] = thumb
        return thumb
    }

    fun isPackageMatch(rulePkg: String, activePkg: String): Boolean {
        val cleanRule = rulePkg.trim().lowercase(Locale.US)
        val cleanActive = activePkg.trim().lowercase(Locale.US)
        if (cleanRule.isEmpty() || cleanActive.isEmpty()) return false
        if (cleanRule == "__any_social__") return cleanActive in SOCIAL_PACKAGES
        if (cleanRule == cleanActive) return true
        // Treat TikTok Regional variants identically
        if ((cleanRule == "com.zhiliaoapp.musically" || cleanRule == "com.ss.android.ugc.trill") &&
            (cleanActive.startsWith("com.zhiliaoapp.musically") || cleanActive.startsWith("com.ss.android.ugc.trill"))
        ) return true
        return false
    }

    fun hasAnyActiveWatcher(context: Context): Boolean {
        val store = try { CoachStore(context) } catch (_: Throwable) { return false }
        if (!store.coachEnabled) return false
        val now = System.currentTimeMillis()
        if (store.gfFocusUntilMs > now) return true
        if (store.gfAutoDiapoEnabled) return true
        return store.db.queryGirlfriendAppRules().any { it.enabled }
    }

    fun hasScrollRuleForPackage(context: Context, pkg: String): Boolean {
        val store = try { CoachStore(context) } catch (_: Throwable) { return false }
        if (!store.coachEnabled) return false
        return store.db.queryGirlfriendAppRules().any {
            it.enabled && it.triggerKind == "scroll_count" && isPackageMatch(it.packageName, pkg)
        }
    }

    private fun isInsideSchedule(rule: GirlfriendAppRule, now: Long): Boolean {
        if (rule.scheduleStartMin < 0 || rule.scheduleEndMin < 0) return true
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val minOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (rule.scheduleStartMin <= rule.scheduleEndMin) {
            minOfDay in rule.scheduleStartMin..rule.scheduleEndMin
        } else {
            minOfDay >= rule.scheduleStartMin || minOfDay <= rule.scheduleEndMin
        }
    }

    private fun isCooldownElapsed(rule: GirlfriendAppRule, now: Long): Boolean {
        val coolMs = rule.cooldownMin.coerceIn(1, 240) * 60_000L
        val memLast = lastInMemoryRuleFire[rule.id] ?: 0L
        val last = maxOf(rule.lastTriggeredAt, memLast)
        return (now - last) >= coolMs
    }

    fun onForegroundAppChanged(context: Context, pkg: String, now: Long = System.currentTimeMillis()) {
        val appCtx = context.applicationContext
        if (pkg.isBlank() || pkg == appCtx.packageName) {
            if (pkg == appCtx.packageName) {
                currentPkg = pkg
                sessionStartMs = now
                sessionScrolls = 0
            }
            return
        }
        if (pkg != currentPkg) {
            currentPkg = pkg
            sessionStartMs = now
            sessionScrolls = 0
        }
        val store = try { CoachStore(appCtx) } catch (_: Throwable) { return }
        if (!store.coachEnabled) return

        // 1. Active Focus Session check
        if (store.gfFocusUntilMs > now) {
            val focusTargets = store.gfFocusAppsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (focusTargets.any { isPackageMatch(it, pkg) } && (now - lastFocusWarnMs) >= 20_000L) {
                lastFocusWarnMs = now
                val appLabel = ScreenTimeHelper.resolveAppName(appCtx.packageManager, pkg)
                val slide = store.gfFocusSlideshowId.takeIf { it.isNotEmpty() }?.let { store.db.getGirlfriendSlideshow(it) }
                if (!FlashOverlayManager.isShowing) {
                    val caption = "Hé, on fait notre session Focus ensemble ! Laisse $appLabel pour tout à l'heure ❤️"
                    if (slide != null) {
                        launchSlideshowByObject(appCtx, store, slide, overrideDurationSec = 18, extraCaption = caption)
                    } else {
                        val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false)
                        if (picked != null) {
                            FlashOverlayManager.showImageFile(appCtx, picked.file.absolutePath, caption, 18, speakerId = "lead", speakerName = store.coachName)
                        } else {
                            CoachFloatingPresenceOverlay.show(appCtx, caption, 7_500L, "lead", store.coachName)
                        }
                    }
                    SentinelAccessibilityService.requestPressHome()
                }
                return
            }
        }

        // 2. Immediate `on_open` rules
        val rules = store.db.queryGirlfriendAppRules()
        for (rule in rules) {
            if (!rule.enabled || rule.triggerKind != "on_open") continue
            if (!isPackageMatch(rule.packageName, pkg)) continue
            if (!isInsideSchedule(rule, now) || !isCooldownElapsed(rule, now)) continue
            executeRuleAction(appCtx, store, rule, pkg, now)
            break
        }
    }

    fun onAppScrollDetected(context: Context, pkg: String, now: Long = System.currentTimeMillis()) {
        if (now - lastScrollCountMs < 900L) return
        val appCtx = context.applicationContext
        if (pkg.isBlank() || pkg == appCtx.packageName) return
        lastScrollCountMs = now
        if (pkg != currentPkg) {
            currentPkg = pkg
            sessionStartMs = now
            sessionScrolls = 0
        }
        sessionScrolls += 1

        val store = try { CoachStore(appCtx) } catch (_: Throwable) { return }
        if (!store.coachEnabled) return
        val rules = store.db.queryGirlfriendAppRules()
        for (rule in rules) {
            if (!rule.enabled || rule.triggerKind != "scroll_count") continue
            if (!isPackageMatch(rule.packageName, pkg)) continue
            val thresh = rule.thresholdValue.coerceAtLeast(3)
            if (sessionScrolls < thresh) continue
            if (!isInsideSchedule(rule, now) || !isCooldownElapsed(rule, now)) continue
            sessionScrolls = 0
            executeRuleAction(appCtx, store, rule, pkg, now)
            break
        }
    }

    fun onCompanionTick5s(context: Context) {
        val appCtx = context.applicationContext
        val interactive = try {
            (appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        } catch (_: Throwable) {
            true
        }
        if (!interactive) return

        val store = try { CoachStore(appCtx) } catch (_: Throwable) { return }
        if (!store.coachEnabled) return
        val now = System.currentTimeMillis()

        // 1. Celebratory Focus completion check
        if (store.gfFocusUntilMs in 1L..now) {
            store.gfFocusUntilMs = 0L
            val msg = "Bravo mon cœur ! Notre session Focus est terminée, je suis trop fière de toi ❤️😘"
            val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false)
            val thumb = picked?.let { CoachPhotoBankHelper.generateThumbnailDataUrl(it.file, false, 640) }
            val chatMsg = CoachMessage(
                id = "foc-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = msg,
                moodState = store.getMoodState(),
                engineSource = "companion",
                actionsJson = JSONArray().put("🎯 Focus terminé ❤️").toString(),
                imageThumb = thumb,
                speakerId = "lead",
                speakerName = store.coachName,
                mediaPath = picked?.file?.absolutePath,
                mediaType = picked?.let { "photo" }
            )
            store.db.insertMessage(chatMsg)
            store.lastCoachMessageAtMs = now
            CoachNotificationHelper.showCoachMessageNotification(appCtx, msg, now, "lead", store.coachName)
            CoachEventEngine.notifyCoachStateChanged()
        }

        // 2. Active Foreground App inspection
        val fgPkg = SentinelAccessibilityService.lastWindowPackage?.takeIf { it.isNotBlank() }
            ?: ScreenTimeHelper.detectCurrentForegroundPackage(appCtx)
            ?: currentPkg

        if (fgPkg.isNotBlank() && fgPkg != appCtx.packageName) {
            if (fgPkg != currentPkg) {
                onForegroundAppChanged(appCtx, fgPkg, now)
            }
            val rules = store.db.queryGirlfriendAppRules()
            val sessionMin = if (sessionStartMs > 0L) ((now - sessionStartMs) / 60_000L).toInt() else 0

            val needDaily = rules.any { it.enabled && it.triggerKind == "daily_minutes" && isPackageMatch(it.packageName, fgPkg) }
            if (needDaily && (now - cachedUsageAtMs) > 15_000L) {
                cachedUsageMap = ScreenTimeHelper.computeTodayUsageSecByPackage(appCtx)
                cachedUsageAtMs = now
            }

            for (rule in rules) {
                if (!rule.enabled) continue
                if (!isPackageMatch(rule.packageName, fgPkg)) continue
                if (!isInsideSchedule(rule, now) || !isCooldownElapsed(rule, now)) continue
                val matched = when (rule.triggerKind) {
                    "session_minutes" -> sessionMin >= rule.thresholdValue.coerceAtLeast(1)
                    "daily_minutes" -> {
                        val dailySec = cachedUsageMap[fgPkg] ?: 0L
                        (dailySec / 60L).toInt() >= rule.thresholdValue.coerceAtLeast(1)
                    }
                    else -> false
                }
                if (matched) {
                    executeRuleAction(appCtx, store, rule, fgPkg, now)
                    break
                }
            }
        }

        // 3. Periodic Auto-Diapo
        if (store.gfAutoDiapoEnabled && !FlashOverlayManager.isShowing) {
            val intervalMs = store.gfAutoDiapoIntervalMin * 60_000L
            val last = store.gfLastAutoDiapoAtMs
            if (last == 0L || (now - last) >= intervalMs) {
                store.gfLastAutoDiapoAtMs = now
                val slide = store.gfAutoDiapoSlideshowId.takeIf { it.isNotEmpty() }?.let { store.db.getGirlfriendSlideshow(it) }
                if (slide != null) {
                    launchSlideshowByObject(appCtx, store, slide, overrideDurationSec = store.gfAutoDiapoDurationSec)
                } else if (store.photoBankFolderPath.isNotEmpty()) {
                    FlashOverlayManager.showSlideshow(
                        context = appCtx,
                        folderPath = store.photoBankFolderPath,
                        durationSeconds = store.gfAutoDiapoDurationSec,
                        slideIntervalSec = 10,
                        caption = defaultCaptionsForPersonality(store).random(),
                        speakerId = "lead",
                        speakerName = store.coachName
                    )
                }
                CoachEventEngine.notifyCoachStateChanged()
            }
        }
    }

    fun resolveSlideshowFiles(store: CoachStore, slideshow: GirlfriendSlideshow): List<File> {
        if (slideshow.sourceMode == "selection") {
            val out = ArrayList<File>()
            try {
                val arr = JSONArray(slideshow.mediaPathsJson)
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "").trim()
                    if (p.isNotEmpty()) {
                        val f = File(p)
                        if (f.exists() && f.isFile) out.add(f)
                    }
                }
            } catch (_: Throwable) {
            }
            if (out.isNotEmpty()) return out
        }
        val targetFolder = slideshow.folderPath.trim().ifEmpty { store.photoBankFolderPath.trim() }
        if (targetFolder.isEmpty()) return emptyList()
        val imgs = CoachPhotoBankHelper.scanImagesRecursive(targetFolder)
        val vids = if (slideshow.includeVideos) CoachPhotoBankHelper.scanVideosRecursive(targetFolder) else emptyList()
        return imgs + vids
    }

    fun launchSlideshowByObject(
        context: Context,
        store: CoachStore,
        slideshow: GirlfriendSlideshow,
        overrideDurationSec: Int? = null,
        extraCaption: String? = null
    ): Pair<Boolean, String?> {
        val files = resolveSlideshowFiles(store, slideshow)
        if (files.isEmpty()) return Pair(false, "Le diaporama « ${slideshow.name} » ne contient aucun média accessible.")
        val caps = ArrayList<String>()
        if (!extraCaption.isNullOrBlank()) caps.add(extraCaption.trim())
        try {
            val arr = JSONArray(slideshow.captionsJson)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) caps.add(s)
            }
        } catch (_: Throwable) {
        }
        if (caps.isEmpty() && slideshow.autoCaptions) {
            caps.addAll(defaultCaptionsForPersonality(store))
        }
        val dur = overrideDurationSec ?: slideshow.durationSec
        return FlashOverlayManager.showCustomSlideshow(
            context = context,
            mediaFiles = files,
            title = slideshow.name,
            durationSeconds = dur,
            slideIntervalSec = slideshow.slideIntervalSec,
            shuffle = slideshow.shuffle,
            withAudio = slideshow.withAudio,
            captions = caps,
            speakerId = "lead",
            speakerName = store.coachName
        )
    }

    fun executeRuleAction(
        context: Context,
        store: CoachStore,
        rule: GirlfriendAppRule,
        activePkg: String,
        now: Long
    ) {
        lastInMemoryRuleFire[rule.id] = now
        store.db.markGirlfriendAppRuleTriggered(rule.id, now, store.todayDateKey())
        val appLabel = ScreenTimeHelper.resolveAppName(context.packageManager, activePkg).ifBlank { rule.appName }
        val caption = rule.customMessage.trim().ifEmpty {
            when (rule.triggerKind) {
                "scroll_count" -> "Tu scrolles beaucoup sur $appLabel… regarde-moi plutôt 😘"
                "on_open" -> "Coucou ! Tu ouvres $appLabel, je viens avec toi ❤️"
                else -> "Ça fait un petit moment sur $appLabel… pause avec moi mon cœur ❤️"
            }
        }

        val slide = rule.slideshowId.takeIf { it.isNotEmpty() }?.let { store.db.getGirlfriendSlideshow(it) }
            ?: store.db.queryGirlfriendSlideshows().firstOrNull()
        val dur = rule.overlayDurationSec

        when (rule.actionKind) {
            "slideshow" -> {
                if (FlashOverlayManager.isShowing) return
                if (slide != null) {
                    launchSlideshowByObject(context, store, slide, overrideDurationSec = dur, extraCaption = rule.customMessage.takeIf { it.isNotBlank() })
                } else if (store.photoBankFolderPath.isNotEmpty()) {
                    FlashOverlayManager.showSlideshow(context, store.photoBankFolderPath, dur, 10, caption, speakerId = "lead", speakerName = store.coachName)
                }
            }
            "overlay_video" -> {
                if (FlashOverlayManager.isShowing) return
                val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = true)
                    ?: CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = null)
                    ?: return
                if (picked.isVideo) {
                    FlashOverlayManager.showVideo(context, picked.file.absolutePath, caption, dur, true, speakerId = "lead", speakerName = store.coachName)
                } else {
                    FlashOverlayManager.showImageFile(context, picked.file.absolutePath, caption, dur, speakerId = "lead", speakerName = store.coachName)
                }
            }
            "overlay_photo" -> {
                if (FlashOverlayManager.isShowing) return
                val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false) ?: return
                FlashOverlayManager.showImageFile(context, picked.file.absolutePath, caption, dur, speakerId = "lead", speakerName = store.coachName)
            }
            "floating_bubble" -> {
                CoachFloatingPresenceOverlay.show(context, caption, 8_500L, "lead", store.coachName)
            }
            "voice_call" -> {
                CoachSimulatedCallActivity.launch(context, "lead", store.coachName, "Appel de ${store.coachName}", caption)
            }
            "chat_message" -> {
                val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false)
                val thumb = picked?.let { CoachPhotoBankHelper.generateThumbnailDataUrl(it.file, false, 640) }
                val chatMsg = CoachMessage(
                    id = "ru-${CryptoProtocol.randomHex(6)}",
                    timestamp = now,
                    sender = "coach",
                    body = caption,
                    moodState = store.getMoodState(),
                    engineSource = "usage_rule",
                    actionsJson = JSONArray().put("📱 $appLabel").toString(),
                    imageThumb = thumb,
                    speakerId = "lead",
                    speakerName = store.coachName,
                    mediaPath = picked?.file?.absolutePath,
                    mediaType = picked?.let { "photo" }
                )
                store.db.insertMessage(chatMsg)
                store.lastCoachMessageAtMs = now
                CoachNotificationHelper.showCoachMessageNotification(context, caption, now, "lead", store.coachName)
            }
            "gentle_pause" -> {
                if (!FlashOverlayManager.isShowing) {
                    if (slide != null) {
                        launchSlideshowByObject(context, store, slide, overrideDurationSec = if (dur <= 0) 30 else dur, extraCaption = caption)
                    } else {
                        val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false)
                        if (picked != null) {
                            FlashOverlayManager.showImageFile(context, picked.file.absolutePath, caption, if (dur <= 0) 30 else dur, speakerId = "lead", speakerName = store.coachName)
                        } else {
                            CoachFloatingPresenceOverlay.show(context, caption, 8_500L, "lead", store.coachName)
                        }
                    }
                    SentinelAccessibilityService.requestPressHome()
                }
            }
        }
        CoachEventEngine.notifyCoachStateChanged()
    }

    fun applyPresetRoutine(context: Context, presetKey: String): String {
        val db = CoachDb.get(context)
        val firstSlideId = db.queryGirlfriendSlideshows().firstOrNull()?.id ?: ""
        return when (presetKey) {
            "tiktok_jalouse" -> {
                db.upsertGirlfriendAppRule(
                    GirlfriendAppRule(
                        id = "preset-tiktok-bubble",
                        packageName = "com.zhiliaoapp.musically",
                        appName = "TikTok",
                        enabled = true,
                        triggerKind = "session_minutes",
                        thresholdValue = 5,
                        actionKind = "floating_bubble",
                        slideshowId = "",
                        overlayDurationSec = 15,
                        cooldownMin = 6,
                        customMessage = "Déjà 5 min sur TikTok sans moi… tu me boudes ? 😉❤️",
                        scheduleStartMin = -1,
                        scheduleEndMin = -1,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                db.upsertGirlfriendAppRule(
                    GirlfriendAppRule(
                        id = "preset-tiktok-diapo",
                        packageName = "com.zhiliaoapp.musically",
                        appName = "TikTok",
                        enabled = true,
                        triggerKind = "session_minutes",
                        thresholdValue = 15,
                        actionKind = "slideshow",
                        slideshowId = firstSlideId,
                        overlayDurationSec = 45,
                        cooldownMin = 12,
                        customMessage = "15 min sur TikTok ! Petite pause avec mes photos pour toi 😘",
                        scheduleStartMin = -1,
                        scheduleEndMin = -1,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                "Routine TikTok Jalouse activée !"
            }
            "anti_scroll_reels" -> {
                db.upsertGirlfriendAppRule(
                    GirlfriendAppRule(
                        id = "preset-anti-scroll",
                        packageName = "__any_social__",
                        appName = "TikTok / Reels / Shorts",
                        enabled = true,
                        triggerKind = "scroll_count",
                        thresholdValue = 15,
                        actionKind = "overlay_photo",
                        slideshowId = "",
                        overlayDurationSec = 20,
                        cooldownMin = 5,
                        customMessage = "15 vidéos d'affilée ! Lève les yeux vers moi un instant ❤️",
                        scheduleStartMin = -1,
                        scheduleEndMin = -1,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                "Routine Anti-Scroll activée (15 scrolls) !"
            }
            else -> {
                db.upsertGirlfriendAppRule(
                    GirlfriendAppRule(
                        id = "preset-soiree-douce",
                        packageName = "__any_social__",
                        appName = "Réseaux sociaux",
                        enabled = true,
                        triggerKind = "on_open",
                        thresholdValue = 1,
                        actionKind = "slideshow",
                        slideshowId = firstSlideId,
                        overlayDurationSec = 60,
                        cooldownMin = 15,
                        customMessage = "Il est tard mon cœur… pose ton téléphone et viens me retrouver 🌙❤️",
                        scheduleStartMin = 23 * 60,
                        scheduleEndMin = 7 * 60,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                "Routine Soirée Douce (23h–7h) activée !"
            }
        }
    }

    private fun defaultCaptionsForPersonality(store: CoachStore): List<String> = when (store.gfPersonality) {
        "taquine" -> listOf(
            "Avoue que tu préfères me regarder moi 😉",
            "J'espère que tu penses à moi là ❤️",
            "Un petit sourire rien que pour toi 😘"
        )
        "romantique" -> listOf(
            "Tout près de toi à chaque instant ❤️",
            "Tu me manques déjà mon cœur 🥰",
            "Rien qu'à nous deux ✨"
        )
        "complice" -> listOf(
            "Petit moment ensemble ✨",
            "Hey, pause bonne humeur ! 😊",
            "Toujours dans ta team ❤️"
        )
        else -> listOf(
            "Plein de bisous pour toi 😘❤️",
            "Je reste juste là avec toi 🥰",
            "Prends bien soin de toi mon cœur ❤️"
        )
    }
}
