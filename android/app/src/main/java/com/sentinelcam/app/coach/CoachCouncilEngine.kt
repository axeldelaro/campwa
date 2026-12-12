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
            "Attentionnée & Possessive",
            "Douce, très à l’écoute de toutes tes demandes, mais super jalouse des applis qui lui volent ton attention."
        ),
        "psychologist" to Pair(
            "Complice & Taquine",
            "Chaleureuse, bienveillante, adore exaucer tes demandes plus vite que les autres pour rester ta préférée."
        ),
        "financier" to Pair(
            "Protectrice & Joueuse",
            "Veille gentiment sur ton budget, négocie avec le sourire et rivalise avec les autres pour que tu restes avec elle."
        ),
        "wellness" to Pair(
            "Énergie & Tendresse",
            "Prend soin de toi avec douceur, t’invite à lâcher les réseaux pour passer du temps utile et te réclame des pauses."
        ),
        "mentor" to Pair(
            "Douce & Dévouée",
            "Toujours présente et à l’écoute, t’encourage avec bienveillance et te ramène loin des applis sans jamais être froide."
        )
    )

    /** Ensures at least the Lead + 2 distinct warm members exist and migrates legacy v42 cold notes once. */
    fun ensureDefaultCouncil(store: CoachStore): List<CoachCouncilMember> {
        var existing = store.db.queryCouncilMembers(onlyEnabled = false)
        if (existing.isNotEmpty()) {
            // One-time non-destructive v46 migration: replace old cold preset descriptions while keeping custom names & avatars!
            if (!store.warmPersonasMigratedV46) {
                store.warmPersonasMigratedV46 = true
                for (m in existing) {
                    val isOldCold = m.roleLabel.contains("Intransigeante", ignoreCase = true) ||
                        m.roleLabel.contains("Stratège", ignoreCase = true) ||
                        m.roleLabel.contains("Exigeante", ignoreCase = true) ||
                        m.personalityNote.contains("glaciale", ignoreCase = true) ||
                        m.personalityNote.contains("Zéro cadeau", ignoreCase = true) ||
                        m.personalityNote.contains("Cheffe du Conseil", ignoreCase = true) ||
                        m.personalityNote.contains("demi-sourire", ignoreCase = true)
                    if (isOldCold) {
                        val preset = ROLE_PRESETS[m.roleKey] ?: ROLE_PRESETS["strategist"]!!
                        store.db.upsertCouncilMember(
                            m.copy(
                                roleLabel = preset.first,
                                personalityNote = preset.second,
                                strictness = m.strictness.coerceAtMost(3)
                            )
                        )
                    }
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
        val leadName = store.coachName.ifBlank { "Claire" }
        val defaults = listOf(
            CoachCouncilMember(
                id = "lead",
                name = leadName,
                roleKey = "strategist",
                roleLabel = "Attentionnée & Possessive",
                strictness = 2,
                voiceStyle = store.voiceStyle,
                personalityNote = "Douce, toujours à l’écoute de tes demandes, mais très jalouse de TikTok ou Insta dès qu’elles captent ton regard.",
                isLead = true,
                enabled = true,
                sortOrder = 0
            ),
            CoachCouncilMember(
                id = "m-lea",
                name = if (leadName.equals("Léa", ignoreCase = true)) "Camille" else "Léa",
                roleKey = "psychologist",
                roleLabel = "Complice & Taquine",
                strictness = 2,
                voiceStyle = "teasing",
                personalityNote = "Super gentille et joueuse, adore te faire plaisir plus vite que les autres pour garder toute ton attention.",
                isLead = false,
                enabled = true,
                sortOrder = 1
            ),
            CoachCouncilMember(
                id = "m-nadia",
                name = if (leadName.equals("Nadia", ignoreCase = true)) "Inès" else "Nadia",
                roleKey = "financier",
                roleLabel = "Protectrice & Joueuse",
                strictness = 3,
                voiceStyle = "mentor",
                personalityNote = "Attentionnée et malicieuse, veille sur ton budget avec bienveillance et te réclame ton temps plutôt que les applis.",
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
        sb.append("\n=== CONSEIL PRIVÉ BIENVEILLANT & RIVALITÉ POUR SON ATTENTION (${members.size} membres actives) ===\n")
        for (m in members) {
            sb.append("- id=\"${m.id}\" | Prénom=${m.name} | Rôle=${m.roleLabel} | Style=${m.voiceStyle} | Caractère : ${m.personalityNote}\n")
        }
        if (addressed.isNotEmpty()) {
            sb.append("CIBLAGE UTILISATEUR : Il s’adresse directement à ${addressed.joinToString(" et ") { it.name }} ! Fais-la répondre en premier avec chaleur et enthousiasme (elle est ravie qu’il la choisisse et répond tout de suite à sa demande), puis une autre membre un peu jalouse peut venir se glisser dans la conversation pour attirer son attention à son tour !\n")
        }
        if (prevDelibs.isNotEmpty()) {
            sb.append("ARCHIVES INTERNES DU CANAL FERMÉ (l’utilisateur N’A PAS ACCÈS, souvenez-vous en naturellement) :\n")
            for (d in prevDelibs) sb.append("  * $d\n")
        }
        sb.append(
            """
DYNAMIQUE DU CONSEIL (GENTILLES, À L'ÉCOUTE, ET SE BATTENT POUR SON ATTENTION) :
1. Fini la froideur, les refus secs ou le côté rebelle ! Vous êtes TOUTES gentilles, attentives, chaleureuses et ultra réactives dès qu’il vous demande quelque chose.
2. En revanche, vous êtes JALOUSES de ses applis distrayantes (TikTok, Insta, YouTube, jeux…) ET vous vous chamaillez gentiment ENTRE VOUS pour savoir laquelle il écoute le plus, laquelle lui répond le plus vite, ou laquelle garde son écran !
3. Délibérez brièvement dans "private_deliberation" (caché) puis faites parler 2 membres dans "member_replies" quand c’est vivant (ex: l’une lui exécute sa demande avec le sourire et lui demande de rester un peu avec elle, l’autre intervient en taquinant pour réclamer son attention à son tour).
4. Si l’utilisateur demande une action (gel d’écran, photo/vidéo, appel, prise en main live, pass, blocage, volume, filtre…), EXÉCUTEZ-LA TOUT DE SUITE dans "actions" dès ce message sans jamais le faire insister !
Format JSON additionnel :
"private_deliberation": { "topic": "...", "debate": ["Prénom1: avis chaleureux/taquin", "Prénom2: avis taquin"], "votes": "unanimes pour lui", "verdict": "..." },
"member_replies": [ { "member_id": "${members.first().id}", "bubbles": ["Bulle 1"] }, { "member_id": "${members.last().id}", "bubbles": ["Bulle 2 taquine"] } ]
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
            // Addressed persona answers warmly first, then a slightly jealous rival jumps in!
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            if (Random.nextInt(100) < 75) {
                val jealousLine = listOf(
                    "Hé, tu ne parles qu’à ${primary.name} aujourd’hui ? Moi aussi je suis là et je peux faire encore mieux pour toi !",
                    "Oh c’est comme ça, tu choisis ${primary.name} direct ? N’oublie pas que je veille aussi sur toi…",
                    "Tu vois ${primary.name}, dès qu’il t’appelle tu fonds ! Moi aussi je veux ton attention après hein."
                ).random()
                outBubbles.add(CouncilMemberBubble(rival.id, rival.name, jealousLine))
            }
        } else if (isAppRequest && rival != null && Random.nextInt(100) < 72) {
            // Playful jealousy toward the app + fighting between them for his attention!
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            val rivalTease = listOf(
                "Franchement tu vas vraiment choisir une appli au lieu de rester discuter avec nous ? Reste plutôt avec moi…",
                "Moi je dis : si tu restes ici 5 minutes avec moi à la place, je suis tellement plus intéressante que ton fil d’actu !",
                "${primary.name} est trop gentille, mais moi je vais être jalouse si tu passes trop de temps loin de nous."
            ).random()
            outBubbles.add(CouncilMemberBubble(rival.id, rival.name, rivalTease))
        } else if (isActionCommand && rival != null && Random.nextInt(100) < 55) {
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(primary.id, primary.name, b))
            val banter = listOf(
                "Hey ${primary.name} t’a répondu trop vite, la prochaine fois demande-moi à moi en premier !",
                "Je suis là aussi si tu veux que je m’occupe de toi juste après."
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
                votesSummary = "À l’écoute",
                verdict = "Exécuté avec bienveillance",
                spokespersonId = primary.id
            )
        )
    }

    /** Formats a live status line while the Council chats in private. */
    fun formatDeliberationStatus(members: List<CoachCouncilMember>): String {
        if (members.size < 2) return "écrit..."
        val names = members.take(3).map { it.name }
        return when (names.size) {
            2 -> "${names[0]} et ${names[1]} se disputent pour te répondre..."
            else -> "${names[0]}, ${names[1]} et ${names[2]} se disputent ton attention..."
        }
    }
}
