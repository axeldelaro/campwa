package com.sentinelcam.app.coach

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.crypto.KeystoreVault
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent state, deterministic anti-cheat virtual bank, dynamic mood engine,
 * custom avatar photo storage, and hardware-encrypted API keys for the Autonomous AI Coach.
 */
class CoachStore(context: Context) {

    private val appContext = context.applicationContext
    private val safeContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        appContext.createDeviceProtectedStorageContext()
    } else {
        appContext
    }

    private val prefs: SharedPreferences =
        safeContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val db: CoachDb = CoachDb.get(safeContext)

    /* ==================== CORE PROFILE & COMMITMENT ==================== */

    var coachEnabled: Boolean
        get() = prefs.getBoolean(K_ENABLED, false)
        set(value) { prefs.edit().putBoolean(K_ENABLED, value).commit() }

    var coachName: String
        get() = prefs.getString(K_COACH_NAME, "Léa")?.trim().orEmpty().ifEmpty { "Léa" }
        set(value) { prefs.edit().putString(K_COACH_NAME, value.trim().take(28).ifEmpty { "Léa" }).commit() }

    var userName: String
        get() = prefs.getString(K_USER_NAME, "")?.trim().orEmpty()
        set(value) { prefs.edit().putString(K_USER_NAME, value.trim().take(28)).commit() }

    /** 1 = Bienveillante, 2 = Structurée, 3 = Autoritaire, 4 = Inflexible */
    var baseStrictness: Int
        get() = prefs.getInt(K_BASE_STRICTNESS, 3).coerceIn(1, 4)
        set(value) { prefs.edit().putInt(K_BASE_STRICTNESS, value.coerceIn(1, 4)).commit() }

    /** 1 = Stable, 2 = Réactive, 3 = Imprévisible (sautes d'humeur naturelles) */
    var moodVolatility: Int
        get() = prefs.getInt(K_MOOD_VOLATILITY, 3).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(K_MOOD_VOLATILITY, value.coerceIn(1, 3)).commit() }

    var commitmentDays: Int
        get() = prefs.getInt(K_COMMIT_DAYS, 14).coerceIn(1, 90)
        set(value) { prefs.edit().putInt(K_COMMIT_DAYS, value.coerceIn(1, 90)).commit() }

    var commitmentStartMs: Long
        get() = prefs.getLong(K_COMMIT_START, 0L)
        set(value) { prefs.edit().putLong(K_COMMIT_START, value).commit() }

    var commitmentEndMs: Long
        get() = prefs.getLong(K_COMMIT_END, 0L)
        set(value) { prefs.edit().putLong(K_COMMIT_END, value).commit() }

    fun isCommitmentActiveNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!coachEnabled) return false
        val end = commitmentEndMs
        return end <= 0L || end > nowMs
    }

    /** Packages initially placed under Coach control (distractions list). */
    fun getManagedDistractionPackages(): Set<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(K_MANAGED_PKGS, null) ?: return emptySet()
            return try {
                val arr = JSONArray(raw)
                val out = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "").trim()
                    if (p.isNotEmpty()) out.add(p)
                }
                out
            } catch (_: Throwable) {
                emptySet()
            }
        }
    }

    fun setManagedDistractionPackages(pkgs: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (p in pkgs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
                arr.put(p)
            }
            prefs.edit().putString(K_MANAGED_PKGS, arr.toString()).commit()
        }
    }

    /* ==================== CUSTOM AVATAR PHOTO (LOCAL ONLY) ==================== */

    private fun avatarFile(): File = File(safeContext.filesDir, "coach_avatar_v37.jpg")

    fun hasAvatar(): Boolean = avatarFile().exists() && avatarFile().length() > 100L

    fun saveAvatarFromDataUrl(dataUrlOrBase64: String): Boolean {
        return try {
            val cleanB64 = dataUrlOrBase64.substringAfter("base64,", dataUrlOrBase64).trim()
            if (cleanB64.isEmpty()) return false
            val rawBytes = Base64.decode(cleanB64, Base64.DEFAULT)
            if (rawBytes.isEmpty()) return false

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 640) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return false

            // Center square crop -> 512x512 crisp JPEG
            val side = minOf(bmp.width, bmp.height).coerceAtLeast(1)
            val x = ((bmp.width - side) / 2).coerceAtLeast(0)
            val y = ((bmp.height - side) / 2).coerceAtLeast(0)
            val square = Bitmap.createBitmap(bmp, x, y, side, side)
            val scaled = if (side > 512) Bitmap.createScaledBitmap(square, 512, 512, true) else square

            val f = avatarFile()
            FileOutputStream(f).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            if (scaled !== square) scaled.recycle()
            if (square !== bmp) square.recycle()
            bmp.recycle()
            prefs.edit().putLong(K_AVATAR_VERSION, System.currentTimeMillis()).commit()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun clearAvatar() {
        try {
            avatarFile().delete()
            prefs.edit().putLong(K_AVATAR_VERSION, System.currentTimeMillis()).commit()
        } catch (_: Throwable) {
        }
    }

    fun loadAvatarBitmap(maxPx: Int = 256): Bitmap? {
        val f = avatarFile()
        if (!f.exists() || f.length() < 100L) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, opts)
            val dim = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
            var sample = 1
            while (dim / sample > maxPx) sample *= 2
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) {
            null
        }
    }

    fun getAvatarDataUrl(): String? {
        val f = avatarFile()
        if (!f.exists() || f.length() < 100L) return null
        return try {
            val bytes = f.readBytes()
            "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        }
    }

    fun getAvatarBytes(): ByteArray? {
        val f = avatarFile()
        if (!f.exists() || f.length() < 100L) return null
        return try {
            val bmp = loadAvatarBitmap(512) ?: return f.readBytes()
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 86, bos)
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    /* ==================== DYNAMIC MOOD / SAUTE D'HUMEUR ENGINE ==================== */

    /** 0..100: 0-22 SATISFAITE, 23-48 VIGILANTE, 49-74 SEVERITE, 75-100 INFLEXIBLE */
    var moodScore: Int
        get() = prefs.getInt(K_MOOD_SCORE, defaultMoodForStrictness(baseStrictness)).coerceIn(0, 100)
        set(value) { prefs.edit().putInt(K_MOOD_SCORE, value.coerceIn(0, 100)).commit() }

    var moodReason: String
        get() = prefs.getString(K_MOOD_REASON, "Prise en main du contrôle") ?: ""
        set(value) { prefs.edit().putString(K_MOOD_REASON, value.trim().take(120)).commit() }

    var moodUpdatedAtMs: Long
        get() = prefs.getLong(K_MOOD_UPDATED_AT, 0L)
        set(value) { prefs.edit().putLong(K_MOOD_UPDATED_AT, value).commit() }

    fun getMoodState(score: Int = moodScore): String = when {
        score <= 22 -> MOOD_SATISFAITE
        score <= 48 -> MOOD_VIGILANTE
        score <= 74 -> MOOD_SEVERITE
        else -> MOOD_INFLEXIBLE
    }

    fun getMoodLabelFr(score: Int = moodScore): String = when (getMoodState(score)) {
        MOOD_SATISFAITE -> "Douce · Complices"
        MOOD_VIGILANTE -> "Attentionnée · Jalouse des applis"
        MOOD_SEVERITE -> "Possessive · Réclame ton attention"
        else -> "Intense · Veut tout ton temps"
    }

    fun adjustMood(delta: Int, reason: String? = null): Int {
        synchronized(LOCK) {
            val floor = when (baseStrictness) {
                4 -> 42
                3 -> 24
                2 -> 12
                else -> 0
            }
            val next = (moodScore + delta).coerceIn(floor, 100)
            moodScore = next
            if (!reason.isNullOrBlank()) {
                moodReason = reason.trim().take(120)
            }
            moodUpdatedAtMs = System.currentTimeMillis()
            return next
        }
    }

    fun getMoodPriceMultiplier(): Double {
        val base = when (getMoodState()) {
            MOOD_SATISFAITE -> 0.85
            MOOD_VIGILANTE -> 1.05
            MOOD_SEVERITE -> 1.38
            else -> 1.85
        }
        // Reciprocity adjustment: high trust softens tariffs, manipulation heat spikes them!
        val trustFactor = when {
            trustScore >= 80 -> 0.88
            trustScore >= 65 -> 0.95
            trustScore <= 25 -> 1.25
            trustScore <= 40 -> 1.12
            else -> 1.0
        }
        val manipFactor = 1.0 + (getManipulationCountToday().coerceAtMost(5) * 0.12)
        val extraBoost = if (priceBoostUntilMs > System.currentTimeMillis()) priceBoostMultiplier else 1.0
        return (base * trustFactor * manipFactor * extraBoost).coerceIn(0.70, 3.00)
    }

    /* ==================== V38 ADAPTIVE TRUST, PROACTIVITY, MANIPULATION RADAR & CHECK-INS ==================== */

    /** 0..100: Reciprocity / Trust score. Climbs with respect, punctuality & kept goals; drops with manipulation/excuses/slips. */
    var trustScore: Int
        get() = prefs.getInt(K_TRUST_SCORE, 58).coerceIn(0, 100)
        set(value) { prefs.edit().putInt(K_TRUST_SCORE, value.coerceIn(0, 100)).commit() }

    fun adjustTrust(delta: Int): Int {
        synchronized(LOCK) {
            val next = (trustScore + delta).coerceIn(0, 100)
            trustScore = next
            return next
        }
    }

    fun getTrustLabelFr(score: Int = trustScore): String = when {
        score >= 80 -> "Complice · Haute confiance"
        score >= 60 -> "Équilibrée · Bonne tenue"
        score >= 38 -> "Méfiante · Sous surveillance"
        else -> "Rupture · Tolérance zéro"
    }

    /** 1 = Normale, 2 = Très proactive, 3 = Omniprésente (default 3) */
    var proactivityLevel: Int
        get() = prefs.getInt(K_PROACTIVITY, 3).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(K_PROACTIVITY, value.coerceIn(1, 3)).commit() }

    /** Daily screen-unlock / phone pickup counter & proactive limit */
    fun getPickupsToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_PICKUPS_DAY, "") != today) return 0
        return prefs.getInt(K_PICKUPS_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementPickupsToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_PICKUPS_DAY, "") == today) prefs.getInt(K_PICKUPS_TODAY, 0) else 0
        val next = prev + 1
        prefs.edit().putString(K_PICKUPS_DAY, today).putInt(K_PICKUPS_TODAY, next).commit()
        return next
    }

    var dailyPickupLimit: Int
        get() = prefs.getInt(K_PICKUP_LIMIT, 55).coerceIn(0, 200)
        set(value) { prefs.edit().putInt(K_PICKUP_LIMIT, value.coerceIn(0, 200)).commit() }

    /** Continuous uninterrupted session limit on a distracting app before live proactive intervention (minutes, 0 = off) */
    var continuousSessionLimitMin: Int
        get() = prefs.getInt(K_SESSION_LIMIT_MIN, 20).coerceIn(0, 120)
        set(value) { prefs.edit().putInt(K_SESSION_LIMIT_MIN, value.coerceIn(0, 120)).commit() }

    /** Daily manipulation / excuse / flattery detection counter */
    fun getManipulationCountToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_MANIP_DAY, "") != today) return 0
        return prefs.getInt(K_MANIP_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementManipulationToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_MANIP_DAY, "") == today) prefs.getInt(K_MANIP_TODAY, 0) else 0
        val next = prev + 1
        prefs.edit().putString(K_MANIP_DAY, today).putInt(K_MANIP_TODAY, next).commit()
        return next
    }

    /** Active mandatory check-in awaiting user reply */
    var pendingCheckinQuestion: String
        get() = prefs.getString(K_CHECKIN_Q, "") ?: ""
        set(value) { prefs.edit().putString(K_CHECKIN_Q, value.trim().take(200)).commit() }

    var pendingCheckinDeadlineMs: Long
        get() = prefs.getLong(K_CHECKIN_DEADLINE, 0L)
        set(value) { prefs.edit().putLong(K_CHECKIN_DEADLINE, value).commit() }

    fun hasPendingCheckin(nowMs: Long = System.currentTimeMillis()): Boolean =
        pendingCheckinQuestion.isNotEmpty() && pendingCheckinDeadlineMs > 0L && nowMs < pendingCheckinDeadlineMs + 3600_000L

    fun clearPendingCheckin() {
        prefs.edit().putString(K_CHECKIN_Q, "").putLong(K_CHECKIN_DEADLINE, 0L).commit()
    }

    /** Active Quitte ou Double wager state */
    var activeWagerChallengeId: String
        get() = prefs.getString(K_WAGER_ID, "") ?: ""
        set(value) { prefs.edit().putString(K_WAGER_ID, value).commit() }

    var activeWagerStake: Int
        get() = prefs.getInt(K_WAGER_STAKE, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_WAGER_STAKE, value.coerceAtLeast(0)).commit() }

    /** Proactive patrol timestamps (prevents spam while keeping her genuinely alive) */
    var lastAvgAlertAtMs: Long
        get() = prefs.getLong(K_LAST_AVG_ALERT, 0L)
        set(value) { prefs.edit().putLong(K_LAST_AVG_ALERT, value).commit() }

    var lastSessionAlertAtMs: Long
        get() = prefs.getLong(K_LAST_SESSION_ALERT, 0L)
        set(value) { prefs.edit().putLong(K_LAST_SESSION_ALERT, value).commit() }

    var lastPickupAlertAtMs: Long
        get() = prefs.getLong(K_LAST_PICKUP_ALERT, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PICKUP_ALERT, value).commit() }

    var lastSpontaneousCheckinAtMs: Long
        get() = prefs.getLong(K_LAST_CHECKIN_SENT, 0L)
        set(value) { prefs.edit().putLong(K_LAST_CHECKIN_SENT, value).commit() }

    var lastSpontaneousRewardAtMs: Long
        get() = prefs.getLong(K_LAST_REWARD_SENT, 0L)
        set(value) { prefs.edit().putLong(K_LAST_REWARD_SENT, value).commit() }

    var priceBoostMultiplier: Double
        get() = prefs.getFloat(K_PRICE_BOOST_MULT, 1.0f).toDouble().coerceIn(1.0, 2.5)
        set(value) { prefs.edit().putFloat(K_PRICE_BOOST_MULT, value.toFloat().coerceIn(1.0f, 2.5f)).commit() }

    var priceBoostUntilMs: Long
        get() = prefs.getLong(K_PRICE_BOOST_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_PRICE_BOOST_UNTIL, value).commit() }

    /* ==================== DETERMINISTIC ANTI-CHEAT VIRTUAL BANK ==================== */

    var monthlySalary: Int
        get() = prefs.getInt(K_MONTHLY_SALARY, 1000).coerceIn(100, 100_000)
        set(value) { prefs.edit().putInt(K_MONTHLY_SALARY, value.coerceIn(100, 100_000)).commit() }

    var currencyLabel: String
        get() = prefs.getString(K_CURRENCY_LABEL, "cr")?.trim().orEmpty().ifEmpty { "cr" }
        set(value) { prefs.edit().putString(K_CURRENCY_LABEL, value.trim().take(6).ifEmpty { "cr" }).commit() }

    var balance: Int
        get() = prefs.getInt(K_BALANCE, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_BALANCE, value.coerceAtLeast(0)).commit() }

    var savingsBalance: Int
        get() = prefs.getInt(K_SAVINGS_BALANCE, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_SAVINGS_BALANCE, value.coerceAtLeast(0)).commit() }

    var pendingAdvanceDebt: Int
        get() = prefs.getInt(K_ADVANCE_DEBT, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_ADVANCE_DEBT, value.coerceAtLeast(0)).commit() }

    var lastPaydayMs: Long
        get() = prefs.getLong(K_LAST_PAYDAY_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PAYDAY_MS, value).commit() }

    var nextPaydayMs: Long
        get() = prefs.getLong(K_NEXT_PAYDAY_MS, 0L)
        set(value) { prefs.edit().putLong(K_NEXT_PAYDAY_MS, value).commit() }

    var paydayElapsedAnchorMs: Long
        get() = prefs.getLong(K_PAYDAY_ELAPSED, 0L)
        set(value) { prefs.edit().putLong(K_PAYDAY_ELAPSED, value).commit() }

    var lastSavingsBonusMs: Long
        get() = prefs.getLong(K_LAST_SAVINGS_BONUS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_SAVINGS_BONUS, value).commit() }

    var spendingFreezeUntilMs: Long
        get() = prefs.getLong(K_SPENDING_FREEZE_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_SPENDING_FREEZE_UNTIL, value).commit() }

    var streakDays: Int
        get() = prefs.getInt(K_STREAK_DAYS, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_STREAK_DAYS, value.coerceAtLeast(0)).commit() }

    var lastStreakDayKey: String
        get() = prefs.getString(K_LAST_STREAK_DAY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_STREAK_DAY, value).commit() }

    fun isSpendingFrozenNow(nowMs: Long = System.currentTimeMillis()): Boolean =
        spendingFreezeUntilMs > nowMs

    fun getDailyChallengeEarnCap(): Int = (monthlySalary * 15 / 100).coerceIn(30, 500)

    fun getDailyChallengeEarnedToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_CHAL_EARN_DAY, "") != today) return 0
        return prefs.getInt(K_CHAL_EARN_TODAY, 0).coerceAtLeast(0)
    }

    private fun addDailyChallengeEarned(amount: Int) {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_CHAL_EARN_DAY, "") == today) prefs.getInt(K_CHAL_EARN_TODAY, 0) else 0
        prefs.edit()
            .putString(K_CHAL_EARN_DAY, today)
            .putInt(K_CHAL_EARN_TODAY, prev + amount)
            .commit()
    }

    fun getPurchasesTodayCount(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_PURCHASES_DAY, "") != today) return 0
        return prefs.getInt(K_PURCHASES_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementPurchasesToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_PURCHASES_DAY, "") == today) prefs.getInt(K_PURCHASES_TODAY, 0) else 0
        val next = prev + 1
        prefs.edit().putString(K_PURCHASES_DAY, today).putInt(K_PURCHASES_TODAY, next).commit()
        return next
    }

    fun getBlockedAttemptsToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_BLOCKED_ATTEMPTS_DAY, "") != today) return 0
        return prefs.getInt(K_BLOCKED_ATTEMPTS_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementBlockedAttemptsToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_BLOCKED_ATTEMPTS_DAY, "") == today) prefs.getInt(K_BLOCKED_ATTEMPTS_TODAY, 0) else 0
        val next = prev + 1
        prefs.edit().putString(K_BLOCKED_ATTEMPTS_DAY, today).putInt(K_BLOCKED_ATTEMPTS_TODAY, next).commit()
        return next
    }

    /** Compute fair yet tough dynamic price for a pass of `durationMin` minutes. */
    fun computePassPrice(durationMin: Int, pkg: String = "", nowMs: Long = System.currentTimeMillis()): Int {
        val base15 = (monthlySalary / 38.0).coerceAtLeast(15.0)
        val durationFactor = (durationMin.coerceIn(5, 120) / 15.0)
        val moodMult = getMoodPriceMultiplier()
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        // Late night or peak work hours cost more!
        val hourMult = when {
            hour >= 23 || hour < 6 -> 1.55
            hour in 9..11 || hour in 14..17 -> 1.25
            else -> 1.0
        }
        val repeatMult = 1.0 + (getPurchasesTodayCount().coerceAtMost(6) * 0.16)
        val cat = if (pkg.isNotEmpty() && !pkg.startsWith("__") && !pkg.startsWith("cat:")) {
            ScreenTimeHelper.getAppCategoryForPackage(appContext, pkg)
        } else null
        val catMult = when (cat) {
            "social", "games" -> 1.20
            "video" -> 1.12
            else -> 1.0
        }
        val raw = base15 * durationFactor * moodMult * hourMult * repeatMult * catMult
        val austerityMult = if (austerityModeActive) 1.35 else 1.0
        val discountFactor = if (loyaltyDiscountUntilMs > nowMs) (1.0 - loyaltyDiscountPct / 100.0) else 1.0
        val adjusted = raw * austerityMult * discountFactor
        return (Math.round(adjusted / 5.0) * 5).toInt().coerceIn(10, (monthlySalary / 2).coerceAtLeast(60))
    }

    /* ==================== V39 DISCIPLINE RANK, XP, RITUALS, ESCALATION, SAVINGS LOCK & BURN RATE ==================== */

    var disciplineXp: Int
        get() = prefs.getInt(K_XP, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_XP, value.coerceAtLeast(0)).commit() }

    fun addDisciplineXp(delta: Int): Pair<Int, Boolean> {
        synchronized(LOCK) {
            val prevRank = getRankIndex(disciplineXp)
            val next = (disciplineXp + delta).coerceAtLeast(0)
            disciplineXp = next
            val nextRank = getRankIndex(next)
            return Pair(next, nextRank > prevRank)
        }
    }

    fun getRankIndex(xp: Int = disciplineXp): Int = when {
        xp >= 2500 -> 9
        xp >= 1800 -> 8
        xp >= 1250 -> 7
        xp >= 850 -> 6
        xp >= 550 -> 5
        xp >= 340 -> 4
        xp >= 190 -> 3
        xp >= 95 -> 2
        xp >= 35 -> 1
        else -> 0
    }

    fun getRankNameFr(xp: Int = disciplineXp): String = RANK_NAMES[getRankIndex(xp)]

    fun getNextRankXpTarget(xp: Int = disciplineXp): Int = RANK_THRESHOLDS.getOrElse(getRankIndex(xp) + 1) { 3000 }

    var wagersWon: Int
        get() = prefs.getInt(K_WAGERS_WON, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_WAGERS_WON, value.coerceAtLeast(0)).commit() }

    var wagersLost: Int
        get() = prefs.getInt(K_WAGERS_LOST, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_WAGERS_LOST, value.coerceAtLeast(0)).commit() }

    /** Daily Escalation Ladder (0..4): rises on repeated slips/tamper, resets each morning */
    fun getEscalationLevelToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_ESC_DAY, "") != today) return 0
        return prefs.getInt(K_ESC_LVL, 0).coerceIn(0, 4)
    }

    fun bumpEscalationToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_ESC_DAY, "") == today) prefs.getInt(K_ESC_LVL, 0) else 0
        val next = (prev + 1).coerceAtMost(4)
        prefs.edit().putString(K_ESC_DAY, today).putInt(K_ESC_LVL, next).commit()
        return next
    }

    /** Daily Mandatory Rituals ("morning", "focus", "evening") */
    fun isRitualDoneToday(kind: String): Boolean {
        val today = todayDateKey()
        return prefs.getString("ritual_done_$kind", "") == today
    }

    fun markRitualDoneToday(kind: String): Boolean {
        val today = todayDateKey()
        if (prefs.getString("ritual_done_$kind", "") == today) return false
        prefs.edit().putString("ritual_done_$kind", today).commit()
        return true
    }

    /** Savings Vault Lock: locks withdrawals until timestamp in exchange for +10% weekly bonus! */
    var savingsLockedUntilMs: Long
        get() = prefs.getLong(K_SAVINGS_LOCK_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_SAVINGS_LOCK_UNTIL, value).commit() }

    fun isSavingsLockedNow(nowMs: Long = System.currentTimeMillis()): Boolean =
        savingsLockedUntilMs > nowMs

    /** Loyalty Discount (when Trust is high & user negotiates politely once/day) */
    var loyaltyDiscountPct: Int
        get() = prefs.getInt(K_LOYALTY_DISC_PCT, 0).coerceIn(0, 35)
        set(value) { prefs.edit().putInt(K_LOYALTY_DISC_PCT, value.coerceIn(0, 35)).commit() }

    var loyaltyDiscountUntilMs: Long
        get() = prefs.getLong(K_LOYALTY_DISC_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_LOYALTY_DISC_UNTIL, value).commit() }

    /** Budget burn-rate helper: % of monthly salary consumed vs % of month elapsed */
    fun getBudgetHealthStatus(nowMs: Long = System.currentTimeMillis()): Triple<Int, Int, String> {
        val spentPct = (((monthlySalary - balance).coerceAtLeast(0) * 100) / monthlySalary.coerceAtLeast(1)).coerceIn(0, 100)
        val elapsedMs = (nowMs - lastPaydayMs).coerceAtLeast(0L)
        val monthPct = ((elapsedMs * 100L) / PAYDAY_INTERVAL_MS).toInt().coerceIn(3, 100)
        val status = when {
            balance < (monthlySalary * 15 / 100) && monthPct < 75 -> "CRITIQUE"
            spentPct - monthPct >= 25 -> "RAPIDE"
            spentPct <= monthPct -> "SAIN"
            else -> "VIGILANCE"
        }
        return Triple(spentPct, monthPct, status)
    }

    /** Tracks graduation announcement so we celebrate contract completion exactly once */
    var graduationAnnouncedForEndMs: Long
        get() = prefs.getLong(K_GRAD_ANNOUNCED, 0L)
        set(value) { prefs.edit().putLong(K_GRAD_ANNOUNCED, value).commit() }

    /** Scenario cooldown timestamps */
    fun canRunScenario(key: String, cooldownMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong("scen_cd_$key", 0L)
        return (nowMs - last) >= cooldownMs
    }

    fun markScenarioRan(key: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong("scen_cd_$key", nowMs).commit()
    }

    /* ==================== V40 HUMAN CONVERSATIONAL REALISM, STYLE, GRUDGE & JUSTIFICATION ==================== */

    /** "direct" (tranchante/froide) | "teasing" (taquine/psychologue) | "mentor" (exigeante/protectrice) */
    var voiceStyle: String
        get() = prefs.getString(K_VOICE_STYLE, "teasing") ?: "teasing"
        set(value) { prefs.edit().putString(K_VOICE_STYLE, value).commit() }

    /** Optional personal directives / context written by the user (e.g. goals, habits to push) */
    var customBio: String
        get() = prefs.getString(K_CUSTOM_BIO, "")?.trim().orEmpty()
        set(value) { prefs.edit().putString(K_CUSTOM_BIO, value.trim().take(360)).commit() }

    /** Emotional momentum: carries tension ("grudge") or warmth ("softSpot") across turns like a real person! */
    var grudgeUntilMs: Long
        get() = prefs.getLong(K_GRUDGE_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_GRUDGE_UNTIL, value).commit() }

    var softSpotUntilMs: Long
        get() = prefs.getLong(K_SOFTSPOT_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_SOFTSPOT_UNTIL, value).commit() }

    var lastInteractionTone: String
        get() = prefs.getString(K_LAST_TONE, "neutral") ?: "neutral"
        set(value) { prefs.edit().putString(K_LAST_TONE, value).commit() }

    var lastUserMessageAtMs: Long
        get() = prefs.getLong(K_LAST_USER_MSG_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_USER_MSG_MS, value).commit() }

    var lastCoachMessageAtMs: Long
        get() = prefs.getLong(K_LAST_COACH_MSG_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_COACH_MSG_MS, value).commit() }

    /** Tracks consecutive purely transactional unlock requests so she calls out "tu ne m'écris que pour négocier" */
    var unlockRequestsInRow: Int
        get() = prefs.getInt(K_UNLOCK_IN_ROW, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_UNLOCK_IN_ROW, value.coerceAtLeast(0)).commit() }

    /** Counter-questioning memory: when she asks "Pour faire quoi exactement ?" before deciding! */
    var awaitingJustificationPkg: String
        get() = prefs.getString(K_JUST_PKG, "") ?: ""
        set(value) { prefs.edit().putString(K_JUST_PKG, value).commit() }

    var awaitingJustificationAppName: String
        get() = prefs.getString(K_JUST_APP, "") ?: ""
        set(value) { prefs.edit().putString(K_JUST_APP, value).commit() }

    var awaitingJustificationMin: Int
        get() = prefs.getInt(K_JUST_MIN, 15).coerceIn(5, 90)
        set(value) { prefs.edit().putInt(K_JUST_MIN, value.coerceIn(5, 90)).commit() }

    var awaitingJustificationAtMs: Long
        get() = prefs.getLong(K_JUST_AT, 0L)
        set(value) { prefs.edit().putLong(K_JUST_AT, value).commit() }

    fun hasPendingJustification(nowMs: Long = System.currentTimeMillis()): Boolean =
        awaitingJustificationPkg.isNotEmpty() && awaitingJustificationAtMs > 0L && (nowMs - awaitingJustificationAtMs) < 12 * 60_000L

    fun clearPendingJustification() {
        prefs.edit()
            .putString(K_JUST_PKG, "")
            .putString(K_JUST_APP, "")
            .putLong(K_JUST_AT, 0L)
            .commit()
    }

    /* ==================== V41 MEDIA BANK VIDEOS, FLOATING PRESENCE, SURGICAL FEED, NOTIF SHIELD, WALLPAPER & STEPS ==================== */

    var photoBankVideosEnabled: Boolean
        get() = prefs.getBoolean(K_PB_VIDEOS, true)
        set(value) { prefs.edit().putBoolean(K_PB_VIDEOS, value).commit() }

    var photoBankVideoAudioEnabled: Boolean
        get() = prefs.getBoolean(K_PB_VIDEO_AUDIO, true)
        set(value) { prefs.edit().putBoolean(K_PB_VIDEO_AUDIO, value).commit() }

    /** 1 = Modérée (40m), 2 = Fréquente (16m), 3 = Intense (7m) */
    var mediaDropFrequency: Int
        get() = prefs.getInt(K_MEDIA_DROP_FREQ, 2).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(K_MEDIA_DROP_FREQ, value.coerceIn(1, 3)).commit() }

    fun getMediaDropCooldownMs(): Long = when (mediaDropFrequency) {
        3 -> 75_000L
        2 -> 3L * 60_000L
        else -> 7L * 60_000L
    }

    var floatingPresenceEnabled: Boolean
        get() = prefs.getBoolean(K_FLOAT_ENABLED, true)
        set(value) { prefs.edit().putBoolean(K_FLOAT_ENABLED, value).commit() }

    /** 1 = Discrète (2m), 2 = Normale (45s), 3 = Extrême 3s (20s) */
    var floatingPresenceFreq: Int
        get() = prefs.getInt(K_FLOAT_FREQ, 3).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(K_FLOAT_FREQ, value.coerceIn(1, 3)).commit() }

    var lastFloatingPresenceAtMs: Long
        get() = prefs.getLong(K_LAST_FLOAT_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_FLOAT_MS, value).commit() }

    fun getFloatingPresenceCooldownMs(): Long = when (floatingPresenceFreq) {
        3 -> 20_000L
        2 -> 45_000L
        else -> 2L * 60_000L
    }

    var blockYoutubeShorts: Boolean
        get() = prefs.getBoolean(K_BLK_YT_SHORTS, true)
        set(value) { prefs.edit().putBoolean(K_BLK_YT_SHORTS, value).commit() }

    var blockInstagramReels: Boolean
        get() = prefs.getBoolean(K_BLK_IG_REELS, true)
        set(value) { prefs.edit().putBoolean(K_BLK_IG_REELS, value).commit() }

    var blockSnapSpotlight: Boolean
        get() = prefs.getBoolean(K_BLK_SNAP_SPOT, true)
        set(value) { prefs.edit().putBoolean(K_BLK_SNAP_SPOT, value).commit() }

    fun getCoachBlockedKeywords(): Set<String> {
        val raw = prefs.getString(K_COACH_KEYWORDS, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split('\n').map { it.trim().lowercase() }.filter { it.length >= 3 }.toSet()
    }

    fun setCoachBlockedKeywords(words: Collection<String>) {
        val clean = words.map { it.trim().lowercase() }.filter { it.length >= 3 }.distinct().take(40)
        prefs.edit().putString(K_COACH_KEYWORDS, clean.joinToString("\n")).commit()
    }

    var notifShieldEnabled: Boolean
        get() = prefs.getBoolean(K_NOTIF_SHIELD, true)
        set(value) { prefs.edit().putBoolean(K_NOTIF_SHIELD, value).commit() }

    /** "off" | "daily" | "mood" */
    var wallpaperAutoMode: String
        get() = prefs.getString(K_WALL_MODE, "off") ?: "off"
        set(value) { prefs.edit().putString(K_WALL_MODE, value).commit() }

    /** "both" | "home" | "lock" */
    var wallpaperTarget: String
        get() = prefs.getString(K_WALL_TARGET, "both") ?: "both"
        set(value) { prefs.edit().putString(K_WALL_TARGET, value).commit() }

    var lastWallpaperChangeDay: String
        get() = prefs.getString(K_LAST_WALL_DAY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_WALL_DAY, value).commit() }

    /** "clean" | "obsidian" | "portrait_blur" | "folder_blur" | "velvet" */
    var chatTheme: String
        get() = prefs.getString(K_CHAT_THEME, "clean") ?: "clean"
        set(value) { prefs.edit().putString(K_CHAT_THEME, value).commit() }

    var dailyStepGoal: Int
        get() = prefs.getInt(K_STEP_GOAL, 6000).coerceIn(1000, 30_000)
        set(value) { prefs.edit().putInt(K_STEP_GOAL, value.coerceIn(1000, 30_000)).commit() }

    fun getStepsToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_STEPS_DAY, "") != today) return 0
        return prefs.getInt(K_STEPS_TODAY, 0).coerceAtLeast(0)
    }

    fun updateSensorStepCounter(totalSinceBoot: Int): Int {
        val today = todayDateKey()
        val savedDay = prefs.getString(K_STEPS_DAY, "") ?: ""
        val baseline = prefs.getInt(K_STEPS_BASE, -1)
        return if (savedDay != today || baseline < 0 || totalSinceBoot < baseline) {
            prefs.edit()
                .putString(K_STEPS_DAY, today)
                .putInt(K_STEPS_BASE, totalSinceBoot)
                .putInt(K_STEPS_TODAY, if (savedDay == today && baseline > totalSinceBoot) getStepsToday() else 0)
                .commit()
            getStepsToday()
        } else {
            val steps = (totalSinceBoot - baseline).coerceAtLeast(0)
            prefs.edit().putInt(K_STEPS_TODAY, steps).commit()
            steps
        }
    }

    var morningRoutineEnabled: Boolean
        get() = prefs.getBoolean(K_MORNING_GATE, true)
        set(value) { prefs.edit().putBoolean(K_MORNING_GATE, value).commit() }

    fun isMorningRoutinePendingNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!morningRoutineEnabled) return false
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        if (hour !in 5..12) return false
        return prefs.getString(K_MORNING_GATE_DONE_DAY, "") != todayDateKey()
    }

    fun markMorningRoutineDone() {
        prefs.edit().putString(K_MORNING_GATE_DONE_DAY, todayDateKey()).commit()
    }

    var procrastinationTaxEnabled: Boolean
        get() = prefs.getBoolean(K_PROCRAST_TAX, true)
        set(value) { prefs.edit().putBoolean(K_PROCRAST_TAX, value).commit() }

    var lastProcrastinationTaxMs: Long
        get() = prefs.getLong(K_LAST_TAX_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_TAX_MS, value).commit() }

    var lastWeeklyReportKey: String
        get() = prefs.getString(K_LAST_WEEKLY_KEY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_WEEKLY_KEY, value).commit() }

    var surgicalKillsToday: Int
        get() = if (prefs.getString(K_SURG_DAY, "") == todayDateKey()) prefs.getInt(K_SURG_COUNT, 0) else 0
        set(value) {
            prefs.edit().putString(K_SURG_DAY, todayDateKey()).putInt(K_SURG_COUNT, value.coerceAtLeast(0)).commit()
        }

    fun incrementSurgicalKillsToday(): Int {
        val next = surgicalKillsToday + 1
        surgicalKillsToday = next
        return next
    }

    /* ==================== V42 COUNCIL, EMERGENCY PAUSE PERSISTENCE, TINT, NIGHT MOTION, RENT/AUSTERITY & QUARANTINE ==================== */

    var councilEnabled: Boolean
        get() = prefs.getBoolean(K_COUNCIL_ENABLED, true)
        set(value) { prefs.edit().putBoolean(K_COUNCIL_ENABLED, value).commit() }

    var pausedByEmergencyPin: Boolean
        get() = prefs.getBoolean(K_PAUSED_BY_PIN, false)
        set(value) { prefs.edit().putBoolean(K_PAUSED_BY_PIN, value).commit() }

    var lastEmergencyPauseAtMs: Long
        get() = prefs.getLong(K_LAST_PIN_PAUSE_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PIN_PAUSE_MS, value).commit() }

    var emergencyPauseCount: Int
        get() = prefs.getInt(K_PIN_PAUSE_COUNT, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_PIN_PAUSE_COUNT, value.coerceAtLeast(0)).commit() }

    fun hasExistingSetup(): Boolean =
        coachEnabled || pausedByEmergencyPin || (monthlySalary > 0 && commitmentDays > 0 && lastPaydayMs > 0L)

    /** "off" | "dim_gray" | "amber_night" */
    var screenTintMode: String
        get() = prefs.getString(K_SCREEN_TINT_MODE, "off") ?: "off"
        set(value) { prefs.edit().putString(K_SCREEN_TINT_MODE, value).commit() }

    var screenTintAutoEnabled: Boolean
        get() = prefs.getBoolean(K_SCREEN_TINT_AUTO, true)
        set(value) { prefs.edit().putBoolean(K_SCREEN_TINT_AUTO, value).commit() }

    var nightMotionGuardEnabled: Boolean
        get() = prefs.getBoolean(K_NIGHT_MOTION, true)
        set(value) { prefs.edit().putBoolean(K_NIGHT_MOTION, value).commit() }

    var lastNightMotionAlertMs: Long
        get() = prefs.getLong(K_LAST_NIGHT_MOTION_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_NIGHT_MOTION_MS, value).commit() }

    var heatmapAutoShieldEnabled: Boolean
        get() = prefs.getBoolean(K_HEATMAP_SHIELD, true)
        set(value) { prefs.edit().putBoolean(K_HEATMAP_SHIELD, value).commit() }

    var lastHeatmapShieldDay: String
        get() = prefs.getString(K_LAST_HEATMAP_DAY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_HEATMAP_DAY, value).commit() }

    var weeklyRentEnabled: Boolean
        get() = prefs.getBoolean(K_WEEKLY_RENT_ON, true)
        set(value) { prefs.edit().putBoolean(K_WEEKLY_RENT_ON, value).commit() }

    var weeklyRentAmount: Int
        get() {
            val saved = prefs.getInt(K_WEEKLY_RENT_AMT, 0)
            return if (saved > 0) saved else ((monthlySalary * 15 / 100) / 10 * 10).coerceIn(40, 2000)
        }
        set(value) { prefs.edit().putInt(K_WEEKLY_RENT_AMT, value.coerceIn(0, 10_000)).commit() }

    var lastRentWeekKey: String
        get() = prefs.getString(K_LAST_RENT_WEEK, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_RENT_WEEK, value).commit() }

    var austerityModeActive: Boolean
        get() = prefs.getBoolean(K_AUSTERITY_ACTIVE, false)
        set(value) { prefs.edit().putBoolean(K_AUSTERITY_ACTIVE, value).commit() }

    var simulatedCallsEnabled: Boolean
        get() = prefs.getBoolean(K_SIM_CALLS_ON, true)
        set(value) { prefs.edit().putBoolean(K_SIM_CALLS_ON, value).commit() }

    var lastSimulatedCallAtMs: Long
        get() = prefs.getLong(K_LAST_SIM_CALL_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_SIM_CALL_MS, value).commit() }

    var mediaQuarantineAutoAllowed: Boolean
        get() = prefs.getBoolean(K_MEDIA_QUAR_AUTO, true)
        set(value) { prefs.edit().putBoolean(K_MEDIA_QUAR_AUTO, value).commit() }

    /* ==================== V43 CONTROL SUITE (#3, #7, #12, #14, #15, #17, #18) ==================== */

    /** Unified check for monitored leisure / distraction apps (NEVER blocks system, Settings, Play Store or self). */
    fun isDistractionPackage(pkg: String): Boolean {
        if (pkg.isBlank() || pkg == appContext.packageName) return false
        if (ScreenTimeHelper.isProtectedSystemPackage(appContext, pkg)) return false
        if (ScreenTimeHelper.isSettingsOrStorePackage(pkg)) return false
        if (CoachRestrictionGovernor.isLifeUtility(pkg)) return false
        if (getManagedDistractionPackages().contains(pkg)) return true
        val cat = ScreenTimeHelper.getAppCategoryForPackage(appContext, pkg)
        return cat in setOf("social", "video", "games", "shopping")
    }

    // #3 Anti-Sedentary Guard ("Bouge pour débloquer")
    var sedentaryGuardEnabled: Boolean
        get() = prefs.getBoolean(K_SED_ENABLED, true)
        set(value) { prefs.edit().putBoolean(K_SED_ENABLED, value).commit() }

    var sedentaryScreenMin: Int
        get() = prefs.getInt(K_SED_SCREEN_MIN, 60).coerceIn(20, 180)
        set(value) { prefs.edit().putInt(K_SED_SCREEN_MIN, value.coerceIn(20, 180)).commit() }

    var sedentaryRequiredSteps: Int
        get() = prefs.getInt(K_SED_REQ_STEPS, 150).coerceIn(30, 600)
        set(value) { prefs.edit().putInt(K_SED_REQ_STEPS, value.coerceIn(30, 600)).commit() }

    var sedentaryLockActive: Boolean
        get() = prefs.getBoolean(K_SED_LOCK_ACTIVE, false)
        set(value) { prefs.edit().putBoolean(K_SED_LOCK_ACTIVE, value).commit() }

    var sedentaryBaselineSteps: Int
        get() = prefs.getInt(K_SED_BASE_STEPS, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_SED_BASE_STEPS, value.coerceAtLeast(0)).commit() }

    var sedentaryAnchorScreenMin: Int
        get() = if (prefs.getString(K_SED_ANCHOR_DAY, "") == todayDateKey()) prefs.getInt(K_SED_ANCHOR_MIN, 0) else 0
        set(value) {
            prefs.edit().putString(K_SED_ANCHOR_DAY, todayDateKey()).putInt(K_SED_ANCHOR_MIN, value.coerceAtLeast(0)).commit()
        }

    var sedentaryAnchorSteps: Int
        get() = if (prefs.getString(K_SED_ANCHOR_DAY, "") == todayDateKey()) prefs.getInt(K_SED_ANCHOR_STEPS, 0) else 0
        set(value) {
            prefs.edit().putString(K_SED_ANCHOR_DAY, todayDateKey()).putInt(K_SED_ANCHOR_STEPS, value.coerceAtLeast(0)).commit()
        }

    fun getSedentaryStepsDone(): Int {
        if (!sedentaryLockActive) return 0
        return (getStepsToday() - sedentaryBaselineSteps).coerceAtLeast(0)
    }

    fun clearSedentaryLock(currentScreenMin: Int = 0) {
        sedentaryLockActive = false
        sedentaryAnchorScreenMin = currentScreenMin.coerceAtLeast(0)
        sedentaryAnchorSteps = getStepsToday()
    }

    // #7 Universal Feed Scroll / Swipe Quota (in addition to Shorts/Reels blocker)
    var scrollQuotaEnabled: Boolean
        get() = prefs.getBoolean(K_SCROLL_QUOTA_ON, true)
        set(value) { prefs.edit().putBoolean(K_SCROLL_QUOTA_ON, value).commit() }

    var scrollQuotaLimit: Int
        get() = prefs.getInt(K_SCROLL_QUOTA_LIM, 25).coerceIn(5, 150)
        set(value) { prefs.edit().putInt(K_SCROLL_QUOTA_LIM, value.coerceIn(5, 150)).commit() }

    var scrollQuotaCooldownMin: Int
        get() = prefs.getInt(K_SCROLL_QUOTA_COOL, 15).coerceIn(3, 90)
        set(value) { prefs.edit().putInt(K_SCROLL_QUOTA_COOL, value.coerceIn(3, 90)).commit() }

    fun getScrollSwipesToday(): Int {
        if (prefs.getString(K_SCROLL_SWIPES_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_SCROLL_SWIPES_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementScrollSwipesToday(): Int {
        val next = getScrollSwipesToday() + 1
        prefs.edit().putString(K_SCROLL_SWIPES_DAY, todayDateKey()).putInt(K_SCROLL_SWIPES_TODAY, next).commit()
        return next
    }

    fun getScrollCooldownUntilMs(pkg: String, nowMs: Long = System.currentTimeMillis()): Long {
        if (pkg.isBlank()) return 0L
        val raw = prefs.getString(K_SCROLL_COOL_MAP, "{}") ?: "{}"
        return try {
            val obj = org.json.JSONObject(raw)
            val v = obj.optLong(pkg, 0L)
            if (v > nowMs) v else 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun setScrollCooldownUntilMs(pkg: String, untilMs: Long) {
        if (pkg.isBlank()) return
        val now = System.currentTimeMillis()
        val obj = try {
            org.json.JSONObject(prefs.getString(K_SCROLL_COOL_MAP, "{}") ?: "{}")
        } catch (_: Throwable) {
            org.json.JSONObject()
        }
        val clean = org.json.JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optLong(k, 0L)
            if (v > now && k != pkg) clean.put(k, v)
        }
        if (untilMs > now) clean.put(pkg, untilMs)
        prefs.edit().putString(K_SCROLL_COOL_MAP, clean.toString()).commit()
    }

    fun hasAnyActiveScrollCooldown(nowMs: Long = System.currentTimeMillis()): Boolean {
        val raw = prefs.getString(K_SCROLL_COOL_MAP, "{}") ?: "{}"
        return try {
            val obj = org.json.JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                if (obj.optLong(keys.next(), 0L) > nowMs) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun clearAllScrollCooldowns() {
        prefs.edit().putString(K_SCROLL_COOL_MAP, "{}").commit()
    }

    // #12 Drip-Feed Mode ("Compte-gouttes" : X min every Y min)
    var dripFeedEnabled: Boolean
        get() = prefs.getBoolean(K_DRIP_ENABLED, true)
        set(value) { prefs.edit().putBoolean(K_DRIP_ENABLED, value).commit() }

    var dripSliceMin: Int
        get() = prefs.getInt(K_DRIP_SLICE_MIN, 10).coerceIn(2, 30)
        set(value) { prefs.edit().putInt(K_DRIP_SLICE_MIN, value.coerceIn(2, 30)).commit() }

    var dripIntervalMin: Int
        get() = prefs.getInt(K_DRIP_INTERVAL_MIN, 120).coerceIn(15, 360)
        set(value) { prefs.edit().putInt(K_DRIP_INTERVAL_MIN, value.coerceIn(15, 360)).commit() }

    var dripWindowStartMs: Long
        get() = prefs.getLong(K_DRIP_WIN_START, 0L)
        set(value) { prefs.edit().putLong(K_DRIP_WIN_START, value).commit() }

    var dripUsedSecInWindow: Int
        get() = prefs.getInt(K_DRIP_USED_SEC, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_DRIP_USED_SEC, value.coerceAtLeast(0)).commit() }

    // #14 Persistent Audio Volume Cap / Force Mute + #15 Auto Kill Media
    var volumeCapEnabled: Boolean
        get() = prefs.getBoolean(K_VOL_CAP_ON, true)
        set(value) { prefs.edit().putBoolean(K_VOL_CAP_ON, value).commit() }

    var volumeCapPct: Int
        get() = prefs.getInt(K_VOL_CAP_PCT, 35).coerceIn(0, 80)
        set(value) { prefs.edit().putInt(K_VOL_CAP_PCT, value.coerceIn(0, 80)).commit() }

    var volumeCapOnlyDistractions: Boolean
        get() = prefs.getBoolean(K_VOL_CAP_DISTR_ONLY, true)
        set(value) { prefs.edit().putBoolean(K_VOL_CAP_DISTR_ONLY, value).commit() }

    var autoKillMediaOnOrder: Boolean
        get() = prefs.getBoolean(K_AUTO_KILL_MEDIA, true)
        set(value) { prefs.edit().putBoolean(K_AUTO_KILL_MEDIA, value).commit() }

    // #17 Friction Gate (10-30s Breathing & Justification before opening leisure app)
    var frictionGateEnabled: Boolean
        get() = prefs.getBoolean(K_FRICTION_ON, true)
        set(value) { prefs.edit().putBoolean(K_FRICTION_ON, value).commit() }

    var frictionGateSec: Int
        get() = prefs.getInt(K_FRICTION_SEC, 8).coerceIn(5, 30)
        set(value) { prefs.edit().putInt(K_FRICTION_SEC, value.coerceIn(5, 30)).commit() }

    var frictionGateRequireReason: Boolean
        get() = prefs.getBoolean(K_FRICTION_REASON, true)
        set(value) { prefs.edit().putBoolean(K_FRICTION_REASON, value).commit() }

    fun getFrictionResistedToday(): Int {
        if (prefs.getString(K_FRICTION_RES_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_FRICTION_RES_CNT, 0).coerceAtLeast(0)
    }

    fun incrementFrictionResistedToday(): Int {
        val next = getFrictionResistedToday() + 1
        prefs.edit().putString(K_FRICTION_RES_DAY, todayDateKey()).putInt(K_FRICTION_RES_CNT, next).commit()
        return next
    }

    // #18 Hourly & Daily Pickup Quota with Automatic Cooldown
    var pickupGuardEnabled: Boolean
        get() = prefs.getBoolean(K_PICKUP_GUARD_ON, true)
        set(value) { prefs.edit().putBoolean(K_PICKUP_GUARD_ON, value).commit() }

    var maxPickupsPerHour: Int
        get() = prefs.getInt(K_MAX_PICKUPS_HR, 10).coerceIn(3, 30)
        set(value) { prefs.edit().putInt(K_MAX_PICKUPS_HR, value.coerceIn(3, 30)).commit() }

    var pickupCooldownMin: Int
        get() = prefs.getInt(K_PICKUP_COOL_MIN, 10).coerceIn(3, 30)
        set(value) { prefs.edit().putInt(K_PICKUP_COOL_MIN, value.coerceIn(3, 30)).commit() }

    var pickupCooldownUntilMs: Long
        get() = prefs.getLong(K_PICKUP_COOL_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_PICKUP_COOL_UNTIL, value).commit() }

    fun recordPickupTimestampAndCountHour(nowMs: Long = System.currentTimeMillis()): Int {
        val cutoff = nowMs - 3_600_000L
        val raw = prefs.getString(K_PICKUP_HR_TS, "[]") ?: "[]"
        val kept = ArrayList<Long>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val ts = arr.optLong(i, 0L)
                if (ts in cutoff..nowMs) kept.add(ts)
            }
        } catch (_: Throwable) {
        }
        kept.add(nowMs)
        val trimmed = if (kept.size > 60) kept.takeLast(60) else kept
        val out = org.json.JSONArray()
        for (ts in trimmed) out.put(ts)
        prefs.edit().putString(K_PICKUP_HR_TS, out.toString()).commit()
        return trimmed.size
    }

    fun getPickupsThisHour(nowMs: Long = System.currentTimeMillis()): Int {
        val cutoff = nowMs - 3_600_000L
        val raw = prefs.getString(K_PICKUP_HR_TS, "[]") ?: "[]"
        var count = 0
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val ts = arr.optLong(i, 0L)
                if (ts in cutoff..nowMs) count++
            }
        } catch (_: Throwable) {
        }
        return count
    }

    /* ==================== V44 LIVE SCREEN TAKEOVER ("TEAMVIEWER IA") ==================== */

    var liveTakeoverEnabled: Boolean
        get() = prefs.getBoolean(K_TAKEOVER_ENABLED, true)
        set(value) { prefs.edit().putBoolean(K_TAKEOVER_ENABLED, value).commit() }

    var liveTakeoverProactive: Boolean
        get() = prefs.getBoolean(K_TAKEOVER_PROACTIVE, true)
        set(value) { prefs.edit().putBoolean(K_TAKEOVER_PROACTIVE, value).commit() }

    /** 1 = Discret (~55 min), 2 = Actif (~25 min), 3 = Intense (~12 min) */
    var liveTakeoverFrequency: Int
        get() = prefs.getInt(K_TAKEOVER_FREQ, 2).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(K_TAKEOVER_FREQ, value.coerceIn(1, 3)).commit() }

    var liveTakeoverVisionEnabled: Boolean
        get() = prefs.getBoolean(K_TAKEOVER_VISION, true)
        set(value) { prefs.edit().putBoolean(K_TAKEOVER_VISION, value).commit() }

    var liveTakeoverAllowTyping: Boolean
        get() = prefs.getBoolean(K_TAKEOVER_TYPING, true)
        set(value) { prefs.edit().putBoolean(K_TAKEOVER_TYPING, value).commit() }

    var liveTakeoverVoiceEnabled: Boolean
        get() = prefs.getBoolean(K_TAKEOVER_VOICE, false)
        set(value) { prefs.edit().putBoolean(K_TAKEOVER_VOICE, value).commit() }

    var lastLiveTakeoverAtMs: Long
        get() = prefs.getLong(K_LAST_TAKEOVER_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_TAKEOVER_MS, value).commit() }

    var lastLiveTakeoverSummary: String
        get() = prefs.getString(K_LAST_TAKEOVER_SUM, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_TAKEOVER_SUM, value.take(220)).commit() }

    fun getLiveTakeoverCountToday(): Int {
        if (prefs.getString(K_TAKEOVER_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_TAKEOVER_CNT, 0).coerceAtLeast(0)
    }

    fun incrementLiveTakeoverCountToday(): Int {
        val next = getLiveTakeoverCountToday() + 1
        prefs.edit().putString(K_TAKEOVER_DAY, todayDateKey()).putInt(K_TAKEOVER_CNT, next).commit()
        return next
    }

    fun getLiveTakeoverCooldownMs(): Long = when (liveTakeoverFrequency) {
        3 -> 2 * 60_000L
        2 -> 5 * 60_000L
        else -> 12 * 60_000L
    }

    /* ==================== V46/V48/V49 PROACTIVE ATTENTION BATTLE, 3S WATCHDOG & EXTREME MIGRATION ==================== */

    var lastProactiveFreezeAtMs: Long
        get() = prefs.getLong(K_V46_LAST_FREEZE_MS, 0L)
        set(value) { prefs.edit().putLong(K_V46_LAST_FREEZE_MS, value).commit() }

    var lastAttentionBattleAtMs: Long
        get() = prefs.getLong(K_V46_LAST_BATTLE_MS, 0L)
        set(value) { prefs.edit().putLong(K_V46_LAST_BATTLE_MS, value).commit() }

    var lastAppHopCatchAtMs: Long
        get() = prefs.getLong(K_V48_LAST_HOP_MS, 0L)
        set(value) { prefs.edit().putLong(K_V48_LAST_HOP_MS, value).commit() }

    var warmPersonasMigratedV46: Boolean
        get() = prefs.getBoolean(K_V46_WARM_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V46_WARM_MIGRATED, value).commit() }

    var proactivityBoostMigratedV48: Boolean
        get() = prefs.getBoolean(K_V48_BOOST_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V48_BOOST_MIGRATED, value).commit() }

    var extremeSuiteMigratedV49: Boolean
        get() = prefs.getBoolean(K_V49_EXTREME_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V49_EXTREME_MIGRATED, value).commit() }

    var v50DynamicHuntMigrated: Boolean
        get() = prefs.getBoolean(K_V50_HUNT_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V50_HUNT_MIGRATED, value).commit() }

    var v50ManipulativeCouncilMigrated: Boolean
        get() = prefs.getBoolean(K_V50_COUNCIL_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V50_COUNCIL_MIGRATED, value).commit() }

    var lastDirectorMove: String
        get() = prefs.getString(K_V50_LAST_DIR_MOVE, "") ?: ""
        set(value) { prefs.edit().putString(K_V50_LAST_DIR_MOVE, value.take(180)).commit() }

    var lastDirectorAtMs: Long
        get() = prefs.getLong(K_V50_LAST_DIR_AT, 0L)
        set(value) { prefs.edit().putLong(K_V50_LAST_DIR_AT, value).commit() }

    var lastDirectorLlmAtMs: Long
        get() = prefs.getLong(K_V50_LAST_DIR_LLM_AT, 0L)
        set(value) { prefs.edit().putLong(K_V50_LAST_DIR_LLM_AT, value).commit() }

    fun getRecentDirectorWeapons(): List<String> {
        val raw = prefs.getString(K_V50_LAST_WEAPONS, "[]") ?: "[]"
        val out = ArrayList<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) out.add(s)
            }
        } catch (_: Throwable) {}
        return out
    }

    fun recordDirectorWeapon(weapon: String) {
        val clean = weapon.trim()
        if (clean.isEmpty()) return
        val list = getRecentDirectorWeapons().toMutableList()
        list.add(0, clean)
        val arr = JSONArray()
        for (w in list.take(5)) arr.put(w)
        prefs.edit().putString(K_V50_LAST_WEAPONS, arr.toString()).commit()
    }

    /* ==================== V52 HUMAN GOVERNOR: JOKERS, HARD-ACTION BUDGET & MERCY ==================== */

    var v52HumanizedMigrated: Boolean
        get() = prefs.getBoolean(K_V52_HUMANIZED, false)
        set(value) { prefs.edit().putBoolean(K_V52_HUMANIZED, value).commit() }

    fun getJokersUsedToday(): Int {
        if (prefs.getString(K_V52_JOKER_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_V52_JOKER_USED, 0).coerceAtLeast(0)
    }

    fun incrementJokersUsedToday(): Int {
        val next = getJokersUsedToday() + 1
        prefs.edit().putString(K_V52_JOKER_DAY, todayDateKey()).putInt(K_V52_JOKER_USED, next).commit()
        return next
    }

    fun getBonusJokersToday(): Int {
        if (prefs.getString(K_V52_JOKER_BONUS_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_V52_JOKER_BONUS_CNT, 0).coerceIn(0, 4)
    }

    fun addBonusJokerToday(delta: Int = 1): Int {
        val next = (getBonusJokersToday() + delta).coerceIn(0, 4)
        prefs.edit().putString(K_V52_JOKER_BONUS_DAY, todayDateKey()).putInt(K_V52_JOKER_BONUS_CNT, next).commit()
        return next
    }

    /** Timestamps (ms) of the last hard actions (cuts, disables, fines, freezes...) to enforce an hourly budget. */
    fun recordHardAction(nowMs: Long = System.currentTimeMillis()) {
        synchronized(LOCK) {
            val kept = ArrayList<Long>()
            try {
                val arr = JSONArray(prefs.getString(K_V52_HARD_TS, "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val t = arr.optLong(i, 0L)
                    if (nowMs - t < 3_600_000L) kept.add(t)
                }
            } catch (_: Throwable) {
            }
            kept.add(nowMs)
            val out = JSONArray()
            for (t in kept.takeLast(20)) out.put(t)
            prefs.edit().putString(K_V52_HARD_TS, out.toString()).commit()
        }
    }

    fun countHardActionsLastHour(nowMs: Long = System.currentTimeMillis()): Int {
        var c = 0
        try {
            val arr = JSONArray(prefs.getString(K_V52_HARD_TS, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                if (nowMs - arr.optLong(i, 0L) < 3_600_000L) c++
            }
        } catch (_: Throwable) {
        }
        return c
    }

    fun getHardActionsToday(): Int {
        if (prefs.getString(K_V52_HARD_DAY, "") != todayDateKey()) return 0
        return prefs.getInt(K_V52_HARD_DAY_CNT, 0).coerceAtLeast(0)
    }

    fun bumpHardActionsToday(): Int {
        val next = getHardActionsToday() + 1
        prefs.edit().putString(K_V52_HARD_DAY, todayDateKey()).putInt(K_V52_HARD_DAY_CNT, next).commit()
        return next
    }

    var lastHardActionAtMs: Long
        get() = prefs.getLong(K_V52_LAST_HARD_AT, 0L)
        set(value) { prefs.edit().putLong(K_V52_LAST_HARD_AT, value).commit() }

    /* ==================== V47 LIVE DIAGNOSTICS & ACTION AUDIT LOG ==================== */

    var lastLlmStatus: String
        get() = prefs.getString(K_V47_LLM_STATUS, "Prêt") ?: "Prêt"
        set(value) { prefs.edit().putString(K_V47_LLM_STATUS, value.take(180)).commit() }

    fun getLastActionLog(): List<String> {
        val raw = prefs.getString(K_V47_ACTION_LOG, "[]") ?: "[]"
        val out = ArrayList<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) out.add(s)
            }
        } catch (_: Throwable) {}
        return out
    }

    fun appendActionLogEntries(entries: List<String>) {
        if (entries.isEmpty()) return
        synchronized(LOCK) {
            val cur = getLastActionLog().toMutableList()
            for (e in entries) {
                val c = e.trim().take(120)
                if (c.isNotEmpty()) cur.add(0, c)
            }
            val trimmed = cur.take(12)
            val arr = JSONArray()
            for (s in trimmed) arr.put(s)
            prefs.edit().putString(K_V47_ACTION_LOG, arr.toString()).commit()
        }
    }

    /* ==================== V45 TOTAL AUTONOMOUS CONTROL & INTERACTIVE DILEMMAS ==================== */

    /** "punishment" | "negotiation" | "" */
    var pendingDilemmaKind: String
        get() = prefs.getString(K_DILEMMA_KIND, "") ?: ""
        set(value) { prefs.edit().putString(K_DILEMMA_KIND, value).commit() }

    var pendingDilemmaTargetPkg: String
        get() = prefs.getString(K_DILEMMA_PKG, "") ?: ""
        set(value) { prefs.edit().putString(K_DILEMMA_PKG, value).commit() }

    var pendingDilemmaTargetName: String
        get() = prefs.getString(K_DILEMMA_APP, "") ?: ""
        set(value) { prefs.edit().putString(K_DILEMMA_APP, value).commit() }

    var pendingDilemmaFineAmt: Int
        get() = prefs.getInt(K_DILEMMA_FINE, 25).coerceIn(10, 200)
        set(value) { prefs.edit().putInt(K_DILEMMA_FINE, value.coerceIn(10, 200)).commit() }

    var pendingDilemmaAtMs: Long
        get() = prefs.getLong(K_DILEMMA_AT, 0L)
        set(value) { prefs.edit().putLong(K_DILEMMA_AT, value).commit() }

    fun hasPendingDilemma(nowMs: Long = System.currentTimeMillis()): Boolean =
        pendingDilemmaKind.isNotEmpty() && (nowMs - pendingDilemmaAtMs) in 0L..(25 * 60_000L)

    fun clearPendingDilemma() {
        prefs.edit()
            .putString(K_DILEMMA_KIND, "")
            .putString(K_DILEMMA_PKG, "")
            .putString(K_DILEMMA_APP, "")
            .putLong(K_DILEMMA_AT, 0L)
            .commit()
    }

    var lastProactiveSanctionAtMs: Long
        get() = prefs.getLong(K_LAST_PROACTIVE_SANC, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PROACTIVE_SANC, value).commit() }

    /**
     * V52 Humanized Autonomous Control Suite:
     * - Replaces stacked instant walls with balanced adaptive thresholds governed by `CoachRestrictionGovernor`
     *   (warn -> grace window -> joker -> explained cut + organic de-escalation on good days).
     * - Zero user settings outside Emergency PIN — ONLY the AI Council adjusts rules, tiers & posture!
     */
    fun enforceFullAutonomousControlSuite(
        portalPrefs: com.sentinelcam.app.storage.PortalPreferences,
        force: Boolean = false
    ) {
        if (!coachEnabled) return
        val alreadyV52 = v52HumanizedMigrated && prefs.getBoolean(K_V45_SUITE_ARMED, false)
        if (!force && alreadyV52) return

        proactivityBoostMigratedV48 = true
        extremeSuiteMigratedV49 = true
        v50DynamicHuntMigrated = true
        v52HumanizedMigrated = true

        // Humanized personality & balanced Council dynamic
        baseStrictness = 3
        moodVolatility = 2
        proactivityLevel = 3
        councilEnabled = true

        // All surgical & anti-dopamine shields armed
        blockYoutubeShorts = true
        blockInstagramReels = true
        blockSnapSpotlight = true
        notifShieldEnabled = true
        morningRoutineEnabled = true
        procrastinationTaxEnabled = true
        screenTintAutoEnabled = true
        nightMotionGuardEnabled = true
        heatmapAutoShieldEnabled = true
        weeklyRentEnabled = true
        simulatedCallsEnabled = true
        mediaQuarantineAutoAllowed = true

        // Natural overlays, media drops & wallpaper rotation
        floatingPresenceEnabled = true
        floatingPresenceFreq = 2
        photoBankAutoEnabled = true
        photoBankVideosEnabled = true
        photoBankVideoAudioEnabled = true
        mediaDropFrequency = 2
        photoBankMinSec = 15
        photoBankMaxSec = 90
        wallpaperAutoMode = "mood"
        wallpaperTarget = "both"

        // Humane, breathable behavioral thresholds (governed by warn/grace/jokers/budget)
        sedentaryGuardEnabled = true
        sedentaryScreenMin = 45
        sedentaryRequiredSteps = 120
        scrollQuotaEnabled = true
        scrollQuotaLimit = 25
        scrollQuotaCooldownMin = 10
        dripFeedEnabled = true
        dripSliceMin = 12
        dripIntervalMin = 60
        volumeCapEnabled = true
        volumeCapPct = 40
        volumeCapOnlyDistractions = true
        autoKillMediaOnOrder = true
        frictionGateEnabled = true
        frictionGateSec = 8
        frictionGateRequireReason = true
        pickupGuardEnabled = true
        maxPickupsPerHour = 14
        dailyPickupLimit = 60
        pickupCooldownMin = 8
        continuousSessionLimitMin = 18

        // Live Screen Takeover ("TeamViewer IA" + Vision + Typing + Voice)
        liveTakeoverEnabled = true
        liveTakeoverProactive = true
        liveTakeoverVisionEnabled = true
        liveTakeoverAllowTyping = true
        liveTakeoverVoiceEnabled = true
        liveTakeoverFrequency = 2

        // System shields WITHOUT bricking all 4 categories at minute 0
        portalPrefs.quickSettingsGuardEnabled = true
        portalPrefs.parentQuarantineNewApps = true
        portalPrefs.incognitoBlockEnabled = true
        portalPrefs.curfewEnabled = true
        portalPrefs.curfewStartMin = 23 * 60 + 30
        portalPrefs.curfewEndMin = 7 * 60
        portalPrefs.curfewDaysMask = 127
        portalPrefs.reelsSwipeLimit = 12
        portalPrefs.reelsCooldownMin = 12
        portalPrefs.setBlockedAppCategories(emptySet())
        portalPrefs.clearAllAppLocks()

        // Seed & humanize per-app profiles smoothly without erasing learned stats!
        try {
            CoachAppLearningEngine.seedInitialProfilesIfNeeded(appContext, this)
            CoachAppLearningEngine.humanizeExistingProfilesV52(this)
        } catch (_: Throwable) {
        }
        CoachRestrictionGovernor.invalidateClimate()

        prefs.edit().putBoolean(K_V45_SUITE_ARMED, true).commit()
    }

    private fun councilAvatarFile(memberId: String): java.io.File {
        val safe = memberId.replace(Regex("[^a-zA-Z0-9_-]"), "")
        val dir = java.io.File(appContext.filesDir, "council_avatars")
        if (!dir.exists()) dir.mkdirs()
        return java.io.File(dir, "$safe.jpg")
    }

    fun saveCouncilAvatarDataUrl(memberId: String, dataUrl: String): Boolean {
        return try {
            val clean = dataUrl.substringAfter("base64,", dataUrl).trim()
            val bytes = android.util.Base64.decode(clean, android.util.Base64.DEFAULT)
            if (bytes.size < 256) return false
            councilAvatarFile(memberId).writeBytes(bytes)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getCouncilAvatarBytes(memberId: String): ByteArray? {
        val f = councilAvatarFile(memberId)
        if (f.exists() && f.length() > 100L) {
            return try { f.readBytes() } catch (_: Throwable) { null }
        }
        return null
    }

    fun getCouncilAvatarDataUrl(memberId: String): String? {
        val bytes = getCouncilAvatarBytes(memberId) ?: return null
        return "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    fun clearCouncilAvatar(memberId: String) {
        try { councilAvatarFile(memberId).delete() } catch (_: Throwable) {}
    }

    /**
     * Non-destructive emergency PIN pause (v42):
     * Unlocks the phone cleanly while preserving 100% of configuration, Council members,
     * avatars, folders, API keys, XP, ranks, chat history & long-term memory!
     */
    fun pauseWithoutReset(nowMs: Long = System.currentTimeMillis()) {
        coachEnabled = false
        pausedByEmergencyPin = true
        lastEmergencyPauseAtMs = nowMs
        emergencyPauseCount += 1
        spendingFreezeUntilMs = 0L
        screenTintMode = "off"
        sedentaryLockActive = false
        pickupCooldownUntilMs = 0L
        clearAllScrollCooldowns()
        db.upsertLongMemory(
            category = "pattern",
            fact = "A utilisé le code PIN d’urgence pour mettre le contrôle en pause (${emergencyPauseCount}× au total).",
            importance = 5
        )
    }

    /** Resumes seamlessly with 100% preserved configuration & memory! */
    fun resumeFromEmergencyPause(nowMs: Long = System.currentTimeMillis()) {
        coachEnabled = true
        pausedByEmergencyPin = false
        if (commitmentEndMs <= nowMs) {
            commitmentStartMs = nowMs
            commitmentEndMs = nowMs + commitmentDays.coerceAtLeast(7) * 24L * 3600_000L
        }
        adjustMood(+8, "Retour après pause par code d’urgence")
        adjustTrust(-4)
    }

    /** Deterministic bank debit (returns null on insufficient funds). */
    fun debit(amount: Int, kind: String, title: String, detail: String, allowZeroFloor: Boolean = false): CoachTransaction? {
        val cleanAmt = amount.coerceAtLeast(1)
        synchronized(LOCK) {
            val cur = balance
            val actualDebit = if (allowZeroFloor) {
                minOf(cur, cleanAmt)
            } else {
                if (cur < cleanAmt) return null
                cleanAmt
            }
            val next = (cur - actualDebit).coerceAtLeast(0)
            balance = next
            val tx = CoachTransaction(
                id = "tx-${CryptoProtocol.randomHex(6)}",
                timestamp = System.currentTimeMillis(),
                kind = kind,
                amount = -actualDebit,
                balanceAfter = next,
                title = title,
                detail = detail
            )
            db.insertTransaction(tx)
            return tx
        }
    }

    /** Deterministic bank credit (enforces daily challenge cap when `isChallenge = true`). */
    fun credit(amount: Int, kind: String, title: String, detail: String, isChallenge: Boolean = false): CoachTransaction? {
        var cleanAmt = amount.coerceAtLeast(1)
        synchronized(LOCK) {
            if (isChallenge) {
                val cap = getDailyChallengeEarnCap()
                val already = getDailyChallengeEarnedToday()
                val rem = (cap - already).coerceAtLeast(0)
                if (rem <= 0) return null
                cleanAmt = minOf(cleanAmt, rem)
                addDailyChallengeEarned(cleanAmt)
            }
            val next = (balance + cleanAmt).coerceAtMost(monthlySalary * 12)
            balance = next
            val tx = CoachTransaction(
                id = "tx-${CryptoProtocol.randomHex(6)}",
                timestamp = System.currentTimeMillis(),
                kind = kind,
                amount = cleanAmt,
                balanceAfter = next,
                title = title,
                detail = detail
            )
            db.insertTransaction(tx)
            return tx
        }
    }

    fun depositToSavings(amount: Int): Pair<Boolean, String> {
        val cleanAmt = amount.coerceAtLeast(10)
        synchronized(LOCK) {
            if (balance < cleanAmt) return Pair(false, "Solde insuffisant ($balance $currencyLabel disponibles).")
            val tx = debit(cleanAmt, "savings_in", "Virement coffre d’épargne", "Mis de côté dans le coffre sécurisé.")
                ?: return Pair(false, "Solde insuffisant.")
            savingsBalance += cleanAmt
            return Pair(true, "Virement de $cleanAmt $currencyLabel effectué (solde : ${tx.balanceAfter} $currencyLabel).")
        }
    }

    fun withdrawFromSavings(amount: Int, penaltyPct: Int = 0): Pair<Boolean, String> {
        val cleanAmt = amount.coerceAtLeast(10)
        if (isSavingsLockedNow()) {
            val days = (((savingsLockedUntilMs - System.currentTimeMillis()) / (24L * 3600_000L)) + 1L).coerceAtLeast(1L)
            return Pair(false, "Ton coffre d’épargne est scellé encore $days jour(s). Pas question d’y toucher.")
        }
        synchronized(LOCK) {
            if (savingsBalance < cleanAmt) return Pair(false, "Épargne insuffisante ($savingsBalance $currencyLabel dans le coffre).")
            val penalty = (cleanAmt * penaltyPct.coerceIn(0, 30)) / 100
            val net = (cleanAmt - penalty).coerceAtLeast(1)
            savingsBalance = (savingsBalance - cleanAmt).coerceAtLeast(0)
            credit(
                net,
                "savings_out",
                "Retrait coffre d’épargne",
                if (penalty > 0) "Retrait anticipé (-$penalty $currencyLabel de frais)." else "Transfert vers le compte courant."
            )
            return Pair(true, "Retrait de $net $currencyLabel effectué${if (penalty > 0) " (frais -$penalty $currencyLabel)" else ""}.")
        }
    }

    /**
     * Checks if monthly salary payday is genuinely due (protected by monotonic elapsedRealtime()
     * so rolling the phone clock forward cannot mint fake salaries!).
     */
    fun checkAndProcessPaydayIfDue(nowMs: Long = System.currentTimeMillis()): CoachTransaction? {
        synchronized(LOCK) {
            if (!coachEnabled) return null
            val dueAt = nextPaydayMs
            if (dueAt <= 0L || nowMs < dueAt) return null

            // Anti-date-cheat monotonic check if same boot session
            val anchorElapsed = paydayElapsedAnchorMs
            val curElapsed = SystemClock.elapsedRealtime()
            val lastPay = lastPaydayMs
            if (anchorElapsed > 0L && lastPay > 0L && curElapsed >= anchorElapsed) {
                val wallDelta = nowMs - lastPay
                val monoDelta = curElapsed - anchorElapsed
                // If wall clock jumped > 2 days ahead of monotonic uptime inside one boot, refuse fake payday!
                if (wallDelta - monoDelta > 2L * 24L * 3600_000L) {
                    return null
                }
            }

            val debt = pendingAdvanceDebt
            val netPay = (monthlySalary - debt).coerceAtLeast(monthlySalary / 2)
            val paidDebt = (monthlySalary - netPay).coerceAtMost(debt)
            pendingAdvanceDebt = (debt - paidDebt).coerceAtLeast(0)

            val tx = credit(
                netPay,
                "salary",
                "Salaire mensuel fixe",
                if (paidDebt > 0) "Versement mensuel (avance déduite : -$paidDebt $currencyLabel)." else "Versement automatique du salaire mensuel."
            )
            lastPaydayMs = nowMs
            nextPaydayMs = nowMs + PAYDAY_INTERVAL_MS
            paydayElapsedAnchorMs = curElapsed
            return tx
        }
    }

    /** Weekly +5% savings interest if savings >= 50 and untouched for 7 days. */
    fun checkAndProcessSavingsBonusIfDue(nowMs: Long = System.currentTimeMillis()): CoachTransaction? {
        synchronized(LOCK) {
            if (!coachEnabled || savingsBalance < 50) return null
            val last = lastSavingsBonusMs
            if (last > 0L && (nowMs - last) < 7L * 24L * 3600_000L) return null
            if (last == 0L) {
                lastSavingsBonusMs = nowMs
                return null
            }
            val ratePct = if (isSavingsLockedNow(nowMs)) 10 else 5
            val bonus = (savingsBalance * ratePct / 100).coerceIn(5, monthlySalary / 4)
            savingsBalance += bonus
            lastSavingsBonusMs = nowMs
            val tx = CoachTransaction(
                id = "tx-${CryptoProtocol.randomHex(6)}",
                timestamp = nowMs,
                kind = "bonus",
                amount = bonus,
                balanceAfter = balance,
                title = "Prime d’épargne (+$ratePct %)",
                detail = "Intérêts ajoutés directement dans le coffre ($savingsBalance $currencyLabel)."
            )
            db.insertTransaction(tx)
            return tx
        }
    }

    /* ==================== ACTIVE PASS LOOKUP (USED BY APPLOCKMONITOR AT 0ms) ==================== */

    fun hasActivePassFor(pkg: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!coachEnabled || pkg.isEmpty()) return false
        val passes = db.queryActivePasses(nowMs)
        if (passes.isEmpty()) return false
        val cat = ScreenTimeHelper.getAppCategoryForPackage(appContext, pkg)
        return passes.any { p ->
            p.targetPkg == "__global__" ||
                p.targetPkg == pkg ||
                (cat != null && p.targetPkg == "cat:$cat")
        }
    }

    fun grantTimedPass(targetPkg: String, targetName: String, durationMin: Int, nowMs: Long = System.currentTimeMillis()): CoachPass {
        val dur = durationMin.coerceIn(5, 180)
        db.deletePassesForTarget(targetPkg)
        val pass = CoachPass(
            id = "pass-${CryptoProtocol.randomHex(5)}",
            targetPkg = targetPkg,
            targetName = targetName.ifBlank { targetPkg },
            grantedAt = nowMs,
            expiresAt = nowMs + dur * 60_000L,
            warned5m = dur <= 5
        )
        db.upsertPass(pass)
        return pass
    }

    /* ==================== ENCRYPTED API KEYS & QUOTA ACCOUNTING ==================== */

    var geminiApiKey: String
        get() {
            val saved = KeystoreVault.decrypt(prefs.getString(K_GEMINI_KEY, null))?.trim().orEmpty()
            return saved.ifEmpty { com.sentinelcam.app.BuildConfig.DEFAULT_GEMINI_API_KEY.trim() }
        }
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(K_GEMINI_KEY).commit()
            else prefs.edit().putString(K_GEMINI_KEY, KeystoreVault.encrypt(clean)).commit()
        }

    fun hasFixedDefaultGeminiKey(): Boolean =
        com.sentinelcam.app.BuildConfig.DEFAULT_GEMINI_API_KEY.trim().isNotEmpty()

    /* ==================== V53 GIRLFRIEND MODE (MIMICO) PREFERENCES & MIGRATION ==================== */

    /** "caline" | "taquine" | "romantique" | "complice" */
    var gfPersonality: String
        get() = prefs.getString(K_GF_PERSONALITY, "taquine")?.trim().orEmpty().ifEmpty { "taquine" }
        set(value) {
            val v = value.trim().lowercase(Locale.US)
            prefs.edit().putString(K_GF_PERSONALITY, if (v in setOf("caline", "taquine", "romantique", "complice")) v else "taquine").commit()
        }

    var gfProactiveMessagesEnabled: Boolean
        get() = prefs.getBoolean(K_GF_PROACTIVE_MSG, true)
        set(value) { prefs.edit().putBoolean(K_GF_PROACTIVE_MSG, value).commit() }

    var gfProactiveMediaEnabled: Boolean
        get() = prefs.getBoolean(K_GF_PROACTIVE_MEDIA, true)
        set(value) { prefs.edit().putBoolean(K_GF_PROACTIVE_MEDIA, value).commit() }

    var gfSpontaneousOverlayEnabled: Boolean
        get() = prefs.getBoolean(K_GF_SPONT_OVERLAY, false)
        set(value) { prefs.edit().putBoolean(K_GF_SPONT_OVERLAY, value).commit() }

    var lastSharedMediaPath: String
        get() = prefs.getString(K_GF_LAST_MEDIA_PATH, "") ?: ""
        set(value) { prefs.edit().putString(K_GF_LAST_MEDIA_PATH, value.take(500)).commit() }

    var lastSharedMediaType: String
        get() = prefs.getString(K_GF_LAST_MEDIA_TYPE, "") ?: ""
        set(value) { prefs.edit().putString(K_GF_LAST_MEDIA_TYPE, value.take(24)).commit() }

    var v53GirlfriendMigrated: Boolean
        get() = prefs.getBoolean(K_V53_GF_MIGRATED, false)
        set(value) { prefs.edit().putBoolean(K_V53_GF_MIGRATED, value).commit() }

    // V54 Mimi IA Focus Session & Periodic Auto-Diapo
    var gfFocusUntilMs: Long
        get() = prefs.getLong(K_GF_FOCUS_UNTIL, 0L)
        set(value) { prefs.edit().putLong(K_GF_FOCUS_UNTIL, value.coerceAtLeast(0L)).commit() }

    var gfFocusAppsCsv: String
        get() = prefs.getString(K_GF_FOCUS_APPS, "__any_social__") ?: "__any_social__"
        set(value) { prefs.edit().putString(K_GF_FOCUS_APPS, value.take(600)).commit() }

    var gfFocusSlideshowId: String
        get() = prefs.getString(K_GF_FOCUS_SLIDESHOW, "") ?: ""
        set(value) { prefs.edit().putString(K_GF_FOCUS_SLIDESHOW, value.take(80)).commit() }

    var gfAutoDiapoEnabled: Boolean
        get() = prefs.getBoolean(K_GF_AUTO_DIAPO_ON, false)
        set(value) { prefs.edit().putBoolean(K_GF_AUTO_DIAPO_ON, value).commit() }

    var gfAutoDiapoIntervalMin: Int
        get() = prefs.getInt(K_GF_AUTO_DIAPO_MIN, 30).coerceIn(5, 240)
        set(value) { prefs.edit().putInt(K_GF_AUTO_DIAPO_MIN, value.coerceIn(5, 240)).commit() }

    var gfAutoDiapoSlideshowId: String
        get() = prefs.getString(K_GF_AUTO_DIAPO_ID, "") ?: ""
        set(value) { prefs.edit().putString(K_GF_AUTO_DIAPO_ID, value.take(80)).commit() }

    var gfAutoDiapoDurationSec: Int
        get() = prefs.getInt(K_GF_AUTO_DIAPO_DUR, 45).let { if (it <= 0) 0 else it.coerceIn(10, 604_800) }
        set(value) {
            val clean = if (value <= 0) 0 else value.coerceIn(10, 604_800)
            prefs.edit().putInt(K_GF_AUTO_DIAPO_DUR, clean).commit()
        }

    var gfLastAutoDiapoAtMs: Long
        get() = prefs.getLong(K_GF_AUTO_DIAPO_LAST, 0L)
        set(value) { prefs.edit().putLong(K_GF_AUTO_DIAPO_LAST, value.coerceAtLeast(0L)).commit() }

    /** Cleanly strips all legacy parental / MDM / app-blocking restrictions while keeping profile, folder & memories! */
    fun migrateToGirlfriendV53(context: Context, portalPrefs: com.sentinelcam.app.storage.PortalPreferences) {
        if (v53GirlfriendMigrated) return
        v53GirlfriendMigrated = true

        portalPrefs.parentManaged = false
        portalPrefs.adminProtectionEnabled = false
        portalPrefs.clearAllAppLocks()
        portalPrefs.setBlockedAppCategories(emptySet())
        portalPrefs.curfewEnabled = false
        portalPrefs.reelsSwipeLimit = 0
        portalPrefs.reelsCooldownUntilMs = 0L
        portalPrefs.screenPausedUntilMs = 0L
        portalPrefs.readOnlyUntilMs = 0L
        portalPrefs.schoolModeUntilMs = 0L
        portalPrefs.parentQuarantineNewApps = false
        portalPrefs.incognitoBlockEnabled = false
        portalPrefs.quickSettingsGuardEnabled = false

        councilEnabled = false
        screenTintMode = "off"
        screenTintAutoEnabled = false
        volumeCapEnabled = false
        sedentaryGuardEnabled = false
        sedentaryLockActive = false
        scrollQuotaEnabled = false
        clearAllScrollCooldowns()
        dripFeedEnabled = false
        frictionGateEnabled = false
        pickupGuardEnabled = false
        pickupCooldownUntilMs = 0L
        liveTakeoverEnabled = false
        nightMotionGuardEnabled = false
        heatmapAutoShieldEnabled = false
        weeklyRentEnabled = false
        austerityModeActive = false
        procrastinationTaxEnabled = false
        morningRoutineEnabled = false
        notifShieldEnabled = false
        pausedByEmergencyPin = false
        spendingFreezeUntilMs = 0L

        try { com.sentinelcam.app.vpn.SentinelDnsVpnService.stopService(context) } catch (_: Throwable) {}
        try { CoachScreenTintOverlay.hide() } catch (_: Throwable) {}
        try { CoachAppBlockOverlay.dismissNow() } catch (_: Throwable) {}
        try { com.sentinelcam.app.control.ReadOnlyScreenOverlay.hide() } catch (_: Throwable) {}
    }

    var groqApiKey: String
        get() = KeystoreVault.decrypt(prefs.getString(K_GROQ_KEY, null))?.trim().orEmpty()
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) prefs.edit().remove(K_GROQ_KEY).commit()
            else prefs.edit().putString(K_GROQ_KEY, KeystoreVault.encrypt(clean)).commit()
        }

    /** "auto" | "gemini" | "groq" | "offline" */
    var preferredProvider: String
        get() = prefs.getString(K_PROVIDER, "auto") ?: "auto"
        set(value) { prefs.edit().putString(K_PROVIDER, value).commit() }

    var lastEngineUsed: String
        get() = prefs.getString(K_LAST_ENGINE, "offline") ?: "offline"
        set(value) { prefs.edit().putString(K_LAST_ENGINE, value).commit() }

    var geminiCooldownUntilMs: Long
        get() = prefs.getLong(K_GEMINI_COOL, 0L)
        set(value) { prefs.edit().putLong(K_GEMINI_COOL, value).commit() }

    var geminiLiteCooldownUntilMs: Long
        get() = prefs.getLong(K_GEMINI_LITE_COOL, 0L)
        set(value) { prefs.edit().putLong(K_GEMINI_LITE_COOL, value).commit() }

    var groqCooldownUntilMs: Long
        get() = prefs.getLong(K_GROQ_COOL, 0L)
        set(value) { prefs.edit().putLong(K_GROQ_COOL, value).commit() }

    fun getApiCallsToday(): Int {
        val today = todayDateKey()
        if (prefs.getString(K_API_CALLS_DAY, "") != today) return 0
        return prefs.getInt(K_API_CALLS_TODAY, 0).coerceAtLeast(0)
    }

    fun incrementApiCallsToday(): Int {
        val today = todayDateKey()
        val prev = if (prefs.getString(K_API_CALLS_DAY, "") == today) prefs.getInt(K_API_CALLS_TODAY, 0) else 0
        val next = prev + 1
        prefs.edit().putString(K_API_CALLS_DAY, today).putInt(K_API_CALLS_TODAY, next).commit()
        return next
    }

    /* ==================== PROACTIVE TIMERS & OFFLINE MULTI-TURN CONTEXT ==================== */

    var lastProactiveMsgAtMs: Long
        get() = prefs.getLong(K_LAST_PROACTIVE_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PROACTIVE_MS, value).commit() }

    var lastProactiveApiAtMs: Long
        get() = prefs.getLong(K_LAST_PROACTIVE_API_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PROACTIVE_API_MS, value).commit() }

    var lastMorningBriefDay: String
        get() = prefs.getString(K_LAST_MORNING_DAY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_MORNING_DAY, value).commit() }

    var lastEveningBriefDay: String
        get() = prefs.getString(K_LAST_EVENING_DAY, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_EVENING_DAY, value).commit() }

    var lastRandomMoodSwingAtMs: Long
        get() = prefs.getLong(K_LAST_SWING_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_SWING_MS, value).commit() }

    var lastDiscussedPkg: String
        get() = prefs.getString(K_LAST_PKG, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_PKG, value).commit() }

    var lastDiscussedAppName: String
        get() = prefs.getString(K_LAST_APP_NAME, "") ?: ""
        set(value) { prefs.edit().putString(K_LAST_APP_NAME, value).commit() }

    var consecutivePushbacks: Int
        get() = prefs.getInt(K_PUSHBACKS, 0).coerceAtLeast(0)
        set(value) { prefs.edit().putInt(K_PUSHBACKS, value.coerceAtLeast(0)).commit() }

    var pendingNegotiatePkg: String
        get() = prefs.getString(K_PENDING_NEG_PKG, "") ?: ""
        set(value) { prefs.edit().putString(K_PENDING_NEG_PKG, value).commit() }

    var pendingNegotiateAppName: String
        get() = prefs.getString(K_PENDING_NEG_APP, "") ?: ""
        set(value) { prefs.edit().putString(K_PENDING_NEG_APP, value).commit() }

    fun getRecentTemplateIds(): List<String> {
        val raw = prefs.getString(K_RECENT_TPL, "") ?: ""
        return raw.split(",").filter { it.isNotEmpty() }
    }

    fun recordTemplateId(id: String) {
        val list = getRecentTemplateIds().filter { it != id }.toMutableList()
        list.add(0, id)
        prefs.edit().putString(K_RECENT_TPL, list.take(18).joinToString(",")).commit()
    }

    /* ==================== LOCAL PHOTO BANK OVERLAY (10s - 180s) ==================== */

    var photoBankFolderPath: String
        get() = prefs.getString(K_PHOTO_BANK_PATH, "")?.trim().orEmpty()
        set(value) { prefs.edit().putString(K_PHOTO_BANK_PATH, value.trim().take(400)).commit() }

    var photoBankAutoEnabled: Boolean
        get() = prefs.getBoolean(K_PHOTO_BANK_AUTO, true)
        set(value) { prefs.edit().putBoolean(K_PHOTO_BANK_AUTO, value).commit() }

    var photoBankMinSec: Int
        get() = prefs.getInt(K_PHOTO_BANK_MIN_SEC, 15).coerceIn(10, 180)
        set(value) { prefs.edit().putInt(K_PHOTO_BANK_MIN_SEC, value.coerceIn(10, 180)).commit() }

    var photoBankMaxSec: Int
        get() = prefs.getInt(K_PHOTO_BANK_MAX_SEC, 90).coerceIn(photoBankMinSec, 180)
        set(value) { prefs.edit().putInt(K_PHOTO_BANK_MAX_SEC, value.coerceIn(10, 180)).commit() }

    var lastPhotoOrderAtMs: Long
        get() = prefs.getLong(K_LAST_PHOTO_ORDER_MS, 0L)
        set(value) { prefs.edit().putLong(K_LAST_PHOTO_ORDER_MS, value).commit() }

    fun getRecentPhotoBankPaths(): List<String> {
        val raw = prefs.getString(K_RECENT_PHOTO_PATHS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) out.add(s)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun recordPhotoBankPath(path: String) {
        val list = getRecentPhotoBankPaths().filter { it != path }.toMutableList()
        list.add(0, path)
        val arr = JSONArray()
        for (p in list.take(16)) arr.put(p)
        prefs.edit().putString(K_RECENT_PHOTO_PATHS, arr.toString()).commit()
    }

    /** Mood-weighted duration inside [photoBankMinSec .. photoBankMaxSec] (always 10s..180s). */
    fun pickRandomOrderDurationSec(): Int {
        val lo = photoBankMinSec.coerceIn(10, 180)
        val hi = photoBankMaxSec.coerceIn(lo, 180)
        if (lo == hi) return lo
        val span = hi - lo
        val range = when (getMoodState()) {
            MOOD_INFLEXIBLE -> (lo + (span * 0.55).toInt())..hi
            MOOD_SEVERITE -> (lo + (span * 0.30).toInt())..hi
            MOOD_VIGILANTE -> lo..(lo + (span * 0.70).toInt()).coerceAtLeast(lo)
            else -> lo..(lo + (span * 0.45).toInt()).coerceAtLeast(lo)
        }
        return kotlin.random.Random.nextInt(range.first, range.last + 1).coerceIn(10, 180)
    }

    /* ==================== INITIALIZE & RESET CONTRACT ==================== */

    fun activateContract(
        coachName: String,
        userName: String,
        baseStrictness: Int,
        moodVolatility: Int,
        monthlySalary: Int,
        currencyLabel: String,
        commitmentDays: Int,
        managedPackages: Collection<String>,
        geminiKey: String?,
        groqKey: String?
    ) {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        this.coachName = coachName
        this.userName = userName
        this.baseStrictness = baseStrictness
        this.moodVolatility = moodVolatility
        this.monthlySalary = monthlySalary
        this.currencyLabel = currencyLabel.ifBlank { "cr" }
        this.commitmentDays = commitmentDays
        this.commitmentStartMs = now
        this.commitmentEndMs = now + commitmentDays.coerceIn(1, 90) * 24L * 3600_000L
        this.balance = monthlySalary
        this.savingsBalance = 0
        this.pendingAdvanceDebt = 0
        this.lastPaydayMs = now
        this.nextPaydayMs = now + PAYDAY_INTERVAL_MS
        this.paydayElapsedAnchorMs = elapsed
        this.lastSavingsBonusMs = now
        this.spendingFreezeUntilMs = 0L
        this.priceBoostMultiplier = 1.0
        this.priceBoostUntilMs = 0L
        this.streakDays = 1
        this.lastStreakDayKey = todayDateKey()
        this.moodScore = defaultMoodForStrictness(baseStrictness)
        this.moodReason = "Début de ta période de ${commitmentDays} jours"
        this.moodUpdatedAtMs = now
        this.trustScore = 58
        this.proactivityLevel = 3
        this.dailyPickupLimit = 55
        this.continuousSessionLimitMin = 20
        this.clearPendingCheckin()
        this.activeWagerChallengeId = ""
        this.activeWagerStake = 0
        this.consecutivePushbacks = 0
        setManagedDistractionPackages(managedPackages)
        if (!geminiKey.isNullOrBlank()) this.geminiApiKey = geminiKey
        if (!groqKey.isNullOrBlank()) this.groqApiKey = groqKey
        this.coachEnabled = true

        db.clearAll()
        db.insertTransaction(
            CoachTransaction(
                id = "tx-init-${CryptoProtocol.randomHex(5)}",
                timestamp = now,
                kind = "salary",
                amount = monthlySalary,
                balanceAfter = monthlySalary,
                title = "Premier salaire mensuel fixe",
                detail = "Budget initial alloué pour le mois ($monthlySalary ${this.currencyLabel})."
            )
        )
        db.insertMemory("Salaire mensuel fixé à $monthlySalary ${this.currencyLabel} pour une période de $commitmentDays jours.", weight = 4)
        if (managedPackages.isNotEmpty()) {
            db.insertMemory("A placé ${managedPackages.size} applications sous contrôle dès le départ.", weight = 3)
        }
    }

    fun deactivateAndResetAll() {
        coachEnabled = false
        pausedByEmergencyPin = false
        emergencyPauseCount = 0
        austerityModeActive = false
        screenTintMode = "off"
        sedentaryGuardEnabled = false
        sedentaryLockActive = false
        scrollQuotaEnabled = false
        clearAllScrollCooldowns()
        dripFeedEnabled = false
        dripWindowStartMs = 0L
        dripUsedSecInWindow = 0
        volumeCapEnabled = false
        frictionGateEnabled = false
        pickupGuardEnabled = false
        pickupCooldownUntilMs = 0L
        commitmentStartMs = 0L
        commitmentEndMs = 0L
        spendingFreezeUntilMs = 0L
        priceBoostUntilMs = 0L
        consecutivePushbacks = 0
        pendingNegotiatePkg = ""
        pendingNegotiateAppName = ""
        db.clearAll()
    }

    fun todayDateKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    companion object {
        private val LOCK = Any()
        private const val PREFS_NAME = "coach_autonomous_prefs_v37"
        private const val PAYDAY_INTERVAL_MS = 30L * 24L * 3600_000L

        const val MOOD_SATISFAITE = "SATISFAITE"
        const val MOOD_VIGILANTE = "VIGILANTE"
        const val MOOD_SEVERITE = "SEVERITE"
        const val MOOD_INFLEXIBLE = "INFLEXIBLE"

        private const val K_ENABLED = "coach_enabled"
        private const val K_COACH_NAME = "coach_name"
        private const val K_USER_NAME = "user_name"
        private const val K_BASE_STRICTNESS = "base_strictness"
        private const val K_MOOD_VOLATILITY = "mood_volatility"
        private const val K_COMMIT_DAYS = "commit_days"
        private const val K_COMMIT_START = "commit_start"
        private const val K_COMMIT_END = "commit_end"
        private const val K_MANAGED_PKGS = "managed_pkgs"
        private const val K_AVATAR_VERSION = "avatar_ver"

        private const val K_MOOD_SCORE = "mood_score"
        private const val K_MOOD_REASON = "mood_reason"
        private const val K_MOOD_UPDATED_AT = "mood_updated_at"
        private const val K_PRICE_BOOST_MULT = "price_boost_mult"
        private const val K_PRICE_BOOST_UNTIL = "price_boost_until"

        private const val K_MONTHLY_SALARY = "monthly_salary"
        private const val K_CURRENCY_LABEL = "currency_label"
        private const val K_BALANCE = "balance"
        private const val K_SAVINGS_BALANCE = "savings_balance"
        private const val K_ADVANCE_DEBT = "advance_debt"
        private const val K_LAST_PAYDAY_MS = "last_payday_ms"
        private const val K_NEXT_PAYDAY_MS = "next_payday_ms"
        private const val K_PAYDAY_ELAPSED = "payday_elapsed"
        private const val K_LAST_SAVINGS_BONUS = "last_savings_bonus"
        private const val K_SPENDING_FREEZE_UNTIL = "spending_freeze_until"
        private const val K_STREAK_DAYS = "streak_days"
        private const val K_LAST_STREAK_DAY = "last_streak_day"
        private const val K_CHAL_EARN_DAY = "chal_earn_day"
        private const val K_CHAL_EARN_TODAY = "chal_earn_today"
        private const val K_PURCHASES_DAY = "purchases_day"
        private const val K_PURCHASES_TODAY = "purchases_today"
        private const val K_BLOCKED_ATTEMPTS_DAY = "blocked_att_day"
        private const val K_BLOCKED_ATTEMPTS_TODAY = "blocked_att_today"

        private const val K_GEMINI_KEY = "gemini_api_key_enc"
        private const val K_GROQ_KEY = "groq_api_key_enc"
        private const val K_PROVIDER = "preferred_provider"
        private const val K_LAST_ENGINE = "last_engine_used"
        private const val K_GEMINI_COOL = "gemini_cool_until"
        private const val K_GEMINI_LITE_COOL = "gemini_lite_cool_until"
        private const val K_GROQ_COOL = "groq_cool_until"
        private const val K_API_CALLS_DAY = "api_calls_day"
        private const val K_API_CALLS_TODAY = "api_calls_today"

        private const val K_LAST_PROACTIVE_MS = "last_proactive_ms"
        private const val K_LAST_PROACTIVE_API_MS = "last_proactive_api_ms"
        private const val K_LAST_MORNING_DAY = "last_morning_day"
        private const val K_LAST_EVENING_DAY = "last_evening_day"
        private const val K_LAST_SWING_MS = "last_swing_ms"
        private const val K_LAST_PKG = "last_discussed_pkg"
        private const val K_LAST_APP_NAME = "last_discussed_app"
        private const val K_PUSHBACKS = "consecutive_pushbacks"
        private const val K_PENDING_NEG_PKG = "pending_neg_pkg"
        private const val K_PENDING_NEG_APP = "pending_neg_app"
        private const val K_RECENT_TPL = "recent_tpl_ids"
        private const val K_PHOTO_BANK_PATH = "photo_bank_folder_path"
        private const val K_PHOTO_BANK_AUTO = "photo_bank_auto_enabled"
        private const val K_PHOTO_BANK_MIN_SEC = "photo_bank_min_sec"
        private const val K_PHOTO_BANK_MAX_SEC = "photo_bank_max_sec"
        private const val K_LAST_PHOTO_ORDER_MS = "last_photo_order_ms"
        private const val K_RECENT_PHOTO_PATHS = "recent_photo_bank_paths"
        private const val K_TRUST_SCORE = "trust_score"
        private const val K_PROACTIVITY = "proactivity_level"
        private const val K_PICKUPS_DAY = "pickups_day"
        private const val K_PICKUPS_TODAY = "pickups_today"
        private const val K_PICKUP_LIMIT = "daily_pickup_limit"
        private const val K_SESSION_LIMIT_MIN = "continuous_session_limit_min"
        private const val K_MANIP_DAY = "manip_day"
        private const val K_MANIP_TODAY = "manip_today"
        private const val K_CHECKIN_Q = "pending_checkin_q"
        private const val K_CHECKIN_DEADLINE = "pending_checkin_deadline"
        private const val K_WAGER_ID = "active_wager_id"
        private const val K_WAGER_STAKE = "active_wager_stake"
        private const val K_LAST_AVG_ALERT = "last_avg_alert_ms"
        private const val K_LAST_SESSION_ALERT = "last_session_alert_ms"
        private const val K_LAST_PICKUP_ALERT = "last_pickup_alert_ms"
        private const val K_LAST_CHECKIN_SENT = "last_checkin_sent_ms"
        private const val K_LAST_REWARD_SENT = "last_reward_sent_ms"
        private const val K_XP = "discipline_xp"
        private const val K_WAGERS_WON = "wagers_won"
        private const val K_WAGERS_LOST = "wagers_lost"
        private const val K_ESC_DAY = "esc_day"
        private const val K_ESC_LVL = "esc_lvl"
        private const val K_SAVINGS_LOCK_UNTIL = "savings_lock_until"
        private const val K_LOYALTY_DISC_PCT = "loyalty_disc_pct"
        private const val K_LOYALTY_DISC_UNTIL = "loyalty_disc_until"
        private const val K_GRAD_ANNOUNCED = "grad_announced_end"
        private const val K_VOICE_STYLE = "voice_style"
        private const val K_CUSTOM_BIO = "custom_bio"
        private const val K_GRUDGE_UNTIL = "grudge_until_ms"
        private const val K_SOFTSPOT_UNTIL = "softspot_until_ms"
        private const val K_LAST_TONE = "last_interaction_tone"
        private const val K_LAST_USER_MSG_MS = "last_user_msg_ms"
        private const val K_LAST_COACH_MSG_MS = "last_coach_msg_ms"
        private const val K_UNLOCK_IN_ROW = "unlock_requests_in_row"
        private const val K_JUST_PKG = "await_just_pkg"
        private const val K_JUST_APP = "await_just_app"
        private const val K_JUST_MIN = "await_just_min"
        private const val K_JUST_AT = "await_just_at"
        private const val K_PB_VIDEOS = "pb_videos_enabled"
        private const val K_PB_VIDEO_AUDIO = "pb_video_audio"
        private const val K_MEDIA_DROP_FREQ = "media_drop_freq"
        private const val K_FLOAT_ENABLED = "float_presence_enabled"
        private const val K_FLOAT_FREQ = "float_presence_freq"
        private const val K_LAST_FLOAT_MS = "last_float_presence_ms"
        private const val K_BLK_YT_SHORTS = "blk_yt_shorts"
        private const val K_BLK_IG_REELS = "blk_ig_reels"
        private const val K_BLK_SNAP_SPOT = "blk_snap_spot"
        private const val K_COACH_KEYWORDS = "coach_blocked_keywords"
        private const val K_NOTIF_SHIELD = "notif_shield_enabled"
        private const val K_WALL_MODE = "wallpaper_auto_mode"
        private const val K_WALL_TARGET = "wallpaper_target"
        private const val K_LAST_WALL_DAY = "last_wallpaper_day"
        private const val K_CHAT_THEME = "chat_theme"
        private const val K_STEP_GOAL = "daily_step_goal"
        private const val K_STEPS_DAY = "steps_day"
        private const val K_STEPS_BASE = "steps_base"
        private const val K_STEPS_TODAY = "steps_today"
        private const val K_MORNING_GATE = "morning_routine_gate"
        private const val K_MORNING_GATE_DONE_DAY = "morning_routine_done_day"
        private const val K_PROCRAST_TAX = "procrast_tax_enabled"
        private const val K_LAST_TAX_MS = "last_procrast_tax_ms"
        private const val K_LAST_WEEKLY_KEY = "last_weekly_report_key"
        private const val K_SURG_DAY = "surg_kills_day"
        private const val K_SURG_COUNT = "surg_kills_count"
        private const val K_COUNCIL_ENABLED = "council_enabled"
        private const val K_PAUSED_BY_PIN = "paused_by_emergency_pin"
        private const val K_LAST_PIN_PAUSE_MS = "last_pin_pause_ms"
        private const val K_PIN_PAUSE_COUNT = "pin_pause_count"
        private const val K_SCREEN_TINT_MODE = "screen_tint_mode"
        private const val K_SCREEN_TINT_AUTO = "screen_tint_auto"
        private const val K_NIGHT_MOTION = "night_motion_guard"
        private const val K_LAST_NIGHT_MOTION_MS = "last_night_motion_ms"
        private const val K_HEATMAP_SHIELD = "heatmap_auto_shield"
        private const val K_LAST_HEATMAP_DAY = "last_heatmap_shield_day"
        private const val K_WEEKLY_RENT_ON = "weekly_rent_enabled"
        private const val K_WEEKLY_RENT_AMT = "weekly_rent_amount"
        private const val K_LAST_RENT_WEEK = "last_rent_week_key"
        private const val K_AUSTERITY_ACTIVE = "austerity_mode_active"
        private const val K_SIM_CALLS_ON = "simulated_calls_enabled"
        private const val K_LAST_SIM_CALL_MS = "last_sim_call_ms"
        private const val K_MEDIA_QUAR_AUTO = "media_quarantine_auto"
        private const val K_SED_ENABLED = "v43_sedentary_enabled"
        private const val K_SED_SCREEN_MIN = "v43_sedentary_screen_min"
        private const val K_SED_REQ_STEPS = "v43_sedentary_req_steps"
        private const val K_SED_LOCK_ACTIVE = "v43_sedentary_lock_active"
        private const val K_SED_BASE_STEPS = "v43_sedentary_base_steps"
        private const val K_SED_ANCHOR_DAY = "v43_sedentary_anchor_day"
        private const val K_SED_ANCHOR_MIN = "v43_sedentary_anchor_min"
        private const val K_SED_ANCHOR_STEPS = "v43_sedentary_anchor_steps"
        private const val K_SCROLL_QUOTA_ON = "v43_scroll_quota_on"
        private const val K_SCROLL_QUOTA_LIM = "v43_scroll_quota_lim"
        private const val K_SCROLL_QUOTA_COOL = "v43_scroll_quota_cool"
        private const val K_SCROLL_SWIPES_DAY = "v43_scroll_swipes_day"
        private const val K_SCROLL_SWIPES_TODAY = "v43_scroll_swipes_today"
        private const val K_SCROLL_COOL_MAP = "v43_scroll_cool_map"
        private const val K_DRIP_ENABLED = "v43_drip_enabled"
        private const val K_DRIP_SLICE_MIN = "v43_drip_slice_min"
        private const val K_DRIP_INTERVAL_MIN = "v43_drip_interval_min"
        private const val K_DRIP_WIN_START = "v43_drip_win_start"
        private const val K_DRIP_USED_SEC = "v43_drip_used_sec"
        private const val K_VOL_CAP_ON = "v43_vol_cap_on"
        private const val K_VOL_CAP_PCT = "v43_vol_cap_pct"
        private const val K_VOL_CAP_DISTR_ONLY = "v43_vol_cap_distr_only"
        private const val K_AUTO_KILL_MEDIA = "v43_auto_kill_media"
        private const val K_FRICTION_ON = "v43_friction_on"
        private const val K_FRICTION_SEC = "v43_friction_sec"
        private const val K_FRICTION_REASON = "v43_friction_reason"
        private const val K_FRICTION_RES_DAY = "v43_friction_res_day"
        private const val K_FRICTION_RES_CNT = "v43_friction_res_cnt"
        private const val K_PICKUP_GUARD_ON = "v43_pickup_guard_on"
        private const val K_MAX_PICKUPS_HR = "v43_max_pickups_hr"
        private const val K_PICKUP_COOL_MIN = "v43_pickup_cool_min"
        private const val K_PICKUP_COOL_UNTIL = "v43_pickup_cool_until"
        private const val K_PICKUP_HR_TS = "v43_pickup_hr_ts"
        private const val K_TAKEOVER_ENABLED = "v44_takeover_enabled"
        private const val K_TAKEOVER_PROACTIVE = "v44_takeover_proactive"
        private const val K_TAKEOVER_FREQ = "v44_takeover_freq"
        private const val K_TAKEOVER_VISION = "v44_takeover_vision"
        private const val K_TAKEOVER_TYPING = "v44_takeover_typing"
        private const val K_TAKEOVER_VOICE = "v44_takeover_voice"
        private const val K_LAST_TAKEOVER_MS = "v44_last_takeover_ms"
        private const val K_LAST_TAKEOVER_SUM = "v44_last_takeover_sum"
        private const val K_TAKEOVER_DAY = "v44_takeover_day"
        private const val K_TAKEOVER_CNT = "v44_takeover_cnt"
        private const val K_V45_SUITE_ARMED = "v45_full_suite_armed"
        private const val K_DILEMMA_KIND = "v45_dilemma_kind"
        private const val K_DILEMMA_PKG = "v45_dilemma_pkg"
        private const val K_DILEMMA_APP = "v45_dilemma_app"
        private const val K_DILEMMA_FINE = "v45_dilemma_fine"
        private const val K_DILEMMA_AT = "v45_dilemma_at"
        private const val K_LAST_PROACTIVE_SANC = "v45_last_proactive_sanc"
        private const val K_V46_LAST_FREEZE_MS = "v46_last_proactive_freeze_ms"
        private const val K_V46_LAST_BATTLE_MS = "v46_last_attention_battle_ms"
        private const val K_V46_WARM_MIGRATED = "v46_warm_personas_migrated"
        private const val K_V47_LLM_STATUS = "v47_last_llm_status"
        private const val K_V47_ACTION_LOG = "v47_last_action_log"
        private const val K_V48_LAST_HOP_MS = "v48_last_app_hop_ms"
        private const val K_V48_BOOST_MIGRATED = "v48_proactivity_boost_migrated"
        private const val K_V49_EXTREME_MIGRATED = "v49_extreme_suite_migrated"
        private const val K_V50_HUNT_MIGRATED = "v50_dynamic_hunt_migrated"
        private const val K_V50_COUNCIL_MIGRATED = "v50_manipulative_council_migrated"
        private const val K_V50_LAST_DIR_MOVE = "v50_last_director_move"
        private const val K_V50_LAST_DIR_AT = "v50_last_director_at_ms"
        private const val K_V50_LAST_DIR_LLM_AT = "v50_last_director_llm_at_ms"
        private const val K_V50_LAST_WEAPONS = "v50_last_director_weapons"
        private const val K_V52_HUMANIZED = "v52_humanized_migrated"
        private const val K_V52_JOKER_DAY = "v52_joker_day"
        private const val K_V52_JOKER_USED = "v52_joker_used"
        private const val K_V52_JOKER_BONUS_DAY = "v52_joker_bonus_day"
        private const val K_V52_JOKER_BONUS_CNT = "v52_joker_bonus_cnt"
        private const val K_V52_HARD_TS = "v52_hard_action_ts"
        private const val K_V52_HARD_DAY = "v52_hard_day"
        private const val K_V52_HARD_DAY_CNT = "v52_hard_day_cnt"
        private const val K_V52_LAST_HARD_AT = "v52_last_hard_at"
        private const val K_GF_PERSONALITY = "v53_gf_personality"
        private const val K_GF_PROACTIVE_MSG = "v53_gf_proactive_msg"
        private const val K_GF_PROACTIVE_MEDIA = "v53_gf_proactive_media"
        private const val K_GF_SPONT_OVERLAY = "v53_gf_spont_overlay"
        private const val K_GF_LAST_MEDIA_PATH = "v53_gf_last_media_path"
        private const val K_GF_LAST_MEDIA_TYPE = "v53_gf_last_media_type"
        private const val K_V53_GF_MIGRATED = "v53_gf_migrated"
        private const val K_GF_FOCUS_UNTIL = "v54_gf_focus_until"
        private const val K_GF_FOCUS_APPS = "v54_gf_focus_apps"
        private const val K_GF_FOCUS_SLIDESHOW = "v54_gf_focus_slideshow"
        private const val K_GF_AUTO_DIAPO_ON = "v54_gf_auto_diapo_on"
        private const val K_GF_AUTO_DIAPO_MIN = "v54_gf_auto_diapo_min"
        private const val K_GF_AUTO_DIAPO_ID = "v54_gf_auto_diapo_id"
        private const val K_GF_AUTO_DIAPO_DUR = "v54_gf_auto_diapo_dur"
        private const val K_GF_AUTO_DIAPO_LAST = "v54_gf_auto_diapo_last"

        val RANK_NAMES = listOf(
            "Recrue", "Novice", "Appliqué", "Discipliné", "Carré",
            "Fiable", "Solide", "Exemplaire", "Maître de soi", "Intouchable"
        )
        val RANK_THRESHOLDS = listOf(0, 35, 95, 190, 340, 550, 850, 1250, 1800, 2500)

        fun defaultMoodForStrictness(strictness: Int): Int = when (strictness) {
            1 -> 18
            2 -> 34
            3 -> 54
            else -> 72
        }
    }
}
