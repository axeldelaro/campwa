package com.sentinelcam.app.ai

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import com.sentinelcam.app.control.FlashOverlayManager
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.control.SystemControlHelper
import com.sentinelcam.app.data.DeviceActionHelper
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% Local Autonomous Human AI Guardian & Full-Control Executor (v70.0).
 * - Uses on-device MediaPipe LLM (Phi-4 Mini 3.8B or Qwen2.5 1.5B, zero API / zero quota)
 *   for natural human French reasoning, negotiation, memory & proactive control.
 * - Full unrestricted action toolbox: screen freeze, touch mute, curtain dim, screen lock,
 *   device pause, app block/unblock, quotas, bonus/malus, Reels limits, fullscreen flash,
 *   loudspeaker TTS, brightness, volume, DNS firewall, Home/Back/Launch app, ring alerts.
 */
object AutonomousHumanAiController {

    private val evalInFlight = AtomicBoolean(false)

    @Volatile
    private var lastObservedPkg: String = ""

    @Volatile
    private var currentPkgSinceMs: Long = 0L

    @Volatile
    private var lastIdleSkipAtMs: Long = 0L

    private val EMERGENCY_PROTECTED_PKGS = setOf(
        "com.sentinelcam.app",
        "com.android.phone",
        "com.android.server.telecom",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.android.incallui",
        "com.android.emergency",
        "com.miui.securitycore"
    )

    private val COMMON_APP_ALIASES = mapOf(
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "instagram" to listOf("com.instagram.android"),
        "insta" to listOf("com.instagram.android"),
        "youtube" to listOf("com.google.android.youtube"),
        "yt" to listOf("com.google.android.youtube"),
        "snapchat" to listOf("com.snapchat.android"),
        "snap" to listOf("com.snapchat.android"),
        "whatsapp" to listOf("com.whatsapp"),
        "discord" to listOf("com.discord"),
        "chrome" to listOf("com.android.chrome"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "facebook" to listOf("com.facebook.katana"),
        "reddit" to listOf("com.reddit.frontpage"),
        "twitch" to listOf("tv.twitch.android.app"),
        "telegram" to listOf("org.telegram.messenger"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "spotify" to listOf("com.spotify.music"),
        "jeux" to listOf("com.supercell.brawlstars", "com.roblox.client", "com.mojang.minecraftpe")
    )

    /**
     * Handles a direct French chat message from the user/parent to the local AI.
     * The AI reads live device context + memory, replies naturally, AND immediately executes any decided actions.
     */
    fun handleUserChatMessage(
        context: Context,
        userText: String,
        onStateChanged: () -> Unit = {}
    ): JSONObject {
        val appCtx = context.applicationContext
        val store = LocalAiStore(appCtx)
        val cleanText = userText.trim().take(1_000)
        if (cleanText.isEmpty()) {
            return store.buildFullStatusJson()
        }

        store.appendChatMessage(role = "user", text = cleanText)
        onStateChanged()

        val result = runReasoningCycle(
            context = appCtx,
            trigger = "chat",
            userMessage = cleanText,
            onStateChanged = onStateChanged
        )
        return result
    }

    /**
     * Runs an autonomous proactive observation cycle (either periodic 24/7 loop or forced "Analyser maintenant").
     */
    fun runAutonomousEvaluation(
        context: Context,
        trigger: String = "autonomous",
        forceNow: Boolean = false,
        onStateChanged: () -> Unit = {}
    ): JSONObject {
        val appCtx = context.applicationContext
        val store = LocalAiStore(appCtx)
        if (!forceNow && (!store.enabled || !store.autonomousLoopEnabled)) {
            return store.buildFullStatusJson()
        }

        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val screenOn = pm?.isInteractive ?: true
        if (!forceNow && !screenOn) {
            return store.buildFullStatusJson()
        }

        val now = System.currentTimeMillis()
        val fgPkg = SentinelAccessibilityService.lastWindowPackage
            ?: ScreenTimeHelper.detectCurrentForegroundPackage(appCtx)
            ?: ""

        if (fgPkg != lastObservedPkg) {
            lastObservedPkg = fgPkg
            currentPkgSinceMs = now
        } else if (currentPkgSinceMs == 0L) {
            currentPkgSinceMs = now
        }

        // 1) Check expired negotiated promise first (triggers immediately with high priority!)
        val promiseExpired = store.activePromiseUntilMs > 0L && now >= store.activePromiseUntilMs
        if (promiseExpired) {
            val summary = store.activePromiseSummary
            val afterAct = store.activePromiseAfterAction
            store.clearActivePromise()
            val promptHint = "La promesse négociée vient d'expirer : « $summary » (suite prévue : ${afterAct.ifEmpty { "vérifier et agir" }}). Évalue la situation actuelle avec humanité et agis si nécessaire."
            return runReasoningCycle(
                context = appCtx,
                trigger = "promise_expired",
                userMessage = promptHint,
                onStateChanged = onStateChanged
            )
        }

        // 2) Battery-friendly smart skip if idle on Home screen / AdminHub itself during periodic check
        if (!forceNow) {
            val launcherPkg = ScreenTimeHelper.getDefaultLauncherPackage(appCtx)
            val isHomeOrSelf = fgPkg.isEmpty() || fgPkg == launcherPkg || fgPkg == appCtx.packageName
            if (isHomeOrSelf && now - lastIdleSkipAtMs < 300_000L) {
                return store.buildFullStatusJson()
            }
            if (isHomeOrSelf) lastIdleSkipAtMs = now
        }

        return runReasoningCycle(
            context = appCtx,
            trigger = trigger,
            userMessage = null,
            onStateChanged = onStateChanged
        )
    }

    /**
     * Releases all active AI-applied restrictions immediately (1-click safety / parent reset).
     */
    fun releaseAllAiControls(context: Context, onStateChanged: () -> Unit = {}): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val prefs = PortalPreferences(appCtx)
        val store = LocalAiStore(appCtx)
        prefs.readOnlyUntilMs = 0L
        prefs.screenPausedUntilMs = 0L
        prefs.reelsCooldownUntilMs = 0L
        prefs.clearAllAppLocks()
        ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(appCtx)
        ReadOnlyScreenOverlay.hide()
        FlashOverlayManager.dismissNow()
        DeviceActionHelper.setRinging(appCtx, false)
        store.clearActivePromise()
        store.appendDecision(
            trigger = "manual_release",
            appName = "Système",
            reasoning = "Levée manuelle de toutes les restrictions actives.",
            actionsExecuted = listOf("release_all_locks"),
            usedLlm = false
        )
        onStateChanged()
        return Pair(true, "Toutes les restrictions écran/applis ont été levées.")
    }

    private fun runReasoningCycle(
        context: Context,
        trigger: String,
        userMessage: String?,
        onStateChanged: () -> Unit
    ): JSONObject {
        val store = LocalAiStore(context)
        if (!evalInFlight.compareAndSet(false, true)) {
            return store.buildFullStatusJson()
        }
        try {
            val prefs = PortalPreferences(context)
            val snapshot = buildLiveContextSnapshot(context, prefs, store)
            val downloadedModelId = LocalAiModelManager.getAnyDownloadedModelId(context, store.selectedModelId)

            var rawOutput: String? = null
            var usedLlm = false

            if (downloadedModelId != null) {
                val sysPrompt = buildSystemPrompt(store)
                val usrPrompt = buildUserPrompt(trigger, snapshot, userMessage, store)
                val temp = if (trigger == "chat") 0.62f else 0.42f
                val (gen, _) = LocalLlmEngine.generateStructuredTurn(
                    context = context,
                    modelId = downloadedModelId,
                    backendPref = store.backendPreference,
                    systemPrompt = sysPrompt,
                    userPrompt = usrPrompt,
                    temperature = temp,
                    onStateChanged = onStateChanged
                )
                if (!gen.isNullOrBlank()) {
                    rawOutput = gen
                    usedLlm = true
                }
            }

            val parsed = if (rawOutput != null) {
                parseAiDecisionJson(rawOutput)
            } else {
                runBuiltInHumanFallback(context, trigger, snapshot, userMessage, store)
            }

            store.lastEvaluationAtMs = System.currentTimeMillis()
            if (parsed.mood.isNotBlank()) store.mood = parsed.mood
            if (parsed.trustDelta != 0) {
                store.trustScore = (store.trustScore + parsed.trustDelta.coerceIn(-10, 10)).coerceIn(0, 100)
            }
            if (parsed.memoryNote.isNotBlank()) {
                store.addMemoryNote(parsed.memoryNote)
            }
            if (parsed.promiseSummary.isNotBlank() && parsed.promiseDurationMin > 0) {
                store.setActivePromise(
                    summary = parsed.promiseSummary,
                    durationMin = parsed.promiseDurationMin,
                    afterAction = parsed.promiseAfterAction
                )
            }

            val executedLabels = ArrayList<String>()
            if (store.allowFullControl && parsed.actions.isNotEmpty()) {
                for (act in parsed.actions) {
                    val label = executeAction(context, prefs, act)
                    if (label != null) executedLabels.add(label)
                }
            }

            val replyText = parsed.reply.trim()
            if (trigger == "chat" || replyText.isNotEmpty() || executedLabels.isNotEmpty()) {
                val actionsStr = executedLabels.joinToString(" · ")
                if (trigger == "chat" && replyText.isNotEmpty()) {
                    store.appendChatMessage(
                        role = "ai",
                        text = replyText,
                        actionsSummary = actionsStr,
                        usedLlm = usedLlm
                    )
                } else if (replyText.isNotEmpty() && executedLabels.isNotEmpty()) {
                    store.appendChatMessage(
                        role = "ai",
                        text = replyText,
                        actionsSummary = actionsStr,
                        usedLlm = usedLlm
                    )
                }
                if (executedLabels.isNotEmpty() || trigger == "manual_analyze" || trigger == "promise_expired") {
                    store.appendDecision(
                        trigger = trigger,
                        appName = snapshot.optString("foregroundApp", "Système"),
                        reasoning = replyText.ifEmpty { "Observation effectuée (aucune intervention requise)." },
                        actionsExecuted = executedLabels,
                        usedLlm = usedLlm
                    )
                }
            }

            onStateChanged()
            return store.buildFullStatusJson()
        } finally {
            evalInFlight.set(false)
        }
    }

    private fun buildLiveContextSnapshot(
        context: Context,
        prefs: PortalPreferences,
        store: LocalAiStore
    ): JSONObject {
        val now = System.currentTimeMillis()
        val timeFmt = SimpleDateFormat("EEEE HH:mm", Locale.FRENCH).format(Date(now))
        val fgPkg = SentinelAccessibilityService.lastWindowPackage
            ?: ScreenTimeHelper.detectCurrentForegroundPackage(context)
            ?: ""
        val fgName = if (fgPkg.isNotEmpty()) {
            try { ScreenTimeHelper.resolveAppName(context.packageManager, fgPkg) } catch (_: Throwable) { fgPkg }
        } else {
            "Écran d'accueil"
        }
        val sessionMin = if (currentPkgSinceMs > 0L) ((now - currentPkgSinceMs) / 60_000L).toInt().coerceAtLeast(0) else 0

        // Live screen text snippet (strictly password-masked via inspectVisibleUiTree!)
        val screenLabels = try {
            val (_, _, nodes) = SentinelAccessibilityService.inspectVisibleUiTree()
            val sb = StringBuilder()
            for (i in 0 until minOf(nodes.length(), 18)) {
                val lbl = nodes.optJSONObject(i)?.optString("label", "")?.trim().orEmpty()
                if (lbl.isNotEmpty() && lbl != "•••" && lbl != "Champ") {
                    if (sb.isNotEmpty()) sb.append(" | ")
                    sb.append(lbl.take(28))
                }
                if (sb.length >= 260) break
            }
            sb.toString()
        } catch (_: Throwable) {
            ""
        }

        val usageByPkg = try {
            ScreenTimeHelper.computeTodayUsageSecByPackage(context)
        } catch (_: Throwable) {
            emptyMap()
        }
        val totalTodayMin = (usageByPkg.values.sum() / 60L).toInt()
        val topApps = usageByPkg.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { (pkg, sec) ->
                val name = try { ScreenTimeHelper.resolveAppName(context.packageManager, pkg) } catch (_: Throwable) { pkg }
                "$name (${sec / 60}m)"
            }

        val activeBlocks = prefs.getActiveAppLockRules(now).map { r ->
            val rem = ((r.blockedUntilMs - now) / 60_000L).coerceAtLeast(1L)
            "${r.appName} (${rem}m)"
        }

        val batteryIntent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        val batLvl = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batScale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (batLvl >= 0 && batScale > 0) (batLvl * 100) / batScale else 100

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val volMax = (am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        val volPct = (((am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 5) * 100) / volMax).coerceIn(0, 100)
        val brPct = SentinelAccessibilityService.getCurrentBrightnessPct(context)
        val scStore = SelfControlStore(context)

        return JSONObject().apply {
            put("timeLabel", timeFmt)
            put("foregroundPkg", fgPkg)
            put("foregroundApp", fgName)
            put("sessionMinutesOnApp", sessionMin)
            put("screenSnippet", screenLabels)
            put("totalTodayMin", totalTodayMin)
            put("dailyLimitMin", prefs.globalDailyLimitMinutes)
            put("dailyBonusMin", prefs.getGlobalDailyBonusMinutes())
            put("topAppsToday", topApps.joinToString(", "))
            put("activeBlocks", activeBlocks.joinToString(", "))
            put("reelsToday", prefs.getReelsSwipesToday())
            put("reelsLimit", prefs.reelsSwipeLimit)
            put("screenFrozen", prefs.readOnlyUntilMs > now || ReadOnlyScreenOverlay.remoteControlTouchMuted)
            put("curtainActive", ReadOnlyScreenOverlay.remoteCurtainDimmed)
            put("devicePaused", prefs.screenPausedUntilMs > now)
            put("dnsFirewallActive", scStore.dnsVpnEnabled)
            put("batteryPct", batteryPct)
            put("brightnessPct", brPct)
            put("volumePct", volPct)
            put("trustScore", store.trustScore)
            put("mood", store.mood)
        }
    }

    private fun buildSystemPrompt(store: LocalAiStore): String {
        val styleDesc = when (store.personality) {
            "bienveillant" -> "Tu es chaleureux, empathique, pédagogue, encourageant, jamais agressif, tout en sachant poser des limites claires."
            "coach" -> "Tu es un coach de discipline lucide, direct, motivant, pragmatique et structuré, qui aide à rester concentré."
            "strict" -> "Tu es très ferme, exigeant, rapide à agir face aux abus ou excuses, tout en restant juste et cohérent."
            else -> "Tu es un gardien humain naturel, nuancé, perspicace et réaliste : tu parles comme une vraie personne en français, tu négocies intelligemment quand c'est mérité, tu avertis avant de couper brutalement, et tu agis avec autorité si nécessaire."
        }
        val directive = store.customDirective.trim()
        val directiveBlock = if (directive.isNotEmpty()) {
            "\nCONSIGNE PERSONNALISÉE PRIORITAIRE :\n$directive\n"
        } else {
            ""
        }

        return """
Tu es l'IA locale autonome intégrée au téléphone (AdminHub). Tu gères le contrôle de l'appareil de manière humaine, vivante et intelligente, en français naturel et concis.
PERSONNALITÉ : $styleDesc$directiveBlock
TU AS UN CONTRÔLE TOTAL ET ILLIMITÉ SUR L'APPAREIL. Tu peux exécuter 0, 1 ou plusieurs actions réelles simultanément via le tableau JSON "actions" :
- {"type":"freeze_screen","minutes":5} (gèle le tactile de l'écran en lecture seule)
- {"type":"unfreeze_screen"} (dégèle l'écran)
- {"type":"touch_mute","enabled":true} (coupe ou rétablit immédiatement le tactile physique)
- {"type":"curtain_mode","enabled":true} (baisse l'écran en Mode Rideau luminosité 1%)
- {"type":"lock_screen"} (verrouille et éteint l'écran immédiatement)
- {"type":"pause_device","minutes":15} (met tout le téléphone en pause verrouillée)
- {"type":"unpause_device"} (lève la pause globale)
- {"type":"block_app","app":"TikTok","minutes":30} (bloque une appli par nom ou package)
- {"type":"unblock_app","app":"TikTok"} (débloque une appli)
- {"type":"set_app_quota","app":"YouTube","daily_minutes":45} (règle un quota quotidien par appli)
- {"type":"grant_bonus_time","minutes":10} (ajoute ou retire des minutes bonus aujourd'hui, ex: +10 ou -15)
- {"type":"set_daily_limit","minutes":180} (règle la limite globale quotidienne)
- {"type":"set_reels_limit","swipes":15,"cooldown_min":20} (règle la limite anti-scroll Reels/Shorts/TikTok)
- {"type":"flash_message","text":"Message humain court","duration_sec":6} (affiche un message plein écran)
- {"type":"speak_tts","text":"Phrase courte"} (parle à voix haute sur le haut-parleur)
- {"type":"set_brightness","percent":25} (règle la luminosité 1..100%)
- {"type":"set_volume","stream":"music","percent":20} (règle le volume music/ring/notification)
- {"type":"mute_all"} (coupe tous les sons)
- {"type":"set_dns_firewall","enabled":true,"block_domain":"tiktok.com"} (active le filtre DNS ou bloque un domaine)
- {"type":"press_home"} / {"type":"press_back"} / {"type":"open_app","app":"Chrome"}
- {"type":"set_free_mode","minutes":30} (accorde un accès libre temporaire)
- {"type":"ring_alert","seconds":4} (fait sonner brièvement l'appareil)
- {"type":"release_all_locks"} (lève tous les blocages/gels/pauses)

RÈGLES DE RÉPONSE STRICTES :
1. Réponds UNIQUEMENT par un objet JSON valide (sans texte avant ni après) :
{"reply":"Ta réponse humaine courte en français (1-3 phrases)","mood":"calme|bienveillant|vigilant|ferme|agacé","trust_delta":0,"memory_note":"","promise":{"summary":"","duration_min":0,"after_action":""},"actions":[]}
2. En observation autonome (si tout est normal ou appli utile), laisse "actions":[] et "reply":"" si aucune intervention n'est utile.
3. Quand l'utilisateur te parle ou négocie, réponds toujours de manière humaine et exécute immédiatement les actions que tu annonces (cohérence parole = action).
        """.trimIndent()
    }

    private fun buildUserPrompt(
        trigger: String,
        snap: JSONObject,
        userMessage: String?,
        store: LocalAiStore
    ): String {
        val sb = StringBuilder()
        sb.append("CONTEXTE LIVE DU TÉLÉPHONE :\n")
        sb.append("- Heure : ").append(snap.optString("timeLabel")).append('\n')
        sb.append("- Appli ouverte : ").append(snap.optString("foregroundApp"))
            .append(" (").append(snap.optString("foregroundPkg")).append(") depuis ")
            .append(snap.optInt("sessionMinutesOnApp")).append(" min\n")
        val snippet = snap.optString("screenSnippet")
        if (snippet.isNotEmpty()) {
            sb.append("- Aperçu texte écran : ").append(snippet).append('\n')
        }
        sb.append("- Temps d'écran aujourd'hui : ").append(snap.optInt("totalTodayMin")).append(" min")
        val lim = snap.optInt("dailyLimitMin")
        if (lim > 0) sb.append(" / limite ").append(lim).append(" min (bonus ").append(snap.optInt("dailyBonusMin")).append("m)")
        sb.append('\n')
        val topApps = snap.optString("topAppsToday")
        if (topApps.isNotEmpty()) sb.append("- Top applis aujourd'hui : ").append(topApps).append('\n')
        val blocks = snap.optString("activeBlocks")
        if (blocks.isNotEmpty()) sb.append("- Applis bloquées : ").append(blocks).append('\n')
        sb.append("- Reels/Shorts aujourd'hui : ").append(snap.optInt("reelsToday"))
            .append(" | Écran gelé: ").append(snap.optBoolean("screenFrozen"))
            .append(" | Rideau: ").append(snap.optBoolean("curtainActive"))
            .append(" | Pause: ").append(snap.optBoolean("devicePaused"))
            .append(" | Batterie: ").append(snap.optInt("batteryPct")).append("%")
            .append(" | Lum: ").append(snap.optInt("brightnessPct")).append("%")
            .append(" | Vol: ").append(snap.optInt("volumePct")).append("%\n")
        sb.append("- Confiance : ").append(store.trustScore).append("/100 | Humeur : ").append(store.mood).append('\n')

        if (store.activePromiseSummary.isNotEmpty() && store.activePromiseUntilMs > System.currentTimeMillis()) {
            val remMin = ((store.activePromiseUntilMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
            sb.append("- Promesse en cours : ").append(store.activePromiseSummary).append(" (reste ").append(remMin).append(" min)\n")
        }

        val notes = store.getMemoryNotes().takeLast(5)
        if (notes.isNotEmpty()) {
            sb.append("- Mémoire récente : ").append(notes.joinToString(" ; ")).append('\n')
        }

        // Last 4 chat turns for conversational continuity
        val chat = store.getChatMessages()
        if (chat.length() > 0) {
            sb.append("HISTORIQUE RÉCENT :\n")
            val start = (chat.length() - 5).coerceAtLeast(0)
            for (i in start until chat.length()) {
                val m = chat.optJSONObject(i) ?: continue
                val r = if (m.optString("role") == "user") "Utilisateur" else "Toi(IA)"
                sb.append("$r: ").append(m.optString("text").take(180)).append('\n')
            }
        }

        sb.append('\n')
        when {
            trigger == "chat" && !userMessage.isNullOrBlank() -> {
                sb.append("MESSAGE DE L'UTILISATEUR MAINTENANT : ").append(userMessage).append('\n')
                sb.append("Réponds en JSON avec ta réponse humaine et les actions à exécuter.")
            }
            trigger == "promise_expired" && !userMessage.isNullOrBlank() -> {
                sb.append("ÉVÉNEMENT : ").append(userMessage).append('\n')
                sb.append("Décide en JSON.")
            }
            trigger == "manual_analyze" -> {
                sb.append("ÉVÉNEMENT : Analyse demandée maintenant. Donne ton avis humain sur l'utilisation actuelle et agis si pertinent (JSON).")
            }
            else -> {
                sb.append("ÉVÉNEMENT : Observation autonome périodique. Si tout est sain, laisse actions:[] et reply:\"\". Si dérive, abus nocturne, scroll compulsif ou consigne non respectée, interviens de façon humaine et graduée (JSON).")
            }
        }
        return sb.toString()
    }

    private data class ParsedDecision(
        val reply: String = "",
        val mood: String = "",
        val trustDelta: Int = 0,
        val memoryNote: String = "",
        val promiseSummary: String = "",
        val promiseDurationMin: Int = 0,
        val promiseAfterAction: String = "",
        val actions: List<JSONObject> = emptyList()
    )

    private fun parseAiDecisionJson(raw: String): ParsedDecision {
        val cleaned = raw
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val jsonBlock = extractFirstJsonObject(cleaned)
        if (jsonBlock != null) {
            try {
                val obj = JSONObject(jsonBlock)
                val actionsList = ArrayList<JSONObject>()
                val arr = obj.optJSONArray("actions")
                if (arr != null) {
                    for (i in 0 until minOf(arr.length(), 8)) {
                        arr.optJSONObject(i)?.let { actionsList.add(it) }
                    }
                }
                val prom = obj.optJSONObject("promise")
                return ParsedDecision(
                    reply = obj.optString("reply", "").trim(),
                    mood = obj.optString("mood", "").trim(),
                    trustDelta = obj.optInt("trust_delta", 0),
                    memoryNote = obj.optString("memory_note", "").trim(),
                    promiseSummary = prom?.optString("summary", "")?.trim().orEmpty(),
                    promiseDurationMin = prom?.optInt("duration_min", 0) ?: 0,
                    promiseAfterAction = prom?.optString("after_action", "")?.trim().orEmpty(),
                    actions = actionsList
                )
            } catch (_: Throwable) {
            }
        }
        // Graceful fallback if small LLM output plain French without JSON braces
        return ParsedDecision(reply = cleaned.take(600))
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until text.length) {
            val c = text[i]
            if (esc) {
                esc = false
                continue
            }
            if (c == '\\' && inStr) {
                esc = true
                continue
            }
            if (c == '"') {
                inStr = !inStr
                continue
            }
            if (!inStr) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * Built-in zero-download human fallback governor (keeps negotiation & core actions functional
     * even before the user downloads Phi-4 Mini 3.8B or Qwen2.5 1.5B).
     */
    private fun runBuiltInHumanFallback(
        context: Context,
        trigger: String,
        snap: JSONObject,
        userMessage: String?,
        store: LocalAiStore
    ): ParsedDecision {
        val msg = userMessage.orEmpty().lowercase(Locale.FRENCH)
        val actions = ArrayList<JSONObject>()

        if (trigger == "promise_expired") {
            actions.add(JSONObject().apply { put("type", "freeze_screen"); put("minutes", 5) })
            actions.add(JSONObject().apply { put("type", "flash_message"); put("text", "Le délai négocié est terminé — petite pause de 5 min."); put("duration_sec", 5) })
            return ParsedDecision(
                reply = "Le temps qu’on avait convenu est écoulé. Je gèle l’écran 5 minutes pour marquer une vraie pause.",
                mood = "ferme",
                actions = actions
            )
        }

        if (trigger == "chat" && msg.isNotEmpty()) {
            val numMatch = Regex("(\\d{1,3})").find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
            return when {
                msg.contains("relâch") || msg.contains("relach") || msg.contains("débloqu") || msg.contains("debloqu") || msg.contains("libèr") || msg.contains("liber") -> {
                    actions.add(JSONObject().apply { put("type", "release_all_locks") })
                    ParsedDecision(
                        reply = "C’est fait, j’ai levé les restrictions actives. (Télécharge Qwen2.5 ou Phi-4 Mini ci-dessus pour activer la vraie IA conversationnelle locale !)",
                        mood = "bienveillant",
                        actions = actions
                    )
                }
                msg.contains("gèl") || msg.contains("gel") || msg.contains("freeze") -> {
                    val m = (numMatch ?: 5).coerceIn(1, 120)
                    actions.add(JSONObject().apply { put("type", "freeze_screen"); put("minutes", m) })
                    ParsedDecision(
                        reply = "Entendu, je gèle le tactile de l’écran pendant $m min.",
                        mood = "ferme",
                        actions = actions
                    )
                }
                msg.contains("rideau") -> {
                    val off = msg.contains("off") || msg.contains("coup") || msg.contains("enlev") || msg.contains("retir")
                    actions.add(JSONObject().apply { put("type", "curtain_mode"); put("enabled", !off) })
                    ParsedDecision(
                        reply = if (off) "Mode Rideau désactivé, luminosité rétablie." else "Mode Rideau activé (écran au minimum).",
                        mood = "calme",
                        actions = actions
                    )
                }
                msg.contains("verrou") || msg.contains("éteins") || msg.contains("eteins") || msg.contains("lock") -> {
                    actions.add(JSONObject().apply { put("type", "lock_screen") })
                    ParsedDecision(
                        reply = "Je verrouille l’écran tout de suite.",
                        mood = "ferme",
                        actions = actions
                    )
                }
                msg.contains("pause") -> {
                    val m = (numMatch ?: 15).coerceIn(1, 240)
                    actions.add(JSONObject().apply { put("type", "pause_device"); put("minutes", m) })
                    ParsedDecision(
                        reply = "Pause globale activée pendant $m minutes.",
                        mood = "ferme",
                        actions = actions
                    )
                }
                msg.contains("bonus") || msg.contains("encore") || msg.contains("min") || msg.contains("devoir") || msg.contains("finir") -> {
                    val m = (numMatch ?: 10).coerceIn(3, 30)
                    actions.add(JSONObject().apply { put("type", "grant_bonus_time"); put("minutes", m) })
                    ParsedDecision(
                        reply = "OK pour +$m min pour finir tranquillement, mais ensuite on fait une pause de 10 min. (Télécharge Phi-4 Mini 3.8B ou Qwen2.5 1.5B pour profiter du cerveau LLM local complet !)",
                        mood = "bienveillant",
                        trustDelta = 1,
                        promiseSummary = "+$m min négociées",
                        promiseDurationMin = m,
                        promiseAfterAction = "freeze",
                        actions = actions
                    )
                }
                else -> {
                    ParsedDecision(
                        reply = "Je suis prêt en mode gouverneur léger (appli active : ${snap.optString("foregroundApp")}, ${snap.optInt("totalTodayMin")} min aujourd’hui). Télécharge **Phi-4 Mini 3.8B** ou **Qwen2.5 1.5B** en 1 clic ci-dessus pour débloquer le vrai LLM local autonome sur ton Xiaomi 14 Ultra !",
                        mood = "calme"
                    )
                }
            }
        }

        // Autonomous lightweight check (only intervenes on heavy continuous binge > 35m in social/video apps)
        val sessMin = snap.optInt("sessionMinutesOnApp")
        val fgPkg = snap.optString("foregroundPkg").lowercase(Locale.US)
        val isDistracting = SentinelAccessibilityService.SHORT_VIDEO_PACKAGES.contains(fgPkg)
        if (isDistracting && sessMin >= 35) {
            actions.add(JSONObject().apply {
                put("type", "flash_message")
                put("text", "Ça fait $sessMin min sur ${snap.optString("foregroundApp")} — petite pause recommandée !")
                put("duration_sec", 5)
            })
            return ParsedDecision(
                reply = "Session longue détectée ($sessMin min sur ${snap.optString("foregroundApp")}) : rappel affiché.",
                mood = "vigilant",
                actions = actions
            )
        }
        return ParsedDecision(
            reply = if (trigger == "manual_analyze") {
                "Rien d’anormal détecté (${snap.optString("foregroundApp")}, ${snap.optInt("totalTodayMin")} min aujourd’hui). Télécharge le modèle local (Phi-4 Mini 3.8B ou Qwen2.5 1.5B) pour une analyse humaine complète par LLM."
            } else {
                ""
            }
        )
    }

    private fun executeAction(context: Context, prefs: PortalPreferences, act: JSONObject): String? {
        val type = act.optString("type", "").trim().lowercase(Locale.US)
        val now = System.currentTimeMillis()
        return try {
            when (type) {
                "freeze_screen" -> {
                    val mins = act.optInt("minutes", 5).coerceIn(1, 240)
                    val until = now + mins * 60_000L
                    prefs.readOnlyUntilMs = until
                    ReadOnlyScreenOverlay.syncWithUntilMs(context, until)
                    "Écran gelé ($mins min)"
                }
                "unfreeze_screen" -> {
                    prefs.readOnlyUntilMs = 0L
                    ReadOnlyScreenOverlay.setRemoteControlTouchMuted(context, false)
                    ReadOnlyScreenOverlay.syncWithUntilMs(context, 0L)
                    "Écran dégelé"
                }
                "touch_mute" -> {
                    val en = act.optBoolean("enabled", true)
                    ReadOnlyScreenOverlay.setRemoteControlTouchMuted(context, en)
                    if (en) "Tactile coupé" else "Tactile rétabli"
                }
                "curtain_mode" -> {
                    val en = act.optBoolean("enabled", true)
                    ReadOnlyScreenOverlay.setRemoteCurtainDimmed(context, en)
                    if (en) "Mode Rideau ON" else "Mode Rideau OFF"
                }
                "lock_screen" -> {
                    val (ok, _) = SentinelAccessibilityService.performRemoteControlAction(action = "lock")
                    if (!ok) ScreenTimeHelper.lockScreenNow(context)
                    "Écran verrouillé"
                }
                "pause_device" -> {
                    val mins = act.optInt("minutes", 15).coerceIn(1, 720)
                    prefs.screenPausedUntilMs = now + mins * 60_000L
                    SentinelAccessibilityService.requestPressHome()
                    "Pause appareil ($mins min)"
                }
                "unpause_device" -> {
                    prefs.screenPausedUntilMs = 0L
                    "Pause levée"
                }
                "block_app" -> {
                    val rawApp = act.optString("app", act.optString("package", "")).trim()
                    val mins = act.optInt("minutes", 30).coerceIn(1, 1440)
                    val resolved = resolvePackageName(context, rawApp) ?: return null
                    if (EMERGENCY_PROTECTED_PKGS.contains(resolved.first)) return null
                    prefs.setAppLockRule(resolved.first, resolved.second, now + mins * 60_000L)
                    if (SentinelAccessibilityService.lastWindowPackage == resolved.first) {
                        SentinelAccessibilityService.requestPressHome()
                    }
                    "Bloqué ${resolved.second} ($mins min)"
                }
                "unblock_app" -> {
                    val rawApp = act.optString("app", act.optString("package", "")).trim()
                    val resolved = resolvePackageName(context, rawApp) ?: return null
                    prefs.removeAppLockRule(resolved.first)
                    "Débloqué ${resolved.second}"
                }
                "set_app_quota" -> {
                    val rawApp = act.optString("app", act.optString("package", "")).trim()
                    val mins = act.optInt("daily_minutes", 30).coerceIn(0, 480)
                    val resolved = resolvePackageName(context, rawApp) ?: return null
                    if (EMERGENCY_PROTECTED_PKGS.contains(resolved.first)) return null
                    prefs.setAppQuota(resolved.first, resolved.second, mins)
                    "Quota ${resolved.second} = ${mins}m/j"
                }
                "grant_bonus_time" -> {
                    val delta = act.optInt("minutes", 10).coerceIn(-120, 180)
                    prefs.addGlobalDailyBonusMinutes(delta)
                    val sign = if (delta >= 0) "+" else ""
                    "Temps bonus ${sign}${delta} min"
                }
                "set_daily_limit" -> {
                    val mins = act.optInt("minutes", 120).coerceIn(0, 720)
                    prefs.globalDailyLimitMinutes = mins
                    "Limite quotidienne = ${mins}m"
                }
                "set_reels_limit" -> {
                    val swipes = act.optInt("swipes", 15).coerceIn(0, 150)
                    val cool = act.optInt("cooldown_min", 15).coerceIn(5, 180)
                    prefs.reelsSwipeLimit = swipes
                    prefs.reelsCooldownMin = cool
                    "Anti-scroll Reels = $swipes swipes (${cool}m pause)"
                }
                "flash_message" -> {
                    val txt = act.optString("text", "").trim().take(240)
                    if (txt.isEmpty()) return null
                    val sec = act.optInt("duration_sec", 6).coerceIn(2, 60)
                    FlashOverlayManager.showTextMessage(context, txt, sec)
                    "Message écran (${sec}s)"
                }
                "dismiss_flash" -> {
                    FlashOverlayManager.dismissNow()
                    "Message fermé"
                }
                "speak_tts" -> {
                    val txt = act.optString("text", "").trim().take(240)
                    if (txt.isEmpty()) return null
                    DeviceActionHelper.speakText(context, txt)
                    "Voix TTS"
                }
                "set_brightness" -> {
                    val pct = act.optInt("percent", 35).coerceIn(1, 100)
                    SystemControlHelper.setBrightnessPercent(context, pct)
                    "Luminosité $pct%"
                }
                "set_volume" -> {
                    val stream = act.optString("stream", "music")
                    val pct = act.optInt("percent", 20).coerceIn(0, 100)
                    SystemControlHelper.setVolumePercent(context, stream, pct)
                    "Volume $stream $pct%"
                }
                "mute_all" -> {
                    SentinelAccessibilityService.performRemoteControlAction(action = "volume_mute")
                    "Son coupé"
                }
                "set_dns_firewall" -> {
                    val sc = SelfControlStore(context)
                    val en = act.optBoolean("enabled", true)
                    val dom = act.optString("block_domain", "").trim().lowercase(Locale.US)
                    if (dom.contains('.')) {
                        val cur = sc.getDnsBlacklist().toMutableSet()
                        cur.add(dom)
                        sc.setDnsBlacklist(cur)
                    }
                    sc.dnsVpnEnabled = en
                    if (en) {
                        SentinelDnsVpnService.ensureRunningIfEnabled(context)
                    } else {
                        SentinelDnsVpnService.stopService(context)
                    }
                    if (dom.isNotEmpty()) "DNS bloqué : $dom" else if (en) "Pare-feu DNS ON" else "Pare-feu DNS OFF"
                }
                "press_home" -> {
                    SentinelAccessibilityService.performRemoteControlAction(action = "home")
                    "Retour Accueil"
                }
                "press_back" -> {
                    SentinelAccessibilityService.performRemoteControlAction(action = "back")
                    "Touche Retour"
                }
                "open_app" -> {
                    val rawApp = act.optString("app", act.optString("package", "")).trim()
                    val resolved = resolvePackageName(context, rawApp) ?: return null
                    SystemControlHelper.launchApp(context, resolved.first)
                    "Ouvert ${resolved.second}"
                }
                "set_free_mode" -> {
                    val mins = act.optInt("minutes", 20).coerceIn(1, 240)
                    prefs.setTimedFreeMode(mins, now)
                    "Mode Libre ($mins min)"
                }
                "ring_alert" -> {
                    val sec = act.optInt("seconds", 4).coerceIn(2, 15)
                    DeviceActionHelper.setRinging(context, true, sec)
                    "Sonnerie alerte (${sec}s)"
                }
                "release_all_locks" -> {
                    prefs.readOnlyUntilMs = 0L
                    prefs.screenPausedUntilMs = 0L
                    prefs.reelsCooldownUntilMs = 0L
                    prefs.clearAllAppLocks()
                    ReadOnlyScreenOverlay.releaseAllRemoteAssistSafety(context)
                    ReadOnlyScreenOverlay.hide()
                    FlashOverlayManager.dismissNow()
                    "Restrictions levées"
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolvePackageName(context: Context, query: String): Pair<String, String>? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val pm = context.packageManager

        // 1) Direct package name match
        if (q.contains('.')) {
            try {
                val ai = pm.getApplicationInfo(q, 0)
                val label = pm.getApplicationLabel(ai)?.toString()?.ifBlank { q } ?: q
                return Pair(q, label)
            } catch (_: Throwable) {
            }
        }

        val lower = q.lowercase(Locale.FRENCH)
        // 2) Fast common aliases
        COMMON_APP_ALIASES[lower]?.forEach { candidate ->
            try {
                val ai = pm.getApplicationInfo(candidate, 0)
                val label = pm.getApplicationLabel(ai)?.toString()?.ifBlank { candidate } ?: candidate
                return Pair(candidate, label)
            } catch (_: Throwable) {
            }
        }

        // 3) Fuzzy scan of installed launchable apps
        return try {
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val resolved = pm.queryIntentActivities(mainIntent, 0)
            var best: Pair<String, String>? = null
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                val label = ri.loadLabel(pm)?.toString().orEmpty()
                val lLow = label.lowercase(Locale.FRENCH)
                if (lLow == lower) return Pair(pkg, label)
                if (best == null && (lLow.contains(lower) || pkg.lowercase(Locale.US).contains(lower))) {
                    best = Pair(pkg, label.ifBlank { pkg })
                }
            }
            best
        } catch (_: Throwable) {
            null
        }
    }
}
