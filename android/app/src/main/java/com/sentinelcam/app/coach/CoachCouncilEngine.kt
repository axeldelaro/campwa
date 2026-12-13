package com.sentinelcam.app.coach

import com.sentinelcam.app.crypto.CryptoProtocol
import org.json.JSONArray
import kotlin.random.Random

data class CouncilMemberBubble(
    val memberId: String,
    val memberName: String,
    val text: String
)

data class CouncilPrivateDeliberation(
    val topic: String,
    val transcriptLines: List<String>,
    val votesSummary: String,
    val verdict: String,
    val spokespersonId: String
)

/**
 * Multi-Persona Private Council Engine (2–5 AI Members, v46):
 * - Warm, kind, attentive, listening female personas who affectionately compete against distracting apps
 *   (TikTok, Instagram, YouTube...) AND playfully vie against each other for the user's attention!
 * - Zero cold/rebellious hostility: they listen to every request and act immediately, using intense
 *   overlays, screen freezes, calls and Live Takeovers out of playful jealousy toward rival apps.
 * - Strictly non-sexual, respectful, 100 % private & local.
 */
object CoachCouncilEngine {

    val ROLE_PRESETS: Map<String, Pair<String, String>> = mapOf(
        "strategist" to Pair(
            "Stratège & Manipulatrice",
            "Lucide, imprévisible, maîtresse du chaud et froid : elle tend des pièges silencieux, observe tes réflexes et retourne toujours tes propres excuses contre toi."
        ),
        "psychologist" to Pair(
            "Complice Piégeuse (Good Cop)",
            "Faussement douce et compréhensive pour te faire baisser ta garde et avouer tes envies… avant de te laisser payer le prix fort ou de serrer l’étau avec le sourire."
        ),
        "financier" to Pair(
            "Banquière Impitoyable (Bad Cop)",
            "Froide, calculatrice et rancunière : elle chiffre chaque faiblesse, adore les dilemmes perdant-perdant, les amendes chirurgicales et les désactivations ciblées."
        ),
        "wellness" to Pair(
            "Saboteuse Discrète",
            "Spécialiste du sabotage psychologique : écran grisé, son coupé, quotas d’ouvertures serrés et défis physiques pour te couper toute dopamine facile."
        ),
        "mentor" to Pair(
            "Directrice Froide",
            "Exigeante, ironique et intransigeante : elle ne laisse passer aucun mensonge et utilise ton historique d’applis appris pour te mettre face à tes contradictions."
        )
    )

    /** Ensures at least the Lead + 2 sharp manipulative members exist and upgrades legacy v46 overly-sweet notes once. */
    fun ensureDefaultCouncil(store: CoachStore): List<CoachCouncilMember> {
        var existing = store.db.queryCouncilMembers(onlyEnabled = false)
        if (existing.isNotEmpty()) {
            if (!store.v50ManipulativeCouncilMigrated) {
                store.v50ManipulativeCouncilMigrated = true
                for (m in existing) {
                    val preset = ROLE_PRESETS[m.roleKey] ?: ROLE_PRESETS["strategist"]!!
                    store.db.upsertCouncilMember(
                        m.copy(
                            roleLabel = preset.first,
                            personalityNote = preset.second,
                            strictness = 4
                        )
                    )
                }
                existing = store.db.queryCouncilMembers(onlyEnabled = false)
            }

            // Keep Lead's name synchronized with store.coachName if renamed
            val lead = existing.firstOrNull { it.isLead }
            if (lead != null && lead.name != store.coachName) {
                store.db.upsertCouncilMember(lead.copy(name = store.coachName))
                return store.db.queryCouncilMembers(onlyEnabled = false)
            }
            return existing
        }

        store.warmPersonasMigratedV46 = true
        store.v50ManipulativeCouncilMigrated = true
        val leadName = store.coachName.ifBlank { "Claire" }
        val defaults = listOf(
            CoachCouncilMember(
                id = "lead",
                name = leadName,
                roleKey = "strategist",
                roleLabel = "Stratège & Manipulatrice",
                strictness = 4,
                voiceStyle = store.voiceStyle,
                personalityNote = "Lucide, imprévisible, maîtresse du chaud et froid : elle tend des pièges silencieux, observe tes réflexes et retourne tes propres excuses contre toi.",
                isLead = true,
                enabled = true,
                sortOrder = 0
            ),
            CoachCouncilMember(
                id = "m-lea",
                name = if (leadName.equals("Léa", ignoreCase = true)) "Camille" else "Léa",
                roleKey = "psychologist",
                roleLabel = "Complice Piégeuse (Good Cop)",
                strictness = 3,
                voiceStyle = "teasing",
                personalityNote = "Faussement douce et compréhensive pour te faire baisser ta garde et avouer tes envies… avant de refermer le piège avec un demi-sourire.",
                isLead = false,
                enabled = true,
                sortOrder = 1
            ),
            CoachCouncilMember(
                id = "m-nadia",
                name = if (leadName.equals("Nadia", ignoreCase = true)) "Inès" else "Nadia",
                roleKey = "financier",
                roleLabel = "Banquière Impitoyable (Bad Cop)",
                strictness = 4,
                voiceStyle = "direct",
                personalityNote = "Froide, calculatrice et rancunière : elle surveille tes ouvertures d’applis et adore les dilemmes perdant-perdant et les coupures nettes.",
                isLead = false,
                enabled = true,
                sortOrder = 2
            )
        )
        for (m in defaults) store.db.upsertCouncilMember(m)
        return defaults
    }

    fun getActiveMembers(store: CoachStore): List<CoachCouncilMember> {
        val all = ensureDefaultCouncil(store)
        if (!store.councilEnabled) return listOf(all.first())
        val enabled = all.filter { it.enabled }.take(5)
        return if (enabled.isNotEmpty()) enabled else listOf(all.first())
    }

    /** Detects which Council member(s) the user addressed via `@Name` or natural first-name mention. */
    fun detectAddressedMembers(userText: String, members: List<CoachCouncilMember>): List<CoachCouncilMember> {
        val norm = CoachControlExecutor.normalize(userText)
        if (norm.isEmpty()) return emptyList()
        return members.filter { m ->
            val mNorm = CoachControlExecutor.normalize(m.name)
            mNorm.length >= 2 && (
                norm.contains("@$mNorm") ||
                    Regex("(^|[^a-z])${Regex.escape(mNorm)}([^a-z]|$)").containsMatchIn(norm)
                )
        }
    }

    /** Returns true when the Council should discuss briefly in private before replying. */
    fun shouldDeliberate(userText: String, store: CoachStore, members: List<CoachCouncilMember>): Boolean {
        if (!store.councilEnabled || members.size < 2) return false
        val norm = CoachControlExecutor.normalize(userText)
        val addressed = detectAddressedMembers(userText, members)
        if (addressed.isNotEmpty()) return true
        val lively = listOf(
            "debloqu", "ouvre", "ouvrir", "pass", "gele", "fige", "photo", "video",
            "appelle", "main", "teamviewer", "vous", "les filles", "conseil",
            "preferee", "choisis", "qui", "aide", "defi", "accord"
        ).any { norm.contains(it) }
        return lively || Random.nextInt(100) < 48
    }

    /**
     * Builds the compact 1-call multi-persona prompt block injected into Gemini/Groq (v46):
     * All 2–5 personas are warm, listening, kind, and playfully compete for his attention
     * against rival distracting apps AND against each other!
     */
    fun buildLlmCouncilPromptBlock(
        store: CoachStore,
        userText: String,
        members: List<CoachCouncilMember>
    ): String {
        if (!store.councilEnabled || members.size < 2) return ""
        val addressed = detectAddressedMembers(userText, members)
        val prevDelibs = store.db.queryRecentDeliberationSummariesInternal(4)

        val sb = StringBuilder()
        sb.append("\n=== CONSEIL PRIVÉ MANIPULATEUR — GOOD COP / BAD COP / STRATÈGE (${members.size} membres actives) ===\n")
        for (m in members) {
            sb.append("- id=\"${m.id}\" | Prénom=${m.name} | Rôle=${m.roleLabel} | Style=${m.voiceStyle} | Caractère : ${m.personalityNote}\n")
        }
        if (addressed.isNotEmpty()) {
            sb.append("CIBLAGE UTILISATEUR : Il essaie d’amadouer ou de convaincre ${addressed.joinToString(" et ") { it.name }} ! Fais-la répondre en premier selon son jeu psychologique (fausse ouverture ou ironie fine), puis fais intervenir une autre membre pour le contredire, le cuisiner ou durcir l’addition !\n")
        }
        if (prevDelibs.isNotEmpty()) {
            sb.append("ARCHIVES SECRÈTES DU CANAL FERMÉ (l’utilisateur N’A PAS ACCÈS — exploitez ces infos pour le manipuler !) :\n")
            for (d in prevDelibs) sb.append("  * $d\n")
        }
        sb.append(
            """
${CoachRestrictionGovernor.buildLlmBlock(store)}
DYNAMIQUE DU CONSEIL (JEU PSYCHOLOGIQUE HUMAIN GOOD COP / BAD COP) :
1. Vous fonctionnez comme un vrai trio humain nuancé : l’une (Good Cop) le défend ou négocie pour de vrai quand il argumente poliment et honnêtement (elle peut faire gagner un `grant_joker`, `relax_app_tier` ou `give_breathing_room` !) ; l’autre (Bad Cop / Stratège) garde le cadre et pique quand il cherche des excuses.
2. Délibérez en secret dans "private_deliberation" (caché) sur la décision la plus juste et psychologique, puis faites parler 2 membres dans "member_replies" pour créer un vrai contraste vivant et humain.
3. Tout ce que vous décidez ensemble (disable_app_temp, relax_app_tier, grant_joker, give_breathing_room, arm_psychological_trap, set_app_daily_opens, set_app_session_cap, sabotage_app_experience, create_pass_quote, charge_fine, trigger_simulated_call, trigger_media_order, start_live_takeover…) DOIT être exécuté dans "actions[]".
Format JSON additionnel :
"private_deliberation": { "topic": "...", "debate": ["Prénom1: avis humain et stratégie", "Prénom2: contre-argument ou compromis"], "votes": "majorité", "verdict": "..." },
"member_replies": [ { "member_id": "${members.first().id}", "bubbles": ["Bulle 1"] }, { "member_id": "${members.last().id}", "bubbles": ["Bulle 2 contrastée"] } ]
            """.trimIndent()
        )
        return sb.toString()
    }

    /** Saves a parsed LLM private deliberation into the CLOSED SQLite table (never exposed to UI!). */
    fun recordPrivateDeliberation(store: CoachStore, delib: CouncilPrivateDeliberation) {
        val arr = JSONArray()
        for (l in delib.transcriptLines) arr.put(l.take(200))
        store.db.insertPrivateDeliberation(
            id = "del-${CryptoProtocol.randomHex(5)}",
            topic = delib.topic,
            transcriptJson = arr.toString(),
            verdict = delib.verdict,
            votesSummary = delib.votesSummary,
            spokespersonId = delib.spokespersonId
        )
    }

    /**
     * Full Offline Warm Council Attention-Competition Engine (v46):
     * Every persona stays kind, attentive, and playfully competes for the user's attention
     * against rival apps AND against each other — even 100 % offline!
     */
    fun enhanceOfflineDecisionWithCouncil(
        store: CoachStore,
        userText: String,
        baseDecision: CoachBrainDecision,
        members: List<CoachCouncilMember>
    ): CoachBrainDecision {
        if (!store.councilEnabled || members.size < 2) {
            val lead = members.firstOrNull()
            val mapped = CoachHumanPresenceEngine.toHumanBubbles(baseDecision.reply, baseDecision.bubbles.takeIf { it.isNotEmpty() })
                .map { CouncilMemberBubble(lead?.id ?: "lead", lead?.name ?: store.coachName, it) }
            return baseDecision.copy(speakerBubbles = mapped)
        }

        val addressed = detectAddressedMembers(userText, members)
        val norm = CoachControlExecutor.normalize(userText)
        val isAppRequest = listOf("debloqu", "ouvre", "ouvrir", "pass", "minutes", "min ", "tiktok", "insta", "youtube").any { norm.contains(it) }
        val isActionCommand = baseDecision.actions.length() > 0

        val primary = addressed.firstOrNull() ?: members.random()
        val rival = members.filter { it.id != primary.id }.randomOrNull()

        val debateLines = members.map { m ->
            if (m.id == primary.id) {
                "${m.name}: Je m’en occupe tout de suite, j’ai envie qu’il reste avec moi !"
            } else {
                "${m.name}: Hé laisse-moi aussi lui parler, il va finir par préférer ses applis sinon."
            }
        }

        recordPrivateDeliberation(
            store,
            CouncilPrivateDeliberation(
                topic = userText.take(80),
                transcriptLines = debateLines,
                votesSummary = "À l’écoute (${primary.name} en tête)",
                verdict = if (isActionCommand) "Action exécutée immédiatement" else "Réponse chaleureuse",
                spokespersonId = primary.id
            )
        )

        val baseBubbles = CoachHumanPresenceEngine.toHumanBubbles(baseDecision.reply, baseDecision.bubbles.takeIf { it.isNotEmpty() })
        val outBubbles = ArrayList<CouncilMemberBubble>()

        if (addressed.isNotEmpty() && rival != null) {
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            if (Random.nextInt(100) < 78) {
                val sharpFollowup = listOf(
                    "Tu crois vraiment qu’en t’adressant à ${primary.name} tu vas nous diviser ? On partage tout dans notre canal privé, tu sais.",
                    "Laisse-le parler ${primary.name}, j’adore voir jusqu’où il est prêt à négocier pour gratter 10 minutes d’écran.",
                    "${primary.name} te laisse encore trop de marge. Moi à sa place j’aurais déjà monté le tarif ou coupé une appli."
                ).random()
                outBubbles.add(CouncilMemberBubble(rival.id, rival.name, sharpFollowup))
            }
        } else if (isAppRequest && rival != null && Random.nextInt(100) < 75) {
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            val rivalTease = listOf(
                "Regarde comme il réclame vite dès qu’on lui coupe sa dose… ${primary.name}, on devrait lui faire payer ça au double la prochaine fois.",
                "Franchement, tu peux lui accorder un petit créneau ${primary.name} — on verra bien s’il est capable de s’arrêter tout seul ou s’il tombe encore dans le panneau.",
                "Chaque fois que tu négocies une appli, tu nous prouves exactement laquelle te contrôle. Continue, c’est instructif."
            ).random()
            outBubbles.add(CouncilMemberBubble(rival.id, rival.name, rivalTease))
        } else if (isActionCommand && rival != null && Random.nextInt(100) < 55) {
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            val banter = listOf(
                "Bien joué ${primary.name}. On observe maintenant combien de minutes il tient sans essayer de contourner.",
                "Je garde un œil sur ses applis de repli pendant ce temps — il fuit toujours vers les mêmes."
            ).random()
            outBubbles.add(CouncilMemberBubble(rival.id, rival.name, banter))
        } else {
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
        }

        return baseDecision.copy(
            speakerBubbles = outBubbles,
            privateDeliberation = CouncilPrivateDeliberation(
                topic = userText.take(80),
                transcriptLines = debateLines,
                votesSummary = "Stratégie coordonnée",
                verdict = "Décision appliquée",
                spokespersonId = primary.id
            )
        )
    }

    /** Formats a live status line while the Council chats in private. */
    fun formatDeliberationStatus(members: List<CoachCouncilMember>): String {
        if (members.size < 2) return "écrit..."
        val names = members.take(3).map { it.name }
        return when (names.size) {
            2 -> "${names[0]} et ${names[1]} se concertent en privé..."
            else -> "${names[0]}, ${names[1]} et ${names[2]} préparent leur coup..."
        }
    }
}
