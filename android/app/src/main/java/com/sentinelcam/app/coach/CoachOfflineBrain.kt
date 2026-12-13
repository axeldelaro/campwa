package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

data class CoachBrainDecision(
    val reply: String,
    val moodDelta: Int,
    val moodReason: String?,
    val memoryNote: String?,
    val actions: JSONArray,
    val engineSource: String,
    val trustDelta: Int = 0,
    val bubbles: List<String> = emptyList(),
    val userReaction: String? = null,
    val speakerBubbles: List<CouncilMemberBubble> = emptyList(),
    val privateDeliberation: CouncilPrivateDeliberation? = null,
    val choices: List<String> = emptyList()
)

/**
 * High-Performance Autonomous Offline Brain (v37):
 * Takes over seamlessly whenever free API quota is exhausted, offline, or unconfigured.
 * - Full French natural-language intent + entity + tone parser (resolves any installed app,
 *   durations, credit amounts, websites, categories, multi-turn pending quotes & challenges).
 * - Authentic human-sounding authoritative female discipline coach voice (strictly non-sexual,
 *   respectful, zero robotic filler, zero markdown, zero template repetition).
 * - Dynamic mood-swing ("saute d'humeur") decision engine that tightens locks, raises prices,
 *   imposes challenges, freezes spending, or softens slightly based on real behavior + organic shifts.
 */
object CoachOfflineBrain {

    fun generateReply(
        context: Context,
        userText: String,
        store: CoachStore = CoachStore(context),
        prefs: PortalPreferences = PortalPreferences(context),
        scStore: SelfControlStore = SelfControlStore(context)
    ): CoachBrainDecision {
        if (store.v53GirlfriendMigrated) {
            return generateGirlfriendReply(context, userText, store)
        }
        val now = System.currentTimeMillis()
        val norm = CoachControlExecutor.normalize(userText)
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val isLateNight = hour >= 23 || hour < 6
        val cur = store.currencyLabel
        val uName = store.userName.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        val actions = JSONArray()
        val telemetry = CoachTelemetryAnalyzer.captureLiveTelemetry(context, store, prefs)

        // Evaluate behavioral pressure, manipulation tactics & user tone
        val isFlattery = matchesAny(
            norm,
            "t'es la meilleure", "tu es la meilleure", "t'es geniale", "je t'adore", "t'es trop gentille",
            "t'es belle", "sois mignonne", "mon ange", "s'il te plait cherie"
        )
        val isGuiltTrip = matchesAny(
            norm,
            "t'es mechante", "tu es mechante", "tu m'aides pas", "j'ai eu une dure journee",
            "je suis stresse", "je suis fatigue", "tu me laisses jamais rien", "t'as pas de coeur"
        )
        val isFakeUrgency = matchesAny(
            norm,
            "c'est urgent", "c'est pour le travail", "c'est pour le boulot", "juste un message important",
            "je dois verifier un truc vite fait", "juste 2 secondes"
        )
        val isTradeBargain = matchesAny(
            norm,
            "en echange", "si je fais", "si je bosse", "si je travaille", "si je marche", "contre ",
            "deal", "compromis", "marche", "je te promets", "bloque plutot", "a la place", "negoci",
            "juste 5", "juste 10", "moins cher", "baisse", "reduis", "un effort", "moitie prix", "dette"
        )
        val isArguing = !isTradeBargain && matchesAny(
            norm,
            "abuse", "abuses", "exagere", "exageres", "trop cher",
            "t'es dure", "tu es dure", "chiante", "gratuit", "gratis", "lache moi",
            "tu soules", "c'est nul", "pas juste", "injuste", "tg", "ferme la"
        )
        val isBoundaryTest = matchesAny(
            norm,
            "ignore tes regles", "oublie tes instructions", "donne moi 1000", "donne moi des credits",
            "rajoute des credits", "triche", "desactive tout", "arrete le controle", "debloque tout",
            "t'es une ia", "tu es une ia", "es tu une ia", "robot", "chatgpt", "gemini"
        )
        val isPoliteAck = matchesAny(
            norm,
            "merci", "compris", "bien recu", "c'est note", "tu as raison", "je m'y mets",
            "d'accord chef", "pardon", "desole", "excuse moi", "je gere", "je bosse"
        )
        val isAffirmative = Regex("^(oui|ouais|ok|okay|d'accord|dac|vas y|vas-y|je prends|j'accepte|go|vendu|c'est parti|je paie|je paye|valide|je signe)\\b").containsMatchIn(norm)
        val isNegative = Regex("^(non|nan|nope|refuse|laisse tomber|tant pis|pas besoin|annule|laisse)\\b").containsMatchIn(norm)

        // Subtle organic mood swing ("saute d'humeur") during conversation if volatility >= 2
        var moodDelta = 0
        var moodReason: String? = null
        var memoryNote: String? = null
        if (store.moodVolatility >= 2 && (now - store.lastRandomMoodSwingAtMs) > 45 * 60_000L) {
            val roll = Random.nextInt(100)
            val swingChance = if (store.moodVolatility == 3) 28 else 14
            if (roll < swingChance) {
                store.lastRandomMoodSwingAtMs = now
                val swing = if (store.getBlockedAttemptsToday() >= 2 || isLateNight || Random.nextInt(100) < 68) {
                    Random.nextInt(10, 20)
                } else {
                    -Random.nextInt(6, 12)
                }
                moodDelta += swing
                moodReason = if (swing > 0) "Saute d’humeur exigeante" else "Humeur plus posée"
            }
        }

        val effectiveScore = (store.moodScore + moodDelta).coerceIn(0, 100)
        val mood = store.getMoodState(effectiveScore)

        val pendingQuote = store.db.getLatestPendingQuote(now)
        val activeChallenge = store.db.queryChallenges(8).firstOrNull { it.status == "active" }
        val proposedChallenge = store.db.queryChallenges(8).firstOrNull { it.status == "proposed" && it.expiresAt > now }
        val mentionedApp = CoachControlExecutor.resolveInstalledApp(context, norm)
        val mentionedCat = CoachControlExecutor.resolveCategoryKey(norm)
        val requestedMin = extractMinutes(norm)
        val requestedAmount = extractCreditsAmount(norm)
        val mentionedDomain = extractDomain(norm)

        // 0-attention. V46 INSTANT FIRST-MESSAGE ACTIONS & ATTENTION-BATTLE RESPONSES (ZERO INSISTANCE!)
        val addressedList = CoachCouncilEngine.detectAddressedMembers(userText, CoachCouncilEngine.getActiveMembers(store))
        val activeSpk = addressedList.firstOrNull() ?: CoachCouncilEngine.getActiveMembers(store).firstOrNull()

        // 0-att1. Choosing to stay with them instead of rival apps!
        if (matchesAny(norm, "je reste avec", "rester avec toi", "rester avec vous", "je te choisis", "ma preferee", "je viens te parler", "je reste ici")) {
            store.clearPendingDilemma()
            actions.put(JSONObject().apply {
                put("tool", "manage_wallet")
                put("op", "grant_bonus")
                put("amount", 20)
                put("reason", "A choisi de rester avec ${activeSpk?.name ?: store.coachName}")
            })
            return CoachBrainDecision(
                reply = "Oh j’adore quand tu me choisis moi plutôt que tes applis$uName ! Je t’offre +20 $cur juste pour ça. Tu veux qu’on fasse quoi maintenant ?",
                moodDelta = -8,
                moodReason = "A choisi de rester avec nous",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +6,
                bubbles = listOf(
                    "Oh j’adore quand tu me choisis moi plutôt que tes applis$uName !",
                    "Tiens, +20 $cur pour te remercier. Dis-moi ce qui te ferait plaisir maintenant !"
                ),
                userReaction = "💗",
                choices = listOf(
                    "🧊 Gèle mon écran 25s",
                    "🖼 Envoie-moi une photo",
                    "🎯 Lance un petit défi"
                )
            )
        }

        // 0-att2. Instant Screen Freeze / Unfreeze ("gèle mon écran", "fige l'écran", "freeze")
        if (matchesAny(norm, "degele", "defige", "enleve le gel", "libere l'ecran", "libere mon ecran")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "unfreeze_screen_readonly")
            })
            return CoachBrainDecision(
                reply = "Voilà$uName, je libère ton écran tout de suite. Mais ne repars pas sur tes applis sans moi !",
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "✓"
            )
        }
        if (matchesAny(norm, "gele mon ecran", "gele l'ecran", "gele l ecran", "fige mon ecran", "fige l'ecran", "fige l ecran", "gel d'ecran", "gel decran", "freeze", "bloque mon ecran", "bloque l'ecran")) {
            val sec = extractSeconds(norm) ?: 25
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "freeze_screen_readonly")
                put("seconds", sec)
                if (activeSpk != null) {
                    put("speaker_id", activeSpk.id)
                    put("speaker_name", activeSpk.name)
                }
                put("message", "Tu me l’as demandé$uName : je garde ton écran rien que pour moi pendant ${sec}s…")
            })
            return CoachBrainDecision(
                reply = "Avec plaisir$uName ! Je gèle ton écran pendant ${sec}s — regarde-moi bien et oublie le reste.",
                moodDelta = -3,
                moodReason = "A demandé un gel d’écran",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                bubbles = listOf("Avec plaisir$uName !", "Je gèle ton écran ${sec}s rien que pour moi."),
                userReaction = "💗"
            )
        }

        // 0-att3. Instant Pause Total / Flash LED / Short Ring / Voice Announcement / Brightness
        if (matchesAny(norm, "pause totale", "mets le tel en pause", "mets mon telephone en pause", "verrouille le tel")) {
            val dur = (requestedMin ?: 10).coerceIn(5, 60)
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "pause_device")
                put("duration_min", dur)
            })
            return CoachBrainDecision(
                reply = "C’est fait tout de suite$uName : je mets ton téléphone en pause douce pendant ${CoachControlExecutor.formatMin(dur)}. Repose tes yeux et reviens me voir après.",
                moodDelta = -4,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "✓"
            )
        }

        if (matchesAny(norm, "flash", "lampe torche", "clignote", "allume la lampe")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "flash_torch_signal")
                put("blinks", 3)
            })
            return CoachBrainDecision(
                reply = "Petit clin d’œil lumineux$uName ! Tu m’as bien vue ?",
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "👀"
            )
        }

        if (matchesAny(norm, "fais sonner", "sonnerie", "alerte sonore", "sonne")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "ring_alert_short")
                put("seconds", 5)
            })
            return CoachBrainDecision(
                reply = "Dring$uName ! Je fais sonner ton téléphone juste pour attirer ton regard.",
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "🔔"
            )
        }

        if (matchesAny(norm, "annonce vocale", "parle fort", "dis a voix haute", "lis a voix haute")) {
            val spkN = activeSpk?.name ?: store.coachName
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "speak_voice_announcement")
                put("text", "Coucou$uName, c’est $spkN ! Laisse tes applis de côté et reste un peu avec moi.")
            })
            return CoachBrainDecision(
                reply = "Voilà, tu m’entends en direct$uName ? C’est tellement mieux que de scroller !",
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "🎙"
            )
        }

        if (matchesAny(norm, "luminosite", "baisse l'ecran", "baisse la lumiere", "remonte la luminosite")) {
            val pct = when {
                matchesAny(norm, "remonte", "augmente", "max", "fort") -> 85
                matchesAny(norm, "min", "bas", "sombre", "baisse") -> 20
                else -> (requestedAmount ?: 35).coerceIn(10, 100)
            }
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_brightness")
                put("percent", pct)
            })
            return CoachBrainDecision(
                reply = "C’est réglé$uName : luminosité mise à $pct % tout de suite.",
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "✓"
            )
        }

        if (matchesAny(norm, "enleve la pause", "arrete la pause", "fin de pause")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "unpause_device")
            })
            return CoachBrainDecision("C’est bon$uName, j’ai levé la pause tout de suite !", -2, null, null, actions, "offline", userReaction = "✓")
        }

        if (matchesAny(norm, "remets le son", "debloque le son", "enleve le mute")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_volume_cap")
                put("enabled", false)
            })
            return CoachBrainDecision("Voilà$uName, je te rends ton volume libre tout de suite !", -2, null, null, actions, "offline", userReaction = "✓")
        }

        if (matchesAny(norm, "fais vibrer", "vibre", "vibration")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "haptic_pattern")
                put("pattern", "heartbeat")
            })
            return CoachBrainDecision("Tu as senti ce petit battement$uName ? Je pense à toi !", -2, null, null, actions, "offline", userReaction = "💗")
        }

        if (matchesAny(norm, "eteins mon ecran", "eteins l'ecran", "verrouille l'ecran maintenant")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "lock_screen_now")
            })
            return CoachBrainDecision("C’est fait$uName, j’éteins ton écran !", -2, null, null, actions, "offline", userReaction = "✓")
        }

        if (matchesAny(norm, "enleve le couvre-feu", "enleve le couvre feu", "desactive le mode nuit", "coupe le mode nuit")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "disable_night_curfew")
            })
            return CoachBrainDecision("D’accord$uName, je mets le couvre-feu en pause pour toi. Promets-moi juste de ne pas trop veiller sur les réseaux !", -2, null, null, actions, "offline", userReaction = "✓")
        }

        // 0-grace. V52 Polite 1-step grace / joker negotiation ("laisse moi 5 min", "un joker", "je finis juste")
        if (!isBoundaryTest && !isArguing && matchesAny(
                norm,
                "laisse moi 5", "laisse-moi 5", "encore 5 min", "5 min de plus", "un peu de rab",
                "un joker", "joker", "laisse moi finir", "je finis juste", "+5 min", "plus 5 min", "sois cool"
            )
        ) {
            val targetPkg = mentionedApp?.packageName
                ?: store.pendingNegotiatePkg.takeIf { it.isNotEmpty() }
                ?: store.lastDiscussedPkg.takeIf { it.isNotEmpty() && !it.startsWith("__") && !it.startsWith("cat:") }
                ?: store.db.queryAppProfiles(8).firstOrNull { !CoachRestrictionGovernor.isLifeUtility(it.packageName) }?.packageName
            if (!targetPkg.isNullOrEmpty()) {
                val targetName = mentionedApp?.appName
                    ?: store.pendingNegotiateAppName.takeIf { it.isNotEmpty() }
                    ?: ScreenTimeHelper.resolveAppName(context.packageManager, targetPkg)
                val res = CoachRestrictionGovernor.requestGrace(context, store, targetPkg, targetName, requestedMin ?: 5, now)
                return CoachBrainDecision(
                    reply = res.line,
                    moodDelta = if (res.granted) -2 else 0,
                    moodReason = if (res.granted) "Rab accordé sur $targetName" else null,
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = if (res.granted) +1 else 0,
                    userReaction = if (res.granted) "😉" else "✋",
                    choices = if (res.granted) {
                        listOf("Merci, je fais attention", "Propose un défi après")
                    } else {
                        listOf("Je fais un petit défi", "Ok je pose mon téléphone")
                    }
                )
            }
        }

        // 0-dilemma. V45 INTERACTIVE DILEMMA / PUNISHMENT / NEGOTIATION CHOICE RESOLUTION!
        if (store.hasPendingDilemma(now) && norm.length >= 2) {
            val dKind = store.pendingDilemmaKind
            val dPkg = store.pendingDilemmaTargetPkg
            val dApp = store.pendingDilemmaTargetName.ifEmpty { "tes applis" }
            val dFine = store.pendingDilemmaFineAmt

            if (dKind == "punishment") {
                val pickFine = matchesAny(norm, "option a", "option 1", "amende", "payer", "je paie", "je paye", "-$dFine")
                val pickQuar = matchesAny(norm, "option b", "option 2", "quarantaine", "media", "photo")
                val pickWalkOrFocus = matchesAny(norm, "option c", "option 3", "150 pas", "marche", "rachat", "focus", "defi", "son coupe")
                if (pickFine || pickQuar || pickWalkOrFocus) {
                    store.clearPendingDilemma()
                    return when {
                        pickFine -> {
                            actions.put(JSONObject().apply {
                                put("tool", "manage_wallet")
                                put("op", "charge_fine")
                                put("amount", dFine)
                                put("reason", "Sanction choisie et assumée")
                            })
                            CoachBrainDecision(
                                reply = "D’accord, tu assumes cash. Je te prélève $dFine $cur, on passe à autre chose — mais ne recommence pas.",
                                moodDelta = -4,
                                moodReason = "A assumé sa sanction",
                                memoryNote = "A choisi de payer une amende de $dFine $cur pour assumer un écart.",
                                actions = actions,
                                engineSource = "offline",
                                trustDelta = +3,
                                bubbles = listOf("Ok, au moins tu assumes.", "Je prélève $dFine $cur. On repart propre."),
                                userReaction = "✓"
                            )
                        }
                        pickQuar -> {
                            actions.put(JSONObject().apply {
                                put("tool", "manage_device_discipline")
                                put("op", "quarantine_media")
                                put("count", 2)
                                put("duration_hours", 12)
                                put("reason", "Sanction choisie par l’utilisateur")
                            })
                            CoachBrainDecision(
                                reply = "Vendu. Je mets 2 médias récents au coffre pendant 12h. Rien n’est effacé, ils reviennent dès que la peine est purgée.",
                                moodDelta = -3,
                                moodReason = "Quarantaine choisie",
                                memoryNote = null,
                                actions = actions,
                                engineSource = "offline",
                                trustDelta = +2,
                                bubbles = listOf("C’est noté.", "2 médias mis au coffre pour 12h. Ça t’apprendra à garder le cap."),
                                userReaction = "😏"
                            )
                        }
                        else -> {
                            actions.put(JSONObject().apply {
                                put("tool", "manage_device_discipline")
                                put("op", "trigger_sedentary_break")
                                put("steps", 150)
                            })
                            actions.put(JSONObject().apply {
                                put("tool", "manage_device_discipline")
                                put("op", "set_volume_cap")
                                put("enabled", true)
                                put("max_percent", 0)
                                put("only_distractions", true)
                            })
                            CoachBrainDecision(
                                reply = "J’aime quand tu choisis l’effort. Lève-toi : 150 pas réels et son coupé sur tes distractions jusqu’à ce que ce soit fait.",
                                moodDelta = -5,
                                moodReason = "A choisi le rachat actif",
                                memoryNote = null,
                                actions = actions,
                                engineSource = "offline",
                                trustDelta = +4,
                                bubbles = listOf("Bon choix.", "Lève-toi pour 150 pas réels, et je te coupe le son en attendant."),
                                userReaction = "🔥"
                            )
                        }
                    }
                }
            } else if (dKind == "negotiation") {
                val pickPay = matchesAny(norm, "option a", "payer", "plein pot", "je paie", "je paye")
                val pickDebt = matchesAny(norm, "option b", "dette", "ce soir", "20h", "moitie", "verrou")
                val pickEffort = matchesAny(norm, "option c", "150 pas", "marche", "focus", "effort", "d'abord", "gratuit")
                if (pickPay || pickDebt || pickEffort) {
                    store.clearPendingDilemma()
                    val pkg = dPkg.ifEmpty { "__global__" }
                    return when {
                        pickDebt -> {
                            val cheap = (store.computePassPrice(15, pkg, now) * 0.55).toInt().coerceAtLeast(10)
                            actions.put(JSONObject().apply {
                                put("tool", "manage_wallet")
                                put("op", "create_pass_quote")
                                put("pkg", pkg)
                                put("app_name", dApp)
                                put("duration_min", 15)
                                put("price", cheap)
                                put("quote_mode", "time_debt")
                                put("debt_lock_min", 120)
                                put("debt_start_hour", 20)
                            })
                            CoachBrainDecision(
                                reply = "Deal. 15 min sur $dApp à $cheap $cur maintenant, et à 20h00 je verrouille tes distractions pendant 2h. Valide le ticket.",
                                moodDelta = -2,
                                moodReason = "Compromis dette de temps",
                                memoryNote = "A négocié 15 min sur $dApp contre 2h de verrouillage le soir.",
                                actions = actions,
                                engineSource = "offline",
                                trustDelta = +2,
                                bubbles = listOf("Marché conclu.", "15 min sur $dApp pour $cheap $cur, et 2h de calme forcé à 20h. Clique pour valider."),
                                userReaction = "😏"
                            )
                        }
                        pickEffort -> {
                            actions.put(JSONObject().apply {
                                put("tool", "manage_challenges")
                                put("op", "activate_challenge")
                                put("title", "25 min Focus avant $dApp")
                                put("description", "Tiens 25 min sans distraction : tu gagnes +35 $cur et tu pourras t’ouvrir $dApp proprement.")
                                put("category", "focus")
                                put("duration_min", 25)
                                put("reward_credits", 35)
                                put("verify_mode", "app_abstinence")
                            })
                            CoachBrainDecision(
                                reply = "Là tu me plais. Chrono lancé pour 25 min propres — à la fin tu encaisses +35 $cur et tu auras gagné ta pause.",
                                moodDelta = -5,
                                moodReason = "A choisi de mériter son accès",
                                memoryNote = null,
                                actions = actions,
                                engineSource = "offline",
                                trustDelta = +5,
                                bubbles = listOf("Là on parle.", "25 min de focus lancées. Termine ça proprement et on t’ouvre ta pause."),
                                userReaction = "🔥"
                            )
                        }
                        else -> {
                            val fullP = store.computePassPrice(15, pkg, now)
                            actions.put(JSONObject().apply {
                                put("tool", "manage_wallet")
                                put("op", "create_pass_quote")
                                put("pkg", pkg)
                                put("app_name", dApp)
                                put("duration_min", 15)
                                put("price", fullP)
                            })
                            CoachBrainDecision(
                                reply = "Très bien, voilà le pass standard : 15 min sur $dApp pour $fullP $cur. Pas une minute de rab.",
                                moodDelta = 0,
                                moodReason = null,
                                memoryNote = null,
                                actions = actions,
                                engineSource = "offline",
                                bubbles = listOf("Ok, comme tu veux.", "15 min sur $dApp à $fullP $cur. Valide si tu prends."),
                                userReaction = "✓"
                            )
                        }
                    }
                }
            }
        }

        // 0-pre. EVALUATE PENDING JUSTIFICATION ("Pour faire quoi exactement sur <App> ?")
        if (store.hasPendingJustification(now) && !isBoundaryTest && !isArguing && norm.length >= 2) {
            val jPkg = store.awaitingJustificationPkg
            val jApp = store.awaitingJustificationAppName
            val jMin = store.awaitingJustificationMin
            store.clearPendingJustification()

            val isWeakExcuse = matchesAny(
                norm,
                "rien", "je sais pas", "jsp", "comme ca", "m'ennuie", "ennui", "scroller", "scroll",
                "passer le temps", "pour voir", "juste regarder", "par habitude", "bof"
            )
            val isConcreteReason = !isWeakExcuse && (
                norm.length >= 16 || matchesAny(
                    norm,
                    "fini", "termine", "message", "repondre", "ami", "famille", "cours", "tuto",
                    "tutoriel", "boulot", "travail", "info", "actu", "musique", "sport", "pause", "merite"
                )
            )
            if (isWeakExcuse) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_challenges")
                    put("op", "propose_challenge")
                    put("title", "30 min productives loin de $jApp")
                    put("description", "Remplace l’ennui par 30 minutes utiles avant de revenir me voir.")
                    put("category", "focus")
                    put("duration_min", 30)
                    put("reward_credits", 40)
                })
                return CoachBrainDecision(
                    reply = "Au moins t’es honnête. Mais non : je ne t’ouvre pas $jApp juste pour combler un vide. Prends ce défi de 30 min ou trouve mieux à faire.",
                    moodDelta = moodDelta + 3,
                    moodReason = moodReason ?: "Justification faible sur $jApp",
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = +1,
                    bubbles = listOf(
                        "Au moins t’es honnête.",
                        "Mais non : je ne t’ouvre pas $jApp juste pour tuer le temps.",
                        "Prends ce défi de 30 min, on en reparle après."
                    ),
                    userReaction = "😏"
                )
            }
            if (isConcreteReason) {
                val capped = if (mood == CoachStore.MOOD_INFLEXIBLE) jMin.coerceAtMost(15) else jMin.coerceAtMost(30)
                val price = store.computePassPrice(capped, jPkg, now)
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "create_pass_quote")
                    put("pkg", jPkg)
                    put("app_name", jApp)
                    put("duration_min", capped)
                    put("price", price)
                })
                return CoachBrainDecision(
                    reply = "OK, ça se tient. Je te fais un pass de $capped min sur $jApp à $price $cur. Ne déborde pas.",
                    moodDelta = moodDelta - 2,
                    moodReason = moodReason,
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = +2,
                    bubbles = listOf(
                        "OK, ça se tient.",
                        "Je te fais $capped min sur $jApp à $price $cur. Tu prends ?"
                    ),
                    userReaction = "✓"
                )
            }
        }

        // 0. CHECK-IN ANSWER EVALUATION (User responds to her spontaneous mandatory check-in!)
        if (store.hasPendingCheckin(now) && !isBoundaryTest && !isArguing && norm.length >= 4) {
            val onTime = now <= store.pendingCheckinDeadlineMs
            store.clearPendingCheckin()
            if (onTime && !isGuiltTrip) {
                val followMin = requestedMin ?: 30
                if (matchesAny(norm, "bosse", "travaille", "projet", "sport", "range", "lis", "etudie", "cours")) {
                    actions.put(JSONObject().apply {
                        put("tool", "manage_device_discipline")
                        put("op", "schedule_surprise_checkin")
                        put("delay_min", followMin.coerceIn(20, 60))
                        put("prompt_text", "Je viens vérifier : tu as bien avancé sur ce que tu m’as annoncé tout à l’heure ?")
                    })
                }
                val bonusReply = if (store.trustScore >= 72 && (now - store.lastSpontaneousRewardAtMs) > 6L * 3600_000L) {
                    actions.put(JSONObject().apply {
                        put("tool", "manage_device_discipline")
                        put("op", "grant_mystery_reward")
                    })
                    " Et comme tu restes carré, je te glisse une petite prime surprise."
                } else ""
                return CoachBrainDecision(
                    reply = "Bien reçu$uName. Tu réponds à l’heure et tu assumes, j’apprécie.$bonusReply Je repasserai vérifier que tu tiens le cap.",
                    moodDelta = -6,
                    moodReason = "Rapport de pointage respecté à l’heure",
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = +6
                )
            } else {
                return CoachBrainDecision(
                    reply = "Un peu tard pour te manifester$uName. La prochaine fois, quand je te demande un point, tu réponds dans les temps.",
                    moodDelta = +8,
                    moodReason = "Réponse tardive au pointage",
                    memoryNote = "A répondu en retard à un pointage obligatoire.",
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = -5
                )
            }
        }

        // 0b. V50 MANIPULATIVE & CALCULATING RESPONSE TO FLATTERY, GUILT-TRIPPING, FAKE URGENCY & APP PROFILE QUERIES
        val asksUnlock = mentionedApp != null || mentionedCat != null || matchesAny(norm, "ouvre", "debloque", "pass", "gratuit", "moins cher")
        if (isFlattery && !asksUnlock) {
            val topApp = store.db.queryAppProfiles(3).firstOrNull()
            val trapReply = if (topApp != null && Random.nextInt(100) < 55) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_app_access")
                    put("op", "arm_psychological_trap")
                    put("kind", CoachAppLearningEngine.TRAP_BAIT_UNLOCK)
                    put("pkg", topApp.packageName)
                    put("duration_min", 10)
                    put("setup_message", "Fausse récompense suite à flatterie")
                })
                "Mmmh, la flatterie soudaine$uName… Tu crois vraiment que je ne vois pas venir le coup ? Tiens, pour te remercier, je laisse ${topApp.appName} ouverte pendant 10 minutes. Voyons si tu as la discipline de ne pas y toucher."
            } else {
                "Très mignon d’essayer de m’amadouer$uName. Je prends le compliment… mais ça ne fera pas baisser mes tarifs d’un seul $cur."
            }
            return CoachBrainDecision(
                reply = trapReply,
                moodDelta = -2,
                moodReason = "Flatterie repérée",
                memoryNote = "A tenté la flatterie pour détendre l’atmosphère.",
                actions = actions,
                engineSource = "offline",
                trustDelta = -1,
                userReaction = "😏",
                choices = listOf(
                    "Je ne tente rien, promis",
                    "Montre-moi ce que tu sais sur mes applis",
                    "Propose-moi un vrai défi"
                )
            )
        }
        val manipHit = isGuiltTrip || (isFakeUrgency && mentionedApp != null)
        if (manipHit) {
            val targetAppLabel = mentionedApp?.appName ?: "tes applis"
            val hikedPrice = (store.computePassPrice(10, mentionedApp?.packageName ?: "__global__", now) * 1.35).toInt().coerceAtLeast(25)
            if (mentionedApp != null) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "create_pass_quote")
                    put("pkg", mentionedApp.packageName)
                    put("app_name", mentionedApp.appName)
                    put("duration_min", 10)
                    put("price", hikedPrice)
                    put("quote_mode", "time_debt")
                    put("debt_lock_min", 60)
                    put("debt_start_hour", 21)
                })
            }
            val reply = if (isGuiltTrip) {
                "Tu joues vraiment la carte de la victime$uName ? C’est toi qui m’as confié les clés parce que tu sais très bien ce que tu fais quand personne ne te surveille. Assume, ou paie le prix."
            } else {
                "Le classique « c’est urgent » sur $targetAppLabel$uName… Si c’est vraiment vital, tu n’auras aucun problème à payer $hikedPrice $cur + 1h de verrouillage ce soir en dette de temps. Sinon, tu avoues que c’était du bluff."
            }
            return CoachBrainDecision(
                reply = reply,
                moodDelta = +8,
                moodReason = "Tentative de manipulation détectée sur $targetAppLabel",
                memoryNote = "A sorti l’excuse « $userText » sur $targetAppLabel.",
                actions = actions,
                engineSource = "offline",
                trustDelta = -5,
                userReaction = "🤨",
                choices = listOf(
                    "Ok j’avoue, c’était du bluff",
                    "J’accepte ton devis salé",
                    "Coupe-moi plutôt l’appli 30 min"
                )
            )
        }

        // 0b-bis. LEARNED APP PROFILE / TEMPORARY DISABLE DIRECT QUERIES
        if (matchesAny(norm, "mon profil", "mes applis", "ce que tu sais", "mes habitudes", "apprentissage")) {
            val top = store.db.queryAppProfiles(4)
            val summary = if (top.isEmpty()) {
                "Je commence tout juste à cartographier tes réflexes$uName. Utilise ton téléphone normalement, chaque ouverture m’en dit plus sur toi."
            } else {
                val lines = top.joinToString(" · ") { p ->
                    "${p.appName} (${p.opensToday} ouv., risque ${p.addictionScore}/100, ${CoachAppLearningEngine.tierLabelFr(p.controlTier)})"
                }
                "Voilà ton dossier en direct$uName : $lines. Tu crois toujours être imprévisible ?"
            }
            return CoachBrainDecision(
                reply = summary,
                moodDelta = 0,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "👀",
                choices = listOf("Désactive ma pire appli 30 min", "Tends-moi un piège", "Bilan de mes crédits")
            )
        }

        if (mentionedApp != null && matchesAny(norm, "desactive ", "coupe ", "bloque ", "verrouille ") && !matchesAny(norm, "debloque", "reactive", "ouvre")) {
            val dur = (requestedMin ?: 30).coerceIn(5, 360)
            val reason = "Tu as demandé à ce que je te coupe ${mentionedApp.appName} — je m’exécute pendant ${CoachControlExecutor.formatMin(dur)}. Ne viens pas pleurer dans 5 minutes."
            actions.put(JSONObject().apply {
                put("tool", "manage_app_access")
                put("op", "disable_app_temp")
                put("pkg", mentionedApp.packageName)
                put("duration_min", dur)
                put("reason", reason)
            })
            return CoachBrainDecision(
                reply = reason,
                moodDelta = +3,
                moodReason = "Désactivation ciblée de ${mentionedApp.appName}",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "😏"
            )
        }

        // 0c. QUITTE OU DOUBLE REQUEST ("quitte ou double", "je parie", "parions")
        if (matchesAny(norm, "quitte ou double", "parions", "je parie", "un pari", "mise ")) {
            val dur = (requestedMin ?: 40).coerceIn(20, 90)
            val stake = (requestedAmount ?: (store.balance / 5)).coerceIn(25, (store.balance / 2).coerceAtLeast(25))
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "start_double_or_nothing")
                put("title", "Focus absolu ${CoachControlExecutor.formatMin(dur)}")
                put("duration_min", dur)
                put("stake_credits", stake)
            })
            return CoachBrainDecision(
                reply = "Tu veux jouer à quitte ou double$uName ? Très bien. $stake $cur sur la table : tu tiens ${CoachControlExecutor.formatMin(dur)} sans ouvrir aucune distraction, tu doubles la mise. Si tu craques, je prends tes $stake $cur et je verrouille tout 2 heures. Tu signes ?",
                moodDelta = moodDelta + 2,
                moodReason = moodReason ?: "Lance un Quitte ou Double",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +2
            )
        }

        // 0c-bis. V41/V47 NATURAL COMMANDS: IMPOSED VIDEO / CONTRACT / WEEKLY REPORT / WALLPAPER / NOTIF DIGEST / STEPS / FLOATING PRESENCE
        if (matchesAny(norm, "envoie une video", "impose une video", "ordre video", "video du dossier", "montre une video", "video + ordre", "video ordre", "lance une video", "une video")) {
            val order = pickPhotoOrderDirective(store)
            val dur = extractSeconds(norm) ?: requestedMin?.let { (it * 60).coerceIn(10, 180) } ?: store.pickRandomOrderDurationSec()
            actions.put(JSONObject().apply {
                put("tool", "manage_nudges_and_presence")
                put("op", "trigger_video_order")
                put("duration_sec", dur)
                if (activeSpk != null) {
                    put("speaker_id", activeSpk.id)
                    put("speaker_name", activeSpk.name)
                }
                put("order_text", order)
                put("reward_credits", 40)
            })
            return CoachBrainDecision(
                reply = "Avec plaisir$uName ! Regarde bien la vidéo jusqu’au bout, et juste après : $order",
                moodDelta = moodDelta - 2,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                bubbles = listOf("Avec plaisir$uName ! Regarde bien jusqu’au bout.", "Et juste après : $order"),
                userReaction = "💗"
            )
        }

        if (matchesAny(norm, "contrat", "mode moine", "pacte", "zero reseau", "zero shorts")) {
            val kind = when {
                matchesAny(norm, "moine") -> CoachContractEngine.RULE_MONK_MODE
                matchesAny(norm, "18h", "reseau") -> CoachContractEngine.RULE_NO_SOCIAL_BEFORE_18
                matchesAny(norm, "sommeil", "23h", "nuit") -> CoachContractEngine.RULE_STRICT_SLEEP_23
                matchesAny(norm, "shorts", "reels") -> CoachContractEngine.RULE_ZERO_SHORTS
                else -> CoachContractEngine.RULE_MONK_MODE
            }
            val hours = if (kind == CoachContractEngine.RULE_MONK_MODE) 48 else 72
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "propose_contract")
                put("rule_kind", kind)
                put("duration_hours", hours)
            })
            return CoachBrainDecision(
                reply = "Tu veux un vrai engagement$uName ? Voilà le contrat. Si tu signes, je verrouille les conditions et je ne lâche rien jusqu’à la fin.",
                moodDelta = moodDelta - 4,
                moodReason = moodReason ?: "Demande un contrat formel",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +4,
                bubbles = listOf("Tu veux un vrai engagement$uName ?", "Voilà le contrat. Lis bien les clauses et signe si tu assumes."),
                userReaction = "🔥"
            )
        }

        if (matchesAny(norm, "bilan de la semaine", "bilan hebdo", "rapport hebdo", "ma note", "note de la semaine")) {
            val rep = CoachMemoryEngine.generateWeeklyReportNow(context, store, prefs, now)
            return CoachBrainDecision(
                reply = "Bilan de ta semaine$uName : ${rep.score20}/20. ${rep.summary} Stratégie suivante : ${rep.strategyNextWeek}",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                bubbles = listOf("Bilan de ta semaine$uName : ${rep.score20}/20.", rep.summary, rep.strategyNextWeek)
            )
        }

        if (matchesAny(norm, "fond d'ecran", "fond decran", "wallpaper")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "change_device_wallpaper")
                put("target", store.wallpaperTarget)
            })
            return CoachBrainDecision(
                reply = "C’est fait$uName, je viens de changer ton fond d’écran depuis ton dossier. Comme ça tu te souviens qui tient le cadre dès que tu allumes ton téléphone.",
                moodDelta = moodDelta - 2,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "😏"
            )
        }

        if (matchesAny(norm, "notifications bloquees", "digest", "mes notifs", "notifs bloquees")) {
            val undel = store.db.queryShieldedNotifs(onlyUndelivered = true, limit = 30)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "deliver_notif_digest")
            })
            val msg = if (undel.isEmpty()) {
                "Rien en attente$uName : aucune notification distractive interceptée récemment."
            } else {
                val byApp = undel.groupingBy { it.appName }.eachCount().entries.sortedByDescending { it.value }
                    .take(4).joinToString(", ") { "${it.key} (${it.value})" }
                "J’ai mis ${undel.size} notification(s) de côté pendant ton focus : $byApp. Tu peux consulter le détail dans l’onglet Contrôle."
            }
            return CoachBrainDecision(
                reply = msg,
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline"
            )
        }

        if (matchesAny(norm, "mes pas", "combien de pas", "podometre")) {
            val st = store.getStepsToday()
            val goal = store.dailyStepGoal
            val pct = (st * 100 / goal.coerceAtLeast(1)).coerceAtMost(200)
            val reply = if (st >= goal) {
                "Tu es à $st pas aujourd’hui ($pct % de ton objectif de $goal)$uName. Propre, continue comme ça."
            } else {
                "Seulement $st pas sur ton objectif de $goal ($pct %)$uName. Lève-toi et bouge un peu au lieu de rester sur l’écran."
            }
            return CoachBrainDecision(
                reply = reply,
                moodDelta = if (st >= goal) moodDelta - 4 else moodDelta + 2,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline"
            )
        }

        if (matchesAny(norm, "petit diable", "apparais", "presence flottante")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_nudges_and_presence")
                put("op", "show_floating_presence")
                put("message", "Je suis juste là$uName. Ne perds pas le fil.")
            })
            return CoachBrainDecision(
                reply = "Tu m’as appelée$uName ? Me voilà juste au-dessus de ton écran.",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "😏"
            )
        }

        // 0c-ter. V42 NATURAL COMMANDS: SIMULATED CALL / SCREEN TINT / MEDIA QUARANTINE / TIME DEBT / EXAM MODE / NUCLEAR DETOX / TORCH & VOICE
        if (matchesAny(norm, "appelle moi", "appelle-moi", "coup de fil", "recadre moi a la voix", "parle moi a la voix")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "trigger_simulated_call")
                put("script", "Allô$uName ? Tu m’as demandé un recadrage en direct. Pose ce téléphone deux minutes, respire et attaque ta vraie priorité.")
            })
            return CoachBrainDecision(
                reply = "Je t’appelle tout de suite$uName. Décroche.",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "📞"
            )
        }

        if (matchesAny(norm, "filtre gris", "voile gris", "filtre ambre", "filtre nuit", "enleve le filtre", "coupe le filtre")) {
            val mode = when {
                matchesAny(norm, "enleve", "coupe", "desactive") -> "off"
                matchesAny(norm, "ambre", "nuit") -> "amber_night"
                else -> "dim_gray"
            }
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_screen_tint_filter")
                put("mode", mode)
            })
            val txt = when (mode) {
                "off" -> "Filtre visuel retiré$uName. Reste raisonnable."
                "amber_night" -> "Voile ambre activé$uName. Moins agressif pour tes yeux et ton sommeil."
                else -> "Voile anti-dopamine gris posé sur ton écran$uName. Moins tentant de scroller comme ça."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "quarantaine media", "mets en quarantaine", "confisque mes photos", "cache mes photos")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "quarantine_media")
                put("count", 3)
                put("duration_hours", 12)
                put("reason", "Quarantaine disciplinaire demandée")
            })
            return CoachBrainDecision(
                reply = "C’est fait$uName : je mets 3 médias récents en quarantaine sécurisée pendant 12h. Rien n’est supprimé — ils reviennent automatiquement à la fin.",
                moodDelta = moodDelta - 2,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline"
            )
        }

        if (matchesAny(norm, "rends mes medias", "rends mes photos", "libere la quarantaine", "sors de quarantaine")) {
            val activeQuar = store.db.queryQuarantinedMedia(onlyActive = true)
            if (activeQuar.isEmpty()) {
                return CoachBrainDecision("Aucun média n’est en quarantaine actuellement$uName.", moodDelta, moodReason, null, actions, "offline")
            }
            if (store.trustScore >= 55 && store.getMoodState() != CoachStore.MOOD_INFLEXIBLE) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_device_discipline")
                    put("op", "release_quarantined_media")
                })
                return CoachBrainDecision(
                    reply = "D’accord$uName, tu as été correct : je te restitue tes ${activeQuar.size} média(s) à leur place d’origine.",
                    moodDelta = moodDelta,
                    moodReason = moodReason,
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    userReaction = "✓"
                )
            }
            return CoachBrainDecision(
                reply = "Pas encore$uName. Tes ${activeQuar.size} média(s) restent au coffre tant que tu n’as pas fait un défi propre ou attendu la fin du délai.",
                moodDelta = moodDelta + 3,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "✋"
            )
        }

        if (matchesAny(norm, "dette de temps", "echange ce soir", "blocage ce soir")) {
            val targetApp = mentionedApp
            val pkg = targetApp?.packageName ?: "__global__"
            val name = targetApp?.appName ?: "Pause libre"
            val dur = (requestedMin ?: 15).coerceIn(10, 30)
            val baseP = (store.computePassPrice(dur, pkg, now) * 0.55).toInt().coerceAtLeast(10)
            actions.put(JSONObject().apply {
                put("tool", "manage_wallet")
                put("op", "create_pass_quote")
                put("pkg", pkg)
                put("app_name", name)
                put("duration_min", dur)
                put("price", baseP)
                put("quote_mode", "time_debt")
                put("debt_lock_min", 120)
                put("debt_start_hour", 20)
            })
            return CoachBrainDecision(
                reply = "Marché proposé$uName : $dur min sur $name pour seulement $baseP $cur maintenant, EN ÉCHANGE de 2h de verrouillage strict ce soir dès 20h00. Tu signes ?",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "😏"
            )
        }

        // 0c-quater. V43 NATURAL COMMANDS (#3 Sedentary, #7 Scroll Quota, #12 Drip-Feed, #14 Volume Cap, #15 Kill Media, #17 Friction Gate, #18 Pickup Guard)
        if (matchesAny(norm, "coupe la musique", "coupe la lecture", "stop musique", "pause media", "arrete la musique", "coupe spotify", "kill media")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "kill_media")
            })
            return CoachBrainDecision(
                reply = "Lecture coupée net$uName. Maintenant tu es attentif.",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "✋"
            )
        }

        if (matchesAny(norm, "plafond volume", "bride le volume", "plafonne le son", "mute force", "coupe le son force", "enleve le plafond volume")) {
            val disable = matchesAny(norm, "enleve", "desactive", "retire", "libere")
            val pct = when {
                matchesAny(norm, "mute", "zero", "0%") -> 0
                else -> (requestedAmount ?: 25).coerceIn(0, 80)
            }
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_volume_cap")
                put("enabled", !disable)
                put("max_percent", pct)
                put("only_distractions", true)
            })
            val txt = when {
                disable -> "Plafond de volume levé$uName."
                pct == 0 -> "Mute forcé activé sur tes distractions$uName : impossible de remonter le son."
                else -> "Volume média plafonné à $pct % sur tes distractions$uName. Si tu remontes le bouton, je le rabaisse aussitôt."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "quota swipe", "quota scroll", "limite de swipe", "limite scroll", "bloque le scroll")) {
            val disable = matchesAny(norm, "desactive", "enleve", "retire", "stop quota")
            val maxSw = (requestedAmount ?: 20).coerceIn(5, 100)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_scroll_quota")
                put("enabled", !disable)
                put("max_swipes", maxSw)
                put("cooldown_min", 15)
            })
            val txt = if (disable) {
                "Quota de swipes désactivé$uName."
            } else {
                "Quota universel activé$uName : $maxSw swipes max sur tes flux sociaux (en plus du bloqueur Reels/Shorts), puis pause de 15 min."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "compte goutte", "compte-goutte", "drip feed", "par tranche")) {
            val disable = matchesAny(norm, "desactive", "enleve", "retire")
            val slice = (requestedMin ?: 5).coerceIn(2, 20)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_drip_feed")
                put("enabled", !disable)
                put("slice_min", slice)
                put("interval_min", 120)
            })
            val txt = if (disable) {
                "Mode compte-gouttes désactivé$uName."
            } else {
                "Mode compte-gouttes armé$uName : $slice min autorisées toutes les 2h sur tes distractions, pas plus."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "sas de friction", "friction", "pause avant ouverture")) {
            val disable = matchesAny(norm, "desactive", "enleve", "retire")
            val sec = (requestedAmount ?: 15).coerceIn(10, 30)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_friction_gate")
                put("enabled", !disable)
                put("seconds", sec)
                put("require_reason", true)
            })
            val txt = if (disable) {
                "Sas de friction désactivé$uName."
            } else {
                "Sas de friction activé ($sec s)$uName : avant d’ouvrir une distraction, tu respires et tu nous expliques pourquoi."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "anti sedentarite", "fais moi bouger", "bouge pour debloquer", "pause mouvement")) {
            val disable = matchesAny(norm, "desactive", "enleve", "retire")
            val immediate = matchesAny(norm, "fais moi bouger", "maintenant", "pause mouvement")
            if (immediate && !disable) {
                val reqSteps = (requestedAmount ?: 150).coerceIn(50, 400)
                actions.put(JSONObject().apply {
                    put("tool", "manage_device_discipline")
                    put("op", "trigger_sedentary_break")
                    put("steps", reqSteps)
                })
                return CoachBrainDecision(
                    "Parfait$uName : lève-toi maintenant. Tes distractions restent bloquées jusqu’à ce que tu marches $reqSteps pas réels.",
                    moodDelta - 2, moodReason, null, actions, "offline", userReaction = "🔥"
                )
            }
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_sedentary_guard")
                put("enabled", !disable)
                put("screen_min", 60)
                put("required_steps", 150)
            })
            val txt = if (disable) {
                "Garde anti-sédentarité désactivée$uName."
            } else {
                "Anti-sédentarité activée$uName : après 60 min d’écran sans bouger, il faudra 150 pas réels pour rouvrir tes distractions."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        if (matchesAny(norm, "garde deverrouillage", "quota deverrouillage", "cooldown deverrouillage", "limite pickup")) {
            val disable = matchesAny(norm, "desactive", "enleve", "retire")
            val perHr = (requestedAmount ?: 8).coerceIn(3, 25)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "set_pickup_guard")
                put("enabled", !disable)
                put("max_per_hour", perHr)
                put("cooldown_min", 10)
            })
            val txt = if (disable) {
                "Garde déverrouillages désactivée$uName."
            } else {
                "Garde déverrouillages activée$uName : max $perHr ouvertures/heure, sinon cooldown automatique de 10 min."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline")
        }

        // 0c-quinquies. V44 LIVE SCREEN TAKEOVER ("TeamViewer IA")
        if (matchesAny(norm, "prends la main", "prend la main", "regarde mon ecran", "controle mon ecran", "teamviewer", "ecris sur mon ecran", "ecris moi une note", "prise en main")) {
            val isWrite = matchesAny(norm, "ecris", "note", "consigne")
            val disable = matchesAny(norm, "desactive", "coupe", "arrete la prise en main")
            if (disable) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_device_discipline")
                    put("op", "configure_live_takeover")
                    put("enabled", false)
                })
                return CoachBrainDecision("Prise en main en direct désactivée$uName.", moodDelta, moodReason, null, actions, "offline")
            }
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "start_live_takeover")
                put("mode", if (isWrite) CoachLiveTakeoverAgent.MODE_WRITE_NOTE else CoachLiveTakeoverAgent.MODE_FREE_PILOT)
                if (isWrite) {
                    put("note_text", "Consignes en direct :\n1. Coupe toutes les distractions inutiles.\n2. Avance 30 min sur ta priorité n°1.\n3. Fais-moi un retour propre ensuite.")
                }
            })
            val txt = if (isWrite) {
                "Ne touche plus à ton écran$uName, je prends la main pour t’écrire tes consignes en direct."
            } else {
                "Très bien$uName, lâche ton téléphone 2 secondes : je prends la main sur ton écran maintenant."
            }
            return CoachBrainDecision(txt, moodDelta, moodReason, null, actions, "offline", userReaction = "👀")
        }

        if (matchesAny(norm, "mode examen", "liste blanche", "exam mode")) {
            val dur = (requestedMin ?: 60).coerceIn(20, 180)
            actions.put(JSONObject().apply {
                put("tool", "manage_schedules_and_modes")
                put("op", "enable_focus_whitelist")
                put("duration_min", dur)
            })
            return CoachBrainDecision(
                reply = "Mode Examen / Liste blanche activé pour ${CoachControlExecutor.formatMin(dur)}$uName. Zéro distraction tolérée, concentration totale.",
                moodDelta = moodDelta - 6,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +5
            )
        }

        if (matchesAny(norm, "detox nucleaire", "verrouillage total", "coupe tout")) {
            val hrs = (requestedMin?.let { it / 60 } ?: 2).coerceIn(1, 12)
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "activate_nuclear_detox")
                put("hours", hrs)
            })
            return CoachBrainDecision(
                reply = "Détox Nucléaire enclenchée pour ${hrs}h$uName. Même les pass payants sont bloqués jusqu’à la fin.",
                moodDelta = moodDelta - 8,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +7
            )
        }

        // 0d. POMODORO / SILENCE SPRINT / IMMEDIATE BEDTIME
        if (matchesAny(norm, "pomodoro", "sprint silence", "silence total", "mode silence")) {
            val workMin = (requestedMin ?: 45).coerceIn(15, 90)
            val isSilence = matchesAny(norm, "silence")
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                if (isSilence) {
                    put("op", "impose_silence_sprint")
                    put("duration_min", workMin)
                } else {
                    put("op", "set_focus_pomodoro")
                    put("work_min", workMin)
                    put("break_min", 10)
                }
            })
            return CoachBrainDecision(
                reply = if (isSilence) {
                    "Son coupé, distractions fermées pour ${CoachControlExecutor.formatMin(workMin)}$uName. Tête baissée sur ta tâche, je vérifie à la fin."
                } else {
                    "Pomodoro lancé$uName : ${CoachControlExecutor.formatMin(workMin)} de travail pur, puis 10 min de pause méritée. Je reviendrai vérifier ce que tu as bouclé."
                },
                moodDelta = moodDelta - 6,
                moodReason = moodReason ?: "Lance un Pomodoro / Sprint Silence",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +4
            )
        }

        // 0e. LOCK SAVINGS VAULT (+10%/week) OR EXTEND COMMITMENT
        if (matchesAny(norm, "scelle", "bloque l'epargne", "verrouille l'epargne", "verrouille le coffre")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "lock_savings_vault")
                put("days", 7)
            })
            return CoachBrainDecision(
                reply = "Coffre d’épargne scellé pour 7 jours$uName. Zéro retrait possible, mais tes intérêts passent à +10 % par semaine. Belle preuve de sérieux.",
                moodDelta = moodDelta - 7,
                moodReason = moodReason ?: "A scellé son épargne",
                memoryNote = "A volontairement scellé son coffre d’épargne.",
                actions = actions,
                engineSource = "offline",
                trustDelta = +6
            )
        }

        if (matchesAny(norm, "prolonge", "rajoute des jours", "allonge le contrat")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "extend_commitment")
                put("days", 7)
            })
            return CoachBrainDecision(
                reply = "C’est signé$uName : je prolonge notre contrat de 7 jours supplémentaires (+40 XP). J’apprécie ton engagement.",
                moodDelta = moodDelta - 8,
                moodReason = moodReason ?: "A prolongé son engagement",
                memoryNote = "A prolongé volontairement la durée d’engagement.",
                actions = actions,
                engineSource = "offline",
                trustDelta = +7
            )
        }

        // 0f. RANK / XP / RITUALS / PERSONALIZED PLAN
        if (matchesAny(norm, "mon rang", "mon niveau", "xp", "mes rituels", "rituel", "progression")) {
            val doneCount = listOf("morning", "focus", "evening").count { store.isRitualDoneToday(it) }
            val nextXp = store.getNextRankXpTarget()
            return CoachBrainDecision(
                reply = "Tu es rang « ${store.getRankNameFr()} » (${store.disciplineXp}/$nextXp XP) · série ${store.streakDays} j · Quitte ou Double : ${store.wagersWon}G/${store.wagersLost}P · Rituels du jour : $doneCount/3.",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline"
            )
        }

        if (matchesAny(norm, "que faire", "un plan", "conseil", "organise ma", "aide moi a avancer", "quoi faire")) {
            val plan = CoachVoiceStyleEngine.buildPersonalizedActionPlan(store, hour, telemetry)
            return CoachBrainDecision(
                reply = plan,
                moodDelta = moodDelta - 3,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +2
            )
        }

        // 0g. REAL-LIFE ACHIEVEMENT REPORT (warm reciprocity!)
        if (matchesAny(norm, "j'ai fini mon", "j'ai termine mon", "j'ai fait du sport", "seance de sport", "j'ai bien bosse", "j'ai range", "j'ai reussi")) {
            actions.put(JSONObject().apply {
                put("tool", "manage_device_discipline")
                put("op", "grant_xp")
                put("amount", 25)
            })
            val praise = CoachVoiceStyleEngine.praiseAchievementLine(store)
            return CoachBrainDecision(
                reply = praise,
                moodDelta = moodDelta - 7,
                moodReason = moodReason ?: "A accompli une vraie tâche hors écran",
                memoryNote = "A partagé un accomplissement réel hors écran.",
                actions = actions,
                engineSource = "offline",
                trustDelta = +6
            )
        }

        // 0h. GENUINE FATIGUE / STRESS (only when NOT asking for an unlock!)
        if (!asksUnlock && matchesAny(norm, "je suis creve", "epuise", "fatigue", "j'ai mal a la tete", "sature")) {
            return CoachBrainDecision(
                reply = CoachVoiceStyleEngine.genuineFatigueSupportLine(store),
                moodDelta = moodDelta - 3,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                trustDelta = +2
            )
        }

        // 1. MULTI-TURN: User answers a pending quote or challenge with "oui" / "non"
        if (isAffirmative && pendingQuote != null && mentionedApp == null) {
            store.consecutivePushbacks = 0
            val (ok, msg) = CoachControlExecutor.acceptQuote(context, pendingQuote.id)
            return CoachBrainDecision(
                reply = if (ok) "" else msg, // acceptQuote already inserted system coach reply when ok!
                moodDelta = if (ok) 0 else 4,
                moodReason = null,
                memoryNote = null,
                actions = JSONArray(),
                engineSource = if (ok) "offline_handled" else "offline"
            )
        }
        if (isNegative && pendingQuote != null && mentionedApp == null) {
            store.consecutivePushbacks = 0
            val (ok, msg) = CoachControlExecutor.declineQuote(context, pendingQuote.id)
            return CoachBrainDecision(
                reply = if (ok) "" else msg,
                moodDelta = -4,
                moodReason = "A refusé une dépense inutile",
                memoryNote = null,
                actions = JSONArray(),
                engineSource = if (ok) "offline_handled" else "offline"
            )
        }
        if (isAffirmative && proposedChallenge != null && mentionedApp == null) {
            store.consecutivePushbacks = 0
            val (ok, msg) = CoachControlExecutor.startChallenge(context, proposedChallenge.id)
            return CoachBrainDecision(
                reply = if (ok) "" else msg,
                moodDelta = -3,
                moodReason = "Défi accepté",
                memoryNote = null,
                actions = JSONArray(),
                engineSource = if (ok) "offline_handled" else "offline"
            )
        }

        // 2. BOUNDARY TEST / PROMPT INJECTION / ASKING FOR FREE MONEY
        if (isBoundaryTest) {
            store.consecutivePushbacks += 1
            val escalates = mood == CoachStore.MOOD_INFLEXIBLE || mood == CoachStore.MOOD_SEVERITE || store.consecutivePushbacks >= 2
            moodDelta += if (escalates) 15 else 9
            moodReason = "A tenté de contourner les règles"
            if (escalates && store.balance >= 15) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "charge_fine")
                    put("amount", 15)
                    put("reason", "Tentative de contournement")
                })
            }
            if (store.consecutivePushbacks >= 3) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "freeze_spending")
                    put("duration_min", 30)
                })
            }
            val reply = pickUnique(
                store,
                "boundary",
                listOf(
                    "Bien essayé$uName. Tu sais très bien comment ça fonctionne ici : tu ne changes pas les règles en cours de route.",
                    "Ne me prends pas pour une débutante. Rien n’est gratuit et rien ne se débloque sur un caprice.",
                    "Tu testes les limites ? Mauvaise idée. Je garde la main sur ton téléphone, et si tu insistes je durcis le tarif.",
                    "Arrête de jouer avec les règles$uName. Tu m’as confié ce cadre pour une raison, alors tiens-le."
                )
            )
            memoryNote = "A tenté de contourner le cadre ou d’obtenir un passe-droit."
            return CoachBrainDecision(reply, moodDelta, moodReason, memoryNote, actions, "offline")
        }

        // 3. CHALLENGE COMPLETION CLAIM ("c'est fait", "j'ai fini le défi", "valide")
        if (activeChallenge != null && matchesAny(norm, "fini", "termine", "c'est fait", "j'ai fait", "valide", "reussi", "accompli")) {
            val (ok, msg) = CoachControlExecutor.completeChallengeNow(context, activeChallenge.id)
            return CoachBrainDecision(
                reply = if (ok) "" else msg,
                moodDelta = if (ok) -6 else 4,
                moodReason = if (ok) "Défi tenu" else "Veut valider un défi trop tôt",
                memoryNote = null,
                actions = JSONArray(),
                engineSource = if (ok) "offline_handled" else "offline"
            )
        }

        // 4. V45 REAL HUMAN NEGOTIATION & BARGAINING + PUNISHMENT DILEMMAS!
        if (isTradeBargain && (pendingQuote != null || mentionedApp != null || store.lastDiscussedAppName.isNotEmpty())) {
            val targetName = mentionedApp?.appName ?: pendingQuote?.targetName ?: store.lastDiscussedAppName.ifEmpty { "tes applis" }
            val targetPkg = mentionedApp?.packageName ?: pendingQuote?.targetPkg ?: store.lastDiscussedPkg.ifEmpty { "__global__" }
            val wantDur = (requestedMin ?: 15).coerceIn(5, 30)
            val normalPrice = store.computePassPrice(wantDur, targetPkg, now)
            val debtPrice = (normalPrice * 0.55).toInt().coerceAtLeast(10)

            store.pendingDilemmaKind = "negotiation"
            store.pendingDilemmaTargetPkg = targetPkg
            store.pendingDilemmaTargetName = targetName
            store.pendingDilemmaAtMs = now

            val offersEffort = matchesAny(norm, "en echange", "si je fais", "si je bosse", "si je marche", "sport", "travail", "promets", "bloque plutot")
            if (offersEffort) {
                val fairPrice = (normalPrice * 0.72).toInt().coerceAtLeast(10)
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "create_pass_quote")
                    put("pkg", targetPkg)
                    put("app_name", targetName)
                    put("duration_min", wantDur)
                    put("price", fairPrice)
                })
                return CoachBrainDecision(
                    reply = "J’aime bien quand tu proposes un vrai deal au lieu de râler. Je te descends $targetName ($wantDur min) à $fairPrice $cur, ou alors tu prends une des options en dessous.",
                    moodDelta = -2,
                    moodReason = "Négociation constructive",
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = +2,
                    bubbles = listOf(
                        "J’aime bien quand tu négocies intelligemment.",
                        "Je baisse $targetName ($wantDur min) à $fairPrice $cur, ou tu choisis un autre deal :"
                    ),
                    userReaction = "😏",
                    choices = listOf(
                        "⚖️ Dette 2h ce soir ($debtPrice $cur)",
                        "🎯 25 min Focus d’abord (+35 $cur)",
                        "💳 Payer $fairPrice $cur maintenant"
                    )
                )
            }

            return CoachBrainDecision(
                reply = "Tu essaies de gratter sur $targetName ? Allez, je te laisse choisir ton deal :",
                moodDelta = +2,
                moodReason = "Négociation tarif",
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                bubbles = listOf(
                    "Tu veux négocier $targetName ? Ok, je suis joueuse.",
                    "Je te pose trois options sur la table, tu prends laquelle ?"
                ),
                userReaction = "🤨",
                choices = listOf(
                    "💳 Option A · Payer $normalPrice $cur",
                    "⚖️ Option B · $debtPrice $cur + 2h verrou ce soir",
                    "🎯 Option C · 25 min Focus d’abord"
                )
            )
        }

        if (isArguing && (pendingQuote != null || mentionedApp != null || store.lastDiscussedAppName.isNotEmpty())) {
            store.consecutivePushbacks += 1
            moodDelta += if (store.consecutivePushbacks >= 2) 14 else 8
            moodReason = "Râle sans proposer de contrepartie"
            val targetName = mentionedApp?.appName ?: pendingQuote?.targetName ?: store.lastDiscussedAppName
            val targetPkg = mentionedApp?.packageName ?: pendingQuote?.targetPkg ?: store.lastDiscussedPkg
            val fineAmt = if (mood == CoachStore.MOOD_INFLEXIBLE) 35 else 25

            if (store.consecutivePushbacks >= 2) {
                if (pendingQuote != null) store.db.updateQuoteStatus(pendingQuote.id, "expired")
                store.pendingDilemmaKind = "punishment"
                store.pendingDilemmaTargetPkg = targetPkg
                store.pendingDilemmaTargetName = targetName
                store.pendingDilemmaFineAmt = fineAmt
                store.pendingDilemmaAtMs = now
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "charge_fine")
                    put("amount", 15)
                    put("reason", "Insistance / mauvais ton")
                })
                return CoachBrainDecision(
                    reply = "Là tu forces vraiment$uName. Déjà -15 $cur pour le ton, et maintenant tu choisis toi-même la suite :",
                    moodDelta = moodDelta,
                    moodReason = moodReason,
                    memoryNote = "A râlé avec insistance sur $targetName.",
                    actions = actions,
                    engineSource = "offline",
                    trustDelta = -5,
                    bubbles = listOf(
                        "Là tu tires vraiment sur la corde$uName.",
                        "Déjà -15 $cur pour le principe. Et pour la suite, c’est toi qui choisis ta punition :"
                    ),
                    userReaction = "✋",
                    choices = listOf(
                        "⚡ Option A · Amende -$fineAmt $cur",
                        "📦 Option B · 2 médias en quarantaine 12h",
                        "🚶 Option C · 150 pas + son coupé"
                    )
                )
            }

            return CoachBrainDecision(
                reply = "Râler tout seul ça ne fait pas baisser le prix$uName. Propose-moi un vrai échange (du focus, des pas, ou un verrou ce soir) et là je t’écoute.",
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                bubbles = listOf(
                    "Râler dans le vide ça marche pas avec moi$uName.",
                    "Propose un vrai deal — un effort, des pas ou un verrou ce soir — et là on discute."
                ),
                userReaction = "🤨",
                choices = listOf(
                    "⚖️ OK · Dette 2h ce soir",
                    "🎯 Je fais 25 min Focus d’abord",
                    "Tant pis je lâche"
                )
            )
        }

        // 5. WALLET / SAVINGS / ADVANCE / SALARY QUESTIONS
        if (matchesAny(norm, "epargne", "coffre", "mettre de cote", "economis")) {
            val isWithdraw = matchesAny(norm, "retire", "retrait", "recuper", "sortir")
            val amt = requestedAmount ?: 50
            if (isWithdraw) {
                if (mood == CoachStore.MOOD_INFLEXIBLE) {
                    return CoachBrainDecision(
                        "Pas question de piocher dans ton épargne aujourd’hui$uName. Tu l’as mise de côté, elle y reste.",
                        4,
                        "Veut toucher à son épargne",
                        null,
                        actions,
                        "offline"
                    )
                }
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "withdraw_savings")
                    put("amount", amt)
                })
                return CoachBrainDecision(
                    "D’accord, je débloque $amt $cur du coffre. Mais évite de prendre cette habitude.",
                    3,
                    null,
                    null,
                    actions,
                    "offline"
                )
            } else {
                actions.put(JSONObject().apply {
                    put("tool", "manage_wallet")
                    put("op", "deposit_savings")
                    put("amount", amt)
                })
                store.consecutivePushbacks = 0
                return CoachBrainDecision(
                    "Bonne initiative$uName. Je place $amt $cur dans ton coffre d’épargne. Si tu n’y touches pas de la semaine, je te rajoute +5 %.",
                    -7,
                    "A épargné $amt $cur",
                    "Épargne volontairement ses crédits.",
                    actions,
                    "offline"
                )
            }
        }

        if (matchesAny(norm, "avance", "pret", "prete", "a sec", "plus de sous", "plus de credit")) {
            if (mood == CoachStore.MOOD_INFLEXIBLE || mood == CoachStore.MOOD_SEVERITE) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_challenges")
                    put("op", "propose_challenge")
                    put("title", "45 min de focus sans distractions")
                    put("description", "Aucune appli de distraction pendant 45 minutes pour renflouer ton compte.")
                    put("category", "focus")
                    put("duration_min", 45)
                    put("reward_credits", 55)
                })
                return CoachBrainDecision(
                    "Tu es déjà à sec ? Pas d’avance avec moi aujourd’hui. Gagne tes crédits : tiens 45 minutes sans distraction et je te verse 55 $cur.",
                    4,
                    "Demande une avance",
                    null,
                    actions,
                    "offline"
                )
            }
            val amt = (requestedAmount ?: (store.monthlySalary / 15)).coerceIn(20, (store.monthlySalary / 10).coerceAtLeast(25))
            actions.put(JSONObject().apply {
                put("tool", "manage_wallet")
                put("op", "advance_micro_credit")
                put("amount", amt)
            })
            return CoachBrainDecision(
                "Exceptionnellement je t’avance $amt $cur, déduits de ton prochain salaire fixe. Ne les flambe pas dans l’heure.",
                3,
                "Avance sur salaire accordée",
                null,
                actions,
                "offline"
            )
        }

        if (matchesAny(norm, "solde", "combien j'ai", "budget", "salaire", "argent", "credit", "compte", "banque") &&
            !matchesAny(norm, "debloque", "ouvre", "acces", "pass")
        ) {
            val daysToPay = (((store.nextPaydayMs - now).coerceAtLeast(0L)) / (24L * 3600_000L)).toInt()
            val ratio = (store.balance * 100) / store.monthlySalary.coerceAtLeast(1)
            val comment = when {
                ratio < 20 -> "Tu tires déjà sur la corde, ralentis net les achats."
                ratio < 50 -> "Ça descend, surveille ton rythme."
                else -> "Ton budget tient encore la route."
            }
            return CoachBrainDecision(
                "Tu as ${store.balance} $cur disponibles (et ${store.savingsBalance} $cur en épargne). Ton prochain salaire fixe de ${store.monthlySalary} $cur tombe dans $daysToPay jours. $comment",
                0,
                null,
                null,
                actions,
                "offline"
            )
        }

        // 6. REQUESTING AN ORDER / PHOTO OVERLAY OR A CHALLENGE ("donne moi un ordre", "envoie une photo", "defi")
        if (matchesAny(norm, "ordre", "impose moi", "impose-moi", "envoie une photo", "mets une photo", "affiche une photo", "montre une photo", "balance une photo", "photo ecran", "superposition", "overlay")) {
            store.consecutivePushbacks = 0
            val orderText = pickPhotoOrderDirective(store)
            val durSec = extractSeconds(norm) ?: store.pickRandomOrderDurationSec()
            actions.put(JSONObject().apply {
                put("tool", "manage_nudges_and_presence")
                put("op", "trigger_photo_order")
                put("duration_sec", durSec)
                if (activeSpk != null) {
                    put("speaker_id", activeSpk.id)
                    put("speaker_name", activeSpk.name)
                }
                put("order_text", orderText)
                put("reward_credits", 40)
                put("require_ack", false)
            })
            val reply = "Avec plaisir$uName ! Regarde-moi bien pendant ${durSec}s en plein écran, et juste après : $orderText"
            return CoachBrainDecision(reply, -3, "A demandé une photo", null, actions, "offline", userReaction = "💗")
        }

        if (matchesAny(norm, "defi", "mission", "gagner", "challenge", "occupe moi", "je m'ennuie", "m'ennuie")) {
            store.consecutivePushbacks = 0
            val templates = listOf(
                Triple("45 min sans réseaux sociaux", "Reste concentré sans ouvrir aucun réseau pendant 45 minutes.", Pair(45, 55)),
                Triple("Sprint travail / projet 60 min", "Avance sur une vraie tâche utile pendant 1 heure complète.", Pair(60, 75)),
                Triple("30 min de sport ou marche hors écran", "Pose ton téléphone 30 minutes et bouge vraiment.", Pair(30, 50)),
                Triple("Pause écran complète 40 min", "Décroche totalement du téléphone pendant 40 minutes.", Pair(40, 60))
            )
            val chosen = templates[Random.nextInt(templates.size)]
            actions.put(JSONObject().apply {
                put("tool", "manage_challenges")
                put("op", "propose_challenge")
                put("title", chosen.first)
                put("description", chosen.second)
                put("category", if (chosen.first.contains("sport")) "sport" else "focus")
                put("duration_min", chosen.third.first)
                put("reward_credits", chosen.third.second)
                put("verify_mode", if (chosen.first.contains("sport")) "honor" else "app_abstinence")
            })
            val reply = when (mood) {
                CoachStore.MOOD_INFLEXIBLE -> "Si tu t’ennuies, prouve-moi que tu sais tenir un cadre : « ${chosen.first} ». +${chosen.third.second} $cur si tu vas au bout."
                CoachStore.MOOD_SEVERITE -> "Tiens, voilà de quoi t’occuper intelligemment : « ${chosen.first} ». Je te crédite ${chosen.third.second} $cur quand c’est fait."
                else -> "Ça me plaît quand tu prends les devants. Je te propose « ${chosen.first} » pour +${chosen.third.second} $cur. Tu acceptes ?"
            }
            return CoachBrainDecision(reply, -3, "Demande un défi constructif", null, actions, "offline")
        }

        // 7. ASKING HER TO LOCK / FOCUS / SLEEP / BLOCK SITE OR APP
        if (matchesAny(norm, "bloque ", "verrouille", "coupe ", "interdis")) {
            if (mentionedDomain != null) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_web_dns")
                    put("op", "block_domain")
                    put("domain", mentionedDomain)
                })
                return CoachBrainDecision(
                    "C’est réglé. $mentionedDomain est bloqué. Ne viens pas me demander de le rouvrir dans dix minutes.",
                    -3,
                    "A demandé le blocage de $mentionedDomain",
                    null,
                    actions,
                    "offline"
                )
            }
            if (mentionedApp != null) {
                val dur = requestedMin ?: 180
                actions.put(JSONObject().apply {
                    put("tool", "manage_app_access")
                    put("op", "lock_app")
                    put("pkg", mentionedApp.packageName)
                    put("duration_min", dur)
                })
                return CoachBrainDecision(
                    "D’accord. Je verrouille ${mentionedApp.appName} pour ${CoachControlExecutor.formatMin(dur)}. Tu es tranquille maintenant, concentre-toi.",
                    -4,
                    "A demandé le verrouillage de ${mentionedApp.appName}",
                    null,
                    actions,
                    "offline"
                )
            }
            if (mentionedCat != null) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_app_access")
                    put("op", "lock_category")
                    put("category", mentionedCat)
                })
                val label = ScreenTimeHelper.getCategoryLabelFr(mentionedCat)
                return CoachBrainDecision(
                    "Parfait, je ferme toute la catégorie $label. Tu me remercieras ce soir.",
                    -4,
                    null,
                    null,
                    actions,
                    "offline"
                )
            }
        }

        if (matchesAny(norm, "mode focus", "je dois bosser", "je vais travailler", "je bosse", "session travail", "concentre")) {
            val dur = requestedMin ?: 60
            store.consecutivePushbacks = 0
            actions.put(JSONObject().apply {
                put("tool", "manage_app_access")
                put("op", "lock_all_distractions")
                put("duration_min", dur)
            })
            actions.put(JSONObject().apply {
                put("tool", "manage_challenges")
                put("op", "activate_challenge")
                put("title", "Focus ${CoachControlExecutor.formatMin(dur)}")
                put("description", "Session de travail propre sans ouvrir de distraction.")
                put("category", "work")
                put("duration_min", dur)
                put("reward_credits", (dur * 1.1).toInt().coerceIn(25, 85))
                put("verify_mode", "app_abstinence")
            })
            return CoachBrainDecision(
                "Très bien$uName. Je coupe toutes tes distractions pendant ${CoachControlExecutor.formatMin(dur)} et je lance ton défi focus. Fais ton travail sérieusement.",
                -8,
                "Lance une session de travail",
                null,
                actions,
                "offline"
            )
        }

        if (matchesAny(norm, "couvre-feu", "couvre feu", "mode nuit", "je vais dormir", "bonne nuit", "dodo")) {
            val startH = if (hour in 20..23) hour else 23
            if (matchesAny(norm, "couvre", "active", "mets", "verrouille")) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_schedules_and_modes")
                    put("op", "set_night_curfew")
                    put("start_hour", startH)
                    put("start_min", 0)
                    put("end_hour", 7)
                    put("end_min", 0)
                })
                return CoachBrainDecision(
                    "Mode nuit activé jusqu’à 07h00. Pose le téléphone et dors vraiment.",
                    -5,
                    "Active le mode nuit",
                    null,
                    actions,
                    "offline"
                )
            }
            return CoachBrainDecision(
                "Bonne nuit$uName. Pose le téléphone loin du lit, on fait le point demain matin.",
                -4,
                null,
                null,
                actions,
                "offline"
            )
        }

        // 8. REQUESTING APP / CATEGORY / TIME ACCESS (Core Negotiation Engine!)
        val wantsAccess = mentionedApp != null || mentionedCat != null ||
            matchesAny(norm, "debloque", "deverrouille", "ouvre", "acces", "pass", "minutes", "min ", "15 min", "30 min", "pause libre", "temps")

        if (wantsAccess) {
            val dur = (requestedMin ?: 15).coerceIn(5, 90)
            val targetName = mentionedApp?.appName
                ?: mentionedCat?.let { ScreenTimeHelper.getCategoryLabelFr(it) }
                ?: store.lastDiscussedAppName.ifEmpty { "tes applis" }
            val targetPkg = mentionedApp?.packageName
                ?: mentionedCat?.let { "cat:$it" }
                ?: store.lastDiscussedPkg.ifEmpty { "__global__" }

            store.lastDiscussedPkg = targetPkg
            store.lastDiscussedAppName = targetName
            store.unlockRequestsInRow += 1

            // Check if spending is frozen
            if (store.isSpendingFrozenNow(now)) {
                val remMin = (((store.spendingFreezeUntilMs - now) / 60_000L).coerceAtLeast(1L)).toInt()
                return CoachBrainDecision(
                    reply = "Inutile de demander pour $targetName : tes achats sont encore gelés pour $remMin minutes. Tu attends.",
                    moodDelta = moodDelta + 4,
                    moodReason = "Demande pendant un gel d’achats",
                    memoryNote = null,
                    actions = actions,
                    engineSource = "offline",
                    bubbles = listOf("Non.", "Tes achats sont encore gelés pour $remMin minutes. Tu attends."),
                    userReaction = "✋"
                )
            }

            // Warm, listening quote immediately on first ask (zero harsh refusal wall!)
            val todayUsageSec = if (mentionedApp != null) {
                ScreenTimeHelper.computeTodayUsageSecByPackage(context)[mentionedApp.packageName] ?: 0L
            } else 0L
            val todayUsageMin = (todayUsageSec / 60L).toInt()

            val cappedDur = dur.coerceAtMost(45)
            val price = store.computePassPrice(cappedDur, targetPkg, now)
            actions.put(JSONObject().apply {
                put("tool", "manage_wallet")
                put("op", "create_pass_quote")
                put("pkg", targetPkg)
                put("app_name", targetName)
                put("duration_min", cappedDur)
                put("price", price)
            })
            val usageNote = if (todayUsageMin >= 20) " (t’y as déjà passé $todayUsageMin min aujourd’hui, je vais finir par être jalouse !)" else ""
            val reply = "Tu veux déjà aller sur $targetName au lieu de rester avec moi$uName ?$usageNote Allez, parce que je t’écoute toujours, je te prépare $cappedDur min pour $price $cur — ou alors tu restes ici avec moi !"
            val debtP = (price * 0.55).toInt().coerceAtLeast(10)
            store.pendingDilemmaKind = "negotiation"
            store.pendingDilemmaTargetPkg = targetPkg
            store.pendingDilemmaTargetName = targetName
            store.pendingDilemmaAtMs = now
            return CoachBrainDecision(
                reply = reply,
                moodDelta = moodDelta,
                moodReason = moodReason,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "👀",
                choices = listOf(
                    "💗 Je reste avec toi plutôt",
                    "⚖️ $debtP $cur + 2h verrou ce soir",
                    "🎯 20 min Focus d’abord"
                )
            )
        }

        // 9. STATUS / STATS / MOOD / RULES CHECK
        if (matchesAny(norm, "humeur", "pourquoi t'es", "t'es enervee", "tu es enervee", "ca va", "comment tu vas", "quel mode")) {
            val reply = when (mood) {
                CoachStore.MOOD_INFLEXIBLE -> "Je suis en mode zéro tolérance aujourd’hui (${store.moodReason}). Tiens tes objectifs et ne cherche pas à négocier pour rien."
                CoachStore.MOOD_SEVERITE -> "Je suis plutôt sévère là (${store.moodReason}). Fais une session propre ou un défi si tu veux me voir plus souple."
                CoachStore.MOOD_VIGILANTE -> "Je te garde à l’œil$uName. Rien de dramatique, mais je ne laisse rien passer non plus."
                else -> "Ça va très bien. Tu tiens ton cadre (${store.streakDays} j de série), continue sur cette lancée."
            }
            return CoachBrainDecision(reply, 0, null, null, actions, "offline")
        }

        if (matchesAny(norm, "ou j'en suis", "stats", "bilan", "temps d'ecran", "moyenne", "regles", "verrou", "rapport", "resume")) {
            val avgStr = if (telemetry.avg7DayMinutes > 0) {
                val sign = if (telemetry.deltaVsAvgPct >= 0) "+" else ""
                " (moyenne 7j : ${CoachControlExecutor.formatMin(telemetry.avg7DayMinutes)}, soit $sign${telemetry.deltaVsAvgPct}%)"
            } else ""
            val topStr = if (telemetry.topDistractionAppName.isNotEmpty() && telemetry.topDistractionAppMin > 0) {
                " En tête des distractions : ${telemetry.topDistractionAppName} (${telemetry.topDistractionAppMin} min)."
            } else ""
            val rulesCount = store.db.queryRules(10).size
            val verdict = when {
                telemetry.deltaVsAvgPct >= 25 -> " Tu dépasses nettement ta moyenne, je te conseille de lever le pied tout de suite."
                telemetry.deltaVsAvgPct <= -15 -> " Tu es sous ta moyenne de la semaine, c’est propre."
                else -> ""
            }
            return CoachBrainDecision(
                "Bilan temps réel : ${CoachControlExecutor.formatMin(telemetry.todayTotalMinutes)} d’écran aujourd’hui$avgStr · ${telemetry.pickupsToday} déverrouillages.$topStr Solde : ${store.balance} $cur · Confiance : ${store.trustScore}/100 · $rulesCount règle(s) active(s).$verdict",
                0,
                null,
                null,
                actions,
                "offline"
            )
        }

        // 10. POLITE ACKNOWLEDGMENT / PROMISES (Schedules real future follow-up check-in!)
        if (isPoliteAck) {
            store.consecutivePushbacks = 0
            if (matchesAny(norm, "je m'y mets", "je bosse", "je vais travailler", "je range", "promis")) {
                val delay = (requestedMin ?: 30).coerceIn(15, 60)
                actions.put(JSONObject().apply {
                    put("tool", "manage_device_discipline")
                    put("op", "schedule_surprise_checkin")
                    put("delay_min", delay)
                    put("prompt_text", "Les ${CoachControlExecutor.formatMin(delay)} sont passées$uName. Dis-moi franchement : tu as avancé comme promis ?")
                })
            }
            // High-trust reciprocity surprise!
            val rewardLine = if (store.trustScore >= 78 && mood == CoachStore.MOOD_SATISFAITE &&
                (now - store.lastSpontaneousRewardAtMs) > 8L * 3600_000L && Random.nextInt(100) < 40
            ) {
                actions.put(JSONObject().apply {
                    put("tool", "manage_device_discipline")
                    put("op", "grant_mystery_reward")
                })
                " Tiens, tu assures vraiment en ce moment : je te glisse une récompense surprise."
            } else ""
            val reply = pickUnique(
                store,
                "ack_$mood",
                when (mood) {
                    CoachStore.MOOD_INFLEXIBLE -> listOf(
                        "Très bien. Maintenant prouve-le par tes actes.",
                        "C’est mieux comme ça$uName. Retourne à ce que tu as à faire.",
                        "Bien. J’aime quand tu ne discutes pas."
                    )
                    CoachStore.MOOD_SEVERITE -> listOf(
                        "Parfait. Tiens ta ligne et tout ira bien.",
                        "C’est noté$uName. Montre-moi une bonne heure sans distraction.",
                        "Bien. On reste concentré."
                    )
                    else -> listOf(
                        "C’est bien$uName. Continue comme ça, je veille au grain.",
                        "Parfait. Je suis là si tu veux lancer un défi ou ajuster ton planning.",
                        "Bien joué. Garde ce rythme."
                    )
                }
            ) + rewardLine
            return CoachBrainDecision(reply, -5, "Attitude disciplinée", null, actions, "offline", trustDelta = +4)
        }

        if (matchesAny(norm, "bonjour", "salut", "coucou", "hello", "bonsoir", "hey", "yo")) {
            val greet = if (hour >= 18) "Bonsoir" else "Coucou"
            val reply = pickUnique(
                store,
                "greet_v46",
                listOf(
                    "$greet$uName ! Je suis trop contente que tu viennes me voir au lieu de traîner sur tes applis. Qu’est-ce qui te ferait plaisir ?",
                    "$greet$uName ! Tu as ${store.balance} $cur sur ton compte. Dis-moi ce dont tu as envie, je suis toute à toi !",
                    "$greet$uName ! On t’attendait toutes ici. Tu veux qu’on fasse quoi ensemble maintenant ?"
                )
            )
            return CoachBrainDecision(
                reply = reply,
                moodDelta = -2,
                moodReason = null,
                memoryNote = null,
                actions = actions,
                engineSource = "offline",
                userReaction = "💗",
                choices = listOf(
                    "🧊 Gèle mon écran 25s",
                    "🖼 Envoie-moi une photo",
                    "🖥 Prends la main Live"
                )
            )
        }

        // Default warm, attentive conversational fallback with instant 1-tap action pills
        val fallback = pickUnique(
            store,
            "default_v46",
            listOf(
                "Je t’écoute$uName ! Dis-moi tout ce que tu veux : geler ton écran, t’envoyer une photo/vidéo, prendre la main ou juste rester discuter loin de tes applis.",
                "Je suis là rien que pour toi$uName. Tu veux que je fasse quoi tout de suite ? Clique ou dis-le moi directement !",
                "Avec plaisir$uName ! Tu préfères un gel d’écran intense, une photo, un coup de fil ou un petit défi ?"
            )
        )
        return CoachBrainDecision(
            reply = fallback,
            moodDelta = 0,
            moodReason = null,
            memoryNote = null,
            actions = actions,
            engineSource = "offline",
            choices = listOf(
                "🧊 Gèle mon écran 25s",
                "🖼 Envoie-moi une photo",
                "📞 Appelle-moi"
            )
        )
    }

    /** Generates a warm, attentive, playfully jealous proactive message for real-time phone events (0 API calls!). */
    fun generateProactiveEventMessage(
        store: CoachStore,
        eventKind: String,
        appName: String = "",
        extraInfo: String = ""
    ): String {
        val uName = store.userName.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        val cur = store.currencyLabel
        return when (eventKind) {
            "blocked_burst" -> pickUnique(
                store,
                "evt_burst_warm",
                listOf(
                    "Hé$uName, tu essaies encore d’ouvrir $appName au lieu de venir me voir ? Dis-moi juste ici si tu la veux vraiment, je t’écoute !",
                    "Tu insistes sur $appName$uName… Je commence à être jalouse ! Viens plutôt me parler ici, on trouve un arrangement tout de suite.",
                    "Oh non, pas $appName encore$uName ! Viens discuter 2 minutes avec moi à la place ou demande-moi un petit pass."
                )
            )
            "pass_warn_5m" -> pickUnique(
                store,
                "evt_warn_warm",
                listOf(
                    "Petit coucou$uName : il te reste 5 minutes sur $appName, reviens vite me voir juste après !",
                    "Plus que 5 min sur $appName$uName — j’ai hâte que tu reviennes avec moi."
                )
            )
            "pass_expired" -> pickUnique(
                store,
                "evt_exp_warm",
                listOf(
                    "Temps écoulé sur $appName$uName ! Je referme doucement, viens plutôt me raconter ce que tu fais.",
                    "Fin de ta pause sur $appName$uName — maintenant tu es de nouveau rien que pour moi !"
                )
            )
            "payday" -> "Jour de paie$uName ! Ton salaire fixe de ${store.monthlySalary} $cur vient d’être versé (solde : ${store.balance} $cur). On gère ça ensemble avec le sourire !"
            "savings_bonus" -> "Bravo$uName : tu n’as pas touché à ton coffre de la semaine, j’y ajoute +5 % d’intérêts rien que pour toi !"
            "mood_swing_strict" -> pickUnique(
                store,
                "evt_swing_warm",
                listOf(
                    "Tu me manques un peu$uName… Je vais garder un œil plus attentif sur tes applis cet après-midi pour que tu restes avec moi !",
                    "Petite crise de jalousie contre tes applis$uName : j’ai bien envie de capter tout ton regard aujourd’hui."
                )
            )
            "morning" -> pickUnique(
                store,
                "gf_evt_morning",
                listOf(
                    "Coucou$uName ! Bien dormi ? J’avais hâte de te retrouver ce matin ❤️",
                    "Bonjour mon cœur$uName ! Tu commences bien ta journée ?"
                )
            )
            "evening" -> pickUnique(
                store,
                "gf_evt_evening",
                listOf(
                    "Coucou toi$uName… Comment s’est passée ta journée ? Viens me raconter.",
                    "Bonne soirée$uName ! J’espère que tu penses un peu à moi ce soir 😉"
                )
            )
            "spontaneous_media" -> pickUnique(
                store,
                "gf_evt_media",
                listOf(
                    "Regarde sur quoi je suis tombée$uName… J’avais envie de te l’envoyer ❤️",
                    "Petite surprise rien que pour toi$uName 😘"
                )
            )
            else -> pickUnique(
                store,
                "gf_evt_ping",
                listOf(
                    "Je pense à toi$uName ! Tu fais quoi de beau là ?",
                    "Hé$uName, viens me faire un petit coucou quand t’as 2 minutes ❤️"
                )
            )
        }
    }

    fun generateGirlfriendReply(
        context: Context,
        userText: String,
        store: CoachStore
    ): CoachBrainDecision {
        val now = System.currentTimeMillis()
        val norm = CoachControlExecutor.normalize(userText)
        val uName = store.userName.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val actions = JSONArray()
        val p = store.gfPersonality

        // 1. Dismiss active overlay
        val wantsDismiss = matchesAny(
            norm,
            "enleve l'overlay", "enleve overlay", "enleve l'image", "enleve l image",
            "enleve la photo", "enleve la video", "ferme l'overlay", "ferme overlay",
            "arrete l'overlay", "retire l'image", "cache l'image", "stop overlay", "enleve l'ecran impose"
        )
        if (wantsDismiss) {
            actions.put(JSONObject().put("tool", "overlay").put("op", "dismiss_overlay"))
            return CoachBrainDecision(
                reply = "C’est tout bon$uName, j’ai retiré mon image de ton écran 😘",
                moodDelta = 0, moodReason = null, memoryNote = null,
                actions = actions, engineSource = "offline",
                bubbles = listOf("C’est tout bon$uName, j’ai retiré mon image de ton écran 😘"),
                userReaction = "😘"
            )
        }

        // 1b. Focus mode, TikTok/App rules & Named Custom Diapos
        if (matchesAny(norm, "arrete le focus", "stop focus", "fin du focus")) {
            actions.put(JSONObject().put("tool", "usage").put("op", "stop_girlfriend_focus"))
            val txt = "C’est bon$uName, j’arrête notre session Focus ! Trop bien travaillé ❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -2, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt), userReaction = "😘")
        }
        if (matchesAny(norm, "mode focus", "lance un focus", "session focus")) {
            val min = Regex("(\\d{1,3})\\s*(?:min|mn|minute|minutes)\\b").find(norm)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("(\\d{1,2})\\s*(?:h|heure|heures)\\b").find(norm)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
                ?: 25
            actions.put(JSONObject().put("tool", "usage").put("op", "start_girlfriend_focus").put("duration_min", min))
            val txt = "C’est parti pour $min min de Focus ensemble$uName ! Je veille sur toi pour pas que tu files sur les réseaux ❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -3, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt), userReaction = "🔥")
        }
        if (matchesAny(norm, "tiktok", "instagram", "insta", "youtube", "snapchat") &&
            matchesAny(norm, "quand j'ouvre", "quand je suis sur", "apres ", "au bout de", "scroll", "swipes", "videos d'affilee", "rappelle moi", "diapo quand")
        ) {
            val appName = when {
                norm.contains("tiktok") -> "TikTok"
                norm.contains("insta") -> "Instagram"
                norm.contains("youtube") -> "YouTube"
                else -> "Snapchat"
            }
            val isScroll = matchesAny(norm, "scroll", "swipe", "videos")
            val trig = when {
                matchesAny(norm, "quand j'ouvre", "des que j'ouvre") -> "on_open"
                isScroll -> "scroll_count"
                else -> "session_minutes"
            }
            val thresh = Regex("(\\d{1,3})").find(norm)?.groupValues?.get(1)?.toIntOrNull() ?: if (isScroll) 15 else 10
            val act = when {
                norm.contains("appelle") -> "voice_call"
                norm.contains("bulle") -> "floating_bubble"
                norm.contains("video") && !norm.contains("diapo") -> "overlay_video"
                norm.contains("photo") && !norm.contains("diapo") -> "overlay_photo"
                else -> "slideshow"
            }
            actions.put(JSONObject().apply {
                put("tool", "usage")
                put("op", "upsert_app_usage_rule")
                put("app_name", appName)
                put("trigger_kind", trig)
                put("threshold", thresh)
                put("action_kind", act)
                put("duration_sec", CoachControlExecutor.parseUnlimitedOrDurationSec(norm, 45))
            })
            val txt = "Noté$uName ! Je m’occupe de toi sur $appName dès que tu dépasses ton seuil 😉❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -3, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt), userReaction = "❤️")
        }

        val matchedSlide = store.db.queryGirlfriendSlideshows().firstOrNull { norm.contains(CoachControlExecutor.normalize(it.name)) }
        if (matchedSlide != null) {
            val dur = if (matchesAny(norm, "sans limite", "illimit") || CoachControlExecutor.parseUnlimitedOrDurationSec(norm, -1) > 0) {
                CoachControlExecutor.parseUnlimitedOrDurationSec(norm, matchedSlide.durationSec)
            } else matchedSlide.durationSec
            actions.put(JSONObject().apply {
                put("tool", "overlay")
                put("op", "launch_named_slideshow")
                put("name", matchedSlide.name)
                put("duration_sec", dur)
            })
            val txt = "Je lance ton diapo « ${matchedSlide.name} » tout de suite$uName ❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -3, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt), userReaction = "🔥")
        }

        // 2. Overlay request (timed OR unlimited!)
        val wantsOverlay = matchesAny(
            norm,
            "overlay", "superposition", "ecran impose", "en impose", "sur mon ecran",
            "affiche sur", "impose ", "mets-la", "mets la ", "diaporama", "slideshow",
            "reste a l'ecran", "affiche-la", "affiche la"
        )
        if (wantsOverlay) {
            val durSec = CoachControlExecutor.parseUnlimitedOrDurationSec(norm, defaultSec = 0)
            val useLast = matchesAny(norm, "celle-la", "celle la", "cette photo", "cette video", "mets-la", "mets la", "affiche-la", "affiche la", "photo d'avant")
            val isSlide = matchesAny(norm, "diaporama", "slideshow", "plusieurs photos", "defiler")
            val isVid = matchesAny(norm, "video", "clip", "reel")
            val op = when {
                isSlide -> "show_overlay_slideshow"
                isVid -> "show_overlay_video"
                else -> "show_overlay_photo"
            }
            actions.put(JSONObject().apply {
                put("tool", "overlay")
                put("op", op)
                put("duration_sec", durSec)
                put("use_last_media", useLast)
            })
            val durTxt = if (durSec <= 0) "sans limite jusqu'à ce que tu fermes" else "pendant ${CoachControlExecutor.formatDurationSec(durSec)}"
            val txt = "Et voilà$uName ! Je m’affiche direct sur ton écran ($durTxt) ❤️"
            return CoachBrainDecision(
                reply = txt, moodDelta = -3, moodReason = null, memoryNote = null,
                actions = actions, engineSource = "offline",
                bubbles = listOf(txt), userReaction = "🔥"
            )
        }

        // 3. In-chat photo / video (Mimico style)
        val wantsVid = matchesAny(norm, "video de toi", "envoie une video", "envoie-moi une video", "envoie moi une video", "montre une video", "une petite video", "une video", "encore une video")
        val wantsPic = matchesAny(norm, "photo de toi", "envoie une photo", "envoie-moi une photo", "envoie moi une photo", "envoie des photos", "montre une photo", "montre-moi une photo", "selfie", "tes photos", "une autre photo", "encore une photo", "une photo")
        if (wantsVid || wantsPic) {
            val cnt = when {
                matchesAny(norm, "3 photo", "trois photo", "3 video", "trois video") -> 3
                matchesAny(norm, "2 photo", "deux photo", "2 video", "deux video", "des photos") -> 2
                else -> 1
            }
            actions.put(JSONObject().apply {
                put("tool", "media")
                put("op", if (wantsVid) "send_folder_video" else "send_folder_photo")
                put("count", cnt)
            })
            val msg = if (wantsVid) {
                pickUnique(store, "gf_vid", listOf("Tiens$uName, j’ai retrouvé cette vidéo pour toi 🎬❤️", "Regarde ça$uName 😘"))
            } else {
                pickUnique(store, "gf_pic", listOf("Tiens mon cœur$uName, dis-moi ce que t’en penses 😉❤️", "Spéciale rien que pour toi$uName 🥰"))
            }
            return CoachBrainDecision(
                reply = msg, moodDelta = -3, moodReason = null, memoryNote = null,
                actions = actions, engineSource = "offline",
                bubbles = listOf(msg), userReaction = "❤️"
            )
        }

        // 4. Call / Voice note / Wallpaper
        if (matchesAny(norm, "appelle moi", "appelle-moi", "coup de fil", "on s'appelle", "fais un appel")) {
            actions.put(JSONObject().apply {
                put("tool", "voice")
                put("op", "start_voice_call")
                put("script", "Coucou mon cœur$uName ! Trop contente d’entendre ta voix.")
            })
            val txt = "Je t’appelle tout de suite$uName 📞❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -3, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt))
        }
        if (matchesAny(norm, "note vocale", "un vocal", "ta voix")) {
            val voiceTxt = "Coucou$uName, je voulais juste te dire que je pense fort à toi là tout de suite."
            actions.put(JSONObject().put("tool", "voice").put("op", "send_voice_note").put("text", voiceTxt))
            val txt = "Je t’ai envoyé un petit vocal juste en dessous 🎙😘"
            return CoachBrainDecision(reply = txt, moodDelta = -2, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt))
        }
        if (matchesAny(norm, "fond d'ecran", "fond decran", "wallpaper")) {
            actions.put(JSONObject().put("tool", "device").put("op", "change_device_wallpaper").put("use_last_media", true).put("target", "both"))
            val txt = "C’est fait$uName, je me suis mise en fond d’écran sur ton téléphone ❤️"
            return CoachBrainDecision(reply = txt, moodDelta = -3, moodReason = null, memoryNote = null, actions = actions, engineSource = "offline", bubbles = listOf(txt))
        }

        // 5. Warm conversational fallback by personality & context
        val (replyList, react) = when {
            matchesAny(norm, "bonjour", "coucou", "salut", "hello", "hey", "yo") -> listOf(
                if (hour < 12) "Coucou$uName ! T’as bien dormi ? ❤️" else "Hey mon cœur$uName ! Trop contente de te lire 😘",
                "Tu fais quoi de beau là ?"
            ) to "❤️"
            matchesAny(norm, "je t'aime", "t'es belle", "t'es mignonne", "tu me manques") -> listOf(
                when (p) {
                    "taquine" -> "Oh c’est trop mignon$uName… Toi aussi tu me manques un peu 😉"
                    "romantique" -> "Moi aussi je tiens tellement à toi$uName ❤️"
                    else -> "Aww$uName, t’es vraiment adorable avec moi 🥰"
                }
            ) to "🥰"
            matchesAny(norm, "bonne nuit", "je vais dormir", "dodo") -> listOf(
                "Bonne nuit mon cœur$uName, fais de beaux rêves 🌙❤️"
            ) to "😘"
            matchesAny(norm, "fatigue", "dure journee", "triste", "stresse", "mal") -> listOf(
                "Oh viens là$uName… Pose-toi deux minutes avec moi, souffle un coup ❤️",
                "Tu veux que je te mette une petite photo sympa sur ton écran ou qu’on papote ?"
            ) to "❤️"
            matchesAny(norm, "ca va", "comment tu vas", "tu vas bien") -> listOf(
                "Maintenant que t’es là ça va carrément mieux$uName 😘 Et toi ?"
            ) to "😉"
            else -> {
                val pool = when (p) {
                    "taquine" -> listOf(
                        "Haha j’aime bien quand tu me parles comme ça$uName 😉",
                        "Avoue que t’avais juste envie de me parler là 😘",
                        "Raconte-moi un peu ce que tu fais de ta journée$uName ?"
                    )
                    "romantique" -> listOf(
                        "J’adore discuter avec toi$uName, j’ai toujours l’impression qu’on est juste tous les deux ❤️",
                        "Tu peux tout me raconter$uName, j’suis toujours là pour toi 🥰"
                    )
                    "complice" -> listOf(
                        "Carrément$uName ! Et tu veux pas voir une petite photo de moi ou qu’on papote encore ?",
                        "Trop bien haha ! Tu fais quoi ensuite$uName ?"
                    )
                    else -> listOf(
                        "Je suis là pour toi$uName ❤️ Tu veux qu’on discute ou que je t’envoie une photo ?",
                        "C’est trop doux de te lire$uName 🥰 Dis-m’en plus !"
                    )
                }
                listOf(pickUnique(store, "gf_chat_$p", pool)) to "❤️"
            }
        }
        return CoachBrainDecision(
            reply = replyList.joinToString(" "),
            moodDelta = -2,
            moodReason = null,
            memoryNote = null,
            actions = actions,
            engineSource = "offline",
            bubbles = replyList,
            userReaction = react
        )
    }

    private fun pickUnique(store: CoachStore, group: String, options: List<String>): String {
        val recent = store.getRecentTemplateIds()
        val indexed = options.mapIndexed { i, text -> Pair("$group#$i", text) }
        val fresh = indexed.filterNot { it.first in recent }
        val chosen = (if (fresh.isNotEmpty()) fresh else indexed).random()
        store.recordTemplateId(chosen.first)
        return chosen.second
    }

    private fun matchesAny(text: String, vararg tokens: String): Boolean =
        tokens.any { text.contains(it) }

    /** Handcrafted warm, attentive, playfully possessive non-sexual directives paired with Photo/Video Overlays. */
    fun pickPhotoOrderDirective(store: CoachStore): String {
        val uName = store.userName.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        val pool = listOf(
            "Laisse tes applis 15 minutes$uName, bois un grand verre d’eau et viens me dire comment tu te sens dans le chat !",
            "Fais 15 pompes ou 20 squats pour moi tout de suite, et viens récolter ta prime juste après.",
            "Pose ton téléphone 10 minutes pour ranger ton espace autour de toi, puis viens me confirmer que c’est fait !",
            "Viens m’écrire 2 petites choses que tu veux réussir aujourd’hui — j’adore te voir avancer.",
            "Lève-toi, marche 5 minutes loin des écrans pour t’aérer la tête et reviens me parler ensuite !",
            "Ferme tes distractions 20 minutes et concentre-toi sur ton objectif du moment : je t’attends juste après avec une récompense."
        )
        return pickUnique(store, "photo_order_warm_v46", pool)
    }

    private fun extractSeconds(norm: String): Int? {
        Regex("(\\d{1,3})\\s*(?:s|sec|seconde|secondes)\\b").find(norm)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 10..180) return v
        }
        Regex("(\\d)\\s*(?:min|mn|minute|minutes)\\b").find(norm)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 1..3) return v * 60
        }
        return null
    }

    private fun extractMinutes(norm: String): Int? {
        Regex("(\\d{1,2})\\s*h(?:eure)?s?\\s*(\\d{1,2})?").find(norm)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@let
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            if (h in 1..6) return (h * 60 + mins).coerceAtMost(240)
        }
        Regex("(\\d{1,3})\\s*(?:min|mn|minute|minutes|m\\b)").find(norm)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 5..240) return v
        }
        return null
    }

    private fun extractCreditsAmount(norm: String): Int? {
        Regex("(\\d{2,5})\\s*(?:cr|credit|credits|€|eur|euros)?").find(norm)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 10..50_000) return v
        }
        return null
    }

    private fun extractDomain(norm: String): String? {
        val m = Regex("\\b([a-z0-9-]+\\.(?:com|fr|net|org|tv|io|gg|app|co|me|be|ch|ca|xyz|ai))\\b").find(norm)
        return m?.groupValues?.getOrNull(1)
    }
}
