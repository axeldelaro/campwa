package com.sentinelcam.app.control

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.UserManager
import android.provider.Settings
import com.sentinelcam.app.receiver.MdmAutoUpdater
import com.sentinelcam.app.receiver.SentinelDeviceAdminReceiver
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full Hardware & System Command Center Helper (v23):
 * - Real-time volumes (Media, Ring, Alarm) + Ringer mode (Normal / Vibrate / Silent)
 * - Screen brightness read & write (when WRITE_SETTINGS granted)
 * - Hardware telemetry (Storage, RAM, Battery Temp, Wi-Fi/Network)
 * - Complete installed user apps inventory (including sideloaded / non-Play-Store detection + install date)
 * - Remote app launch & parent-initiated uninstall trigger (with temporary Settings grace)
 */
object SystemControlHelper {

    fun canWriteSystemSettings(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(context)
    }

    private fun streamPct(am: AudioManager, stream: Int): Int {
        return try {
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val cur = am.getStreamVolume(stream).coerceIn(0, max)
            (cur * 100) / max
        } catch (_: Throwable) {
            0
        }
    }

    fun readSystemSnapshot(context: Context): JSONObject {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val musicPct = streamPct(am, AudioManager.STREAM_MUSIC)
        val ringPct = streamPct(am, AudioManager.STREAM_RING)
        val alarmPct = streamPct(am, AudioManager.STREAM_ALARM)
        val ringerMode = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }

        val brightnessPct = try {
            val raw = Settings.System.getInt(appCtx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            ((raw.coerceIn(0, 255) * 100) / 255)
        } catch (_: Throwable) {
            50
        }

        var freeStorageMb = 0L
        var totalStorageMb = 0L
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            freeStorageMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
            totalStorageMb = (stat.blockCountLong * stat.blockSizeLong) / (1024L * 1024L)
        } catch (_: Throwable) {
        }

        var freeRamMb = 0L
        var totalRamMb = 0L
        try {
            val actMgr = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            actMgr.getMemoryInfo(memInfo)
            freeRamMb = memInfo.availMem / (1024L * 1024L)
            totalRamMb = memInfo.totalMem / (1024L * 1024L)
        } catch (_: Throwable) {
        }

        var batteryTempC = 0.0
        try {
            val bat = appCtx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (tenths > 0) batteryTempC = tenths / 10.0
        } catch (_: Throwable) {
        }

        val wifiLabel = readWifiSummary(appCtx)
        val appsArr = readInstalledUserApps(appCtx)
        val mdmState = readMdmControlState(appCtx)

        return JSONObject().apply {
            put("volumeMusic", musicPct)
            put("volumeRing", ringPct)
            put("volumeAlarm", alarmPct)
            put("ringerMode", ringerMode)
            put("brightnessPct", brightnessPct)
            put("canWriteSettings", canWriteSystemSettings(appCtx))
            put("freeStorageMb", freeStorageMb)
            put("totalStorageMb", totalStorageMb)
            put("freeRamMb", freeRamMb)
            put("totalRamMb", totalRamMb)
            put("batteryTempC", batteryTempC)
            put("wifiSummary", wifiLabel)
            put("androidVersion", Build.VERSION.RELEASE ?: "?")
            put("model", "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim())
            put("mdmDeviceOwner", mdmState.optBoolean("deviceOwner", false))
            put("mdmLockWallpaper", mdmState.optBoolean("lockWallpaper", false))
            put("mdmLockLocation", mdmState.optBoolean("lockLocation", false))
            put("mdmMaxScreenTimeoutSec", mdmState.optInt("maxScreenTimeoutSec", 0))
            put("mdmLockDateTime", mdmState.optBoolean("lockDateTime", false))
            put("mdmBlockUnknownSources", mdmState.optBoolean("blockUnknownSources", false))
            put("mdmBlockInstallApps", mdmState.optBoolean("blockInstallApps", false))
            put("mdmBlockUninstallApps", mdmState.optBoolean("blockUninstallApps", false))
            put("mdmBlockSafeBoot", mdmState.optBoolean("blockSafeBoot", false))
            put("mdmBlockFactoryReset", mdmState.optBoolean("blockFactoryReset", false))
            put("mdmBlockUsbDebug", mdmState.optBoolean("blockUsbDebug", false))
            put("mdmBlockScreenshots", mdmState.optBoolean("blockScreenshots", false))
            put("mdmDisableCamera", mdmState.optBoolean("disableCamera", false))
            put("mdmBlockTethering", mdmState.optBoolean("blockTethering", false))
            put("mdmBlockMultiUser", mdmState.optBoolean("blockMultiUser", false))
            put("mdmBlockAppsControl", mdmState.optBoolean("blockAppsControl", false))
            put("mdmBlockVpnDns", mdmState.optBoolean("blockVpnDns", false))
            put("mdmBlockUsbMedia", mdmState.optBoolean("blockUsbMedia", false))
            put("mdmBlockAirplaneMode", mdmState.optBoolean("blockAirplaneMode", false))
            put("mdmDisableStatusBar", mdmState.optBoolean("disableStatusBar", false))
            put("mdmAlwaysOnVpn", mdmState.optBoolean("alwaysOnVpn", false))
            put("mdmMuteMic", mdmState.optBoolean("muteMic", false))
            put("mdmBlockVolume", mdmState.optBoolean("blockVolume", false))
            put("mdmBlockWifi", mdmState.optBoolean("blockWifi", false))
            put("mdmBlockBluetooth", mdmState.optBoolean("blockBluetooth", false))
            put("mdmBlockSms", mdmState.optBoolean("blockSms", false))
            put("mdmBlockCalls", mdmState.optBoolean("blockCalls", false))
            put("mdmBlockConfigMobile", mdmState.optBoolean("blockConfigMobile", false))
            put("mdmBlockDataRoaming", mdmState.optBoolean("blockDataRoaming", false))
            put("mdmBlockNfc", mdmState.optBoolean("blockNfc", false))
            put("mdmBlockShareLocation", mdmState.optBoolean("blockShareLocation", false))
            put("mdmBlockAutofill", mdmState.optBoolean("blockAutofill", false))
            put("mdmBlockCreateWindows", mdmState.optBoolean("blockCreateWindows", false))
            put("mdmBlockModifyAccounts", mdmState.optBoolean("blockModifyAccounts", false))
            put("mdmBlockConfigCredentials", mdmState.optBoolean("blockConfigCredentials", false))
            put("mdmBlockNetworkReset", mdmState.optBoolean("blockNetworkReset", false))
            put("mdmBlockConfigBrightness", mdmState.optBoolean("blockConfigBrightness", false))
            put("mdmBlockConfigScreenTimeout", mdmState.optBoolean("blockConfigScreenTimeout", false))
            put("mdmBlockAmbientDisplay", mdmState.optBoolean("blockAmbientDisplay", false))
            put("mdmBlockPrint", mdmState.optBoolean("blockPrint", false))
            put("mdmBlockContentCapture", mdmState.optBoolean("blockContentCapture", false))
            put("mdmMuteMasterVolume", mdmState.optBoolean("muteMasterVolume", false))
            put("mdmLockKeyguardCamera", mdmState.optBoolean("lockKeyguardCamera", false))
            put("mdmDisableKeyguard", mdmState.optBoolean("disableKeyguard", false))
            put("mdmKeepScreenOnPlugged", mdmState.optBoolean("keepScreenOnPlugged", false))
            put("mdmLockScreenMessage", mdmState.optString("lockScreenMessage", ""))
            put("mdmKioskPackage", mdmState.optString("kioskPackage", ""))
            put("otaStatus", MdmAutoUpdater.readOtaStatusJson(appCtx))
            put("shieldScore", computeShieldScore(appCtx, PortalPreferences(appCtx)))
            put("mdmSuspendMessage", getMdmSuspendMessage(appCtx))
            put("drivingSafety", DrivingSafetyController.readStateJson(appCtx))
            put("installedApps", appsArr)
        }
    }

    private fun readWifiSummary(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return "Hors ligne"
            val caps = cm.getNetworkCapabilities(net) ?: return "Connecté"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val ssid = wm?.connectionInfo?.ssid?.replace("\"", "")?.takeUnless {
                    it.isBlank() || it == "<unknown ssid>"
                }
                if (ssid != null) "Wi-Fi · $ssid" else "Wi-Fi actif"
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                "Données mobiles (4G/5G)"
            } else {
                "Réseau actif"
            }
        } catch (_: Throwable) {
            "Réseau actif"
        }
    }

    // #23: Event-driven in-memory cache for installed apps inventory (10x faster dashboard!)
    private val appCacheLock = Any()
    private val pkgReceiverRegistered = AtomicBoolean(false)
    @Volatile
    private var cachedAppsJsonStr: String? = null
    @Volatile
    private var cachedAppsAtMs: Long = 0L
    private const val APP_CACHE_MAX_AGE_MS = 10 * 60 * 1000L

    fun invalidateInstalledAppsCache() {
        synchronized(appCacheLock) {
            cachedAppsJsonStr = null
            cachedAppsAtMs = 0L
        }
    }

    private fun ensurePackageChangeReceiver(context: Context) {
        if (!pkgReceiverRegistered.compareAndSet(false, true)) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    invalidateInstalledAppsCache()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.applicationContext.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {
            pkgReceiverRegistered.set(false)
        }
    }

    private fun readInstalledUserApps(context: Context): JSONArray {
        ensurePackageChangeReceiver(context)
        val now = System.currentTimeMillis()
        synchronized(appCacheLock) {
            val cached = cachedAppsJsonStr
            if (cached != null && (now - cachedAppsAtMs) < APP_CACHE_MAX_AGE_MS) {
                try {
                    return JSONArray(cached)
                } catch (_: Throwable) {
                }
            }
        }

        val pm = context.packageManager
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = SentinelDeviceAdminReceiver.getComponentName(context)
        val isDo = try { dpm?.isDeviceOwnerApp(context.packageName) == true } catch (_: Throwable) { false }
        val hiddenTracked = getTrackedHiddenPackages(context)
        val suspendedTracked = getTrackedSuspendedPackages(context)
        val out = ArrayList<JSONObject>()
        try {
            val flags = if (isDo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                PackageManager.MATCH_UNINSTALLED_PACKAGES
            } else {
                0
            }
            val pkgs = pm.getInstalledPackages(flags)
            for (pi in pkgs) {
                val ai = pi.applicationInfo ?: continue
                val pkg = pi.packageName ?: continue
                if (pkg == context.packageName) continue
                val isMdmHidden = isDo && (try {
                    dpm?.isApplicationHidden(admin, pkg) == true
                } catch (_: Throwable) {
                    false
                } || hiddenTracked.contains(pkg))

                val isMdmSuspended = isDo && (try {
                    dpm?.isPackageSuspended(admin, pkg) == true
                } catch (_: Throwable) {
                    false
                } || suspendedTracked.contains(pkg))

                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val hasLauncher = pm.getLaunchIntentForPackage(pkg) != null

                // Include ALL user-installed apps, MDM-hidden apps, and key user-facing system apps
                if (!isMdmHidden && isSystem && !isUpdatedSystem && !hasLauncher) continue

                val label = try {
                    pm.getApplicationLabel(ai).toString().trim().ifEmpty { pkg }
                } catch (_: Throwable) {
                    pkg
                }

                val installer = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pm.getInstallSourceInfo(pkg).installingPackageName
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getInstallerPackageName(pkg)
                    }
                } catch (_: Throwable) {
                    null
                }

                val isPlayStore = installer == "com.android.vending" ||
                    installer == "com.sec.android.app.samsungapps" ||
                    installer == "com.xiaomi.mipicks" ||
                    installer == "com.huawei.appmarket"
                val sideloaded = !isSystem && !isPlayStore

                out.add(
                    JSONObject().apply {
                        put("packageName", pkg)
                        put("appName", label)
                        put("versionName", pi.versionName ?: "")
                        put("installedAt", pi.firstInstallTime)
                        put("updatedAt", pi.lastUpdateTime)
                        put("isSystem", isSystem)
                        put("sideloaded", sideloaded)
                        put("hasLauncher", hasLauncher)
                        put("mdmHidden", isMdmHidden)
                        put("mdmSuspended", isMdmSuspended)
                    }
                )
            }
        } catch (_: Throwable) {
        }

        // Show MDM-hidden, MDM-suspended, sideloaded, and most recently installed apps first!
        out.sortWith(
            compareByDescending<JSONObject> { it.optBoolean("mdmHidden") || it.optBoolean("mdmSuspended") }
                .thenByDescending { it.optBoolean("sideloaded") }
                .thenByDescending { !it.optBoolean("hasLauncher") && !it.optBoolean("isSystem") }
                .thenByDescending { it.optLong("installedAt") }
                .thenBy { it.optString("appName").lowercase(Locale.FRENCH) }
        )

        val arr = JSONArray()
        for (item in out.take(140)) arr.put(item)
        synchronized(appCacheLock) {
            cachedAppsJsonStr = arr.toString()
            cachedAppsAtMs = System.currentTimeMillis()
        }
        return arr
    }

    /* ==================== OFFICIAL ANDROID ENTERPRISE MDM CONTROLS (#2 & #17) ==================== */

    private const val MDM_PREFS_NAME = "sentinel_mdm_controls_v1"
    private const val KEY_MDM_HIDDEN_PKGS = "hidden_pkgs"
    private const val KEY_MDM_SUSPENDED_PKGS = "suspended_pkgs"
    private const val KEY_MDM_SUSPEND_MSG = "suspend_message"
    private const val KEY_MDM_STATUS_BAR_DISABLED = "status_bar_disabled"
    private const val KEY_MDM_KIOSK_PKG = "kiosk_pkg"
    private const val KEY_MDM_KEYGUARD_DISABLED = "keyguard_disabled"
    private const val KEY_MDM_MASTER_MUTED = "master_muted"
    private const val KEY_MDM_KEEP_SCREEN_ON = "keep_screen_on_plugged"
    private const val KEY_FREE_PAUSE_ACTIVE = "free_mode_mdm_paused_v32"
    private const val KEY_FREE_PAUSED_SUSPENDED = "free_mode_suspended_pkgs_v32"
    private const val KEY_FREE_PAUSED_HIDDEN = "free_mode_hidden_pkgs_v32"
    private const val KEY_FREE_PAUSED_RESTRICTIONS = "free_mode_restrictions_v32"
    private const val KEY_FREE_PAUSED_CAMERA = "free_mode_camera_v32"
    private const val KEY_FREE_PAUSED_STATUS_BAR = "free_mode_status_bar_v32"
    private const val KEY_FREE_PAUSED_SCREENSHOTS = "free_mode_screenshots_v32"
    private const val KEY_FREE_PAUSED_MASTER_MUTE = "free_mode_master_mute_v32"
    private const val KEY_FREE_PAUSED_KEYGUARD_FLAGS = "free_mode_keyguard_flags_v32"
    private const val KEY_FREE_PAUSED_KIOSK_PKG = "free_mode_kiosk_pkg_v32"

    /** User-facing MDM restrictions temporarily paused during timed Free Mode (anti-uninstall / anti-reset / anti-ADB / date-time remain 100% locked!). */
    private val FREE_MODE_PAUSABLE_RESTRICTIONS = listOf(
        UserManager.DISALLOW_UNMUTE_MICROPHONE,
        UserManager.DISALLOW_ADJUST_VOLUME,
        UserManager.DISALLOW_CONFIG_WIFI,
        UserManager.DISALLOW_BLUETOOTH,
        UserManager.DISALLOW_SMS,
        UserManager.DISALLOW_OUTGOING_CALLS,
        UserManager.DISALLOW_INSTALL_APPS,
        UserManager.DISALLOW_CREATE_WINDOWS,
        UserManager.DISALLOW_OUTGOING_BEAM
    )
    private val PROTECTED_SYSTEM_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer"
    )

    fun getTrackedHiddenPackages(context: Context): MutableSet<String> {
        val sp = context.applicationContext.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        return HashSet(sp.getStringSet(KEY_MDM_HIDDEN_PKGS, emptySet()) ?: emptySet())
    }

    private fun saveTrackedHiddenPackages(context: Context, set: Set<String>) {
        val sp = context.applicationContext.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().putStringSet(KEY_MDM_HIDDEN_PKGS, HashSet(set)).apply()
    }

    fun getTrackedSuspendedPackages(context: Context): MutableSet<String> {
        val sp = context.applicationContext.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        return HashSet(sp.getStringSet(KEY_MDM_SUSPENDED_PKGS, emptySet()) ?: emptySet())
    }

    private fun saveTrackedSuspendedPackages(context: Context, set: Set<String>) {
        val sp = context.applicationContext.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().putStringSet(KEY_MDM_SUSPENDED_PKGS, HashSet(set)).apply()
    }

    fun getMdmSuspendMessage(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_MDM_SUSPEND_MSG, "").orEmpty()
    }

    /**
     * #2 (List 1): Native OS-level App Suspension via DevicePolicyManager.setPackagesSuspended().
     * Greys out the app in Android launcher immediately (0% battery, zero bypass) and stores
     * the Parent's custom message (also displayed via short support message on Android 7+).
     */
    fun setMdmAppSuspended(
        context: Context,
        packageName: String,
        suspended: Boolean,
        customMessage: String? = null
    ): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        if (packageName.isBlank() || packageName == appCtx.packageName) {
            return Pair(false, "Impossible de suspendre AdminHub.")
        }
        if (PROTECTED_SYSTEM_PACKAGES.contains(packageName)) {
            return Pair(false, "Application système critique non suspendable.")
        }
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Disponible uniquement sur un appareil enrôlé par QR Code Appareil Géré (MDM).")
        }
        return try {
            val cleanMsg = customMessage?.trim()?.take(180)
            if (cleanMsg != null) {
                val sp = appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                sp.edit().putString(KEY_MDM_SUSPEND_MSG, cleanMsg).apply()
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        dpm.setShortSupportMessage(
                            admin,
                            if (cleanMsg.isNotEmpty()) cleanMsg else null
                        )
                    }
                } catch (_: Throwable) {
                }
            }

            val failed = dpm.setPackagesSuspended(admin, arrayOf(packageName), suspended)
            if (failed.isEmpty()) {
                val tracked = getTrackedSuspendedPackages(appCtx)
                if (suspended) tracked.add(packageName) else tracked.remove(packageName)
                saveTrackedSuspendedPackages(appCtx, tracked)
                invalidateInstalledAppsCache()
                Pair(
                    true,
                    if (suspended) "Application suspendue au niveau système." else "Application réactivée."
                )
            } else {
                Pair(false, "Android n’a pas pu suspendre cette application.")
            }
        } catch (t: Throwable) {
            Pair(false, "Suspension MDM impossible : ${t.message}")
        }
    }

    fun readMdmControlState(context: Context): JSONObject {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        val isDo = try { dpm?.isDeviceOwnerApp(appCtx.packageName) == true } catch (_: Throwable) { false }
        var lockWallpaper = false
        var lockLocation = false
        var lockDateTime = false
        var blockUnknownSources = false
        var blockInstallApps = false
        var blockUninstallApps = false
        var blockSafeBoot = false
        var blockFactoryReset = false
        var blockUsbDebug = false
        var blockScreenshots = false
        var disableCamera = false
        var blockTethering = false
        var blockMultiUser = false
        var blockAppsControl = false
        var blockVpnDns = false
        var blockUsbMedia = false
        var blockAirplaneMode = false
        var disableStatusBar = false
        var alwaysOnVpn = false
        var muteMic = false
        var blockVolume = false
        var blockWifi = false
        var blockBluetooth = false
        var blockSms = false
        var blockCalls = false
        var blockConfigMobile = false
        var blockDataRoaming = false
        var blockNfc = false
        var blockShareLocation = false
        var blockAutofill = false
        var blockCreateWindows = false
        var blockModifyAccounts = false
        var blockConfigCredentials = false
        var blockNetworkReset = false
        var blockConfigBrightness = false
        var blockConfigScreenTimeout = false
        var blockAmbientDisplay = false
        var blockPrint = false
        var blockContentCapture = false
        var muteMasterVolume = false
        var lockKeyguardCamera = false
        var disableKeyguard = false
        var keepScreenOnPlugged = false
        var lockScreenMessage = ""
        var kioskPackage = ""
        var maxLockSec = 0

        if (dpm != null && isDo) {
            val sp = appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
            disableStatusBar = sp.getBoolean(KEY_MDM_STATUS_BAR_DISABLED, false)
            disableKeyguard = sp.getBoolean(KEY_MDM_KEYGUARD_DISABLED, false)
            muteMasterVolume = sp.getBoolean(KEY_MDM_MASTER_MUTED, false)
            keepScreenOnPlugged = sp.getBoolean(KEY_MDM_KEEP_SCREEN_ON, false)
            kioskPackage = sp.getString(KEY_MDM_KIOSK_PKG, "").orEmpty()
            try {
                val r = dpm.getUserRestrictions(admin)
                lockWallpaper = r.getBoolean(UserManager.DISALLOW_SET_WALLPAPER, false)
                lockLocation = r.getBoolean(UserManager.DISALLOW_CONFIG_LOCATION, false)
                lockDateTime = r.getBoolean(UserManager.DISALLOW_CONFIG_DATE_TIME, false)
                blockUnknownSources = r.getBoolean(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, false)
                blockInstallApps = r.getBoolean(UserManager.DISALLOW_INSTALL_APPS, false)
                blockUninstallApps = r.getBoolean(UserManager.DISALLOW_UNINSTALL_APPS, false)
                blockSafeBoot = r.getBoolean(UserManager.DISALLOW_SAFE_BOOT, false)
                blockFactoryReset = r.getBoolean(UserManager.DISALLOW_FACTORY_RESET, false)
                blockUsbDebug = r.getBoolean(UserManager.DISALLOW_DEBUGGING_FEATURES, false)
                blockTethering = r.getBoolean(UserManager.DISALLOW_CONFIG_TETHERING, false)
                blockMultiUser = r.getBoolean(UserManager.DISALLOW_ADD_USER, false)
                blockAppsControl = r.getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)
                blockVpnDns = r.getBoolean(UserManager.DISALLOW_CONFIG_VPN, false)
                blockUsbMedia = r.getBoolean(UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA, false)
                blockAirplaneMode = r.getBoolean("no_airplane_mode", false)
                muteMic = r.getBoolean(UserManager.DISALLOW_UNMUTE_MICROPHONE, false)
                blockVolume = r.getBoolean(UserManager.DISALLOW_ADJUST_VOLUME, false)
                blockWifi = r.getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                blockBluetooth = r.getBoolean(UserManager.DISALLOW_BLUETOOTH, false)
                blockSms = r.getBoolean(UserManager.DISALLOW_SMS, false)
                blockCalls = r.getBoolean(UserManager.DISALLOW_OUTGOING_CALLS, false)
                blockConfigMobile = r.getBoolean(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, false)
                blockDataRoaming = r.getBoolean(UserManager.DISALLOW_DATA_ROAMING, false)
                blockNfc = r.getBoolean(UserManager.DISALLOW_OUTGOING_BEAM, false)
                blockShareLocation = r.getBoolean(UserManager.DISALLOW_SHARE_LOCATION, false)
                blockAutofill = r.getBoolean("no_autofill", false)
                blockCreateWindows = r.getBoolean(UserManager.DISALLOW_CREATE_WINDOWS, false)
                blockModifyAccounts = r.getBoolean(UserManager.DISALLOW_MODIFY_ACCOUNTS, false)
                blockConfigCredentials = r.getBoolean(UserManager.DISALLOW_CONFIG_CREDENTIALS, false)
                blockNetworkReset = r.getBoolean("no_network_reset", false)
                blockConfigBrightness = r.getBoolean("no_config_brightness", false)
                blockConfigScreenTimeout = r.getBoolean("no_config_screen_timeout", false)
                blockAmbientDisplay = r.getBoolean("no_ambient_display", false)
                blockPrint = r.getBoolean("no_printing", false)
                blockContentCapture = r.getBoolean("no_content_capture", false)
            } catch (_: Throwable) {
            }
            try { blockScreenshots = dpm.getScreenCaptureDisabled(admin) } catch (_: Throwable) {}
            try { disableCamera = dpm.getCameraDisabled(admin) } catch (_: Throwable) {}
            try {
                val kf = dpm.getKeyguardDisabledFeatures(admin)
                lockKeyguardCamera = (kf and DevicePolicyManager.KEYGUARD_DISABLE_SECURE_CAMERA) != 0
            } catch (_: Throwable) {}
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    lockScreenMessage = dpm.getDeviceOwnerLockScreenInfo()?.toString().orEmpty()
                }
            } catch (_: Throwable) {}
            try {
                val stayOn = Settings.Global.getInt(appCtx.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
                keepScreenOnPlugged = stayOn > 0
            } catch (_: Throwable) {}
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    alwaysOnVpn = dpm.getAlwaysOnVpnPackage(admin) == appCtx.packageName
                }
            } catch (_: Throwable) {}
            try {
                val ms = dpm.getMaximumTimeToLock(admin)
                maxLockSec = if (ms > 0L) (ms / 1000L).toInt() else 0
            } catch (_: Throwable) {
            }
        }

        return JSONObject().apply {
            put("deviceOwner", isDo)
            put("lockWallpaper", lockWallpaper)
            put("lockLocation", lockLocation)
            put("lockDateTime", lockDateTime)
            put("blockUnknownSources", blockUnknownSources)
            put("blockInstallApps", blockInstallApps)
            put("blockUninstallApps", blockUninstallApps)
            put("blockSafeBoot", blockSafeBoot)
            put("blockFactoryReset", blockFactoryReset)
            put("blockUsbDebug", blockUsbDebug)
            put("blockScreenshots", blockScreenshots)
            put("disableCamera", disableCamera)
            put("blockTethering", blockTethering)
            put("blockMultiUser", blockMultiUser)
            put("blockAppsControl", blockAppsControl)
            put("blockVpnDns", blockVpnDns)
            put("blockUsbMedia", blockUsbMedia)
            put("blockAirplaneMode", blockAirplaneMode)
            put("disableStatusBar", disableStatusBar)
            put("alwaysOnVpn", alwaysOnVpn)
            put("muteMic", muteMic)
            put("blockVolume", blockVolume)
            put("blockWifi", blockWifi)
            put("blockBluetooth", blockBluetooth)
            put("blockSms", blockSms)
            put("blockCalls", blockCalls)
            put("blockConfigMobile", blockConfigMobile)
            put("blockDataRoaming", blockDataRoaming)
            put("blockNfc", blockNfc)
            put("blockShareLocation", blockShareLocation)
            put("blockAutofill", blockAutofill)
            put("blockCreateWindows", blockCreateWindows)
            put("blockModifyAccounts", blockModifyAccounts)
            put("blockConfigCredentials", blockConfigCredentials)
            put("blockNetworkReset", blockNetworkReset)
            put("blockConfigBrightness", blockConfigBrightness)
            put("blockConfigScreenTimeout", blockConfigScreenTimeout)
            put("blockAmbientDisplay", blockAmbientDisplay)
            put("blockPrint", blockPrint)
            put("blockContentCapture", blockContentCapture)
            put("muteMasterVolume", muteMasterVolume)
            put("lockKeyguardCamera", lockKeyguardCamera)
            put("disableKeyguard", disableKeyguard)
            put("keepScreenOnPlugged", keepScreenOnPlugged)
            put("lockScreenMessage", lockScreenMessage)
            put("kioskPackage", kioskPackage)
            put("maxScreenTimeoutSec", maxLockSec)
        }
    }

    /**
     * #2: Temporarily hide or unhide a third-party app via official DevicePolicyManager.setApplicationHidden().
     * Strictly forbids hiding SentinelCam itself or core Android system packages.
     */
    fun setMdmAppHidden(context: Context, packageName: String, hidden: Boolean): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        if (packageName.isBlank() || packageName == appCtx.packageName) {
            return Pair(false, "Impossible de masquer AdminHub (l’application d’administration reste toujours visible).")
        }
        if (PROTECTED_SYSTEM_PACKAGES.contains(packageName)) {
            return Pair(false, "Application système critique non masquable.")
        }
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Disponible uniquement sur un appareil enrôlé par QR Code Appareil Géré (MDM).")
        }
        return try {
            val ok = dpm.setApplicationHidden(admin, packageName, hidden)
            if (ok) {
                val tracked = getTrackedHiddenPackages(appCtx)
                if (hidden) tracked.add(packageName) else tracked.remove(packageName)
                saveTrackedHiddenPackages(appCtx, tracked)
                invalidateInstalledAppsCache()
                Pair(true, if (hidden) "Application masquée temporairement." else "Application réaffichée sur l’appareil.")
            } else {
                Pair(false, "Android a refusé le masquage de cette application.")
            }
        } catch (t: Throwable) {
            Pair(false, "Action MDM impossible : ${t.message}")
        }
    }

    /**
     * #17 + Full Official Android Enterprise MDM Admin Restrictions & Hardware Policies.
     */
    fun setMdmRestriction(context: Context, target: String, enabled: Boolean): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Disponible uniquement sur un appareil enrôlé par QR Code Appareil Géré (MDM).")
        }
        return try {
            when (target) {
                "screenshots" -> {
                    dpm.setScreenCaptureDisabled(admin, enabled)
                    return Pair(true, "Blocage captures d’écran ${if (enabled) "activé" else "désactivé"}.")
                }
                "camera" -> {
                    dpm.setCameraDisabled(admin, enabled)
                    val actual = try { dpm.getCameraDisabled(admin) } catch (_: Throwable) { enabled }
                    return if (actual == enabled) {
                        Pair(true, "Caméra système ${if (enabled) "désactivée" else "réactivée"} (MDM).")
                    } else {
                        Pair(false, "Android n’a pas appliqué le verrouillage caméra (vérifiez la version AdminHub sur l’appareil).")
                    }
                }
                "mute_master_volume" -> {
                    dpm.setMasterVolumeMuted(admin, enabled)
                    appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_MDM_MASTER_MUTED, enabled).apply()
                    return Pair(true, "Coupure son global (muet forcé) ${if (enabled) "activée" else "désactivée"}.")
                }
                "lock_keyguard_camera" -> {
                    val flags = if (enabled) {
                        DevicePolicyManager.KEYGUARD_DISABLE_SECURE_CAMERA or
                            DevicePolicyManager.KEYGUARD_DISABLE_TRUST_AGENTS or
                            DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS
                    } else {
                        DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE
                    }
                    dpm.setKeyguardDisabledFeatures(admin, flags)
                    return Pair(true, "Verrouillage caméra & notifications écran verrouillé ${if (enabled) "activé" else "désactivé"}.")
                }
                "disable_keyguard" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val ok = dpm.setKeyguardDisabled(admin, enabled)
                        appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putBoolean(KEY_MDM_KEYGUARD_DISABLED, enabled && ok).apply()
                        return Pair(ok, if (ok) "Écran de verrouillage ${if (enabled) "désactivé" else "réactivé"}." else "Action refusée (un code PIN/schéma est actif sur l’appareil).")
                    }
                    return Pair(false, "Nécessite Android 6.0+.")
                }
                "keep_screen_on_plugged" -> {
                    @Suppress("DEPRECATION")
                    dpm.setGlobalSetting(
                        admin,
                        Settings.Global.STAY_ON_WHILE_PLUGGED_IN,
                        if (enabled) "7" else "0"
                    )
                    appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_MDM_KEEP_SCREEN_ON, enabled).apply()
                    return Pair(true, "Maintien écran allumé en charge ${if (enabled) "activé" else "désactivé"}.")
                }
                "usb_debug" -> {
                    if (enabled) {
                        dpm.addUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
                        dpm.addUserRestriction(admin, UserManager.DISALLOW_USB_FILE_TRANSFER)
                    } else {
                        dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
                        dpm.clearUserRestriction(admin, UserManager.DISALLOW_USB_FILE_TRANSFER)
                    }
                    return Pair(true, "Verrouillage USB / PC ${if (enabled) "activé" else "désactivé"}.")
                }
                "date_time" -> {
                    if (enabled) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try { dpm.setAutoTimeEnabled(admin, true) } catch (_: Throwable) {}
                        }
                        dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
                    } else {
                        dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
                    }
                    return Pair(true, "Verrouillage date & heure ${if (enabled) "activé" else "désactivé"}.")
                }
                // #2: Block Guest, Second Space, Work Profile, Clone Profile & Android 15 Private Space!
                "multi_user" -> {
                    val keys = listOf(
                        UserManager.DISALLOW_ADD_USER,
                        UserManager.DISALLOW_ADD_MANAGED_PROFILE,
                        UserManager.DISALLOW_USER_SWITCH,
                        UserManager.DISALLOW_MODIFY_ACCOUNTS,
                        "no_add_clone_profile",
                        "no_add_private_profile"
                    )
                    for (k in keys) {
                        try {
                            if (enabled) dpm.addUserRestriction(admin, k) else dpm.clearUserRestriction(admin, k)
                        } catch (_: Throwable) {}
                    }
                    return Pair(true, "Blocage Espaces secondaires / Invité / Privé ${if (enabled) "activé" else "désactivé"}.")
                }
                // #3: Block Force-Stop & Clear Data at OS kernel level!
                "apps_control" -> {
                    if (enabled) dpm.addUserRestriction(admin, UserManager.DISALLOW_APPS_CONTROL)
                    else dpm.clearUserRestriction(admin, UserManager.DISALLOW_APPS_CONTROL)
                    return Pair(true, "Blocage Forcer l’arrêt & Effacer données ${if (enabled) "activé" else "désactivé"}.")
                }
                // #3: Block VPN & Private DNS tampering!
                "vpn_dns" -> {
                    val keys = listOf(UserManager.DISALLOW_CONFIG_VPN, "no_config_private_dns")
                    for (k in keys) {
                        try {
                            if (enabled) dpm.addUserRestriction(admin, k) else dpm.clearUserRestriction(admin, k)
                        } catch (_: Throwable) {}
                    }
                    return Pair(true, "Verrouillage VPN & DNS privé ${if (enabled) "activé" else "désactivé"}.")
                }
                // #3: Block USB OTG / SD media & Bluetooth file sharing!
                "usb_media" -> {
                    val keys = listOf(UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA, UserManager.DISALLOW_BLUETOOTH_SHARING)
                    for (k in keys) {
                        try {
                            if (enabled) dpm.addUserRestriction(admin, k) else dpm.clearUserRestriction(admin, k)
                        } catch (_: Throwable) {}
                    }
                    return Pair(true, "Blocage USB OTG / SD & Partage Bluetooth ${if (enabled) "activé" else "désactivé"}.")
                }
                // #3: Block Airplane Mode!
                "airplane_mode" -> {
                    try {
                        if (enabled) dpm.addUserRestriction(admin, "no_airplane_mode")
                        else dpm.clearUserRestriction(admin, "no_airplane_mode")
                    } catch (_: Throwable) {}
                    return Pair(true, "Blocage Mode Avion ${if (enabled) "activé" else "désactivé"}.")
                }
                // v29: Disable Notification Shade / Quick Settings Pull-Down at OS kernel level
                "status_bar" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        dpm.setStatusBarDisabled(admin, enabled)
                        appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putBoolean(KEY_MDM_STATUS_BAR_DISABLED, enabled).apply()
                        return Pair(true, "Verrouillage barre d’état & tuiles ${if (enabled) "activé" else "désactivé"}.")
                    }
                    return Pair(false, "Nécessite Android 6.0+.")
                }
                // v29: Lock SentinelCam DNS Firewall as Always-On Managed VPN
                "always_on_vpn" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                        return Pair(false, "Nécessite Android 7.0+.")
                    }
                    return try {
                        if (enabled) {
                            val sc = com.sentinelcam.app.selfcontrol.SelfControlStore(appCtx)
                            sc.dnsVpnEnabled = true
                            dpm.setAlwaysOnVpnPackage(admin, appCtx.packageName, false)
                            try {
                                com.sentinelcam.app.vpn.SentinelDnsVpnService.reloadRules(appCtx)
                            } catch (_: Throwable) {}
                            Pair(true, "Pare-feu DNS VPN verrouillé en Always-On (impossible à couper).")
                        } else {
                            dpm.setAlwaysOnVpnPackage(admin, null, false)
                            Pair(true, "Verrou Always-On VPN retiré.")
                        }
                    } catch (t: Throwable) {
                        Pair(false, "Impossible de configurer Always-On VPN : ${t.message}")
                    }
                }
            }

            val (restrictionKey, label) = when (target) {
                "wallpaper" -> UserManager.DISALLOW_SET_WALLPAPER to "Verrouillage du fond d’écran"
                "location" -> UserManager.DISALLOW_CONFIG_LOCATION to "Verrouillage de la localisation"
                "unknown_sources" -> UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES to "Blocage APK externes"
                "install_apps" -> UserManager.DISALLOW_INSTALL_APPS to "Blocage nouvelles installations"
                "uninstall_apps" -> UserManager.DISALLOW_UNINSTALL_APPS to "Blocage désinstallations"
                "safe_boot" -> UserManager.DISALLOW_SAFE_BOOT to "Blocage mode sans échec"
                "factory_reset" -> UserManager.DISALLOW_FACTORY_RESET to "Blocage réinitialisation paramètres"
                "tethering" -> UserManager.DISALLOW_CONFIG_TETHERING to "Blocage partage de connexion"
                "mute_mic" -> UserManager.DISALLOW_UNMUTE_MICROPHONE to "Coupure micro système"
                "block_volume" -> UserManager.DISALLOW_ADJUST_VOLUME to "Verrouillage boutons volume"
                "block_wifi" -> UserManager.DISALLOW_CONFIG_WIFI to "Verrouillage réglages Wi-Fi"
                "block_bluetooth" -> UserManager.DISALLOW_BLUETOOTH to "Désactivation Bluetooth"
                "block_sms" -> UserManager.DISALLOW_SMS to "Blocage SMS"
                "block_calls" -> UserManager.DISALLOW_OUTGOING_CALLS to "Blocage appels sortants"
                "block_config_mobile" -> UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS to "Verrouillage réseaux mobiles (APN/SIM)"
                "block_data_roaming" -> UserManager.DISALLOW_DATA_ROAMING to "Blocage itinérance données (roaming)"
                "block_nfc" -> UserManager.DISALLOW_OUTGOING_BEAM to "Blocage partage NFC"
                "block_share_location" -> UserManager.DISALLOW_SHARE_LOCATION to "Blocage partage position tiers"
                "block_autofill" -> "no_autofill" to "Désactivation saisie automatique"
                "block_create_windows" -> UserManager.DISALLOW_CREATE_WINDOWS to "Blocage fenêtres flottantes / superpositions"
                "block_modify_accounts" -> UserManager.DISALLOW_MODIFY_ACCOUNTS to "Verrouillage ajout/suppression comptes"
                "block_config_credentials" -> UserManager.DISALLOW_CONFIG_CREDENTIALS to "Verrouillage certificats & identifiants"
                "block_network_reset" -> "no_network_reset" to "Blocage réinitialisation réseau"
                "block_config_brightness" -> "no_config_brightness" to "Verrouillage réglage luminosité"
                "block_config_screen_timeout" -> "no_config_screen_timeout" to "Verrouillage délai mise en veille"
                "block_ambient_display" -> "no_ambient_display" to "Désactivation écran Always-On / ambiant"
                "block_print" -> "no_printing" to "Blocage impression"
                "block_content_capture" -> "no_content_capture" to "Blocage capture intelligente contenu"
                else -> return Pair(false, "Restriction inconnue.")
            }
            if (enabled) {
                dpm.addUserRestriction(admin, restrictionKey)
            } else {
                dpm.clearUserRestriction(admin, restrictionKey)
            }
            Pair(true, "$label ${if (enabled) "activé" else "désactivé"}.")
        } catch (t: Throwable) {
            Pair(false, "Erreur MDM : ${t.message}")
        }
    }

    fun mdmRebootDevice(context: Context): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Disponible uniquement en mode Appareil Géré (MDM).")
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                dpm.reboot(admin)
                Pair(true, "Redémarrage à distance lancé.")
            } else {
                Pair(false, "Nécessite Android 7.0+.")
            }
        } catch (t: Throwable) {
            Pair(false, "Redémarrage impossible : ${t.message}")
        }
    }

    /** v29: Force-stop a running third-party application cleanly. */
    fun mdmForceStopApp(context: Context, packageName: String): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        if (packageName.isBlank() || packageName == appCtx.packageName || PROTECTED_SYSTEM_PACKAGES.contains(packageName)) {
            return Pair(false, "Application non éligible à la fermeture forcée.")
        }
        return try {
            val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.killBackgroundProcesses(packageName)
            val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
            if (dpm != null && dpm.isDeviceOwnerApp(appCtx.packageName) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val alreadySuspended = try { dpm.isPackageSuspended(admin, packageName) } catch (_: Throwable) { false }
                if (!alreadySuspended) {
                    // Brief OS suspend/unsuspend immediately terminates active foreground processes cleanly
                    dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
                    Thread.sleep(150L)
                    dpm.setPackagesSuspended(admin, arrayOf(packageName), false)
                }
            }
            if (SentinelAccessibilityService.lastWindowPackage == packageName) {
                SentinelAccessibilityService.requestPressHome()
            }
            Pair(true, "Application fermée immédiatement.")
        } catch (t: Throwable) {
            Pair(false, "Fermeture impossible : ${t.message}")
        }
    }

    /** v29: Single-App Kiosk Mode (OS Lock Task) — locks device to 1 approved app (or pass empty string to exit). */
    fun mdmSetKioskApp(context: Context, packageName: String): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Mode Appareil Géré (MDM) requis pour le Mode Kiosque.")
        }
        val cleanPkg = packageName.trim()
        val sp = appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        if (cleanPkg.isEmpty()) {
            return try {
                dpm.setLockTaskPackages(admin, emptyArray())
                sp.edit().putString(KEY_MDM_KIOSK_PKG, "").apply()
                Pair(true, "Mode Kiosque désactivé — téléphone déverrouillé.")
            } catch (t: Throwable) {
                Pair(false, "Erreur sortie Kiosque : ${t.message}")
            }
        }
        if (cleanPkg == appCtx.packageName || PROTECTED_SYSTEM_PACKAGES.contains(cleanPkg)) {
            return Pair(false, "Application non compatible avec le mode Kiosque.")
        }
        return try {
            val launch = appCtx.packageManager.getLaunchIntentForPackage(cleanPkg)
                ?: return Pair(false, "Cette application ne dispose pas d’écran principal.")
            dpm.setLockTaskPackages(admin, arrayOf(appCtx.packageName, cleanPkg))
            sp.edit().putString(KEY_MDM_KIOSK_PKG, cleanPkg).apply()
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val opts = ActivityOptions.makeBasic().setLockTaskEnabled(true)
                appCtx.startActivity(launch, opts.toBundle())
            } else {
                appCtx.startActivity(launch)
            }
            Pair(true, "Mode Kiosque activé sur l’application sélectionnée.")
        } catch (t: Throwable) {
            Pair(false, "Activation Kiosque refusée : ${t.message}")
        }
    }

    /** v29: Configure Managed Device Owner Automatic Update & Enforced Post-Update Reboot Policy. */
    fun mdmSetOtaPolicy(context: Context, autoOtaEnabled: Boolean, forceRebootOnUpdate: Boolean): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        MdmAutoUpdater.setAutoOtaEnabled(appCtx, autoOtaEnabled)
        MdmAutoUpdater.setForceRebootEnabled(appCtx, forceRebootOnUpdate)
        val summary = buildString {
            append(if (autoOtaEnabled) "Mises à jour auto MDM activées" else "Mises à jour auto MDM désactivées")
            append(" · ")
            append(if (forceRebootOnUpdate) "redémarrage imposé actif." else "sans redémarrage auto.")
        }
        return Pair(true, summary)
    }

    /** v29: Trigger immediate GitHub Release check or silent MDM install + forced reboot. */
    fun mdmCheckOrInstallOta(context: Context, installIfAvailable: Boolean, forceInstall: Boolean): Pair<Boolean, String?> {
        val (ok, msg) = MdmAutoUpdater.checkAndUpdateSync(
            context = context.applicationContext,
            trigger = if (installIfAvailable) "parent_force" else "parent_check",
            installIfAvailable = installIfAvailable,
            forceInstall = forceInstall
        )
        return Pair(ok, msg)
    }

    /** v31: Set custom Device Owner lock-screen disclosure banner (e.g. "Appareil géré par l’administrateur"). */
    fun mdmSetLockScreenMessage(context: Context, rawMessage: String): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Mode Appareil Géré (MDM) requis.")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return Pair(false, "Nécessite Android 7.0+.")
        }
        return try {
            val clean = rawMessage.trim().take(160)
            dpm.setDeviceOwnerLockScreenInfo(admin, clean.ifEmpty { null })
            Pair(
                true,
                if (clean.isEmpty()) "Message écran de verrouillage retiré."
                else "Message écran de verrouillage mis à jour."
            )
        } catch (t: Throwable) {
            Pair(false, "Modification refusée : ${t.message}")
        }
    }

    /** v31: Clear a third-party app's local storage/data cleanly via official Android Enterprise API (API 28+). */
    fun mdmClearAppData(context: Context, packageName: String): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val pkg = packageName.trim()
        if (pkg.isBlank() || pkg == appCtx.packageName || PROTECTED_SYSTEM_PACKAGES.contains(pkg)) {
            return Pair(false, "Application protégée non éligible.")
        }
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Mode Appareil Géré (MDM) requis.")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return Pair(false, "Nécessite Android 9.0+.")
        }
        return try {
            dpm.clearApplicationUserData(admin, pkg, { it.run() }) { _, _ -> }
            Pair(true, "Effacement des données de l’application déclenché.")
        } catch (t: Throwable) {
            Pair(false, "Effacement impossible : ${t.message}")
        }
    }

    fun mdmLockNow(context: Context): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isAdminActive(admin)) {
            return Pair(false, "Administration de l’appareil non activée.")
        }
        return try {
            dpm.lockNow()
            Pair(true, "Écran verrouillé instantanément.")
        } catch (t: Throwable) {
            Pair(false, "Verrouillage impossible : ${t.message}")
        }
    }

    /**
     * #17: Set maximum screen lock timeout (seconds; 0 = unlimited).
     */
    fun setMdmMaxScreenTimeout(context: Context, seconds: Int): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Disponible uniquement sur un appareil enrôlé par QR Code Appareil Géré (MDM).")
        }
        val clampedSec = if (seconds <= 0) 0 else seconds.coerceIn(15, 600)
        return try {
            dpm.setMaximumTimeToLock(admin, clampedSec.toLong() * 1000L)
            val msg = if (clampedSec == 0) {
                "Délai maximal de mise en veille retiré."
            } else {
                "Mise en veille automatique plafonnée à ${clampedSec} s."
            }
            Pair(true, msg)
        } catch (t: Throwable) {
            Pair(false, "Réglage mise en veille refusé : ${t.message}")
        }
    }

    fun clearAllMdmControlsOnUnpair(context: Context) {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) return

        // Restore all temporarily hidden third-party apps
        val tracked = getTrackedHiddenPackages(appCtx)
        for (pkg in tracked) {
            try {
                dpm.setApplicationHidden(admin, pkg, false)
            } catch (_: Throwable) {
            }
        }
        saveTrackedHiddenPackages(appCtx, emptySet())

        // Unsuspend all manually suspended apps + disengage Mode Trajet
        val suspended = getTrackedSuspendedPackages(appCtx)
        if (suspended.isNotEmpty()) {
            try {
                dpm.setPackagesSuspended(admin, suspended.toTypedArray(), false)
            } catch (_: Throwable) {
            }
        }
        saveTrackedSuspendedPackages(appCtx, emptySet())
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                dpm.setShortSupportMessage(admin, null)
            }
        } catch (_: Throwable) {
        }
        DrivingSafetyController.disengageAndResetOnUnpair(appCtx)

        // Release ALL MDM locks cleanly on unpair
        val allRestrictions = listOf(
            UserManager.DISALLOW_SET_WALLPAPER,
            UserManager.DISALLOW_CONFIG_LOCATION,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_INSTALL_APPS,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_USB_FILE_TRANSFER,
            UserManager.DISALLOW_CONFIG_TETHERING,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_ADD_MANAGED_PROFILE,
            UserManager.DISALLOW_USER_SWITCH,
            UserManager.DISALLOW_MODIFY_ACCOUNTS,
            "no_add_clone_profile",
            "no_add_private_profile",
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_CONFIG_VPN,
            "no_config_private_dns",
            UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
            UserManager.DISALLOW_BLUETOOTH_SHARING,
            "no_airplane_mode",
            UserManager.DISALLOW_UNMUTE_MICROPHONE,
            UserManager.DISALLOW_ADJUST_VOLUME,
            UserManager.DISALLOW_CONFIG_WIFI,
            UserManager.DISALLOW_BLUETOOTH,
            UserManager.DISALLOW_SMS,
            UserManager.DISALLOW_OUTGOING_CALLS,
            UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
            UserManager.DISALLOW_DATA_ROAMING,
            UserManager.DISALLOW_OUTGOING_BEAM,
            UserManager.DISALLOW_SHARE_LOCATION,
            "no_autofill",
            UserManager.DISALLOW_CREATE_WINDOWS,
            UserManager.DISALLOW_CONFIG_CREDENTIALS,
            "no_network_reset",
            "no_config_brightness",
            "no_config_screen_timeout",
            "no_ambient_display",
            "no_printing",
            "no_content_capture"
        )
        for (key in allRestrictions) {
            try { dpm.clearUserRestriction(admin, key) } catch (_: Throwable) {}
        }
        try { dpm.setScreenCaptureDisabled(admin, false) } catch (_: Throwable) {}
        try { dpm.setCameraDisabled(admin, false) } catch (_: Throwable) {}
        try { dpm.setMasterVolumeMuted(admin, false) } catch (_: Throwable) {}
        try { dpm.setKeyguardDisabledFeatures(admin, DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE) } catch (_: Throwable) {}
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) dpm.setKeyguardDisabled(admin, false) } catch (_: Throwable) {}
        try {
            @Suppress("DEPRECATION")
            dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, "0")
        } catch (_: Throwable) {}
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) dpm.setDeviceOwnerLockScreenInfo(admin, null) } catch (_: Throwable) {}
        try { dpm.setMaximumTimeToLock(admin, 0L) } catch (_: Throwable) {}
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) dpm.setStatusBarDisabled(admin, false) } catch (_: Throwable) {}
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) dpm.setAlwaysOnVpnPackage(admin, null, false) } catch (_: Throwable) {}
        try { dpm.setLockTaskPackages(admin, emptyArray()) } catch (_: Throwable) {}
        try {
            appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MDM_STATUS_BAR_DISABLED, false)
                .putBoolean(KEY_MDM_KEYGUARD_DISABLED, false)
                .putBoolean(KEY_MDM_MASTER_MUTED, false)
                .putBoolean(KEY_MDM_KEEP_SCREEN_ON, false)
                .putString(KEY_MDM_KIOSK_PKG, "")
                .putBoolean(KEY_FREE_PAUSE_ACTIVE, false)
                .remove(KEY_FREE_PAUSED_SUSPENDED)
                .remove(KEY_FREE_PAUSED_HIDDEN)
                .remove(KEY_FREE_PAUSED_RESTRICTIONS)
                .putBoolean(KEY_FREE_PAUSED_CAMERA, false)
                .putBoolean(KEY_FREE_PAUSED_STATUS_BAR, false)
                .putBoolean(KEY_FREE_PAUSED_SCREENSHOTS, false)
                .putBoolean(KEY_FREE_PAUSED_MASTER_MUTE, false)
                .putInt(KEY_FREE_PAUSED_KEYGUARD_FLAGS, 0)
                .putString(KEY_FREE_PAUSED_KIOSK_PKG, "")
                .apply()
        } catch (_: Throwable) {}
        invalidateInstalledAppsCache()
    }

    /** Returns true if user-facing MDM restrictions are currently paused for timed Free Mode. */
    fun hasPausedMdmForFreeMode(context: Context): Boolean {
        return try {
            context.applicationContext
                .getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_FREE_PAUSE_ACTIVE, false)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Temporarily lifts user-facing MDM locks (suspended/hidden apps, camera, status bar, volume, Wi-Fi/BT/SMS/calls,
     * kiosk, install_apps) during Free Mode while STRICTLY preserving anti-uninstall, anti-reset, anti-ADB,
     * multi-user, apps_control, VPN/DNS lock, and date/time tamper protections!
     */
    fun suspendMdmForFreeMode(context: Context) {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!try { dpm.isDeviceOwnerApp(appCtx.packageName) } catch (_: Throwable) { false }) return

        val sp = appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        if (sp.getBoolean(KEY_FREE_PAUSE_ACTIVE, false)) {
            // Already paused (e.g. extending free mode duration): keep original snapshot intact!
            return
        }

        val pausedSuspended = HashSet<String>()
        val trackedSusp = getTrackedSuspendedPackages(appCtx)
        for (pkg in trackedSusp) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    dpm.setPackagesSuspended(admin, arrayOf(pkg), false)
                    pausedSuspended.add(pkg)
                }
            } catch (_: Throwable) {}
        }

        val pausedHidden = HashSet<String>()
        val trackedHid = getTrackedHiddenPackages(appCtx)
        for (pkg in trackedHid) {
            try {
                if (dpm.setApplicationHidden(admin, pkg, false)) {
                    pausedHidden.add(pkg)
                }
            } catch (_: Throwable) {}
        }

        val pausedRestrictions = HashSet<String>()
        try {
            val cur = dpm.getUserRestrictions(admin)
            for (key in FREE_MODE_PAUSABLE_RESTRICTIONS) {
                if (cur.getBoolean(key, false)) {
                    try {
                        dpm.clearUserRestriction(admin, key)
                        pausedRestrictions.add(key)
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}

        val wasCamDisabled = try { dpm.getCameraDisabled(admin) } catch (_: Throwable) { false }
        if (wasCamDisabled) {
            try { dpm.setCameraDisabled(admin, false) } catch (_: Throwable) {}
        }

        val wasStatusBarDisabled = sp.getBoolean(KEY_MDM_STATUS_BAR_DISABLED, false)
        if (wasStatusBarDisabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try { dpm.setStatusBarDisabled(admin, false) } catch (_: Throwable) {}
        }

        val wasScreenshotsDisabled = try { dpm.getScreenCaptureDisabled(admin) } catch (_: Throwable) { false }
        if (wasScreenshotsDisabled) {
            try { dpm.setScreenCaptureDisabled(admin, false) } catch (_: Throwable) {}
        }

        val wasMasterMuted = sp.getBoolean(KEY_MDM_MASTER_MUTED, false)
        if (wasMasterMuted) {
            try { dpm.setMasterVolumeMuted(admin, false) } catch (_: Throwable) {}
        }

        val prevKeyguardFlags = try { dpm.getKeyguardDisabledFeatures(admin) } catch (_: Throwable) { 0 }
        if (prevKeyguardFlags != DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE) {
            try { dpm.setKeyguardDisabledFeatures(admin, DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE) } catch (_: Throwable) {}
        }

        val prevKioskPkg = sp.getString(KEY_MDM_KIOSK_PKG, "").orEmpty()
        if (prevKioskPkg.isNotEmpty()) {
            try { dpm.setLockTaskPackages(admin, emptyArray()) } catch (_: Throwable) {}
        }

        sp.edit()
            .putBoolean(KEY_FREE_PAUSE_ACTIVE, true)
            .putStringSet(KEY_FREE_PAUSED_SUSPENDED, pausedSuspended)
            .putStringSet(KEY_FREE_PAUSED_HIDDEN, pausedHidden)
            .putStringSet(KEY_FREE_PAUSED_RESTRICTIONS, pausedRestrictions)
            .putBoolean(KEY_FREE_PAUSED_CAMERA, wasCamDisabled)
            .putBoolean(KEY_FREE_PAUSED_STATUS_BAR, wasStatusBarDisabled)
            .putBoolean(KEY_FREE_PAUSED_SCREENSHOTS, wasScreenshotsDisabled)
            .putBoolean(KEY_FREE_PAUSED_MASTER_MUTE, wasMasterMuted)
            .putInt(KEY_FREE_PAUSED_KEYGUARD_FLAGS, prevKeyguardFlags)
            .putString(KEY_FREE_PAUSED_KIOSK_PKG, prevKioskPkg)
            .putBoolean(KEY_MDM_STATUS_BAR_DISABLED, false)
            .putBoolean(KEY_MDM_MASTER_MUTED, false)
            .putString(KEY_MDM_KIOSK_PKG, "")
            .commit()
        invalidateInstalledAppsCache()
    }

    /**
     * Automatically restores every saved user-facing MDM policy the instant timed Free Mode expires,
     * is ended early, or is overridden by the Administrator!
     */
    fun restoreMdmAfterFreeModeIfNeeded(context: Context): Boolean {
        val appCtx = context.applicationContext
        val sp = appCtx.getSharedPreferences(MDM_PREFS_NAME, Context.MODE_PRIVATE)
        if (!sp.getBoolean(KEY_FREE_PAUSE_ACTIVE, false)) return false

        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        val isDo = dpm != null && try { dpm.isDeviceOwnerApp(appCtx.packageName) } catch (_: Throwable) { false }

        val pausedSuspended = HashSet(sp.getStringSet(KEY_FREE_PAUSED_SUSPENDED, emptySet()) ?: emptySet())
        val pausedHidden = HashSet(sp.getStringSet(KEY_FREE_PAUSED_HIDDEN, emptySet()) ?: emptySet())
        val pausedRestrictions = HashSet(sp.getStringSet(KEY_FREE_PAUSED_RESTRICTIONS, emptySet()) ?: emptySet())
        val wasCamDisabled = sp.getBoolean(KEY_FREE_PAUSED_CAMERA, false)
        val wasStatusBarDisabled = sp.getBoolean(KEY_FREE_PAUSED_STATUS_BAR, false)
        val wasScreenshotsDisabled = sp.getBoolean(KEY_FREE_PAUSED_SCREENSHOTS, false)
        val wasMasterMuted = sp.getBoolean(KEY_FREE_PAUSED_MASTER_MUTE, false)
        val prevKeyguardFlags = sp.getInt(KEY_FREE_PAUSED_KEYGUARD_FLAGS, 0)
        val prevKioskPkg = sp.getString(KEY_FREE_PAUSED_KIOSK_PKG, "").orEmpty()

        // Clear flag first so even partial OEM errors never leave it stuck in a loop
        sp.edit()
            .putBoolean(KEY_FREE_PAUSE_ACTIVE, false)
            .remove(KEY_FREE_PAUSED_SUSPENDED)
            .remove(KEY_FREE_PAUSED_HIDDEN)
            .remove(KEY_FREE_PAUSED_RESTRICTIONS)
            .putBoolean(KEY_FREE_PAUSED_CAMERA, false)
            .putBoolean(KEY_FREE_PAUSED_STATUS_BAR, false)
            .putBoolean(KEY_FREE_PAUSED_SCREENSHOTS, false)
            .putBoolean(KEY_FREE_PAUSED_MASTER_MUTE, false)
            .putInt(KEY_FREE_PAUSED_KEYGUARD_FLAGS, 0)
            .putString(KEY_FREE_PAUSED_KIOSK_PKG, "")
            .commit()

        if (!isDo || dpm == null) return true

        if (pausedSuspended.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            for (pkg in pausedSuspended) {
                try { dpm.setPackagesSuspended(admin, arrayOf(pkg), true) } catch (_: Throwable) {}
            }
        }
        for (pkg in pausedHidden) {
            try { dpm.setApplicationHidden(admin, pkg, true) } catch (_: Throwable) {}
        }
        for (key in pausedRestrictions) {
            try { dpm.addUserRestriction(admin, key) } catch (_: Throwable) {}
        }
        if (wasCamDisabled) {
            try { dpm.setCameraDisabled(admin, true) } catch (_: Throwable) {}
        }
        if (wasStatusBarDisabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                dpm.setStatusBarDisabled(admin, true)
                sp.edit().putBoolean(KEY_MDM_STATUS_BAR_DISABLED, true).apply()
            } catch (_: Throwable) {}
        }
        if (wasScreenshotsDisabled) {
            try { dpm.setScreenCaptureDisabled(admin, true) } catch (_: Throwable) {}
        }
        if (wasMasterMuted) {
            try {
                dpm.setMasterVolumeMuted(admin, true)
                sp.edit().putBoolean(KEY_MDM_MASTER_MUTED, true).apply()
            } catch (_: Throwable) {}
        }
        if (prevKeyguardFlags != DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE) {
            try { dpm.setKeyguardDisabledFeatures(admin, prevKeyguardFlags) } catch (_: Throwable) {}
        }
        if (prevKioskPkg.isNotEmpty()) {
            try { mdmSetKioskApp(appCtx, prevKioskPkg) } catch (_: Throwable) {}
        }
        invalidateInstalledAppsCache()
        return true
    }

    /** #8: Auto-repairs runtime permissions silently in Device Owner mode if reset by an OS update. */
    fun reapplyMdmAutoPermissions(context: Context): Boolean {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // v31: Update Android Enterprise organization name & lock-screen notice on ALREADY-enrolled devices too!
            try { dpm.setOrganizationName(admin, "l’administrateur") } catch (_: Throwable) {}
            try {
                val curLockMsg = dpm.getDeviceOwnerLockScreenInfo()?.toString().orEmpty().trim()
                if (curLockMsg.isEmpty() ||
                    curLockMsg.contains("SentinelCam", ignoreCase = true) ||
                    curLockMsg.contains("Parental", ignoreCase = true)
                ) {
                    dpm.setDeviceOwnerLockScreenInfo(admin, "Appareil géré par l’administrateur")
                }
            } catch (_: Throwable) {}
        }
        try { dpm.setPermissionPolicy(admin, DevicePolicyManager.PERMISSION_POLICY_AUTO_GRANT) } catch (_: Throwable) {}
        try { dpm.setUninstallBlocked(admin, appCtx.packageName, true) } catch (_: Throwable) {}

        val perms = buildList {
            add(android.Manifest.permission.CAMERA)
            add(android.Manifest.permission.RECORD_AUDIO)
            add(android.Manifest.permission.ACCESS_FINE_LOCATION)
            add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            add(android.Manifest.permission.READ_CONTACTS)
            add(android.Manifest.permission.READ_SMS)
            add(android.Manifest.permission.SEND_SMS)
            add(android.Manifest.permission.READ_CALL_LOG)
            add(android.Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(android.Manifest.permission.ANSWER_PHONE_CALLS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(android.Manifest.permission.POST_NOTIFICATIONS)
                add(android.Manifest.permission.READ_MEDIA_IMAGES)
            } else {
                add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        for (p in perms) {
            try {
                dpm.setPermissionGrantState(admin, appCtx.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            } catch (_: Throwable) {}
        }
        return true
    }

    /** #8 + #2 + #3: 1-Click MDM Fortress Hardening + Permission Self-Heal. */
    fun hardenAllMdmRecommended(context: Context): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return Pair(false, "Gestionnaire MDM indisponible.")
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) {
            return Pair(false, "Mode Appareil Géré (MDM) requis pour le durcissement système.")
        }
        reapplyMdmAutoPermissions(appCtx)
        val targets = listOf(
            "multi_user", "apps_control", "vpn_dns", "usb_media",
            "safe_boot", "factory_reset", "usb_debug", "unknown_sources",
            "date_time", "location", "uninstall_apps"
        )
        for (t in targets) {
            setMdmRestriction(appCtx, t, true)
        }
        return Pair(true, "Blindage MDM intégral activé (#2 Multi-espaces, #3 Forcer l’arrêt/VPN/DNS, Anti-Reset, Permissions auto-réparées).")
    }

    /** #8: Computes live 0..100 Shield Protection Score (works both with and without MDM!). */
    fun computeShieldScore(context: Context, prefs: PortalPreferences): Int {
        val appCtx = context.applicationContext
        var score = 0
        if (ScreenTimeHelper.hasUsageAccess(appCtx)) score += 15
        if (SentinelAccessibilityService.isAccessibilityEnabled(appCtx)) score += 20
        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appCtx)
        if (canOverlay) score += 10
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val batExempt = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || (pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true)
        if (batExempt) score += 12
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        val isAdmin = try { dpm?.isAdminActive(admin) == true } catch (_: Throwable) { false }
        val isDo = try { dpm?.isDeviceOwnerApp(appCtx.packageName) == true } catch (_: Throwable) { false }
        if (isAdmin) score += 13
        if (prefs.hasAdminPin()) score += 8
        if (prefs.blockSettingsAndStore || prefs.surgicalSettingsPinEnabled) score += 7
        if (prefs.multiWindowGuardEnabled && prefs.backdoorGuardEnabled) score += 5
        if (isDo) {
            score += 5
            try {
                val r = dpm!!.getUserRestrictions(admin)
                if (r.getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)) score += 3
                if (r.getBoolean(UserManager.DISALLOW_ADD_USER, false)) score += 2
            } catch (_: Throwable) {}
        } else {
            if (prefs.quickSettingsGuardEnabled) score += 5
            if (SentinelNotificationService.isNotificationAccessEnabled(appCtx)) score += 5
        }
        return score.coerceIn(0, 100)
    }

    /** #13: Silent 1-click MDM Uninstall via PackageInstaller (falls back cleanly to promptUninstallApp hors-MDM). */
    fun uninstallAppSmart(context: Context, prefs: PortalPreferences, packageName: String): Pair<Boolean, String?> {
        if (packageName.isBlank() || packageName == context.packageName) {
            return Pair(false, "Application invalide.")
        }
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val isDo = try { dpm?.isDeviceOwnerApp(appCtx.packageName) == true } catch (_: Throwable) { false }
        if (isDo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                val ai = appCtx.packageManager.getApplicationInfo(packageName, 0)
                val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSys = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                if (isSys && !isUpdatedSys) {
                    return Pair(false, "Application système non désinstallable (utilisez Masquer / Suspendre).")
                }
                val intent = Intent("com.sentinelcam.app.MDM_UNINSTALL_RESULT").setPackage(appCtx.packageName)
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pi = PendingIntent.getBroadcast(appCtx, packageName.hashCode(), intent, flags)
                appCtx.packageManager.packageInstaller.uninstall(packageName, pi.intentSender)
                invalidateInstalledAppsCache()
                return Pair(true, "Désinstallation silencieuse MDM lancée sans confirmation.")
            } catch (_: Throwable) {
                // Fall back to standard uninstall prompt if OEM blocks PackageInstaller uninstall
            }
        }
        return promptUninstallApp(appCtx, prefs, packageName)
    }

    fun setVolumePercent(context: Context, streamName: String, percent: Int): Pair<Boolean, String?> {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val stream = when (streamName) {
                "ring" -> AudioManager.STREAM_RING
                "alarm" -> AudioManager.STREAM_ALARM
                else -> AudioManager.STREAM_MUSIC
            }
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val target = ((percent.coerceIn(0, 100) * max) + 50) / 100
            am.setStreamVolume(stream, target.coerceIn(0, max), 0)
            Pair(true, null)
        } catch (t: Throwable) {
            Pair(false, "Réglage volume refusé par le système (${t.message ?: "Ne pas déranger actif"}). ")
        }
    }

    fun setRingerMode(context: Context, mode: String): Pair<Boolean, String?> {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val target = when (mode) {
                "silent" -> AudioManager.RINGER_MODE_SILENT
                "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            am.ringerMode = target
            Pair(true, null)
        } catch (_: Throwable) {
            Pair(false, "Impossible de passer en mode silencieux (restriction système).")
        }
    }

    fun setBrightnessPercent(context: Context, percent: Int): Pair<Boolean, String?> {
        val appCtx = context.applicationContext
        if (!canWriteSystemSettings(appCtx)) {
            return Pair(false, "Autorisez « Modification des paramètres système » sur le téléphone pour régler la luminosité.")
        }
        return try {
            Settings.System.putInt(
                appCtx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val val255 = ((percent.coerceIn(5, 100) * 255) / 100).coerceIn(10, 255)
            Settings.System.putInt(appCtx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, val255)
            Pair(true, null)
        } catch (t: Throwable) {
            Pair(false, "Réglage luminosité impossible : ${t.message}")
        }
    }

    fun launchApp(context: Context, packageName: String): Pair<Boolean, String?> {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?: return Pair(false, "Cette application ne peut pas être lancée directement.")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            Pair(true, null)
        } catch (t: Throwable) {
            Pair(false, "Ouverture impossible : ${t.message}")
        }
    }

    fun promptUninstallApp(context: Context, prefs: PortalPreferences, packageName: String): Pair<Boolean, String?> {
        if (packageName.isBlank() || packageName == context.packageName) {
            return Pair(false, "Application invalide.")
        }
        val appCtx = context.applicationContext
        // Verify package is installed and not a non-removable core system app
        try {
            val ai = appCtx.packageManager.getApplicationInfo(packageName, 0)
            val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSys = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (isSys && !isUpdatedSys) {
                return Pair(false, "Application système Android non désinstallable (utilisez plutôt le blocage).")
            }
        } catch (_: Throwable) {
            return Pair(false, "Application introuvable sur le téléphone.")
        }

        // Grant generous 90s Settings/PackageInstaller grace so Anti-Bypass never blocks uninstall dialog
        prefs.settingsUnlockUntilMs = maxOf(
            prefs.settingsUnlockUntilMs,
            System.currentTimeMillis() + 90_000L
        )

        // Wake screen briefly if off so uninstall prompt is visible
        try {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SentinelCam::UninstallWake"
                )
                wl.setReferenceCounted(false)
                wl.acquire(2_000L)
            }
        } catch (_: Throwable) {
        }

        val intents = listOf(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            @Suppress("DEPRECATION")
            Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$packageName")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )

        for (intent in intents) {
            try {
                appCtx.startActivity(intent)
                return Pair(true, "Fenêtre de désinstallation ouverte sur le téléphone.")
            } catch (_: Throwable) {
            }
        }
        return Pair(false, "Impossible d’ouvrir la désinstallation (vérifiez l’autorisation Superposition).")
    }

    /**
     * Remotely sets the child phone's Home Screen, Lock Screen, or Both wallpapers (v25).
     * Automatically center-crops the decoded image to match the phone's exact screen aspect ratio.
     */
    fun setRemoteWallpaper(
        context: Context,
        imageBytes: ByteArray,
        target: String = "both" // "home" | "lock" | "both"
    ): Pair<Boolean, String?> {
        if (imageBytes.isEmpty()) return Pair(false, "Image vide ou invalide.")
        val appCtx = context.applicationContext
        return try {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
            var sample = 1
            while (opts.outWidth / sample > 1440 || opts.outHeight / sample > 2560) {
                sample *= 2
            }
            val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts)
                ?: return Pair(false, "Format d’image non pris en charge.")

            val dm = appCtx.resources.displayMetrics
            val targetW = dm.widthPixels.coerceIn(720, 1440)
            val targetH = dm.heightPixels.coerceIn(1280, 2560)

            // Center-crop cleanly to fill screen with zero distortion
            val scale = maxOf(
                targetW.toFloat() / rawBmp.width.coerceAtLeast(1).toFloat(),
                targetH.toFloat() / rawBmp.height.coerceAtLeast(1).toFloat()
            )
            val scaledW = (rawBmp.width * scale).toInt().coerceAtLeast(targetW)
            val scaledH = (rawBmp.height * scale).toInt().coerceAtLeast(targetH)
            val scaled = android.graphics.Bitmap.createScaledBitmap(rawBmp, scaledW, scaledH, true)
            if (scaled !== rawBmp) rawBmp.recycle()

            val cropX = ((scaledW - targetW) / 2).coerceAtLeast(0)
            val cropY = ((scaledH - targetH) / 2).coerceAtLeast(0)
            val finalBmp = android.graphics.Bitmap.createBitmap(
                scaled,
                cropX,
                cropY,
                targetW.coerceAtMost(scaledW - cropX),
                targetH.coerceAtMost(scaledH - cropY)
            )
            if (finalBmp !== scaled) scaled.recycle()

            val wm = android.app.WallpaperManager.getInstance(appCtx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val flags = when (target) {
                    "home" -> android.app.WallpaperManager.FLAG_SYSTEM
                    "lock" -> android.app.WallpaperManager.FLAG_LOCK
                    else -> android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK
                }
                wm.setBitmap(finalBmp, null, true, flags)
            } else {
                wm.setBitmap(finalBmp)
            }
            finalBmp.recycle()

            val label = when (target) {
                "home" -> "l’écran d’accueil"
                "lock" -> "l’écran de verrouillage"
                else -> "l’écran d’accueil et de verrouillage"
            }
            Pair(true, "Fond d’écran appliqué sur $label.")
        } catch (t: Throwable) {
            Pair(false, "Impossible de changer le fond d’écran : ${t.message ?: "erreur système"}")
        }
    }
}
