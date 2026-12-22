package com.sentinelcam.app.plugin

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.net.VpnService
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.result.ActivityResult
import androidx.core.content.ContextCompat
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import com.sentinelcam.app.control.ParentAlertPushHelper
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.control.SentinelNotificationService
import com.sentinelcam.app.control.SystemControlHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.crypto.KeystoreVault
import com.sentinelcam.app.data.CallLogHelper
import com.sentinelcam.app.data.FamilyChatStore
import com.sentinelcam.app.data.GalleryHelper
import com.sentinelcam.app.location.LocationHistoryStore
import com.sentinelcam.app.receiver.SentinelDeviceAdminReceiver
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService
import org.json.JSONObject

@CapacitorPlugin(
    name = "SentinelNative",
    permissions = [
        Permission(
            alias = "cameraAndMic",
            strings = [
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO
            ]
        ),
        Permission(
            alias = "notifications",
            strings = [
                "android.permission.POST_NOTIFICATIONS"
            ]
        ),
        Permission(
            alias = "contacts",
            strings = [
                Manifest.permission.READ_CONTACTS
            ]
        ),
        Permission(
            alias = "location",
            strings = [
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ]
        ),
        Permission(
            alias = "backgroundLocation",
            strings = [
                "android.permission.ACCESS_BACKGROUND_LOCATION"
            ]
        ),
        Permission(
            alias = "sms",
            strings = [
                Manifest.permission.READ_SMS
            ]
        ),
        Permission(
            alias = "callLog",
            strings = [
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ANSWER_PHONE_CALLS
            ]
        ),
        Permission(
            alias = "galleryModern",
            strings = [
                "android.permission.READ_MEDIA_IMAGES",
                "android.permission.READ_MEDIA_VIDEO"
            ]
        ),
        Permission(
            alias = "galleryLegacy",
            strings = [
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ]
        )
    ]
)
class SentinelNativePlugin : Plugin() {

    private lateinit var prefs: PortalPreferences
    private lateinit var scStore: SelfControlStore

    private val serviceStateListener: () -> Unit = {
        activity?.runOnUiThread {
            try {
                notifyListeners("portalStateChanged", buildPortalStateObject())
            } catch (_: Throwable) {
            }
        }
    }

    override fun load() {
        super.load()
        prefs = PortalPreferences(context)
        scStore = SelfControlStore(context)
        CameraForegroundService.addStateListener(serviceStateListener)
    }

    override fun handleOnDestroy() {
        CameraForegroundService.removeStateListener(serviceStateListener)
        super.handleOnDestroy()
    }

    @PluginMethod
    fun getPortalState(call: PluginCall) {
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestAllPermissions(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissionForAliases(
                    arrayOf("cameraAndMic", "notifications"),
                    call,
                    "permissionsCallback"
                )
            } else {
                requestPermissionForAlias("cameraAndMic", call, "permissionsCallback")
            }
        } catch (_: Throwable) {
            call.resolve(buildPermissionStatusObject())
        }
    }

    @PermissionCallback
    fun permissionsCallback(call: PluginCall) {
        call.resolve(buildPermissionStatusObject())
    }

    @PluginMethod
    fun requestContactsPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            requestPermissionForAlias("contacts", call, "contactsPermissionCallback")
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PermissionCallback
    fun contactsPermissionCallback(call: PluginCall) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        prefs.globalAllowContacts = granted
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestLocationPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            requestPermissionForAlias("location", call, "locationPermissionCallback")
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PermissionCallback
    fun locationPermissionCallback(call: PluginCall) {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        prefs.globalAllowLocation = fine || coarse
        if ((fine || coarse) && CameraForegroundService.isRunning) {
            CameraForegroundService.startFromUi(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestBackgroundLocationPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(120_000L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                requestPermissionForAlias("backgroundLocation", call, "backgroundLocationCallback")
            } else {
                call.resolve(buildPortalStateObject())
            }
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PermissionCallback
    fun backgroundLocationCallback(call: PluginCall) {
        if (CameraForegroundService.isRunning) {
            CameraForegroundService.startFromUi(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun clearLocationHistory(call: PluginCall) {
        CameraForegroundService.clearLocationHistory(context)
        call.resolve(buildPortalStateObject())
    }

    private fun grantTemporarySettingsGrace(
        durationMs: Long = 90_000L,
        allowForInitialAccessibilityActivation: Boolean = false
    ) {
        if (::scStore.isInitialized && scStore.isSettingsProtectedNow()) return
        // v35: Once the device is parent-managed AND Accessibility is already active,
        // NEVER grant an automatic grace window to Settings (Settings/AdminHub unlock requires real Admin PIN!).
        if (prefs.parentManaged) {
            if (SentinelAccessibilityService.isAccessibilityEnabled(context)) return
            if (!allowForInitialAccessibilityActivation) return
            val capped = System.currentTimeMillis() + durationMs.coerceAtMost(60_000L)
            if (prefs.settingsUnlockUntilMs < capped) {
                prefs.settingsUnlockUntilMs = capped
            }
            return
        }
        val target = System.currentTimeMillis() + durationMs
        if (prefs.settingsUnlockUntilMs < target) {
            prefs.settingsUnlockUntilMs = target
        }
    }

    @PluginMethod
    fun openAppPermissionsSettings(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
        call.resolve(buildPortalStateObject())
    }

    @SuppressLint("BatteryLife")
    @PluginMethod
    fun openManufacturerBatterySettings(call: PluginCall) {
        grantTemporarySettingsGrace(90_000L)
        prefs.oemBatterySetupDone = true
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val pkg = context.packageName
        // v35: On Xiaomi MIUI/HyperOS, always request Android's standard 1-tap exemption dialog FIRST
        // so PowerManager.isIgnoringBatteryOptimizations() actually flips to true!
        if (!pm.isIgnoringBatteryOptimizations(pkg)) {
            try {
                val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(direct)
                call.resolve(buildPortalStateObject())
                return
            } catch (_: Throwable) {
            }
        }
        val brand = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}".lowercase()
        val candidates = ArrayList<Intent>()

        when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> {
                candidates.add(Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")).putExtra("package_name", pkg).putExtra("package_label", "AdminHub"))
                candidates.add(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings")))
            }

            brand.contains("samsung") -> {
                candidates.add(Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity")))
                candidates.add(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }

            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> {
                candidates.add(Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")))
            }

            brand.contains("huawei") || brand.contains("honor") -> {
                candidates.add(Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")))
            }

            brand.contains("vivo") || brand.contains("iqoo") -> {
                candidates.add(Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")))
                candidates.add(Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")))
            }
        }

        // Universal Android fallback: App Details -> Batterie -> Non restreinte
        candidates.add(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        )

        var opened = false
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    opened = true
                    break
                }
            } catch (_: Throwable) {
            }
        }
        if (!opened) {
            try {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (_: Throwable) {
            }
        }
        call.resolve(buildPortalStateObject())
    }

    private fun getFormattedManufacturer(): String {
        val raw = Build.MANUFACTURER?.trim().orEmpty()
        return if (raw.isEmpty()) "Android" else raw.replaceFirstChar { it.uppercase() }
    }

    private fun getManufacturerBatteryTip(): String {
        val brand = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}".lowercase()
        return when {
            brand.contains("samsung") ->
                "Ouvrez Batterie → choisissez « Non restreinte » pour empêcher la mise en veille la nuit."
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "Activez « Démarrage automatique » et réglez l’économiseur sur « Aucune restriction »."
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") ->
                "Activez « Autoriser le démarrage automatique » et « Activité en arrière-plan »."
            brand.contains("huawei") || brand.contains("honor") ->
                "Passez la gestion de lancement en mode manuel (tout activer en arrière-plan)."
            brand.contains("vivo") || brand.contains("iqoo") ->
                "Autorisez l’exécution en arrière-plan et la consommation élevée pour AdminHub."
            else ->
                "Ouvrez Batterie → choisissez « Non restreinte » pour une protection continue 24h/24."
        }
    }

    @PluginMethod
    fun requestSmsPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            requestPermissionForAlias("sms", call, "smsPermissionCallback")
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PluginMethod
    fun requestCallLogPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            requestPermissionForAlias("callLog", call, "callLogPermissionCallback")
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PermissionCallback
    fun callLogPermissionCallback(call: PluginCall) {
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestCallScreeningRole(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val rm = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                    !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
                ) {
                    val intent = rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                    startActivityForResult(call, intent, "callScreeningRoleCallback")
                    return
                }
            } catch (_: Throwable) {
            }
        }
        call.resolve(buildPortalStateObject())
    }

    @ActivityCallback
    fun callScreeningRoleCallback(call: PluginCall?, @Suppress("UNUSED_PARAMETER") result: ActivityResult) {
        CameraForegroundService.syncAccessChannels(context)
        call?.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestWriteSettingsPermission(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Throwable) {
            }
        }
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestInstallUpdatesPermission(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        com.sentinelcam.app.service.AppUpdateHelper.openInstallPermissionSettings(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun checkAppUpdate(call: PluginCall) {
        val appCtx = context.applicationContext
        Thread {
            val (ok, msg) = com.sentinelcam.app.service.AppUpdateHelper.checkAndDownloadUpdate(
                context = appCtx,
                autoPromptInstall = true,
                forcePromptIfReady = true,
                screenInteractive = true
            )
            val statusJson = com.sentinelcam.app.service.AppUpdateHelper.getStatusJson(appCtx)
            val res = JSObject().apply {
                put("ok", ok)
                put("message", msg)
                put("currentVersion", statusJson.optString("currentVersion", "61.0.0"))
                put("currentVersionCode", statusJson.optLong("currentVersionCode", 68L))
                put("latestTag", statusJson.optString("latestTag", ""))
                put("updateAvailable", statusJson.optBoolean("updateAvailable", false))
                put("canInstallUnknownApps", statusJson.optBoolean("canInstallUnknownApps", false))
            }
            call.resolve(res)
        }.start()
    }

    @PluginMethod
    fun requestNotificationListenerPermission(call: PluginCall) {
        grantTemporarySettingsGrace(150_000L)
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestUsageAccessPermission(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        try {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestOverlayPermission(call: PluginCall) {
        grantTemporarySettingsGrace(120_000L)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        } catch (_: Throwable) {
        }
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestAccessibilityPermission(call: PluginCall) {
        grantTemporarySettingsGrace(60_000L, allowForInitialAccessibilityActivation = true)
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
        call.resolve(buildPortalStateObject())
    }

    @PermissionCallback
    fun smsPermissionCallback(call: PluginCall) {
        val readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        prefs.globalAllowSmsRelay = false
        if (readGranted) {
            prefs.appendLog("security", "Autorisation lecture SMS accordée.")
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestScreenSharePermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val captureIntent = mpm.createScreenCaptureIntent()
            startActivityForResult(call, captureIntent, "screenSharePermissionCallback")
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @ActivityCallback
    fun screenSharePermissionCallback(call: PluginCall?, result: ActivityResult) {
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            prefs.globalAllowScreenShare = true
            prefs.userManuallyStopped = false
            CameraForegroundService.grantScreenShareConsent(context, result.data!!)
        } else {
            prefs.globalAllowScreenShare = false
            CameraForegroundService.revokeScreenShareConsent()
        }
        call?.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun revokeScreenSharePermission(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Géré à distance par l’administrateur.")
            return
        }
        prefs.globalAllowScreenShare = false
        CameraForegroundService.revokeScreenShareConsent()
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun setGlobalShareSettings(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Géré à distance par l’administrateur.")
            return
        }
        if (call.data.has("allowScreenShare")) {
            val v = call.getBoolean("allowScreenShare", false) ?: false
            prefs.globalAllowScreenShare = v
            if (!v) CameraForegroundService.revokeScreenShareConsent()
        }
        if (call.data.has("allowContacts")) {
            prefs.globalAllowContacts = call.getBoolean("allowContacts", false) ?: false
        }
        if (call.data.has("allowLocation")) {
            val enabled = call.getBoolean("allowLocation", false) ?: false
            prefs.globalAllowLocation = enabled
            if (enabled && CameraForegroundService.isRunning) {
                CameraForegroundService.startFromUi(context)
            }
        }
        if (call.data.has("allowLocationHistory")) {
            val enabled = call.getBoolean("allowLocationHistory", true) ?: true
            prefs.globalAllowLocationHistory = enabled
            if (enabled && prefs.globalAllowLocation && CameraForegroundService.isRunning) {
                CameraForegroundService.startFromUi(context)
            }
        }
        if (call.data.has("gpsTrackingMode")) {
            val mode = call.getString("gpsTrackingMode") ?: "eco"
            prefs.gpsTrackingMode = mode
        }
        if (call.data.has("allowDeviceInfo")) {
            prefs.globalAllowDeviceInfo = call.getBoolean("allowDeviceInfo", true) ?: true
        }
        if (call.data.has("allowIntercom")) {
            prefs.globalAllowIntercom = call.getBoolean("allowIntercom", true) ?: true
        }
        if (call.data.has("allowSmsRelay")) {
            val enabled = call.getBoolean("allowSmsRelay", false) ?: false
            prefs.globalAllowSmsRelay = enabled
            prefs.appendLog(
                "security",
                if (enabled) "Envoi SMS activé." else "Envoi SMS désactivé."
            )
        }
        if (call.data.has("allowDeviceControl")) {
            val enabled = call.getBoolean("allowDeviceControl", true) ?: true
            prefs.globalAllowDeviceControl = enabled
        }
        if (call.data.has("allowGallery")) {
            val enabled = call.getBoolean("allowGallery", true) ?: true
            prefs.globalAllowGallery = enabled
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestStorageManagePermission(call: PluginCall) {
        if (GalleryHelper.hasStorageManagePermission(context)) {
            call.resolve(buildPortalStateObject())
            return
        }
        grantTemporarySettingsGrace(120_000L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Throwable) {
                try {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                } catch (_: Throwable) {
                }
            }
            call.resolve(buildPortalStateObject())
        } else {
            requestPermissionForAlias("galleryLegacy", call, "galleryPermissionCallback")
        }
    }

    @PluginMethod
    fun requestGalleryPermission(call: PluginCall) {
        if (GalleryHelper.hasGalleryPermission(context)) {
            prefs.globalAllowGallery = true
            CameraForegroundService.syncAccessChannels(context)
            call.resolve(buildPortalStateObject())
            return
        }
        grantTemporarySettingsGrace(90_000L)
        val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "galleryModern" else "galleryLegacy"
        requestPermissionForAlias(alias, call, "galleryPermissionCallback")
    }

    @PermissionCallback
    fun galleryPermissionCallback(call: PluginCall) {
        if (GalleryHelper.hasGalleryPermission(context)) {
            prefs.globalAllowGallery = true
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun pairWithParentCode(call: PluginCall) {
        val raw = call.getString("code") ?: ""
        val clean = CryptoProtocol.normalizePairingCode(raw)
        if (clean.length != 6) {
            call.reject("Code à 6 caractères requis.")
            return
        }
        CameraForegroundService.pairWithParentCode(context, clean)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun requestDeviceAdmin(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(120_000L)
            prefs.adminProtectionEnabled = true
            prefs.userManuallyStopped = false
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val comp = SentinelDeviceAdminReceiver.getComponentName(context)
            if (!dpm.isAdminActive(comp)) {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Verrouille la gestion de l’appareil contre la désinstallation ou l’arrêt sans autorisation de l’administrateur."
                    )
                }
                startActivityForResult(call, intent, "deviceAdminCallback")
            } else {
                call.resolve(buildPortalStateObject())
            }
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible d’ouvrir les droits administrateur.")
        }
    }

    @PluginMethod
    fun requestParentUnpair(call: PluginCall) {
        if (!prefs.parentManaged) {
            call.resolve(buildPortalStateObject())
            return
        }
        prefs.unpairRequestPending = true
        prefs.unpairRequestedAt = System.currentTimeMillis()
        prefs.appendSecurityEvent(
            "admin",
            "Demande de dissociation",
            "L’appareil demande l’autorisation de l’administrateur pour retirer la gestion."
        )
        CameraForegroundService.notifyUnpairRequestChanged(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun unpairFromParent(call: PluginCall) {
        call.reject("L’autorisation de l’administrateur depuis la console Web est obligatoire pour délier cet appareil.")
    }

    @PluginMethod
    fun activateTimedFreeMode(call: PluginCall) {
        val rawCode = call.getString("code")?.trim().orEmpty()
        if (rawCode != "314") {
            call.reject("Code invalide.")
            return
        }
        val durationMin = (call.getInt("durationMinutes", 30) ?: 30).coerceIn(0, 1440)
        if (durationMin == 0) {
            prefs.clearTimedFreeMode()
            prefs.appendSecurityEvent(
                "admin",
                "Accès libre temporaire terminé",
                "Fin anticipée de la période d’accès libre (code 314) — règles réactivées."
            )
            CameraForegroundService.notifyFreeModeChanged(context)
            call.resolve(buildPortalStateObject())
            return
        }

        val now = System.currentTimeMillis()
        prefs.screenPausedUntilMs = 0L
        prefs.readOnlyUntilMs = 0L
        try {
            com.sentinelcam.app.control.ReadOnlyScreenOverlay.syncWithUntilMs(context, 0L)
        } catch (_: Throwable) {
        }
        prefs.setTimedFreeMode(durationMin, now)
        prefs.appendSecurityEvent(
            "admin",
            "Accès libre temporaire ($durationMin min)",
            "Période d’accès libre activée depuis l’appareil ($durationMin min). Les règles se réactiveront automatiquement."
        )
        CameraForegroundService.notifyFreeModeChanged(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun emergencyLocalExit(call: PluginCall) {
        val rawCode = call.getString("code")?.trim().orEmpty()
        if (rawCode.isEmpty()) {
            call.reject("Code administrateur requis.")
            return
        }
        if (prefs.parentManaged) {
            // Strict security: on managed devices, ONLY the actual Admin PIN can exit locally!
            if (!prefs.hasAdminPin() || !prefs.verifyAdminPin(rawCode)) {
                CameraForegroundService.reportAdminPinIntrusion(context, 1, "Sortie d’urgence locale")
                call.reject("Code administrateur invalide.")
                return
            }
        } else {
            val isAdminPin = prefs.hasAdminPin() && prefs.verifyAdminPin(rawCode)
            if (!isAdminPin) {
                call.reject("Code invalide.")
                return
            }
        }
        CameraForegroundService.performEmergencyLocalExit(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun getFamilyChatMessages(call: PluginCall) {
        try {
            val arr = FamilyChatStore.listMessages(context)
            val res = JSONObject().apply {
                put("messages", arr)
            }
            call.resolve(JSObject(res.toString()))
        } catch (t: Throwable) {
            call.reject(t.message ?: "Lecture messagerie impossible.")
        }
    }

    @PluginMethod
    fun sendChildChatOrSos(call: PluginCall) {
        val text = call.getString("text")?.trim().orEmpty()
        val isSos = call.getBoolean("isSos", false) ?: false
        if (!isSos && text.isEmpty()) {
            call.reject("Message vide.")
            return
        }
        Thread {
            try {
                val batPct = try {
                    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                    bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
                } catch (_: Throwable) {
                    100
                }
                val latestLoc = try {
                    LocationHistoryStore(context).use { it.getLatestPoint() }
                } catch (_: Throwable) {
                    null
                }
                val saved = FamilyChatStore.appendMessage(
                    context = context,
                    sender = "child",
                    text = text,
                    isSos = isSos,
                    latitude = latestLoc?.latitude,
                    longitude = latestLoc?.longitude,
                    batteryLevel = batPct
                )
                if (isSos) {
                    val locPart = if (latestLoc != null) {
                        " · GPS ${String.format(java.util.Locale.US, "%.5f, %.5f", latestLoc.latitude, latestLoc.longitude)}"
                    } else ""
                    prefs.appendSecurityEvent(
                        kind = "request",
                        title = "URGENCE SOS envoyée depuis l’appareil",
                        detail = "${saved.optString("text")} · Batterie ${batPct}%$locPart"
                    )
                }
                CameraForegroundService.broadcastFamilyChatExternal(context)
                val res = JSONObject().apply {
                    put("messages", FamilyChatStore.listMessages(context))
                    put("sent", saved)
                }
                call.resolve(JSObject(res.toString()))
            } catch (t: Throwable) {
                call.reject(t.message ?: "Envoi impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun getLocalDashboardData(call: PluginCall) {
        Thread {
            try {
                val report = ScreenTimeHelper.readScreenTimeReport(context, prefs)
                report.put("type", "DATA_SCREEN_TIME")
                report.put("requestId", "local")
                report.put("ts", System.currentTimeMillis())
                try {
                    report.put("systemStatus", SystemControlHelper.readSystemSnapshot(context))
                } catch (_: Throwable) {
                }
                call.resolve(JSObject(report.toString()))
            } catch (t: Throwable) {
                call.reject(t.message ?: "Lecture impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun configureParentPhoneNotifications(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Cet appareil est configuré en mode géré par l’administrateur.")
            return
        }
        val clear = call.getBoolean("clear", false) ?: false
        if (clear) {
            prefs.setParentSubscribedTopics(emptyList())
            ParentAlertPushHelper.stopSubscriber()
            call.resolve(buildPortalStateObject())
            return
        }
        val childCode = call.getString("childCode")?.trim().orEmpty()
        val familyKey = call.getString("familyKey")?.trim().orEmpty()
        val test = call.getBoolean("test", false) ?: false

        val current = prefs.getParentSubscribedTopics().toMutableSet()
        var latestTopic = ""
        if (childCode.isNotEmpty()) {
            val t = ParentAlertPushHelper.deriveChildAlertTopic(childCode)
            if (t.isNotEmpty()) {
                current.add(t)
                latestTopic = t
            }
        }
        if (familyKey.isNotEmpty()) {
            val t = ParentAlertPushHelper.deriveFamilyAlertTopic(familyKey)
            if (t.isNotEmpty()) {
                current.add(t)
                latestTopic = t
            }
        }
        prefs.setParentSubscribedTopics(current)
        CameraForegroundService.startFromUi(context)
        ParentAlertPushHelper.syncParentPhoneSubscriber(context, prefs)
        if (test && latestTopic.isNotEmpty()) {
            ParentAlertPushHelper.sendTestAlertAsync(latestTopic)
        } else if (test && current.isNotEmpty()) {
            ParentAlertPushHelper.sendTestAlertAsync(current.first())
        }
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun submitChildChangeRequest(call: PluginCall) {
        val targetKey = call.getString("targetKey")?.trim().orEmpty().ifEmpty { "change:general" }
        val label = call.getString("label")?.trim().orEmpty().ifEmpty { "Modification demandée" }
        val minutes = (call.getInt("requestedMinutes", 15) ?: 15).coerceIn(5, 120)
        CameraForegroundService.submitTimeExtensionRequest(context, targetKey, label, minutes)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun setAiShieldSettings(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Géré à distance par l’administrateur.")
            return
        }
        if (call.data.has("blurFaces")) {
            prefs.aiBlurFaces = call.getBoolean("blurFaces", false) ?: false
        }
        if (call.data.has("blurNsfw")) {
            prefs.aiBlurNsfw = call.getBoolean("blurNsfw", false) ?: false
        }
        if (call.data.has("nsfwStrict")) {
            prefs.aiNsfwStrict = call.getBoolean("nsfwStrict", false) ?: false
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @SuppressLint("BatteryLife")
    @PluginMethod
    fun requestBatteryExemption(call: PluginCall) {
        grantTemporarySettingsGrace(60_000L)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val pkg = context.packageName
        if (pm.isIgnoringBatteryOptimizations(pkg)) {
            prefs.oemBatterySetupDone = true
        } else {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                prefs.oemBatterySetupDone = true
            } catch (_: Throwable) {
                try {
                    val xiaomiHidden = Intent().setComponent(
                        ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                    ).putExtra("package_name", pkg).putExtra("package_label", "AdminHub").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (xiaomiHidden.resolveActivity(context.packageManager) != null) {
                        context.startActivity(xiaomiHidden)
                        prefs.oemBatterySetupDone = true
                    } else {
                        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(fallback)
                        prefs.oemBatterySetupDone = true
                    }
                } catch (_: Throwable) {
                }
            }
        }
        val ret = JSObject().apply {
            put("batteryOptimizationIgnored", pm.isIgnoringBatteryOptimizations(pkg))
        }
        call.resolve(ret)
    }

    @SuppressLint("BatteryLife")
    @PluginMethod
    fun completeOnboardingAndStart(call: PluginCall) {
        val autoBoot = call.getBoolean("autoStartOnBoot", true) ?: true
        prefs.autoStartOnBoot = autoBoot
        prefs.onboardingCompleted = true
        prefs.userManuallyStopped = false
        prefs.appendLog("security", "Portail continu activé.")

        CameraForegroundService.startFromUi(context)

        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val pkg = context.packageName
            if (!pm.isIgnoringBatteryOptimizations(pkg)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        } catch (_: Throwable) {
        }

        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun startPortalService(call: PluginCall) {
        prefs.onboardingCompleted = true
        prefs.userManuallyStopped = false
        CameraForegroundService.startFromUi(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun stopPortalService(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Impossible d’arrêter le service sur un appareil géré par l’administrateur.")
            return
        }
        if (scStore.isSettingsProtectedNow()) {
            call.reject("Pacte Geo-Vault scellé : impossible d’arrêter la protection hors de votre zone carte.")
            return
        }
        if (prefs.adminProtectionEnabled && prefs.hasAdminPin()) {
            val pin = call.getString("adminPin") ?: ""
            if (!prefs.verifyAdminPin(pin)) {
                call.reject("Code administrateur requis pour arrêter le service.")
                return
            }
        }
        prefs.userManuallyStopped = true
        CameraForegroundService.stopPortal(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun enableAdminProtection(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(120_000L)
            val pin = call.getString("pin")?.trim().orEmpty()
            if (pin.length < 4 || pin.length > 12) {
                call.reject("Choisissez un code administrateur de 4 à 12 caractères.")
                return
            }
            prefs.setAdminPin(pin)
            prefs.adminProtectionEnabled = true
            prefs.userManuallyStopped = false
            prefs.appendLog("security", "Verrouillage administrateur configuré.")

            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val comp = SentinelDeviceAdminReceiver.getComponentName(context)
            if (!dpm.isAdminActive(comp)) {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Protège le service en arrière-plan contre l’arrêt ou la désinstallation sans code administrateur."
                    )
                }
                startActivityForResult(call, intent, "deviceAdminCallback")
            } else {
                call.resolve(buildPortalStateObject())
            }
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible d’activer le mode administrateur.")
        }
    }

    @ActivityCallback
    fun deviceAdminCallback(call: PluginCall?, @Suppress("UNUSED_PARAMETER") result: ActivityResult) {
        call?.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun verifyAdminPin(call: PluginCall) {
        val pin = call.getString("pin") ?: ""
        val valid = !prefs.hasAdminPin() || prefs.verifyAdminPin(pin)
        call.resolve(JSObject().apply { put("valid", valid) })
    }

    @PluginMethod
    fun disableAdminProtection(call: PluginCall) {
        if (prefs.parentManaged) {
            call.reject("Autorisation de l’administrateur requise depuis la console Web.")
            return
        }
        if (scStore.isSettingsProtectedNow()) {
            call.reject("Pacte Geo-Vault scellé : impossible de retirer les droits administrateur hors zone.")
            return
        }
        val pin = call.getString("pin") ?: ""
        if (prefs.hasAdminPin() && !prefs.verifyAdminPin(pin)) {
            call.reject("Code administrateur incorrect.")
            return
        }
        try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val comp = SentinelDeviceAdminReceiver.getComponentName(context)
            if (dpm.isAdminActive(comp)) {
                dpm.removeActiveAdmin(comp)
            }
        } catch (_: Throwable) {
        }
        prefs.clearAdminPin()
        prefs.appendLog("security", "Protection administrateur désactivée par code.")
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun updateAdminPin(call: PluginCall) {
        val currentPin = call.getString("currentPin") ?: ""
        val newPin = call.getString("newPin")?.trim().orEmpty()
        if (prefs.hasAdminPin() && !prefs.verifyAdminPin(currentPin)) {
            call.reject("Code actuel incorrect.")
            return
        }
        if (newPin.length < 4 || newPin.length > 12) {
            call.reject("Le nouveau code doit contenir 4 à 12 caractères.")
            return
        }
        prefs.setAdminPin(newPin)
        prefs.appendLog("security", "Code administrateur modifié.")
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun regeneratePairingCode(call: PluginCall) {
        prefs.regeneratePairingCode()
        CameraForegroundService.reloadSignaling(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun resetPairedController(call: PluginCall) {
        prefs.resetPairingOnly()
        CameraForegroundService.reloadSignaling(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun setAutoStartOnBoot(call: PluginCall) {
        val enabled = call.getBoolean("enabled", true) ?: true
        prefs.autoStartOnBoot = enabled
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun upsertAccessProfile(call: PluginCall) {
        try {
            val id = call.getString("id")
            val name = call.getString("name") ?: ""
            val role = call.getString("role") ?: "guest"
            val code = call.getString("code") ?: ""
            val enabled = call.getBoolean("enabled", true) ?: true
            val expiresAt: Long? = if (call.data.isNull("expiresAt")) {
                null
            } else {
                call.data.optLong("expiresAt", -1L).takeIf { it > 0L }
            }
            val allowAudio = call.getBoolean("allowAudio", true) ?: true
            val allowSwitchCamera = call.getBoolean("allowSwitchCamera", true) ?: true
            val allowScreenShare = call.getBoolean("allowScreenShare", false) ?: false
            val allowContacts = call.getBoolean("allowContacts", false) ?: false
            val allowLocation = call.getBoolean("allowLocation", false) ?: false
            val allowDeviceInfo = call.getBoolean("allowDeviceInfo", true) ?: true
            val allowIntercom = call.getBoolean("allowIntercom", true) ?: true
            val allowSmsRelay = call.getBoolean("allowSmsRelay", false) ?: false
            val allowDeviceControl = call.getBoolean("allowDeviceControl", false) ?: false

            prefs.upsertAccessProfile(
                id = id,
                name = name,
                role = role,
                rawCode = code,
                enabled = enabled,
                expiresAt = expiresAt,
                allowAudio = allowAudio,
                allowSwitchCamera = allowSwitchCamera,
                allowScreenShare = allowScreenShare,
                allowContacts = allowContacts,
                allowLocation = allowLocation,
                allowDeviceInfo = allowDeviceInfo,
                allowIntercom = allowIntercom,
                allowSmsRelay = allowSmsRelay,
                allowDeviceControl = allowDeviceControl
            )
            CameraForegroundService.syncAccessChannels(context)
            call.resolve(buildPortalStateObject())
        } catch (e: IllegalArgumentException) {
            call.reject(e.message ?: "Paramètres invalides")
        } catch (t: Throwable) {
            call.reject(t.message ?: "Erreur enregistrement profil")
        }
    }

    @PluginMethod
    fun toggleAccessProfile(call: PluginCall) {
        val id = call.getString("id")
        val enabled = call.getBoolean("enabled", true) ?: true
        if (id.isNullOrEmpty()) {
            call.reject("Identifiant de profil manquant")
            return
        }
        prefs.toggleAccessProfile(id, enabled)
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun deleteAccessProfile(call: PluginCall) {
        val id = call.getString("id")
        if (id.isNullOrEmpty()) {
            call.reject("Identifiant de profil manquant")
            return
        }
        prefs.deleteAccessProfile(id)
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun kickActiveViewer(call: PluginCall) {
        CameraForegroundService.kickActiveViewer()
        call.resolve(buildPortalStateObject())
    }

    /* ==================== V28 SELF-CONTROL GEO-VAULT & LOCAL DNS/VPN METHODS ==================== */

    private fun buildSelfControlStateJs(): JSObject {
        scStore.checkAndAnchorMonotonicClock()
        val json = scStore.toJson(
            vpnActive = SentinelDnsVpnService.isVpnActive
        )
        json.put("vpnConsented", SentinelDnsVpnService.hasVpnConsent(context))
        return JSObject(json.toString())
    }

    @PluginMethod
    fun getSelfControlState(call: PluginCall) {
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun updateSelfControlConfig(call: PluginCall) {
        try {
            val payload = JSONObject(call.data.toString())
            val (ok, err) = scStore.applyConfigPatch(payload)
            if (!ok) {
                call.reject(err ?: "Modification refusée : Pacte Geo-Vault scellé hors de votre zone carte.")
                return
            }
            if (scStore.selfControlEnabled) {
                prefs.onboardingCompleted = true
                prefs.userManuallyStopped = false
                CameraForegroundService.startFromUi(context)
            }
            if (scStore.dnsVpnEnabled) {
                SentinelDnsVpnService.reloadRules(context)
            } else {
                SentinelDnsVpnService.stopService(context)
            }
            CameraForegroundService.syncAccessChannels(context)
            call.resolve(buildSelfControlStateJs())
        } catch (t: Throwable) {
            call.reject(t.message ?: "Erreur mise à jour auto-contrôle.")
        }
    }

    @PluginMethod
    fun sealSelfControlPact(call: PluginCall) {
        val lat = call.getDouble("latitude") ?: 0.0
        val lng = call.getDouble("longitude") ?: 0.0
        val radiusM = call.getInt("radiusMeters", 100) ?: 100
        val label = call.getString("label") ?: "Zone de déverrouillage"
        val dwellSec = call.getInt("dwellSeconds", 180) ?: 180
        val coolingHours = call.getInt("coolingOffHours", 0) ?: 0
        val partnerCode = call.getString("partnerCode")
        val qrSecret = call.getString("qrSecret")
        val partnerTopic = call.getString("partnerAlertTopic")

        val (ok, msg) = scStore.sealPact(
            lat = lat,
            lng = lng,
            radiusM = radiusM,
            label = label,
            dwellSec = dwellSec,
            coolingHours = coolingHours,
            partnerRawCode = partnerCode,
            qrRawSecret = qrSecret,
            partnerTopic = partnerTopic
        )
        if (!ok) {
            call.reject(msg)
            return
        }
        prefs.onboardingCompleted = true
        prefs.userManuallyStopped = false
        CameraForegroundService.startFromUi(context)
        if (scStore.dnsVpnEnabled) {
            SentinelDnsVpnService.ensureRunningIfEnabled(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        val res = buildSelfControlStateJs()
        res.put("message", msg)
        call.resolve(res)
    }

    @PluginMethod
    fun unsealSelfControlPact(call: PluginCall) {
        val (ok, msg) = scStore.unsealPactIfAllowed()
        if (!ok) {
            call.reject(msg)
            return
        }
        CameraForegroundService.syncAccessChannels(context)
        val res = buildSelfControlStateJs()
        res.put("message", msg)
        call.resolve(res)
    }

    @PluginMethod
    fun startGeoUnlockWatch(call: PluginCall) {
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun stopGeoUnlockWatch(call: PluginCall) {
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun requestCoolingOffUnlock(call: PluginCall) {
        val (ok, msg) = scStore.requestCoolingOff()
        if (!ok) {
            call.reject(msg)
            return
        }
        val res = buildSelfControlStateJs()
        res.put("message", msg)
        call.resolve(res)
    }

    @PluginMethod
    fun cancelCoolingOffUnlock(call: PluginCall) {
        scStore.cancelCoolingOff()
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun unlockWithPartnerCode(call: PluginCall) {
        val code = call.getString("code")?.trim().orEmpty()
        if (code.isEmpty()) {
            call.reject("Saisissez la clé d’urgence du partenaire.")
            return
        }
        if (!scStore.verifyPartnerCodeAndUnlock(code)) {
            call.reject("Clé d’urgence partenaire incorrecte.")
            return
        }
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun unlockWithQrSecret(call: PluginCall) {
        val secret = call.getString("secret")?.trim().orEmpty()
        if (secret.isEmpty()) {
            call.reject("Code QR / badge requis.")
            return
        }
        if (!scStore.verifyQrSecretAndUnlock(secret)) {
            call.reject("Badge QR / NFC invalide.")
            return
        }
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun applySelfControlPreset(call: PluginCall) {
        val presetId = call.getString("presetId")?.trim().orEmpty()
        if (presetId.isEmpty()) {
            call.reject("Profil manquant.")
            return
        }
        scStore.applyPreset(presetId)
        prefs.onboardingCompleted = true
        prefs.userManuallyStopped = false
        CameraForegroundService.startFromUi(context)
        if (scStore.dnsVpnEnabled) {
            SentinelDnsVpnService.reloadRules(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        call.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun startNuclearDetox(call: PluginCall) {
        val hours = call.getInt("hours", 24) ?: 24
        val (ok, msg) = scStore.startNuclearDetox(hours)
        if (!ok) {
            call.reject(msg)
            return
        }
        prefs.onboardingCompleted = true
        prefs.userManuallyStopped = false
        CameraForegroundService.startFromUi(context)
        if (scStore.dnsVpnEnabled) {
            SentinelDnsVpnService.reloadRules(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        val res = buildSelfControlStateJs()
        res.put("message", msg)
        call.resolve(res)
    }

    @PluginMethod
    fun stopNuclearDetox(call: PluginCall) {
        val (ok, msg) = scStore.stopNuclearDetoxIfAllowed()
        if (!ok) {
            call.reject(msg)
            return
        }
        if (scStore.dnsVpnEnabled) {
            SentinelDnsVpnService.reloadRules(context)
        }
        CameraForegroundService.syncAccessChannels(context)
        val res = buildSelfControlStateJs()
        res.put("message", msg)
        call.resolve(res)
    }

    @PluginMethod
    fun requestVpnPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            val prepIntent = VpnService.prepare(context)
            if (prepIntent == null) {
                scStore.dnsVpnEnabled = true
                SentinelDnsVpnService.ensureRunningIfEnabled(context)
                call.resolve(buildSelfControlStateJs())
                return
            }
            startActivityForResult(call, prepIntent, "vpnPermissionCallback")
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible d’autoriser le pare-feu VPN local.")
        }
    }

    @ActivityCallback
    fun vpnPermissionCallback(call: PluginCall?, result: ActivityResult) {
        if (result.resultCode == Activity.RESULT_OK) {
            scStore.dnsVpnEnabled = true
            SentinelDnsVpnService.ensureRunningIfEnabled(context)
        }
        call?.resolve(buildSelfControlStateJs())
    }

    @PluginMethod
    fun requestActivityRecognitionPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(90_000L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                requestPermissionForAlias("activityRecognition", call, "activityRecCallback")
            } else {
                call.resolve(buildPortalStateObject())
            }
        } catch (_: Throwable) {
            call.resolve(buildPortalStateObject())
        }
    }

    @PermissionCallback
    fun activityRecCallback(call: PluginCall) {
        call.resolve(buildPortalStateObject())
    }

    @PluginMethod
    fun getInstalledUserApps(call: PluginCall) {
        Thread {
            try {
                val pm = context.packageManager
                val launchIntent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolved = pm.queryIntentActivities(launchIntent, 0)
                val seen = HashSet<String>()
                val list = ArrayList<Pair<String, String>>()
                for (ri in resolved) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == context.packageName || !seen.add(pkg)) continue
                    val label = try {
                        ri.loadLabel(pm).toString().trim().ifEmpty { pkg }
                    } catch (_: Throwable) {
                        pkg
                    }
                    list.add(Pair(pkg, label))
                }
                list.sortBy { it.second.lowercase() }
                val arr = JSArray()
                for ((pkg, label) in list) {
                    arr.put(JSObject().apply {
                        put("packageName", pkg)
                        put("appName", label)
                    })
                }
                call.resolve(JSObject().apply { put("apps", arr) })
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de lister les applications.")
            }
        }.start()
    }

    private fun buildPermissionStatusObject(): JSObject {
        val camGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val contactsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        val locationGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val bgLocationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            locationGranted
        }

        val readSmsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        val smsGranted = readSmsGranted

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)

        return JSObject().apply {
            put("camera", camGranted)
            put("microphone", micGranted)
            put("notifications", notifGranted)
            put("batteryOptimizationIgnored", batteryIgnored)
            put("contacts", contactsGranted)
            put("location", locationGranted)
            put("backgroundLocation", bgLocationGranted)
            put("sms", smsGranted)
            put("readSms", readSmsGranted)
            put("callLog", CallLogHelper.hasCallLogPermission(context))
            put("callScreening", CallLogHelper.hasCallScreeningRole(context))
            put("writeSettings", SystemControlHelper.canWriteSystemSettings(context))
            put("notificationListener", SentinelNotificationService.isNotificationAccessEnabled(context))
            put("gallery", GalleryHelper.hasGalleryPermission(context))
            put("storageManage", GalleryHelper.hasStorageManagePermission(context))
            put("usageAccess", ScreenTimeHelper.hasUsageAccess(context))
            put("overlay", ScreenTimeHelper.hasOverlayPermission(context))
            put("accessibilityService", SentinelAccessibilityService.isAccessibilityEnabled(context))
            put("vpnConsent", SentinelDnsVpnService.hasVpnConsent(context))
            put(
                "activityRecognition",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACTIVITY_RECOGNITION
                    ) == PackageManager.PERMISSION_GRANTED
                } else true
            )
            put("screenShareReady", CameraForegroundService.hasActiveScreenProjectionConsent())
        }
    }

    private fun buildPortalStateObject(): JSObject {
        val running = CameraForegroundService.isRunning
        val streaming = CameraForegroundService.isStreaming
        val lockoutRem = (prefs.lockoutUntil - System.currentTimeMillis()).coerceAtLeast(0L)

        val portalState = when {
            !running -> "stopped"
            lockoutRem > 0L -> "locked"
            streaming -> "streaming"
            else -> "standby"
        }

        val batIntent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val logsArray = JSArray()
        for (item in prefs.getLogs()) {
            logsArray.put(
                JSObject().apply {
                    put("timestamp", item.timestamp)
                    put("level", item.level)
                    put("message", item.message)
                }
            )
        }

        val profilesArray = JSArray()
        for (p in prefs.getAccessProfiles()) {
            profilesArray.put(
                JSObject().apply {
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

        val globalSharesObj = JSObject().apply {
            put("allowScreenShare", prefs.globalAllowScreenShare)
            put("allowContacts", prefs.globalAllowContacts)
            put("allowLocation", prefs.globalAllowLocation)
            put("allowLocationHistory", prefs.globalAllowLocationHistory)
            put("gpsTrackingMode", prefs.gpsTrackingMode)
            put("allowDeviceInfo", prefs.globalAllowDeviceInfo)
            put("allowIntercom", prefs.globalAllowIntercom)
            put("allowSmsRelay", prefs.globalAllowSmsRelay)
            put("allowDeviceControl", prefs.globalAllowDeviceControl)
            put("allowGallery", prefs.globalAllowGallery)
            put("screenShareReady", CameraForegroundService.hasActiveScreenProjectionConsent())
        }

        return JSObject().apply {
            put("onboardingCompleted", prefs.onboardingCompleted)
            put("serviceRunning", running)
            put("portalState", portalState)
            put("pairingCode", prefs.pairingCode)
            put("deviceId", prefs.deviceId)
            put("deviceName", prefs.deviceName)
            put("deviceManufacturer", getFormattedManufacturer())
            put("manufacturerTip", getManufacturerBatteryTip())
            put("oemBatterySetupDone", prefs.oemBatterySetupDone)
            put("paired", prefs.hasAnyAuthorizedToken())
            put("pairedTokenId", prefs.pairedTokenId)
            put("sasCode", prefs.sasCode)
            put("sasSymbols", prefs.sasSymbols)
            put("mqttConnected", CameraForegroundService.mqttConnected)
            put("activeBroker", CameraForegroundService.activeBrokerLabel)
            put("batteryLevel", batteryPct)
            put("isCharging", isCharging)
            put("cameraFacing", CameraForegroundService.currentFacing)
            put("mediaMode", CameraForegroundService.currentMediaMode)
            put("micEnabled", CameraForegroundService.currentMic)
            put("intercomActive", CameraForegroundService.intercomActive)
            put("gpsTrackerState", CameraForegroundService.gpsTrackerState)
            put("gpsPointsCount", CameraForegroundService.gpsPointsCount)
            put("gpsTodayPointsCount", CameraForegroundService.gpsTodayPointsCount)
            put("gpsLastFixTs", CameraForegroundService.gpsLastFixTs)
            put("hardwareKeystoreReady", KeystoreVault.isHardwareKeystoreReady())
            put("pfsEnabled", CameraForegroundService.lastSessionPfs)
            put("adminProtectionEnabled", prefs.adminProtectionEnabled)
            put("hasAdminPin", prefs.hasAdminPin())
            put("activeAppLocksCount", prefs.getActiveAppLockRules().size)
            put("screenPausedUntilMs", prefs.screenPausedUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
            put("parentFreeModeUntilMs", prefs.getEffectiveFreeModeUntilMs())
            put("curfewEnabled", prefs.curfewEnabled)
            put("lostModeEnabled", prefs.lostModeEnabled)
            put("blockSettingsAndStore", prefs.blockSettingsAndStore)
            put("schoolModeUntilMs", prefs.schoolModeUntilMs.takeIf { it > System.currentTimeMillis() } ?: 0L)
            put("securityAlertsCount", prefs.getSecurityEvents().size)
            put("aiBlurFaces", prefs.aiBlurFaces)
            put("aiBlurNsfw", prefs.aiBlurNsfw)
            put("aiNsfwStrict", prefs.aiNsfwStrict)
            put("aiShieldRunning", CameraForegroundService.aiShieldActive)
            put("aiShieldAutonomous", CameraForegroundService.aiShieldAutonomous)
            put("timelineCaptureEnabled", prefs.timelineCaptureEnabled)
            put("timelineRunning", CameraForegroundService.timelineActive)
            put("parentManaged", prefs.parentManaged)
            put("selfControlEnabled", if (::scStore.isInitialized) scStore.selfControlEnabled else false)
            put("pactSealed", if (::scStore.isInitialized) scStore.pactSealed else false)
            put("dnsVpnRunning", SentinelDnsVpnService.isVpnActive)
            put("parentSubscribedTopicsCount", prefs.getParentSubscribedTopics().size)
            put("parentPushConnected", ParentAlertPushHelper.subscriberConnected)
            put("childAlertTopic", ParentAlertPushHelper.deriveChildAlertTopic(prefs.pairingCode))
            put("unpairRequestPending", prefs.unpairRequestPending)
            put("unpairRequestedAt", prefs.unpairRequestedAt)
            put("pairStatus", CameraForegroundService.pairStatus)
            put(
                "deviceAdminActive",
                try {
                    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    dpm.isAdminActive(SentinelDeviceAdminReceiver.getComponentName(context))
                } catch (_: Throwable) {
                    false
                }
            )
            put("autoStartOnBoot", prefs.autoStartOnBoot)
            put("canInstallUpdates", com.sentinelcam.app.service.AppUpdateHelper.canInstallPackages(context))
            put("appVersionName", com.sentinelcam.app.service.AppUpdateHelper.getCurrentVersionInfo(context).first)
            put("failedAttempts", prefs.failedAttempts)
            put("lockoutRemainingMs", lockoutRem)
            put("permissions", buildPermissionStatusObject())
            put("globalShares", globalSharesObj)
            put("logs", logsArray)
            put("accessProfiles", profilesArray)
            put("activeViewerName", CameraForegroundService.activeViewerName ?: JSONObject.NULL)
            put("activeViewerRole", CameraForegroundService.activeViewerRole ?: JSONObject.NULL)
            put("activeViewerExpiresAt", CameraForegroundService.activeViewerExpiresAt ?: JSONObject.NULL)
        }
    }

    @PluginMethod
    fun localAiAction(call: PluginCall) {
        val action = call.getString("action", "status") ?: "status"
        Thread {
            try {
                val appCtx = context.applicationContext
                val store = com.sentinelcam.app.ai.LocalAiStore(appCtx)
                var opOk = true
                var opMessage: String? = null

                when (action) {
                    "update_config" -> {
                        if (call.data.has("enabled")) store.enabled = call.getBoolean("enabled", store.enabled) ?: store.enabled
                        if (call.data.has("autonomousLoopEnabled")) store.autonomousLoopEnabled = call.getBoolean("autonomousLoopEnabled", store.autonomousLoopEnabled) ?: store.autonomousLoopEnabled
                        if (call.data.has("allowFullControl")) store.allowFullControl = call.getBoolean("allowFullControl", store.allowFullControl) ?: store.allowFullControl
                        call.getString("engineMode")?.takeIf { it.isNotBlank() }?.let { store.engineMode = it }
                        call.getString("aiName")?.takeIf { it.isNotBlank() }?.let { store.aiName = it }
                        call.getString("cloudProvider")?.takeIf { it.isNotBlank() }?.let { store.cloudProvider = it }
                        if (call.data.has("cloudApiKey")) store.cloudApiKey = call.getString("cloudApiKey", "") ?: ""
                        if (call.data.has("cloudModel")) store.cloudModel = call.getString("cloudModel", "") ?: ""
                        if (call.data.has("cloudBaseUrl")) store.cloudBaseUrl = call.getString("cloudBaseUrl", "") ?: ""
                        call.getString("selectedModelId")?.takeIf { it.isNotBlank() }?.let { store.selectedModelId = it }
                        call.getString("backendPreference")?.takeIf { it.isNotBlank() }?.let { store.backendPreference = it }
                        call.getString("personality")?.takeIf { it.isNotBlank() }?.let { store.personality = it }
                        if (call.data.has("customDirective")) store.customDirective = call.getString("customDirective", "") ?: ""
                        if (call.data.has("checkIntervalSec")) store.checkIntervalSec = call.getInt("checkIntervalSec", store.checkIntervalSec) ?: store.checkIntervalSec
                        if (!store.enabled || store.engineMode != "local_lite") {
                            com.sentinelcam.app.ai.LocalLlmEngine.unload()
                        }
                        if (store.enabled) {
                            CameraForegroundService.ensureRunningSafely(appCtx)
                        }
                        opMessage = "Configuration IA enregistrée."
                    }
                    "test_cloud" -> {
                        val (ok, info) = com.sentinelcam.app.ai.CloudLlmClient.testConnection(
                            provider = store.cloudProvider,
                            apiKey = store.cloudApiKey,
                            customBaseUrl = store.cloudBaseUrl,
                            customModel = store.cloudModel
                        )
                        opOk = ok; opMessage = info
                    }
                    "cleanup_legacy_models" -> {
                        val n = com.sentinelcam.app.ai.LocalAiModelManager.cleanupLegacyHeavyModels(appCtx)
                        opMessage = if (n > 0) "$n ancien(s) modèle(s) lourd(s) supprimé(s)." else "Aucun ancien modèle lourd trouvé."
                    }
                    "download_model" -> {
                        val mId = call.getString("modelId")?.takeIf { it.isNotBlank() } ?: store.selectedModelId
                        store.selectedModelId = mId
                        val (ok, info) = com.sentinelcam.app.ai.LocalAiModelManager.startDownload(appCtx, mId)
                        opOk = ok; opMessage = info
                    }
                    "cancel_download" -> {
                        com.sentinelcam.app.ai.LocalAiModelManager.cancelDownload()
                        opMessage = "Téléchargement mis en pause."
                    }
                    "delete_model" -> {
                        val mId = call.getString("modelId") ?: store.selectedModelId
                        val (ok, info) = com.sentinelcam.app.ai.LocalAiModelManager.deleteModel(appCtx, mId)
                        opOk = ok; opMessage = info
                    }
                    "load_model" -> {
                        val mId = call.getString("modelId")?.takeIf { it.isNotBlank() } ?: store.selectedModelId
                        store.selectedModelId = mId
                        val (ok, info) = com.sentinelcam.app.ai.LocalLlmEngine.ensureLoaded(appCtx, mId, store.backendPreference)
                        opOk = ok; opMessage = info
                    }
                    "unload_model" -> {
                        com.sentinelcam.app.ai.LocalLlmEngine.unload()
                        opMessage = "Modèle déchargé de la RAM."
                    }
                    "chat" -> {
                        val txt = call.getString("text", "")?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            com.sentinelcam.app.ai.AutonomousHumanAiController.handleUserChatMessage(appCtx, txt)
                        }
                    }
                    "analyze_now" -> {
                        com.sentinelcam.app.ai.AutonomousHumanAiController.runAutonomousEvaluation(
                            context = appCtx,
                            trigger = "manual_analyze",
                            forceNow = true
                        )
                        opMessage = "Analyse IA Locale terminée."
                    }
                    "release_all" -> {
                        val (ok, info) = com.sentinelcam.app.ai.AutonomousHumanAiController.releaseAllAiControls(appCtx)
                        opOk = ok; opMessage = info
                    }
                    "clear_chat" -> store.clearChat()
                    "clear_decisions" -> store.clearDecisions()
                    "clear_memory" -> {
                        store.clearMemoryNotes()
                        store.clearActivePromise()
                        store.trustScore = 65
                        store.mood = "calme"
                        opMessage = "Mémoire réinitialisée."
                    }
                }

                val resJson = store.buildFullStatusJson().apply {
                    put("type", "DATA_LOCAL_AI_STATUS")
                    put("requestId", "native")
                    put("ok", opOk)
                    if (!opMessage.isNullOrBlank()) put("message", opMessage)
                }
                val ret = JSObject(resJson.toString())
                call.resolve(ret)
            } catch (t: Throwable) {
                call.reject("Erreur IA Locale : ${t.message}")
            }
        }.start()
    }
}
