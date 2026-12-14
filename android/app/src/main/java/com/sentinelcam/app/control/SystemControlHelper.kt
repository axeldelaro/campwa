package com.sentinelcam.app.control

import android.app.ActivityManager
import android.app.WallpaperManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.UserManager
import android.provider.Settings
import com.sentinelcam.app.receiver.SentinelDeviceAdminReceiver
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clean Hardware & Device Control Helper (Hors-MDM):
 * - Audio volumes (Media, Ring, Alarm) + Ringer mode (Normal / Vibrate / Silent)
 * - Screen brightness read & write (when WRITE_SETTINGS granted)
 * - Hardware telemetry (Storage, RAM, Battery Temp, Wi-Fi/Network, Android model/version)
 * - Cached installed user apps inventory (with sideloaded detection)
 * - Remote app launch, uninstall prompt, and home/lockscreen wallpaper
 * - One-time legacy MDM lock cleanup helper (`clearAllMdmControlsOnUnpair`)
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
            (raw.coerceIn(0, 255) * 100) / 255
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
            put("shieldScore", computeShieldScore(appCtx, PortalPreferences(appCtx)))
            put("appUpdate", com.sentinelcam.app.service.AppUpdateHelper.getStatusJson(appCtx))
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

    // Event-driven in-memory cache for installed apps inventory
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
        val out = ArrayList<JSONObject>()
        try {
            val pkgs = pm.getInstalledPackages(0)
            for (pi in pkgs) {
                val ai = pi.applicationInfo ?: continue
                val pkg = pi.packageName ?: continue
                if (pkg == context.packageName) continue

                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val hasLauncher = pm.getLaunchIntentForPackage(pkg) != null
                if (isSystem && !isUpdatedSystem && !hasLauncher) continue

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
                    }
                )
            }
        } catch (_: Throwable) {
        }

        out.sortWith(
            compareByDescending<JSONObject> { it.optBoolean("sideloaded") }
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

    /** Clears any legacy Device Owner locks once so previously enrolled phones retain zero orphaned restrictions. */
    fun clearAllMdmControlsOnUnpair(context: Context) {
        val appCtx = context.applicationContext
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        if (!dpm.isDeviceOwnerApp(appCtx.packageName)) return

        val sp = appCtx.getSharedPreferences("sentinel_mdm_controls_v1", Context.MODE_PRIVATE)
        val hiddenTracked = HashSet(sp.getStringSet("hidden_pkgs", emptySet()) ?: emptySet())
        for (pkg in hiddenTracked) {
            try { dpm.setApplicationHidden(admin, pkg, false) } catch (_: Throwable) {}
        }
        val suspendedTracked = HashSet(sp.getStringSet("suspended_pkgs", emptySet()) ?: emptySet())
        if (suspendedTracked.isNotEmpty()) {
            try { dpm.setPackagesSuspended(admin, suspendedTracked.toTypedArray(), false) } catch (_: Throwable) {}
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) dpm.setShortSupportMessage(admin, null)
        } catch (_: Throwable) {
        }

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
        try { sp.edit().clear().apply() } catch (_: Throwable) {}
        invalidateInstalledAppsCache()
    }

    fun computeShieldScore(context: Context, prefs: PortalPreferences): Int {
        val appCtx = context.applicationContext
        var score = 0
        if (ScreenTimeHelper.hasUsageAccess(appCtx)) score += 15
        if (SentinelAccessibilityService.isAccessibilityEnabled(appCtx)) score += 20
        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appCtx)
        if (canOverlay) score += 10
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batExempt = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            (pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true)
        if (batExempt) score += 12
        val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
        val isAdmin = try { dpm?.isAdminActive(admin) == true } catch (_: Throwable) { false }
        if (isAdmin) score += 13
        if (prefs.hasAdminPin()) score += 10
        if (prefs.surgicalSettingsPinEnabled) score += 8
        if (prefs.multiWindowGuardEnabled && prefs.backdoorGuardEnabled) score += 6
        if (prefs.quickSettingsGuardEnabled) score += 6
        return score.coerceIn(0, 100)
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
            Pair(false, "Réglage volume refusé par le système (${t.message ?: "Ne pas déranger actif"}).")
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

        prefs.settingsUnlockUntilMs = maxOf(
            prefs.settingsUnlockUntilMs,
            System.currentTimeMillis() + 90_000L
        )

        try {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "AdminHub::UninstallWake"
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

    fun setRemoteWallpaper(
        context: Context,
        imageBytes: ByteArray,
        target: String = "both"
    ): Pair<Boolean, String?> {
        if (imageBytes.isEmpty()) return Pair(false, "Image vide ou invalide.")
        val appCtx = context.applicationContext
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
            var sample = 1
            while (opts.outWidth / sample > 1440 || opts.outHeight / sample > 2560) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts)
                ?: return Pair(false, "Format d’image non pris en charge.")

            val dm = appCtx.resources.displayMetrics
            val targetW = dm.widthPixels.coerceIn(720, 1440)
            val targetH = dm.heightPixels.coerceIn(1280, 2560)

            val scale = maxOf(
                targetW.toFloat() / rawBmp.width.coerceAtLeast(1).toFloat(),
                targetH.toFloat() / rawBmp.height.coerceAtLeast(1).toFloat()
            )
            val scaledW = (rawBmp.width * scale).toInt().coerceAtLeast(targetW)
            val scaledH = (rawBmp.height * scale).toInt().coerceAtLeast(targetH)
            val scaled = Bitmap.createScaledBitmap(rawBmp, scaledW, scaledH, true)
            if (scaled !== rawBmp) rawBmp.recycle()

            val cropX = ((scaledW - targetW) / 2).coerceAtLeast(0)
            val cropY = ((scaledH - targetH) / 2).coerceAtLeast(0)
            val finalBmp = Bitmap.createBitmap(
                scaled,
                cropX,
                cropY,
                targetW.coerceAtMost(scaledW - cropX),
                targetH.coerceAtMost(scaledH - cropY)
            )
            if (finalBmp !== scaled) scaled.recycle()

            val wm = WallpaperManager.getInstance(appCtx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val flags = when (target) {
                    "home" -> WallpaperManager.FLAG_SYSTEM
                    "lock" -> WallpaperManager.FLAG_LOCK
                    else -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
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
