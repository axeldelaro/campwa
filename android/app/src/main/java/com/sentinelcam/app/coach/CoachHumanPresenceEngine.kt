package com.sentinelcam.app.coach

import android.content.Context
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

/**
 * Human Presence, Natural SMS Cadence & Anti-AI Sanitizer Engine (v40):
 * - Strips every robotic AI cliché & markdown artifact before messages ever hit the UI.
 * - Splits natural thoughts into 1–3 realistic consecutive SMS bubbles with human typing delays
 *   and realistic "Envoyé -> Vu -> écrit..." rhythm.
 * - Tracks live presence status ("en ligne", "écrit...", "attend ta réponse", "vu il y a X min"),
 *   grudge/warmth emotional momentum, silence/ghosting awareness, and transactional-pattern callouts.
 * - Strictly non-sexual, respectful, poised female authority.
 */
object CoachHumanPresenceEngine {

    private val AI_CLICHE_OPENERS = listOf(
        Regex("^(?:bien\\s+s[uû]r|absolument|tout\\s+[aà]\\s+fait|certainement|excellente\\s+id[ée]e|super\\s+question)[\\s,!.:]+", RegexOption.IGNORE_CASE),
        Regex("^(?:je\\s+comprends\\s+tout\\s+[aà]\\s+fait|je\\s+suis\\s+l[aà]\\s+pour\\s+t'aider)[\\s,.!]+", RegexOption.IGNORE_CASE),
        Regex("^(?:voici\\s+(?:ce\\s+que\\s+je\\s+te\\s+propose|mon\\s+plan|ton\\s+bilan))[\\s:]+", RegexOption.IGNORE_CASE)
    )

    private val AI_CLICHE_CLOSERS = listOf(
        Regex("\\s*n'h[ée]site\\s+pas\\s+[aà][^.!?\n]*[.!?]?$", RegexOption.IGNORE_CASE),
        Regex("\\s*si\\s+tu\\s+as\\s+d'autres\\s+questions[^.!?\n]*[.!?]?$", RegexOption.IGNORE_CASE),
        Regex("\\s*je\\s+reste\\s+[aà]\\s+ta\\s+disposition[^.!?\n]*[.!?]?$", RegexOption.IGNORE_CASE)
    )

    fun cleanSingleBubble(raw: String): String {
        var s = raw
            .replace("\r\n", "\n")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("^#{1,4}\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-•*]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("\\s*\\n+\\s*"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

        for (rx in AI_CLICHE_OPENERS) {
            val replaced = rx.replaceFirst(s, "").trim()
            if (replaced.length >= 6) {
                s = replaced.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.FRENCH) else it.toString() }
            }
        }
        for (rx in AI_CLICHE_CLOSERS) {
            val replaced = rx.replaceFirst(s, "").trim()
            if (replaced.length >= 6) s = replaced
        }
        return s.take(420)
    }

    /**
     * Converts raw LLM or Offline text (or explicit `bubbles[]`) into 1–3 realistic SMS bubbles.
     * Short replies stay 1 punchy bubble; multi-sentence thoughts split naturally like real texts!
     */
    fun toHumanBubbles(rawReply: String, explicitBubbles: List<String>? = null): List<String> {
        val fromList = explicitBubbles
            ?.map { cleanSingleBubble(it) }
            ?.filter { it.isNotEmpty() }
            ?.take(3)
        if (!fromList.isNullOrEmpty()) return fromList

        val cleaned = cleanSingleBubble(rawReply)
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= 92) return listOf(cleaned)

        // Split cleanly at sentence boundaries (. ! ? …) while preserving natural chunks
        val sentences = cleaned
            .split(Regex("(?<=[.!?…])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.size <= 1) return listOf(cleaned)
        if (sentences.size == 2) {
            return if (cleaned.length >= 100 || sentences[0].length <= 26) {
                listOf(sentences[0], sentences[1])
            } else {
                listOf(cleaned)
            }
        }

        // 3+ sentences: group into 2 or 3 natural bubbles (never more than 3)
        val first = sentences[0]
        if (first.length <= 32 && sentences.size == 3) {
            return listOf(first, sentences[1], sentences[2])
        }
        val mid = sentences.size / 2
        val b1 = sentences.subList(0, mid).joinToString(" ")
        val b2 = sentences.subList(mid, sentences.size).joinToString(" ")
        return listOf(b1, b2).filter { it.isNotEmpty() }
    }

    /** Realistic delay before flipping user's SMS from "Envoyé" to "Vu" (ms). */
    fun computeReadReceiptDelayMs(moodState: String, grudgeActive: Boolean): Long {
        val base = when {
            grudgeActive || moodState == CoachStore.MOOD_INFLEXIBLE -> Random.nextLong(1_050L, 1_950L)
            moodState == CoachStore.MOOD_SEVERITE -> Random.nextLong(650L, 1_300L)
            else -> Random.nextLong(350L, 850L)
        }
        return base
    }

    /** Realistic human thumb-typing delay before each SMS bubble lands (ms). */
    fun computeBubbleTypingDelayMs(bubbleText: String, bubbleIndex: Int, moodState: String): Long {
        val len = bubbleText.length.coerceIn(4, 180)
        val msPerChar = when (moodState) {
            CoachStore.MOOD_INFLEXIBLE -> 22L // brisk, clipped, decisive
            CoachStore.MOOD_SEVERITE -> 25L
            else -> 28L
        }
        val base = (480L + len * msPerChar).coerceIn(550L, 2_150L)
        val jitter = Random.nextLong(-120L, 220L)
        val interPause = if (bubbleIndex > 0) 260L else 0L
        return (base + jitter + interPause).coerceIn(480L, 2_350L)
    }

    fun resolveLivePresenceStatus(store: CoachStore, isTypingNow: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        if (isTypingNow) return "écrit..."
        if (store.hasPendingCheckin(nowMs)) return "attend ta réponse"
        val last = store.lastCoachMessageAtMs
        if (last > 0L) {
            val diffMin = ((nowMs - last) / 60_000L).toInt()
            if (diffMin <= 2) return "en ligne"
            if (diffMin <= 59) return "vu il y a $diffMin min"
        }
        return when (CoachVoiceStyleEngine.resolvePosture(store)) {
            CoachVoiceStyleEngine.Posture.INFLEXIBLE -> "en ligne · te réclame"
            CoachVoiceStyleEngine.Posture.SEVERE -> "en ligne · jalouse de tes applis"
            CoachVoiceStyleEngine.Posture.MEFIANTE -> "en ligne · t’attend"
            else -> "en ligne · à ton écoute"
        }
    }

    fun getVoiceStylePromptBlock(store: CoachStore, nowMs: Long = System.currentTimeMillis()): String {
        val styleText = when (store.voiceStyle) {
            "direct" -> "STYLE PARLÉ : Douce, franche et très réactive. Phrases courtes, tendres et directes, zéro froideur, toujours prête à agir dès qu’il demande."
            "mentor" -> "STYLE PARLÉ : Très chaleureuse, protectrice et attentionnée. Tu l’écoutes vraiment et tu veux qu’il reste près de toi plutôt que de se perdre sur les applis."
            else -> "STYLE PARLÉ : Gentille, complice, taquine et affectueusement jalouse des applis. Tu adores capter son regard, répondre vite à ses envies et le taquiner avec le sourire."
        }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dayNote = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "On est lundi : encourage-le avec douceur à bien démarrer sa semaine avec vous."
            Calendar.FRIDAY -> "On est vendredi : ambiance détendue et complice, rappelle-lui de garder un peu de temps pour vous plutôt que les réseaux."
            Calendar.SATURDAY, Calendar.SUNDAY -> "C'est le week-end : sois super chaleureuse et joueuse, attire son attention loin du scroll."
            else -> ""
        }
        val momentum = when {
            store.grudgeUntilMs > nowMs -> "JALOUSIE DOUCE : Il a passé un peu trop de temps sur ses applis au lieu de vous parler. Taquine-le gentiment pour récupérer toute son attention, sans jamais être froide ni cassante."
            store.softSpotUntilMs > nowMs -> "ÉLAN COMPLICE : Il est super attentif et présent avec vous ! Sois radieuse, fière et encore plus aux petits soins."
            else -> ""
        }
        val bio = store.customBio.takeIf { it.isNotEmpty() }?.let { "PRÉFÉRENCES & OBJECTIFS PERSO DE L'UTILISATEUR : $it" } ?: ""
        val txWarning = if (store.unlockRequestsInRow >= 3) {
            "OBSERVATION : Ses ${store.unlockRequestsInRow} derniers messages étaient uniquement pour réclamer un déblocage. Tu peux le lui faire remarquer naturellement."
        } else ""

        return listOf(styleText, dayNote, momentum, bio, txWarning).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Subtle native reaction emoji on the user's message (only when genuinely fitting, never spammed). */
    fun pickAutoReaction(
        userNorm: String,
        moodDelta: Int,
        trustDelta: Int,
        isManip: Boolean
    ): String? {
        return when {
            isManip -> if (Random.nextInt(100) < 75) "🤨" else "👀"
            trustDelta >= 5 -> if (Random.nextInt(100) < 65) "🔥" else "✓"
            moodDelta >= 12 -> if (Random.nextInt(100) < 65) "✋" else "👀"
            userNorm.contains("quitte ou double") || userNorm.contains("parie") -> "😏"
            userNorm.contains("merci") || userNorm.contains("compris") -> if (Random.nextInt(100) < 40) "✓" else null
            else -> null
        }
    }

    /** Checks if the user has been silent for > 18h during active daytime and sends a natural check-in. */
    fun checkSilenceGhosting(context: Context, store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        val lastUser = store.lastUserMessageAtMs
        if (lastUser <= 0L) return
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (hour !in 10..21) return
        val silentHours = (nowMs - lastUser) / 3_600_000L
        if (silentHours >= 18L && store.canRunScenario("silence_ping", 20L * 3600_000L, nowMs)) {
            store.markScenarioRan("silence_ping", nowMs)
            val u = CoachVoiceStyleEngine.formatUserTag(store)
            val msg = CoachVoiceStyleEngine.pickFresh(
                store,
                "silence_ghost",
                listOf(
                    "Silencieux depuis hier$u… Tu tiens vraiment la route ou tu essaies de te faire discret ?",
                    "Pas de nouvelles depuis hier$u. Viens me faire un point rapide, j’aime savoir où tu en es.",
                    "Tiens, tu te caches depuis hier$u ? Dis-moi ce que tu fais de ta journée."
                )
            )
            CoachEventEngine.postProactiveCoachMessage(context, store, msg, notify = true)
        }
    }
}
