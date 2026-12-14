package com.sentinelcam.app.storage

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.sentinelcam.app.control.ParentAlertPushHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.crypto.KeystoreVault
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class AuditLogItem(
    val timestamp: Long,
    val level: String,
    val message: String
)

data class AppLockRule(
    val packageName: String,
    val appName: String,
    val blockedUntilMs: Long
)

data class AppQuotaRule(
    val packageName: String,
    val appName: String,
    val dailyLimitMinutes: Int
)

data class AppGroupQuota(
    val id: String,
    val name: String,
    val packages: List<String>,
    val dailyLimitMinutes: Int
)

data class KidsloxSchedule(
    val id: String,
    val name: String,
    val mode: String, // "locked" | "child"
    val startMin: Int,
    val endMin: Int,
    val daysMask: Int, // bit 0 = Mon .. bit 6 = Sun (127 = every day)
    val enabled: Boolean
)

data class GeofenceZone(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val inside: Boolean?,
    val lastTransitionTs: Long
)

data class TimeExtensionRequest(
    val id: String,
    val packageName: String,
    val appName: String,
    val requestedMinutes: Int,
    val createdAt: Long
)

data class SecurityEventItem(
    val id: String,
    val timestamp: Long,
    val kind: String, // "intruder" | "sim" | "geofence" | "battery" | "bypass" | "request" | "admin" | "call" | "speed"
    val title: String,
    val detail: String,
    val photoBase64: String? = null
)

data class PhoneRuleEntry(
    val number: String,
    val label: String,
    val addedAt: Long
)

data class AccessProfileRecord(
    val id: String,
    val name: String,
    val role: String, // "friend" or "guest"
    val code: String, // 6-char fixed custom code
    val enabled: Boolean,
    val createdAt: Long,
    val expiresAt: Long?,
    val allowAudio: Boolean,
    val allowSwitchCamera: Boolean,
    val allowScreenShare: Boolean,
    val allowContacts: Boolean,
    val allowLocation: Boolean,
    val allowDeviceInfo: Boolean,
    val allowIntercom: Boolean,
    val allowSmsRelay: Boolean = false,
    val allowDeviceControl: Boolean = false,
    val lastAccessAt: Long?
)

class PortalPreferences(context: Context) {
    private val safeContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        context.applicationContext.createDeviceProtectedStorageContext()
    } else {
        context.applicationContext
    }

    private val prefs: SharedPreferences =
        safeContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val storeDb: SentinelStoreDb = SentinelStoreDb.get(safeContext)

    init {
        synchronized(LOCK) {
            if (prefs.getString(KEY_PAIRING_CODE, null).isNullOrEmpty()) {
                prefs.edit()
                    .putString(KEY_PAIRING_CODE, KeystoreVault.encrypt(CryptoProtocol.generateSecurePairingCode()))
                    .putString(KEY_DEVICE_ID, "and-${CryptoProtocol.randomHex(6)}")
                    .putString(KEY_DEVICE_SALT, KeystoreVault.encrypt(CryptoProtocol.randomHex(32)))
                    .commit()
            }
            migrateLegacyEventsToSqliteIfNeeded()
        }
    }

    private fun migrateLegacyEventsToSqliteIfNeeded() {
        if (prefs.getBoolean(KEY_SQLITE_MIGRATED_V27, false)) return
        try {
            val rawEv = prefs.getString(KEY_SECURITY_EVENTS, null)
            if (!rawEv.isNullOrEmpty()) {
                val arr = JSONArray(rawEv)
                for (i in (arr.length() - 1) downTo 0) {
                    val o = arr.getJSONObject(i)
                    storeDb.insertSecurityEvent(
                        SecurityEventItem(
                            id = o.optString("id", "ev-mig-$i"),
                            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                            kind = o.optString("kind", "admin"),
                            title = o.optString("title", ""),
                            detail = o.optString("detail", ""),
                            photoBase64 = if (o.isNull("photoBase64")) null else o.optString("photoBase64", "").takeIf { it.isNotEmpty() }
                        )
                    )
                }
            }
            prefs.edit()
                .remove(KEY_SECURITY_EVENTS)
                .remove(KEY_AUDIT_LOGS)
                .putBoolean(KEY_SQLITE_MIGRATED_V27, true)
                .apply()
        } catch (_: Throwable) {
        }
    }

    /* ==================== V27 KIDSLOX MODE & HORS-MDM SUPER CONTROLS ==================== */

    /** Kidslox-style 3-Mode Free Mode & Logo+314 Timed Free Access (monotonic-clock hardened against date rollback). */
    var parentFreeModeUntilMs: Long
        get() = prefs.getLong(KEY_PARENT_FREE_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_PARENT_FREE_UNTIL, value).commit()
            if (value <= 0L) {
                prefs.edit()
                    .putLong(KEY_PARENT_FREE_ANCHOR_WALL, 0L)
                    .putLong(KEY_PARENT_FREE_ANCHOR_ELAPSED, 0L)
                    .putLong(KEY_PARENT_FREE_DURATION_MS, 0L)
                    .commit()
            }
        }

    fun setTimedFreeMode(durationMinutes: Int, nowMs: Long = System.currentTimeMillis()): Long {
        val durMs = durationMinutes.coerceIn(1, 1440).toLong() * 60_000L
        val untilMs = nowMs + durMs
        val elapsed = android.os.SystemClock.elapsedRealtime()
        prefs.edit()
            .putLong(KEY_PARENT_FREE_UNTIL, untilMs)
            .putLong(KEY_PARENT_FREE_ANCHOR_WALL, nowMs)
            .putLong(KEY_PARENT_FREE_ANCHOR_ELAPSED, elapsed)
            .putLong(KEY_PARENT_FREE_DURATION_MS, durMs)
            .commit()
        return untilMs
    }

    fun clearTimedFreeMode() {
        prefs.edit()
            .putLong(KEY_PARENT_FREE_UNTIL, 0L)
            .putLong(KEY_PARENT_FREE_ANCHOR_WALL, 0L)
            .putLong(KEY_PARENT_FREE_ANCHOR_ELAPSED, 0L)
            .putLong(KEY_PARENT_FREE_DURATION_MS, 0L)
            .commit()
    }

    fun getEffectiveFreeModeUntilMs(nowMs: Long = System.currentTimeMillis()): Long {
        val wallUntil = prefs.getLong(KEY_PARENT_FREE_UNTIL, 0L)
        if (wallUntil <= 0L) return 0L
        val anchorElapsed = prefs.getLong(KEY_PARENT_FREE_ANCHOR_ELAPSED, 0L)
        val durMs = prefs.getLong(KEY_PARENT_FREE_DURATION_MS, 0L)
        if (anchorElapsed > 0L && durMs > 0L) {
            val curElapsed = android.os.SystemClock.elapsedRealtime()
            // Same boot session (monotonic clock did not reset): enforce exact elapsed duration even if system clock was rolled back!
            if (curElapsed >= anchorElapsed) {
                val elapsedSinceStart = curElapsed - anchorElapsed
                val monotonicRem = (durMs - elapsedSinceStart).coerceAtLeast(0L)
                if (monotonicRem <= 0L) return 0L
                val monotonicUntil = nowMs + monotonicRem
                return minOf(wallUntil, monotonicUntil)
            }
        }
        return if (wallUntil > nowMs) wallUntil else 0L
    }

    /** #31 Read-Only Screen Freeze (blocks 100% touches while keeping screen visible). */
    var readOnlyUntilMs: Long
        get() = prefs.getLong(KEY_READ_ONLY_UNTIL, 0L)
        set(value) { prefs.edit().putLong(KEY_READ_ONLY_UNTIL, value).commit() }

    /** #46 Reels / Shorts / TikTok vertical swipe session quota (0 = disabled). */
    var reelsSwipeLimit: Int
        get() = prefs.getInt(KEY_REELS_SWIPE_LIMIT, 0).coerceIn(0, 200)
        set(value) { prefs.edit().putInt(KEY_REELS_SWIPE_LIMIT, value.coerceIn(0, 200)).commit() }

    var reelsCooldownMin: Int
        get() = prefs.getInt(KEY_REELS_COOLDOWN_MIN, 15).coerceIn(5, 120)
        set(value) { prefs.edit().putInt(KEY_REELS_COOLDOWN_MIN, value.coerceIn(5, 120)).commit() }

    var reelsCooldownUntilMs: Long
        get() = prefs.getLong(KEY_REELS_COOLDOWN_UNTIL, 0L)
        set(value) { prefs.edit().putLong(KEY_REELS_COOLDOWN_UNTIL, value).commit() }

    fun getReelsSwipesToday(): Int {
        synchronized(LOCK) {
            val today = todayDateKey()
            if (prefs.getString(KEY_REELS_SWIPES_DATE, "") != today) return 0
            return prefs.getInt(KEY_REELS_SWIPES_TODAY, 0).coerceAtLeast(0)
        }
    }

    fun getReelsSwipesSession(): Int {
        synchronized(LOCK) {
            val today = todayDateKey()
            if (prefs.getString(KEY_REELS_SWIPES_DATE, "") != today) return 0
            return prefs.getInt(KEY_REELS_SWIPES_SESSION, 0).coerceAtLeast(0)
        }
    }

    fun incrementReelsSwipe(): Pair<Int, Int> {
        synchronized(LOCK) {
            val today = todayDateKey()
            val sameDay = prefs.getString(KEY_REELS_SWIPES_DATE, "") == today
            val nextToday = if (sameDay) prefs.getInt(KEY_REELS_SWIPES_TODAY, 0) + 1 else 1
            val nextSession = if (sameDay) prefs.getInt(KEY_REELS_SWIPES_SESSION, 0) + 1 else 1
            prefs.edit()
                .putString(KEY_REELS_SWIPES_DATE, today)
                .putInt(KEY_REELS_SWIPES_TODAY, nextToday)
                .putInt(KEY_REELS_SWIPES_SESSION, nextSession)
                .apply()
            return Pair(nextSession, nextToday)
        }
    }

    fun resetReelsSessionSwipes() {
        synchronized(LOCK) {
            prefs.edit().putInt(KEY_REELS_SWIPES_SESSION, 0).apply()
        }
    }

    /** #11 Browser Incognito Block & Real-Time Web Keyword Guard. */
    var incognitoBlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_INCOGNITO_BLOCK, true)
        set(value) { prefs.edit().putBoolean(KEY_INCOGNITO_BLOCK, value).commit() }

    var webKeywordGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEB_KEYWORD_GUARD, true)
        set(value) { prefs.edit().putBoolean(KEY_WEB_KEYWORD_GUARD, value).commit() }

    /** #58 Surgical Settings PIN Shield (lets Wi-Fi/Sound work, blocks Admin/A11y/Reset/SentinelCam pages). */
    var surgicalSettingsPinEnabled: Boolean
        get() = prefs.getBoolean(KEY_SURGICAL_SETTINGS_PIN, true)
        set(value) { prefs.edit().putBoolean(KEY_SURGICAL_SETTINGS_PIN, value).commit() }

    /** #59 Multi-window / Split-screen / Floating popup enforcement. */
    var multiWindowGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_MULTI_WINDOW_GUARD, true)
        set(value) { prefs.edit().putBoolean(KEY_MULTI_WINDOW_GUARD, value).commit() }

    /** #60 Auto-close Quick Settings shade when locked / curfew / school / lost. */
    var quickSettingsGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_QUICK_SETTINGS_GUARD, true)
        set(value) { prefs.edit().putBoolean(KEY_QUICK_SETTINGS_GUARD, value).commit() }

    /** #68 Block App-Info long-press & uninstall dialogs targeting SentinelCam. */
    var backdoorGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKDOOR_GUARD, true)
        set(value) { prefs.edit().putBoolean(KEY_BACKDOOR_GUARD, value).commit() }

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, value).commit()
        }

    var userManuallyStopped: Boolean
        get() = prefs.getBoolean(KEY_MANUALLY_STOPPED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MANUALLY_STOPPED, value).commit()
        }

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BOOT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_START_BOOT, value).commit()
        }

    /* ==================== USER-CONTROLLED GLOBAL SHARE TOGGLES ==================== */

    var globalAllowScreenShare: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_SCREEN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_SCREEN, value).commit()
        }

    var globalAllowContacts: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_CONTACTS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_CONTACTS, value).commit()
        }

    var globalAllowLocation: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_LOCATION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_LOCATION, value).commit()
        }

    var globalAllowLocationHistory: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_LOCATION_HISTORY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_LOCATION_HISTORY, value).commit()
        }

    /** "eco" | "balanced" | "precision" */
    var gpsTrackingMode: String
        get() = prefs.getString(KEY_GPS_TRACKING_MODE, "eco") ?: "eco"
        set(value) {
            val clean = if (value in listOf("eco", "balanced", "precision")) value else "eco"
            prefs.edit().putString(KEY_GPS_TRACKING_MODE, clean).commit()
        }

    var globalAllowDeviceInfo: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_DEVICE_INFO, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_DEVICE_INFO, value).commit()
        }

    var globalAllowIntercom: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_INTERCOM, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_INTERCOM, value).commit()
        }

    /** Strictly opt-in (OFF by default): Lost-Phone Emergency SMS Relay via native SIM */
    var globalAllowSmsRelay: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_SMS_RELAY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_SMS_RELAY, value).commit()
        }

    var globalAllowDeviceControl: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_DEVICE_CONTROL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_DEVICE_CONTROL, value).commit()
        }

    var globalAllowGallery: Boolean
        get() = prefs.getBoolean(KEY_GLOBAL_GALLERY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLOBAL_GALLERY, value).commit()
        }

    /* ==================== V15 ON-DEVICE AI BLUR SHIELD & PARENT BINDING ==================== */

    var aiBlurFaces: Boolean
        get() = prefs.getBoolean(KEY_AI_BLUR_FACES, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AI_BLUR_FACES, value).commit()
        }

    var aiBlurNsfw: Boolean
        get() = prefs.getBoolean(KEY_AI_BLUR_NSFW, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AI_BLUR_NSFW, value).commit()
        }

    var aiNsfwStrict: Boolean
        get() = prefs.getBoolean(KEY_AI_NSFW_STRICT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AI_NSFW_STRICT, value).commit()
        }

    var parentManaged: Boolean
        get() = prefs.getBoolean(KEY_PARENT_MANAGED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PARENT_MANAGED, value).commit()
        }

    var unpairRequestPending: Boolean
        get() = prefs.getBoolean(KEY_UNPAIR_REQUEST_PENDING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_UNPAIR_REQUEST_PENDING, value).commit()
        }

    var unpairRequestedAt: Long
        get() = prefs.getLong(KEY_UNPAIR_REQUESTED_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_UNPAIR_REQUESTED_AT, value).commit()
        }

    var parentFamilyKey: String
        get() = KeystoreVault.decrypt(prefs.getString(KEY_PARENT_FAMILY_KEY, null)) ?: ""
        set(value) {
            val clean = CryptoProtocol.normalizeFamilyKey(value)
            if (clean.length == 12) {
                prefs.edit().putString(KEY_PARENT_FAMILY_KEY, KeystoreVault.encrypt(clean)).commit()
            } else {
                prefs.edit().remove(KEY_PARENT_FAMILY_KEY).commit()
            }
        }

    fun setPairingCodeDirect(rawCode: String) {
        val clean = CryptoProtocol.normalizePairingCode(rawCode)
        require(clean.length == 6) { "Code appareil invalide." }
        synchronized(LOCK) {
            prefs.edit()
                .putString(KEY_PAIRING_CODE, KeystoreVault.encrypt(clean))
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .commit()
        }
    }

    var screenPausedUntilMs: Long
        get() = prefs.getLong(KEY_SCREEN_PAUSED_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_SCREEN_PAUSED_UNTIL, value).commit()
        }

    /* ==================== TIMED APP LOCK RULES (PERSISTENT & OFFLINE-SAFE) ==================== */

    fun getActiveAppLockRules(nowMs: Long = System.currentTimeMillis()): List<AppLockRule> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_APP_LOCK_RULES, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val active = ArrayList<AppLockRule>()
                var expiredAny = false
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pkg = o.optString("packageName", "")
                    val until = o.optLong("blockedUntilMs", 0L)
                    if (pkg.isNotEmpty() && until > nowMs) {
                        active.add(
                            AppLockRule(
                                packageName = pkg,
                                appName = o.optString("appName", pkg),
                                blockedUntilMs = until
                            )
                        )
                    } else {
                        expiredAny = true
                    }
                }
                if (expiredAny) {
                    saveAppLockRulesLocked(active)
                }
                active
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun setAppLockRule(packageName: String, appName: String, blockedUntilMs: Long) {
        synchronized(LOCK) {
            val now = System.currentTimeMillis()
            val list = getActiveAppLockRules(now).filter { it.packageName != packageName }.toMutableList()
            if (blockedUntilMs > now) {
                list.add(AppLockRule(packageName = packageName, appName = appName.ifBlank { packageName }, blockedUntilMs = blockedUntilMs))
            }
            saveAppLockRulesLocked(list)
        }
    }

    fun removeAppLockRule(packageName: String) {
        synchronized(LOCK) {
            val list = getActiveAppLockRules().filter { it.packageName != packageName }
            saveAppLockRulesLocked(list)
        }
    }

    fun clearAllAppLocks() {
        synchronized(LOCK) {
            prefs.edit()
                .remove(KEY_APP_LOCK_RULES)
                .putLong(KEY_SCREEN_PAUSED_UNTIL, 0L)
                .putLong(KEY_SCHOOL_MODE_UNTIL, 0L)
                .commit()
        }
    }

    private fun saveAppLockRulesLocked(list: List<AppLockRule>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject().apply {
                    put("packageName", r.packageName)
                    put("appName", r.appName)
                    put("blockedUntilMs", r.blockedUntilMs)
                }
            )
        }
        prefs.edit().putString(KEY_APP_LOCK_RULES, arr.toString()).commit()
    }

    /* ==================== V13 PARENTAL CONTROL: CURFEW, QUOTAS, SCHOOL MODE ==================== */

    var curfewEnabled: Boolean
        get() = prefs.getBoolean(KEY_CURFEW_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_CURFEW_ENABLED, value).commit()
        }

    /** Minutes from midnight (0..1439), default 21:30 = 1290 */
    var curfewStartMin: Int
        get() = prefs.getInt(KEY_CURFEW_START_MIN, 21 * 60 + 30)
        set(value) {
            prefs.edit().putInt(KEY_CURFEW_START_MIN, value.coerceIn(0, 1439)).commit()
        }

    /** Minutes from midnight (0..1439), default 07:00 = 420 */
    var curfewEndMin: Int
        get() = prefs.getInt(KEY_CURFEW_END_MIN, 7 * 60)
        set(value) {
            prefs.edit().putInt(KEY_CURFEW_END_MIN, value.coerceIn(0, 1439)).commit()
        }

    /** Bitmask: bit 0 = Mon .. bit 6 = Sun, default 127 (all days) */
    var curfewDaysMask: Int
        get() = prefs.getInt(KEY_CURFEW_DAYS_MASK, 127)
        set(value) {
            prefs.edit().putInt(KEY_CURFEW_DAYS_MASK, value and 127).commit()
        }

    /** Temporary bypass when parent grants +15 min or unlocks curfew locally */
    var curfewBypassUntilMs: Long
        get() = prefs.getLong(KEY_CURFEW_BYPASS_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_CURFEW_BYPASS_UNTIL, value).commit()
        }

    /* ==================== V34 KIDSLOX MULTI-SCHEDULES (BEDTIME / SCHOOL / HOMEWORK / CUSTOM) ==================== */

    fun getKidsloxSchedules(): List<KidsloxSchedule> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_KIDSLOX_SCHEDULES, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<KidsloxSchedule>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    out.add(
                        KidsloxSchedule(
                            id = id,
                            name = o.optString("name", "Planning").trim().ifEmpty { "Planning" },
                            mode = if (o.optString("mode", "locked") == "child") "child" else "locked",
                            startMin = o.optInt("startMin", 21 * 60 + 30).coerceIn(0, 1439),
                            endMin = o.optInt("endMin", 7 * 60).coerceIn(0, 1439),
                            daysMask = o.optInt("daysMask", 127) and 127,
                            enabled = o.optBoolean("enabled", true)
                        )
                    )
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun setKidsloxSchedules(schedules: List<KidsloxSchedule>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (s in schedules.take(16)) {
                arr.put(
                    JSONObject().apply {
                        put("id", s.id.trim().ifEmpty { "sch_${System.currentTimeMillis()}" })
                        put("name", s.name.trim().take(48).ifEmpty { "Planning" })
                        put("mode", if (s.mode == "child") "child" else "locked")
                        put("startMin", s.startMin.coerceIn(0, 1439))
                        put("endMin", s.endMin.coerceIn(0, 1439))
                        put("daysMask", s.daysMask and 127)
                        put("enabled", s.enabled)
                    }
                )
            }
            prefs.edit().putString(KEY_KIDSLOX_SCHEDULES, arr.toString()).commit()
        }
    }

    private fun isScheduleSlotActiveAt(s: KidsloxSchedule, nowMs: Long): Boolean {
        if (!s.enabled || s.daysMask == 0) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val todayBit = calendarDayToBit(cal.get(Calendar.DAY_OF_WEEK))
        return if (s.startMin < s.endMin) {
            (s.daysMask and todayBit) != 0 && nowMin in s.startMin until s.endMin
        } else if (s.startMin > s.endMin) {
            if (nowMin >= s.startMin) {
                (s.daysMask and todayBit) != 0
            } else if (nowMin < s.endMin) {
                val yest = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
                val yestBit = calendarDayToBit(yest.get(Calendar.DAY_OF_WEEK))
                (s.daysMask and yestBit) != 0
            } else {
                false
            }
        } else {
            false
        }
    }

    fun getActiveKidsloxScheduleNow(nowMs: Long = System.currentTimeMillis()): KidsloxSchedule? {
        val list = getKidsloxSchedules()
        return list.firstOrNull { it.mode == "locked" && isScheduleSlotActiveAt(it, nowMs) }
    }

    fun getKidsloxScheduleEndTimestampMs(s: KidsloxSchedule, nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val endH = s.endMin / 60
        val endM = s.endMin % 60
        if (s.startMin > s.endMin && nowMin >= s.startMin) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        cal.set(Calendar.HOUR_OF_DAY, endH)
        cal.set(Calendar.MINUTE, endM)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis.coerceAtLeast(nowMs + 60_000L)
    }

    fun isCurfewActiveNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!curfewEnabled) return false
        if (curfewBypassUntilMs > nowMs) return false
        val start = curfewStartMin
        val end = curfewEndMin
        if (start == end) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val dayBitToday = calendarDayToBit(cal.get(Calendar.DAY_OF_WEEK))
        val mask = curfewDaysMask
        return if (start < end) {
            ((mask and (1 shl dayBitToday)) != 0) && nowMin in start until end
        } else {
            // Overnight curfew (e.g. 21:30 -> 07:00)
            if (nowMin >= start) {
                (mask and (1 shl dayBitToday)) != 0
            } else if (nowMin < end) {
                val yesterdayBit = (dayBitToday + 6) % 7
                (mask and (1 shl yesterdayBit)) != 0
            } else {
                false
            }
        }
    }

    fun getCurfewEndTimestampMs(nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val endH = curfewEndMin / 60
        val endM = curfewEndMin % 60
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (curfewStartMin > curfewEndMin && nowMin >= curfewStartMin) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        cal.set(Calendar.HOUR_OF_DAY, endH)
        cal.set(Calendar.MINUTE, endM)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis.coerceAtLeast(nowMs + 60_000L)
    }

    private fun calendarDayToBit(calDay: Int): Int {
        return when (calDay) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
    }

    fun getAppQuotas(): List<AppQuotaRule> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_APP_QUOTAS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<AppQuotaRule>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pkg = o.optString("packageName", "")
                    val lim = o.optInt("dailyLimitMinutes", 0)
                    if (pkg.isNotEmpty() && lim > 0) {
                        out.add(AppQuotaRule(pkg, o.optString("appName", pkg), lim))
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun setAppQuota(packageName: String, appName: String, dailyLimitMinutes: Int) {
        synchronized(LOCK) {
            val list = getAppQuotas().filter { it.packageName != packageName }.toMutableList()
            if (dailyLimitMinutes > 0) {
                list.add(AppQuotaRule(packageName, appName.ifBlank { packageName }, dailyLimitMinutes.coerceAtMost(720)))
            }
            val arr = JSONArray()
            for (q in list) {
                arr.put(JSONObject().apply {
                    put("packageName", q.packageName)
                    put("appName", q.appName)
                    put("dailyLimitMinutes", q.dailyLimitMinutes)
                })
            }
            prefs.edit().putString(KEY_APP_QUOTAS, arr.toString()).commit()
        }
    }

    fun getAppGroupQuotas(): List<AppGroupQuota> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_APP_GROUP_QUOTAS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<AppGroupQuota>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id", "").trim()
                    val name = o.optString("name", "").trim()
                    val lim = o.optInt("dailyLimitMinutes", 0)
                    val pkgsArr = o.optJSONArray("packages")
                    val pkgs = ArrayList<String>()
                    if (pkgsArr != null) {
                        for (j in 0 until pkgsArr.length()) {
                            val p = pkgsArr.optString(j, "").trim()
                            if (p.isNotEmpty()) pkgs.add(p)
                        }
                    }
                    if (id.isNotEmpty() && name.isNotEmpty() && pkgs.isNotEmpty() && lim > 0) {
                        out.add(AppGroupQuota(id, name, pkgs.distinct(), lim))
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun upsertAppGroupQuota(
        id: String?,
        name: String,
        packages: List<String>,
        dailyLimitMinutes: Int
    ): AppGroupQuota? {
        synchronized(LOCK) {
            val cleanPkgs = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val cleanId = if (!id.isNullOrBlank()) id.trim() else "grp_${CryptoProtocol.randomHex(5)}"
            val cleanName = name.trim().take(40).ifEmpty { "Groupe" }
            val list = getAppGroupQuotas().filter { it.id != cleanId }.toMutableList()
            val added = if (cleanPkgs.isNotEmpty() && dailyLimitMinutes > 0) {
                AppGroupQuota(
                    id = cleanId,
                    name = cleanName,
                    packages = cleanPkgs,
                    dailyLimitMinutes = dailyLimitMinutes.coerceIn(5, 720)
                ).also { list.add(it) }
            } else {
                null
            }
            saveAppGroupQuotasLocked(list)
            return added
        }
    }

    fun deleteAppGroupQuota(id: String) {
        synchronized(LOCK) {
            val list = getAppGroupQuotas().filter { it.id != id }
            saveAppGroupQuotasLocked(list)
        }
    }

    private fun saveAppGroupQuotasLocked(list: List<AppGroupQuota>) {
        val arr = JSONArray()
        for (g in list) {
            val pkgsArr = JSONArray()
            for (p in g.packages) pkgsArr.put(p)
            arr.put(
                JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("packages", pkgsArr)
                    put("dailyLimitMinutes", g.dailyLimitMinutes)
                }
            )
        }
        prefs.edit().putString(KEY_APP_GROUP_QUOTAS, arr.toString()).commit()
    }

    private fun todayDateKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun getDailyBonusMinutes(packageName: String): Int {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_APP_BONUS_TODAY, null) ?: return 0
            return try {
                val obj = JSONObject(raw)
                if (obj.optString("date") != todayDateKey()) return 0
                obj.optJSONObject("bonuses")?.optInt(packageName, 0) ?: 0
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun addDailyBonusMinutes(packageName: String, deltaMinutes: Int) {
        synchronized(LOCK) {
            val today = todayDateKey()
            val obj = try {
                val existing = JSONObject(prefs.getString(KEY_APP_BONUS_TODAY, "{}") ?: "{}")
                if (existing.optString("date") == today) existing else JSONObject().put("date", today)
            } catch (_: Throwable) {
                JSONObject().put("date", today)
            }
            val bonuses = obj.optJSONObject("bonuses") ?: JSONObject()
            val cur = bonuses.optInt(packageName, 0)
            bonuses.put(packageName, (cur + deltaMinutes).coerceAtLeast(0))
            obj.put("date", today)
            obj.put("bonuses", bonuses)
            prefs.edit().putString(KEY_APP_BONUS_TODAY, obj.toString()).commit()
        }
    }

    var schoolModeUntilMs: Long
        get() = prefs.getLong(KEY_SCHOOL_MODE_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_SCHOOL_MODE_UNTIL, value).commit()
        }

    fun getSchoolAllowedPackages(): Set<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_SCHOOL_ALLOWED_PKGS, null)
            if (raw.isNullOrEmpty()) return DEFAULT_SCHOOL_PACKAGES
            return try {
                val arr = JSONArray(raw)
                val out = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "").trim()
                    if (p.isNotEmpty()) out.add(p)
                }
                if (out.isEmpty()) DEFAULT_SCHOOL_PACKAGES else out
            } catch (_: Throwable) {
                DEFAULT_SCHOOL_PACKAGES
            }
        }
    }

    fun setSchoolAllowedPackages(pkgs: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (p in pkgs.distinct()) {
                if (p.isNotBlank()) arr.put(p.trim())
            }
            prefs.edit().putString(KEY_SCHOOL_ALLOWED_PKGS, arr.toString()).commit()
        }
    }

    /* ==================== V13 SECURITY: ANTI-BYPASS, LOST MODE, GEOFENCES, EVENTS ==================== */

    var blockSettingsAndStore: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_SETTINGS_STORE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BLOCK_SETTINGS_STORE, value).commit()
        }

    var settingsUnlockUntilMs: Long
        get() = prefs.getLong(KEY_SETTINGS_UNLOCK_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_SETTINGS_UNLOCK_UNTIL, value).commit()
        }

    var oemBatterySetupDone: Boolean
        get() = prefs.getBoolean(KEY_OEM_BATTERY_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OEM_BATTERY_DONE, value).commit()
        }

    var lostModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOST_MODE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOST_MODE_ENABLED, value).commit()
        }

    var lostModeMessage: String
        get() = prefs.getString(KEY_LOST_MODE_MSG, "Téléphone perdu. Merci de contacter le propriétaire.") ?: ""
        set(value) {
            prefs.edit().putString(KEY_LOST_MODE_MSG, value.trim().take(240)).commit()
        }

    var lostModePhone: String
        get() = prefs.getString(KEY_LOST_MODE_PHONE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_LOST_MODE_PHONE, value.trim().take(32)).commit()
        }

    var lastSimFingerprint: String
        get() = prefs.getString(KEY_LAST_SIM_FP, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_LAST_SIM_FP, value).commit()
        }

    var lowBatteryAlertSent: Boolean
        get() = prefs.getBoolean(KEY_LOW_BAT_ALERT_SENT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOW_BAT_ALERT_SENT, value).commit()
        }

    var lockscreenFailCount: Int
        get() = prefs.getInt(KEY_LOCKSCREEN_FAIL_COUNT, 0)
        set(value) {
            prefs.edit().putInt(KEY_LOCKSCREEN_FAIL_COUNT, value.coerceAtLeast(0)).commit()
        }

    fun getGeofences(): List<GeofenceZone> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_GEOFENCES, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<GeofenceZone>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id", "")
                    if (id.isNotEmpty()) {
                        out.add(
                            GeofenceZone(
                                id = id,
                                name = o.optString("name", "Zone"),
                                latitude = o.optDouble("latitude", 0.0),
                                longitude = o.optDouble("longitude", 0.0),
                                radiusMeters = o.optInt("radiusMeters", 150).coerceIn(50, 5000),
                                inside = if (o.isNull("inside")) null else o.optBoolean("inside"),
                                lastTransitionTs = o.optLong("lastTransitionTs", 0L)
                            )
                        )
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun upsertGeofence(id: String?, name: String, lat: Double, lng: Double, radiusMeters: Int): GeofenceZone {
        synchronized(LOCK) {
            val list = getGeofences().toMutableList()
            val cleanId = if (!id.isNullOrBlank()) id else "geo-${CryptoProtocol.randomHex(5)}"
            val existing = list.firstOrNull { it.id == cleanId }
            val zone = GeofenceZone(
                id = cleanId,
                name = name.trim().ifEmpty { "Zone" }.take(40),
                latitude = lat,
                longitude = lng,
                radiusMeters = radiusMeters.coerceIn(50, 5000),
                inside = existing?.inside,
                lastTransitionTs = existing?.lastTransitionTs ?: 0L
            )
            val updated = mutableListOf(zone)
            updated.addAll(list.filter { it.id != cleanId })
            saveGeofencesLocked(updated.take(8))
            return zone
        }
    }

    fun deleteGeofence(id: String) {
        synchronized(LOCK) {
            saveGeofencesLocked(getGeofences().filter { it.id != id })
        }
    }

    fun updateGeofenceInside(id: String, inside: Boolean, ts: Long) {
        synchronized(LOCK) {
            val updated = getGeofences().map {
                if (it.id == id) it.copy(inside = inside, lastTransitionTs = ts) else it
            }
            saveGeofencesLocked(updated)
        }
    }

    private fun saveGeofencesLocked(zones: List<GeofenceZone>) {
        val arr = JSONArray()
        for (z in zones) {
            arr.put(JSONObject().apply {
                put("id", z.id)
                put("name", z.name)
                put("latitude", z.latitude)
                put("longitude", z.longitude)
                put("radiusMeters", z.radiusMeters)
                put("inside", z.inside ?: JSONObject.NULL)
                put("lastTransitionTs", z.lastTransitionTs)
            })
        }
        prefs.edit().putString(KEY_GEOFENCES, arr.toString()).commit()
    }

    fun getPendingTimeRequests(nowMs: Long = System.currentTimeMillis()): List<TimeExtensionRequest> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_TIME_REQUESTS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<TimeExtensionRequest>()
                val cutoff = nowMs - 2 * 3600_000L
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val created = o.optLong("createdAt", 0L)
                    if (created > cutoff) {
                        out.add(
                            TimeExtensionRequest(
                                id = o.optString("id"),
                                packageName = o.optString("packageName"),
                                appName = o.optString("appName"),
                                requestedMinutes = o.optInt("requestedMinutes", 15),
                                createdAt = created
                            )
                        )
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun addTimeExtensionRequest(packageName: String, appName: String, requestedMinutes: Int = 15): TimeExtensionRequest {
        synchronized(LOCK) {
            val now = System.currentTimeMillis()
            val current = getPendingTimeRequests(now).filter { it.packageName != packageName }.toMutableList()
            val req = TimeExtensionRequest(
                id = "req-${CryptoProtocol.randomHex(5)}",
                packageName = packageName,
                appName = appName.ifBlank { packageName },
                requestedMinutes = requestedMinutes.coerceIn(5, 120),
                createdAt = now
            )
            current.add(0, req)
            saveTimeRequestsLocked(current.take(10))
            return req
        }
    }

    fun removeTimeExtensionRequest(requestId: String): TimeExtensionRequest? {
        synchronized(LOCK) {
            val current = getPendingTimeRequests()
            val found = current.firstOrNull { it.id == requestId }
            saveTimeRequestsLocked(current.filter { it.id != requestId })
            return found
        }
    }

    private fun saveTimeRequestsLocked(list: List<TimeExtensionRequest>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("packageName", r.packageName)
                put("appName", r.appName)
                put("requestedMinutes", r.requestedMinutes)
                put("createdAt", r.createdAt)
            })
        }
        prefs.edit().putString(KEY_TIME_REQUESTS, arr.toString()).commit()
    }

    fun appendSecurityEvent(kind: String, title: String, detail: String, photoBase64: String? = null): SecurityEventItem {
        synchronized(LOCK) {
            val item = SecurityEventItem(
                id = "ev-${CryptoProtocol.randomHex(5)}",
                timestamp = System.currentTimeMillis(),
                kind = kind,
                title = title.take(80),
                detail = detail.take(200),
                photoBase64 = photoBase64?.take(45_000)
            )
            storeDb.insertSecurityEvent(item)
            appendLog("security", "$title — $detail")
            ParentAlertPushHelper.dispatchAlertAsync(this, item.kind, item.title, item.detail)
            return item
        }
    }

    fun getParentSubscribedTopics(): List<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_PARENT_SUBSCRIBED_TOPICS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val t = arr.optString(i, "").trim()
                    if (t.startsWith("sc_")) out.add(t)
                }
                out.distinct()
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun setParentSubscribedTopics(topics: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (t in topics.map { it.trim() }.filter { it.startsWith("sc_") }.distinct().take(12)) {
                arr.put(t)
            }
            prefs.edit().putString(KEY_PARENT_SUBSCRIBED_TOPICS, arr.toString()).commit()
        }
    }

    fun getSecurityEvents(): List<SecurityEventItem> {
        synchronized(LOCK) {
            return storeDb.querySecurityEvents(50)
        }
    }

    fun clearSecurityEvents() {
        synchronized(LOCK) {
            storeDb.clearSecurityEvents()
            prefs.edit().remove(KEY_SECURITY_EVENTS).commit()
        }
    }

    /* ==================== V23 CALL BLOCKING (BLACKLIST, UNKNOWN & WHITELIST) ==================== */

    var blockUnknownCalls: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_UNKNOWN_CALLS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BLOCK_UNKNOWN_CALLS, value).commit()
        }

    var callWhitelistOnly: Boolean
        get() = prefs.getBoolean(KEY_CALL_WHITELIST_ONLY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_CALL_WHITELIST_ONLY, value).commit()
        }

    fun getBlockedNumbers(): List<PhoneRuleEntry> = readPhoneRuleList(KEY_BLOCKED_NUMBERS)

    fun addBlockedNumber(number: String, label: String = "") {
        val clean = number.trim().take(32)
        if (clean.isEmpty()) return
        synchronized(LOCK) {
            val current = readPhoneRuleList(KEY_BLOCKED_NUMBERS)
                .filterNot { it.number.equals(clean, ignoreCase = true) }
                .toMutableList()
            current.add(0, PhoneRuleEntry(clean, label.trim().take(40), System.currentTimeMillis()))
            writePhoneRuleList(KEY_BLOCKED_NUMBERS, current.take(100))
        }
    }

    fun removeBlockedNumber(number: String) {
        val clean = number.trim()
        synchronized(LOCK) {
            val updated = readPhoneRuleList(KEY_BLOCKED_NUMBERS)
                .filterNot { it.number.equals(clean, ignoreCase = true) }
            writePhoneRuleList(KEY_BLOCKED_NUMBERS, updated)
        }
    }

    fun getAllowedCallNumbers(): List<PhoneRuleEntry> = readPhoneRuleList(KEY_ALLOWED_CALL_NUMBERS)

    fun addAllowedCallNumber(number: String, label: String = "") {
        val clean = number.trim().take(32)
        if (clean.isEmpty()) return
        synchronized(LOCK) {
            val current = readPhoneRuleList(KEY_ALLOWED_CALL_NUMBERS)
                .filterNot { it.number.equals(clean, ignoreCase = true) }
                .toMutableList()
            current.add(0, PhoneRuleEntry(clean, label.trim().take(40), System.currentTimeMillis()))
            writePhoneRuleList(KEY_ALLOWED_CALL_NUMBERS, current.take(100))
        }
    }

    fun removeAllowedCallNumber(number: String) {
        val clean = number.trim()
        synchronized(LOCK) {
            val updated = readPhoneRuleList(KEY_ALLOWED_CALL_NUMBERS)
                .filterNot { it.number.equals(clean, ignoreCase = true) }
            writePhoneRuleList(KEY_ALLOWED_CALL_NUMBERS, updated)
        }
    }

    private fun readPhoneRuleList(key: String): List<PhoneRuleEntry> {
        synchronized(LOCK) {
            val raw = prefs.getString(key, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<PhoneRuleEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val num = o.optString("number", "").trim()
                    if (num.isNotEmpty()) {
                        out.add(
                            PhoneRuleEntry(
                                number = num,
                                label = o.optString("label", ""),
                                addedAt = o.optLong("addedAt", 0L)
                            )
                        )
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    private fun writePhoneRuleList(key: String, list: List<PhoneRuleEntry>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("number", item.number)
                    put("label", item.label)
                    put("addedAt", item.addedAt)
                }
            )
        }
        prefs.edit().putString(key, arr.toString()).commit()
    }

    /* ==================== V24 SOCIAL KEYWORDS & VISUAL TIMELINE CAPTURE ==================== */

    fun getSocialAlertKeywords(): List<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_SOCIAL_KEYWORDS, null) ?: return DEFAULT_SOCIAL_KEYWORDS
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.length >= 2) out.add(s)
                }
                out
            } catch (_: Throwable) {
                DEFAULT_SOCIAL_KEYWORDS
            }
        }
    }

    fun setSocialAlertKeywords(keywords: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (k in keywords.map { it.trim().take(40) }.filter { it.length >= 2 }.distinct().take(40)) {
                arr.put(k)
            }
            prefs.edit().putString(KEY_SOCIAL_KEYWORDS, arr.toString()).commit()
        }
    }

    var timelineCaptureEnabled: Boolean
        get() = prefs.getBoolean(KEY_TIMELINE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TIMELINE_ENABLED, value).commit()
        }

    var timelineIntervalSec: Int
        get() = prefs.getInt(KEY_TIMELINE_INTERVAL_SEC, 15).coerceIn(5, 120)
        set(value) {
            prefs.edit().putInt(KEY_TIMELINE_INTERVAL_SEC, value.coerceIn(5, 120)).commit()
        }

    fun getTimelineMonitoredPackages(): Set<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_TIMELINE_PKGS, null) ?: return emptySet()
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

    fun setTimelineMonitoredPackages(pkgs: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (p in pkgs.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40)) {
                arr.put(p)
            }
            prefs.edit().putString(KEY_TIMELINE_PKGS, arr.toString()).commit()
        }
    }

    /* ==================== V29 ENHANCED PARENTAL CONTROLS (DAILY CAP, CATEGORIES, QUARANTINE, ACK MSG) ==================== */

    var globalDailyLimitMinutes: Int
        get() = prefs.getInt(KEY_GLOBAL_DAILY_LIMIT_MIN, 0).coerceIn(0, 720)
        set(value) {
            prefs.edit().putInt(KEY_GLOBAL_DAILY_LIMIT_MIN, value.coerceIn(0, 720)).commit()
        }

    fun getGlobalDailyBonusMinutes(): Int {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_GLOBAL_DAILY_BONUS, null) ?: return 0
            return try {
                val obj = JSONObject(raw)
                if (obj.optString("date") != todayDateKey()) return 0
                obj.optInt("delta", 0)
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun addGlobalDailyBonusMinutes(deltaMinutes: Int) {
        synchronized(LOCK) {
            val today = todayDateKey()
            val cur = getGlobalDailyBonusMinutes()
            val next = (cur + deltaMinutes).coerceIn(-360, 360)
            val obj = JSONObject().put("date", today).put("delta", next)
            prefs.edit().putString(KEY_GLOBAL_DAILY_BONUS, obj.toString()).commit()
        }
    }

    var parentQuarantineNewApps: Boolean
        get() = prefs.getBoolean(KEY_PARENT_QUARANTINE_NEW, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PARENT_QUARANTINE_NEW, value).commit()
        }

    fun getBlockedAppCategories(): Set<String> {
        synchronized(LOCK) {
            val raw = prefs.getString(KEY_BLOCKED_APP_CATEGORIES, null) ?: return emptySet()
            return try {
                val arr = JSONArray(raw)
                val out = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) out.add(s)
                }
                out
            } catch (_: Throwable) {
                emptySet()
            }
        }
    }

    fun setBlockedAppCategories(cats: Collection<String>) {
        synchronized(LOCK) {
            val arr = JSONArray()
            for (c in cats.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
                arr.put(c)
            }
            prefs.edit().putString(KEY_BLOCKED_APP_CATEGORIES, arr.toString()).commit()
        }
    }

    var mandatoryMessageText: String
        get() = prefs.getString(KEY_MANDATORY_MSG_TEXT, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_MANDATORY_MSG_TEXT, value.trim().take(280)).commit()
        }

    var mandatoryMessageSentAtMs: Long
        get() = prefs.getLong(KEY_MANDATORY_MSG_SENT_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_MANDATORY_MSG_SENT_AT, value).commit()
        }

    var mandatoryMessageAckAtMs: Long
        get() = prefs.getLong(KEY_MANDATORY_MSG_ACK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_MANDATORY_MSG_ACK_AT, value).commit()
        }

    fun isMandatoryMessagePending(): Boolean =
        mandatoryMessageText.isNotEmpty() && mandatoryMessageSentAtMs > mandatoryMessageAckAtMs

    fun setMandatoryMessage(text: String) {
        val clean = text.trim().take(280)
        prefs.edit()
            .putString(KEY_MANDATORY_MSG_TEXT, clean)
            .putLong(KEY_MANDATORY_MSG_SENT_AT, if (clean.isNotEmpty()) System.currentTimeMillis() else 0L)
            .putLong(KEY_MANDATORY_MSG_ACK_AT, 0L)
            .commit()
    }

    fun acknowledgeMandatoryMessage() {
        prefs.edit()
            .putLong(KEY_MANDATORY_MSG_ACK_AT, System.currentTimeMillis())
            .commit()
    }

    /* ==================== PARENTAL / ADMIN CODE-PROTECTED BACKGROUND MODE ==================== */

    var adminProtectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_ADMIN_PROTECTION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ADMIN_PROTECTION, value).commit()
        }

    fun hasAdminPin(): Boolean {
        return !prefs.getString(KEY_ADMIN_PIN_HASH, null).isNullOrEmpty()
    }

    fun setAdminPin(rawPin: String) {
        val clean = rawPin.trim()
        require(clean.length in 4..12) { "Le code administrateur doit contenir entre 4 et 12 caractères." }
        val salt = CryptoProtocol.randomHex(16)
        val hash = CryptoProtocol.hmacSha256Hex(salt.toByteArray(Charsets.UTF_8), "admin-pin-v9:$clean")
        prefs.edit()
            .putString(KEY_ADMIN_PIN_SALT, KeystoreVault.encrypt(salt))
            .putString(KEY_ADMIN_PIN_HASH, KeystoreVault.encrypt(hash))
            .putInt(KEY_ADMIN_PIN_FAILS, 0)
            .putLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    fun getAdminPinLockoutRemainingSec(): Int {
        val until = prefs.getLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, 0L)
        val remMs = until - System.currentTimeMillis()
        return if (remMs > 0L) ((remMs + 999L) / 1000L).toInt() else 0
    }

    fun verifyAdminPin(candidate: String): Boolean {
        val now = System.currentTimeMillis()
        val lockoutUntil = prefs.getLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, 0L)
        if (lockoutUntil > now) return false

        val storedSalt = KeystoreVault.decrypt(prefs.getString(KEY_ADMIN_PIN_SALT, null)) ?: return false
        val storedHash = KeystoreVault.decrypt(prefs.getString(KEY_ADMIN_PIN_HASH, null)) ?: return false
        val expected = CryptoProtocol.hmacSha256Hex(
            storedSalt.toByteArray(Charsets.UTF_8),
            "admin-pin-v9:${candidate.trim()}"
        )
        val matched = CryptoProtocol.constantTimeEqualHex(expected, storedHash)
        if (matched) {
            prefs.edit()
                .putInt(KEY_ADMIN_PIN_FAILS, 0)
                .putLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, 0L)
                .apply()
            return true
        }
        val fails = prefs.getInt(KEY_ADMIN_PIN_FAILS, 0) + 1
        val nextLockout = if (fails >= 5) {
            val multiplier = 1 shl ((fails - 5).coerceAtMost(4))
            val durationMs = (60_000L * multiplier).coerceAtMost(15 * 60_000L)
            appendSecurityEvent(
                kind = "pin_bruteforce",
                title = "Tentatives répétées de code PIN ($fails)",
                detail = "Verrouillage temporaire de ${durationMs / 1000L} s activé sur le code administrateur."
            )
            now + durationMs
        } else {
            0L
        }
        prefs.edit()
            .putInt(KEY_ADMIN_PIN_FAILS, fails)
            .putLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, nextLockout)
            .apply()
        return false
    }

    fun clearAdminPin() {
        prefs.edit()
            .remove(KEY_ADMIN_PIN_SALT)
            .remove(KEY_ADMIN_PIN_HASH)
            .putBoolean(KEY_ADMIN_PROTECTION, false)
            .commit()
    }

    val pairingCode: String
        get() {
            val raw = prefs.getString(KEY_PAIRING_CODE, null)
            return KeystoreVault.decrypt(raw) ?: CryptoProtocol.generateSecurePairingCode()
        }

    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: "and-default"

    val deviceSalt: String
        get() {
            val raw = prefs.getString(KEY_DEVICE_SALT, null)
            return KeystoreVault.decrypt(raw) ?: CryptoProtocol.randomHex(32)
        }

    val deviceName: String
        get() {
            val manufacturer = Build.MANUFACTURER?.replaceFirstChar { it.uppercase() } ?: "Android"
            val model = Build.MODEL ?: "Smartphone"
            return if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
        }

    var pairedTokenId: String?
        get() = prefs.getString(KEY_PAIRED_TOKEN_ID, null)
        set(value) {
            prefs.edit().putString(KEY_PAIRED_TOKEN_ID, value).commit()
        }

    var pairedKeyHex: String?
        get() = prefs.getString(KEY_PAIRED_KEY_HEX, null)
        set(value) {
            prefs.edit().putString(KEY_PAIRED_KEY_HEX, value).commit()
        }

    var sasCode: String?
        get() = prefs.getString(KEY_SAS_CODE, null)
        set(value) {
            prefs.edit().putString(KEY_SAS_CODE, value).commit()
        }

    var sasSymbols: String?
        get() = prefs.getString(KEY_SAS_SYMBOLS, null)
        set(value) {
            prefs.edit().putString(KEY_SAS_SYMBOLS, value).commit()
        }

    var failedAttempts: Int
        get() = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        set(value) {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, value).commit()
        }

    var lockoutUntil: Long
        get() = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LOCKOUT_UNTIL, value).commit()
        }

    fun hasAnyAuthorizedToken(): Boolean {
        synchronized(LOCK) {
            return !pairedTokenId.isNullOrEmpty() || !pairedKeyHex.isNullOrEmpty()
        }
    }

    fun regeneratePairingCode(): String {
        synchronized(LOCK) {
            val usedCodes = getAccessProfiles().map { it.code }.toSet()
            var nextCode = CryptoProtocol.generateSecurePairingCode()
            var tries = 0
            while (usedCodes.contains(nextCode) && tries < 10) {
                nextCode = CryptoProtocol.generateSecurePairingCode()
                tries++
            }
            prefs.edit()
                .putString(KEY_PAIRING_CODE, KeystoreVault.encrypt(nextCode))
                .putString(KEY_DEVICE_SALT, KeystoreVault.encrypt(CryptoProtocol.randomHex(32)))
                .remove(KEY_PAIRED_TOKEN_ID)
                .remove(KEY_PAIRED_KEY_HEX)
                .remove(KEY_SAS_CODE)
                .remove(KEY_SAS_SYMBOLS)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .commit()
            appendLog("security", "Nouveau code principal généré [$nextCode].")
            return nextCode
        }
    }

    fun resetPairingOnly() {
        synchronized(LOCK) {
            prefs.edit()
                .remove(KEY_PAIRED_TOKEN_ID)
                .remove(KEY_PAIRED_KEY_HEX)
                .remove(KEY_SAS_CODE)
                .remove(KEY_SAS_SYMBOLS)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .commit()
            appendLog("security", "Sessions réinitialisées.")
        }
    }

    /**
     * Complete, atomic cryptographic & functional revocation of ALL Parent/Adult rights on Unpair.
     * After this runs, ZERO rules, ZERO locks, ZERO quotas, ZERO remote permissions, ZERO admin PIN,
     * ZERO family keys, and ZERO old pairing codes remain valid!
     */
    fun revokeAllParentRightsAndReset(): String {
        synchronized(LOCK) {
            val nextCode = CryptoProtocol.generateSecurePairingCode()
            prefs.edit()
                .putBoolean(KEY_PARENT_MANAGED, false)
                .remove(KEY_PARENT_FAMILY_KEY)
                .putBoolean(KEY_UNPAIR_REQUEST_PENDING, false)
                .putLong(KEY_UNPAIR_REQUESTED_AT, 0L)
                .putBoolean(KEY_ONBOARDING_COMPLETED, false)
                .putBoolean(KEY_MANUALLY_STOPPED, true)
                .putBoolean(KEY_ADMIN_PROTECTION, false)
                .remove(KEY_ADMIN_PIN_SALT)
                .remove(KEY_ADMIN_PIN_HASH)
                .putBoolean(KEY_BLOCK_SETTINGS_STORE, false)
                .putLong(KEY_SETTINGS_UNLOCK_UNTIL, 0L)
                .putBoolean(KEY_OEM_BATTERY_DONE, false)
                .remove(KEY_APP_LOCK_RULES)
                .putLong(KEY_SCREEN_PAUSED_UNTIL, 0L)
                .putLong(KEY_SCHOOL_MODE_UNTIL, 0L)
                .remove(KEY_SCHOOL_ALLOWED_PKGS)
                .remove(KEY_APP_QUOTAS)
                .remove(KEY_APP_GROUP_QUOTAS)
                .remove(KEY_APP_BONUS_TODAY)
                .putBoolean(KEY_CURFEW_ENABLED, false)
                .putLong(KEY_CURFEW_BYPASS_UNTIL, 0L)
                .remove(KEY_KIDSLOX_SCHEDULES)
                .putBoolean(KEY_LOST_MODE_ENABLED, false)
                .remove(KEY_LOST_MODE_MSG)
                .remove(KEY_LOST_MODE_PHONE)
                .remove(KEY_GEOFENCES)
                .remove(KEY_TIME_REQUESTS)
                .remove(KEY_SECURITY_EVENTS)
                .putLong(KEY_PARENT_FREE_UNTIL, 0L)
                .putLong(KEY_READ_ONLY_UNTIL, 0L)
                .putInt(KEY_REELS_SWIPE_LIMIT, 0)
                .putLong(KEY_REELS_COOLDOWN_UNTIL, 0L)
                .putInt(KEY_REELS_SWIPES_TODAY, 0)
                .putInt(KEY_REELS_SWIPES_SESSION, 0)
                .putBoolean(KEY_INCOGNITO_BLOCK, false)
                .putBoolean(KEY_WEB_KEYWORD_GUARD, false)
                .putBoolean(KEY_SURGICAL_SETTINGS_PIN, false)
                .putBoolean(KEY_MULTI_WINDOW_GUARD, false)
                .putBoolean(KEY_QUICK_SETTINGS_GUARD, false)
                .putBoolean(KEY_BACKDOOR_GUARD, false)
                .putInt(KEY_GLOBAL_DAILY_LIMIT_MIN, 0)
                .remove(KEY_GLOBAL_DAILY_BONUS)
                .putBoolean(KEY_PARENT_QUARANTINE_NEW, false)
                .remove(KEY_BLOCKED_APP_CATEGORIES)
                .remove(KEY_MANDATORY_MSG_TEXT)
                .putLong(KEY_MANDATORY_MSG_SENT_AT, 0L)
                .putLong(KEY_MANDATORY_MSG_ACK_AT, 0L)
                .remove(KEY_BLOCKED_NUMBERS)
                .remove(KEY_ALLOWED_CALL_NUMBERS)
                .putBoolean(KEY_BLOCK_UNKNOWN_CALLS, false)
                .putBoolean(KEY_CALL_WHITELIST_ONLY, false)
                .remove(KEY_SOCIAL_KEYWORDS)
                .putBoolean(KEY_TIMELINE_ENABLED, false)
                .remove(KEY_TIMELINE_PKGS)
                .putBoolean(KEY_AI_BLUR_FACES, false)
                .putBoolean(KEY_AI_BLUR_NSFW, false)
                .putBoolean(KEY_AI_NSFW_STRICT, false)
                .putBoolean(KEY_GLOBAL_SCREEN, false)
                .putBoolean(KEY_GLOBAL_CONTACTS, false)
                .putBoolean(KEY_GLOBAL_LOCATION, false)
                .putBoolean(KEY_GLOBAL_LOCATION_HISTORY, false)
                .putBoolean(KEY_GLOBAL_DEVICE_INFO, false)
                .putBoolean(KEY_GLOBAL_INTERCOM, false)
                .putBoolean(KEY_GLOBAL_SMS_RELAY, false)
                .putBoolean(KEY_GLOBAL_DEVICE_CONTROL, false)
                .putBoolean(KEY_GLOBAL_GALLERY, false)
                .remove(KEY_ACCESS_PROFILES)
                .putString(KEY_PAIRING_CODE, KeystoreVault.encrypt(nextCode))
                .putString(KEY_DEVICE_SALT, KeystoreVault.encrypt(CryptoProtocol.randomHex(32)))
                .remove(KEY_PAIRED_TOKEN_ID)
                .remove(KEY_PAIRED_KEY_HEX)
                .remove(KEY_SAS_CODE)
                .remove(KEY_SAS_SYMBOLS)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .commit()
            storeDb.clearAllOnUnpair()
            return nextCode
        }
    }

    /* ==================== ACCESS PROFILES (FRIENDS & TIMED PASSES) ==================== */

    fun getAccessProfiles(): List<AccessProfileRecord> {
        synchronized(LOCK) {
            val stored = prefs.getString(KEY_ACCESS_PROFILES, null) ?: return emptyList()
            val raw = KeystoreVault.decrypt(stored) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<AccessProfileRecord>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val expVal = if (o.isNull("expiresAt")) null else o.optLong("expiresAt", -1L).takeIf { it > 0L }
                    val lastVal = if (o.isNull("lastAccessAt")) null else o.optLong("lastAccessAt", -1L).takeIf { it > 0L }
                    out.add(
                        AccessProfileRecord(
                            id = o.optString("id"),
                            name = o.optString("name", "Accès"),
                            role = if (o.optString("role") == "friend") "friend" else "guest",
                            code = CryptoProtocol.normalizePairingCode(o.optString("code", "")),
                            enabled = o.optBoolean("enabled", true),
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                            expiresAt = expVal,
                            allowAudio = o.optBoolean("allowAudio", true),
                            allowSwitchCamera = o.optBoolean("allowSwitchCamera", true),
                            allowScreenShare = o.optBoolean("allowScreenShare", false),
                            allowContacts = o.optBoolean("allowContacts", false),
                            allowLocation = o.optBoolean("allowLocation", false),
                            allowDeviceInfo = o.optBoolean("allowDeviceInfo", true),
                            allowIntercom = o.optBoolean("allowIntercom", true),
                            allowSmsRelay = o.optBoolean("allowSmsRelay", false),
                            allowDeviceControl = o.optBoolean("allowDeviceControl", false),
                            lastAccessAt = lastVal
                        )
                    )
                }
                out.filter { it.id.isNotEmpty() && it.code.length == 6 }
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun findAccessProfileById(id: String): AccessProfileRecord? {
        return getAccessProfiles().firstOrNull { it.id == id }
    }

    fun upsertAccessProfile(
        id: String?,
        name: String,
        role: String,
        rawCode: String,
        enabled: Boolean,
        expiresAt: Long?,
        allowAudio: Boolean,
        allowSwitchCamera: Boolean,
        allowScreenShare: Boolean,
        allowContacts: Boolean,
        allowLocation: Boolean,
        allowDeviceInfo: Boolean,
        allowIntercom: Boolean,
        allowSmsRelay: Boolean = false,
        allowDeviceControl: Boolean = false
    ): AccessProfileRecord {
        synchronized(LOCK) {
            val cleanCode = CryptoProtocol.normalizePairingCode(rawCode)
            require(cleanCode.length == 6) {
                "Le code fixe doit comporter exactement 6 caractères alphanumériques."
            }
            require(cleanCode != pairingCode) {
                "Ce code est déjà utilisé comme code principal."
            }

            val current = getAccessProfiles().toMutableList()
            val collision = current.firstOrNull { it.code == cleanCode && it.id != id }
            require(collision == null) {
                "Le code $cleanCode est déjà utilisé par « ${collision?.name} »."
            }

            val existing = if (!id.isNullOrEmpty()) current.firstOrNull { it.id == id } else null
            val safeRole = if (role == "friend") "friend" else "guest"
            val record = AccessProfileRecord(
                id = existing?.id ?: "prof-${CryptoProtocol.randomHex(6)}",
                name = name.trim().ifEmpty { if (safeRole == "friend") "Ami" else "Pass Temporaire" },
                role = safeRole,
                code = cleanCode,
                enabled = enabled,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                expiresAt = expiresAt,
                allowAudio = allowAudio,
                allowSwitchCamera = allowSwitchCamera,
                allowScreenShare = allowScreenShare,
                allowContacts = allowContacts,
                allowLocation = allowLocation,
                allowDeviceInfo = allowDeviceInfo,
                allowIntercom = allowIntercom,
                allowSmsRelay = allowSmsRelay,
                allowDeviceControl = allowDeviceControl,
                lastAccessAt = existing?.lastAccessAt
            )

            val updated = mutableListOf(record)
            updated.addAll(current.filter { it.id != record.id })
            saveAccessProfilesLocked(updated.take(20))
            appendLog(
                "security",
                if (safeRole == "friend") "Profil ami enregistré : ${record.name} [${record.code}]"
                else "Pass temporaire créé : ${record.name} [${record.code}]"
            )
            return record
        }
    }

    fun toggleAccessProfile(id: String, enabled: Boolean) {
        synchronized(LOCK) {
            val updated = getAccessProfiles().map {
                if (it.id == id) it.copy(enabled = enabled) else it
            }
            saveAccessProfilesLocked(updated)
        }
    }

    fun deleteAccessProfile(id: String) {
        synchronized(LOCK) {
            val updated = getAccessProfiles().filter { it.id != id }
            saveAccessProfilesLocked(updated)
            appendLog("security", "Accès révoqué et supprimé.")
        }
    }

    fun touchProfileLastAccess(id: String) {
        synchronized(LOCK) {
            val now = System.currentTimeMillis()
            val updated = getAccessProfiles().map {
                if (it.id == id) it.copy(lastAccessAt = now) else it
            }
            saveAccessProfilesLocked(updated)
        }
    }

    private fun saveAccessProfilesLocked(list: List<AccessProfileRecord>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("role", p.role)
                    put("code", p.code)
                    put("enabled", p.enabled)
                    put("createdAt", p.createdAt)
                    put("expiresAt", p.expiresAt ?: JSONObject.NULL)
                    put("allowAudio", p.allowAudio)
                    put("allowSwitchCamera", p.allowSwitchCamera)
                    put("allowScreenShare", p.allowScreenShare)
                    put("allowContacts", p.allowContacts)
                    put("allowLocation", p.allowLocation)
                    put("allowDeviceInfo", p.allowDeviceInfo)
                    put("allowIntercom", p.allowIntercom)
                    put("allowSmsRelay", p.allowSmsRelay)
                    put("allowDeviceControl", p.allowDeviceControl)
                    put("lastAccessAt", p.lastAccessAt ?: JSONObject.NULL)
                }
            )
        }
        prefs.edit().putString(KEY_ACCESS_PROFILES, KeystoreVault.encrypt(arr.toString())).commit()
    }

    fun appendLog(level: String, message: String) {
        synchronized(LOCK) {
            storeDb.insertAuditLog(System.currentTimeMillis(), level, message)
        }
    }

    fun getLogs(): List<AuditLogItem> {
        synchronized(LOCK) {
            return storeDb.queryAuditLogs(40)
        }
    }

    companion object {
        private val LOCK = Any()
        private const val PREFS_NAME = "sentinelcam_portal_dp_prefs_v2"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_MANUALLY_STOPPED = "manually_stopped"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_GLOBAL_SCREEN = "global_allow_screen_share"
        private const val KEY_GLOBAL_CONTACTS = "global_allow_contacts"
        private const val KEY_GLOBAL_LOCATION = "global_allow_location"
        private const val KEY_GLOBAL_LOCATION_HISTORY = "global_allow_location_history"
        private const val KEY_GPS_TRACKING_MODE = "gps_tracking_mode"
        private const val KEY_GLOBAL_DEVICE_INFO = "global_allow_device_info"
        private const val KEY_GLOBAL_INTERCOM = "global_allow_intercom"
        private const val KEY_GLOBAL_SMS_RELAY = "global_allow_sms_relay"
        private const val KEY_GLOBAL_DEVICE_CONTROL = "global_allow_device_control"
        private const val KEY_GLOBAL_GALLERY = "global_allow_gallery_v15"
        private const val KEY_AI_BLUR_FACES = "ai_blur_faces_v15"
        private const val KEY_AI_BLUR_NSFW = "ai_blur_nsfw_v15"
        private const val KEY_AI_NSFW_STRICT = "ai_nsfw_strict_v15"
        private const val KEY_PARENT_MANAGED = "parent_managed_v15"
        private const val KEY_PARENT_FAMILY_KEY = "parent_family_key_v15"
        private const val KEY_UNPAIR_REQUEST_PENDING = "unpair_request_pending_v17"
        private const val KEY_UNPAIR_REQUESTED_AT = "unpair_requested_at_v17"
        private const val KEY_SCREEN_PAUSED_UNTIL = "screen_paused_until_ms"
        private const val KEY_APP_LOCK_RULES = "app_lock_rules_v11"
        private const val KEY_CURFEW_ENABLED = "curfew_enabled_v13"
        private const val KEY_CURFEW_START_MIN = "curfew_start_min_v13"
        private const val KEY_CURFEW_END_MIN = "curfew_end_min_v13"
        private const val KEY_CURFEW_DAYS_MASK = "curfew_days_mask_v13"
        private const val KEY_CURFEW_BYPASS_UNTIL = "curfew_bypass_until_v13"
        private const val KEY_APP_QUOTAS = "app_quotas_v13"
        private const val KEY_APP_GROUP_QUOTAS = "app_group_quotas_v26"
        private const val KEY_APP_BONUS_TODAY = "app_bonus_today_v13"
        private const val KEY_SCHOOL_MODE_UNTIL = "school_mode_until_v13"
        private const val KEY_SCHOOL_ALLOWED_PKGS = "school_allowed_pkgs_v13"
        private const val KEY_BLOCK_SETTINGS_STORE = "block_settings_store_v13"
        private const val KEY_SETTINGS_UNLOCK_UNTIL = "settings_unlock_until_v13"
        private const val KEY_LOST_MODE_ENABLED = "lost_mode_enabled_v13"
        private const val KEY_LOST_MODE_MSG = "lost_mode_msg_v13"
        private const val KEY_LOST_MODE_PHONE = "lost_mode_phone_v13"
        private const val KEY_LAST_SIM_FP = "last_sim_fp_v13"
        private const val KEY_LOW_BAT_ALERT_SENT = "low_bat_alert_sent_v13"
        private const val KEY_LOCKSCREEN_FAIL_COUNT = "lockscreen_fail_count_v13"
        private const val KEY_GEOFENCES = "geofences_v13"
        private const val KEY_TIME_REQUESTS = "time_requests_v13"
        private const val KEY_SECURITY_EVENTS = "security_events_v13"
        private const val KEY_BLOCKED_NUMBERS = "blocked_numbers_v23"
        private const val KEY_ALLOWED_CALL_NUMBERS = "allowed_call_numbers_v23"
        private const val KEY_BLOCK_UNKNOWN_CALLS = "block_unknown_calls_v23"
        private const val KEY_CALL_WHITELIST_ONLY = "call_whitelist_only_v23"
        private const val KEY_SOCIAL_KEYWORDS = "social_keywords_v24"
        private const val KEY_TIMELINE_ENABLED = "timeline_enabled_v24"
        private const val KEY_TIMELINE_INTERVAL_SEC = "timeline_interval_sec_v24"
        private const val KEY_TIMELINE_PKGS = "timeline_pkgs_v24"
        private const val KEY_PARENT_SUBSCRIBED_TOPICS = "parent_subscribed_topics_v26"

        private val DEFAULT_SOCIAL_KEYWORDS = listOf(
            "harcèlement",
            "chantage",
            "nude",
            "drogue",
            "fugue",
            "dis rien à tes parents"
        )

        private val DEFAULT_SCHOOL_PACKAGES = setOf(
            "com.android.calculator2",
            "com.google.android.calculator",
            "com.sec.android.app.popupcalculator",
            "com.android.mms",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.contacts",
            "com.google.android.contacts",
            "com.indexeducation.pronote"
        )
        private const val KEY_ADMIN_PROTECTION = "admin_protection_enabled"
        private const val KEY_ADMIN_PIN_SALT = "admin_pin_salt"
        private const val KEY_ADMIN_PIN_HASH = "admin_pin_hash"
        private const val KEY_ADMIN_PIN_FAILS = "admin_pin_fails_v60"
        private const val KEY_ADMIN_PIN_LOCKOUT_UNTIL = "admin_pin_lockout_until_v60"
        private const val KEY_PAIRING_CODE = "pairing_code"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_SALT = "device_salt"
        private const val KEY_PAIRED_TOKEN_ID = "paired_token_id"
        private const val KEY_PAIRED_KEY_HEX = "paired_key_hex"
        private const val KEY_SAS_CODE = "sas_code"
        private const val KEY_SAS_SYMBOLS = "sas_symbols"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until"
        private const val KEY_AUDIT_LOGS = "audit_logs"
        private const val KEY_ACCESS_PROFILES = "access_profiles_v4"
        private const val KEY_SQLITE_MIGRATED_V27 = "sqlite_migrated_v27"
        private const val KEY_PARENT_FREE_UNTIL = "parent_free_until_v27"
        private const val KEY_PARENT_FREE_ANCHOR_WALL = "parent_free_anchor_wall_v32"
        private const val KEY_PARENT_FREE_ANCHOR_ELAPSED = "parent_free_anchor_elapsed_v32"
        private const val KEY_PARENT_FREE_DURATION_MS = "parent_free_duration_ms_v32"
        private const val KEY_READ_ONLY_UNTIL = "read_only_until_v27"
        private const val KEY_REELS_SWIPE_LIMIT = "reels_swipe_limit_v27"
        private const val KEY_REELS_COOLDOWN_MIN = "reels_cooldown_min_v27"
        private const val KEY_REELS_COOLDOWN_UNTIL = "reels_cooldown_until_v27"
        private const val KEY_REELS_SWIPES_DATE = "reels_swipes_date_v27"
        private const val KEY_REELS_SWIPES_TODAY = "reels_swipes_today_v27"
        private const val KEY_REELS_SWIPES_SESSION = "reels_swipes_session_v27"
        private const val KEY_INCOGNITO_BLOCK = "incognito_block_v27"
        private const val KEY_WEB_KEYWORD_GUARD = "web_keyword_guard_v27"
        private const val KEY_SURGICAL_SETTINGS_PIN = "surgical_settings_pin_v27"
        private const val KEY_MULTI_WINDOW_GUARD = "multi_window_guard_v27"
        private const val KEY_QUICK_SETTINGS_GUARD = "quick_settings_guard_v27"
        private const val KEY_BACKDOOR_GUARD = "backdoor_guard_v27"
        private const val KEY_GLOBAL_DAILY_LIMIT_MIN = "global_daily_limit_min_v29"
        private const val KEY_GLOBAL_DAILY_BONUS = "global_daily_bonus_v29"
        private const val KEY_PARENT_QUARANTINE_NEW = "parent_quarantine_new_v29"
        private const val KEY_BLOCKED_APP_CATEGORIES = "blocked_app_categories_v29"
        private const val KEY_MANDATORY_MSG_TEXT = "mandatory_msg_text_v29"
        private const val KEY_MANDATORY_MSG_SENT_AT = "mandatory_msg_sent_at_v29"
        private const val KEY_MANDATORY_MSG_ACK_AT = "mandatory_msg_ack_at_v29"
        private const val KEY_KIDSLOX_SCHEDULES = "kidslox_schedules_v34"
        private const val KEY_OEM_BATTERY_DONE = "oem_battery_done_v35"
    }
}
