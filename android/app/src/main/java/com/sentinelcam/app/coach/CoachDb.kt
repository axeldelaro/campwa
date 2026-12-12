package com.sentinelcam.app.coach

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build

data class CoachMessage(
    val id: String,
    val timestamp: Long,
    val sender: String, // "coach" | "user" | "system"
    val body: String,
    val moodState: String,
    val engineSource: String, // "gemini" | "groq" | "offline" | "system"
    val actionsJson: String = "[]",
    val quoteId: String? = null,
    val challengeId: String? = null,
    val reaction: String? = null,
    val readAt: Long = 0L
)

data class CoachTransaction(
    val id: String,
    val timestamp: Long,
    val kind: String, // "salary" | "pass" | "fine" | "bonus" | "savings_in" | "savings_out" | "challenge" | "advance"
    val amount: Int,
    val balanceAfter: Int,
    val title: String,
    val detail: String
)

data class CoachQuote(
    val id: String,
    val timestamp: Long,
    val expiresAt: Long,
    val kind: String, // "app_pass" | "category_pass" | "free_pass" | "unlock_schedule"
    val targetPkg: String,
    val targetName: String,
    val durationMin: Int,
    val price: Int,
    val status: String // "pending" | "accepted" | "declined" | "expired"
)

data class CoachChallenge(
    val id: String,
    val timestamp: Long,
    val expiresAt: Long,
    val title: String,
    val description: String,
    val category: String, // "focus" | "no_social" | "sport" | "work" | "sleep" | "savings"
    val durationMin: Int,
    val rewardCredits: Int,
    val status: String, // "proposed" | "active" | "completed" | "failed"
    val startedAt: Long,
    val verifyMode: String, // "timer_focus" | "app_abstinence" | "honor"
    val forbiddenPkgsJson: String = "[]"
)

data class CoachPass(
    val id: String,
    val targetPkg: String, // packageName, "cat:<name>", or "__global__"
    val targetName: String,
    val grantedAt: Long,
    val expiresAt: Long,
    val warned5m: Boolean
)

data class CoachMemoryItem(
    val id: Long,
    val timestamp: Long,
    val fact: String,
    val weight: Int
)

data class CoachRuleItem(
    val id: String,
    val timestamp: Long,
    val text: String,
    val violations: Int = 0
)

data class CoachScheduledPing(
    val id: String,
    val triggerAt: Long,
    val promptText: String,
    val kind: String // "followup" | "checkin" | "audit"
)

/**
 * Dedicated SQLite WAL database for the Autonomous AI Coach:
 * stores SMS chat history, deterministic virtual wallet ledger, interactive pass quotes,
 * active/proposed challenges, active paid passes, and persistent human memory facts.
 */
class CoachDb private constructor(context: Context) : SQLiteOpenHelper(
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        context.applicationContext.createDeviceProtectedStorageContext()
    } else {
        context.applicationContext
    },
    DB_NAME,
    null,
    DB_VERSION
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try {
            db.enableWriteAheadLogging()
        } catch (_: Throwable) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chat_messages (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                sender TEXT NOT NULL,
                body TEXT NOT NULL,
                mood_state TEXT NOT NULL,
                engine_source TEXT NOT NULL,
                actions_json TEXT NOT NULL DEFAULT '[]',
                quote_id TEXT,
                challenge_id TEXT,
                reaction TEXT,
                read_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_msg_ts ON chat_messages(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ledger_tx (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                kind TEXT NOT NULL,
                amount INTEGER NOT NULL,
                balance_after INTEGER NOT NULL,
                title TEXT NOT NULL,
                detail TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_tx_ts ON ledger_tx(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_quotes (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                kind TEXT NOT NULL,
                target_pkg TEXT NOT NULL,
                target_name TEXT NOT NULL,
                duration_min INTEGER NOT NULL,
                price INTEGER NOT NULL,
                status TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_quotes_ts ON coach_quotes(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_challenges (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                category TEXT NOT NULL,
                duration_min INTEGER NOT NULL,
                reward_credits INTEGER NOT NULL,
                status TEXT NOT NULL,
                started_at INTEGER NOT NULL DEFAULT 0,
                verify_mode TEXT NOT NULL DEFAULT 'honor',
                forbidden_pkgs_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_chal_ts ON coach_challenges(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_passes (
                id TEXT PRIMARY KEY,
                target_pkg TEXT NOT NULL,
                target_name TEXT NOT NULL,
                granted_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                warned_5m INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_pass_exp ON coach_passes(expires_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_memory (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                fact TEXT NOT NULL,
                weight INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_mem_ts ON coach_memory(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_rules (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                rule_text TEXT NOT NULL,
                violations INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_scheduled_pings (
                id TEXT PRIMARY KEY,
                trigger_at INTEGER NOT NULL,
                prompt_text TEXT NOT NULL,
                kind TEXT NOT NULL DEFAULT 'followup',
                fired INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_pings_at ON coach_scheduled_pings(trigger_at ASC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        if (oldVersion < 3) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN reaction TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN read_at INTEGER NOT NULL DEFAULT 0") } catch (_: Throwable) {}
        }
    }

    /* ==================== CHAT MESSAGES ==================== */

    fun insertMessage(msg: CoachMessage) {
        try {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("id", msg.id)
                put("ts", msg.timestamp)
                put("sender", msg.sender)
                put("body", msg.body.take(1800))
                put("mood_state", msg.moodState)
                put("engine_source", msg.engineSource)
                put("actions_json", msg.actionsJson)
                if (msg.quoteId != null) put("quote_id", msg.quoteId) else putNull("quote_id")
                if (msg.challengeId != null) put("challenge_id", msg.challengeId) else putNull("challenge_id")
                if (msg.reaction != null) put("reaction", msg.reaction) else putNull("reaction")
                put("read_at", msg.readAt)
            }
            db.insertWithOnConflict("chat_messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                """
                DELETE FROM chat_messages WHERE id NOT IN (
                    SELECT id FROM chat_messages ORDER BY ts DESC LIMIT 350
                )
                """.trimIndent()
            )
        } catch (_: Throwable) {
        }
    }

    fun markMessageRead(msgId: String, readAtMs: Long = System.currentTimeMillis()) {
        try {
            val cv = ContentValues().apply { put("read_at", readAtMs) }
            writableDatabase.update("chat_messages", cv, "id = ?", arrayOf(msgId))
        } catch (_: Throwable) {
        }
    }

    fun setMessageReaction(msgId: String, emoji: String) {
        val clean = emoji.trim().take(8)
        if (clean.isEmpty()) return
        try {
            val cv = ContentValues().apply { put("reaction", clean) }
            writableDatabase.update("chat_messages", cv, "id = ?", arrayOf(msgId))
        } catch (_: Throwable) {
        }
    }

    fun queryRecentMessages(limit: Int = 80): List<CoachMessage> {
        val out = ArrayList<CoachMessage>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, sender, body, mood_state, engine_source, actions_json, quote_id, challenge_id, reaction, read_at
                FROM chat_messages ORDER BY ts DESC LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 200).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachMessage(
                            id = c.getString(0),
                            timestamp = c.getLong(1),
                            sender = c.getString(2),
                            body = c.getString(3),
                            moodState = c.getString(4),
                            engineSource = c.getString(5),
                            actionsJson = c.getString(6) ?: "[]",
                            quoteId = if (c.isNull(7)) null else c.getString(7),
                            challengeId = if (c.isNull(8)) null else c.getString(8),
                            reaction = if (c.isNull(9)) null else c.getString(9),
                            readAt = c.getLong(10)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        out.reverse()
        return out
    }

    /* ==================== LEDGER TRANSACTIONS ==================== */

    fun insertTransaction(tx: CoachTransaction) {
        try {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("id", tx.id)
                put("ts", tx.timestamp)
                put("kind", tx.kind)
                put("amount", tx.amount)
                put("balance_after", tx.balanceAfter)
                put("title", tx.title.take(100))
                put("detail", tx.detail.take(220))
            }
            db.insertWithOnConflict("ledger_tx", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                """
                DELETE FROM ledger_tx WHERE id NOT IN (
                    SELECT id FROM ledger_tx ORDER BY ts DESC LIMIT 250
                )
                """.trimIndent()
            )
        } catch (_: Throwable) {
        }
    }

    fun queryRecentTransactions(limit: Int = 60): List<CoachTransaction> {
        val out = ArrayList<CoachTransaction>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, ts, kind, amount, balance_after, title, detail FROM ledger_tx ORDER BY ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 150).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachTransaction(
                            id = c.getString(0),
                            timestamp = c.getLong(1),
                            kind = c.getString(2),
                            amount = c.getInt(3),
                            balanceAfter = c.getInt(4),
                            title = c.getString(5),
                            detail = c.getString(6)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /* ==================== INTERACTIVE QUOTES ==================== */

    fun upsertQuote(q: CoachQuote) {
        try {
            val cv = ContentValues().apply {
                put("id", q.id)
                put("ts", q.timestamp)
                put("expires_at", q.expiresAt)
                put("kind", q.kind)
                put("target_pkg", q.targetPkg)
                put("target_name", q.targetName.take(80))
                put("duration_min", q.durationMin)
                put("price", q.price)
                put("status", q.status)
            }
            writableDatabase.insertWithOnConflict("coach_quotes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun getQuote(id: String): CoachQuote? {
        return try {
            readableDatabase.rawQuery(
                "SELECT id, ts, expires_at, kind, target_pkg, target_name, duration_min, price, status FROM coach_quotes WHERE id = ?",
                arrayOf(id)
            ).use { c ->
                if (c.moveToFirst()) {
                    CoachQuote(
                        id = c.getString(0),
                        timestamp = c.getLong(1),
                        expiresAt = c.getLong(2),
                        kind = c.getString(3),
                        targetPkg = c.getString(4),
                        targetName = c.getString(5),
                        durationMin = c.getInt(6),
                        price = c.getInt(7),
                        status = c.getString(8)
                    )
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun queryRecentQuotes(limit: Int = 25): List<CoachQuote> {
        val out = ArrayList<CoachQuote>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, ts, expires_at, kind, target_pkg, target_name, duration_min, price, status FROM coach_quotes ORDER BY ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 60).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachQuote(
                            id = c.getString(0),
                            timestamp = c.getLong(1),
                            expiresAt = c.getLong(2),
                            kind = c.getString(3),
                            targetPkg = c.getString(4),
                            targetName = c.getString(5),
                            durationMin = c.getInt(6),
                            price = c.getInt(7),
                            status = c.getString(8)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun getLatestPendingQuote(nowMs: Long = System.currentTimeMillis()): CoachQuote? {
        return queryRecentQuotes(10).firstOrNull { it.status == "pending" && it.expiresAt > nowMs }
    }

    fun updateQuoteStatus(id: String, status: String) {
        try {
            val cv = ContentValues().apply { put("status", status) }
            writableDatabase.update("coach_quotes", cv, "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    /** Anti-exploit: expire any older pending quote for the same target when issuing a fresh price quote! */
    fun expirePendingQuotesForTarget(targetPkg: String) {
        try {
            val cv = ContentValues().apply { put("status", "expired") }
            writableDatabase.update("coach_quotes", cv, "target_pkg = ? AND status = 'pending'", arrayOf(targetPkg))
        } catch (_: Throwable) {
        }
    }

    /* ==================== CHALLENGES ==================== */

    fun upsertChallenge(ch: CoachChallenge) {
        try {
            val cv = ContentValues().apply {
                put("id", ch.id)
                put("ts", ch.timestamp)
                put("expires_at", ch.expiresAt)
                put("title", ch.title.take(90))
                put("description", ch.description.take(260))
                put("category", ch.category)
                put("duration_min", ch.durationMin)
                put("reward_credits", ch.rewardCredits)
                put("status", ch.status)
                put("started_at", ch.startedAt)
                put("verify_mode", ch.verifyMode)
                put("forbidden_pkgs_json", ch.forbiddenPkgsJson)
            }
            writableDatabase.insertWithOnConflict("coach_challenges", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun getChallenge(id: String): CoachChallenge? {
        return try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, expires_at, title, description, category, duration_min, reward_credits,
                       status, started_at, verify_mode, forbidden_pkgs_json
                FROM coach_challenges WHERE id = ?
                """.trimIndent(),
                arrayOf(id)
            ).use { c ->
                if (c.moveToFirst()) readChallenge(c) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun queryChallenges(limit: Int = 25): List<CoachChallenge> {
        val out = ArrayList<CoachChallenge>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, expires_at, title, description, category, duration_min, reward_credits,
                       status, started_at, verify_mode, forbidden_pkgs_json
                FROM coach_challenges ORDER BY ts DESC LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 60).toString())
            ).use { c ->
                while (c.moveToNext()) out.add(readChallenge(c))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun readChallenge(c: android.database.Cursor): CoachChallenge = CoachChallenge(
        id = c.getString(0),
        timestamp = c.getLong(1),
        expiresAt = c.getLong(2),
        title = c.getString(3),
        description = c.getString(4),
        category = c.getString(5),
        durationMin = c.getInt(6),
        rewardCredits = c.getInt(7),
        status = c.getString(8),
        startedAt = c.getLong(9),
        verifyMode = c.getString(10) ?: "honor",
        forbiddenPkgsJson = c.getString(11) ?: "[]"
    )

    /* ==================== ACTIVE PAID PASSES ==================== */

    fun upsertPass(p: CoachPass) {
        try {
            val cv = ContentValues().apply {
                put("id", p.id)
                put("target_pkg", p.targetPkg)
                put("target_name", p.targetName.take(80))
                put("granted_at", p.grantedAt)
                put("expires_at", p.expiresAt)
                put("warned_5m", if (p.warned5m) 1 else 0)
            }
            writableDatabase.insertWithOnConflict("coach_passes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryActivePasses(nowMs: Long = System.currentTimeMillis()): List<CoachPass> {
        val out = ArrayList<CoachPass>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, target_pkg, target_name, granted_at, expires_at, warned_5m FROM coach_passes WHERE expires_at > ? ORDER BY expires_at ASC",
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachPass(
                            id = c.getString(0),
                            targetPkg = c.getString(1),
                            targetName = c.getString(2),
                            grantedAt = c.getLong(3),
                            expiresAt = c.getLong(4),
                            warned5m = c.getInt(5) == 1
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun queryRecentlyExpiredPasses(nowMs: Long = System.currentTimeMillis()): List<CoachPass> {
        val out = ArrayList<CoachPass>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, target_pkg, target_name, granted_at, expires_at, warned_5m FROM coach_passes WHERE expires_at <= ?",
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachPass(
                            id = c.getString(0),
                            targetPkg = c.getString(1),
                            targetName = c.getString(2),
                            grantedAt = c.getLong(3),
                            expiresAt = c.getLong(4),
                            warned5m = c.getInt(5) == 1
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun markPassWarned5m(id: String) {
        try {
            val cv = ContentValues().apply { put("warned_5m", 1) }
            writableDatabase.update("coach_passes", cv, "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun deletePass(id: String) {
        try {
            writableDatabase.delete("coach_passes", "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun deletePassesForTarget(targetPkg: String) {
        try {
            writableDatabase.delete("coach_passes", "target_pkg = ?", arrayOf(targetPkg))
        } catch (_: Throwable) {
        }
    }

    /* ==================== LONG-TERM MEMORY FACTS ==================== */

    fun insertMemory(fact: String, weight: Int = 2, timestamp: Long = System.currentTimeMillis()) {
        val clean = fact.trim().take(200)
        if (clean.length < 6) return
        try {
            val db = writableDatabase
            // Avoid near-exact duplicates
            val existing = queryMemories(20)
            if (existing.any { it.fact.equals(clean, ignoreCase = true) }) return
            val cv = ContentValues().apply {
                put("ts", timestamp)
                put("fact", clean)
                put("weight", weight.coerceIn(1, 5))
            }
            db.insert("coach_memory", null, cv)
            db.execSQL(
                """
                DELETE FROM coach_memory WHERE id NOT IN (
                    SELECT id FROM coach_memory ORDER BY weight DESC, ts DESC LIMIT 35
                )
                """.trimIndent()
            )
        } catch (_: Throwable) {
        }
    }

    fun queryMemories(limit: Int = 12): List<CoachMemoryItem> {
        val out = ArrayList<CoachMemoryItem>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, ts, fact, weight FROM coach_memory ORDER BY weight DESC, ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 35).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachMemoryItem(c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /* ==================== CUSTOM HOUSE RULES & SCHEDULED CHECK-INS (v38) ==================== */

    fun upsertRule(rule: CoachRuleItem) {
        try {
            val existing = queryRules(12)
            if (existing.any { it.text.equals(rule.text, ignoreCase = true) }) return
            val cv = ContentValues().apply {
                put("id", rule.id)
                put("ts", rule.timestamp)
                put("rule_text", rule.text.trim().take(160))
                put("violations", rule.violations)
            }
            writableDatabase.insertWithOnConflict("coach_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.execSQL(
                "DELETE FROM coach_rules WHERE id NOT IN (SELECT id FROM coach_rules ORDER BY ts DESC LIMIT 10)"
            )
        } catch (_: Throwable) {
        }
    }

    fun deleteRule(idOrQuery: String) {
        try {
            val clean = idOrQuery.trim()
            if (clean.isEmpty()) return
            writableDatabase.delete("coach_rules", "id = ? OR LOWER(rule_text) LIKE ?", arrayOf(clean, "%${clean.lowercase()}%"))
        } catch (_: Throwable) {
        }
    }

    fun queryRules(limit: Int = 10): List<CoachRuleItem> {
        val out = ArrayList<CoachRuleItem>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, ts, rule_text, violations FROM coach_rules ORDER BY ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 20).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachRuleItem(c.getString(0), c.getLong(1), c.getString(2), c.getInt(3)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun schedulePing(ping: CoachScheduledPing) {
        try {
            val cv = ContentValues().apply {
                put("id", ping.id)
                put("trigger_at", ping.triggerAt)
                put("prompt_text", ping.promptText.trim().take(240))
                put("kind", ping.kind)
                put("fired", 0)
            }
            writableDatabase.insertWithOnConflict("coach_scheduled_pings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.delete("coach_scheduled_pings", "fired = 1 AND trigger_at < ?", arrayOf((System.currentTimeMillis() - 86_400_000L).toString()))
        } catch (_: Throwable) {
        }
    }

    fun popDueScheduledPings(nowMs: Long = System.currentTimeMillis()): List<CoachScheduledPing> {
        val out = ArrayList<CoachScheduledPing>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, trigger_at, prompt_text, kind FROM coach_scheduled_pings WHERE fired = 0 AND trigger_at <= ? ORDER BY trigger_at ASC LIMIT 4",
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachScheduledPing(c.getString(0), c.getLong(1), c.getString(2), c.getString(3)))
                }
            }
            for (p in out) {
                val cv = ContentValues().apply { put("fired", 1) }
                writableDatabase.update("coach_scheduled_pings", cv, "id = ?", arrayOf(p.id))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun queryUpcomingPings(nowMs: Long = System.currentTimeMillis()): List<CoachScheduledPing> {
        val out = ArrayList<CoachScheduledPing>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, trigger_at, prompt_text, kind FROM coach_scheduled_pings WHERE fired = 0 AND trigger_at > ? ORDER BY trigger_at ASC LIMIT 5",
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachScheduledPing(c.getString(0), c.getLong(1), c.getString(2), c.getString(3)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun clearAll() {
        try {
            val db = writableDatabase
            db.delete("chat_messages", null, null)
            db.delete("ledger_tx", null, null)
            db.delete("coach_quotes", null, null)
            db.delete("coach_challenges", null, null)
            db.delete("coach_passes", null, null)
            db.delete("coach_memory", null, null)
            db.delete("coach_rules", null, null)
            db.delete("coach_scheduled_pings", null, null)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val DB_NAME = "coach_autonomous_v37.db"
        private const val DB_VERSION = 3

        @Volatile
        private var instance: CoachDb? = null

        fun get(context: Context): CoachDb {
            return instance ?: synchronized(this) {
                instance ?: CoachDb(context).also { instance = it }
            }
        }
    }
}
