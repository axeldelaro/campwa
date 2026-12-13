package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import java.util.Locale

data class LiveScreenContext(
    val packageName: String,
    val appName: String,
    val headline: String,        // e.g. active YouTube title, TikTok caption, Chrome URL/search, Reddit post
    val urlOrQuery: String,      // extracted browser URL or search term if in a browser
    val topic: String,           // "video_binge"|"social_feed"|"shopping_impulse"|"gaming"|"news_doomscroll"|"productive_work"|"general"
    val mirroredAppPkg: String?, // if user opened youtube.com/tiktok.com/instagram.com in Chrome!
    val capturedAtMs: Long
)

/**
 * V51 0-ms RAM-Only Live Screen Context Sniffer & Browser App-Mirror Detector:
 * - Reads active YouTube titles, TikTok/Instagram captions, Reddit threads, shopping items,
 *   and Chrome/Brave/Firefox URL bars directly from the Accessibility UI tree (0 disk storage).
 * - Strictly refuses to inspect any Red-List app (banking, SMS, WhatsApp, email, password managers,
 *   Settings, Play Store, or screens with password fields).
 * - Classifies live screen intent (`video_binge`, `shopping_impulse`, `productive_work`, etc.)
 *   and maps browser visits (`youtube.com`, `tiktok.com`, `instagram.com`, etc.) back to the
 *   corresponding Android app package so temporary disables CANNOT be bypassed via Chrome!
 */
object CoachScreenContextSniffer {

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev",
        "org.mozilla.firefox", "org.mozilla.fenix", "com.brave.browser",
        "com.opera.browser", "com.opera.gx", "com.microsoft.emmx",
        "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android",
        "com.UCMobile.intl", "com.mi.globalbrowser", "com.android.browser"
    )

    val APP_TO_WEB_DOMAINS: Map<String, List<String>> = mapOf(
        "com.google.android.youtube" to listOf("youtube.com", "m.youtube.com", "youtu.be", "youtube-nocookie.com"),
        "com.zhiliaoapp.musically" to listOf("tiktok.com", "m.tiktok.com", "vm.tiktok.com"),
        "com.ss.android.ugc.trill" to listOf("tiktok.com", "m.tiktok.com", "vm.tiktok.com"),
        "com.instagram.android" to listOf("instagram.com", "m.instagram.com", "ig.me"),
        "com.instagram.barcelona" to listOf("threads.net"),
        "com.twitter.android" to listOf("x.com", "twitter.com", "mobile.twitter.com"),
        "com.reddit.frontpage" to listOf("reddit.com", "old.reddit.com", "redd.it"),
        "com.facebook.katana" to listOf("facebook.com", "m.facebook.com", "fb.com"),
        "com.facebook.lite" to listOf("facebook.com", "m.facebook.com"),
        "tv.twitch.android.app" to listOf("twitch.tv", "m.twitch.tv"),
        "com.netflix.mediaclient" to listOf("netflix.com"),
        "com.snapchat.android" to listOf("snapchat.com", "web.snapchat.com"),
        "com.pinterest" to listOf("pinterest.com", "pinterest.fr"),
        "com.amazon.mShop.android.shopping" to listOf("amazon.fr", "amazon.com"),
        "fr.vinted" to listOf("vinted.fr", "vinted.com"),
        "com.zzkko" to listOf("shein.com", "fr.shein.com"),
        "com.einnovation.temu" to listOf("temu.com")
    )

    private val NOISE_UI_TOKENS = setOf(
        "accueil", "home", "rechercher", "search", "abonnements", "subscriptions", "bibliotheque",
        "shorts", "notifications", "parametres", "settings", "partager", "share", "commentaires",
        "j'aime", "like", "suivre", "follow", "retour", "back", "fermer", "close", "menu", "profil",
        "plus", "more", "enregistrer", "save", "telecharger", "nouvel onglet", "onglets"
    )

    private val PRODUCTIVE_KEYWORDS = listOf(
        "github", "stackoverflow", "docs.", "documentation", "notion", "wikipedia", "pdf",
        "cours", "exercice", "tuto", "kotlin", "python", "typescript", "excel", "sheets",
        "word", "drive", "calendar", "agenda", "notes", "obsidian", "anki", "duolingo", "mail"
    )

    private val SHOPPING_KEYWORDS = listOf(
        "ajouter au panier", "acheter maintenant", "livraison", "promo", "solde", "panier",
        "commander", "amazon", "vinted", "shein", "temu", "zalando", "cdiscount", "fnac", "€"
    )

    @Volatile
    var lastCapturedContext: LiveScreenContext? = null
        private set

    fun isBrowserPackage(pkg: String): Boolean = BROWSER_PACKAGES.contains(pkg.lowercase(Locale.US))

    fun getDomainsForAppPackage(pkg: String): List<String> =
        APP_TO_WEB_DOMAINS[pkg.lowercase(Locale.US)] ?: emptyList()

    /** Captures a RAM-only live screen context snapshot (safe-guarded by Red-List & password shield). */
    fun captureNow(context: Context, nowMs: Long = System.currentTimeMillis()): LiveScreenContext? {
        if (!SentinelAccessibilityService.isActiveNow()) return null
        val snap = try {
            SentinelAccessibilityService.extractStructuredUiSnapshot()
        } catch (_: Throwable) {
            null
        } ?: return null

        val pkg = snap.packageName
        if (pkg.isBlank() || pkg == context.packageName) return null
        if (snap.redListReason != null || snap.hasPasswordField) return null
        if (ScreenTimeHelper.isProtectedSystemPackage(context, pkg) ||
            ScreenTimeHelper.isSettingsOrStorePackage(pkg) ||
            CoachLiveTakeoverRedList.isRedListedPackage(pkg)
        ) return null

        val isBrowser = isBrowserPackage(pkg)
        val lines = snap.readableLines
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.length in 4..140 }

        var urlOrQuery = ""
        if (isBrowser) {
            // Find URL bar or search query text first
            urlOrQuery = lines.firstOrNull { line ->
                val l = line.lowercase(Locale.US)
                (l.contains(".") && !l.contains(" ") && l.length in 5..90) ||
                    l.startsWith("http") || l.contains(".com") || l.contains(".fr") || l.contains(".tv") || l.contains(".net")
            }.orEmpty()
        }

        // Pick the most meaningful non-UI-chrome visible headline (e.g. YouTube video title, post headline, product name)
        val headline = lines.firstOrNull { line ->
            val norm = CoachControlExecutor.normalize(line)
            norm.length >= 10 &&
                !NOISE_UI_TOKENS.contains(norm) &&
                !norm.matches(Regex("^[0-9:.,kKmM\\s%]+$")) &&
                line != urlOrQuery
        }?.take(110) ?: urlOrQuery.take(90)

        val joinedLower = "${snap.appName} $urlOrQuery $headline ${lines.take(8).joinToString(" ")}".lowercase(Locale.FRENCH)
        val mirroredPkg = if (isBrowser) detectMirroredAppFromWebText(joinedLower) else null
        val topic = classifyTopic(context, pkg, joinedLower, mirroredPkg)

        val res = LiveScreenContext(
            packageName = pkg,
            appName = snap.appName.ifBlank { ScreenTimeHelper.resolveAppName(context.packageManager, pkg) },
            headline = headline,
            urlOrQuery = urlOrQuery,
            topic = topic,
            mirroredAppPkg = mirroredPkg,
            capturedAtMs = nowMs
        )
        lastCapturedContext = res
        return res
    }

    /** Maps a browser URL / page title back to an Android app package if it mirrors a disabled app! */
    fun detectMirroredAppFromWebText(lowerText: String): String? {
        for ((pkg, domains) in APP_TO_WEB_DOMAINS) {
            for (d in domains) {
                if (lowerText.contains(d)) return pkg
            }
        }
        return null
    }

    private fun classifyTopic(context: Context, pkg: String, lowerText: String, mirroredPkg: String?): String {
        if (PRODUCTIVE_KEYWORDS.any { lowerText.contains(it) }) return "productive_work"
        if (SHOPPING_KEYWORDS.any { lowerText.contains(it) }) return "shopping_impulse"
        val effectivePkg = mirroredPkg ?: pkg
        val cat = ScreenTimeHelper.getAppCategoryForPackage(context, effectivePkg)
        return when (cat) {
            "video" -> "video_binge"
            "social" -> "social_feed"
            "games" -> "gaming"
            "shopping" -> "shopping_impulse"
            else -> if (isBrowserPackage(pkg)) "search_distraction" else "general"
        }
    }

    fun formatForPrompt(ctx: LiveScreenContext?): String {
        if (ctx == null) return ""
        val ageSec = ((System.currentTimeMillis() - ctx.capturedAtMs) / 1_000L).coerceAtLeast(0L)
        if (ageSec > 45L) return ""
        val detail = when {
            ctx.headline.isNotEmpty() && ctx.urlOrQuery.isNotEmpty() -> "« ${ctx.headline} » (${ctx.urlOrQuery})"
            ctx.headline.isNotEmpty() -> "« ${ctx.headline} »"
            ctx.urlOrQuery.isNotEmpty() -> ctx.urlOrQuery
            else -> ""
        }
        return if (detail.isNotEmpty()) {
            "ÉCRAN ACTUEL EN DIRECT (${ctx.appName}, type=${ctx.topic}) : $detail"
        } else {
            "ÉCRAN ACTUEL EN DIRECT : ${ctx.appName} (type=${ctx.topic})"
        }
    }
}
