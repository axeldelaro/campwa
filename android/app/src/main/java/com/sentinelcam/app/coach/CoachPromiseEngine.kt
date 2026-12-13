package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.crypto.CryptoProtocol
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PromiseBreachCatch(
    val promise: CoachPromiseItem,
    val appName: String,
    val minutesHeld: Int
)

/**
 * V51 Verifiable Promise, Lie & Recurring Excuse Engine:
 * - Extracts concrete commitments from the user's own chat messages ("promis je bosse 1h",
 *   "zéro TikTok ce soir", "juste 5 min et je ferme", "je touche plus à Insta") with exact
 *   verbatim quote + clock time ("14h12") + deadline.
 * - Counts every recurring excuse ("c'est urgent", "je suis fatigué", "dure journée",
 *   "juste 2 secondes", "pour le boulot", "dernière fois") so the AI throws exact counts back at him!
 * - Catches promise breaches at 0 ms the instant he opens a forbidden app before deadline!
 */
object CoachPromiseEngine {

    private val EXCUSE_PATTERNS: List<Triple<String, String, List<String>>> = listOf(
        Triple("urgent", "« c’est urgent »", listOf("c'est urgent", "trop urgent", "urgence", "vite fait un truc important")),
        Triple("fatigue", "« je suis fatigué »", listOf("je suis fatigue", "trop fatigue", "creve", "epuise")),
        Triple("hard_day", "« j’ai eu une dure journée »", listOf("dure journee", "grosse journee", "journee de fou", "stresse", "besoin de decompresser")),
        Triple("two_sec", "« juste 2 secondes / 5 min »", listOf("juste 2 secondes", "juste deux secondes", "juste 1 minute", "juste 2 minutes", "juste 5 min", "vite fait")),
        Triple("for_work", "« c’est pour le boulot »", listOf("pour le boulot", "pour le travail", "pour les cours", "pour bosser", "c'est pro")),
        Triple("last_time", "« c’est la dernière fois »", listOf("derniere fois", "apres j'arrete", "promis apres", "plus jamais")),
        Triple("bored", "« je m’ennuie »", listOf("je m'ennuie", "rien a faire", "je me fais chier"))
    )

    private val PROMISE_SIGNALS = listOf(
        "promis", "je te promets", "je jure", "je te jure", "zero ", "plus de ", "je touche plus",
        "je ferme", "je vais bosser", "je bosse", "je travaille", "je vais dormir", "je pose le tel",
        "je lache", "sans ouvrir", "j'arrete "
    )

    /** Analyzes every user chat message for verifiable promises AND recurring excuses! */
    fun ingestUserMessage(context: Context, store: CoachStore, rawText: String, nowMs: Long = System.currentTimeMillis()) {
        val norm = CoachControlExecutor.normalize(rawText)
        if (norm.length < 5) return

        // 1. Track recurring excuses
        for ((key, label, phrases) in EXCUSE_PATTERNS) {
            if (phrases.any { norm.contains(it) }) {
                val count = store.db.bumpExcuseStat(key, label, nowMs)
                if (count >= 2) {
                    store.db.upsertLongMemory(
                        category = "excuse",
                        fact = "Excuse répétitive détectée : $label utilisée $count fois.",
                        importance = if (count >= 4) 5 else 3
                    )
                }
            }
        }

        // 2. Detect verifiable abstention / focus promise
        val looksLikePromise = PROMISE_SIGNALS.any { norm.contains(it) }
        if (!looksLikePromise) return

        val mentionedApp = CoachControlExecutor.resolveInstalledApp(context, norm)
        val durMin = extractPromiseMinutes(norm)
        val targetPkg = mentionedApp?.packageName ?: "__any_distraction__"
        val targetName = mentionedApp?.appName ?: "tes applis distrayantes"
        val clockStr = SimpleDateFormat("HH'h'mm", Locale.FRENCH).format(Date(nowMs))

        val promise = CoachPromiseItem(
            id = "prm-${CryptoProtocol.randomHex(5)}",
            verbatimQuote = rawText.trim().take(160),
            clockLabel = clockStr,
            targetPkg = targetPkg,
            targetName = targetName,
            createdAt = nowMs,
            deadlineAt = nowMs + durMin * 60_000L,
            status = "active"
        )
        store.db.upsertPromise(promise)
        store.db.upsertLongMemory(
            category = "promise",
            fact = "À $clockStr a promis : « ${promise.verbatimQuote.take(90)} » ($targetName, ${durMin}m).",
            importance = 4
        )
    }

    /** Called at 0 ms when the user enters a foreground app — catches broken promises red-handed! */
    fun checkBreachOnAppEntered(
        store: CoachStore,
        pkg: String,
        appName: String,
        nowMs: Long = System.currentTimeMillis()
    ): PromiseBreachCatch? {
        val active = store.db.queryActivePromises(nowMs)
        if (active.isEmpty()) return null
        val hit = active.firstOrNull { p ->
            // Grace of 45 seconds after making the promise so switching out doesn't false-trigger
            (nowMs - p.createdAt) >= 45_000L && (
                p.targetPkg == pkg ||
                    (p.targetPkg == "__any_distraction__" && store.isDistractionPackage(pkg))
                )
        } ?: return null

        val minutesHeld = (((nowMs - hit.createdAt) / 60_000L).toInt()).coerceAtLeast(1)
        val broken = hit.copy(status = "broken", brokenAt = nowMs)
        store.db.upsertPromise(broken)
        store.db.upsertLongMemory(
            category = "pattern",
            fact = "A trahi sa promesse de ${hit.clockLabel} (« ${hit.verbatimQuote.take(70)} ») en ouvrant $appName après $minutesHeld min.",
            importance = 5
        )
        return PromiseBreachCatch(broken, appName, minutesHeld)
    }

    /** Called periodically to reward promises actually kept until deadline (Hot & Cold reinforcement!). */
    fun checkFulfilledPromises(context: Context, store: CoachStore, nowMs: Long = System.currentTimeMillis()) {
        val expired = store.db.queryExpiredActivePromises(nowMs)
        for (p in expired) {
            store.db.upsertPromise(p.copy(status = "kept"))
            store.addDisciplineXp(35)
            store.credit(30, "bonus", "Promesse tenue (${p.targetName})", "Parole respectée depuis ${p.clockLabel}.")
            store.adjustTrust(+6)
            store.adjustMood(-5, "Promesse tenue (${p.targetName})")
            val spk = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
            val u = CoachVoiceStyleEngine.formatUserTag(store)
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = "Tiens$u… tu as vraiment tenu ta promesse de ${p.clockLabel} (« ${p.verbatimQuote.take(65)} »). Je ne t’en pensais pas capable. +30 ${store.currencyLabel} — mais ne prends pas trop la confiance.",
                notify = false,
                actionsJson = JSONArray().put("✓ Promesse tenue (+30 ${store.currencyLabel})").toString(),
                speakerId = spk?.id,
                speakerName = spk?.name
            )
        }
    }

    fun buildLlmBlock(store: CoachStore, nowMs: Long = System.currentTimeMillis()): String {
        val active = store.db.queryActivePromises(nowMs)
        val recentBroken = store.db.queryRecentPromises(6).filter { it.status == "broken" }.take(2)
        val excuses = store.db.queryTopExcuses(4).filter { it.count >= 2 }
        if (active.isEmpty() && recentBroken.isEmpty() && excuses.isEmpty()) return ""

        val sb = StringBuilder()
        if (active.isNotEmpty()) {
            sb.append("PROMESSES ACTIVES DE L’UTILISATEUR (à lui rappeler / surveiller) : ")
            sb.append(active.joinToString(" | ") { p ->
                val rem = ((p.deadlineAt - nowMs) / 60_000L).coerceAtLeast(1L)
                "à ${p.clockLabel} : « ${p.verbatimQuote.take(70)} » (${p.targetName}, ${rem}m rest.)"
            })
            sb.append("\n")
        }
        if (recentBroken.isNotEmpty()) {
            sb.append("MENSONGES RÉCENTS (à retourner contre lui !) : ")
            sb.append(recentBroken.joinToString(" | ") { "a brisé sa promesse de ${it.clockLabel} sur ${it.targetName}" })
            sb.append("\n")
        }
        if (excuses.isNotEmpty()) {
            sb.append("EXCUSES RÉPÉTITIVES DÉMASQUÉES : ")
            sb.append(excuses.joinToString(", ") { "${it.labelFr} (${it.count}×)" })
            sb.append("\n")
        }
        return sb.toString().trim()
    }

    private fun extractPromiseMinutes(norm: String): Int {
        Regex("(\\d{1,2})\\s*h(?:eure|eures)?").find(norm)?.let {
            val h = it.groupValues[1].toIntOrNull() ?: 1
            return (h * 60).coerceIn(20, 240)
        }
        Regex("(\\d{1,3})\\s*(?:min|minute|minutes|m\\b)").find(norm)?.let {
            val m = it.groupValues[1].toIntOrNull() ?: 30
            return m.coerceIn(10, 240)
        }
        if (norm.contains("ce soir") || norm.contains("dormir") || norm.contains("nuit")) return 180
        return 45
    }
}
