package com.sentinelcam.app.coach

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import com.sentinelcam.app.control.AccessibilityPinShieldOverlay
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SystemControlHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.KidsloxSchedule
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

data class ExecutedCoachAction(
    val tool: String,
    val op: String,
    val ok: Boolean,
    val badge: String,
    val detail: String,
    val createdQuoteId: String? = null,
    val createdChallengeId: String? = null,
    val createdContractId: String? = null,
    val sharedMediaThumb: String? = null,
    val sharedMediaPath: String? = null,
    val sharedMediaType: String? = null
)

data class ResolvedApp(
    val packageName: String,
    val appName: String
)

/**
 * Deterministic Kotlin Enforcement Engine for the Autonomous AI Coach.
 * Validates, clamps, and executes 80+ real Android control operations across:
 * - App locks, paid passes, quotas, group quotas, categories, Reels guard, global daily cap
 * - Anti-cheat virtual wallet (quotes, bounded fines/bonuses, spending freezes, savings, advances)
 * - Schedules, night curfew, device pause, focus whitelist, read-only freeze, hardware screen lock
 * - Zero-server local DNS/VPN firewall categories, custom domains, keywords, SafeSearch, incognito block
 * - Verifiable focus/abstinence/honor challenges
 * - Fullscreen Coach flash cards, mandatory acknowledgments, mood shifts, long-term memory, haptic nudges
 */
object CoachControlExecutor {

    private val APP_ALIASES: Map<String, List<String>> = mapOf(
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "tt" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "insta" to listOf("com.instagram.android"),
        "instagram" to listOf("com.instagram.android"),
        "ig" to listOf("com.instagram.android"),
        "youtube" to listOf("com.google.android.youtube"),
        "yt" to listOf("com.google.android.youtube"),
        "ytb" to listOf("com.google.android.youtube"),
        "snap" to listOf("com.snapchat.android"),
        "snapchat" to listOf("com.snapchat.android"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "fb" to listOf("com.facebook.katana", "com.facebook.lite"),
        "reddit" to listOf("com.reddit.frontpage"),
        "discord" to listOf("com.discord"),
        "twitch" to listOf("tv.twitch.android.app"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "prime" to listOf("com.amazon.avod.thirdpartyclient"),
        "disney" to listOf("com.disney.disneyplus"),
        "crunchyroll" to listOf("com.crunchyroll.crunchyroid"),
        "pinterest" to listOf("com.pinterest"),
        "threads" to listOf("com.instagram.barcelona"),
        "telegram" to listOf("org.telegram.messenger"),
        "whatsapp" to listOf("com.whatsapp"),
        "wa" to listOf("com.whatsapp"),
        "messenger" to listOf("com.facebook.orca"),
        "chrome" to listOf("com.android.chrome"),
        "firefox" to listOf("org.mozilla.firefox"),
        "brave" to listOf("com.brave.browser"),
        "opera" to listOf("com.opera.browser", "com.opera.gx"),
        "roblox" to listOf("com.roblox.client"),
        "clash" to listOf("com.supercell.clashroyale", "com.supercell.clashofclans"),
        "brawl" to listOf("com.supercell.brawlstars"),
        "spotify" to listOf("com.spotify.music"),
        "amazon" to listOf("com.amazon.mShop.android.shopping"),
        "vinted" to listOf("fr.vinted"),
        "shein" to listOf("com.zzkko"),
        "temu" to listOf("com.einnovation.temu")
    )

    private val CATEGORY_ALIASES: Map<String, String> = mapOf(
        "social" to "social",
        "reseaux" to "social",
        "reseaux sociaux" to "social",
        "reseau" to "social",
        "games" to "games",
        "jeux" to "games",
        "jeu" to "games",
        "gaming" to "games",
        "video" to "video",
        "videos" to "video",
        "streaming" to "video",
        "browsers" to "browsers",
        "navigateur" to "browsers",
        "navigateurs" to "browsers",
        "web" to "browsers",
        "shopping" to "shopping",
        "achats" to "shopping"
    )

    fun normalize(raw: String): String {
        val nfd = Normalizer.normalize(raw.lowercase(Locale.FRENCH), Normalizer.Form.NFD)
        return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace("’", "'")
            .trim()
    }

    fun listInstalledUserApps(context: Context): List<ResolvedApp> {
        return try {
            val pm = context.packageManager
            val launchIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(launchIntent, 0)
            val seen = HashSet<String>()
            val list = ArrayList<ResolvedApp>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || !seen.add(pkg)) continue
                if (ScreenTimeHelper.isProtectedSystemPackage(context, pkg)) continue
                if (ScreenTimeHelper.isSettingsOrStorePackage(pkg)) continue
                val label = try {
                    ri.loadLabel(pm).toString().trim().ifEmpty { pkg }
                } catch (_: Throwable) {
                    pkg
                }
                list.add(ResolvedApp(pkg, label))
            }
            list.sortBy { it.appName.lowercase(Locale.FRENCH) }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun resolveInstalledApp(context: Context, queryRaw: String): ResolvedApp? {
        val q = normalize(queryRaw)
        if (q.isEmpty()) return null
        val installed = listInstalledUserApps(context)

        // 1. Direct package name match
        installed.firstOrNull { it.packageName.equals(queryRaw.trim(), ignoreCase = true) }?.let { return it }

        // 2. Known alias match against installed apps
        for ((alias, pkgs) in APP_ALIASES) {
            val matchedWord = q == alias || Regex("\\b${Regex.escape(alias)}\\b").containsMatchIn(q)
            if (matchedWord) {
                for (p in pkgs) {
                    installed.firstOrNull { it.packageName.equals(p, ignoreCase = true) }?.let { return it }
                }
            }
        }

        // 3. Exact or substring label match
        installed.firstOrNull { normalize(it.appName) == q }?.let { return it }
        installed.firstOrNull {
            val n = normalize(it.appName)
            n.length >= 3 && (q.contains(n) || n.contains(q))
        }?.let { return it }

        // 4. Token match on multi-word names
        val tokens = q.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        for (tok in tokens) {
            installed.firstOrNull { normalize(it.appName).startsWith(tok) }?.let { return it }
        }
        return null
    }

    fun resolveCategoryKey(raw: String): String? {
        val n = normalize(raw)
        for ((k, v) in CATEGORY_ALIASES) {
            if (n == k || n.contains(k)) return v
        }
        return null
    }

    fun executeActionList(
        context: Context,
        actionsArray: JSONArray,
        store: CoachStore = CoachStore(context),
        prefs: PortalPreferences = PortalPreferences(context),
        scStore: SelfControlStore = SelfControlStore(context)
    ): List<ExecutedCoachAction> {
        val results = ArrayList<ExecutedCoachAction>()
        val maxActions = minOf(actionsArray.length(), 7) // guardrail: max 7 tool actions per turn
        var needMonitorSync = false
        var needDnsReload = false

        val logEntries = ArrayList<String>()
        val timeFmt = java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
        val tsLabel = timeFmt.format(java.util.Date())

        for (i in 0 until maxActions) {
            val rawObj = actionsArray.optJSONObject(i) ?: continue
            val obj = normalizeActionArgs(rawObj)
            val knownTools = setOf(
                "manage_app_access", "manage_wallet", "manage_schedules_and_modes",
                "manage_web_dns", "manage_challenges", "manage_nudges_and_presence",
                "manage_device_discipline"
            )
            val rawToolInitial = obj.optString("tool", "").trim().lowercase(Locale.US)
            val rawOp = obj.optString("op", "")
                .ifBlank { obj.optString("action", "") }
                .ifBlank { obj.optString("name", "") }
                .ifBlank { obj.optString("type", "") }
                .ifBlank { obj.optString("function", "") }
                .ifBlank { obj.optString("command", "") }
                .ifBlank { if (rawToolInitial.isNotEmpty() && rawToolInitial !in knownTools) rawToolInitial else "" }
                .trim().lowercase(Locale.US)
            val op = normalizeOpAlias(rawOp)
            if (op.isEmpty()) continue
            val tool = resolveToolForOp(rawToolInitial, op)

            val gfResults = execGirlfriendOp(context, op, obj, store)
            if (gfResults != null) {
                for (res in gfResults) {
                    results.add(res)
                    val statusTag = if (res.ok) "✓" else "✕"
                    logEntries.add("$tsLabel $statusTag $op · ${res.detail.ifBlank { res.badge }.take(72)}")
                }
                continue
            }

            val rawRes = when (tool) {
                "manage_app_access" -> {
                    needMonitorSync = true
                    needDnsReload = true
                    execAppAccess(context, op, obj, store, prefs)
                }
                "manage_wallet" -> execWallet(context, op, obj, store)
                "manage_schedules_and_modes" -> {
                    needMonitorSync = true
                    needDnsReload = true
                    execSchedulesAndModes(context, op, obj, store, prefs)
                }
                "manage_web_dns" -> {
                    needDnsReload = true
                    execWebDns(context, op, obj, prefs, scStore)
                }
                "manage_challenges" -> execChallenges(context, op, obj, store)
                "manage_nudges_and_presence" -> execNudges(context, op, obj, store, prefs)
                "manage_device_discipline" -> {
                    needMonitorSync = true
                    execDeviceDiscipline(context, op, obj, store, prefs)
                }
                else -> null
            }
            if (rawRes != null) {
                // Never fail silently: expose clear warning badge if an action couldn't run!
                val res = if (!rawRes.ok && rawRes.badge.isEmpty()) {
                    rawRes.copy(badge = "⚠️ ${rawRes.detail.ifBlank { op }.take(52)}")
                } else {
                    rawRes
                }
                if (res.ok && CoachRestrictionGovernor.isHardOp(op)) {
                    CoachRestrictionGovernor.noteHardAction(store)
                }
                results.add(res)
                val statusTag = if (res.ok) "✓" else "✕"
                logEntries.add("$tsLabel $statusTag $op · ${res.detail.ifBlank { res.badge }.take(72)}")
            }
        }

        if (logEntries.isNotEmpty()) {
            store.appendActionLogEntries(logEntries)
        }
        if (needMonitorSync) {
            try { CameraForegroundService.ensureRunningSafely(context) } catch (_: Throwable) {}
            CameraForegroundService.syncAccessChannels(context)
        }
        if (needDnsReload) {
            SentinelDnsVpnService.reloadRules(context)
        }
        return results
    }

    /**
     * V47 Universal LLM Action Argument Flattener & Normalizer:
     * Flattens nested `args` / `params` / `parameters` / `arguments` / `data` / `payload` objects,
     * coerces numeric/boolean strings, and maps all common key aliases so ZERO valid LLM actions fail!
     */
    private fun normalizeActionArgs(src: JSONObject): JSONObject {
        val out = JSONObject(src.toString())

        // 1. Flatten nested argument containers (Gemini / Groq often nest {"op":"...", "args":{...}}!)
        for (nestKey in listOf("args", "params", "parameters", "arguments", "payload", "input", "data")) {
            val nestedObj: JSONObject? = out.optJSONObject(nestKey) ?: run {
                val rawStr = out.optString(nestKey, "").trim()
                if (rawStr.startsWith("{") && rawStr.endsWith("}")) {
                    try { JSONObject(rawStr) } catch (_: Throwable) { null }
                } else null
            }
            if (nestedObj != null) {
                val it = nestedObj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    if (!out.has(k) || out.optString(k, "").isBlank()) {
                        out.put(k, nestedObj.opt(k))
                    }
                }
            }
        }

        // 2. Coerce numeric/boolean strings safely
        val intKeys = listOf(
            "amount", "credits", "fine", "montant", "penalty", "price",
            "duration_min", "minutes", "duration", "duree", "dur_min",
            "seconds", "duration_sec", "sec", "duree_sec", "duration_seconds",
            "percent", "max_percent", "hours", "duration_hours", "days",
            "steps", "max_swipes", "swipes", "cooldown_min", "blinks",
            "start_hour", "start_min", "end_hour", "end_min", "work_min", "break_min",
            "count", "reward_credits", "stake_credits", "delta", "delay_min"
        )
        for (k in intKeys) {
            val raw = out.opt(k)
            if (raw is String) {
                val parsed = raw.trim().replace(Regex("[^0-9-]"), "").toIntOrNull()
                if (parsed != null) out.put(k, parsed)
            }
        }

        // 3. Map key aliases
        if (!out.has("amount")) {
            val alt = when {
                out.has("credits") -> out.optInt("credits", -1)
                out.has("fine") -> out.optInt("fine", -1)
                out.has("montant") -> out.optInt("montant", -1)
                out.has("penalty") -> out.optInt("penalty", -1)
                out.has("bonus") -> out.optInt("bonus", -1)
                else -> -1
            }
            if (alt > 0) out.put("amount", alt)
        }
        if (!out.has("duration_min")) {
            val alt = when {
                out.has("minutes") -> out.optInt("minutes", -1)
                out.has("duration") -> out.optInt("duration", -1)
                out.has("duree") -> out.optInt("duree", -1)
                out.has("dur_min") -> out.optInt("dur_min", -1)
                out.has("min") -> out.optInt("min", -1)
                else -> -1
            }
            if (alt > 0) out.put("duration_min", alt)
        }
        if (!out.has("minutes") && out.has("duration_min")) {
            out.put("minutes", out.optInt("duration_min", 15))
        }
        if (!out.has("seconds")) {
            val alt = when {
                out.has("duration_sec") -> out.optInt("duration_sec", -1)
                out.has("sec") -> out.optInt("sec", -1)
                out.has("duree_sec") -> out.optInt("duree_sec", -1)
                out.has("duration_seconds") -> out.optInt("duration_seconds", -1)
                else -> -1
            }
            if (alt > 0) out.put("seconds", alt)
        }
        if (!out.has("duration_sec") && out.has("seconds")) {
            out.put("duration_sec", out.optInt("seconds", 20))
        }
        if (!out.has("pkg") && !out.has("app_name")) {
            val altPkg = out.optString("app", "")
                .ifBlank { out.optString("appName", "") }
                .ifBlank { out.optString("package", "") }
                .ifBlank { out.optString("package_name", "") }
                .ifBlank { out.optString("target", "") }
                .trim()
            if (altPkg.isNotEmpty()) out.put("pkg", altPkg)
        }
        if (!out.has("reason") && out.has("motif")) {
            out.put("reason", out.optString("motif", ""))
        }
        if (!out.has("text") && out.has("message")) {
            out.put("text", out.optString("message", ""))
        }
        if (!out.has("message") && out.has("text")) {
            out.put("message", out.optString("text", ""))
        }
        return out
    }

    private fun normalizeOpAlias(rawOp: String): String = when (rawOp) {
        "send_photo", "show_photo", "photo_chat", "send_folder_photo", "photo" -> "send_folder_photo"
        "send_video", "show_video", "video_chat", "send_folder_video", "video" -> "send_folder_video"
        "overlay_photo", "trigger_photo_order", "photo_order", "show_overlay_photo", "impose_photo" -> "show_overlay_photo"
        "overlay_video", "trigger_video_order", "video_order", "show_overlay_video", "impose_video" -> "show_overlay_video"
        "slideshow", "diaporama", "show_overlay_slideshow", "trigger_media_order", "media_order" -> "show_overlay_slideshow"
        "launch_slideshow", "launch_named_slideshow", "play_slideshow", "diapo", "mon_diapo" -> "launch_named_slideshow"
        "upsert_app_usage_rule", "set_app_usage_rule", "add_app_rule", "app_rule" -> "upsert_app_usage_rule"
        "remove_app_usage_rule", "delete_app_rule" -> "remove_app_usage_rule"
        "start_girlfriend_focus", "start_focus", "mode_focus" -> "start_girlfriend_focus"
        "stop_girlfriend_focus", "stop_focus", "arreter_focus" -> "stop_girlfriend_focus"
        "stop_overlay", "close_overlay", "dismiss_overlay", "hide_overlay" -> "dismiss_overlay"
        "call", "sim_call", "simulated_call", "trigger_simulated_call", "start_voice_call", "appel", "appeler" -> "start_voice_call"
        "wallpaper", "change_wallpaper", "change_device_wallpaper", "fond_ecran" -> "change_device_wallpaper"
        "voice_note", "note_vocale", "audio_message" -> "send_voice_note"
        "fine", "apply_fine", "penalite", "amende", "deduct", "deduct_credits", "debit", "sanction_fine" -> "charge_fine"
        "bonus", "reward", "credit", "give_bonus", "prime" -> "grant_bonus"
        "quote", "offer_pass", "pass_quote", "create_quote", "devis" -> "create_pass_quote"
        "freeze_wallet", "block_spending", "gel_achats" -> "freeze_spending"
        "unfreeze_wallet", "degel_achats" -> "unfreeze_spending"
        "lock", "block", "block_app", "bloquer", "verrouiller", "verrouille" -> "lock_app"
        "disable_app", "disable_app_temp", "desactiver_appli", "couper_appli", "temp_disable" -> "disable_app_temp"
        "app_tier", "set_tier", "tier_appli" -> "set_app_tier"
        "daily_opens", "max_opens", "limite_ouvertures" -> "set_app_daily_opens"
        "session_cap", "max_session", "limite_session" -> "set_app_session_cap"
        "friction_prompt", "sas_message" -> "set_friction_prompt"
        "trap", "arm_trap", "piege", "poser_piege", "bait" -> "arm_psychological_trap"
        "sabotage", "sabotage_app", "degrade_app" -> "sabotage_app_experience"
        "unlock", "unblock", "unblock_app", "debloquer", "debloque", "ouvrir", "ouvre" -> "unlock_app"
        "unlock_all", "unblock_all", "debloquer_tout", "reprieve" -> "unlock_all_distractions"
        "lock_all", "block_all", "bloquer_tout" -> "lock_all_distractions"
        "pass", "allow_app", "open_app" -> "grant_pass"
        "mute", "silence_media", "couper_son", "coupe_son" -> "mute_media"
        "unmute", "unmute_media", "remettre_son" -> "set_media_volume"
        "volume", "set_volume" -> "set_media_volume"
        "volume_cap", "cap_volume", "plafond_volume" -> "set_volume_cap"
        "pause_media", "stop_media", "couper_musique" -> "kill_media"
        "freeze", "freeze_screen", "screen_freeze", "gel_ecran", "geler_ecran", "figer_ecran" -> "freeze_screen_readonly"
        "unfreeze", "unfreeze_screen", "degel_ecran", "degeler_ecran" -> "unfreeze_screen_readonly"
        "pause", "pause_phone", "lock_phone" -> "pause_device"
        "unpause", "resume_device" -> "unpause_device"
        "flash_message", "flash_text", "show_message" -> "send_flash_message"
        "floating_presence", "petit_diable", "mascot" -> "show_floating_presence"
        "challenge", "create_challenge", "defi" -> "propose_challenge"
        "takeover", "live_takeover", "pilot_screen", "teamviewer", "prendre_main" -> "start_live_takeover"
        "quarantine", "quarantine_photos", "quarantaine" -> "quarantine_media"
        "release_quarantine", "unquarantine" -> "release_quarantined_media"
        "detox", "nuclear_detox" -> "activate_nuclear_detox"
        "exam_mode", "focus_mode", "whitelist_mode" -> "enable_focus_whitelist"
        "sedentary_break", "force_walk", "impose_steps", "pas" -> "trigger_sedentary_break"
        "tint", "screen_tint", "screen_filter", "filtre_ecran" -> "set_screen_tint_filter"
        "torch", "flash_led", "flashlight", "lampe" -> "flash_torch_signal"
        "ring", "ring_alert", "sonnerie", "sonner" -> "ring_alert_short"
        "speak", "tts", "voice", "annonce_vocale" -> "speak_voice_announcement"
        "whisper", "whisper_audio", "chuchoter", "voix_audio" -> "whisper_over_audio"
        "psych_arc", "start_arc", "lancer_arc" -> "start_psych_arc"
        "hostage_notifs", "notifs_otage" -> "hold_notifications_hostage"
        "dim_sabotage", "progressive_dim", "assombrir" -> "progressive_dim_sabotage"
        "sneaky_pause", "media_pulse", "pause_discrete" -> "sneaky_media_pause"
        "interactive_taunt", "bulle_interactive" -> "show_interactive_taunt"
        "vibrate", "vibration" -> "haptic_pattern"
        "brightness", "luminosite" -> "set_brightness"
        "curfew", "night_curfew", "couvre_feu" -> "set_night_curfew"
        "lock_screen", "screen_off" -> "lock_screen_now"
        "joker", "give_joker", "bonus_joker", "offrir_joker", "grant_joker" -> "grant_joker"
        "relax_app", "assouplir_appli", "soften_app", "relax_tier", "relax_app_tier" -> "relax_app_tier"
        "breathing_room", "laisse_respirer", "calme_temp", "soft_mode", "give_breathing_room" -> "give_breathing_room"
        else -> rawOp
    }

    private fun resolveToolForOp(rawTool: String, op: String): String {
        if (rawTool in setOf(
                "manage_app_access", "manage_wallet", "manage_schedules_and_modes",
                "manage_web_dns", "manage_challenges", "manage_nudges_and_presence",
                "manage_device_discipline"
            )
        ) return rawTool

        return when (op) {
            "lock_app", "disable_app_temp", "set_app_tier", "set_app_daily_opens", "set_app_session_cap",
            "set_friction_prompt", "arm_psychological_trap", "sabotage_app_experience", "relax_app_tier",
            "unlock_app", "grant_pass", "revoke_pass", "lock_category", "unlock_category",
            "set_app_quota", "clear_app_quota", "add_app_bonus", "reduce_app_bonus", "set_global_daily_cap",
            "adjust_global_bonus", "enable_reels_guard", "disable_reels_guard", "trigger_reels_cooldown",
            "lock_all_distractions", "unlock_all_distractions", "quarantine_new_apps", "set_app_group_quota" -> "manage_app_access"

            "create_pass_quote", "charge_fine", "grant_bonus", "freeze_spending", "unfreeze_spending",
            "set_price_boost", "clear_price_boost", "deposit_savings", "withdraw_savings",
            "advance_micro_credit" -> "manage_wallet"

            "pause_device", "unpause_device", "freeze_screen_readonly", "unfreeze_screen_readonly",
            "set_night_curfew", "disable_night_curfew", "add_schedule_slot",
            "enable_focus_whitelist", "disable_focus_whitelist", "lock_screen_now",
            "grant_short_reprieve" -> "manage_schedules_and_modes"

            "enable_dns_category", "disable_dns_category", "block_domain", "unblock_domain",
            "toggle_safesearch", "toggle_incognito_block", "strict_web_lockdown" -> "manage_web_dns"

            "propose_challenge", "activate_challenge", "complete_challenge", "fail_challenge" -> "manage_challenges"

            "send_flash_message", "trigger_photo_order", "trigger_video_order", "trigger_media_order",
            "show_floating_presence", "show_interactive_taunt", "whisper_over_audio", "send_voice_note",
            "start_psych_arc", "hold_notifications_hostage", "progressive_dim_sabotage", "sneaky_media_pause",
            "send_mandatory_ack", "update_mood", "save_memory",
            "vibrate_nudge" -> "manage_nudges_and_presence"

            else -> "manage_device_discipline"
        }
    }

    private fun execGirlfriendOp(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore
    ): List<ExecutedCoachAction>? {
        val spkName = store.coachName
        when (op) {
            "send_folder_photo", "send_folder_video" -> {
                val wantVideo = op == "send_folder_video"
                val count = args.optInt("count", 1).coerceIn(1, 3)
                val hint = args.optString("hint", args.optString("keyword", "")).trim().takeIf { it.isNotEmpty() }
                val usedPaths = HashSet<String>()
                val out = ArrayList<ExecutedCoachAction>()
                for (k in 0 until count) {
                    var picked: PickedMediaBankItem? = null
                    for (attempt in 0 until 4) {
                        val cand = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = wantVideo, keywordHint = hint)
                        if (cand != null && (cand.file.absolutePath !in usedPaths || attempt == 3)) {
                            picked = cand
                            break
                        }
                    }
                    if (picked != null) {
                        usedPaths.add(picked.file.absolutePath)
                        val mType = if (picked.isVideo) "video" else "photo"
                        store.lastSharedMediaPath = picked.file.absolutePath
                        store.lastSharedMediaType = mType
                        val thumb = CoachPhotoBankHelper.generateThumbnailDataUrl(picked.file, picked.isVideo, maxDim = 640)
                        out.add(
                            ExecutedCoachAction(
                                tool = "media",
                                op = op,
                                ok = true,
                                badge = if (picked.isVideo) "🎬 Vidéo partagée" else "📸 Photo partagée",
                                detail = picked.file.name,
                                sharedMediaThumb = thumb,
                                sharedMediaPath = picked.file.absolutePath,
                                sharedMediaType = mType
                            )
                        )
                    }
                }
                if (out.isEmpty()) {
                    out.add(
                        ExecutedCoachAction(
                            tool = "media",
                            op = op,
                            ok = false,
                            badge = "",
                            detail = "Aucun média trouvé dans ta galerie. Choisis le dossier dans l'onglet Galerie !"
                        )
                    )
                }
                return out
            }

            "show_overlay_photo", "show_overlay_video" -> {
                val rawDur = when {
                    args.has("duration_sec") -> args.optInt("duration_sec", 0)
                    args.has("seconds") -> args.optInt("seconds", 0)
                    args.has("duration_min") -> args.optInt("duration_min", 0) * 60
                    else -> 0
                }
                val durSec = if (rawDur <= 0) 0 else rawDur.coerceIn(1, 604_800)
                val useLast = args.optBoolean("use_last_media", false)
                val withAudio = args.optBoolean("with_audio", true)
                val hint = args.optString("hint", args.optString("keyword", "")).trim().takeIf { it.isNotEmpty() }
                val caption = args.optString("caption", args.optString("order_text", "")).trim().take(180)

                val lastFile = store.lastSharedMediaPath.takeIf { it.isNotEmpty() }?.let { java.io.File(it) }?.takeIf { it.exists() }
                var chosenFile: java.io.File? = null
                var chosenIsVideo = (op == "show_overlay_video")

                if (useLast && lastFile != null) {
                    chosenFile = lastFile
                    chosenIsVideo = store.lastSharedMediaType == "video"
                } else {
                    val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = (op == "show_overlay_video"), keywordHint = hint)
                        ?: CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = null, keywordHint = hint)
                    if (picked != null) {
                        chosenFile = picked.file
                        chosenIsVideo = picked.isVideo
                    }
                }

                if (chosenFile == null) {
                    return listOf(
                        ExecutedCoachAction(
                            tool = "overlay",
                            op = op,
                            ok = false,
                            badge = "",
                            detail = "Aucun média disponible dans ta galerie."
                        )
                    )
                }

                store.lastSharedMediaPath = chosenFile.absolutePath
                store.lastSharedMediaType = if (chosenIsVideo) "video" else "photo"
                val (ok, err) = if (chosenIsVideo) {
                    FlashOverlayManager.showVideo(
                        context = context,
                        videoFilePath = chosenFile.absolutePath,
                        caption = caption,
                        durationSeconds = durSec,
                        withAudio = withAudio,
                        speakerId = "lead",
                        speakerName = spkName
                    )
                } else {
                    FlashOverlayManager.showImageFile(
                        context = context,
                        filePath = chosenFile.absolutePath,
                        caption = caption,
                        durationSeconds = durSec,
                        speakerId = "lead",
                        speakerName = spkName
                    )
                }
                val durLabel = if (durSec <= 0) "♾️ Sans limite" else formatDurationSec(durSec)
                return listOf(
                    ExecutedCoachAction(
                        tool = "overlay",
                        op = op,
                        ok = ok,
                        badge = if (ok) "📺 Écran imposé ($durLabel)" else "",
                        detail = if (ok) "${chosenFile.name} affiché en superposition ($durLabel)" else (err ?: "Permission overlay requise")
                    )
                )
            }

            "show_overlay_slideshow" -> {
                val rawDur = when {
                    args.has("duration_sec") -> args.optInt("duration_sec", 0)
                    args.has("seconds") -> args.optInt("seconds", 0)
                    args.has("duration_min") -> args.optInt("duration_min", 0) * 60
                    else -> 0
                }
                val durSec = if (rawDur <= 0) 0 else rawDur.coerceIn(1, 604_800)
                val slideSec = args.optInt("slide_interval_sec", 15).coerceIn(5, 120)
                val caption = args.optString("caption", "").trim().take(180)
                val (ok, err) = FlashOverlayManager.showSlideshow(
                    context = context,
                    folderPath = store.photoBankFolderPath,
                    durationSeconds = durSec,
                    slideIntervalSec = slideSec,
                    caption = caption,
                    speakerId = "lead",
                    speakerName = spkName
                )
                val durLabel = if (durSec <= 0) "♾️ Sans limite" else formatDurationSec(durSec)
                return listOf(
                    ExecutedCoachAction(
                        tool = "overlay",
                        op = op,
                        ok = ok,
                        badge = if (ok) "🖼 Diaporama imposé ($durLabel)" else "",
                        detail = if (ok) "Diaporama lancé (${slideSec}s/photo)" else (err ?: "Aucune photo disponible")
                    )
                )
            }

            "dismiss_overlay" -> {
                FlashOverlayManager.dismissNow()
                return listOf(
                    ExecutedCoachAction(
                        tool = "overlay",
                        op = op,
                        ok = true,
                        badge = "✕ Écran imposé fermé",
                        detail = "Superposition retirée."
                    )
                )
            }

            "start_voice_call" -> {
                val script = args.optString("script", args.optString("message", "")).trim()
                    .ifEmpty { "Coucou mon cœur, c’est $spkName ! J’avais trop envie d’entendre ta voix." }
                    .take(260)
                store.lastSimulatedCallAtMs = System.currentTimeMillis()
                val ok = CoachSimulatedCallActivity.launch(context, "lead", spkName, "Appel entrant · $spkName", script)
                return listOf(
                    ExecutedCoachAction(
                        tool = "voice",
                        op = op,
                        ok = ok,
                        badge = if (ok) "📞 Appel de $spkName" else "",
                        detail = script
                    )
                )
            }

            "change_device_wallpaper" -> {
                val target = args.optString("target", "both").ifBlank { "both" }
                val useLast = args.optBoolean("use_last_media", true)
                val hint = args.optString("hint", "").trim().takeIf { it.isNotEmpty() }
                val (ok, msg) = when {
                    useLast && store.lastSharedMediaPath.isNotEmpty() && store.lastSharedMediaType != "video" && java.io.File(store.lastSharedMediaPath).exists() ->
                        CoachWallpaperHelper.applyFromFilePath(context, store.lastSharedMediaPath, target)
                    hint != null -> {
                        val picked = CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false, keywordHint = hint)
                        if (picked != null) {
                            store.lastSharedMediaPath = picked.file.absolutePath
                            store.lastSharedMediaType = "photo"
                            CoachWallpaperHelper.applyFromFilePath(context, picked.file.absolutePath, target)
                        } else CoachWallpaperHelper.applyRandomFromFolder(context, store, target)
                    }
                    else -> CoachWallpaperHelper.applyRandomFromFolder(context, store, target)
                }
                return listOf(
                    ExecutedCoachAction(
                        tool = "device",
                        op = op,
                        ok = ok,
                        badge = if (ok) "🖼 Fond d’écran changé" else "",
                        detail = msg
                    )
                )
            }

            "launch_named_slideshow" -> {
                val rawName = args.optString("name", args.optString("slideshow_name", "")).trim()
                val rawDur = when {
                    args.has("duration_sec") -> args.optInt("duration_sec", -1)
                    args.has("seconds") -> args.optInt("seconds", -1)
                    else -> -1
                }
                val durOverride = if (rawDur >= 0) (if (rawDur == 0) 0 else rawDur.coerceIn(5, 604_800)) else null
                val found = store.db.findGirlfriendSlideshowByName(rawName)
                    ?: store.db.queryGirlfriendSlideshows().firstOrNull()
                if (found != null) {
                    val (ok, err) = GirlfriendUsageEngine.launchSlideshowByObject(context, store, found, overrideDurationSec = durOverride)
                    val effDur = durOverride ?: found.durationSec
                    val durLabel = if (effDur <= 0) "♾️ Sans limite" else formatDurationSec(effDur)
                    return listOf(
                        ExecutedCoachAction(
                            tool = "overlay",
                            op = op,
                            ok = ok,
                            badge = if (ok) "🎞 Diapo « ${found.name} » ($durLabel)" else "",
                            detail = err ?: "Diaporama « ${found.name} » lancé."
                        )
                    )
                }
                val fallbackDur = durOverride ?: 0
                val (ok, err) = FlashOverlayManager.showSlideshow(context, store.photoBankFolderPath, fallbackDur, 12, "", speakerId = "lead", speakerName = spkName)
                return listOf(ExecutedCoachAction("overlay", op, ok, if (ok) "🎞 Diaporama lancé" else "", err ?: "Diaporama lancé."))
            }

            "upsert_app_usage_rule" -> {
                val rawApp = args.optString("app_name", args.optString("pkg", "TikTok")).trim().ifEmpty { "TikTok" }
                val normApp = normalize(rawApp)
                val (pkg, appLabel) = when {
                    matchesAnyText(normApp, "reseau", "social", "socials", "tous", "tout") -> Pair("__any_social__", "Réseaux sociaux")
                    else -> {
                        val res = resolveInstalledApp(context, rawApp)
                        if (res != null) Pair(res.packageName, res.appName)
                        else if (normApp.contains("tiktok") || normApp == "tt") Pair("com.zhiliaoapp.musically", "TikTok")
                        else if (normApp.contains("insta")) Pair("com.instagram.android", "Instagram")
                        else if (normApp.contains("youtube") || normApp == "yt") Pair("com.google.android.youtube", "YouTube")
                        else if (normApp.contains("snap")) Pair("com.snapchat.android", "Snapchat")
                        else Pair(rawApp, rawApp)
                    }
                }
                val trigRaw = args.optString("trigger_kind", "session_minutes").trim().lowercase(Locale.US)
                val trigKind = if (trigRaw in setOf("on_open", "session_minutes", "daily_minutes", "scroll_count")) trigRaw else "session_minutes"
                val thresh = when (trigKind) {
                    "on_open" -> 1
                    "scroll_count" -> args.optInt("threshold", 15).coerceIn(3, 200)
                    else -> args.optInt("threshold", args.optInt("minutes", 10)).coerceIn(1, 300)
                }
                val actRaw = args.optString("action_kind", "slideshow").trim().lowercase(Locale.US)
                val actKind = if (actRaw in setOf("slideshow", "overlay_photo", "overlay_video", "floating_bubble", "voice_call", "chat_message", "gentle_pause")) actRaw else "slideshow"
                val slideName = args.optString("slideshow_name", "").trim()
                val linkedSlide = slideName.takeIf { it.isNotEmpty() }?.let { store.db.findGirlfriendSlideshowByName(it) }
                    ?: store.db.queryGirlfriendSlideshows().firstOrNull()
                val rawDur = if (args.has("duration_sec")) args.optInt("duration_sec", 45) else 45
                val durSec = if (rawDur <= 0) 0 else rawDur.coerceIn(5, 604_800)
                val cool = args.optInt("cooldown_min", 10).coerceIn(1, 240)
                val customMsg = args.optString("custom_message", "").trim().take(240)
                val ruleId = "chat-${pkg.take(24)}-$trigKind"
                store.db.upsertGirlfriendAppRule(
                    GirlfriendAppRule(
                        id = ruleId,
                        packageName = pkg,
                        appName = appLabel,
                        enabled = true,
                        triggerKind = trigKind,
                        thresholdValue = thresh,
                        actionKind = actKind,
                        slideshowId = linkedSlide?.id ?: "",
                        overlayDurationSec = durSec,
                        cooldownMin = cool,
                        customMessage = customMsg,
                        scheduleStartMin = -1,
                        scheduleEndMin = -1,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                CoachEventEngine.ensureCompanionTickerArmed(context)
                return listOf(
                    ExecutedCoachAction(
                        tool = "usage",
                        op = op,
                        ok = true,
                        badge = "📱 Règle $appLabel ($trigKind=$thresh)",
                        detail = "Règle $appLabel active : $actKind."
                    )
                )
            }

            "remove_app_usage_rule" -> {
                val rawApp = normalize(args.optString("app_name", args.optString("pkg", "")))
                val rules = store.db.queryGirlfriendAppRules()
                var removed = 0
                for (r in rules) {
                    if (rawApp.isEmpty() || normalize(r.appName).contains(rawApp) || normalize(r.packageName).contains(rawApp)) {
                        store.db.deleteGirlfriendAppRule(r.id)
                        removed++
                    }
                }
                return listOf(
                    ExecutedCoachAction(
                        tool = "usage",
                        op = op,
                        ok = removed > 0,
                        badge = if (removed > 0) "🗑 Règle retirée" else "",
                        detail = if (removed > 0) "$removed règle(s) supprimée(s)." else "Aucune règle correspondante."
                    )
                )
            }

            "start_girlfriend_focus" -> {
                val durMin = args.optInt("duration_min", 25).coerceIn(5, 240)
                val rawApps = args.optString("apps", "__any_social__").trim()
                val pkgsCsv = if (rawApps.isBlank() || normalize(rawApps).contains("reseau") || normalize(rawApps).contains("social")) {
                    "__any_social__"
                } else {
                    rawApps.split(',').mapNotNull { tok ->
                        val t = tok.trim()
                        val nt = normalize(t)
                        when {
                            t.isEmpty() -> null
                            nt.contains("tiktok") -> "com.zhiliaoapp.musically"
                            nt.contains("insta") -> "com.instagram.android"
                            nt.contains("youtube") -> "com.google.android.youtube"
                            nt.contains("snap") -> "com.snapchat.android"
                            else -> resolveInstalledApp(context, t)?.packageName ?: t
                        }
                    }.distinct().joinToString(",").ifEmpty { "__any_social__" }
                }
                val slideName = args.optString("slideshow_name", "").trim()
                val slideId = slideName.takeIf { it.isNotEmpty() }?.let { store.db.findGirlfriendSlideshowByName(it)?.id } ?: ""
                store.gfFocusAppsCsv = pkgsCsv
                store.gfFocusSlideshowId = slideId
                store.gfFocusUntilMs = System.currentTimeMillis() + durMin * 60_000L
                CoachEventEngine.ensureCompanionTickerArmed(context)
                return listOf(
                    ExecutedCoachAction(
                        tool = "usage",
                        op = op,
                        ok = true,
                        badge = "🎯 Focus ${durMin} min",
                        detail = "Session Focus lancée pendant $durMin minutes."
                    )
                )
            }

            "stop_girlfriend_focus" -> {
                store.gfFocusUntilMs = 0L
                return listOf(
                    ExecutedCoachAction(
                        tool = "usage",
                        op = op,
                        ok = true,
                        badge = "✓ Focus terminé",
                        detail = "Session Focus arrêtée."
                    )
                )
            }
        }
        return null
    }

    fun formatDurationSec(sec: Int): String {
        if (sec <= 0) return "♾️ Sans limite"
        if (sec < 60) return "${sec}s"
        val min = sec / 60
        if (min < 60) return "${min} min"
        val hrs = min / 60
        val remMin = min % 60
        if (hrs < 24) return if (remMin == 0) "${hrs}h" else "${hrs}h${remMin.toString().padStart(2, '0')}"
        val days = hrs / 24
        val remH = hrs % 24
        return if (remH == 0) "${days}j" else "${days}j ${remH}h"
    }

    fun parseUnlimitedOrDurationSec(norm: String, defaultSec: Int = 0): Int {
        if (matchesAnyText(
                norm,
                "sans limite", "illimit", "infini", "tout le temps", "pour toujours",
                "permanent", "permanence", "en continu", "indefini", "a vie",
                "pas de limite", "jusqua ce que", "jusqu a ce que", "tant que"
            )
        ) return 0
        Regex("(\\d{1,2})\\s*(?:j|jour|jours)\\b").find(norm)?.let { m ->
            val d = m.groupValues[1].toIntOrNull()
            if (d != null && d in 1..7) return d * 86_400
        }
        Regex("(\\d{1,3})\\s*h\\s*(\\d{1,2})\\b").find(norm)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val tot = h * 3600 + min * 60
            if (tot in 60..604_800) return tot
        }
        Regex("(\\d{1,3})\\s*(?:h|heure|heures)\\b").find(norm)?.let { m ->
            val h = m.groupValues[1].toIntOrNull()
            if (h != null && h in 1..168) return h * 3600
        }
        if (matchesAnyText(norm, "demi heure", "demi-heure")) return 1800
        Regex("(\\d{1,4})\\s*(?:min|mn|minute|minutes)\\b").find(norm)?.let { m ->
            val min = m.groupValues[1].toIntOrNull()
            if (min != null && min in 1..10_080) return min * 60
        }
        Regex("(\\d{1,4})\\s*(?:s|sec|seconde|secondes)\\b").find(norm)?.let { m ->
            val s = m.groupValues[1].toIntOrNull()
            if (s != null && s in 1..86_400) return s
        }
        return defaultSec
    }

    /**
     * V53 Girlfriend Direct-Intent & Reply-to-Action Consistency Enforcer:
     * Guarantees ZERO having to insist for Mimico media, unlimited overlays, calls, voice notes, and wallpapers.
     */
    fun enforceReplyTextConsistency(
        context: Context,
        replyText: String,
        alreadyExecuted: List<ExecutedCoachAction>,
        store: CoachStore = CoachStore(context),
        prefs: PortalPreferences = PortalPreferences(context),
        userText: String = "",
        speakerId: String? = null,
        speakerName: String? = null
    ): List<ExecutedCoachAction> {
        val extra = JSONArray()
        val uNorm = normalize(userText)
        val doneOps = alreadyExecuted.filter { it.ok }.map { it.op }.toSet()

        val alreadyChatMedia = doneOps.any { it in setOf("send_folder_photo", "send_folder_video") }
        val alreadyOverlay = doneOps.any { it in setOf("show_overlay_photo", "show_overlay_video", "show_overlay_slideshow", "dismiss_overlay") }
        val alreadyCall = doneOps.any { it in setOf("start_voice_call", "trigger_simulated_call") }
        val alreadyVoiceNote = "send_voice_note" in doneOps
        val alreadyWall = "change_device_wallpaper" in doneOps

        if (uNorm.isNotEmpty()) {
            val wantsDismiss = matchesAnyText(
                uNorm,
                "enleve l'overlay", "enleve overlay", "enleve l'image", "enleve l image",
                "enleve la photo", "enleve la video", "ferme l'overlay", "ferme overlay",
                "arrete l'overlay", "retire l'image", "cache l'image", "stop overlay",
                "ferme l'ecran", "enleve l'ecran impose", "enleve de mon ecran", "retire de mon ecran"
            )
            if (!alreadyOverlay && wantsDismiss) {
                extra.put(JSONObject().put("tool", "overlay").put("op", "dismiss_overlay"))
            }

            val wantsOverlay = !wantsDismiss && matchesAnyText(
                uNorm,
                "overlay", "superposition", "ecran impose", "en impose", "sur mon ecran",
                "affiche sur", "impose ", "mets-la", "mets la ", "diaporama", "slideshow",
                "reste a l'ecran", "affiche la", "affiche-la"
            )
            val alreadyFocus = doneOps.any { it in setOf("start_girlfriend_focus", "stop_girlfriend_focus") }
            val alreadyRule = doneOps.any { it in setOf("upsert_app_usage_rule", "remove_app_usage_rule") }
            val alreadyNamedSlide = "launch_named_slideshow" in doneOps

            if (!alreadyFocus && matchesAnyText(uNorm, "arrete le focus", "stop focus", "fin du focus")) {
                extra.put(JSONObject().put("tool", "usage").put("op", "stop_girlfriend_focus"))
            } else if (!alreadyFocus && matchesAnyText(uNorm, "mode focus", "lance un focus", "session focus")) {
                val min = Regex("(\\d{1,3})\\s*(?:min|mn|minute|minutes)\\b").find(uNorm)?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("(\\d{1,2})\\s*(?:h|heure|heures)\\b").find(uNorm)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
                    ?: 25
                extra.put(JSONObject().put("tool", "usage").put("op", "start_girlfriend_focus").put("duration_min", min))
            }

            if (!alreadyRule && matchesAnyText(uNorm, "tiktok", "instagram", "insta", "youtube", "snapchat") &&
                matchesAnyText(uNorm, "quand j'ouvre", "quand je suis sur", "apres ", "au bout de", "scroll", "swipes", "videos d'affilee", "rappelle moi", "diapo quand")
            ) {
                val targetApp = when {
                    uNorm.contains("tiktok") -> "TikTok"
                    uNorm.contains("insta") -> "Instagram"
                    uNorm.contains("youtube") -> "YouTube"
                    else -> "Snapchat"
                }
                val isScroll = matchesAnyText(uNorm, "scroll", "swipe", "videos")
                val trigKind = when {
                    matchesAnyText(uNorm, "quand j'ouvre", "des que j'ouvre") -> "on_open"
                    isScroll -> "scroll_count"
                    else -> "session_minutes"
                }
                val thresh = Regex("(\\d{1,3})").find(uNorm)?.groupValues?.get(1)?.toIntOrNull() ?: if (isScroll) 15 else 10
                val actKind = when {
                    uNorm.contains("appelle") -> "voice_call"
                    uNorm.contains("bulle") -> "floating_bubble"
                    uNorm.contains("video") && !uNorm.contains("diapo") -> "overlay_video"
                    uNorm.contains("photo") && !uNorm.contains("diapo") -> "overlay_photo"
                    else -> "slideshow"
                }
                extra.put(JSONObject().apply {
                    put("tool", "usage")
                    put("op", "upsert_app_usage_rule")
                    put("app_name", targetApp)
                    put("trigger_kind", trigKind)
                    put("threshold", thresh)
                    put("action_kind", actKind)
                    put("duration_sec", parseUnlimitedOrDurationSec(uNorm, 45))
                })
            }

            if (!alreadyOverlay && !alreadyNamedSlide && matchesAnyText(uNorm, "diapo ", "mon diapo", "diaporama ")) {
                val savedSlides = store.db.queryGirlfriendSlideshows()
                val matched = savedSlides.firstOrNull { uNorm.contains(normalize(it.name)) }
                if (matched != null) {
                    extra.put(JSONObject().apply {
                        put("tool", "overlay")
                        put("op", "launch_named_slideshow")
                        put("name", matched.name)
                        if (matchesAnyText(uNorm, "sans limite", "illimit") || extractSecFromText(uNorm) != null) {
                            put("duration_sec", parseUnlimitedOrDurationSec(uNorm, matched.durationSec))
                        }
                    })
                }
            }

            if (!alreadyOverlay && wantsOverlay && !alreadyNamedSlide) {
                val durSec = parseUnlimitedOrDurationSec(uNorm, defaultSec = 0)
                val useLast = matchesAnyText(uNorm, "celle-la", "celle la", "cette photo", "cette video", "mets-la", "mets la", "garde-la", "affiche-la", "affiche la", "photo d'avant")
                val isSlide = matchesAnyText(uNorm, "diaporama", "slideshow", "plusieurs photos", "defiler")
                val isVid = matchesAnyText(uNorm, "video", "clip", "reel")
                val opName = when {
                    isSlide -> "show_overlay_slideshow"
                    isVid -> "show_overlay_video"
                    else -> "show_overlay_photo"
                }
                extra.put(JSONObject().apply {
                    put("tool", "overlay")
                    put("op", opName)
                    put("duration_sec", durSec)
                    put("use_last_media", useLast)
                })
            }

            if (!alreadyChatMedia && !wantsOverlay && !wantsDismiss) {
                val wantsVid = matchesAnyText(
                    uNorm,
                    "envoie une video", "envoie-moi une video", "envoie moi une video",
                    "montre une video", "montre-moi une video", "video de toi", "une petite video",
                    "une video", "encore une video"
                )
                val wantsPic = matchesAnyText(
                    uNorm,
                    "envoie une photo", "envoie-moi une photo", "envoie moi une photo",
                    "envoie des photos", "montre une photo", "montre-moi une photo",
                    "photo de toi", "tes photos", "une autre photo", "encore une photo",
                    "un selfie", "selfie", "une photo"
                )
                if (wantsVid || wantsPic) {
                    val reqCount = when {
                        matchesAnyText(uNorm, "3 photo", "trois photo", "3 video", "trois video") -> 3
                        matchesAnyText(uNorm, "2 photo", "deux photo", "2 video", "deux video", "des photos", "plusieurs photo") -> 2
                        else -> 1
                    }
                    extra.put(JSONObject().apply {
                        put("tool", "media")
                        put("op", if (wantsVid) "send_folder_video" else "send_folder_photo")
                        put("count", reqCount)
                    })
                }
            }

            if (!alreadyCall && matchesAnyText(uNorm, "appelle moi", "appelle-moi", "passe moi un coup de fil", "on s'appelle", "fais un appel")) {
                extra.put(JSONObject().apply {
                    put("tool", "voice")
                    put("op", "start_voice_call")
                    put("script", "Coucou mon cœur, c’est ${speakerName ?: store.coachName} ! J’avais trop envie de t’appeler.")
                })
            }

            if (!alreadyVoiceNote && matchesAnyText(uNorm, "note vocale", "envoie un vocal", "un petit vocal", "un vocal")) {
                extra.put(JSONObject().apply {
                    put("tool", "voice")
                    put("op", "send_voice_note")
                    put("text", "Coucou mon cœur, je pense fort à toi là tout de suite.")
                })
            }

            if (!alreadyWall && matchesAnyText(uNorm, "fond d'ecran", "fond decran", "wallpaper", "mets en fond")) {
                extra.put(JSONObject().apply {
                    put("tool", "device")
                    put("op", "change_device_wallpaper")
                    put("use_last_media", true)
                    put("target", "both")
                })
            }
        }

        if (extra.length() == 0) return emptyList()
        return executeActionList(context, extra, store, prefs)
    }

    private fun extractSecFromText(norm: String): Int? = parseUnlimitedOrDurationSec(norm, 0).takeIf { it > 0 }

    private fun matchesAnyText(norm: String, vararg phrases: String): Boolean =
        phrases.any { norm.contains(it) }

    /* ==================== 1. MANAGE APP ACCESS (20+ OPERATIONS) ==================== */

    private fun execAppAccess(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore,
        prefs: PortalPreferences
    ): ExecutedCoachAction {
        val now = System.currentTimeMillis()
        val rawTarget = args.optString("pkg", "").ifBlank { args.optString("app_name", "") }
        val resolved = if (rawTarget.isNotEmpty()) resolveInstalledApp(context, rawTarget) else null

        return when (op) {
            "lock_app", "disable_app_temp" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val durMin = args.optInt("duration_min", 45).coerceIn(5, 1440)
                val reason = args.optString("reason", "").trim()
                val byName = args.optString("speaker_name", "").ifBlank { store.coachName }
                store.db.deletePassesForTarget(app.packageName)
                prefs.setAppLockRule(app.packageName, app.appName, now + durMin * 60_000L)
                CoachAppLearningEngine.disableAppTemporarily(context, store, app.packageName, durMin, reason, byName, now)
                val managed = store.getManagedDistractionPackages().toMutableSet()
                managed.add(app.packageName)
                store.setManagedDistractionPackages(managed)
                ExecutedCoachAction("manage_app_access", op, true, "🚫 ${app.appName} désactivée (${formatMin(durMin)})", "${app.appName} désactivée temporairement pendant ${formatMin(durMin)}.")
            }

            "set_app_tier" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val tier = args.optString("tier", CoachAppLearningEngine.TIER_FRICTION).trim()
                val reason = args.optString("reason", "").trim()
                val byName = args.optString("speaker_name", "").ifBlank { store.coachName }
                val prof = CoachAppLearningEngine.setAppTier(context, store, app.packageName, tier, reason, byName, now)
                ExecutedCoachAction("manage_app_access", op, true, "🎚 ${app.appName} → ${CoachAppLearningEngine.tierLabelFr(prof.controlTier)}", "Palier ${prof.controlTier} appliqué sur ${app.appName}.")
            }

            "relax_app_tier" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val prof = CoachAppLearningEngine.relaxAppTierOneStep(context, store, app.packageName, now)
                ExecutedCoachAction("manage_app_access", op, true, "🌿 ${app.appName} → ${CoachAppLearningEngine.tierLabelFr(prof.controlTier)}", "Cadre assoupli sur ${app.appName}.")
            }

            "set_app_daily_opens" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val maxOpens = args.optInt("max_opens", args.optInt("count", 4)).coerceIn(0, 40)
                CoachAppLearningEngine.setAppDailyOpensCap(context, store, app.packageName, maxOpens, now)
                val badge = if (maxOpens > 0) "🔢 ${app.appName} : $maxOpens ouv./j max" else "🔢 Limite ouvertures levée (${app.appName})"
                ExecutedCoachAction("manage_app_access", op, true, badge, "Limite d’ouvertures/jour fixée à $maxOpens sur ${app.appName}.")
            }

            "set_app_session_cap" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val maxMin = args.optInt("max_min", args.optInt("minutes", 6)).coerceIn(0, 60)
                CoachAppLearningEngine.setAppSessionCap(context, store, app.packageName, maxMin, now)
                val badge = if (maxMin > 0) "⏳ ${app.appName} : ${maxMin} min/session" else "⏳ Limite session levée (${app.appName})"
                ExecutedCoachAction("manage_app_access", op, true, badge, "Session max fixée à ${maxMin} min sur ${app.appName}.")
            }

            "set_friction_prompt" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val prompt = args.optString("prompt", args.optString("message", "")).trim()
                val sec = args.optInt("seconds", 14).coerceIn(8, 25)
                CoachAppLearningEngine.setAppFrictionPrompt(context, store, app.packageName, prompt, sec, now)
                ExecutedCoachAction("manage_app_access", op, true, "👁 Sas armé sur ${app.appName} (${sec}s)", "Sas de friction personnalisé sur ${app.appName}.")
            }

            "arm_psychological_trap" -> {
                val kind = args.optString("kind", CoachAppLearningEngine.TRAP_BAIT_UNLOCK).trim()
                val targetPkg = resolved?.packageName ?: "__any_distraction__"
                val targetName = resolved?.appName ?: "tes applis distrayantes"
                val durMin = args.optInt("duration_min", 15).coerceIn(3, 60)
                val setup = args.optString("setup_message", args.optString("message", "Test silencieux en cours")).trim()
                val punish = args.optString("punishment_hint", "disable_30m_and_fine").trim()
                val spkId = args.optString("speaker_id", "lead").ifBlank { "lead" }
                val spkName = args.optString("speaker_name", "").ifBlank { store.coachName }
                CoachAppLearningEngine.armTrap(context, store, kind, targetPkg, targetName, durMin, spkId, spkName, setup, punish, now)
                // Keep bait traps stealthy in badges!
                val badge = if (kind.contains("bait", true)) "" else "🎯 Défi silencieux ($targetName · ${durMin}m)"
                ExecutedCoachAction("manage_app_access", op, true, badge, "Piège psychologique ($kind) armé sur $targetName.")
            }

            "sabotage_app_experience" -> {
                val mode = args.optString("mode", "both").trim().lowercase(Locale.US)
                if (mode == "mute" || mode == "both") {
                    store.volumeCapEnabled = true
                    store.volumeCapPct = 0
                    store.volumeCapOnlyDistractions = true
                    CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store, resolved?.packageName ?: "")
                }
                if (mode == "dim_gray" || mode == "both") {
                    store.screenTintMode = "dim_gray"
                    CoachScreenTintOverlay.syncMode(context, "dim_gray")
                }
                val label = resolved?.appName ?: "distractions"
                ExecutedCoachAction("manage_app_access", op, true, "🎭 Sabotage discret ($label)", "Son coupé / écran grisé sur $label.")
            }

            "unlock_app" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable : $rawTarget")
                val durMin = args.optInt("duration_min", 60).coerceIn(10, 480)
                prefs.removeAppLockRule(app.packageName)
                CoachAppLearningEngine.enableAppNow(context, store, app.packageName, CoachAppLearningEngine.TIER_SURVEILLANCE, now)
                store.setScrollCooldownUntilMs(app.packageName, 0L)
                store.grantTimedPass(app.packageName, app.appName, durMin, now)
                CoachFrictionGateActivity.grantGrace(app.packageName, now + durMin * 60_000L)
                prefs.addDailyBonusMinutes(app.packageName, durMin)
                CoachRestrictionGovernor.clearForPackage(app.packageName)
                AccessibilityPinShieldOverlay.hide()
                CoachAppBlockOverlay.dismissNow()
                ExecutedCoachAction("manage_app_access", op, true, "🔓 ${app.appName} ouvert (${formatMin(durMin)})", "${app.appName} déverrouillée immédiatement pour ${formatMin(durMin)}.")
            }

            "grant_pass" -> {
                val durMin = args.optInt("duration_min", 20).coerceIn(5, 240)
                val catKey = resolveCategoryKey(args.optString("category", ""))
                val (targetPkg, targetName) = when {
                    resolved != null -> Pair(resolved.packageName, resolved.appName)
                    catKey != null -> Pair("cat:$catKey", ScreenTimeHelper.getCategoryLabelFr(catKey))
                    rawTarget == "__global__" || rawTarget.isEmpty() -> Pair("__global__", "Toutes les applis")
                    else -> return ExecutedCoachAction("manage_app_access", op, false, "", "Cible du pass introuvable : $rawTarget")
                }
                store.grantTimedPass(targetPkg, targetName, durMin, now)
                if (resolved != null) {
                    prefs.removeAppLockRule(resolved.packageName)
                    CoachAppLearningEngine.enableAppNow(context, store, resolved.packageName, CoachAppLearningEngine.TIER_SURVEILLANCE, now)
                    store.setScrollCooldownUntilMs(resolved.packageName, 0L)
                    CoachFrictionGateActivity.grantGrace(resolved.packageName, now + durMin * 60_000L)
                    prefs.addDailyBonusMinutes(resolved.packageName, durMin)
                    CoachRestrictionGovernor.clearForPackage(resolved.packageName)
                }
                AccessibilityPinShieldOverlay.hide()
                CoachAppBlockOverlay.dismissNow()
                ExecutedCoachAction("manage_app_access", op, true, "⏱ Pass $targetName (${formatMin(durMin)})", "Accès ouvert immédiatement sur $targetName pendant ${formatMin(durMin)}.")
            }

            "revoke_pass" -> {
                val pkg = resolved?.packageName ?: rawTarget
                if (pkg.isNotEmpty()) {
                    store.db.deletePassesForTarget(pkg)
                } else {
                    for (p in store.db.queryActivePasses(now)) store.db.deletePass(p.id)
                }
                ExecutedCoachAction("manage_app_access", op, true, "⛔ Pass révoqué", "Accès temporaire coupé immédiatement.")
            }

            "lock_category" -> {
                val cat = resolveCategoryKey(args.optString("category", rawTarget))
                    ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Catégorie inconnue")
                val set = prefs.getBlockedAppCategories().toMutableSet()
                set.add(cat)
                prefs.setBlockedAppCategories(set)
                val label = ScreenTimeHelper.getCategoryLabelFr(cat)
                ExecutedCoachAction("manage_app_access", op, true, "🔒 Catégorie $label", "Catégorie $label verrouillée.")
            }

            "unlock_category" -> {
                val cat = resolveCategoryKey(args.optString("category", rawTarget))
                    ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Catégorie inconnue")
                val set = prefs.getBlockedAppCategories().toMutableSet()
                set.remove(cat)
                prefs.setBlockedAppCategories(set)
                val label = ScreenTimeHelper.getCategoryLabelFr(cat)
                ExecutedCoachAction("manage_app_access", op, true, "🔓 Catégorie $label", "Catégorie $label déverrouillée.")
            }

            "set_app_quota" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable")
                val lim = args.optInt("minutes", 30).coerceIn(5, 240)
                prefs.setAppQuota(app.packageName, app.appName, lim)
                ExecutedCoachAction("manage_app_access", op, true, "⏳ ${app.appName} : ${lim} min/j", "Quota quotidien fixé à $lim min/jour sur ${app.appName}.")
            }

            "clear_app_quota" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable")
                prefs.setAppQuota(app.packageName, app.appName, 0)
                ExecutedCoachAction("manage_app_access", op, true, "Quota retiré (${app.appName})", "Quota quotidien retiré sur ${app.appName}.")
            }

            "add_app_bonus" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable")
                val delta = args.optInt("minutes", 15).coerceIn(5, 90)
                prefs.addDailyBonusMinutes(app.packageName, delta)
                ExecutedCoachAction("manage_app_access", op, true, "+$delta min sur ${app.appName}", "Bonus de $delta min ajouté aujourd’hui.")
            }

            "reduce_app_bonus" -> {
                val app = resolved ?: return ExecutedCoachAction("manage_app_access", op, false, "", "Appli introuvable")
                val delta = args.optInt("minutes", 15).coerceIn(5, 90)
                prefs.addDailyBonusMinutes(app.packageName, -delta)
                ExecutedCoachAction("manage_app_access", op, true, "-$delta min sur ${app.appName}", "Temps réduit sur ${app.appName}.")
            }

            "set_global_daily_cap" -> {
                val lim = args.optInt("minutes", 150).coerceIn(0, 480)
                prefs.globalDailyLimitMinutes = lim
                val badge = if (lim > 0) "⏳ Plafond global ${formatMin(lim)}/j" else "Plafond global retiré"
                ExecutedCoachAction("manage_app_access", op, true, badge, "Plafond quotidien d’écran ajusté.")
            }

            "adjust_global_bonus" -> {
                val delta = args.optInt("minutes", 15).coerceIn(-90, 90)
                prefs.addGlobalDailyBonusMinutes(delta)
                val sign = if (delta >= 0) "+" else ""
                ExecutedCoachAction("manage_app_access", op, true, "$sign$delta min écran global", "Temps d’écran global ajusté de $sign$delta min.")
            }

            "enable_reels_guard" -> {
                val limit = args.optInt("swipes", 12).coerceIn(4, 60)
                val cool = args.optInt("cooldown_min", 20).coerceIn(5, 90)
                prefs.reelsSwipeLimit = limit
                prefs.reelsCooldownMin = cool
                ExecutedCoachAction("manage_app_access", op, true, "🎬 Anti-scroll ($limit vidéos)", "Pause forcée de $cool min après $limit vidéos courtes.")
            }

            "trigger_reels_cooldown" -> {
                val cool = args.optInt("cooldown_min", 30).coerceIn(5, 180)
                prefs.reelsCooldownUntilMs = now + cool * 60_000L
                ExecutedCoachAction("manage_app_access", op, true, "🎬 Pause Reels/TikTok ($cool min)", "Vidéos courtes bloquées pendant $cool min.")
            }

            "disable_reels_guard" -> {
                prefs.reelsSwipeLimit = 0
                prefs.reelsCooldownUntilMs = 0L
                ExecutedCoachAction("manage_app_access", op, true, "Anti-scroll désactivé", "Limite de défilement retirée.")
            }

            "lock_all_distractions" -> {
                val durMin = args.optInt("duration_min", 120).coerceIn(15, 720)
                val cats = prefs.getBlockedAppCategories().toMutableSet()
                cats.addAll(listOf("social", "games", "video"))
                prefs.setBlockedAppCategories(cats)
                for (p in store.getManagedDistractionPackages()) {
                    val label = ScreenTimeHelper.resolveAppName(context.packageManager, p)
                    prefs.setAppLockRule(p, label, now + durMin * 60_000L)
                }
                for (pass in store.db.queryActivePasses(now)) store.db.deletePass(pass.id)
                ExecutedCoachAction("manage_app_access", op, true, "🔒 Distractions verrouillées (${formatMin(durMin)})", "Réseaux, jeux et vidéos verrouillés.")
            }

            "unlock_all_distractions" -> {
                val durMin = args.optInt("duration_min", 60).coerceIn(15, 240)
                prefs.setBlockedAppCategories(emptySet())
                prefs.clearAllAppLocks()
                prefs.screenPausedUntilMs = 0L
                prefs.schoolModeUntilMs = 0L
                prefs.reelsCooldownUntilMs = 0L
                store.clearAllScrollCooldowns()
                store.pickupCooldownUntilMs = 0L
                store.clearSedentaryLock()
                SelfControlStore(context).nuclearDetoxUntilMs = 0L
                store.grantTimedPass("__global__", "Toutes les applis", durMin, now)
                CoachFrictionGateActivity.clearAllGrace()
                AccessibilityPinShieldOverlay.hide()
                CoachAppBlockOverlay.dismissNow()
                ExecutedCoachAction("manage_app_access", op, true, "🔓 Tout débloqué (${formatMin(durMin)})", "Tous les verrous et pauses levés pour ${formatMin(durMin)}.")
            }

            "quarantine_new_apps" -> {
                val enabled = args.optBoolean("enabled", true)
                prefs.parentQuarantineNewApps = enabled
                ExecutedCoachAction(
                    "manage_app_access",
                    op,
                    true,
                    if (enabled) "🛡 Quarantaine nouvelles applis" else "Quarantaine désactivée",
                    "Protection sur les nouvelles installations mise à jour."
                )
            }

            "set_app_group_quota" -> {
                val name = args.optString("name", "Distractions").take(36)
                val lim = args.optInt("minutes", 45).coerceIn(10, 240)
                val pkgs = ArrayList<String>()
                val arr = args.optJSONArray("packages")
                if (arr != null) {
                    for (j in 0 until arr.length()) {
                        resolveInstalledApp(context, arr.optString(j, ""))?.let { pkgs.add(it.packageName) }
                    }
                }
                if (pkgs.isEmpty()) pkgs.addAll(store.getManagedDistractionPackages().take(12))
                if (pkgs.isEmpty()) return ExecutedCoachAction("manage_app_access", op, false, "", "Aucune appli pour le groupe")
                prefs.upsertAppGroupQuota(null, name, pkgs, lim)
                ExecutedCoachAction("manage_app_access", op, true, "⏳ Groupe $name : ${lim} min/j", "Quota groupé fixé à $lim min/j.")
            }

            else -> ExecutedCoachAction("manage_app_access", op, false, "", "Opération inconnue : $op")
        }
    }

    /* ==================== 2. MANAGE WALLET (10+ OPERATIONS) ==================== */

    private fun execWallet(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore
    ): ExecutedCoachAction {
        val now = System.currentTimeMillis()
        val cur = store.currencyLabel
        return when (op) {
            "create_pass_quote" -> {
                if (store.isSpendingFrozenNow(now)) {
                    return ExecutedCoachAction("manage_wallet", op, false, "❄ Achats gelés", "Les achats sont temporairement gelés.")
                }
                val rawTarget = args.optString("pkg", "").ifBlank { args.optString("app_name", "") }
                val resolved = if (rawTarget.isNotEmpty()) resolveInstalledApp(context, rawTarget) else null
                val catKey = resolveCategoryKey(args.optString("category", rawTarget))
                val durMin = args.optInt("duration_min", 15).coerceIn(5, 120)

                val (kind, pkg, name) = when {
                    resolved != null -> Triple("app_pass", resolved.packageName, resolved.appName)
                    catKey != null -> Triple("category_pass", "cat:$catKey", ScreenTimeHelper.getCategoryLabelFr(catKey))
                    else -> Triple("free_pass", "__global__", args.optString("app_name", "Accès libre").ifBlank { "Accès libre" })
                }
                val computed = store.computePassPrice(durMin, pkg, now)
                val requestedPrice = args.optInt("price", computed)
                val quoteMode = args.optString("quote_mode", "standard").trim().lowercase(Locale.US)
                    .let { if (it in setOf("standard", "escalating", "time_debt")) it else "standard" }
                val debtLockMin = if (quoteMode == "time_debt") args.optInt("debt_lock_min", 120).coerceIn(30, 360) else 0
                val debtStartHour = args.optInt("debt_start_hour", 20).coerceIn(18, 23)
                // Guardrail: LLM price is clamped within [0.45x .. 1.8x] (cheaper floor allowed when trading a Time Debt!)
                val minFactor = if (quoteMode == "time_debt") 0.45 else 0.65
                val finalPrice = requestedPrice.coerceIn(
                    (computed * minFactor).toInt().coerceAtLeast(10),
                    (computed * 1.80).toInt().coerceAtLeast(25)
                )
                val qId = "q-${CryptoProtocol.randomHex(5)}"
                // Anti-exploit: expire older pending quotes for the same target so cheaper old cards cannot be replayed!
                store.db.expirePendingQuotesForTarget(pkg)
                store.db.upsertQuote(
                    CoachQuote(
                        id = qId,
                        timestamp = now,
                        expiresAt = now + (if (quoteMode == "escalating") 4 * 60_000L else 20 * 60_000L),
                        kind = kind,
                        targetPkg = pkg,
                        targetName = name,
                        durationMin = durMin,
                        price = finalPrice,
                        status = "pending",
                        quoteMode = quoteMode,
                        debtLockMin = debtLockMin,
                        debtStartHour = debtStartHour
                    )
                )
                store.lastDiscussedPkg = pkg
                store.lastDiscussedAppName = name
                val modeBadge = when (quoteMode) {
                    "escalating" -> "⏱ Prix progressif · $name ($finalPrice $cur+)"
                    "time_debt" -> "⚖️ Échange $name · $finalPrice $cur + ${formatMin(debtLockMin)} soir"
                    else -> "💳 Devis $name · $durMin min = $finalPrice $cur"
                }
                ExecutedCoachAction(
                    "manage_wallet",
                    op,
                    true,
                    modeBadge,
                    "Offre créée : $durMin min sur $name pour $finalPrice $cur.",
                    createdQuoteId = qId
                )
            }

            "charge_fine" -> {
                val maxFine = (store.monthlySalary / 4).coerceIn(50, 400)
                val amt = args.optInt("amount", 25).coerceIn(5, maxFine)
                val reason = args.optString("reason", "Écart de discipline").trim().take(100)
                val balBefore = store.balance
                val tx = if (balBefore > 0) {
                    store.debit(amt, "fine", "Amende · $reason", "Appliquée par ${store.coachName}.", allowZeroFloor = true)
                } else null
                val paidNow = -(tx?.amount ?: 0)
                val unpaidDebt = (amt - paidNow).coerceAtLeast(0)
                if (unpaidDebt > 0) {
                    store.pendingAdvanceDebt += unpaidDebt
                    store.db.insertTransaction(
                        CoachTransaction(
                            id = "tx-debt-${CryptoProtocol.randomHex(5)}",
                            timestamp = now,
                            kind = "fine",
                            amount = -unpaidDebt,
                            balanceAfter = store.balance,
                            title = "Amende reportée · $reason",
                            detail = "Solde insuffisant : -$unpaidDebt $cur retenus sur le prochain salaire."
                        )
                    )
                    if (store.pendingAdvanceDebt >= 40) {
                        store.austerityModeActive = true
                    }
                }
                val badge = if (unpaidDebt > 0) {
                    "⚡ -$amt $cur (dont $unpaidDebt dette salaire)"
                } else {
                    "⚡ -$paidNow $cur ($reason)"
                }
                ExecutedCoachAction("manage_wallet", op, true, badge, "Amende de $amt $cur appliquée.")
            }

            "grant_bonus" -> {
                val maxBonus = (store.monthlySalary / 10).coerceIn(20, 100)
                val amt = args.optInt("amount", 20).coerceIn(5, maxBonus)
                val reason = args.optString("reason", "Discipline respectée").trim().take(100)
                val tx = store.credit(amt, "bonus", "Prime · $reason", "Accordée par ${store.coachName}.", isChallenge = true)
                if (tx == null) {
                    ExecutedCoachAction("manage_wallet", op, false, "Plafond primes atteint", "Le plafond quotidien de récompenses est atteint.")
                } else {
                    ExecutedCoachAction("manage_wallet", op, true, "✦ +${tx.amount} $cur ($reason)", "Prime de ${tx.amount} $cur créditée.")
                }
            }

            "freeze_spending" -> {
                val durMin = args.optInt("duration_min", 45).coerceIn(10, 480)
                store.spendingFreezeUntilMs = now + durMin * 60_000L
                ExecutedCoachAction("manage_wallet", op, true, "❄ Achats gelés (${formatMin(durMin)})", "Impossible d’acheter des pass pendant ${formatMin(durMin)}.")
            }

            "unfreeze_spending" -> {
                store.spendingFreezeUntilMs = 0L
                ExecutedCoachAction("manage_wallet", op, true, "Achats réouverts", "Le gel des achats est levé.")
            }

            "set_price_boost" -> {
                val mult = args.optDouble("multiplier", 1.5).coerceIn(1.1, 2.4)
                val durMin = args.optInt("duration_min", 120).coerceIn(15, 720)
                store.priceBoostMultiplier = mult
                store.priceBoostUntilMs = now + durMin * 60_000L
                val pct = Math.round((mult - 1.0) * 100)
                ExecutedCoachAction("manage_wallet", op, true, "📈 Tarifs +$pct% (${formatMin(durMin)})", "Majoration temporaire des tarifs activée.")
            }

            "clear_price_boost" -> {
                store.priceBoostMultiplier = 1.0
                store.priceBoostUntilMs = 0L
                ExecutedCoachAction("manage_wallet", op, true, "Tarifs normaux", "Majoration retirée.")
            }

            "deposit_savings" -> {
                val amt = args.optInt("amount", 50).coerceIn(10, store.balance.coerceAtLeast(10))
                val (ok, msg) = store.depositToSavings(amt)
                ExecutedCoachAction("manage_wallet", op, ok, if (ok) "🏦 Épargne +$amt $cur" else "Épargne refusée", msg)
            }

            "withdraw_savings" -> {
                val amt = args.optInt("amount", 50).coerceIn(10, store.savingsBalance.coerceAtLeast(10))
                val penalty = if (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE) 15 else if (store.getMoodState() == CoachStore.MOOD_SEVERITE) 10 else 0
                val (ok, msg) = store.withdrawFromSavings(amt, penalty)
                ExecutedCoachAction("manage_wallet", op, ok, if (ok) "🏦 Retrait épargne" else "Retrait refusé", msg)
            }

            "advance_micro_credit" -> {
                val maxAdv = (store.monthlySalary / 10).coerceIn(20, 150)
                if (store.pendingAdvanceDebt >= maxAdv) {
                    return ExecutedCoachAction("manage_wallet", op, false, "Avance plafonnée", "Tu as déjà une avance en cours sur le prochain salaire.")
                }
                val amt = args.optInt("amount", maxAdv / 2).coerceIn(10, (maxAdv - store.pendingAdvanceDebt).coerceAtLeast(10))
                store.pendingAdvanceDebt += amt
                store.credit(amt, "advance", "Avance sur salaire", "Sera déduite automatiquement au prochain versement mensuel.")
                ExecutedCoachAction("manage_wallet", op, true, "💳 Avance +$amt $cur", "Avance de $amt $cur créditée (déduite du prochain salaire).")
            }

            else -> ExecutedCoachAction("manage_wallet", op, false, "", "Opération portefeuille inconnue : $op")
        }
    }

    /* ==================== 3. SCHEDULES & MODES (14+ OPERATIONS) ==================== */

    private fun execSchedulesAndModes(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore,
        prefs: PortalPreferences
    ): ExecutedCoachAction {
        val now = System.currentTimeMillis()
        return when (op) {
            "pause_device" -> {
                val durMin = args.optInt("duration_min", 20).coerceIn(5, 180)
                prefs.screenPausedUntilMs = now + durMin * 60_000L
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "⏸ Pause totale (${formatMin(durMin)})", "Appareil mis en pause pendant ${formatMin(durMin)}.")
            }

            "unpause_device" -> {
                prefs.screenPausedUntilMs = 0L
                AccessibilityPinShieldOverlay.hide()
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "▶ Pause levée", "Pause de l’appareil terminée.")
            }

            "freeze_screen_readonly" -> {
                val sec = args.optInt("seconds", 25).coerceIn(10, 180)
                val until = now + sec * 1_000L
                val members = CoachCouncilEngine.getActiveMembers(store)
                val reqSpkId = args.optString("speaker_id", "").trim()
                val reqSpkName = args.optString("speaker_name", "").trim()
                val resolvedSpk = members.firstOrNull { it.id == reqSpkId }
                    ?: members.firstOrNull { it.name.equals(reqSpkName, ignoreCase = true) }
                    ?: members.randomOrNull()
                val spkId = resolvedSpk?.id ?: "lead"
                val spkName = reqSpkName.ifEmpty { resolvedSpk?.name ?: store.coachName }
                val freezeMsg = args.optString("message", "").trim()
                    .ifEmpty { "Reste avec moi ${sec} secondes… Oublie tes autres applis un instant." }
                val rivalApp = args.optString("rival_app", "").trim().takeIf { it.isNotEmpty() }
                prefs.readOnlyUntilMs = until
                ReadOnlyScreenOverlay.showIntenseFreeze(
                    context = context,
                    untilMs = until,
                    speakerId = spkId,
                    speakerName = spkName,
                    message = freezeMsg,
                    rivalAppName = rivalApp
                )
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "🧊 Écran gelé par $spkName (${sec}s)", "Écran gelé intensément pendant ${sec} secondes.")
            }

            "unfreeze_screen_readonly" -> {
                prefs.readOnlyUntilMs = 0L
                ReadOnlyScreenOverlay.hide()
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "Écran dégelé", "Gel d’écran retiré.")
            }

            "set_night_curfew" -> {
                val startH = args.optInt("start_hour", 23).coerceIn(18, 23)
                val startM = args.optInt("start_min", 0).coerceIn(0, 59)
                val endH = args.optInt("end_hour", 7).coerceIn(4, 11)
                val endM = args.optInt("end_min", 0).coerceIn(0, 59)
                prefs.curfewEnabled = true
                prefs.curfewStartMin = startH * 60 + startM
                prefs.curfewEndMin = endH * 60 + endM
                prefs.curfewDaysMask = args.optInt("days_mask", 127) and 127
                ExecutedCoachAction(
                    "manage_schedules_and_modes",
                    op,
                    true,
                    "🌙 Mode Nuit ${"%02d:%02d".format(startH, startM)}–${"%02d:%02d".format(endH, endM)}",
                    "Couvre-feu nocturne activé."
                )
            }

            "disable_night_curfew" -> {
                prefs.curfewEnabled = false
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "Mode Nuit retiré", "Couvre-feu nocturne désactivé.")
            }

            "add_schedule_slot" -> {
                val name = args.optString("name", "Créneau Focus").trim().take(36).ifEmpty { "Créneau Focus" }
                val startMin = args.optInt("start_min", 9 * 60).coerceIn(0, 1439)
                val endMin = args.optInt("end_min", 12 * 60).coerceIn(0, 1439)
                val daysMask = args.optInt("days_mask", 31) and 127 // default Mon..Fri
                val current = prefs.getKidsloxSchedules().toMutableList()
                val slot = KidsloxSchedule(
                    id = "coach_${CryptoProtocol.randomHex(4)}",
                    name = name,
                    mode = "locked",
                    startMin = startMin,
                    endMin = endMin,
                    daysMask = if (daysMask == 0) 127 else daysMask,
                    enabled = true
                )
                current.add(0, slot)
                prefs.setKidsloxSchedules(current.take(12))
                ExecutedCoachAction(
                    "manage_schedules_and_modes",
                    op,
                    true,
                    "📅 $name (${fmtClock(startMin)}–${fmtClock(endMin)})",
                    "Plage horaire ajoutée au planning."
                )
            }

            "delete_schedule_slot" -> {
                val id = args.optString("id", "").trim()
                val name = args.optString("name", "").trim()
                val next = prefs.getKidsloxSchedules().filterNot {
                    (id.isNotEmpty() && it.id == id) || (name.isNotEmpty() && it.name.equals(name, ignoreCase = true))
                }
                prefs.setKidsloxSchedules(next)
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "📅 Planning retiré", "Plage horaire supprimée.")
            }

            "enable_focus_whitelist" -> {
                val durMin = args.optInt("duration_min", 45).coerceIn(10, 240)
                prefs.schoolModeUntilMs = now + durMin * 60_000L
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "🎯 Mode Focus (${formatMin(durMin)})", "Seules les applis essentielles restent ouvertes.")
            }

            "disable_focus_whitelist" -> {
                prefs.schoolModeUntilMs = 0L
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "Mode Focus terminé", "Accès normal rétabli.")
            }

            "lock_screen_now" -> {
                val (ok, err) = ScreenTimeHelper.lockScreenNow(context)
                ExecutedCoachAction(
                    "manage_schedules_and_modes",
                    op,
                    ok,
                    if (ok) "🔒 Écran éteint" else "Verrou écran indisponible",
                    err ?: "Écran verrouillé immédiatement."
                )
            }

            "grant_short_reprieve" -> {
                val durMin = args.optInt("duration_min", 20).coerceIn(5, 120)
                prefs.screenPausedUntilMs = 0L
                prefs.reelsCooldownUntilMs = 0L
                store.clearAllScrollCooldowns()
                store.pickupCooldownUntilMs = 0L
                store.grantTimedPass("__global__", "Pause libre", durMin, now)
                AccessibilityPinShieldOverlay.hide()
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "🌿 Répit libre (${formatMin(durMin)})", "Accès libre accordé immédiatement pour ${formatMin(durMin)}.")
            }

            "revoke_reprieve" -> {
                store.db.deletePassesForTarget("__global__")
                prefs.clearTimedFreeMode()
                ExecutedCoachAction("manage_schedules_and_modes", op, true, "Répit terminé", "Retour au contrôle normal.")
            }

            else -> ExecutedCoachAction("manage_schedules_and_modes", op, false, "", "Opération planning inconnue : $op")
        }
    }

    /* ==================== 4. WEB & DNS FIREWALL (11+ OPERATIONS) ==================== */

    private fun execWebDns(
        context: Context,
        op: String,
        args: JSONObject,
        prefs: PortalPreferences,
        scStore: SelfControlStore
    ): ExecutedCoachAction {
        val validCats = setOf("adult", "social", "streaming", "gaming", "gambling_crypto", "news", "ai_unfiltered", "apk_proxy")
        return when (op) {
            "enable_dns_category" -> {
                val cat = args.optString("category", "").trim().lowercase(Locale.US)
                if (cat !in validCats) return ExecutedCoachAction("manage_web_dns", op, false, "", "Catégorie DNS inconnue : $cat")
                val cats = scStore.getDnsCategories().toMutableSet()
                cats.add(cat)
                scStore.setDnsCategories(cats)
                if (SentinelDnsVpnService.hasVpnConsent(context)) {
                    scStore.dnsVpnEnabled = true
                    SentinelDnsVpnService.ensureRunningIfEnabled(context)
                }
                ExecutedCoachAction("manage_web_dns", op, true, "🌐 Web bloqué : $cat", "Filtrage DNS activé pour la catégorie $cat.")
            }

            "disable_dns_category" -> {
                val cat = args.optString("category", "").trim().lowercase(Locale.US)
                val cats = scStore.getDnsCategories().toMutableSet()
                cats.remove(cat)
                scStore.setDnsCategories(cats)
                ExecutedCoachAction("manage_web_dns", op, true, "🌐 Web autorisé : $cat", "Catégorie DNS $cat autorisée.")
            }

            "block_domain" -> {
                val dom = args.optString("domain", "").trim().lowercase(Locale.US)
                    .removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore("/")
                if (!dom.contains(".")) return ExecutedCoachAction("manage_web_dns", op, false, "", "Domaine invalide : $dom")
                val list = scStore.getDnsBlacklist().toMutableSet()
                list.add(dom)
                scStore.setDnsBlacklist(list)
                if (SentinelDnsVpnService.hasVpnConsent(context)) {
                    scStore.dnsVpnEnabled = true
                    SentinelDnsVpnService.ensureRunningIfEnabled(context)
                }
                ExecutedCoachAction("manage_web_dns", op, true, "🚫 $dom bloqué", "Site $dom ajouté au pare-feu DNS.")
            }

            "unblock_domain" -> {
                val dom = args.optString("domain", "").trim().lowercase(Locale.US)
                    .removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore("/")
                val list = scStore.getDnsBlacklist().toMutableSet()
                list.remove(dom)
                scStore.setDnsBlacklist(list)
                ExecutedCoachAction("manage_web_dns", op, true, "Site $dom débloqué", "Site retiré de la liste noire DNS.")
            }

            "whitelist_domain" -> {
                val dom = args.optString("domain", "").trim().lowercase(Locale.US)
                    .removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore("/")
                if (!dom.contains(".")) return ExecutedCoachAction("manage_web_dns", op, false, "", "Domaine invalide")
                val list = scStore.getDnsWhitelist().toMutableSet()
                list.add(dom)
                scStore.setDnsWhitelist(list)
                ExecutedCoachAction("manage_web_dns", op, true, "✓ $dom autorisé", "Domaine ajouté en liste blanche.")
            }

            "block_dns_keyword" -> {
                val kw = args.optString("keyword", "").trim().lowercase(Locale.US).take(32)
                if (kw.length < 3) return ExecutedCoachAction("manage_web_dns", op, false, "", "Mot-clé trop court")
                val set = scStore.getDnsBlockedKeywords().toMutableSet()
                set.add(kw)
                scStore.setDnsBlockedKeywords(set)
                ExecutedCoachAction("manage_web_dns", op, true, "🚫 Mot-clé web « $kw »", "Mot-clé bloqué dans le DNS.")
            }

            "toggle_safesearch" -> {
                val on = args.optBoolean("enabled", true)
                scStore.dnsForceSafeSearch = on
                ExecutedCoachAction("manage_web_dns", op, true, if (on) "🛡 SafeSearch actif" else "SafeSearch désactivé", "SafeSearch mis à jour.")
            }

            "toggle_incognito_block" -> {
                val on = args.optBoolean("enabled", true)
                prefs.incognitoBlockEnabled = on
                ExecutedCoachAction("manage_web_dns", op, true, if (on) "🛡 Navigation privée bloquée" else "Navigation privée autorisée", "Protection navigation privée mise à jour.")
            }

            "strict_web_lockdown" -> {
                val cats = scStore.getDnsCategories().toMutableSet()
                cats.addAll(listOf("social", "streaming", "gaming", "adult", "apk_proxy"))
                scStore.setDnsCategories(cats)
                scStore.dnsForceSafeSearch = true
                scStore.dnsCoupleAppWeb = true
                prefs.incognitoBlockEnabled = true
                if (SentinelDnsVpnService.hasVpnConsent(context)) {
                    scStore.dnsVpnEnabled = true
                    SentinelDnsVpnService.ensureRunningIfEnabled(context)
                }
                ExecutedCoachAction("manage_web_dns", op, true, "🔒 Verrouillage Web strict", "Filtre Web complet activé.")
            }

            "relax_web_lockdown" -> {
                val cats = scStore.getDnsCategories().toMutableSet()
                cats.removeAll(setOf("streaming", "news"))
                scStore.setDnsCategories(cats)
                ExecutedCoachAction("manage_web_dns", op, true, "Web assoupli", "Filtres streaming/news allégés.")
            }

            else -> ExecutedCoachAction("manage_web_dns", op, false, "", "Opération DNS inconnue : $op")
        }
    }

    /* ==================== 5. CHALLENGES & MISSIONS (4 OPERATIONS) ==================== */

    private fun execChallenges(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore
    ): ExecutedCoachAction {
        val now = System.currentTimeMillis()
        val cur = store.currencyLabel
        return when (op) {
            "propose_challenge", "activate_challenge" -> {
                val title = args.optString("title", "Session Focus sans distraction").trim().take(80)
                val desc = args.optString("description", "Reste concentré sans ouvrir d’appli de distraction pendant toute la durée.").trim().take(220)
                val cat = args.optString("category", "focus").trim().lowercase(Locale.US)
                val durMin = args.optInt("duration_min", 45).coerceIn(10, 240)
                val maxReward = (store.getDailyChallengeEarnCap() / 2).coerceIn(20, 120)
                val reward = args.optInt("reward_credits", (durMin * 1.1).toInt()).coerceIn(15, maxReward)
                val verifyMode = args.optString("verify_mode", if (cat == "focus" || cat == "no_social") "app_abstinence" else "honor")
                val startNow = op == "activate_challenge"
                val id = "ch-${CryptoProtocol.randomHex(5)}"
                val forbidden = JSONArray()
                for (p in store.getManagedDistractionPackages()) forbidden.put(p)

                store.db.upsertChallenge(
                    CoachChallenge(
                        id = id,
                        timestamp = now,
                        expiresAt = now + (if (startNow) durMin * 60_000L else 6L * 3600_000L),
                        title = title,
                        description = desc,
                        category = cat,
                        durationMin = durMin,
                        rewardCredits = reward,
                        status = if (startNow) "active" else "proposed",
                        startedAt = if (startNow) now else 0L,
                        verifyMode = verifyMode,
                        forbiddenPkgsJson = forbidden.toString()
                    )
                )
                ExecutedCoachAction(
                    "manage_challenges",
                    op,
                    true,
                    "🎯 Défi : $title (+$reward $cur)",
                    "Défi ${if (startNow) "lancé" else "proposé"} pour $durMin min (+$reward $cur).",
                    createdChallengeId = id
                )
            }

            "complete_challenge" -> {
                val targetId = args.optString("id", "").trim()
                val ch = (if (targetId.isNotEmpty()) store.db.getChallenge(targetId) else null)
                    ?: store.db.queryChallenges(10).firstOrNull { it.status == "active" || it.status == "proposed" }
                    ?: return ExecutedCoachAction("manage_challenges", op, false, "", "Aucun défi actif à valider.")
                store.db.upsertChallenge(ch.copy(status = "completed"))
                val tx = store.credit(ch.rewardCredits, "challenge", "Défi réussi : ${ch.title}", "Récompense validée par ${store.coachName}.", isChallenge = true)
                store.adjustMood(-8, "Défi « ${ch.title} » accompli")
                val gained = tx?.amount ?: 0
                ExecutedCoachAction("manage_challenges", op, true, "✓ Défi validé (+$gained $cur)", "Bravo, +$gained $cur ajoutés.")
            }

            "fail_challenge" -> {
                val targetId = args.optString("id", "").trim()
                val ch = (if (targetId.isNotEmpty()) store.db.getChallenge(targetId) else null)
                    ?: store.db.queryChallenges(10).firstOrNull { it.status == "active" }
                    ?: return ExecutedCoachAction("manage_challenges", op, false, "", "Aucun défi actif.")
                store.db.upsertChallenge(ch.copy(status = "failed"))
                store.adjustMood(+12, "Défi « ${ch.title} » abandonné")
                ExecutedCoachAction("manage_challenges", op, true, "✕ Défi échoué", "Le défi a été annulé.")
            }

            else -> ExecutedCoachAction("manage_challenges", op, false, "", "Opération défi inconnue : $op")
        }
    }

    /* ==================== 6. NUDGES, PRESENCE, MOOD & MEMORY ==================== */

    private fun execNudges(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore,
        prefs: PortalPreferences
    ): ExecutedCoachAction {
        return when (op) {
            "send_flash_message" -> {
                val msg = args.optString("message", "").trim().take(180)
                if (msg.isEmpty()) return ExecutedCoachAction("manage_nudges_and_presence", op, false, "", "Message vide")
                val sec = args.optInt("duration_sec", 6).coerceIn(3, 25)
                val members = CoachCouncilEngine.getActiveMembers(store)
                val spk = members.firstOrNull { it.id == args.optString("speaker_id", "") } ?: members.randomOrNull()
                val spkId = spk?.id ?: "lead"
                val spkName = args.optString("speaker_name", "").ifBlank { spk?.name ?: store.coachName }
                val avatarBytes = if (spkId != "lead") store.getCouncilAvatarBytes(spkId) ?: store.getAvatarBytes() else store.getAvatarBytes()
                if (avatarBytes != null) {
                    FlashOverlayManager.showImage(context, avatarBytes, "$spkName · $msg", sec, null, spkId, spkName)
                } else {
                    FlashOverlayManager.showTextMessage(context, msg, sec, spkId, spkName)
                }
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "⚡ Rappel plein écran (${sec}s)", msg)
            }

            "trigger_photo_order", "trigger_video_order", "trigger_media_order" -> {
                val orderText = args.optString("order_text", "").trim()
                    .ifEmpty { CoachOfflineBrain.pickPhotoOrderDirective(store) }
                    .take(220)
                val durSec = if (args.has("duration_sec")) {
                    args.optInt("duration_sec", 20).coerceIn(10, 180)
                } else {
                    store.pickRandomOrderDurationSec()
                }
                val reward = args.optInt("reward_credits", 35).coerceIn(15, 90)
                val requireAck = args.optBoolean("require_ack", false)
                val preferVideo: Boolean? = when (op) {
                    "trigger_video_order" -> true
                    "trigger_photo_order" -> false
                    else -> null
                }
                val spkId = args.optString("speaker_id", "").trim().takeIf { it.isNotEmpty() }
                val spkName = args.optString("speaker_name", "").trim().takeIf { it.isNotEmpty() }
                triggerPhotoBankOrderNow(
                    context = context,
                    orderText = orderText,
                    durationSec = durSec,
                    rewardCredits = reward,
                    requireAck = requireAck,
                    store = store,
                    prefs = prefs,
                    preferVideo = preferVideo,
                    speakerId = spkId,
                    speakerName = spkName
                )
            }

            "show_floating_presence" -> {
                val msg = args.optString("message", "Je vois exactement ce que tu fais. Ne fais pas semblant.").trim().take(130)
                val spkId = args.optString("speaker_id", "").trim().takeIf { it.isNotEmpty() }
                val spkName = args.optString("speaker_name", "").trim().takeIf { it.isNotEmpty() }
                val ok = CoachFloatingPresenceOverlay.show(context, msg, 9_500L, spkId, spkName)
                ExecutedCoachAction("manage_nudges_and_presence", op, ok, if (ok) "👁 Pique flottante" else "", msg)
            }

            "show_interactive_taunt" -> {
                val msg = args.optString("message", "Tu choisis maintenant : tu fermes ou je décide à ta place ?").trim().take(145)
                val spkId = args.optString("speaker_id", "").trim().takeIf { it.isNotEmpty() }
                val spkName = args.optString("speaker_name", "").trim().takeIf { it.isNotEmpty() }
                val choices = ArrayList<String>()
                args.optJSONArray("choices")?.let { arr ->
                    for (i in 0 until minOf(arr.length(), 3)) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) choices.add(s)
                    }
                }
                if (choices.isEmpty()) choices.addAll(listOf("Je ferme", "5 min contre crédit", "On parie"))
                val ok = CoachFloatingPresenceOverlay.showInteractive(context, msg, spkId, spkName, choices)
                ExecutedCoachAction("manage_nudges_and_presence", op, ok, if (ok) "👁 Confrontation flottante" else "", msg)
            }

            "whisper_over_audio" -> {
                val txt = args.optString("text", args.optString("message", "")).trim().take(240)
                if (txt.isEmpty()) return ExecutedCoachAction("manage_nudges_and_presence", op, false, "", "Texte vocal vide")
                val members = CoachCouncilEngine.getActiveMembers(store)
                val spk = members.firstOrNull { it.id == args.optString("speaker_id", "") } ?: members.firstOrNull()
                val spkId = spk?.id ?: "lead"
                val spkName = args.optString("speaker_name", "").ifBlank { spk?.name ?: store.coachName }
                CoachVoiceEngine.speakOverAppAudio(context, txt, spkId, spkName)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "🎙 Chuchotement audio ($spkName)", txt)
            }

            "send_voice_note" -> {
                val txt = args.optString("text", args.optString("message", "")).trim().take(360)
                if (txt.isEmpty()) return ExecutedCoachAction("manage_nudges_and_presence", op, false, "", "Note vocale vide")
                val members = CoachCouncilEngine.getActiveMembers(store)
                val spk = members.firstOrNull { it.id == args.optString("speaker_id", "") } ?: members.firstOrNull()
                val spkId = spk?.id ?: "lead"
                val spkName = args.optString("speaker_name", "").ifBlank { spk?.name ?: store.coachName }
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = txt,
                    notify = true,
                    actionsJson = JSONArray().put("🎙 Note vocale ($spkName)").toString(),
                    speakerId = spkId,
                    speakerName = spkName,
                    voiceNoteText = txt
                )
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "🎙 Note vocale envoyée", txt)
            }

            "start_psych_arc" -> {
                val arcKind = args.optString("arc_kind", args.optString("kind", CoachPsychArcEngine.pickAutoArcKind())).trim()
                val rawTarget = args.optString("pkg", args.optString("app_name", "")).trim()
                val resolved = if (rawTarget.isNotEmpty()) resolveInstalledApp(context, rawTarget) else null
                val fallbackProf = store.db.queryAppProfiles(5).firstOrNull()
                val tPkg = resolved?.packageName ?: fallbackProf?.packageName ?: "__any_distraction__"
                val tName = resolved?.appName ?: fallbackProf?.appName ?: "tes applis"
                val arc = CoachPsychArcEngine.startArc(context, store, arcKind, tPkg, tName)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "🎭 Arc lancé : ${CoachPsychArcEngine.arcLabelFr(arc.arcKind)}", "Scénario psychologique armé sur $tName.")
            }

            "hold_notifications_hostage" -> {
                store.notifShieldEnabled = true
                val held = store.db.queryShieldedNotifs(onlyUndelivered = true, limit = 30).size
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "🔕 Notifs retenues ($held en otage)", "Les notifications distrayantes restent en otage.")
            }

            "progressive_dim_sabotage" -> {
                val lvl = args.optInt("level", 3).coerceIn(1, 4)
                store.screenTintMode = "dim_gray"
                CoachScreenTintOverlay.syncLevel(context, "dim_gray", lvl)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "🌫 Voile gris niv. $lvl/4", "Écran assombri progressivement (niv. $lvl/4).")
            }

            "sneaky_media_pause" -> {
                CoachAudioControlHelper.sabotageMediaPulse(context)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "⏸ Lecture sabotée", "Média mis en pause discrètement.")
            }

            "send_mandatory_ack" -> {
                val msg = args.optString("message", "").trim().take(240)
                if (msg.isEmpty()) return ExecutedCoachAction("manage_nudges_and_presence", op, false, "", "Message vide")
                prefs.setMandatoryMessage(msg)
                CameraForegroundService.syncAccessChannels(context)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "📌 Rappel obligatoire", "Message à confirmer affiché.")
            }

            "clear_mandatory_ack" -> {
                prefs.acknowledgeMandatoryMessage()
                AccessibilityPinShieldOverlay.hide()
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "Rappel levé", "Message obligatoire fermé.")
            }

            "update_mood" -> {
                val delta = args.optInt("delta", 0).coerceIn(-25, 30)
                val reason = args.optString("reason", "").trim()
                store.adjustMood(delta, reason.ifEmpty { null })
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "Humeur : ${store.getMoodLabelFr()}", reason)
            }

            "save_memory" -> {
                val fact = args.optString("fact", "").trim()
                if (fact.length >= 6) {
                    store.db.insertMemory(fact, weight = args.optInt("weight", 2).coerceIn(1, 5))
                }
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "", "Souvenir enregistré.")
            }

            "vibrate_nudge" -> {
                vibrateShort(context)
                ExecutedCoachAction("manage_nudges_and_presence", op, true, "", "Vibration envoyée.")
            }

            else -> ExecutedCoachAction("manage_nudges_and_presence", op, false, "", "Opération inconnue : $op")
        }
    }

    /* ==================== 7. V38 DEVICE DISCIPLINE, RULES, CHECK-INS & QUITTE OU DOUBLE ==================== */

    private fun execDeviceDiscipline(
        context: Context,
        op: String,
        args: JSONObject,
        store: CoachStore,
        prefs: PortalPreferences
    ): ExecutedCoachAction {
        val now = System.currentTimeMillis()
        val cur = store.currencyLabel
        return when (op) {
            "mute_media", "set_media_volume" -> {
                val pct = if (op == "mute_media") 0 else args.optInt("percent", 0).coerceIn(0, 100)
                return try {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val target = ((max * pct) / 100).coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    ExecutedCoachAction(
                        "manage_device_discipline",
                        op,
                        true,
                        if (pct == 0) "🔇 Son média coupé" else "🔊 Son média $pct%",
                        "Volume média réglé à $pct%."
                    )
                } catch (_: Throwable) {
                    ExecutedCoachAction("manage_device_discipline", op, false, "", "Réglage volume indisponible.")
                }
            }

            "set_brightness" -> {
                val pct = args.optInt("percent", 20).coerceIn(8, 100)
                if (!SystemControlHelper.canWriteSystemSettings(context)) {
                    return ExecutedCoachAction("manage_device_discipline", op, false, "", "Permission WRITE_SETTINGS requise.")
                }
                return try {
                    Settings.System.putInt(
                        context.contentResolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                    )
                    val val255 = ((pct * 255) / 100).coerceIn(18, 255)
                    Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, val255)
                    ExecutedCoachAction("manage_device_discipline", op, true, "☀ Luminosité $pct%", "Luminosité réglée à $pct%.")
                } catch (_: Throwable) {
                    ExecutedCoachAction("manage_device_discipline", op, false, "", "Luminosité non modifiable.")
                }
            }

            "haptic_pattern" -> {
                val pattern = args.optString("pattern", "strict_double").lowercase(Locale.US)
                vibratePattern(context, pattern)
                ExecutedCoachAction("manage_device_discipline", op, true, "", "Signal haptique envoyé.")
            }

            "set_daily_pickup_limit" -> {
                val lim = args.optInt("max_pickups", 45).coerceIn(0, 200)
                store.dailyPickupLimit = lim
                val badge = if (lim > 0) "📱 Limite $lim déverrouillages/j" else "Limite déverrouillages retirée"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Plafond quotidien d’ouvertures ajusté.")
            }

            "set_continuous_session_limit" -> {
                val min = args.optInt("minutes", 15).coerceIn(0, 90)
                store.continuousSessionLimitMin = min
                val badge = if (min > 0) "⏱ Max $min min d’affilée" else "Limite session continue retirée"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Durée continue max sur distraction réglée.")
            }

            "add_rule" -> {
                val text = args.optString("rule_text", "").trim().take(150)
                if (text.length < 6) return ExecutedCoachAction("manage_device_discipline", op, false, "", "Règle trop courte.")
                store.db.upsertRule(CoachRuleItem("rule-${CryptoProtocol.randomHex(4)}", now, text, 0))
                ExecutedCoachAction("manage_device_discipline", op, true, "📜 Nouvelle règle ajoutée", text)
            }

            "remove_rule" -> {
                val target = args.optString("id", "").ifBlank { args.optString("rule_text", "") }
                store.db.deleteRule(target)
                ExecutedCoachAction("manage_device_discipline", op, true, "📜 Règle levée", "Règle retirée.")
            }

            "request_checkin" -> {
                val q = args.optString("question", "Point rapide : tu fais quoi de concret là ?").trim().take(180)
                val deadMin = args.optInt("deadline_min", 12).coerceIn(5, 30)
                store.pendingCheckinQuestion = q
                store.pendingCheckinDeadlineMs = now + deadMin * 60_000L
                store.lastSpontaneousCheckinAtMs = now
                vibratePattern(context, "strict_double")
                ExecutedCoachAction("manage_device_discipline", op, true, "📋 Rapport attendu (${deadMin} min)", q)
            }

            "schedule_surprise_checkin" -> {
                val delayMin = args.optInt("delay_min", 30).coerceIn(5, 240)
                val prompt = args.optString("prompt_text", "Le délai est passé. Alors, tu as tenu parole ?").trim().take(220)
                store.db.schedulePing(
                    CoachScheduledPing(
                        id = "ping-${CryptoProtocol.randomHex(5)}",
                        triggerAt = now + delayMin * 60_000L,
                        promptText = prompt,
                        kind = "followup"
                    )
                )
                ExecutedCoachAction("manage_device_discipline", op, true, "⏰ Vérification prévue dans ${formatMin(delayMin)}", prompt)
            }

            "start_double_or_nothing" -> {
                val title = args.optString("title", "Quitte ou Double · Focus pur").trim().take(80)
                val durMin = args.optInt("duration_min", 40).coerceIn(15, 120)
                val maxStake = (store.balance / 3).coerceIn(20, (store.monthlySalary / 8).coerceAtLeast(30))
                val stake = args.optInt("stake_credits", 40).coerceIn(20, maxStake.coerceAtLeast(20))
                val winReward = (stake * 2).coerceAtMost((store.getDailyChallengeEarnCap()).coerceAtLeast(40))
                val id = "qod-${CryptoProtocol.randomHex(5)}"
                val forbidden = JSONArray()
                for (p in store.getManagedDistractionPackages()) forbidden.put(p)
                store.db.upsertChallenge(
                    CoachChallenge(
                        id = id,
                        timestamp = now,
                        expiresAt = now + 4L * 3600_000L,
                        title = "🎲 Quitte ou Double : $title",
                        description = "Enjeu $stake $cur : tiens $durMin min sans distraction pour gagner +$winReward $cur. Si tu craques : -$stake $cur + 2h de blocage.",
                        category = "double_or_nothing",
                        durationMin = durMin,
                        rewardCredits = winReward,
                        status = "proposed",
                        startedAt = 0L,
                        verifyMode = "app_abstinence",
                        forbiddenPkgsJson = forbidden.toString()
                    )
                )
                store.activeWagerChallengeId = id
                store.activeWagerStake = stake
                ExecutedCoachAction(
                    "manage_device_discipline",
                    op,
                    true,
                    "🎲 Quitte ou Double ($stake → +$winReward $cur)",
                    "Pari proposé : $durMin min propres.",
                    createdChallengeId = id
                )
            }

            "grant_mystery_reward" -> {
                val bonus = (store.monthlySalary / 30).coerceIn(20, 60)
                val tx = store.credit(bonus, "bonus", "Récompense surprise", "Attitude irréprochable récompensée par ${store.coachName}.", isChallenge = true)
                store.lastSpontaneousRewardAtMs = now
                val gained = tx?.amount ?: 0
                if (gained > 0) {
                    ExecutedCoachAction("manage_device_discipline", op, true, "🎁 Prime surprise +$gained $cur", "Prime surprise créditée.")
                } else {
                    store.grantTimedPass("__global__", "Pause récompense", 15, now)
                    ExecutedCoachAction("manage_device_discipline", op, true, "🎁 Pause surprise 15 min", "15 min de pause offertes.")
                }
            }

            "impose_cooldown_freeze" -> {
                val sec = args.optInt("seconds", 25).coerceIn(10, 120)
                val msg = args.optString("message", "Pose ce téléphone quelques secondes et reste avec moi…").trim().take(160)
                val until = now + sec * 1_000L
                val members = CoachCouncilEngine.getActiveMembers(store)
                val spk = members.firstOrNull { it.id == args.optString("speaker_id", "") } ?: members.randomOrNull()
                val spkName = args.optString("speaker_name", "").ifBlank { spk?.name ?: store.coachName }
                if (store.autoKillMediaOnOrder) CoachAudioControlHelper.killActiveMediaPlayback(context)
                prefs.readOnlyUntilMs = until
                ReadOnlyScreenOverlay.showIntenseFreeze(
                    context = context,
                    untilMs = until,
                    speakerId = spk?.id,
                    speakerName = spkName,
                    message = msg,
                    rivalAppName = args.optString("rival_app", "").trim().takeIf { it.isNotEmpty() }
                )
                ExecutedCoachAction("manage_device_discipline", op, true, "🧊 Gel intense · $spkName (${sec}s)", msg)
            }

            "update_trust" -> {
                val delta = args.optInt("delta", 0).coerceIn(-20, 20)
                store.adjustTrust(delta)
                ExecutedCoachAction("manage_device_discipline", op, true, "", "Confiance : ${store.trustScore}/100")
            }

            "impose_silence_sprint" -> {
                val durMin = args.optInt("duration_min", 30).coerceIn(10, 120)
                val cats = prefs.getBlockedAppCategories().toMutableSet()
                cats.addAll(listOf("social", "games", "video"))
                prefs.setBlockedAppCategories(cats)
                try {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                } catch (_: Throwable) {}
                val chId = "sp-${CryptoProtocol.randomHex(5)}"
                val forbidden = JSONArray()
                for (p in store.getManagedDistractionPackages()) forbidden.put(p)
                val reward = (durMin * 1.2).toInt().coerceIn(20, 80)
                store.db.upsertChallenge(
                    CoachChallenge(
                        id = chId,
                        timestamp = now,
                        expiresAt = now + durMin * 60_000L,
                        title = "Sprint Silence (${formatMin(durMin)})",
                        description = "Son coupé, distractions bloquées — concentration pure jusqu’à la fin.",
                        category = "focus",
                        durationMin = durMin,
                        rewardCredits = reward,
                        status = "active",
                        startedAt = now,
                        verifyMode = "app_abstinence",
                        forbiddenPkgsJson = forbidden.toString()
                    )
                )
                ExecutedCoachAction("manage_device_discipline", op, true, "🔇 Sprint Silence (${formatMin(durMin)})", "Sprint silence actif.", createdChallengeId = chId)
            }

            "impose_bedtime_now" -> {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
                prefs.curfewEnabled = true
                prefs.curfewStartMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
                prefs.curfewEndMin = 7 * 60
                prefs.curfewDaysMask = 127
                try {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                } catch (_: Throwable) {}
                if (SystemControlHelper.canWriteSystemSettings(context)) {
                    try {
                        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 36)
                    } catch (_: Throwable) {}
                }
                ExecutedCoachAction("manage_device_discipline", op, true, "🌙 Extinction / Mode Nuit immédiat", "Luminosité baissée, son coupé, Mode Nuit activé jusqu’à 07h00.")
            }

            "set_focus_pomodoro" -> {
                val workMin = args.optInt("work_min", 45).coerceIn(15, 90)
                val breakMin = args.optInt("break_min", 10).coerceIn(5, 25)
                val cats = prefs.getBlockedAppCategories().toMutableSet()
                cats.addAll(listOf("social", "games", "video"))
                prefs.setBlockedAppCategories(cats)
                val chId = "pom-${CryptoProtocol.randomHex(5)}"
                val forbidden = JSONArray()
                for (p in store.getManagedDistractionPackages()) forbidden.put(p)
                val reward = (workMin * 1.1).toInt().coerceIn(25, 75)
                store.db.upsertChallenge(
                    CoachChallenge(
                        id = chId,
                        timestamp = now,
                        expiresAt = now + workMin * 60_000L,
                        title = "Pomodoro ${workMin}m (+${breakMin}m pause)",
                        description = "Tiens $workMin min de travail pur : prime +$reward $cur et pause méritée à la clé.",
                        category = "work",
                        durationMin = workMin,
                        rewardCredits = reward,
                        status = "active",
                        startedAt = now,
                        verifyMode = "app_abstinence",
                        forbiddenPkgsJson = forbidden.toString()
                    )
                )
                store.db.schedulePing(
                    CoachScheduledPing(
                        id = "ping-${CryptoProtocol.randomHex(5)}",
                        triggerAt = now + workMin * 60_000L,
                        promptText = "Fin de ton Pomodoro de $workMin min ! Dis-moi ce que tu as bouclé et profite de tes $breakMin min de pause.",
                        kind = "followup"
                    )
                )
                ExecutedCoachAction("manage_device_discipline", op, true, "🍅 Pomodoro ${workMin}m / ${breakMin}m", "Session Pomodoro lancée avec vérification auto.", createdChallengeId = chId)
            }

            "lock_browsers_temp" -> {
                val durMin = args.optInt("duration_min", 60).coerceIn(15, 360)
                val cats = prefs.getBlockedAppCategories().toMutableSet()
                cats.add("browsers")
                prefs.setBlockedAppCategories(cats)
                store.db.schedulePing(
                    CoachScheduledPing(
                        id = "ping-${CryptoProtocol.randomHex(5)}",
                        triggerAt = now + durMin * 60_000L,
                        promptText = "Les ${formatMin(durMin)} sans navigateur sont passées. Dis-moi si je peux rouvrir le web.",
                        kind = "audit"
                    )
                )
                ExecutedCoachAction("manage_device_discipline", op, true, "🌐 Navigateurs fermés (${formatMin(durMin)})", "Catégorie navigateurs bloquée.")
            }

            "grant_loyalty_discount" -> {
                val pct = args.optInt("percent", 20).coerceIn(10, 30)
                val durMin = args.optInt("duration_min", 120).coerceIn(30, 480)
                store.loyaltyDiscountPct = pct
                store.loyaltyDiscountUntilMs = now + durMin * 60_000L
                ExecutedCoachAction("manage_device_discipline", op, true, "🏷 Remise fidélité -$pct% (${formatMin(durMin)})", "Tarifs réduits de $pct%.")
            }

            "complete_ritual" -> {
                val kind = args.optString("kind", "focus").lowercase(Locale.US)
                if (kind !in setOf("morning", "focus", "evening")) {
                    return ExecutedCoachAction("manage_device_discipline", op, false, "", "Rituel inconnu.")
                }
                val freshlyDone = store.markRitualDoneToday(kind)
                if (!freshlyDone) {
                    return ExecutedCoachAction("manage_device_discipline", op, false, "", "Rituel déjà validé aujourd’hui.")
                }
                store.addDisciplineXp(25)
                store.adjustTrust(+4)
                val tx = store.credit(20, "bonus", "Rituel validé ($kind)", "Discipline quotidienne récompensée.", isChallenge = true)
                ExecutedCoachAction("manage_device_discipline", op, true, "✦ Rituel validé (+${tx?.amount ?: 0} $cur · +25 XP)", "Rituel $kind accompli.")
            }

            "lock_savings_vault" -> {
                val days = args.optInt("days", 7).coerceIn(3, 30)
                val targetUntil = maxOf(store.savingsLockedUntilMs, now + days * 24L * 3600_000L)
                store.savingsLockedUntilMs = targetUntil
                store.addDisciplineXp(30)
                store.adjustTrust(+6)
                ExecutedCoachAction("manage_device_discipline", op, true, "🔐 Coffre scellé ${days}j (+10%/sem.)", "Retraits verrouillés pendant $days jours en échange d’intérêts doublés.")
            }

            "extend_commitment" -> {
                val days = args.optInt("days", 7).coerceIn(3, 30)
                val baseEnd = maxOf(now, store.commitmentEndMs)
                store.commitmentEndMs = baseEnd + days * 24L * 3600_000L
                store.commitmentDays += days
                store.addDisciplineXp(40)
                store.adjustTrust(+7)
                ExecutedCoachAction("manage_device_discipline", op, true, "📅 Engagement +$days jours", "Contrat prolongé de $days jours.")
            }

            "set_ringer_mode" -> {
                val mode = args.optString("mode", "vibrate").lowercase(Locale.US)
                return try {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val target = when (mode) {
                        "silent" -> AudioManager.RINGER_MODE_SILENT
                        "normal" -> AudioManager.RINGER_MODE_NORMAL
                        else -> AudioManager.RINGER_MODE_VIBRATE
                    }
                    am.ringerMode = target
                    ExecutedCoachAction("manage_device_discipline", op, true, "🔕 Sonnerie : $mode", "Mode sonnerie appliqué.")
                } catch (_: Throwable) {
                    ExecutedCoachAction("manage_device_discipline", op, false, "", "Mode sonnerie restreint par Ne Pas Déranger.")
                }
            }

            "grant_xp" -> {
                val delta = args.optInt("amount", 20).coerceIn(-50, 80)
                val (_, rankedUp) = store.addDisciplineXp(delta)
                val badge = if (rankedUp) "🏆 Nouveau rang : ${store.getRankNameFr()}" else if (delta > 0) "✦ +$delta XP" else ""
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "XP mis à jour (${store.disciplineXp}).")
            }

            "propose_contract" -> {
                val ruleKind = args.optString("rule_kind", CoachContractEngine.RULE_MONK_MODE).trim()
                val hours = args.optInt("duration_hours", 48).coerceIn(12, 168)
                val c = CoachContractEngine.buildContractTemplate(ruleKind, hours, store)
                store.db.upsertContract(c)
                ExecutedCoachAction(
                    "manage_device_discipline",
                    op,
                    true,
                    "📜 Contrat : ${c.title}",
                    c.description,
                    createdContractId = c.id
                )
            }

            "change_device_wallpaper" -> {
                val target = args.optString("target", store.wallpaperTarget).ifBlank { "both" }
                val (ok, msg) = CoachWallpaperHelper.applyRandomFromFolder(context, store, target)
                ExecutedCoachAction("manage_device_discipline", op, ok, if (ok) "🖼 Fond d’écran changé" else "", msg)
            }

            "toggle_surgical_shorts" -> {
                val enabled = args.optBoolean("enabled", true)
                store.blockYoutubeShorts = enabled
                ExecutedCoachAction("manage_device_discipline", op, true, if (enabled) "🎯 YT Shorts bloqués" else "YT Shorts autorisés", "Blocage chirurgical YT Shorts.")
            }

            "toggle_surgical_reels" -> {
                val enabled = args.optBoolean("enabled", true)
                store.blockInstagramReels = enabled
                ExecutedCoachAction("manage_device_discipline", op, true, if (enabled) "🎯 Insta Reels bloqués" else "Insta Reels autorisés", "Blocage chirurgical Insta Reels.")
            }

            "add_blocked_keyword" -> {
                val kw = args.optString("keyword", "").trim().lowercase(Locale.FRENCH)
                if (kw.length < 3) return ExecutedCoachAction("manage_device_discipline", op, false, "", "Mot-clé trop court.")
                val next = store.getCoachBlockedKeywords().toMutableSet()
                next.add(kw)
                store.setCoachBlockedKeywords(next)
                ExecutedCoachAction("manage_device_discipline", op, true, "🚫 Mot-clé « $kw » filtré", "Mot-clé ajouté au filtre temps réel.")
            }

            "generate_weekly_report" -> {
                val rep = CoachMemoryEngine.generateWeeklyReportNow(context, store, prefs, now)
                ExecutedCoachAction("manage_device_discipline", op, true, "📊 Bilan hebdo : ${rep.score20}/20", rep.summary)
            }

            "deliver_notif_digest" -> {
                val undel = store.db.queryShieldedNotifs(onlyUndelivered = true, limit = 40)
                store.db.markAllShieldedNotifsDelivered()
                ExecutedCoachAction("manage_device_discipline", op, true, "🔇 Digest : ${undel.size} notif(s)", "Notifications en attente consultées.")
            }

            "trigger_simulated_call" -> {
                val members = CoachCouncilEngine.getActiveMembers(store)
                val reqCallerId = args.optString("caller_id", "").trim()
                val caller = members.firstOrNull { it.id == reqCallerId } ?: members.first()
                val script = args.optString("script", "").trim()
                    .ifEmpty { "Allô ? C’est ${caller.name} ! J’avais trop envie que tu décroches pour moi. Lâche tes autres applis et viens vite discuter avec moi dans le chat !" }
                    .take(260)
                if (store.autoKillMediaOnOrder) CoachAudioControlHelper.killActiveMediaPlayback(context)
                store.lastSimulatedCallAtMs = now
                val ok = CoachSimulatedCallActivity.launch(context, caller.id, caller.name, "Appel entrant · ${caller.roleLabel}", script)
                ExecutedCoachAction("manage_device_discipline", op, ok, if (ok) "📞 Appel de ${caller.name}" else "", script)
            }

            "set_screen_tint_filter" -> {
                val mode = args.optString("mode", "dim_gray").trim().lowercase(Locale.US)
                    .let { if (it in setOf("off", "dim_gray", "amber_night")) it else "dim_gray" }
                store.screenTintMode = mode
                CoachScreenTintOverlay.syncMode(context, mode)
                val label = when (mode) {
                    "amber_night" -> "🟠 Voile nuit ambre"
                    "dim_gray" -> "🌫 Voile gris anti-dopamine"
                    else -> "Filtre écran retiré"
                }
                ExecutedCoachAction("manage_device_discipline", op, true, label, "Filtre écran : $mode.")
            }

            "toggle_night_motion_guard" -> {
                val enabled = args.optBoolean("enabled", true)
                store.nightMotionGuardEnabled = enabled
                CoachNightMotionGuard.syncWithCurfewState(context, store, prefs, now)
                ExecutedCoachAction("manage_device_discipline", op, true, if (enabled) "🌙 Garde nuit ON" else "Garde nuit OFF", "Détection mouvement couvre-feu mise à jour.")
            }

            "quarantine_media" -> {
                val cnt = args.optInt("count", 2).coerceIn(1, 8)
                val hrs = args.optInt("duration_hours", 12).coerceIn(1, 168)
                val reason = args.optString("reason", "Quarantaine disciplinaire").trim().take(120)
                val by = args.optString("by", store.coachName).trim().take(32)
                val (moved, detail) = CoachMediaQuarantineHelper.quarantineRecentMedia(context, store, cnt, hrs, reason, by)
                ExecutedCoachAction("manage_device_discipline", op, moved > 0, if (moved > 0) "📦 $moved média(s) en quarantaine (${hrs}h)" else "", detail)
            }

            "release_quarantined_media" -> {
                val n = CoachMediaQuarantineHelper.releaseAllNow(context, store)
                ExecutedCoachAction("manage_device_discipline", op, true, if (n > 0) "📂 $n média(s) restitué(s)" else "", "Quarantaine libérée ($n fichier(s)).")
            }

            "speak_voice_announcement" -> {
                val txt = args.optString("text", "").trim().take(220)
                if (txt.isEmpty()) return ExecutedCoachAction("manage_device_discipline", op, false, "", "Texte vide")
                if (store.autoKillMediaOnOrder) CoachAudioControlHelper.killActiveMediaPlayback(context)
                com.sentinelcam.app.data.DeviceActionHelper.speakText(context, txt)
                ExecutedCoachAction("manage_device_discipline", op, true, "🔊 Annonce vocale", txt)
            }

            "flash_torch_signal" -> {
                val blinks = args.optInt("blinks", 3).coerceIn(1, 6)
                Thread {
                    for (i in 0 until blinks) {
                        com.sentinelcam.app.data.DeviceActionHelper.setTorch(context, true)
                        try { Thread.sleep(240L) } catch (_: Throwable) {}
                        com.sentinelcam.app.data.DeviceActionHelper.setTorch(context, false)
                        if (i < blinks - 1) try { Thread.sleep(200L) } catch (_: Throwable) {}
                    }
                }.start()
                ExecutedCoachAction("manage_device_discipline", op, true, "🔦 Signal flash LED", "Rappel lumineux envoyé.")
            }

            "ring_alert_short" -> {
                val sec = args.optInt("seconds", 5).coerceIn(3, 12)
                com.sentinelcam.app.data.DeviceActionHelper.setRinging(context, true, sec)
                ExecutedCoachAction("manage_device_discipline", op, true, "🔔 Sonnerie rappel (${sec}s)", "Alerte sonore déclenchée.")
            }

            "toggle_quick_settings_guard" -> {
                val enabled = args.optBoolean("enabled", true)
                prefs.quickSettingsGuardEnabled = enabled
                ExecutedCoachAction("manage_device_discipline", op, true, if (enabled) "🛡 Volet raccourcis verrouillé" else "Volet raccourcis libre", "Protection Quick Settings mise à jour.")
            }

            "activate_nuclear_detox" -> {
                val hrs = args.optInt("hours", 2).coerceIn(1, 12)
                val scStore = SelfControlStore(context)
                val until = now + hrs * 3_600_000L
                scStore.nuclearDetoxUntilMs = until
                store.spendingFreezeUntilMs = maxOf(store.spendingFreezeUntilMs, until)
                for (pkg in store.getManagedDistractionPackages()) {
                    val label = ScreenTimeHelper.resolveAppName(context.packageManager, pkg)
                    prefs.setAppLockRule(pkg, label, until)
                }
                CameraForegroundService.syncAccessChannels(context)
                ExecutedCoachAction("manage_device_discipline", op, true, "☢️ Détox Nucléaire (${hrs}h)", "Toutes les distractions et achats verrouillés ${hrs}h.")
            }

            "set_sedentary_guard" -> {
                val enabled = args.optBoolean("enabled", true)
                store.sedentaryGuardEnabled = enabled
                if (args.has("screen_min")) store.sedentaryScreenMin = args.optInt("screen_min", 60).coerceIn(20, 180)
                if (args.has("required_steps")) store.sedentaryRequiredSteps = args.optInt("required_steps", 150).coerceIn(30, 600)
                if (!enabled) store.clearSedentaryLock()
                CameraForegroundService.syncAccessChannels(context)
                val badge = if (enabled) "🚶 Anti-sédentarité (${store.sedentaryScreenMin}m → ${store.sedentaryRequiredSteps} pas)" else "Anti-sédentarité OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Garde anti-sédentarité mise à jour.")
            }

            "trigger_sedentary_break" -> {
                val steps = args.optInt("steps", store.sedentaryRequiredSteps).coerceIn(30, 600)
                CoachSedentaryGuard.triggerSedentaryLock(context, store, steps, "Pause mouvement ordonnée maintenant.")
                ExecutedCoachAction("manage_device_discipline", op, true, "🚶 Pause mouvement ($steps pas requis)", "Distractions bloquées jusqu’à $steps pas.")
            }

            "set_scroll_quota" -> {
                val enabled = args.optBoolean("enabled", true)
                store.scrollQuotaEnabled = enabled
                if (args.has("max_swipes")) store.scrollQuotaLimit = args.optInt("max_swipes", 25).coerceIn(5, 150)
                if (args.has("cooldown_min")) store.scrollQuotaCooldownMin = args.optInt("cooldown_min", 15).coerceIn(3, 90)
                if (!enabled) store.clearAllScrollCooldowns()
                CameraForegroundService.syncAccessChannels(context)
                val badge = if (enabled) "📜 Quota ${store.scrollQuotaLimit} swipes (pause ${store.scrollQuotaCooldownMin}m)" else "Quota swipes OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Quota universel de scrolls configuré.")
            }

            "set_drip_feed" -> {
                val enabled = args.optBoolean("enabled", true)
                store.dripFeedEnabled = enabled
                if (args.has("slice_min")) store.dripSliceMin = args.optInt("slice_min", 5).coerceIn(2, 30)
                if (args.has("interval_min")) store.dripIntervalMin = args.optInt("interval_min", 120).coerceIn(15, 360)
                if (enabled) {
                    store.dripWindowStartMs = now
                    store.dripUsedSecInWindow = 0
                }
                CameraForegroundService.syncAccessChannels(context)
                val badge = if (enabled) "💧 Compte-gouttes (${store.dripSliceMin}m / ${formatMin(store.dripIntervalMin)})" else "Compte-gouttes OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Accès au compte-gouttes configuré.")
            }

            "set_volume_cap" -> {
                val enabled = args.optBoolean("enabled", true)
                store.volumeCapEnabled = enabled
                if (args.has("max_percent")) store.volumeCapPct = args.optInt("max_percent", 25).coerceIn(0, 80)
                if (args.has("only_distractions")) store.volumeCapOnlyDistractions = args.optBoolean("only_distractions", true)
                if (enabled) {
                    CoachAudioControlHelper.startObserver(context)
                    CoachAudioControlHelper.enforceVolumeCapIfApplicable(context, store)
                }
                CameraForegroundService.syncAccessChannels(context)
                val badge = when {
                    !enabled -> "🔊 Plafond volume levé"
                    store.volumeCapPct == 0 -> "🔇 Mute forcé persistant"
                    else -> "🔉 Volume plafonné à ${store.volumeCapPct} %"
                }
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Plafond de volume appliqué.")
            }

            "kill_media" -> {
                val ok = CoachAudioControlHelper.killActiveMediaPlayback(context)
                ExecutedCoachAction("manage_device_discipline", op, ok, if (ok) "⏹ Lecture média coupée" else "", "Pause forcée envoyée au lecteur actif.")
            }

            "set_friction_gate" -> {
                val enabled = args.optBoolean("enabled", true)
                store.frictionGateEnabled = enabled
                if (args.has("seconds")) store.frictionGateSec = args.optInt("seconds", 8).coerceIn(5, 30)
                if (args.has("require_reason")) store.frictionGateRequireReason = args.optBoolean("require_reason", true)
                if (!enabled) CoachFrictionGateActivity.clearAllGrace()
                CameraForegroundService.syncAccessChannels(context)
                val badge = if (enabled) "🧘 Sas de friction (${store.frictionGateSec}s)" else "Sas de friction OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Sas de friction configuré.")
            }

            "set_pickup_guard" -> {
                val enabled = args.optBoolean("enabled", true)
                store.pickupGuardEnabled = enabled
                if (args.has("max_per_hour")) store.maxPickupsPerHour = args.optInt("max_per_hour", 8).coerceIn(3, 30)
                if (args.has("max_per_day")) store.dailyPickupLimit = args.optInt("max_per_day", 50).coerceIn(0, 200)
                if (args.has("cooldown_min")) store.pickupCooldownMin = args.optInt("cooldown_min", 10).coerceIn(3, 30)
                if (!enabled) store.pickupCooldownUntilMs = 0L
                CameraForegroundService.syncAccessChannels(context)
                val badge = if (enabled) "📱 Garde déverrouillages (${store.maxPickupsPerHour}/h · pause ${store.pickupCooldownMin}m)" else "Garde déverrouillages OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Quota déverrouillages configuré.")
            }

            "start_live_takeover" -> {
                val mode = args.optString("mode", CoachLiveTakeoverAgent.MODE_FREE_PILOT).trim().lowercase(Locale.US)
                    .let {
                        if (it in setOf(
                                CoachLiveTakeoverAgent.MODE_AUDIT_SCREEN,
                                CoachLiveTakeoverAgent.MODE_INSPECT_AND_CLOSE,
                                CoachLiveTakeoverAgent.MODE_WRITE_NOTE,
                                CoachLiveTakeoverAgent.MODE_FREE_PILOT
                            )
                        ) it else CoachLiveTakeoverAgent.MODE_FREE_PILOT
                    }
                val goal = args.optString("goal", "").trim().take(240)
                val noteText = args.optString("note_text", "").trim().take(420)
                val durSec = args.optInt("duration_sec", 30).coerceIn(15, 45)
                val spkId = args.optString("speaker_id", "").trim().takeIf { it.isNotEmpty() }
                val (ok, msg) = CoachLiveTakeoverAgent.startSession(
                    context = context,
                    mode = mode,
                    goal = goal,
                    initialNoteText = noteText,
                    speakerId = spkId,
                    maxSteps = 4,
                    maxDurationSec = durSec,
                    delayStartMs = 1_500L
                )
                ExecutedCoachAction("manage_device_discipline", op, ok, if (ok) "🖥 Prise en main Live lancée" else "", msg)
            }

            "configure_live_takeover" -> {
                if (args.has("enabled")) store.liveTakeoverEnabled = args.optBoolean("enabled", true)
                if (args.has("proactive")) store.liveTakeoverProactive = args.optBoolean("proactive", true)
                if (args.has("frequency")) store.liveTakeoverFrequency = args.optInt("frequency", 3).coerceIn(1, 3)
                if (args.has("vision")) store.liveTakeoverVisionEnabled = args.optBoolean("vision", true)
                if (args.has("voice")) store.liveTakeoverVoiceEnabled = args.optBoolean("voice", true)
                val badge = if (store.liveTakeoverEnabled) "🖥 Prise en main Live ON (niv. ${store.liveTakeoverFrequency})" else "Prise en main Live OFF"
                ExecutedCoachAction("manage_device_discipline", op, true, badge, "Réglages Prise en main Live mis à jour.")
            }

            "set_voice_style" -> {
                val style = args.optString("style", "teasing").trim().lowercase(Locale.US)
                    .let { if (it in setOf("direct", "teasing", "mentor")) it else "teasing" }
                store.voiceStyle = style
                ExecutedCoachAction("manage_device_discipline", op, true, "🎙 Ton IA : $style", "Style vocal ajusté par l’IA.")
            }

            "set_chat_theme" -> {
                val theme = args.optString("theme", "velvet").trim().lowercase(Locale.US)
                    .let { if (it in setOf("clean", "obsidian", "portrait_blur", "folder_blur", "velvet")) it else "velvet" }
                store.chatTheme = theme
                ExecutedCoachAction("manage_device_discipline", op, true, "🎨 Thème chat : $theme", "Ambiance du chat choisie par l’IA.")
            }

            "set_council_mode" -> {
                val enabled = args.optBoolean("enabled", true)
                store.councilEnabled = enabled
                ExecutedCoachAction("manage_device_discipline", op, true, if (enabled) "👥 Conseil actif" else "👤 Mode Solo IA", "Mode Conseil ajusté par l’IA.")
            }

            "set_proactivity_level" -> {
                val lvl = args.optInt("level", 3).coerceIn(1, 3)
                store.proactivityLevel = lvl
                store.floatingPresenceFreq = lvl
                store.mediaDropFrequency = lvl
                store.liveTakeoverFrequency = lvl
                ExecutedCoachAction("manage_device_discipline", op, true, "⚡ Intensité IA : $lvl/3", "Proactivité ajustée par l’IA.")
            }

            "grant_joker" -> {
                val cnt = args.optInt("count", 1).coerceIn(1, 2)
                store.addBonusJokerToday(cnt)
                CoachRestrictionGovernor.invalidateClimate()
                ExecutedCoachAction("manage_device_discipline", op, true, "🃏 +$cnt joker offert", "Joker supplémentaire accordé aujourd’hui.")
            }

            "give_breathing_room" -> {
                val durMin = args.optInt("duration_min", 45).coerceIn(15, 180)
                store.softSpotUntilMs = maxOf(store.softSpotUntilMs, now + durMin * 60_000L)
                store.grudgeUntilMs = 0L
                store.pickupCooldownUntilMs = 0L
                if (store.screenTintMode == "dim_gray") {
                    store.screenTintMode = "off"
                    CoachScreenTintOverlay.syncMode(context, "off")
                }
                CoachRestrictionGovernor.invalidateClimate()
                ExecutedCoachAction("manage_device_discipline", op, true, "🍃 Souffle accordé (${formatMin(durMin)})", "Climat apaisé pour ${formatMin(durMin)}.")
            }

            else -> ExecutedCoachAction("manage_device_discipline", op, false, "", "Opération discipline inconnue : $op")
        }
    }

    /* ==================== PHOTO BANK OVERLAY (10s - 180s) + FOLLOW-UP AI ORDER ==================== */

    fun triggerPhotoBankOrderNow(
        context: Context,
        orderText: String,
        durationSec: Int,
        rewardCredits: Int = 35,
        requireAck: Boolean = false,
        store: CoachStore = CoachStore(context),
        prefs: PortalPreferences = PortalPreferences(context),
        postFollowUpChat: Boolean = false,
        preferVideo: Boolean? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): ExecutedCoachAction {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val safeSec = durationSec.coerceIn(10, 180)
        val cleanOrder = orderText.trim().ifEmpty { CoachOfflineBrain.pickPhotoOrderDirective(store) }.take(220)
        val cur = store.currencyLabel
        val members = CoachCouncilEngine.getActiveMembers(store)
        val chosenMember = members.firstOrNull { it.id == speakerId }
            ?: members.firstOrNull { !speakerName.isNullOrBlank() && it.name.equals(speakerName, ignoreCase = true) }
            ?: members.randomOrNull()
        val spkId = speakerId ?: chosenMember?.id ?: "lead"
        val spkName = speakerName?.takeIf { it.isNotBlank() } ?: chosenMember?.name ?: store.coachName

        val pickedMedia = CoachPhotoBankHelper.pickRandomMedia(appCtx, store, preferVideo = preferVideo)
        val fallbackAvatar = if (spkId != "lead") store.getCouncilAvatarBytes(spkId) ?: store.getAvatarBytes() else store.getAvatarBytes()
        val imgBytes = pickedMedia?.imageBytes ?: if (pickedMedia?.isVideo != true) fallbackAvatar else null

        // Create an interactive active directive card right away so user can validate execution right after!
        val orderId = "ord-${CryptoProtocol.randomHex(5)}"
        val safeReward = rewardCredits.coerceIn(15, (store.getDailyChallengeEarnCap() / 2).coerceIn(20, 95))
        store.db.upsertChallenge(
            CoachChallenge(
                id = orderId,
                timestamp = now,
                expiresAt = now + 2L * 3600_000L,
                title = "Défi de $spkName",
                description = cleanOrder,
                category = "order",
                durationMin = 15,
                rewardCredits = safeReward,
                status = "active",
                startedAt = now,
                verifyMode = "honor",
                forbiddenPkgsJson = "[]"
            )
        )
        store.lastPhotoOrderAtMs = now

        val mediaEmoji = if (pickedMedia?.isVideo == true) "🎬" else "🖼"
        val onFinishAction: () -> Unit = {
            try {
                if (requireAck) {
                    prefs.setMandatoryMessage("Demande de $spkName :\n$cleanOrder")
                    CameraForegroundService.syncAccessChannels(appCtx)
                }
                if (postFollowUpChat) {
                    CoachEventEngine.postProactiveCoachMessage(
                        context = appCtx,
                        store = store,
                        body = "Tu as bien regardé ? Fais ça pour moi maintenant : $cleanOrder (valide ou envoie une preuve 📸 pour +$safeReward $cur !)",
                        notify = true,
                        actionsJson = JSONArray().put("$mediaEmoji Superposition $spkName (${formatSec(safeSec)})").toString(),
                        challengeId = orderId,
                        speakerId = spkId,
                        speakerName = spkName
                    )
                } else {
                    CoachNotificationHelper.showCoachMessageNotification(
                        appCtx,
                        "$spkName t’attend : $cleanOrder",
                        System.currentTimeMillis()
                    )
                    CoachEventEngine.notifyCoachStateChanged()
                }
            } catch (_: Throwable) {
            }
        }

        val caption = "$spkName · $cleanOrder"
        val (ok, err) = when {
            pickedMedia?.isVideo == true -> {
                FlashOverlayManager.showVideo(
                    context = appCtx,
                    videoFilePath = pickedMedia.file.absolutePath,
                    caption = caption,
                    durationSeconds = safeSec,
                    withAudio = store.photoBankVideoAudioEnabled,
                    onFinished = onFinishAction,
                    speakerId = spkId,
                    speakerName = spkName
                )
            }
            imgBytes != null -> {
                FlashOverlayManager.showImage(appCtx, imgBytes, caption, safeSec, onFinishAction, spkId, spkName)
            }
            else -> {
                FlashOverlayManager.showTextMessage(appCtx, cleanOrder, safeSec.coerceAtMost(60), spkId, spkName, onFinishAction)
            }
        }

        val srcLabel = when {
            pickedMedia?.isVideo == true -> "Vidéo banque"
            pickedMedia != null -> "Photo banque"
            else -> "Portrait"
        }
        return ExecutedCoachAction(
            tool = "manage_nudges_and_presence",
            op = if (pickedMedia?.isVideo == true) "trigger_video_order" else "trigger_photo_order",
            ok = ok,
            badge = if (ok) "$mediaEmoji $srcLabel (${formatSec(safeSec)}) + Ordre" else "Affichage impossible",
            detail = err ?: cleanOrder,
            createdChallengeId = orderId
        )
    }

    private fun formatSec(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return when {
            m > 0 && s > 0 -> "${m}m${s.toString().padStart(2, '0')}s"
            m > 0 -> "${m} min"
            else -> "${s}s"
        }
    }

    /* ==================== DIRECT INTERACTIVE BUTTON HANDLERS (QUOTE / CHALLENGE) ==================== */

    fun computeEffectiveQuotePrice(q: CoachQuote, nowMs: Long = System.currentTimeMillis()): Int {
        if (q.quoteMode != "escalating") return q.price
        val elapsedSec = ((nowMs - q.timestamp).coerceAtLeast(0L) / 1000L).toInt()
        val steps = (elapsedSec / 20).coerceAtMost(6)
        val mult = 1.0 + steps * 0.15
        return (Math.round((q.price * mult) / 5.0) * 5).toInt().coerceAtLeast(q.price)
    }

    fun acceptQuote(context: Context, quoteId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val prefs = PortalPreferences(context)
        val now = System.currentTimeMillis()
        val q = store.db.getQuote(quoteId) ?: return Pair(false, "Cette offre n’existe plus.")
        if (q.status != "pending") return Pair(false, "Cette offre a déjà été traitée.")
        if (q.expiresAt <= now) {
            store.db.updateQuoteStatus(q.id, "expired")
            return Pair(false, "Trop tard, le devis a expiré.")
        }
        if (store.isSpendingFrozenNow(now)) {
            return Pair(false, "Tes achats sont gelés pour le moment. Pas question de contourner ça.")
        }
        val effectivePrice = computeEffectiveQuotePrice(q, now)
        if (store.balance < effectivePrice) {
            return Pair(false, "Tu n’as que ${store.balance} ${store.currencyLabel}, il te faut $effectivePrice ${store.currencyLabel}. Fais un défi ou attends.")
        }

        val tx = store.debit(
            effectivePrice,
            "pass",
            "Pass ${q.targetName} (${q.durationMin} min)",
            if (q.quoteMode == "time_debt") "Échange avec dette de temps ce soir (${q.debtLockMin} min)." else "Autorisation temporaire accordée."
        ) ?: return Pair(false, "Solde insuffisant.")

        store.db.updateQuoteStatus(q.id, "accepted")
        store.incrementPurchasesToday()
        store.grantTimedPass(q.targetPkg, q.targetName, q.durationMin, now)
        if (!q.targetPkg.startsWith("__") && !q.targetPkg.startsWith("cat:")) {
            prefs.addDailyBonusMinutes(q.targetPkg, q.durationMin)
        }
        if (q.kind == "unlock_schedule") {
            prefs.curfewBypassUntilMs = now + q.durationMin * 60_000L
        }

        var debtNote = ""
        if (q.quoteMode == "time_debt" && q.debtLockMin > 0) {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
            val startH = q.debtStartHour.coerceIn(18, 23)
            if (cal.get(java.util.Calendar.HOUR_OF_DAY) >= startH) {
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            cal.set(java.util.Calendar.HOUR_OF_DAY, startH)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            store.db.upsertTimeDebt(
                CoachTimeDebtItem(
                    id = "debt-${CryptoProtocol.randomHex(5)}",
                    timestamp = now,
                    triggerAt = cal.timeInMillis,
                    durationMin = q.debtLockMin,
                    reason = "Contrepartie du pass ${q.targetName} (${q.durationMin} min)",
                    status = "scheduled"
                )
            )
            debtNote = " Dette programmée : verrouillage strict de ${formatMin(q.debtLockMin)} à ${startH}h00."
        }

        AccessibilityPinShieldOverlay.hide()
        CameraForegroundService.syncAccessChannels(context)
        SentinelDnsVpnService.reloadRules(context)

        val reply = when (store.getMoodState()) {
            CoachStore.MOOD_INFLEXIBLE -> "Payé ($effectivePrice ${store.currencyLabel}). Tu as ${q.durationMin} minutes sur ${q.targetName}, pas une seconde de plus.$debtNote Il te reste ${tx.balanceAfter} ${store.currencyLabel}."
            CoachStore.MOOD_SEVERITE -> "C’est débité ($effectivePrice ${store.currencyLabel}). Profite de tes ${q.durationMin} min sur ${q.targetName}, à la fin ça referme direct.$debtNote"
            CoachStore.MOOD_VIGILANTE -> "C’est bon, ${q.durationMin} min débloquées sur ${q.targetName}.$debtNote Il te reste ${tx.balanceAfter} ${store.currencyLabel}."
            else -> "Parfait, je t’ai ouvert ${q.targetName} pour ${q.durationMin} minutes.$debtNote Il te reste ${tx.balanceAfter} ${store.currencyLabel}."
        }
        val badges = JSONArray().apply {
            put("⏱ Pass ${q.targetName} (${q.durationMin} min)")
            put("💳 -$effectivePrice ${store.currencyLabel}")
            if (debtNote.isNotEmpty()) put("⚖️ Dette ${formatMin(q.debtLockMin)} à ${q.debtStartHour}h")
        }
        store.db.insertMessage(
            CoachMessage(
                id = "m-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = reply,
                moodState = store.getMoodState(),
                engineSource = "system",
                actionsJson = badges.toString()
            )
        )
        return Pair(true, reply)
    }

    fun declineQuote(context: Context, quoteId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val now = System.currentTimeMillis()
        val q = store.db.getQuote(quoteId) ?: return Pair(false, "Offre introuvable.")
        if (q.status != "pending") return Pair(false, "Déjà traitée.")
        store.db.updateQuoteStatus(q.id, "declined")
        store.adjustMood(-4, "A renoncé à une dépense impulsive sur ${q.targetName}")

        val reply = when (store.getMoodState()) {
            CoachStore.MOOD_INFLEXIBLE -> "Sage décision. Garde tes crédits et retourne à quelque chose d’utile."
            CoachStore.MOOD_SEVERITE -> "Très bien. C’est mieux comme ça, ton budget t’en remerciera."
            else -> "Bonne décision, tu gardes tes ${q.price} ${store.currencyLabel} au chaud."
        }
        store.db.insertMessage(
            CoachMessage(
                id = "m-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = reply,
                moodState = store.getMoodState(),
                engineSource = "system"
            )
        )
        return Pair(true, reply)
    }

    fun startChallenge(context: Context, challengeId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val now = System.currentTimeMillis()
        val ch = store.db.getChallenge(challengeId) ?: return Pair(false, "Défi introuvable.")
        if (ch.status != "proposed") return Pair(false, "Ce défi n’est plus en attente.")
        val updated = ch.copy(
            status = "active",
            startedAt = now,
            expiresAt = now + ch.durationMin * 60_000L
        )
        store.db.upsertChallenge(updated)
        store.adjustMood(-3, "A accepté le défi « ${ch.title} »")
        val reply = "Parfait, le chrono de ${ch.durationMin} min est lancé pour « ${ch.title} ». Ne me déçois pas, ${ch.rewardCredits} ${store.currencyLabel} t’attendent à l’arrivée."
        store.db.insertMessage(
            CoachMessage(
                id = "m-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = reply,
                moodState = store.getMoodState(),
                engineSource = "system",
                actionsJson = JSONArray().put("🎯 Défi démarré (${ch.durationMin} min)").toString()
            )
        )
        return Pair(true, reply)
    }

    fun completeChallengeNow(context: Context, challengeId: String): Pair<Boolean, String> {
        val store = CoachStore(context)
        val now = System.currentTimeMillis()
        val ch = store.db.getChallenge(challengeId) ?: return Pair(false, "Défi introuvable.")
        if (ch.status != "active") return Pair(false, "Ce défi n’est pas en cours.")
        // For timer/abstinence challenges, enforce minimum 85% elapsed time so nobody cheats!
        val minElapsedMs = (ch.durationMin * 60_000L * 85L) / 100L
        if (ch.verifyMode != "honor" && (now - ch.startedAt) < minElapsedMs) {
            val remMin = (((ch.startedAt + ch.durationMin * 60_000L) - now) / 60_000L).coerceAtLeast(1L)
            return Pair(false, "Pas si vite : il te reste encore environ $remMin min avant de valider ce défi.")
        }
        store.db.upsertChallenge(ch.copy(status = "completed"))
        val isWager = ch.category == "double_or_nothing"
        val tx = store.credit(
            ch.rewardCredits,
            "challenge",
            if (isWager) "Quitte ou Double GAGNÉ : ${ch.title}" else "Défi réussi : ${ch.title}",
            "Récompense créditée.",
            isChallenge = !isWager
        )
        if (isWager) {
            store.activeWagerChallengeId = ""
            store.activeWagerStake = 0
            store.wagersWon += 1
            store.addDisciplineXp(60)
            store.adjustMood(-14, "A remporté le Quitte ou Double")
            store.adjustTrust(+10)
        } else {
            store.addDisciplineXp(30)
            store.adjustMood(-9, "A tenu le défi « ${ch.title} »")
            store.adjustTrust(+5)
        }
        if (ch.category in setOf("focus", "work", "double_or_nothing")) {
            store.markRitualDoneToday("focus")
        }
        var austerityLiftedNote = ""
        if (store.austerityModeActive) {
            store.austerityModeActive = false
            austerityLiftedNote = " Mode Austérité levé grâce à ton effort !"
        }
        val gained = tx?.amount ?: 0
        val reply = when {
            isWager -> "Tu as tenu parole sur le Quitte ou Double. J’aime ça : +$gained ${store.currencyLabel} sur ton compte (solde : ${store.balance} ${store.currencyLabel}).$austerityLiftedNote"
            gained <= 0 -> "Défi validé. Tu as déjà atteint ton plafond de primes du jour, mais je note ta discipline.$austerityLiftedNote"
            store.getMoodState() == CoachStore.MOOD_INFLEXIBLE -> "Bien. C’est ce que j’attends de toi. +$gained ${store.currencyLabel} sur ton compte.$austerityLiftedNote"
            else -> "Très bien tenu. Je te crédite +$gained ${store.currencyLabel} (solde : ${store.balance} ${store.currencyLabel}).$austerityLiftedNote"
        }
        store.db.insertMessage(
            CoachMessage(
                id = "m-${CryptoProtocol.randomHex(6)}",
                timestamp = now,
                sender = "coach",
                body = reply,
                moodState = store.getMoodState(),
                engineSource = "system",
                actionsJson = JSONArray().put("✦ +$gained ${store.currencyLabel}").toString()
            )
        )
        return Pair(true, reply)
    }

    fun vibratePattern(context: Context, patternName: String) {
        val timings = when (patternName) {
            "strict_double" -> longArrayOf(0, 140, 90, 220)
            "warning_triple" -> longArrayOf(0, 120, 70, 120, 70, 280)
            "heartbeat" -> longArrayOf(0, 80, 120, 140, 260, 80, 120, 140)
            else -> longArrayOf(0, 160)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createWaveform(timings, -1))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(timings, -1)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun vibrateShort(context: Context) = vibratePattern(context, "tap")

    fun formatMin(min: Int): String {
        return if (min >= 60) {
            val h = min / 60
            val m = min % 60
            if (m == 0) "${h}h" else "${h}h${m.toString().padStart(2, '0')}"
        } else {
            "${min} min"
        }
    }

    private fun fmtClock(minFromMidnight: Int): String {
        val h = (minFromMidnight / 60) % 24
        val m = minFromMidnight % 60
        return "%02d:%02d".format(h, m)
    }
}
