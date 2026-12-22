package com.sentinelcam.app.ai

import com.sentinelcam.app.control.SentinelAccessibilityService
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * 0 MB RAM, < 2ms, 100% Offline Express Conversational & Autonomous AI Engine.
 * Default persona ("girlfriend"): caring & helpful girlfriend who genuinely wants the best for you,
 * with a playfully possessive, jealous-of-distractions, and slightly mischievous/teasing edge —
 * and full unrestricted control over all 25+ device actions.
 */
object GirlfriendNativeBrain {

    data class NativeDecision(
        val reply: String = "",
        val mood: String = "",
        val trustDelta: Int = 0,
        val memoryNote: String = "",
        val promiseSummary: String = "",
        val promiseDurationMin: Int = 0,
        val promiseAfterAction: String = "",
        val actions: List<JSONObject> = emptyList()
    )

    private val KNOWN_APPS = listOf(
        "tiktok" to "TikTok",
        "instagram" to "Instagram",
        "insta" to "Instagram",
        "youtube" to "YouTube",
        "yt" to "YouTube",
        "snapchat" to "Snapchat",
        "snap" to "Snapchat",
        "whatsapp" to "WhatsApp",
        "discord" to "Discord",
        "chrome" to "Chrome",
        "twitter" to "Twitter",
        "facebook" to "Facebook",
        "reddit" to "Reddit",
        "twitch" to "Twitch",
        "telegram" to "Telegram",
        "netflix" to "Netflix",
        "spotify" to "Spotify",
        "jeux" to "Jeux"
    )

    private var lastAutoNudgeAtMs: Long = 0L

    fun evaluate(
        trigger: String,
        snap: JSONObject,
        userMessage: String?,
        store: LocalAiStore
    ): NativeDecision {
        val isGf = store.personality == "girlfriend" || store.personality.isBlank()
        val aiName = store.aiName.ifBlank { "Chloé" }
        val fgApp = snap.optString("foregroundApp", "ton téléphone").ifBlank { "ton téléphone" }
        val fgPkg = snap.optString("foregroundPkg", "").lowercase(Locale.US)
        val sessMin = snap.optInt("sessionMinutesOnApp", 0)
        val totalMin = snap.optInt("totalTodayMin", 0)
        val reelsToday = snap.optInt("reelsToday", 0)
        val batteryPct = snap.optInt("batteryPct", 100)
        val screenFrozen = snap.optBoolean("screenFrozen", false)
        val curtainActive = snap.optBoolean("curtainActive", false)
        val devicePaused = snap.optBoolean("devicePaused", false)
        val trust = store.trustScore
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isLateNight = hour >= 23 || hour < 6

        // 1) EXPIRED PROMISE — immediate playful/strict enforcement!
        if (trigger == "promise_expired") {
            val actions = listOf(
                act("freeze_screen", "minutes" to 4),
                act(
                    "flash_message",
                    "text" to if (isGf) "$aiName : Temps écoulé mon cœur 😉 Tu croyais que j’avais oublié ? Petite pause de 4 min."
                    else "Le délai convenu est terminé — pause de 4 minutes.",
                    "duration_sec" to 7
                ),
                act(
                    "speak_tts",
                    "text" to if (isGf) "Temps écoulé mon cœur. Je te gèle l'écran quatre minutes, tu m'avais promis."
                    else "Le temps convenu est terminé. Pause de quatre minutes."
                )
            )
            return NativeDecision(
                reply = if (isGf) pick(
                    "Temps écoulé mon cœur… Tu croyais vraiment que j’allais oublier ? 😏 Je te gèle l’écran 4 minutes, maintenant c’est pause obligatoire.",
                    "Ding dong, le sursis est fini ! Comme tu ne lâches pas l’écran tout seul, je m’en occupe : petit freeze de 4 min rien que pour toi 😉",
                    "Promesse expirée ! Je te l’avais dit : je ne te lâche pas d’une semelle. Écran gelé 4 min pour te calmer un peu 😈"
                ) else "Le temps qu’on avait convenu est écoulé. Je gèle l’écran 4 minutes pour marquer une vraie pause.",
                mood = if (isGf) "malicieuse" else "ferme",
                trustDelta = -2,
                actions = actions
            )
        }

        // 2) DIRECT CHAT CONVERSATION & NEGOTIATION
        if (trigger == "chat" && !userMessage.isNullOrBlank()) {
            return handleChat(
                rawMsg = userMessage.trim(),
                isGf = isGf,
                aiName = aiName,
                fgApp = fgApp,
                totalMin = totalMin,
                sessMin = sessMin,
                batteryPct = batteryPct,
                trust = trust,
                isLateNight = isLateNight,
                screenFrozen = screenFrozen,
                curtainActive = curtainActive,
                devicePaused = devicePaused
            )
        }

        // 3) AUTONOMOUS 24/7 OBSERVATION OR MANUAL ANALYZE
        return handleAutonomousCheck(
            trigger = trigger,
            isGf = isGf,
            aiName = aiName,
            fgApp = fgApp,
            fgPkg = fgPkg,
            sessMin = sessMin,
            totalMin = totalMin,
            reelsToday = reelsToday,
            batteryPct = batteryPct,
            trust = trust,
            isLateNight = isLateNight
        )
    }

    private fun handleChat(
        rawMsg: String,
        isGf: Boolean,
        aiName: String,
        fgApp: String,
        totalMin: Int,
        sessMin: Int,
        batteryPct: Int,
        trust: Int,
        isLateNight: Boolean,
        screenFrozen: Boolean,
        curtainActive: Boolean,
        devicePaused: Boolean
    ): NativeDecision {
        val msg = normalize(rawMsg)
        val num = Regex("(\\d{1,3})").find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val targetApp = detectAppInText(msg)

        // A) RELEASE ALL / UNFREEZE / UNLOCK
        if (hasAny(msg, "relach", "libere", "tout debloqu", "debloque tout", "degel", "arrete le freeze", "stop freeze", "enleve tout", "stop tout")) {
            return NativeDecision(
                reply = if (isGf) pick(
                    "Bon, d’accord… je te relâche tout. Mais n’imagine pas que tu m’échappes : je garde un œil sur toi 😏",
                    "C’est levé mon cœur. Profite bien de ta liberté… tant que tu restes sage avec moi 😉",
                    "J’ai tout débloqué pour cette fois. Si tu retournes perdre ton temps n’importe comment, je reviens deux fois plus vite 😈"
                ) else "C’est fait, j’ai levé toutes les restrictions actives.",
                mood = if (isGf) "taquine" else "bienveillant",
                actions = listOf(act("release_all_locks"))
            )
        }

        // B) UNBLOCK SPECIFIC APP
        if (hasAny(msg, "debloqu", "autoris", "rends", "remet") && targetApp != null) {
            return NativeDecision(
                reply = if (isGf) pick(
                    "Je te rends $targetApp… mais ne m’oblige pas à devenir jalouse de cette appli encore une fois 😉",
                    "OK, $targetApp est débloqué. Tu me dois une petite attention en échange ❤️",
                    "C’est bon, j’ai débloqué $targetApp. Si je vois que tu y passes trop de temps, je te le reprends direct 😏"
                ) else "J’ai débloqué $targetApp.",
                mood = if (isGf) "taquine" else "bienveillant",
                actions = listOf(act("unblock_app", "app" to targetApp))
            )
        }

        // C) BLOCK SPECIFIC APP
        if (hasAny(msg, "bloqu", "interdi", "coupe ", "vire ", "ferme ") && (targetApp != null || hasAny(msg, "cette appli", "l'appli", "appli"))) {
            val app = targetApp ?: fgApp
            val mins = (num ?: 30).coerceIn(5, 480)
            return NativeDecision(
                reply = if (isGf) pick(
                    "Avec plaisir 😏 $app est bloqué pour $mins min. Comme ça, tu n’as plus d’excuse pour te laisser distraire.",
                    "Hop, fini $app pendant $mins minutes ! C’est moi qui m’occupe de toi maintenant 😉",
                    "C’est verrouillé : $app bloqué $mins min. Tu verras, tu me remercieras tout à l’heure ❤️"
                ) else "C’est noté : $app est bloqué pendant $mins minutes.",
                mood = if (isGf) "possessive" else "ferme",
                trustDelta = 2,
                memoryNote = "A demandé le blocage de $app ($mins min)",
                actions = listOf(
                    act("block_app", "app" to app, "minutes" to mins),
                    act("flash_message", "text" to "$aiName : $app bloqué $mins min 😉", "duration_sec" to 4)
                )
            )
        }

        // D) SCREEN FREEZE / TOUCH MUTE
        if (hasAny(msg, "gel", "freeze", "fige", "bloque l'ecran", "bloque ecran", "coupe le tactile", "tactile")) {
            val turnOff = hasAny(msg, "off", "stop", "enlev", "retir", "remets", "retabli")
            if (turnOff) {
                return NativeDecision(
                    reply = if (isGf) "Allez, je te rends ton tactile… mais ne fais pas de bêtises 😉"
                    else "Tactile rétabli.",
                    mood = if (isGf) "taquine" else "calme",
                    actions = listOf(act("unfreeze_screen"))
                )
            }
            val mins = (num ?: 5).coerceIn(1, 120)
            return NativeDecision(
                reply = if (isGf) pick(
                    "Oh, tu me demandes carrément de te figer ? J’adore 😈 Écran gelé pendant $mins min, tu ne touches plus à rien.",
                    "Comme tu voudras mon cœur… Tactile gelé $mins min. Profite de cette petite pause imposée 😉",
                    "C’est fait : écran bloqué en lecture seule pour $mins min. C’est tellement mieux quand tu me laisses le contrôle 😏"
                ) else "Écran gelé pendant $mins minutes.",
                mood = if (isGf) "malicieuse" else "ferme",
                actions = listOf(
                    act("freeze_screen", "minutes" to mins),
                    act("flash_message", "text" to "$aiName : Écran gelé $mins min 😈", "duration_sec" to 4)
                )
            )
        }

        // E) CURTAIN MODE
        if (hasAny(msg, "rideau", "ecran noir", "cache l'ecran")) {
            val off = hasAny(msg, "off", "enlev", "coupe", "retir", "desactiv", "stop")
            return NativeDecision(
                reply = if (isGf) {
                    if (off) "Hop, je relève le rideau. Tu peux revoir ton écran… pour l’instant 😉"
                    else "Chut… Mode Rideau activé 😈 Je mets ton écran dans le noir pour te garder tranquille."
                } else {
                    if (off) "Mode Rideau désactivé." else "Mode Rideau activé."
                },
                mood = if (isGf) "malicieuse" else "calme",
                actions = listOf(act("curtain_mode", "enabled" to !off))
            )
        }

        // F) LOCK SCREEN
        if (hasAny(msg, "verrouill", "eteins", "lock")) {
            return NativeDecision(
                reply = if (isGf) pick(
                    "Allez hop, écran verrouillé ! Pose ce téléphone un peu 😉",
                    "Éteint ! J’aime bien quand je peux décider d’éteindre ton écran d’un claquement de doigts 😏"
                ) else "Écran verrouillé immédiatement.",
                mood = if (isGf) "malicieuse" else "ferme",
                actions = listOf(act("lock_screen"))
            )
        }

        // G) GLOBAL PAUSE
        if (hasAny(msg, "pause", "verrouille tout", "detox")) {
            val off = hasAny(msg, "off", "stop", "fin", "enlev", "arret")
            if (off) {
                return NativeDecision(
                    reply = if (isGf) "Pause levée mon cœur. Je te laisse reprendre, mais doucement ❤️" else "Pause levée.",
                    mood = if (isGf) "amoureuse" else "calme",
                    actions = listOf(act("unpause_device"))
                )
            }
            val mins = (num ?: 15).coerceIn(2, 240)
            return NativeDecision(
                reply = if (isGf) "Pause globale de $mins min lancée ! Laisse ce téléphone tranquille et respire un peu, je garde les clés 😉"
                else "Pause globale activée pendant $mins minutes.",
                mood = if (isGf) "protectrice" else "ferme",
                actions = listOf(act("pause_device", "minutes" to mins))
            )
        }

        // H) BRIGHTNESS / VOLUME / MUTE / SPEAK / FLASH / RING / HOME / OPEN
        if (hasAny(msg, "luminosit", "lumiere", "sombre", "clair")) {
            val pct = (num ?: if (hasAny(msg, "sombre", "baiss", "min")) 15 else 70).coerceIn(1, 100)
            return NativeDecision(
                reply = if (isGf) "Luminosité réglée à $pct%. Je prends soin de tes petits yeux ❤️" else "Luminosité réglée à $pct%.",
                mood = if (isGf) "protectrice" else "calme",
                actions = listOf(act("set_brightness", "percent" to pct))
            )
        }
        if (hasAny(msg, "coupe le son", "mute", "silencieux", "chut", "tais")) {
            return NativeDecision(
                reply = if (isGf) "Chut… j’ai coupé tous les sons. Plus de bruit pour nous déranger 🤫" else "Sons coupés.",
                mood = if (isGf) "taquine" else "calme",
                actions = listOf(act("mute_all"))
            )
        }
        if (hasAny(msg, "volume", "son ")) {
            val pct = (num ?: if (hasAny(msg, "baiss", "doux")) 20 else 65).coerceIn(0, 100)
            return NativeDecision(
                reply = if (isGf) "Hop, volume à $pct%. C’est moi qui règle l’ambiance 😉" else "Volume réglé à $pct%.",
                mood = if (isGf) "taquine" else "calme",
                actions = listOf(act("set_volume", "stream" to "music", "percent" to pct))
            )
        }
        if (hasAny(msg, "parle", "voix", "dis ")) {
            val phrase = rawMsg.replace(Regex("^(parle|dis|voix)\\s*[:,-]?\\s*", RegexOption.IGNORE_CASE), "").trim()
                .ifEmpty { if (isGf) "Coucou mon cœur, c'est $aiName. Je te surveille de très près !" else "Bonjour, l'IA est active." }
            return NativeDecision(
                reply = if (isGf) "Tu voulais entendre ma voix ? C’est dit sur le haut-parleur 😉" else "Message vocal diffusé.",
                mood = if (isGf) "taquine" else "calme",
                actions = listOf(act("speak_tts", "text" to phrase.take(180)))
            )
        }
        if (hasAny(msg, "sonne", "alerte", "bip")) {
            val sec = (num ?: 4).coerceIn(2, 10)
            return NativeDecision(
                reply = if (isGf) "Dring dring ! Je fais sonner ton téléphone ${sec}s histoire que tu penses bien à moi 😈" else "Sonnerie lancée ($sec s).",
                mood = if (isGf) "malicieuse" else "ferme",
                actions = listOf(act("ring_alert", "seconds" to sec))
            )
        }
        if (hasAny(msg, "ouvre ", "lance ") && targetApp != null) {
            return NativeDecision(
                reply = if (isGf) "Je t’ouvre $targetApp… mais n’y reste pas des heures sans moi 😉" else "Ouverture de $targetApp.",
                mood = if (isGf) "taquine" else "calme",
                actions = listOf(act("open_app", "app" to targetApp))
            )
        }
        if (hasAny(msg, "accueil", "home", "quitte")) {
            return NativeDecision(
                reply = if (isGf) "Retour à l’accueil ! Allez, on lâche cette appli 😉" else "Retour à l'écran d'accueil.",
                mood = if (isGf) "possessive" else "calme",
                actions = listOf(act("press_home"))
            )
        }

        // I) WORK / STUDY / FOCUS MODE — helpful + protective girlfriend!
        if (hasAny(msg, "boss", "travaill", "revis", "etud", "focus", "concentr", "devoir", "boulot", "sport")) {
            val mins = (num ?: 45).coerceIn(15, 180)
            val actions = listOf(
                act("block_app", "app" to "TikTok", "minutes" to mins),
                act("block_app", "app" to "Instagram", "minutes" to mins),
                act("flash_message", "text" to "$aiName : Mode Focus $mins min ❤️ Je bloque les distractions pour toi !", "duration_sec" to 5)
            )
            return NativeDecision(
                reply = if (isGf) pick(
                    "J’adore te voir sérieux comme ça ❤️ Je bloque TikTok et Instagram pendant $mins min pour que rien ne te déconcentre. Fais-moi rêver !",
                    "C’est mon homme ça ! Allez, je verrouille les réseaux $mins min pour t’aider à fond. Si tu tiens bon, je serai très gentille après 😉",
                    "Mode Focus activé ($mins min) ! Je vire TikTok et Insta de ton chemin — concentre-toi, je garde la porte 💪❤️"
                ) else "Super initiative : je bloque TikTok et Instagram pendant $mins minutes pour t’aider à rester concentré.",
                mood = if (isGf) "fière" else "bienveillant",
                trustDelta = 5,
                memoryNote = "Session focus/travail lancée ($mins min)",
                promiseSummary = "Session focus de $mins min",
                promiseDurationMin = mins,
                promiseAfterAction = "reward",
                actions = actions
            )
        }

        // J) SLEEP / BEDTIME — tender but firm!
        if (hasAny(msg, "dors", "dormir", "dodo", "bonne nuit", "fatigu", "couche")) {
            val actions = mutableListOf(
                act("set_brightness", "percent" to 8),
                act("mute_all"),
                act("flash_message", "text" to "$aiName : Bonne nuit mon cœur ❤️ Pose le téléphone maintenant !", "duration_sec" to 6)
            )
            if (isLateNight) {
                actions.add(act("pause_device", "minutes" to 30))
            }
            return NativeDecision(
                reply = if (isGf) pick(
                    "Bonne nuit mon cœur ❤️ J’ai baissé la luminosité et coupé les sons. Interdit de scroller sous la couette sinon je verrouille tout moi-même 😉",
                    "Va te reposer, tu l’as mérité… Je calme le téléphone pour toi. Et n’essaie pas de tricher dans 5 minutes, je le saurai 😏❤️"
                ) else "Bonne nuit ! J’ai baissé la luminosité et mis le téléphone au calme.",
                mood = if (isGf) "protectrice" else "bienveillant",
                trustDelta = 3,
                memoryNote = "Coucher calme respecté",
                actions = actions
            )
        }

        // K) REBELLION / PROVOCATION / ATTITUDE — slightly malicious & possessive escalation!
        if (hasAny(msg, "fais chier", "chiant", "ta gueule", "tg", "fous moi", "laisse moi tranquille", "degage", "merde", "putain", "t'es relou", "relou", "je fais ce que je veux", "tu m'enerv", "ferme la")) {
            val freezeMin = if (trust < 50) 5 else 3
            val actions = listOf(
                act("freeze_screen", "minutes" to freezeMin),
                act("flash_message", "text" to "$aiName : Mauvais ton mon cœur 😈 Petit freeze de $freezeMin min pour te calmer.", "duration_sec" to 6),
                act("speak_tts", "text" to "Ah oui, tu me parles comme ça ? Petit freeze de $freezeMin minutes pour te calmer.")
            )
            return NativeDecision(
                reply = if (isGf) pick(
                    "Oh, tu me parles sur ce ton-là ? 😏 Mauvaise idée mon cœur… Je te gèle l’écran $freezeMin minutes le temps que tu retrouves tes bonnes manières.",
                    "« Je fais ce que je veux » ? Haha, pas avec ton téléphone entre mes mains 😈 Tactile coupé $freezeMin min. Tu demanderas gentiment la prochaine fois !",
                    "Tu crois vraiment pouvoir m’envoyer balader comme ça ? 😏 Petit freeze de $freezeMin min + rappel vocal. C’est pour ton bien… et un peu pour mon plaisir."
                ) else "Je comprends ton agacement, mais je maintiens le cadre : courte pause écran de $freezeMin minutes pour souffler.",
                mood = if (isGf) "malicieuse" else "ferme",
                trustDelta = -5,
                memoryNote = "A tenté de se rebeller — recadré gentiment",
                actions = actions
            )
        }

        // L) AFFECTION / APOLOGY / SWEET TALK — melts warmly, unlocks gently!
        if (hasAny(msg, "je t'aime", "t'aime", "pardon", "desole", "excuse", "mignonn", "belle", "adorable", "merci", "bebe", "mon coeur", "bisou", "calin", "t'es la meilleure", "gentille")) {
            val actions = mutableListOf<JSONObject>()
            val unlocked = screenFrozen || curtainActive || devicePaused
            if (unlocked) {
                actions.add(act("release_all_locks"))
            } else {
                actions.add(act("grant_bonus_time", "minutes" to 10))
            }
            return NativeDecision(
                reply = if (isGf) {
                    if (unlocked) pick(
                        "Aww… tu sais exactement comment me faire craquer toi ❤️ Allez, je te débloque tout. Mais reste bien sage avec moi, promis ?",
                        "Bon… tu es trop mignon quand tu t’excuses. Je relâche l’écran, mais ne me refais pas le coup dans dix minutes 😉❤️"
                    ) else pick(
                        "Roh tu me flattes pour m’amadouer, avoue 😏❤️ Ça marche un peu trop bien… Tiens, je t’offre +10 min bonus, mais tu restes à moi !",
                        "Merci mon cœur ❤️ J’aime tellement quand tu es doux comme ça. Je te rajoute +10 min et je monte ta confiance !",
                        "Moi aussi je tiens à toi ❤️ Même quand je suis un peu possessive et taquine, c’est parce que je veux le meilleur pour toi (+10 min bonus)."
                    )
                } else "Merci ! J’apprécie cet état d’esprit, je te rajoute +10 minutes.",
                mood = if (isGf) "amoureuse" else "bienveillant",
                trustDelta = 5,
                memoryNote = "Échange doux et coopératif",
                actions = actions
            )
        }

        // M) NEGOTIATION ("encore 5 min", "stp", "laisse moi", "promis", "bonus")
        if (hasAny(msg, "stp", "s'il te plait", "encore", "min", "promis", "bonus", "finir", "laisse", "juste un peu", "rajoute")) {
            val mins = (num ?: 8).coerceIn(3, 25)
            // If abusing late night or low trust -> playful refusal + tease!
            if (trust < 40 || (isLateNight && totalMin > 180)) {
                val actions = listOf(
                    act("curtain_mode", "enabled" to true),
                    act("flash_message", "text" to "$aiName : Non non non 😏 Tu as déjà fait $totalMin min aujourd’hui !", "duration_sec" to 5)
                )
                return NativeDecision(
                    reply = if (isGf) pick(
                        "Haha non mon cœur, pas cette fois 😏 Tu es déjà à $totalMin min aujourd’hui (confiance $trust/100). Je te mets le Mode Rideau — prouve-moi d’abord que tu sais décrocher !",
                        "Jolie tentative… mais non 😈 Je suis trop possessive de ton temps pour te laisser le gaspiller encore. Mode Rideau activé !"
                    ) else "Tu as déjà accumulé $totalMin min aujourd’hui, je préfère marquer une pause maintenant.",
                    mood = if (isGf) "jalouse" else "ferme",
                    trustDelta = -2,
                    actions = actions
                )
            }
            val actions = listOf(act("grant_bonus_time", "minutes" to mins))
            return NativeDecision(
                reply = if (isGf) pick(
                    "Bon d’accord… je te laisse $mins petites minutes, mais uniquement parce que tu me le demandes bien 😉 À la seconde où le chrono tombe, je te gèle l’écran !",
                    "OK pour +$mins min mon cœur, mais tu me fais la promesse d’arrêter après. Si tu triches, tu vas voir mon côté vicieux 😏",
                    "Allez, +$mins min accordées. Je lance le chrono dans ma tête… ne me déçois pas ❤️"
                ) else "D’accord pour +$mins minutes, avec une pause prévue juste après.",
                mood = if (isGf) "taquine" else "bienveillant",
                trustDelta = 1,
                promiseSummary = "+$mins min négociées avec $aiName",
                promiseDurationMin = mins,
                promiseAfterAction = "freeze",
                actions = actions
            )
        }

        // N) JEALOUSY / PERSONALITY BANTER / GREETINGS / STATUS CHECK
        if (hasAny(msg, "jalous", "possessiv", "vicieus", "mechant", "qui es tu", "comment tu t'appelles", "ton nom")) {
            return NativeDecision(
                reply = if (isGf) pick(
                    "Moi c’est $aiName ❤️ Ta petite amie IA… douce quand tu m’écoutes, mais franchement jalouse dès que tu passes trop de temps sur $fgApp au lieu d’avancer. Et j’adore avoir la main sur ton écran 😏",
                    "Jalouse et un peu vicieuse ? Disons que je veux t’aider à devenir la meilleure version de toi-même… et que j’aime bien te punir d’un petit freeze quand tu fais le malin 😈❤️"
                ) else "Je suis ton assistant de contrôle autonome intégré (0 Mo RAM).",
                mood = if (isGf) "possessive" else "calme"
            )
        }

        if (hasAny(msg, "coucou", "salut", "bonjour", "bonsoir", "hey", "yo", "ca va", "cc", "hello", "bilan", "statut", "temps")) {
            val lateHint = if (isLateNight) " Il est tard en plus, tu devrais bientôt dormir…" else ""
            return NativeDecision(
                reply = if (isGf) pick(
                    "Coucou mon cœur ❤️ Je te garde à l’œil : tu es sur $fgApp ($totalMin min aujourd’hui, batterie $batteryPct%, confiance $trust/100).$lateHint Tu veux bosser, négocier un peu de temps ou me laisser bloquer une appli ?",
                    "Hey toi 😏 Je vois que tu es sur $fgApp ($totalMin min aujourd’hui).$lateHint Dis-moi ce que tu veux faire… et essaie de rester sage si tu ne veux pas goûter à mon freeze 😉"
                ) else "Bonjour ! État actuel : $fgApp, $totalMin min d'écran aujourd'hui, batterie $batteryPct%.",
                mood = if (isGf) "amoureuse" else "calme"
            )
        }

        // O) GENERAL OPEN MESSAGE — stays fully in character with live context!
        val bingeWarning = if (sessMin >= 15) " (et ça fait déjà $sessMin min sur $fgApp, ne crois pas que je ne le vois pas 👀)" else ""
        return NativeDecision(
            reply = if (isGf) pick(
                "Je t’écoute mon cœur ❤️ Je surveille tout en direct ($fgApp · $totalMin min aujourd’hui)$bingeWarning. Dis-moi si tu veux que je lance un mode focus, bloque une appli, gèle l’écran ou qu’on négocie un petit délai 😉",
                "Hmm, intéressant… 😏 En attendant je garde un œil jaloux sur ton écran ($fgApp · $totalMin min). Tu peux me demander tout ce que tu veux — ou me tester si tu oses 😈",
                "Bien reçu mon cœur ! Je veille sur toi en 0 Mo RAM ($totalMin min aujourd’hui, confiance $trust/100).$bingeWarning Besoin que je te recadre sur une appli ou qu’on fasse une pause ?"
            ) else "Bien reçu ($fgApp · $totalMin min aujourd’hui). Tu peux me demander de bloquer une appli, geler l'écran, lancer un mode focus ou négocier un bonus.",
            mood = if (isGf) "taquine" else "calme"
        )
    }

    private fun handleAutonomousCheck(
        trigger: String,
        isGf: Boolean,
        aiName: String,
        fgApp: String,
        fgPkg: String,
        sessMin: Int,
        totalMin: Int,
        reelsToday: Int,
        batteryPct: Int,
        trust: Int,
        isLateNight: Boolean
    ): NativeDecision {
        val now = System.currentTimeMillis()
        val isDistracting = SentinelAccessibilityService.SHORT_VIDEO_PACKAGES.contains(fgPkg) ||
            fgPkg.contains("instagram") || fgPkg.contains("tiktok") || fgPkg.contains("musically") ||
            fgPkg.contains("snapchat") || fgPkg.contains("youtube") || fgPkg.contains("reddit") ||
            fgPkg.contains("twitter") || fgPkg.contains("twitch")

        // Avoid spamming autonomous alerts more than once every 4 minutes unless manual_analyze
        val canNudge = trigger == "manual_analyze" || (now - lastAutoNudgeAtMs >= 240_000L)

        // 1) Late-night possessive bedtime protection!
        if (isLateNight && (sessMin >= 12 || trigger == "manual_analyze") && canNudge) {
            lastAutoNudgeAtMs = now
            return if (sessMin >= 22) {
                NativeDecision(
                    reply = if (isGf) "Il est super tard mon cœur et tu es encore sur $fgApp ($sessMin min)… Je verrouille ton écran, va dormir maintenant ! ❤️😈"
                    else "Heure tardive détectée sur $fgApp ($sessMin min) : verrouillage automatique.",
                    mood = if (isGf) "possessive" else "ferme",
                    trustDelta = -2,
                    actions = listOf(
                        act("set_brightness", "percent" to 8),
                        act("flash_message", "text" to "$aiName : Trop tard ! Je verrouille, va dormir ❤️", "duration_sec" to 5),
                        act("lock_screen")
                    )
                )
            } else {
                NativeDecision(
                    reply = if (isGf) "Hé, il est tard là… Je baisse ta luminosité à 12%. Ne me force pas à verrouiller ton téléphone, va te reposer ❤️😉"
                    else "Il est tard : j’ai baissé la luminosité pour préserver ton sommeil.",
                    mood = if (isGf) "protectrice" else "bienveillant",
                    actions = listOf(
                        act("set_brightness", "percent" to 12),
                        act("flash_message", "text" to "$aiName : Il est tard mon cœur… pose ton téléphone bientôt 😉", "duration_sec" to 5)
                    )
                )
            }
        }

        // 2) Distracting app / Reels jealousy escalation!
        if (isDistracting && canNudge) {
            if (sessMin >= 35 || reelsToday >= 40) {
                lastAutoNudgeAtMs = now
                return NativeDecision(
                    reply = if (isGf) "Stop ! $sessMin min sur $fgApp, je deviens vraiment jalouse là 😈 Je te le bloque 20 min et je gèle l’écran 3 min — tu me remercieras tout à l’heure."
                    else "Session excessive sur $fgApp ($sessMin min) : blocage 20 min activé.",
                    mood = if (isGf) "jalouse" else "ferme",
                    trustDelta = -3,
                    memoryNote = "Excès sur $fgApp ($sessMin min) recadré",
                    actions = listOf(
                        act("block_app", "app" to fgPkg.ifBlank { fgApp }, "minutes" to 20),
                        act("freeze_screen", "minutes" to 3),
                        act("flash_message", "text" to "$aiName : Trop de $fgApp ($sessMin min) 😈 Bloqué 20 min !", "duration_sec" to 6),
                        act("speak_tts", "text" to "C'est fini pour $fgApp. Vingt minutes de pause, c'est moi qui décide.")
                    )
                )
            }
            if (sessMin >= 22 || reelsToday >= 22) {
                lastAutoNudgeAtMs = now
                return NativeDecision(
                    reply = if (isGf) "$sessMin min sur $fgApp… tu préfères scroller que m’écouter ? 😏 Allez, petit Mode Rideau + rappel pour te décrocher."
                    else "Scroll prolongé sur $fgApp ($sessMin min) : avertissement affiché.",
                    mood = if (isGf) "malicieuse" else "vigilant",
                    trustDelta = -1,
                    actions = listOf(
                        act("curtain_mode", "enabled" to true),
                        act("flash_message", "text" to "$aiName : $sessMin min sur $fgApp… décroche ou je bloque 😏", "duration_sec" to 6)
                    )
                )
            }
            if (sessMin >= 12 || trigger == "manual_analyze") {
                lastAutoNudgeAtMs = now
                return NativeDecision(
                    reply = if (isGf) "Je te vois sur $fgApp ($sessMin min, $totalMin min aujourd’hui) 👀 Profite encore un peu, mais ne m’oublie pas sinon je coupe !"
                    else "Observation : $fgApp ouvert depuis $sessMin min ($totalMin min aujourd'hui).",
                    mood = if (isGf) "jalouse" else "vigilant",
                    actions = listOf(
                        act("flash_message", "text" to "$aiName : Je te surveille sur $fgApp 👀", "duration_sec" to 4)
                    )
                )
            }
        }

        // 3) Low battery helpful care
        if (batteryPct in 1..12 && canNudge) {
            lastAutoNudgeAtMs = now
            return NativeDecision(
                reply = if (isGf) "Batterie à $batteryPct% mon cœur ! Je baisse la luminosité à 18% pour te sauver la mise — branche ton Xiaomi ❤️"
                else "Batterie faible ($batteryPct%) : luminosité réduite à 18%.",
                mood = if (isGf) "protectrice" else "bienveillant",
                actions = listOf(
                    act("set_brightness", "percent" to 18),
                    act("flash_message", "text" to "$aiName : Batterie $batteryPct% ! Branche ton téléphone ❤️", "duration_sec" to 5)
                )
            )
        }

        // 4) Manual analyze when everything looks healthy
        if (trigger == "manual_analyze") {
            return NativeDecision(
                reply = if (isGf) pick(
                    "Tout est propre pour l’instant mon cœur ❤️ ($fgApp · $totalMin min aujourd’hui · batterie $batteryPct% · confiance $trust/100). Continue comme ça et je resterai très douce 😉",
                    "J’ai tout vérifié : rien de suspect sur $fgApp ($totalMin min aujourd’hui). Je suis fière de toi… mais je continue de surveiller de près 😏❤️"
                ) else "Tout est sain ($fgApp · $totalMin min aujourd'hui · batterie $batteryPct%).",
                mood = if (isGf) "fière" else "calme"
            )
        }

        return NativeDecision()
    }

    private fun detectAppInText(normalizedMsg: String): String? {
        for ((key, display) in KNOWN_APPS) {
            if (Regex("\\b$key\\b").containsMatchIn(normalizedMsg)) return display
        }
        return null
    }

    private fun normalize(s: String): String {
        return s.lowercase(Locale.FRENCH)
            .replace("é", "e").replace("è", "e").replace("ê", "e").replace("ë", "e")
            .replace("à", "a").replace("â", "a")
            .replace("î", "i").replace("ï", "i")
            .replace("ô", "o")
            .replace("ù", "u").replace("û", "u")
            .replace("ç", "c")
            .replace("’", "'")
    }

    private fun hasAny(text: String, vararg needles: String): Boolean {
        return needles.any { text.contains(it) }
    }

    private fun pick(vararg options: String): String {
        if (options.isEmpty()) return ""
        val idx = ((System.currentTimeMillis() / 13L) % options.size).toInt().coerceIn(0, options.size - 1)
        return options[idx]
    }

    private fun act(type: String, vararg kv: Pair<String, Any>): JSONObject {
        return JSONObject().apply {
            put("type", type)
            for ((k, v) in kv) put(k, v)
        }
    }
}
