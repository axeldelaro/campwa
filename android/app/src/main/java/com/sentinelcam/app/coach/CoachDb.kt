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
    val readAt: Long = 0L,
    val contractId: String? = null,
    val imageThumb: String? = null,
    val proofStatus: String? = null, // "approved" | "rejected" | "pending"
    val speakerId: String? = null,
    val speakerName: String? = null,
    val choicesJson: String = "[]",
    val voiceNoteText: String? = null,
    val isRetracted: Boolean = false,
    val mediaPath: String? = null,
    val mediaType: String? = null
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
    val status: String, // "pending" | "accepted" | "declined" | "expired"
    val quoteMode: String = "standard", // "standard" | "escalating" | "time_debt"
    val debtLockMin: Int = 0,
    val debtStartHour: Int = 20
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

data class CoachLongMemoryItem(
    val id: Long,
    val timestamp: Long,
    val category: String, // "goal" | "excuse" | "weak_hour" | "victory" | "promise" | "trigger" | "preference" | "pattern"
    val fact: String,
    val importance: Int, // 1..5
    val reinforcements: Int,
    val lastRecalledAt: Long
)

data class CoachHeatmapCell(
    val dow: Int, // 1=Sun .. 7=Sat
    val hour: Int, // 0..23
    val slips: Int,
    val unlockReqs: Int,
    val focusWins: Int,
    val screenMin: Int
)

data class CoachContractItem(
    val id: String,
    val timestamp: Long,
    val title: String,
    val description: String,
    val ruleKind: String, // "monk_mode" | "no_social_before_18" | "strict_sleep_23" | "zero_shorts" | "daily_cap_90" | "savings_lock"
    val durationHours: Int,
    val startedAt: Long,
    val expiresAt: Long,
    val rewardCredits: Int,
    val rewardDiscountPct: Int,
    val penaltyCredits: Int,
    val status: String, // "proposed" | "active" | "completed" | "broken" | "declined"
    val breaches: Int
)

data class CoachWeeklyReportItem(
    val id: String,
    val weekKey: String,
    val timestamp: Long,
    val score20: Int,
    val totalScreenMin: Int,
    val avgDailyMin: Int,
    val slipsCount: Int,
    val contractsWon: Int,
    val weakestHour: Int,
    val summary: String,
    val strategyNextWeek: String
)

data class CoachShieldedNotifItem(
    val id: Long,
    val timestamp: Long,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val delivered: Boolean
)

data class CoachShopItem(
    val id: String,
    val title: String,
    val description: String,
    val price: Int,
    val redeemedCount: Int,
    val lastRedeemedAt: Long
)

data class CoachCouncilMember(
    val id: String,
    val name: String,
    val roleKey: String, // "strategist" | "psychologist" | "financier" | "wellness" | "mentor"
    val roleLabel: String,
    val strictness: Int, // 1..4
    val voiceStyle: String, // "direct" | "teasing" | "mentor"
    val personalityNote: String,
    val isLead: Boolean,
    val enabled: Boolean,
    val sortOrder: Int
)

data class CoachTimeDebtItem(
    val id: String,
    val timestamp: Long,
    val triggerAt: Long,
    val durationMin: Int,
    val reason: String,
    val status: String // "scheduled" | "enforced" | "forgiven"
)

data class CoachQuarantinedMediaItem(
    val id: String,
    val timestamp: Long,
    val originalPath: String,
    val vaultPath: String,
    val fileName: String,
    val mediaType: String, // "photo" | "video"
    val reason: String,
    val quarantinedBy: String,
    val releaseAt: Long,
    val released: Boolean
)

data class CoachAppProfile(
    val packageName: String,
    val appName: String,
    val category: String,
    val opensToday: Int,
    val opensTotal: Int,
    val dayKey: String,
    val totalSec7d: Int,
    val todaySec: Int,
    val longestSessionSec: Int,
    val swipesTotal: Int,
    val complianceScore: Int, // 0..100
    val addictionScore: Int,  // 0..100
    val peakHour: Int,        // -1 or 0..23
    val escapeToJson: String, // {"pkg": count}
    val controlTier: String,  // "observation"|"surveillance"|"friction"|"drip_feed"|"quota"|"disabled_temp"|"quarantine"
    val disabledUntilMs: Long,
    val disabledReason: String,
    val disabledBy: String,
    val maxDailyOpens: Int,
    val maxSessionMin: Int,
    val sessionCooldownUntilMs: Long,
    val frictionPrompt: String,
    val lastOpenedAt: Long,
    val lastClosedAt: Long,
    val updatedAt: Long
)

data class CoachActiveTrap(
    val id: String,
    val kind: String, // "bait_unlock" | "forbidden_dare" | "escape_ambush"
    val targetPkg: String,
    val targetName: String,
    val createdById: String,
    val createdByName: String,
    val setupMessage: String,
    val armedAt: Long,
    val expiresAt: Long,
    val status: String, // "armed" | "sprung" | "survived" | "expired"
    val triggeredAt: Long,
    val triggerDelaySec: Int,
    val punishmentHint: String
)

data class CoachPromiseItem(
    val id: String,
    val verbatimQuote: String,
    val clockLabel: String, // e.g. "14h12"
    val targetPkg: String,  // specific pkg or "__any_distraction__"
    val targetName: String,
    val createdAt: Long,
    val deadlineAt: Long,
    val status: String, // "active" | "broken" | "kept"
    val brokenAt: Long = 0L
)

data class CoachExcuseStatItem(
    val excuseKey: String,
    val labelFr: String,
    val count: Int,
    val lastUsedAt: Long
)

data class CoachPsychArcItem(
    val id: String,
    val arcKind: String, // "honey_trap" | "council_triangle" | "slow_squeeze" | "debt_spiral"
    val stage: Int,      // 0..4
    val targetPkg: String,
    val targetName: String,
    val leadMemberId: String,
    val leadMemberName: String,
    val rivalMemberId: String,
    val rivalMemberName: String,
    val startedAt: Long,
    val nextBeatAt: Long,
    val expiresAt: Long,
    val status: String, // "active" | "completed" | "aborted"
    val note: String
)

data class GirlfriendSlideshow(
    val id: String,
    val name: String,
    val sourceMode: String, // "folder" | "selection"
    val folderPath: String,
    val mediaPathsJson: String,
    val slideIntervalSec: Int,
    val durationSec: Int, // 0 = unlimited
    val shuffle: Boolean,
    val includeVideos: Boolean,
    val withAudio: Boolean,
    val captionsJson: String,
    val autoCaptions: Boolean,
    val createdAt: Long
)

data class GirlfriendAppRule(
    val id: String,
    val packageName: String, // exact pkg OR "__any_social__"
    val appName: String,
    val enabled: Boolean,
    val triggerKind: String, // "on_open" | "session_minutes" | "daily_minutes" | "scroll_count"
    val thresholdValue: Int,
    val actionKind: String, // "slideshow" | "overlay_photo" | "overlay_video" | "floating_bubble" | "voice_call" | "chat_message" | "gentle_pause"
    val slideshowId: String,
    val overlayDurationSec: Int, // 0 = unlimited
    val cooldownMin: Int,
    val customMessage: String,
    val scheduleStartMin: Int, // -1 if always
    val scheduleEndMin: Int,   // -1 if always
    val lastTriggeredAt: Long,
    val triggerCountToday: Int,
    val dayKey: String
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
                read_at INTEGER NOT NULL DEFAULT 0,
                contract_id TEXT,
                image_thumb TEXT,
                proof_status TEXT,
                speaker_id TEXT,
                speaker_name TEXT,
                choices_json TEXT NOT NULL DEFAULT '[]',
                voice_note_text TEXT,
                is_retracted INTEGER NOT NULL DEFAULT 0,
                media_path TEXT,
                media_type TEXT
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
                status TEXT NOT NULL,
                quote_mode TEXT NOT NULL DEFAULT 'standard',
                debt_lock_min INTEGER NOT NULL DEFAULT 0,
                debt_start_hour INTEGER NOT NULL DEFAULT 20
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

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_long_memory (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                category TEXT NOT NULL,
                fact TEXT NOT NULL,
                importance INTEGER NOT NULL DEFAULT 2,
                reinforcements INTEGER NOT NULL DEFAULT 1,
                last_recalled_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_lmem_imp ON coach_long_memory(importance DESC, ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_behavior_heatmap (
                dow INTEGER NOT NULL,
                hour INTEGER NOT NULL,
                slips INTEGER NOT NULL DEFAULT 0,
                unlock_reqs INTEGER NOT NULL DEFAULT 0,
                focus_wins INTEGER NOT NULL DEFAULT 0,
                screen_min INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (dow, hour)
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_contracts (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                rule_kind TEXT NOT NULL,
                duration_hours INTEGER NOT NULL,
                started_at INTEGER NOT NULL DEFAULT 0,
                expires_at INTEGER NOT NULL DEFAULT 0,
                reward_credits INTEGER NOT NULL DEFAULT 120,
                reward_discount_pct INTEGER NOT NULL DEFAULT 15,
                penalty_credits INTEGER NOT NULL DEFAULT 80,
                status TEXT NOT NULL DEFAULT 'proposed',
                breaches INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_contracts_ts ON coach_contracts(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_weekly_reports (
                id TEXT PRIMARY KEY,
                week_key TEXT NOT NULL,
                ts INTEGER NOT NULL,
                score20 INTEGER NOT NULL,
                total_screen_min INTEGER NOT NULL,
                avg_daily_min INTEGER NOT NULL,
                slips_count INTEGER NOT NULL,
                contracts_won INTEGER NOT NULL,
                weakest_hour INTEGER NOT NULL,
                summary TEXT NOT NULL,
                strategy_next_week TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_shielded_notifs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                pkg TEXT NOT NULL,
                app_name TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                delivered INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_coach_snotif_ts ON coach_shielded_notifs(ts DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_shop_items (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                price INTEGER NOT NULL,
                redeemed_count INTEGER NOT NULL DEFAULT 0,
                last_redeemed_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_council_members (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                role_key TEXT NOT NULL,
                role_label TEXT NOT NULL,
                strictness INTEGER NOT NULL DEFAULT 3,
                voice_style TEXT NOT NULL DEFAULT 'teasing',
                personality_note TEXT NOT NULL DEFAULT '',
                is_lead INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1,
                sort_order INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_council_deliberations (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                trigger_topic TEXT NOT NULL,
                transcript_json TEXT NOT NULL,
                verdict TEXT NOT NULL,
                votes_summary TEXT NOT NULL,
                spokesperson_id TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_time_debts (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                trigger_at INTEGER NOT NULL,
                duration_min INTEGER NOT NULL,
                reason TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'scheduled'
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_quarantined_media (
                id TEXT PRIMARY KEY,
                ts INTEGER NOT NULL,
                original_path TEXT NOT NULL,
                vault_path TEXT NOT NULL,
                file_name TEXT NOT NULL,
                media_type TEXT NOT NULL,
                reason TEXT NOT NULL,
                quarantined_by TEXT NOT NULL,
                release_at INTEGER NOT NULL,
                released INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_app_profiles (
                package_name TEXT PRIMARY KEY,
                app_name TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'other',
                opens_today INTEGER NOT NULL DEFAULT 0,
                opens_total INTEGER NOT NULL DEFAULT 0,
                day_key TEXT NOT NULL DEFAULT '',
                total_sec_7d INTEGER NOT NULL DEFAULT 0,
                today_sec INTEGER NOT NULL DEFAULT 0,
                longest_session_sec INTEGER NOT NULL DEFAULT 0,
                swipes_total INTEGER NOT NULL DEFAULT 0,
                compliance_score INTEGER NOT NULL DEFAULT 50,
                addiction_score INTEGER NOT NULL DEFAULT 15,
                peak_hour INTEGER NOT NULL DEFAULT -1,
                escape_to_json TEXT NOT NULL DEFAULT '{}',
                control_tier TEXT NOT NULL DEFAULT 'observation',
                disabled_until_ms INTEGER NOT NULL DEFAULT 0,
                disabled_reason TEXT NOT NULL DEFAULT '',
                disabled_by TEXT NOT NULL DEFAULT '',
                max_daily_opens INTEGER NOT NULL DEFAULT 0,
                max_session_min INTEGER NOT NULL DEFAULT 0,
                session_cooldown_until_ms INTEGER NOT NULL DEFAULT 0,
                friction_prompt TEXT NOT NULL DEFAULT '',
                last_opened_at INTEGER NOT NULL DEFAULT 0,
                last_closed_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_active_traps (
                id TEXT PRIMARY KEY,
                kind TEXT NOT NULL,
                target_pkg TEXT NOT NULL,
                target_name TEXT NOT NULL,
                created_by_id TEXT NOT NULL,
                created_by_name TEXT NOT NULL,
                setup_message TEXT NOT NULL,
                armed_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'armed',
                triggered_at INTEGER NOT NULL DEFAULT 0,
                trigger_delay_sec INTEGER NOT NULL DEFAULT 0,
                punishment_hint TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_promises (
                id TEXT PRIMARY KEY,
                verbatim_quote TEXT NOT NULL,
                clock_label TEXT NOT NULL,
                target_pkg TEXT NOT NULL,
                target_name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                deadline_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'active',
                broken_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_excuse_stats (
                excuse_key TEXT PRIMARY KEY,
                label_fr TEXT NOT NULL,
                count INTEGER NOT NULL DEFAULT 1,
                last_used_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS coach_psych_arcs (
                id TEXT PRIMARY KEY,
                arc_kind TEXT NOT NULL,
                stage INTEGER NOT NULL DEFAULT 0,
                target_pkg TEXT NOT NULL,
                target_name TEXT NOT NULL,
                lead_member_id TEXT NOT NULL,
                lead_member_name TEXT NOT NULL,
                rival_member_id TEXT NOT NULL,
                rival_member_name TEXT NOT NULL,
                started_at INTEGER NOT NULL,
                next_beat_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'active',
                note TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS gf_slideshows (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                source_mode TEXT NOT NULL DEFAULT 'folder',
                folder_path TEXT NOT NULL DEFAULT '',
                media_paths_json TEXT NOT NULL DEFAULT '[]',
                slide_interval_sec INTEGER NOT NULL DEFAULT 12,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                shuffle INTEGER NOT NULL DEFAULT 1,
                include_videos INTEGER NOT NULL DEFAULT 1,
                with_audio INTEGER NOT NULL DEFAULT 1,
                captions_json TEXT NOT NULL DEFAULT '[]',
                auto_captions INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS gf_app_rules (
                id TEXT PRIMARY KEY,
                package_name TEXT NOT NULL,
                app_name TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                trigger_kind TEXT NOT NULL DEFAULT 'session_minutes',
                threshold_value INTEGER NOT NULL DEFAULT 10,
                action_kind TEXT NOT NULL DEFAULT 'slideshow',
                slideshow_id TEXT NOT NULL DEFAULT '',
                overlay_duration_sec INTEGER NOT NULL DEFAULT 45,
                cooldown_min INTEGER NOT NULL DEFAULT 10,
                custom_message TEXT NOT NULL DEFAULT '',
                schedule_start_min INTEGER NOT NULL DEFAULT -1,
                schedule_end_min INTEGER NOT NULL DEFAULT -1,
                last_triggered_at INTEGER NOT NULL DEFAULT 0,
                trigger_count_today INTEGER NOT NULL DEFAULT 0,
                day_key TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        if (oldVersion < 3) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN reaction TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN read_at INTEGER NOT NULL DEFAULT 0") } catch (_: Throwable) {}
        }
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN contract_id TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN image_thumb TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN proof_status TEXT") } catch (_: Throwable) {}
        }
        if (oldVersion < 5) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN speaker_id TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN speaker_name TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE coach_quotes ADD COLUMN quote_mode TEXT NOT NULL DEFAULT 'standard'") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE coach_quotes ADD COLUMN debt_lock_min INTEGER NOT NULL DEFAULT 0") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE coach_quotes ADD COLUMN debt_start_hour INTEGER NOT NULL DEFAULT 20") } catch (_: Throwable) {}
        }
        if (oldVersion < 6) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN choices_json TEXT NOT NULL DEFAULT '[]'") } catch (_: Throwable) {}
        }
        if (oldVersion < 8) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN voice_note_text TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN is_retracted INTEGER NOT NULL DEFAULT 0") } catch (_: Throwable) {}
        }
        if (oldVersion < 9) {
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN media_path TEXT") } catch (_: Throwable) {}
            try { db.execSQL("ALTER TABLE chat_messages ADD COLUMN media_type TEXT") } catch (_: Throwable) {}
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
                if (msg.contractId != null) put("contract_id", msg.contractId) else putNull("contract_id")
                if (msg.imageThumb != null) put("image_thumb", msg.imageThumb) else putNull("image_thumb")
                if (msg.proofStatus != null) put("proof_status", msg.proofStatus) else putNull("proof_status")
                if (msg.speakerId != null) put("speaker_id", msg.speakerId) else putNull("speaker_id")
                if (msg.speakerName != null) put("speaker_name", msg.speakerName) else putNull("speaker_name")
                put("choices_json", msg.choicesJson)
                if (msg.voiceNoteText != null) put("voice_note_text", msg.voiceNoteText.take(600)) else putNull("voice_note_text")
                put("is_retracted", if (msg.isRetracted) 1 else 0)
                if (msg.mediaPath != null) put("media_path", msg.mediaPath.take(500)) else putNull("media_path")
                if (msg.mediaType != null) put("media_type", msg.mediaType.take(24)) else putNull("media_type")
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

    fun updateMessageProofStatus(msgId: String, status: String) {
        try {
            val cv = ContentValues().apply { put("proof_status", status) }
            writableDatabase.update("chat_messages", cv, "id = ?", arrayOf(msgId))
        } catch (_: Throwable) {
        }
    }

    fun queryRecentMessages(limit: Int = 80): List<CoachMessage> {
        val out = ArrayList<CoachMessage>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, sender, body, mood_state, engine_source, actions_json, quote_id, challenge_id, reaction, read_at, contract_id, image_thumb, proof_status, speaker_id, speaker_name, choices_json, voice_note_text, is_retracted, media_path, media_type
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
                            readAt = c.getLong(10),
                            contractId = if (c.isNull(11)) null else c.getString(11),
                            imageThumb = if (c.isNull(12)) null else c.getString(12),
                            proofStatus = if (c.isNull(13)) null else c.getString(13),
                            speakerId = if (c.isNull(14)) null else c.getString(14),
                            speakerName = if (c.isNull(15)) null else c.getString(15),
                            choicesJson = if (c.isNull(16)) "[]" else (c.getString(16) ?: "[]"),
                            voiceNoteText = if (c.isNull(17)) null else c.getString(17),
                            isRetracted = !c.isNull(18) && c.getInt(18) != 0,
                            mediaPath = if (c.isNull(19)) null else c.getString(19),
                            mediaType = if (c.isNull(20)) null else c.getString(20)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        out.reverse()
        return out
    }

    fun clearChatMessagesOnly() {
        try {
            writableDatabase.delete("chat_messages", null, null)
        } catch (_: Throwable) {
        }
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
                put("quote_mode", q.quoteMode)
                put("debt_lock_min", q.debtLockMin)
                put("debt_start_hour", q.debtStartHour)
            }
            writableDatabase.insertWithOnConflict("coach_quotes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun getQuote(id: String): CoachQuote? {
        return try {
            readableDatabase.rawQuery(
                "SELECT id, ts, expires_at, kind, target_pkg, target_name, duration_min, price, status, quote_mode, debt_lock_min, debt_start_hour FROM coach_quotes WHERE id = ?",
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
                        status = c.getString(8),
                        quoteMode = c.getString(9) ?: "standard",
                        debtLockMin = c.getInt(10),
                        debtStartHour = c.getInt(11)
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
                "SELECT id, ts, expires_at, kind, target_pkg, target_name, duration_min, price, status, quote_mode, debt_lock_min, debt_start_hour FROM coach_quotes ORDER BY ts DESC LIMIT ?",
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
                            status = c.getString(8),
                            quoteMode = c.getString(9) ?: "standard",
                            debtLockMin = c.getInt(10),
                            debtStartHour = c.getInt(11)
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

    /* ==================== V41 LONG MEMORY, HEATMAP, CONTRACTS, WEEKLY REPORTS, NOTIF SHIELD & SHOP ==================== */

    fun upsertLongMemory(category: String, fact: String, importance: Int = 2) {
        val clean = fact.trim().take(240)
        if (clean.length < 5) return
        val cat = category.trim().lowercase().ifEmpty { "pattern" }
        val imp = importance.coerceIn(1, 5)
        try {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val prefix = clean.take(48).lowercase()
            var existingId = -1L
            var existingReinf = 1
            var existingImp = imp
            readableDatabase.rawQuery(
                "SELECT id, reinforcements, importance, fact FROM coach_long_memory WHERE category = ? ORDER BY ts DESC LIMIT 30",
                arrayOf(cat)
            ).use { c ->
                while (c.moveToNext()) {
                    val f = c.getString(3).lowercase()
                    if (f == clean.lowercase() || (prefix.length >= 16 && f.startsWith(prefix))) {
                        existingId = c.getLong(0)
                        existingReinf = c.getInt(1)
                        existingImp = c.getInt(2)
                        break
                    }
                }
            }
            if (existingId > 0L) {
                val cv = ContentValues().apply {
                    put("ts", now)
                    put("fact", clean)
                    put("reinforcements", (existingReinf + 1).coerceAtMost(50))
                    put("importance", maxOf(existingImp, imp).coerceAtMost(5))
                }
                db.update("coach_long_memory", cv, "id = ?", arrayOf(existingId.toString()))
            } else {
                val cv = ContentValues().apply {
                    put("ts", now)
                    put("category", cat)
                    put("fact", clean)
                    put("importance", imp)
                    put("reinforcements", 1)
                    put("last_recalled_at", 0L)
                }
                db.insert("coach_long_memory", null, cv)
                db.execSQL(
                    """
                    DELETE FROM coach_long_memory WHERE id NOT IN (
                        SELECT id FROM coach_long_memory ORDER BY importance DESC, reinforcements DESC, ts DESC LIMIT 180
                    )
                    """.trimIndent()
                )
            }
        } catch (_: Throwable) {
        }
    }

    fun queryLongMemories(limit: Int = 40, category: String? = null): List<CoachLongMemoryItem> {
        val out = ArrayList<CoachLongMemoryItem>()
        try {
            val sql = if (category != null) {
                "SELECT id, ts, category, fact, importance, reinforcements, last_recalled_at FROM coach_long_memory WHERE category = ? ORDER BY importance DESC, reinforcements DESC, ts DESC LIMIT ?"
            } else {
                "SELECT id, ts, category, fact, importance, reinforcements, last_recalled_at FROM coach_long_memory ORDER BY importance DESC, reinforcements DESC, ts DESC LIMIT ?"
            }
            val args = if (category != null) arrayOf(category, limit.coerceIn(1, 180).toString()) else arrayOf(limit.coerceIn(1, 180).toString())
            readableDatabase.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachLongMemoryItem(
                            id = c.getLong(0),
                            timestamp = c.getLong(1),
                            category = c.getString(2),
                            fact = c.getString(3),
                            importance = c.getInt(4),
                            reinforcements = c.getInt(5),
                            lastRecalledAt = c.getLong(6)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun markLongMemoryRecalled(id: Long, nowMs: Long = System.currentTimeMillis()) {
        try {
            val cv = ContentValues().apply { put("last_recalled_at", nowMs) }
            writableDatabase.update("coach_long_memory", cv, "id = ?", arrayOf(id.toString()))
        } catch (_: Throwable) {
        }
    }

    fun deleteLongMemory(id: Long) {
        try {
            writableDatabase.delete("coach_long_memory", "id = ?", arrayOf(id.toString()))
        } catch (_: Throwable) {
        }
    }

    fun recordHeatmapEvent(dow: Int, hour: Int, slipsDelta: Int = 0, unlockDelta: Int = 0, focusWinDelta: Int = 0, screenMinDelta: Int = 0) {
        try {
            val d = dow.coerceIn(1, 7)
            val h = hour.coerceIn(0, 23)
            val db = writableDatabase
            db.execSQL(
                """
                INSERT INTO coach_behavior_heatmap (dow, hour, slips, unlock_reqs, focus_wins, screen_min)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(dow, hour) DO UPDATE SET
                    slips = slips + excluded.slips,
                    unlock_reqs = unlock_reqs + excluded.unlock_reqs,
                    focus_wins = focus_wins + excluded.focus_wins,
                    screen_min = screen_min + excluded.screen_min
                """.trimIndent(),
                arrayOf(d, h, slipsDelta, unlockDelta, focusWinDelta, screenMinDelta)
            )
        } catch (_: Throwable) {
        }
    }

    fun queryHeatmap(): List<CoachHeatmapCell> {
        val out = ArrayList<CoachHeatmapCell>()
        try {
            readableDatabase.rawQuery(
                "SELECT dow, hour, slips, unlock_reqs, focus_wins, screen_min FROM coach_behavior_heatmap",
                emptyArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachHeatmapCell(c.getInt(0), c.getInt(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun upsertContract(contract: CoachContractItem) {
        try {
            val cv = ContentValues().apply {
                put("id", contract.id)
                put("ts", contract.timestamp)
                put("title", contract.title.take(100))
                put("description", contract.description.take(280))
                put("rule_kind", contract.ruleKind)
                put("duration_hours", contract.durationHours)
                put("started_at", contract.startedAt)
                put("expires_at", contract.expiresAt)
                put("reward_credits", contract.rewardCredits)
                put("reward_discount_pct", contract.rewardDiscountPct)
                put("penalty_credits", contract.penaltyCredits)
                put("status", contract.status)
                put("breaches", contract.breaches)
            }
            writableDatabase.insertWithOnConflict("coach_contracts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun getContractById(id: String): CoachContractItem? {
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, title, description, rule_kind, duration_hours, started_at, expires_at, reward_credits, reward_discount_pct, penalty_credits, status, breaches
                FROM coach_contracts WHERE id = ? LIMIT 1
                """.trimIndent(),
                arrayOf(id)
            ).use { c ->
                if (c.moveToFirst()) {
                    return CoachContractItem(
                        c.getString(0), c.getLong(1), c.getString(2), c.getString(3),
                        c.getString(4), c.getInt(5), c.getLong(6), c.getLong(7),
                        c.getInt(8), c.getInt(9), c.getInt(10), c.getString(11), c.getInt(12)
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    fun queryContracts(limit: Int = 15): List<CoachContractItem> {
        val out = ArrayList<CoachContractItem>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, ts, title, description, rule_kind, duration_hours, started_at, expires_at, reward_credits, reward_discount_pct, penalty_credits, status, breaches
                FROM coach_contracts ORDER BY ts DESC LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 30).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachContractItem(
                            c.getString(0), c.getLong(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getInt(5), c.getLong(6), c.getLong(7),
                            c.getInt(8), c.getInt(9), c.getInt(10), c.getString(11), c.getInt(12)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun upsertWeeklyReport(rep: CoachWeeklyReportItem) {
        try {
            val cv = ContentValues().apply {
                put("id", rep.id)
                put("week_key", rep.weekKey)
                put("ts", rep.timestamp)
                put("score20", rep.score20)
                put("total_screen_min", rep.totalScreenMin)
                put("avg_daily_min", rep.avgDailyMin)
                put("slips_count", rep.slipsCount)
                put("contracts_won", rep.contractsWon)
                put("weakest_hour", rep.weakestHour)
                put("summary", rep.summary.take(500))
                put("strategy_next_week", rep.strategyNextWeek.take(300))
            }
            writableDatabase.insertWithOnConflict("coach_weekly_reports", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryWeeklyReports(limit: Int = 8): List<CoachWeeklyReportItem> {
        val out = ArrayList<CoachWeeklyReportItem>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, week_key, ts, score20, total_screen_min, avg_daily_min, slips_count, contracts_won, weakest_hour, summary, strategy_next_week
                FROM coach_weekly_reports ORDER BY ts DESC LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 20).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachWeeklyReportItem(
                            c.getString(0), c.getString(1), c.getLong(2), c.getInt(3),
                            c.getInt(4), c.getInt(5), c.getInt(6), c.getInt(7),
                            c.getInt(8), c.getString(9), c.getString(10)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun insertShieldedNotif(pkg: String, appName: String, title: String, body: String) {
        try {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("ts", System.currentTimeMillis())
                put("pkg", pkg.take(120))
                put("app_name", appName.take(60))
                put("title", title.take(120))
                put("body", body.take(200))
                put("delivered", 0)
            }
            db.insert("coach_shielded_notifs", null, cv)
            db.execSQL(
                """
                DELETE FROM coach_shielded_notifs WHERE id NOT IN (
                    SELECT id FROM coach_shielded_notifs ORDER BY ts DESC LIMIT 120
                )
                """.trimIndent()
            )
        } catch (_: Throwable) {
        }
    }

    fun queryShieldedNotifs(onlyUndelivered: Boolean = false, limit: Int = 50): List<CoachShieldedNotifItem> {
        val out = ArrayList<CoachShieldedNotifItem>()
        try {
            val where = if (onlyUndelivered) "WHERE delivered = 0" else ""
            readableDatabase.rawQuery(
                "SELECT id, ts, pkg, app_name, title, body, delivered FROM coach_shielded_notifs $where ORDER BY ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 100).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachShieldedNotifItem(
                            c.getLong(0), c.getLong(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getInt(6) != 0
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun markAllShieldedNotifsDelivered() {
        try {
            val cv = ContentValues().apply { put("delivered", 1) }
            writableDatabase.update("coach_shielded_notifs", cv, "delivered = 0", null)
        } catch (_: Throwable) {
        }
    }

    fun clearShieldedNotifs() {
        try {
            writableDatabase.delete("coach_shielded_notifs", null, null)
        } catch (_: Throwable) {
        }
    }

    fun upsertShopItem(item: CoachShopItem) {
        try {
            val cv = ContentValues().apply {
                put("id", item.id)
                put("title", item.title.trim().take(80))
                put("description", item.description.trim().take(200))
                put("price", item.price.coerceIn(20, 50_000))
                put("redeemed_count", item.redeemedCount)
                put("last_redeemed_at", item.lastRedeemedAt)
            }
            writableDatabase.insertWithOnConflict("coach_shop_items", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun deleteShopItem(id: String) {
        try {
            writableDatabase.delete("coach_shop_items", "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun queryShopItems(): List<CoachShopItem> {
        val out = ArrayList<CoachShopItem>()
        try {
            readableDatabase.rawQuery(
                "SELECT id, title, description, price, redeemed_count, last_redeemed_at FROM coach_shop_items ORDER BY price ASC",
                emptyArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachShopItem(c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4), c.getLong(5)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun seedDefaultShopIfEmpty(monthlySalary: Int) {
        if (queryShopItems().isNotEmpty()) return
        val p1 = ((monthlySalary * 0.22).toInt() / 10 * 10).coerceIn(80, 400)
        val p2 = ((monthlySalary * 0.45).toInt() / 10 * 10).coerceIn(180, 900)
        val p3 = ((monthlySalary * 0.80).toInt() / 10 * 10).coerceIn(350, 1800)
        upsertShopItem(CoachShopItem("shop-ep", "1 épisode / film le soir", "Un moment détente mérité sans culpabilité.", p1, 0, 0L))
        upsertShopItem(CoachShopItem("shop-eve", "Soirée libre (2h sans restriction)", "Déblocage global de 2h le soir après une bonne semaine.", p2, 0, 0L))
        upsertShopItem(CoachShopItem("shop-treat", "Petit plaisir / Resto réel", "Récompense réelle que tu t’accordes une fois validée par elle.", p3, 0, 0L))
    }

    /* ==================== V42 PRIVATE COUNCIL, CLOSED DELIBERATIONS, TIME DEBTS & QUARANTINED MEDIA ==================== */

    fun upsertCouncilMember(m: CoachCouncilMember) {
        try {
            val cv = ContentValues().apply {
                put("id", m.id)
                put("name", m.name.trim().take(24))
                put("role_key", m.roleKey)
                put("role_label", m.roleLabel.trim().take(48))
                put("strictness", m.strictness.coerceIn(1, 4))
                put("voice_style", m.voiceStyle)
                put("personality_note", m.personalityNote.trim().take(220))
                put("is_lead", if (m.isLead) 1 else 0)
                put("enabled", if (m.enabled) 1 else 0)
                put("sort_order", m.sortOrder)
            }
            writableDatabase.insertWithOnConflict("coach_council_members", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun deleteCouncilMember(id: String) {
        try {
            writableDatabase.delete("coach_council_members", "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun queryCouncilMembers(onlyEnabled: Boolean = false): List<CoachCouncilMember> {
        val out = ArrayList<CoachCouncilMember>()
        try {
            val where = if (onlyEnabled) "WHERE enabled = 1" else ""
            readableDatabase.rawQuery(
                """
                SELECT id, name, role_key, role_label, strictness, voice_style, personality_note, is_lead, enabled, sort_order
                FROM coach_council_members $where ORDER BY is_lead DESC, sort_order ASC, name ASC
                """.trimIndent(),
                emptyArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachCouncilMember(
                            id = c.getString(0),
                            name = c.getString(1),
                            roleKey = c.getString(2),
                            roleLabel = c.getString(3),
                            strictness = c.getInt(4),
                            voiceStyle = c.getString(5),
                            personalityNote = c.getString(6),
                            isLead = c.getInt(7) != 0,
                            enabled = c.getInt(8) != 0,
                            sortOrder = c.getInt(9)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** CLOSED PRIVATE CHANNEL: stored internally for Council continuity ONLY — never serialized to UI! */
    fun insertPrivateDeliberation(
        id: String,
        topic: String,
        transcriptJson: String,
        verdict: String,
        votesSummary: String,
        spokespersonId: String
    ) {
        try {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("id", id)
                put("ts", System.currentTimeMillis())
                put("trigger_topic", topic.take(140))
                put("transcript_json", transcriptJson.take(2400))
                put("verdict", verdict.take(180))
                put("votes_summary", votesSummary.take(200))
                put("spokesperson_id", spokespersonId)
            }
            db.insertWithOnConflict("coach_council_deliberations", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                """
                DELETE FROM coach_council_deliberations WHERE id NOT IN (
                    SELECT id FROM coach_council_deliberations ORDER BY ts DESC LIMIT 40
                )
                """.trimIndent()
            )
        } catch (_: Throwable) {
        }
    }

    /** Internal-only context for the Council's next private deliberation (never sent to UI!). */
    fun queryRecentDeliberationSummariesInternal(limit: Int = 4): List<String> {
        val out = ArrayList<String>()
        try {
            readableDatabase.rawQuery(
                "SELECT trigger_topic, verdict, votes_summary FROM coach_council_deliberations ORDER BY ts DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 10).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add("Sujet=${c.getString(0)} | Votes=${c.getString(2)} | Verdict=${c.getString(1)}")
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun upsertTimeDebt(debt: CoachTimeDebtItem) {
        try {
            val cv = ContentValues().apply {
                put("id", debt.id)
                put("ts", debt.timestamp)
                put("trigger_at", debt.triggerAt)
                put("duration_min", debt.durationMin)
                put("reason", debt.reason.take(180))
                put("status", debt.status)
            }
            writableDatabase.insertWithOnConflict("coach_time_debts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryTimeDebts(onlyScheduled: Boolean = false): List<CoachTimeDebtItem> {
        val out = ArrayList<CoachTimeDebtItem>()
        try {
            val where = if (onlyScheduled) "WHERE status = 'scheduled'" else ""
            readableDatabase.rawQuery(
                "SELECT id, ts, trigger_at, duration_min, reason, status FROM coach_time_debts $where ORDER BY trigger_at ASC LIMIT 20",
                emptyArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachTimeDebtItem(c.getString(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getString(4), c.getString(5)))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun upsertQuarantinedMedia(item: CoachQuarantinedMediaItem) {
        try {
            val cv = ContentValues().apply {
                put("id", item.id)
                put("ts", item.timestamp)
                put("original_path", item.originalPath)
                put("vault_path", item.vaultPath)
                put("file_name", item.fileName)
                put("media_type", item.mediaType)
                put("reason", item.reason.take(160))
                put("quarantined_by", item.quarantinedBy.take(40))
                put("release_at", item.releaseAt)
                put("released", if (item.released) 1 else 0)
            }
            writableDatabase.insertWithOnConflict("coach_quarantined_media", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryQuarantinedMedia(onlyActive: Boolean = true): List<CoachQuarantinedMediaItem> {
        val out = ArrayList<CoachQuarantinedMediaItem>()
        try {
            val where = if (onlyActive) "WHERE released = 0" else ""
            readableDatabase.rawQuery(
                """
                SELECT id, ts, original_path, vault_path, file_name, media_type, reason, quarantined_by, release_at, released
                FROM coach_quarantined_media $where ORDER BY ts DESC LIMIT 50
                """.trimIndent(),
                emptyArray()
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachQuarantinedMediaItem(
                            c.getString(0), c.getLong(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                            c.getLong(8), c.getInt(9) != 0
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /* ==================== V50 APP LEARNING PROFILES & PSYCHOLOGICAL TRAPS ==================== */

    fun upsertAppProfile(p: CoachAppProfile) {
        try {
            val cv = ContentValues().apply {
                put("package_name", p.packageName)
                put("app_name", p.appName.take(80))
                put("category", p.category.take(32))
                put("opens_today", p.opensToday.coerceAtLeast(0))
                put("opens_total", p.opensTotal.coerceAtLeast(0))
                put("day_key", p.dayKey.take(16))
                put("total_sec_7d", p.totalSec7d.coerceAtLeast(0))
                put("today_sec", p.todaySec.coerceAtLeast(0))
                put("longest_session_sec", p.longestSessionSec.coerceAtLeast(0))
                put("swipes_total", p.swipesTotal.coerceAtLeast(0))
                put("compliance_score", p.complianceScore.coerceIn(0, 100))
                put("addiction_score", p.addictionScore.coerceIn(0, 100))
                put("peak_hour", p.peakHour)
                put("escape_to_json", p.escapeToJson.take(1000))
                put("control_tier", p.controlTier.take(32))
                put("disabled_until_ms", p.disabledUntilMs)
                put("disabled_reason", p.disabledReason.take(240))
                put("disabled_by", p.disabledBy.take(40))
                put("max_daily_opens", p.maxDailyOpens.coerceIn(0, 100))
                put("max_session_min", p.maxSessionMin.coerceIn(0, 180))
                put("session_cooldown_until_ms", p.sessionCooldownUntilMs)
                put("friction_prompt", p.frictionPrompt.take(200))
                put("last_opened_at", p.lastOpenedAt)
                put("last_closed_at", p.lastClosedAt)
                put("updated_at", p.updatedAt)
            }
            writableDatabase.insertWithOnConflict("coach_app_profiles", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    private fun readAppProfileRow(c: android.database.Cursor): CoachAppProfile = CoachAppProfile(
        packageName = c.getString(0),
        appName = c.getString(1),
        category = c.getString(2),
        opensToday = c.getInt(3),
        opensTotal = c.getInt(4),
        dayKey = c.getString(5),
        totalSec7d = c.getInt(6),
        todaySec = c.getInt(7),
        longestSessionSec = c.getInt(8),
        swipesTotal = c.getInt(9),
        complianceScore = c.getInt(10),
        addictionScore = c.getInt(11),
        peakHour = c.getInt(12),
        escapeToJson = c.getString(13) ?: "{}",
        controlTier = c.getString(14) ?: "observation",
        disabledUntilMs = c.getLong(15),
        disabledReason = c.getString(16) ?: "",
        disabledBy = c.getString(17) ?: "",
        maxDailyOpens = c.getInt(18),
        maxSessionMin = c.getInt(19),
        sessionCooldownUntilMs = c.getLong(20),
        frictionPrompt = c.getString(21) ?: "",
        lastOpenedAt = c.getLong(22),
        lastClosedAt = c.getLong(23),
        updatedAt = c.getLong(24)
    )

    fun getAppProfile(pkg: String): CoachAppProfile? {
        if (pkg.isBlank()) return null
        return try {
            readableDatabase.rawQuery(
                """
                SELECT package_name, app_name, category, opens_today, opens_total, day_key, total_sec_7d, today_sec,
                       longest_session_sec, swipes_total, compliance_score, addiction_score, peak_hour, escape_to_json,
                       control_tier, disabled_until_ms, disabled_reason, disabled_by, max_daily_opens, max_session_min,
                       session_cooldown_until_ms, friction_prompt, last_opened_at, last_closed_at, updated_at
                FROM coach_app_profiles WHERE package_name = ? LIMIT 1
                """.trimIndent(),
                arrayOf(pkg)
            ).use { c -> if (c.moveToFirst()) readAppProfileRow(c) else null }
        } catch (_: Throwable) {
            null
        }
    }

    fun queryAppProfiles(limit: Int = 40): List<CoachAppProfile> {
        val out = ArrayList<CoachAppProfile>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT package_name, app_name, category, opens_today, opens_total, day_key, total_sec_7d, today_sec,
                       longest_session_sec, swipes_total, compliance_score, addiction_score, peak_hour, escape_to_json,
                       control_tier, disabled_until_ms, disabled_reason, disabled_by, max_daily_opens, max_session_min,
                       session_cooldown_until_ms, friction_prompt, last_opened_at, last_closed_at, updated_at
                FROM coach_app_profiles
                ORDER BY addiction_score DESC, today_sec DESC, opens_total DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 100).toString())
            ).use { c ->
                while (c.moveToNext()) out.add(readAppProfileRow(c))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun upsertTrap(t: CoachActiveTrap) {
        try {
            val cv = ContentValues().apply {
                put("id", t.id)
                put("kind", t.kind.take(32))
                put("target_pkg", t.targetPkg)
                put("target_name", t.targetName.take(80))
                put("created_by_id", t.createdById.take(40))
                put("created_by_name", t.createdByName.take(40))
                put("setup_message", t.setupMessage.take(260))
                put("armed_at", t.armedAt)
                put("expires_at", t.expiresAt)
                put("status", t.status.take(24))
                put("triggered_at", t.triggeredAt)
                put("trigger_delay_sec", t.triggerDelaySec)
                put("punishment_hint", t.punishmentHint.take(180))
            }
            writableDatabase.insertWithOnConflict("coach_active_traps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.execSQL(
                "DELETE FROM coach_active_traps WHERE id NOT IN (SELECT id FROM coach_active_traps ORDER BY armed_at DESC LIMIT 40)"
            )
        } catch (_: Throwable) {
        }
    }

    fun queryArmedTraps(nowMs: Long = System.currentTimeMillis()): List<CoachActiveTrap> {
        val out = ArrayList<CoachActiveTrap>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, kind, target_pkg, target_name, created_by_id, created_by_name, setup_message,
                       armed_at, expires_at, status, triggered_at, trigger_delay_sec, punishment_hint
                FROM coach_active_traps
                WHERE status = 'armed' AND expires_at > ?
                ORDER BY armed_at DESC LIMIT 10
                """.trimIndent(),
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachActiveTrap(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getLong(7),
                            c.getLong(8), c.getString(9), c.getLong(10), c.getInt(11), c.getString(12) ?: ""
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun queryExpiredArmedTraps(nowMs: Long = System.currentTimeMillis()): List<CoachActiveTrap> {
        val out = ArrayList<CoachActiveTrap>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, kind, target_pkg, target_name, created_by_id, created_by_name, setup_message,
                       armed_at, expires_at, status, triggered_at, trigger_delay_sec, punishment_hint
                FROM coach_active_traps
                WHERE status = 'armed' AND expires_at <= ?
                ORDER BY armed_at DESC LIMIT 10
                """.trimIndent(),
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachActiveTrap(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getLong(7),
                            c.getLong(8), c.getString(9), c.getLong(10), c.getInt(11), c.getString(12) ?: ""
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /* ==================== V51 PROMISES, EXCUSES & MULTI-STAGE PSYCH ARCS ==================== */

    fun upsertPromise(p: CoachPromiseItem) {
        try {
            val cv = ContentValues().apply {
                put("id", p.id)
                put("verbatim_quote", p.verbatimQuote.take(200))
                put("clock_label", p.clockLabel.take(12))
                put("target_pkg", p.targetPkg)
                put("target_name", p.targetName.take(80))
                put("created_at", p.createdAt)
                put("deadline_at", p.deadlineAt)
                put("status", p.status.take(20))
                put("broken_at", p.brokenAt)
            }
            writableDatabase.insertWithOnConflict("coach_promises", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.execSQL(
                "DELETE FROM coach_promises WHERE id NOT IN (SELECT id FROM coach_promises ORDER BY created_at DESC LIMIT 30)"
            )
        } catch (_: Throwable) {}
    }

    fun queryActivePromises(nowMs: Long = System.currentTimeMillis()): List<CoachPromiseItem> {
        val out = ArrayList<CoachPromiseItem>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, verbatim_quote, clock_label, target_pkg, target_name, created_at, deadline_at, status, broken_at
                FROM coach_promises WHERE status = 'active' AND deadline_at > ?
                ORDER BY created_at DESC LIMIT 10
                """.trimIndent(),
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachPromiseItem(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getLong(5), c.getLong(6), c.getString(7), c.getLong(8)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun queryExpiredActivePromises(nowMs: Long = System.currentTimeMillis()): List<CoachPromiseItem> {
        val out = ArrayList<CoachPromiseItem>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, verbatim_quote, clock_label, target_pkg, target_name, created_at, deadline_at, status, broken_at
                FROM coach_promises WHERE status = 'active' AND deadline_at <= ?
                ORDER BY created_at DESC LIMIT 10
                """.trimIndent(),
                arrayOf(nowMs.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachPromiseItem(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getLong(5), c.getLong(6), c.getString(7), c.getLong(8)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun queryRecentPromises(limit: Int = 8): List<CoachPromiseItem> {
        val out = ArrayList<CoachPromiseItem>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, verbatim_quote, clock_label, target_pkg, target_name, created_at, deadline_at, status, broken_at
                FROM coach_promises ORDER BY created_at DESC LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 25).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        CoachPromiseItem(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getLong(5), c.getLong(6), c.getString(7), c.getLong(8)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun bumpExcuseStat(excuseKey: String, labelFr: String, nowMs: Long = System.currentTimeMillis()): Int {
        var nextCount = 1
        try {
            readableDatabase.rawQuery(
                "SELECT count FROM coach_excuse_stats WHERE excuse_key = ? LIMIT 1",
                arrayOf(excuseKey)
            ).use { c ->
                if (c.moveToFirst()) nextCount = c.getInt(0) + 1
            }
            val cv = ContentValues().apply {
                put("excuse_key", excuseKey)
                put("label_fr", labelFr.take(64))
                put("count", nextCount)
                put("last_used_at", nowMs)
            }
            writableDatabase.insertWithOnConflict("coach_excuse_stats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {}
        return nextCount
    }

    fun queryTopExcuses(limit: Int = 6): List<CoachExcuseStatItem> {
        val out = ArrayList<CoachExcuseStatItem>()
        try {
            readableDatabase.rawQuery(
                "SELECT excuse_key, label_fr, count, last_used_at FROM coach_excuse_stats ORDER BY count DESC, last_used_at DESC LIMIT ?",
                arrayOf(limit.coerceIn(1, 15).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(CoachExcuseStatItem(c.getString(0), c.getString(1), c.getInt(2), c.getLong(3)))
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun upsertPsychArc(a: CoachPsychArcItem) {
        try {
            val cv = ContentValues().apply {
                put("id", a.id)
                put("arc_kind", a.arcKind.take(32))
                put("stage", a.stage)
                put("target_pkg", a.targetPkg)
                put("target_name", a.targetName.take(80))
                put("lead_member_id", a.leadMemberId)
                put("lead_member_name", a.leadMemberName)
                put("rival_member_id", a.rivalMemberId)
                put("rival_member_name", a.rivalMemberName)
                put("started_at", a.startedAt)
                put("next_beat_at", a.nextBeatAt)
                put("expires_at", a.expiresAt)
                put("status", a.status.take(20))
                put("note", a.note.take(220))
            }
            writableDatabase.insertWithOnConflict("coach_psych_arcs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.execSQL(
                "DELETE FROM coach_psych_arcs WHERE id NOT IN (SELECT id FROM coach_psych_arcs ORDER BY started_at DESC LIMIT 20)"
            )
        } catch (_: Throwable) {}
    }

    fun queryActivePsychArc(nowMs: Long = System.currentTimeMillis()): CoachPsychArcItem? {
        return try {
            readableDatabase.rawQuery(
                """
                SELECT id, arc_kind, stage, target_pkg, target_name, lead_member_id, lead_member_name,
                       rival_member_id, rival_member_name, started_at, next_beat_at, expires_at, status, note
                FROM coach_psych_arcs WHERE status = 'active' AND expires_at > ?
                ORDER BY started_at DESC LIMIT 1
                """.trimIndent(),
                arrayOf(nowMs.toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    CoachPsychArcItem(
                        c.getString(0), c.getString(1), c.getInt(2), c.getString(3), c.getString(4),
                        c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getLong(9),
                        c.getLong(10), c.getLong(11), c.getString(12), c.getString(13) ?: ""
                    )
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /* ==================== V54 GIRLFRIEND SLIDESHOWS & APP USAGE RULES ==================== */

    fun upsertGirlfriendSlideshow(item: GirlfriendSlideshow) {
        try {
            val cv = ContentValues().apply {
                put("id", item.id)
                put("name", item.name.take(64))
                put("source_mode", item.sourceMode)
                put("folder_path", item.folderPath.take(500))
                put("media_paths_json", item.mediaPathsJson)
                put("slide_interval_sec", item.slideIntervalSec.coerceIn(3, 180))
                put("duration_sec", if (item.durationSec <= 0) 0 else item.durationSec.coerceIn(5, 604_800))
                put("shuffle", if (item.shuffle) 1 else 0)
                put("include_videos", if (item.includeVideos) 1 else 0)
                put("with_audio", if (item.withAudio) 1 else 0)
                put("captions_json", item.captionsJson)
                put("auto_captions", if (item.autoCaptions) 1 else 0)
                put("created_at", item.createdAt)
            }
            writableDatabase.insertWithOnConflict("gf_slideshows", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryGirlfriendSlideshows(): List<GirlfriendSlideshow> {
        val out = ArrayList<GirlfriendSlideshow>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, name, source_mode, folder_path, media_paths_json, slide_interval_sec,
                       duration_sec, shuffle, include_videos, with_audio, captions_json, auto_captions, created_at
                FROM gf_slideshows ORDER BY created_at DESC
                """.trimIndent(),
                null
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        GirlfriendSlideshow(
                            id = c.getString(0),
                            name = c.getString(1),
                            sourceMode = c.getString(2),
                            folderPath = c.getString(3),
                            mediaPathsJson = c.getString(4),
                            slideIntervalSec = c.getInt(5),
                            durationSec = c.getInt(6),
                            shuffle = c.getInt(7) == 1,
                            includeVideos = c.getInt(8) == 1,
                            withAudio = c.getInt(9) == 1,
                            captionsJson = c.getString(10),
                            autoCaptions = c.getInt(11) == 1,
                            createdAt = c.getLong(12)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun getGirlfriendSlideshow(id: String): GirlfriendSlideshow? =
        queryGirlfriendSlideshows().firstOrNull { it.id == id }

    fun findGirlfriendSlideshowByName(query: String): GirlfriendSlideshow? {
        val clean = query.trim().lowercase(java.util.Locale.FRENCH)
        if (clean.isEmpty()) return null
        val all = queryGirlfriendSlideshows()
        return all.firstOrNull { it.name.lowercase(java.util.Locale.FRENCH) == clean }
            ?: all.firstOrNull { it.name.lowercase(java.util.Locale.FRENCH).contains(clean) }
            ?: all.firstOrNull { clean.contains(it.name.lowercase(java.util.Locale.FRENCH)) }
    }

    fun deleteGirlfriendSlideshow(id: String) {
        try {
            writableDatabase.delete("gf_slideshows", "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun upsertGirlfriendAppRule(rule: GirlfriendAppRule) {
        try {
            val cv = ContentValues().apply {
                put("id", rule.id)
                put("package_name", rule.packageName.take(180))
                put("app_name", rule.appName.take(80))
                put("enabled", if (rule.enabled) 1 else 0)
                put("trigger_kind", rule.triggerKind)
                put("threshold_value", rule.thresholdValue.coerceIn(0, 600))
                put("action_kind", rule.actionKind)
                put("slideshow_id", rule.slideshowId.take(80))
                put("overlay_duration_sec", if (rule.overlayDurationSec <= 0) 0 else rule.overlayDurationSec.coerceIn(5, 604_800))
                put("cooldown_min", rule.cooldownMin.coerceIn(1, 240))
                put("custom_message", rule.customMessage.take(240))
                put("schedule_start_min", rule.scheduleStartMin)
                put("schedule_end_min", rule.scheduleEndMin)
                put("last_triggered_at", rule.lastTriggeredAt)
                put("trigger_count_today", rule.triggerCountToday)
                put("day_key", rule.dayKey)
            }
            writableDatabase.insertWithOnConflict("gf_app_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Throwable) {
        }
    }

    fun queryGirlfriendAppRules(): List<GirlfriendAppRule> {
        val out = ArrayList<GirlfriendAppRule>()
        try {
            readableDatabase.rawQuery(
                """
                SELECT id, package_name, app_name, enabled, trigger_kind, threshold_value, action_kind,
                       slideshow_id, overlay_duration_sec, cooldown_min, custom_message,
                       schedule_start_min, schedule_end_min, last_triggered_at, trigger_count_today, day_key
                FROM gf_app_rules ORDER BY enabled DESC, app_name ASC
                """.trimIndent(),
                null
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        GirlfriendAppRule(
                            id = c.getString(0),
                            packageName = c.getString(1),
                            appName = c.getString(2),
                            enabled = c.getInt(3) == 1,
                            triggerKind = c.getString(4),
                            thresholdValue = c.getInt(5),
                            actionKind = c.getString(6),
                            slideshowId = c.getString(7),
                            overlayDurationSec = c.getInt(8),
                            cooldownMin = c.getInt(9),
                            customMessage = c.getString(10),
                            scheduleStartMin = c.getInt(11),
                            scheduleEndMin = c.getInt(12),
                            lastTriggeredAt = c.getLong(13),
                            triggerCountToday = c.getInt(14),
                            dayKey = c.getString(15)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun deleteGirlfriendAppRule(id: String) {
        try {
            writableDatabase.delete("gf_app_rules", "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
    }

    fun markGirlfriendAppRuleTriggered(id: String, nowMs: Long, todayKey: String) {
        try {
            val existing = queryGirlfriendAppRules().firstOrNull { it.id == id } ?: return
            val nextCount = if (existing.dayKey == todayKey) existing.triggerCountToday + 1 else 1
            val cv = ContentValues().apply {
                put("last_triggered_at", nowMs)
                put("trigger_count_today", nextCount)
                put("day_key", todayKey)
            }
            writableDatabase.update("gf_app_rules", cv, "id = ?", arrayOf(id))
        } catch (_: Throwable) {
        }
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
            db.delete("coach_long_memory", null, null)
            db.delete("coach_behavior_heatmap", null, null)
            db.delete("coach_contracts", null, null)
            db.delete("coach_weekly_reports", null, null)
            db.delete("coach_shielded_notifs", null, null)
            db.delete("coach_shop_items", null, null)
            db.delete("coach_council_members", null, null)
            db.delete("coach_council_deliberations", null, null)
            db.delete("coach_time_debts", null, null)
            db.delete("coach_quarantined_media", null, null)
            db.delete("coach_app_profiles", null, null)
            db.delete("coach_active_traps", null, null)
            db.delete("coach_promises", null, null)
            db.delete("coach_excuse_stats", null, null)
            db.delete("coach_psych_arcs", null, null)
            db.delete("gf_slideshows", null, null)
            db.delete("gf_app_rules", null, null)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val DB_NAME = "coach_autonomous_v37.db"
        private const val DB_VERSION = 10

        @Volatile
        private var instance: CoachDb? = null

        fun get(context: Context): CoachDb {
            return instance ?: synchronized(this) {
                instance ?: CoachDb(context).also { instance = it }
            }
        }
    }
}
