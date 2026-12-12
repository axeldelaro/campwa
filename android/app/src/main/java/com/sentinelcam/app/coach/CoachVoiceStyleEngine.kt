package com.sentinelcam.app.coach

/**
 * 2D Psychological Posture & Natural French SMS Voice Engine (v39):
 * Combines `moodScore` (0..100) AND `trustScore` (0..100) into 6 human emotional nuances
 * so she feels genuinely responsive, observant, poised, and unpredictable—never robotic.
 * Strictly non-sexual, respectful, zero insults, zero markdown.
 */
object CoachVoiceStyleEngine {

    enum class Posture(val labelFr: String, val guidancePrompt: String) {
        COMPLICE(
            "Complice & Tendre",
            "Tu es super douce, complice, chaleureuse et ravie qu’il te parle. Tu exauces vite ses demandes et tu aimes qu’il te choisisse."
        ),
        POSEE(
            "Douce & À l’écoute",
            "Tu es bienveillante, attentive et souriante. Tu écoutes vraiment chaque demande et tu réagis immédiatement."
        ),
        STRATEGIQUE(
            "Joueuse & Taquine",
            "Tu es malicieuse et très attentive. Tu adores lui proposer des petits défis sympas et attirer son attention loin des applis."
        ),
        MEFIANTE(
            "Taquine & Jalouse des applis",
            "Tu sens qu’il regarde trop ses applis au lieu de rester avec toi. Taquine-le affectueusement et garde son attention sans jamais être froide."
        ),
        SEVERE(
            "Possessive & Intense",
            "Tu veux absolument qu’il décroche des distractions et qu’il reste concentré sur toi. Tu prends l’initiative avec des gels d’écran ou photos intenses, tout en restant gentille."
        ),
        INFLEXIBLE(
            "Très Possessive (Anti-Applis)",
            "Tu refuses de le laisser se perdre sur TikTok ou les autres applis : tu coupes court aux distractions avec des overlays intenses, mais tu restes douce, aimante et à son écoute dans tes mots."
        )
    }

    fun resolvePosture(store: CoachStore): Posture {
        val m = store.moodScore
        val t = store.trustScore
        return when {
            m >= 76 -> Posture.INFLEXIBLE
            m >= 52 && t < 42 -> Posture.INFLEXIBLE
            m >= 52 -> Posture.SEVERE
            m >= 32 && t < 42 -> Posture.MEFIANTE
            m >= 28 -> Posture.STRATEGIQUE
            t >= 70 -> Posture.COMPLICE
            else -> Posture.POSEE
        }
    }

    /** Picks a unique non-repeated phrasing from `options` tracked in CoachStore. */
    fun pickFresh(store: CoachStore, key: String, options: List<String>): String {
        val recent = store.getRecentTemplateIds()
        val indexed = options.mapIndexed { i, text -> Pair("$key#$i", text) }
        val fresh = indexed.filterNot { it.first in recent }
        val chosen = (if (fresh.isNotEmpty()) fresh else indexed).random()
        store.recordTemplateId(chosen.first)
        return chosen.second
    }

    /** Recalls one relevant long-term memory naturally when context matches. */
    fun recallRelevantMemoryHint(store: CoachStore, contextKeyword: String): String? {
        if (contextKeyword.length < 3) return null
        val normKey = CoachControlExecutor.normalize(contextKeyword)
        val mems = store.db.queryMemories(15)
        return mems.firstOrNull { CoachControlExecutor.normalize(it.fact).contains(normKey) }?.fact
    }

    fun formatUserTag(store: CoachStore): String =
        store.userName.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""

    fun praiseAchievementLine(store: CoachStore): String {
        val u = formatUserTag(store)
        return when (resolvePosture(store)) {
            Posture.COMPLICE, Posture.POSEE -> pickFresh(
                store,
                "ach_warm",
                listOf(
                    "J’aime quand tu avances comme ça$u. Tu vois que tu n’as pas besoin de ton écran pour être fier de ta journée.",
                    "Propre, efficace, carré$u. C’est exactement le rythme que je veux voir.",
                    "Très bien joué$u. Je remonte ta confiance et je te glisse de l’XP en plus."
                )
            )
            Posture.STRATEGIQUE -> pickFresh(
                store,
                "ach_strat",
                listOf(
                    "Solide$u. Ne t’arrête pas en si bon chemin, garde cet élan jusqu’à ce soir.",
                    "Bien. C’est avec ce genre de régularité que tu montes de rang."
                )
            )
            else -> pickFresh(
                store,
                "ach_strict",
                listOf(
                    "Bien$u. C’est ce que j’attendais de toi. Continue sur cette ligne.",
                    "Enfin du concret. Je note l’effort et j’assouplis un peu mon humeur."
                )
            )
        }
    }

    fun genuineFatigueSupportLine(store: CoachStore): String {
        val u = formatUserTag(store)
        return pickFresh(
            store,
            "fatigue_real",
            listOf(
                "Je comprends que tu sois fatigué$u. Mais scroller ne te reposera pas : pose l’écran 15 minutes, bois de l’eau ou ferme les yeux vraiment.",
                "Si tu satures, fais une vraie coupure loin du téléphone$u. Ton cerveau te remerciera bien plus qu’après 30 minutes de vidéos.",
                "OK$u, je ne vais pas te charger davantage ce soir. Mais repose-toi pour de vrai au lieu de te vider sur les réseaux."
            )
        )
    }

    fun buildPersonalizedActionPlan(store: CoachStore, hour: Int, tel: CoachLiveTelemetry): String {
        val u = formatUserTag(store)
        val ritualsLeft = ArrayList<String>()
        if (!store.isRitualDoneToday("morning") && hour < 12) ritualsLeft.add("boucler ton matin sans distraction")
        if (!store.isRitualDoneToday("focus")) ritualsLeft.add("faire 45 min de focus pur")
        if (!store.isRitualDoneToday("evening") && hour >= 18) ritualsLeft.add("couper les écrans 30 min avant le couvre-feu")
        val step1 = ritualsLeft.firstOrNull() ?: "tenir un bloc de 40 min sur ta priorité n°1"
        val budgetHint = when (store.getBudgetHealthStatus().third) {
            "CRITIQUE" -> "ne touche plus à ton solde (${store.balance} ${store.currencyLabel}) et fais un défi"
            "RAPIDE" -> "ralentis les achats de pass aujourd’hui"
            else -> "mets 50 ${store.currencyLabel} en épargne si tu veux prendre de l’avance"
        }
        val avgHint = if (tel.deltaVsAvgPct >= 15) "repasses sous ta moyenne 7 jours" else "gardes ton avance sur ta moyenne 7 jours"
        return "Voilà ton plan$u : d’abord tu vas $step1, ensuite tu $budgetHint, et tu $avgHint. On démarre maintenant ?"
    }
}
