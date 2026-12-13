package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * #7 Universal Feed Scroll / Swipe Quota Engine (v43):
 * Works IN ADDITION to the existing TikTok/Shorts/Reels blocker (`prefs.reelsSwipeLimit` + surgical kills).
 * Counts real scroll/swipe gestures across ALL monitored social/feed apps (Instagram, X/Twitter, Reddit,
 * TikTok, Facebook, Threads, YouTube, Pinterest, Snapchat + any managed distraction app).
 * Shows a subtle 3-swipes-left floating warning, then locks the app for `scrollQuotaCooldownMin` on limit hit.
 */
object CoachScrollQuotaEngine {

    private val FEED_PACKAGES = setOf(
        "com.instagram.android",
        "com.instagram.barcelona",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.zhiliaoapp.musically.go",
        "com.ss.android.ugc.trill.go",
        "com.ss.android.ugc.aweme",
        "com.twitter.android",
        "com.reddit.frontpage",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.google.android.youtube",
        "com.pinterest",
        "com.snapchat.android",
        "tv.twitch.android.app"
    )

    private val sessionSwipesByPkg = ConcurrentHashMap<String, Int>()
    private val lastSwipeMsByPkg = ConcurrentHashMap<String, Long>()
    private val lastWarnMsByPkg = ConcurrentHashMap<String, Long>()

    data class ScrollQuotaHit(
        val limitReached: Boolean,
        val currentCount: Int,
        val limit: Int,
        val cooldownUntilMs: Long,
        val appName: String
    )

    fun isFeedCandidate(store: CoachStore, pkg: String): Boolean {
        val lower = pkg.lowercase(Locale.US)
        if (lower.isEmpty()) return false
        if (FEED_PACKAGES.contains(lower)) return true
        return store.isDistractionPackage(pkg)
    }

    /**
     * Called from `SentinelAccessibilityService.TYPE_VIEW_SCROLLED` on meaningful vertical scroll.
     * Debounced at 850ms per app so 1 finger flick = 1 swipe.
     */
    fun onFeedScrollDetected(context: Context, pkg: String, nowMs: Long = System.currentTimeMillis()): ScrollQuotaHit? {
        val store = try { CoachStore(context) } catch (_: Throwable) { return null }
        if (!store.coachEnabled || !store.scrollQuotaEnabled) return null
        val limit = store.scrollQuotaLimit
        if (limit <= 0) return null
        if (!isFeedCandidate(store, pkg)) return null
        if (CoachRestrictionGovernor.isLifeUtility(pkg)) return null
        if (store.hasActivePassFor(pkg, nowMs)) return null

        val lastMs = lastSwipeMsByPkg[pkg] ?: 0L
        if (nowMs - lastMs < 850L) return null
        lastSwipeMsByPkg[pkg] = nowMs

        val nextSession = (sessionSwipesByPkg[pkg] ?: 0) + 1
        sessionSwipesByPkg[pkg] = nextSession
        store.incrementScrollSwipesToday()
        CoachAppLearningEngine.onAppScrolled(context, store, pkg, nowMs)

        val appName = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
        val remaining = limit - nextSession

        // Subtle mocking warning at 3 swipes left!
        if (remaining == 3 && !CoachEventEngine.isAnyModalOverlayShowing() &&
            (nowMs - (lastWarnMsByPkg[pkg] ?: 0L)) > 45_000L
        ) {
            lastWarnMsByPkg[pkg] = nowMs
            val spk = CoachCouncilEngine.getActiveMembers(store).randomOrNull()
            CoachFloatingPresenceOverlay.show(
                context,
                "Encore 3 swipes sur $appName ($nextSession/$limit), après je te demande une petite pause. Profite de tes dernières secondes…",
                5_000L,
                spk?.id,
                spk?.name
            )
        }

        if (nextSession >= limit) {
            val climate = CoachRestrictionGovernor.climate(store, nowMs)
            val coolMin = CoachRestrictionGovernor.scaleMinutes(store.scrollQuotaCooldownMin, climate).coerceIn(4, 30)
            val untilMs = nowMs + coolMin * 60_000L
            val verdict = CoachRestrictionGovernor.decideAtLimit(context, store, pkg, appName, "scroll", untilMs, nowMs)

            if (verdict.act == CoachRestrictionGovernor.Act.ALLOW) {
                // Joker: she lets him scroll a bit more, like a human would after a good day.
                sessionSwipesByPkg[pkg] = 0
                if (verdict.line.isNotBlank()) {
                    CoachFloatingPresenceOverlay.show(context, verdict.line, 7_500L)
                }
                return ScrollQuotaHit(false, nextSession, limit, 0L, appName)
            }
            if (verdict.act == CoachRestrictionGovernor.Act.WARN) {
                // Grace window: keep the counter at the limit so the next swipe re-evaluates, but don't cut yet.
                sessionSwipesByPkg[pkg] = limit - 1
                if (verdict.announce) {
                    CoachRestrictionGovernor.showSoftWarning(context, store, pkg, appName,
                        "Tu enchaînes les swipes sur $appName ($limit déjà). Je te laisse finir cette vidéo, mais après je te demande de lever le nez.")
                }
                return ScrollQuotaHit(false, nextSession, limit, 0L, appName)
            }

            sessionSwipesByPkg[pkg] = 0
            store.setScrollCooldownUntilMs(pkg, untilMs)
            store.adjustMood(+3, "Quota de $limit swipes atteint sur $appName")
            CoachAppLearningEngine.markAppCutOrLeft(pkg, appName, nowMs)
            CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = false, nowMs = nowMs)

            val speaker = CoachCouncilEngine.getActiveMembers(store).randomOrNull()
            val cutReason = "Tu as enchaîné $limit swipes sur $appName sans t’en rendre compte. On fait une pause de $coolMin min, le temps de souffler. Si tu as vraiment besoin d’y retourner, demande-moi."
            CoachAppBlockOverlay.show(
                context = context,
                mode = com.sentinelcam.app.control.AppBlockActivity.MODE_SCROLL_QUOTA,
                pkg = pkg,
                appName = appName,
                untilMs = untilMs,
                customReason = cutReason,
                speakerNameOverride = speaker?.name ?: store.coachName
            )
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = cutReason,
                notify = true,
                actionsJson = JSONArray().put("📜 Pause scroll (${coolMin}m)").toString(),
                speakerId = speaker?.id,
                speakerName = speaker?.name
            )
            return ScrollQuotaHit(true, nextSession, limit, untilMs, appName)
        }

        return ScrollQuotaHit(false, nextSession, limit, 0L, appName)
    }

    fun getCurrentSessionSwipes(pkg: String): Int = sessionSwipesByPkg[pkg] ?: 0

    fun getMaxActiveSessionSwipes(): Int = sessionSwipesByPkg.values.maxOrNull() ?: 0

    fun resetSessionFor(pkg: String) {
        sessionSwipesByPkg.remove(pkg)
    }

    fun resetAllSessions() {
        sessionSwipesByPkg.clear()
        lastSwipeMsByPkg.clear()
    }
}
