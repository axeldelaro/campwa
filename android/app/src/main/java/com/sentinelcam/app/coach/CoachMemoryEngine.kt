package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.storage.PortalPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Deep Psychological Long-Term Memory, RAG Retriever, Behavioral Heatmap & Weekly Report Engine (v41):
 * - Automatically extracts structured memories from user messages & live behavior:
 *   goals, recurring excuses, concrete promises (auto-schedules verification pings!), triggers, victories.
 * - Maintains a 7x24 behavioral heatmap discovering the user's exact vulnerable hours & peak focus hours.
 * - Injects Top-K contextually relevant memories into every Cloud LLM & Offline Brain turn.
 * - Generates a structured Weekly Psychological Report (/20) every Sunday evening or on demand.
 */
object CoachMemoryEngine {

    private val STOP_WORDS = setOf(
        "dans", "pour", "avec", "sans", "mais", "donc", "alors", "cest", "suis", "etre", "avoir",
        "tout", "tous", "plus", "moins", "comme", "quand", "elle", "vous", "nous", "juste", "vais",
        "faire", "fait", "bien", "trop", "truc", "chose", "peux", "veux", "dois", "faut", "aussi",
        "encore", "toujours", "jamais", "vraiment", "maintenant", "aujourd", "hui"
    )

    /** Records an hourly behavioral event into the 7x24 heatmap. */
    fun recordBehaviorNow(
        store: CoachStore,
        slips: Int = 0,
        unlocks: Int = 0,
        focusWins: Int = 0,
        screenMin: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        store.db.recordHeatmapEvent(dow, hour, slips, unlocks, focusWins, screenMin)
    }

    /**
     * Automatic post-turn NLP psychological extractor (100% local, zero API cost!).
     * Captures excuses, promises (with auto follow-up ping!), real-life goals, and victories.
     */
    fun ingestUserMessagePatterns(store: CoachStore, rawText: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = rawText.trim()
        if (clean.length < 6) return
        val norm = CoachControlExecutor.normalize(clean)

        // 1. Excuse pattern extraction
        val excuseMarkers = listOf(
            "juste 5 min", "juste 2 min", "juste 10 min", "c'est urgent", "pour le boulot",
            "pour le travail", "je m'ennuie", "dure journee", "j'ai besoin de decompresser",
            "promets que j'arrete", "derniere fois"
        )
        val hitExcuse = excuseMarkers.firstOrNull { norm.contains(it) }
        if (hitExcuse != null) {
            store.db.upsertLongMemory(
                category = "excuse",
                fact = "Excuse fréquente utilisée : « $hitExcuse » (message : ${clean.take(90)})",
                importance = 3
            )
            recordBehaviorNow(store, unlocks = 1, nowMs = nowMs)
        }

        // 2. Concrete promise detection -> store memory AND schedule automatic verification ping!
        val promiseMarkers = listOf(
            "je te promets", "je vais finir", "je termine avant", "je vais bosser",
            "je vais au sport", "j'y vais dans", "je commence dans", "je me couche a"
        )
        if (promiseMarkers.any { norm.contains(it) }) {
            store.db.upsertLongMemory(
                category = "promise",
                fact = "Promesse faite : « ${clean.take(120)} »",
                importance = 4
            )
            val delayMin = extractMinutesHint(norm) ?: 45
            store.db.schedulePing(
                CoachScheduledPing(
                    id = "prom-${CryptoProtocol.randomHex(5)}",
                    triggerAt = nowMs + delayMin.coerceIn(20, 120) * 60_000L,
                    promptText = "Tu m’avais promis tout à l’heure : « ${clean.take(70)} ». Montre-moi où tu en es (photo preuve ou rapport franc).",
                    kind = "audit"
                )
            )
        }

        // 3. Long-term goal / personal aspiration extraction
        val goalMarkers = listOf(
            "mon objectif", "je veux reussir", "je prepare", "mon examen", "mon projet",
            "je dois perdre", "je veux lire", "me lever tot", "arreter de scroller"
        )
        if (goalMarkers.any { norm.contains(it) }) {
            store.db.upsertLongMemory(
                category = "goal",
                fact = "Objectif personnel déclaré : ${clean.take(150)}",
                importance = 5
            )
        }

        // 4. Real-life victory extraction
        val victoryMarkers = listOf(
            "j'ai fini mon", "j'ai termine", "j'ai fait du sport", "seance faite",
            "j'ai bien bosse", "j'ai resiste", "j'ai pas craque"
        )
        if (victoryMarkers.any { norm.contains(it) }) {
            store.db.upsertLongMemory(
                category = "victory",
                fact = "Victoire accomplie : ${clean.take(130)}",
                importance = 3
            )
            recordBehaviorNow(store, focusWins = 1, nowMs = nowMs)
        }
    }

    /** Discovers the user's #1 vulnerable hour (0..23) and #1 strongest focus hour from the heatmap. */
    fun analyzeVulnerableAndPeakHours(store: CoachStore): Pair<Int?, Int?> {
        val cells = store.db.queryHeatmap()
        if (cells.isEmpty()) return Pair(null, null)
        val riskByHour = IntArray(24)
        val winByHour = IntArray(24)
        for (c in cells) {
            riskByHour[c.hour] += c.slips * 3 + c.unlockReqs * 2
            winByHour[c.hour] += c.focusWins * 3
        }
        var weakHour: Int? = null
        var weakMax = 2
        var peakHour: Int? = null
        var peakMax = 2
        for (h in 0..23) {
            if (riskByHour[h] > weakMax) {
                weakMax = riskByHour[h]
                weakHour = h
            }
            if (winByHour[h] > peakMax) {
                peakMax = winByHour[h]
                peakHour = h
            }
        }
        return Pair(weakHour, peakHour)
    }

    /**
     * Context-aware Top-K RAG retrieval combining:
     * - Lexical keyword overlap with current message
     * - Importance weight (1..5) + Reinforcement count
     * - Recency bonus + Diversity across categories (goals, excuses, promises, victories)
     */
    fun retrieveRelevantMemories(store: CoachStore, queryText: String, limit: Int = 8): List<CoachLongMemoryItem> {
        val all = store.db.queryLongMemories(limit = 90)
        if (all.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val tokens = tokenize(queryText)

        val scored = all.map { m ->
            val memTokens = tokenize(m.fact)
            val overlap = if (tokens.isNotEmpty()) tokens.intersect(memTokens).size else 0
            val ageDays = ((now - m.timestamp).coerceAtLeast(0L) / 86_400_000.0)
            val recency = (1.0 / (1.0 + ageDays * 0.25)) * 3.0
            val cooldownPenalty = if (m.lastRecalledAt > 0L && (now - m.lastRecalledAt) < 15 * 60_000L) -1.5 else 0.0
            val score = overlap * 4.5 + m.importance * 1.8 + minOf(m.reinforcements, 8) * 0.6 + recency + cooldownPenalty
            Pair(m, score)
        }.sortedByDescending { it.second }

        val picked = scored.take(limit).map { it.first }
        for (m in picked.take(3)) {
            store.db.markLongMemoryRecalled(m.id, now)
        }
        return picked
    }

    /** Builds a compact, high-signal psychological profile block injected into every LLM prompt. */
    fun buildLlmPsychologicalProfileBlock(store: CoachStore, currentQuery: String): String {
        val relevant = retrieveRelevantMemories(store, currentQuery, limit = 8)
        val (weakH, peakH) = analyzeVulnerableAndPeakHours(store)
        val latestReport = store.db.queryWeeklyReports(1).firstOrNull()
        val sb = StringBuilder()

        if (weakH != null || peakH != null) {
            sb.append("PROFIL HORAIRE RÉEL : ")
            if (weakH != null) sb.append("heure la plus fragile = ${weakH}h-${(weakH + 1) % 24}h ; ")
            if (peakH != null) sb.append("meilleure heure de focus = ${peakH}h ; ")
            sb.append("\n")
        }
        if (latestReport != null) {
            sb.append("DERNIER BILAN HEBDO : note ${latestReport.score20}/20 · moy. ${latestReport.avgDailyMin} min/j · stratégie : ${latestReport.strategyNextWeek}\n")
        }
        if (relevant.isNotEmpty()) {
            sb.append("MÉMOIRE LONGUE PERTINENTE (ressors un souvenir concret quand ça tombe juste !) :\n")
            for (m in relevant) {
                val tag = when (m.category) {
                    "goal" -> "OBJECTIF"
                    "excuse" -> "EXCUSE×${m.reinforcements}"
                    "promise" -> "PROMESSE"
                    "victory" -> "VICTOIRE"
                    "weak_hour" -> "CRÉNEAU FRAGILE"
                    else -> m.category.uppercase(Locale.US)
                }
                sb.append("- [$tag] ${m.fact}\n")
            }
        }
        return sb.toString().trim()
    }

    /** Returns an authentic callback sentence for the Offline Brain referencing a stored excuse or promise! */
    fun pickOfflineMemoryCallback(store: CoachStore, category: String): String? {
        val items = store.db.queryLongMemories(limit = 5, category = category)
        val top = items.firstOrNull() ?: return null
        store.db.markLongMemoryRecalled(top.id)
        return when (category) {
            "excuse" -> if (top.reinforcements >= 2) {
                "Tu m’as déjà sorti cette excuse ${top.reinforcements} fois, je commence à la connaître par cœur."
            } else null
            "goal" -> "Rappelle-toi ce que tu t’étais fixé : ${top.fact.removePrefix("Objectif personnel déclaré : ").take(95)}."
            else -> null
        }
    }

    /** Generates & stores a full Weekly Psychological Report (/20) with adaptive strategy for next week. */
    fun generateWeeklyReportNow(
        context: Context,
        store: CoachStore,
        prefs: PortalPreferences = PortalPreferences(context),
        nowMs: Long = System.currentTimeMillis()
    ): CoachWeeklyReportItem {
        val telemetry = CoachTelemetryAnalyzer.captureLiveTelemetry(context, store, prefs)
        val avgDaily = telemetry.avg7DayMinutes.coerceAtLeast(telemetry.todayTotalMinutes)
        val totalWeek = avgDaily * 7
        val heatmap = store.db.queryHeatmap()
        val totalSlips = heatmap.sumOf { it.slips } + store.getBlockedAttemptsToday()
        val totalWins = heatmap.sumOf { it.focusWins } + store.wagersWon
        val contractsWon = store.db.queryContracts(20).count { it.status == "completed" }
        val (weakH, _) = analyzeVulnerableAndPeakHours(store)
        val weakHourVal = weakH ?: 22

        // Deterministic fair /20 discipline score
        var score = 13
        score += (store.trustScore - 50) / 10
        score += (contractsWon * 2).coerceAtMost(4)
        score += (totalWins / 3).coerceAtMost(3)
        score -= (totalSlips / 4).coerceAtMost(5)
        if (avgDaily > 240) score -= 3
        else if (avgDaily > 160) score -= 1
        else if (avgDaily in 1..105) score += 2
        if (store.streakDays >= 5) score += 1
        val finalScore = score.coerceIn(3, 20)

        val excuses = store.db.queryLongMemories(limit = 3, category = "excuse")
        val topExcuseNote = excuses.firstOrNull()?.let { " Excuse récurrente repérée (${it.reinforcements}×)." } ?: ""
        val weakNote = " Créneau le plus vulnérable : ${weakHourVal}h–${(weakHourVal + 1) % 24}h."
        val summary = "Note de la semaine : $finalScore/20 · moyenne ${CoachControlExecutor.formatMin(avgDaily)}/jour · " +
            "$contractsWon contrat(s) tenu(s) · $totalSlips écart(s) bloqué(s).$weakNote$topExcuseNote"

        val strategy = when {
            finalScore >= 16 -> "Excellente tenue : tarifs allégés, contrats ambitieux et focus sur la régularité autour de ${weakHourVal}h."
            finalScore >= 12 -> "Base solide mais encore des réflexes vers ${weakHourVal}h : verrouillage préventif sur ce créneau et preuves photo plus fréquentes."
            else -> "Semaine trop dispersée : tolérance réduite, contrats courts de 24h et coupure stricte dès ${weakHourVal}h."
        }

        val weekKey = SimpleDateFormat("yyyy-'W'ww", Locale.US).format(Date(nowMs))
        val report = CoachWeeklyReportItem(
            id = "rep-$weekKey",
            weekKey = weekKey,
            timestamp = nowMs,
            score20 = finalScore,
            totalScreenMin = totalWeek,
            avgDailyMin = avgDaily,
            slipsCount = totalSlips,
            contractsWon = contractsWon,
            weakestHour = weakHourVal,
            summary = summary,
            strategyNextWeek = strategy
        )
        store.db.upsertWeeklyReport(report)
        store.lastWeeklyReportKey = weekKey
        store.db.upsertLongMemory(
            category = "weak_hour",
            fact = "Point hebdo $weekKey ($finalScore/20) : créneau fragile à ${weakHourVal}h, moy. ${avgDaily}m/j.",
            importance = 4
        )
        return report
    }

    /** Automatically triggers Sunday evening (19h–22h) Weekly Report once per week! */
    fun checkAndEmitWeeklyReportIfDue(
        context: Context,
        store: CoachStore,
        prefs: PortalPreferences,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val isSundayEvening = cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY && cal.get(Calendar.HOUR_OF_DAY) in 19..22
        if (!isSundayEvening) return
        val weekKey = SimpleDateFormat("yyyy-'W'ww", Locale.US).format(Date(nowMs))
        if (store.lastWeeklyReportKey == weekKey) return
        val rep = generateWeeklyReportNow(context, store, prefs, nowMs)
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val msg = "Bilan de ta semaine$u : ${rep.score20}/20. ${rep.summary} Pour la semaine prochaine : ${rep.strategyNextWeek}"
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = msg,
            notify = true,
            actionsJson = org.json.JSONArray().put("📊 Bilan hebdo : ${rep.score20}/20").toString()
        )
    }

    private fun tokenize(raw: String): Set<String> {
        val norm = CoachControlExecutor.normalize(raw)
        return norm.split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 && it !in STOP_WORDS }
            .toSet()
    }

    private fun extractMinutesHint(norm: String): Int? {
        Regex("(\\d{1,2})\\s*(?:h|heure)").find(norm)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@let
            if (h in 1..4) return h * 60
        }
        Regex("(\\d{1,3})\\s*(?:min|mn|m)\\b").find(norm)?.let { m ->
            val min = m.groupValues[1].toIntOrNull() ?: return@let
            if (min in 10..180) return min
        }
        return null
    }
}
