package com.sentinelcam.app.coach

import com.sentinelcam.app.crypto.CryptoProtocol
import org.json.JSONArray
import org.json.JSONObject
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
 * Multi-Persona Private Council Engine (2–5 AI Members, v42):
 * - Manages 2 to 5 distinct female authority/discipline personas (custom names, photos, roles, strictness).
 * - Runs a CLOSED private deliberation channel (`coach_council_deliberations`) that the user NEVER sees:
 *   each persona argues from her personality + long-term memory, votes, and reaches a joint verdict!
 * - Supports BOTH 1-call Cloud LLM deliberation (zero extra quota!) AND full Offline weighted voting.
 * - Supports direct `@Name` / first-name lobbying so the user can target a softer member to try swaying
 *   the rest of the Council — and multiple members can reply back-to-back in the same SMS thread!
 * - Strictly non-sexual, respectful, 100% private & local.
 */
object CoachCouncilEngine {

    val ROLE_PRESETS: Map<String, Pair<String, String>> = mapOf(
        "strategist" to Pair("Directrice & Stratège", "Posée, glaciale, vision long terme. Tranche net quand ça dérive."),
        "psychologist" to Pair("Psychologue & Taquine", "Fine observatrice, taquine, ouverte au compromis si l’argument est sincère."),
        "financier" to Pair("Financière Intransigeante", "Surveille chaque crédit, adore les tarifs progressifs et les dettes de temps."),
        "wellness" to Pair("Coach Sport & Sommeil", "Obsédée par le sommeil avant 23h, les pas quotidiens et les pauses loin de l’écran."),
        "mentor" to Pair("Protectrice Exigeante", "Chaleureuse quand tu tiens parole, ferme mais juste quand tu doutes.")
    )

    /** Ensures at least the Lead + 2 distinct members exist when Council is active. */
    fun ensureDefaultCouncil(store: CoachStore): List<CoachCouncilMember> {
        val existing = store.db.queryCouncilMembers(onlyEnabled = false)
        if (existing.isNotEmpty()) {
            // Keep Lead's name synchronized with store.coachName if renamed
            val lead = existing.firstOrNull { it.isLead }
            if (lead != null && lead.name != store.coachName) {
                store.db.upsertCouncilMember(lead.copy(name = store.coachName))
                return store.db.queryCouncilMembers(onlyEnabled = false)
            }
            return existing
        }

        val leadName = store.coachName.ifBlank { "Claire" }
        val defaults = listOf(
            CoachCouncilMember(
                id = "lead",
                name = leadName,
                roleKey = "strategist",
                roleLabel = "Directrice & Stratège",
                strictness = store.baseStrictness.coerceIn(1, 4),
                voiceStyle = store.voiceStyle,
                personalityNote = "Cheffe du Conseil. Calme, lucide, tient le cap global et la discipline.",
                isLead = true,
                enabled = true,
                sortOrder = 0
            ),
            CoachCouncilMember(
                id = "m-lea",
                name = if (leadName.equals("Léa", ignoreCase = true)) "Camille" else "Léa",
                roleKey = "psychologist",
                roleLabel = "Psychologue & Taquine",
                strictness = 2,
                voiceStyle = "teasing",
                personalityNote = "Lit entre les lignes, relève ses excuses avec un demi-sourire, parfois prête à plaider pour lui s’il est honnête.",
                isLead = false,
                enabled = true,
                sortOrder = 1
            ),
            CoachCouncilMember(
                id = "m-nadia",
                name = if (leadName.equals("Nadia", ignoreCase = true)) "Inès" else "Nadia",
                roleKey = "financier",
                roleLabel = "Financière Intransigeante",
                strictness = 4,
                voiceStyle = "direct",
                personalityNote = "Gère le budget, le loyer et les sanctions. Zéro cadeau sur les dépenses impulsives.",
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

    /** Returns true when the Council should hold a hidden private deliberation before responding! */
    fun shouldDeliberate(userText: String, store: CoachStore, members: List<CoachCouncilMember>): Boolean {
        if (!store.councilEnabled || members.size < 2) return false
        val norm = CoachControlExecutor.normalize(userText)
        val addressed = detectAddressedMembers(userText, members)
        if (addressed.isNotEmpty()) return true
        val highStakes = listOf(
            "debloqu", "ouvre", "ouvrir", "pass", "contrat", "moine", "quitte ou double",
            "quarantaine", "rends", "austerite", "loyer", "convainc", "vous", "les filles",
            "conseil", "aide", "pardon", "urgenc", "gratuit", "moins cher", "cher"
        ).any { norm.contains(it) }
        return highStakes || store.austerityModeActive || store.grudgeUntilMs > System.currentTimeMillis() || Random.nextInt(100) < 35
    }

    /**
     * Builds the compact 1-call multi-persona deliberation prompt block injected into Gemini/Groq.
     * The LLM simulates their CLOSED debate internally in `private_deliberation` (hidden from user!)
     * and outputs 1–3 realistic `member_replies` from one or two distinct members!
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
        sb.append("\n=== CONSEIL PRIVÉ MULTI-PERSONNAGES (${members.size} membres actives) ===\n")
        for (m in members) {
            sb.append("- id=\"${m.id}\" | Prénom=${m.name} | Rôle=${m.roleLabel} | Rigueur=${m.strictness}/4 | Style=${m.voiceStyle} | Caractère : ${m.personalityNote}\n")
        }
        if (addressed.isNotEmpty()) {
            sb.append("CIBLAGE UTILISATEUR : L’utilisateur s’adresse directement à ${addressed.joinToString(" et ") { it.name }} pour essayer de la convaincre ! Fais répondre cette membre en premier (elle peut défendre un peu l’utilisateur si son argument est honnête, ou le recadrer, puis une autre membre plus stricte peut intervenir pour trancher le vote du Conseil).\n")
        }
        if (prevDelibs.isNotEmpty()) {
            sb.append("ARCHIVES INTERNES DU CANAL FERMÉ (l’utilisateur N’A PAS ACCÈS à ce canal, mais vous vous souvenez de vos débats privés) :\n")
            for (d in prevDelibs) sb.append("  * $d\n")
        }
        sb.append(
            """
RÈGLE DU CANAL FERMÉ & RÉPONSES MULTI-MEMBRES :
1. Avant de répondre à l’utilisateur, délibérez BRIÈVEMENT entre vous dans le champ JSON "private_deliberation" (l’utilisateur NE LE VERRA JAMAIS) : chaque membre donne son avis court selon sa personnalité puis vous votez (ex: "2 contre / 1 pour").
2. Ensuite, dans "member_replies", fais parler 1 ou 2 membres (chacune avec son "member_id" exact et 1–2 bulles SMS courtes dans son style propre) qui annoncent le verdict ou se renvoient la balle naturellement (ex: Léa dit qu’elle a essayé d’assouplir, Nadia impose la condition ou la dette de temps !). Ne dévoile jamais mot pour mot votre canal privé, fais-y juste allusion naturellement ("On en a parlé entre nous...", "Nadia a voté non...").
Format JSON additionnel attendu :
"private_deliberation": { "topic": "...", "debate": ["Prénom1: avis court", "Prénom2: avis court"], "votes": "2 contre / 1 pour", "verdict": "..." },
"member_replies": [ { "member_id": "${members.first().id}", "bubbles": ["Bulle 1", "Bulle 2"] } ]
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
     * Full Offline Council Weighted Voting & Multi-Member Back-and-Forth Engine!
     * Runs whenever offline or quota is exhausted so the 2–5 personas STILL truly debate & vote privately!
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
        val isRespectful = !listOf("chiante", "mechante", "tg", "laisse tomber", "trop cher", "abus").any { norm.contains(it) }
        val isNegotiation = listOf("debloqu", "ouvre", "ouvrir", "pass", "minutes", "min ", "quarantaine", "rends").any { norm.contains(it) }

        // Each member votes internally in the closed channel!
        var votesForSoft = 0
        var votesForStrict = 0
        val debateLines = ArrayList<String>()
        var softAdvocate: CoachCouncilMember? = null
        var hardBlocker: CoachCouncilMember? = null

        for (m in members) {
            val lobbied = addressed.any { it.id == m.id }
            var score = (5 - m.strictness) * 20 + (store.trustScore - 50) / 2
            if (lobbied && isRespectful && m.strictness <= 3) score += 22
            if (lobbied && !isRespectful) score -= 25
            if (store.austerityModeActive && m.roleKey == "financier") score -= 35
            if (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE) score -= 20

            if (score >= 52) {
                votesForSoft++
                if (softAdvocate == null || lobbied) softAdvocate = m
                debateLines.add("${m.name} (${m.roleLabel}): Pour un compromis encadré (score $score).")
            } else {
                votesForStrict++
                if (hardBlocker == null || m.strictness >= (hardBlocker.strictness)) hardBlocker = m
                debateLines.add("${m.name} (${m.roleLabel}): Contre — garder la ligne stricte (score $score).")
            }
        }

        val verdict = if (votesForSoft > votesForStrict) "Compromis encadré approuvé" else "Ligne ferme maintenue"
        val votesSummary = "$votesForStrict stricte(s) / $votesForSoft souple(s)"
        val primarySpeaker = addressed.firstOrNull()
            ?: (if (votesForStrict >= votesForSoft) hardBlocker else softAdvocate)
            ?: members.first()

        // Persist CLOSED private transcript (user never sees this!)
        recordPrivateDeliberation(
            store,
            CouncilPrivateDeliberation(
                topic = userText.take(80),
                transcriptLines = debateLines,
                votesSummary = votesSummary,
                verdict = verdict,
                spokespersonId = primarySpeaker.id
            )
        )

        val baseBubbles = CoachHumanPresenceEngine.toHumanBubbles(baseDecision.reply, baseDecision.bubbles.takeIf { it.isNotEmpty() })
        val outBubbles = ArrayList<CouncilMemberBubble>()

        if (addressed.isNotEmpty() && members.size >= 2) {
            val target = addressed.first()
            val other = (if (votesForStrict >= votesForSoft) hardBlocker else softAdvocate)
                ?.takeIf { it.id != target.id }
                ?: members.firstOrNull { it.id != target.id }

            if (other != null && isNegotiation) {
                val intro = if (target.strictness <= 2 && isRespectful) {
                    listOf(
                        "J’ai essayé d’appuyer ta demande auprès des autres, promis…",
                        "Moi j’aurais dit oui, j’ai plaidé ta cause, mais je ne décide pas toute seule."
                    ).random()
                } else {
                    listOf(
                        "Tu viens me voir moi en espérant m’attendrir ? Mauvaise pioche, j’ai demandé aux autres.",
                        "C’est mignon d’essayer de me prendre à part, mais on décide ensemble."
                    ).random()
                }
                outBubbles.add(CouncilMemberBubble(target.id, target.name, intro))
                val mainText = baseBubbles.joinToString(" ")
                val secondLine = if (votesForStrict > votesForSoft) {
                    listOf("Pas question de lâcher aussi vite. $mainText", "On reste carrées. $mainText").random()
                } else {
                    mainText
                }
                outBubbles.add(CouncilMemberBubble(other.id, other.name, secondLine))
            } else {
                for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(target.id, target.name, b))
            }
        } else if (isNegotiation && softAdvocate != null && hardBlocker != null && softAdvocate.id != hardBlocker.id && Random.nextInt(100) < 60) {
            val opener = if (votesForStrict >= votesForSoft) {
                listOf(
                    "${softAdvocate.name} voulait t’accorder un peu de mou, mais on a dit non.",
                    "On vient d’en parler vite fait… ${softAdvocate.name} te défendait, mais on garde la main."
                ).random()
            } else {
                listOf(
                    "${hardBlocker.name} râlait un peu, mais allez on te laisse une porte ouverte.",
                    "On en a discuté : ${hardBlocker.name} était sceptique, ne me fais pas regretter."
                ).random()
            }
            outBubbles.add(CouncilMemberBubble(primarySpeaker.id, primarySpeaker.name, opener))
            val follower = if (primarySpeaker.id == hardBlocker.id) softAdvocate else hardBlocker
            outBubbles.add(CouncilMemberBubble(follower.id, follower.name, baseBubbles.joinToString(" ")))
        } else {
            val chosen = if (Random.nextInt(100) < 55) members.first() else members.random()
            for (b in baseBubbles) outBubbles.add(CouncilMemberBubble(chosen.id, chosen.name, b))
        }

        return baseDecision.copy(
            speakerBubbles = outBubbles,
            privateDeliberation = CouncilPrivateDeliberation(
                topic = userText.take(80),
                transcriptLines = debateLines,
                votesSummary = votesSummary,
                verdict = verdict,
                spokespersonId = primarySpeaker.id
            )
        )
    }

    /** Formats a live status line while the Council deliberates in private ("Claire, Léa et Nadia en discutent..."). */
    fun formatDeliberationStatus(members: List<CoachCouncilMember>): String {
        if (members.size < 2) return "écrit..."
        val names = members.take(3).map { it.name }
        return when (names.size) {
            2 -> "${names[0]} et ${names[1]} délibèrent en privé..."
            else -> "${names[0]}, ${names[1]} et ${names[2]} délibèrent..."
        }
    }
}
