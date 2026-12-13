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
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.result.ActivityResult
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import com.sentinelcam.app.coach.CoachControlExecutor
import com.sentinelcam.app.coach.CoachEventEngine
import com.sentinelcam.app.coach.CoachLlmClient
import com.sentinelcam.app.coach.CoachNotificationHelper
import com.sentinelcam.app.coach.CoachOfflineBrain
import com.sentinelcam.app.coach.CoachPhotoBankHelper
import com.sentinelcam.app.coach.CoachStore
import com.sentinelcam.app.control.ParentAlertPushHelper
import com.sentinelcam.app.control.ScreenTimeHelper
import com.sentinelcam.app.control.SentinelAccessibilityService
import com.sentinelcam.app.control.SystemControlHelper
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.crypto.KeystoreVault
import com.sentinelcam.app.data.GalleryHelper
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
            alias = "galleryModern",
            strings = [
                "android.permission.READ_MEDIA_IMAGES"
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

    private val coachPushExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val coachStateListener: () -> Unit = {
        coachPushExecutor.execute {
            try {
                val json = CoachEventEngine.buildCoachStateJson(context)
                val js = JSObject(json.toString())
                activity?.runOnUiThread {
                    try {
                        notifyListeners("coachStateChanged", js)
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    override fun load() {
        super.load()
        prefs = PortalPreferences(context)
        scStore = SelfControlStore(context)
        CameraForegroundService.addStateListener(serviceStateListener)
        CoachEventEngine.addStateListener(coachStateListener)
    }

    override fun handleOnDestroy() {
        CameraForegroundService.removeStateListener(serviceStateListener)
        CoachEventEngine.removeStateListener(coachStateListener)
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
        val sendGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        val readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        prefs.globalAllowSmsRelay = sendGranted
        if (sendGranted || readGranted) {
            prefs.appendLog("security", "Autorisation SMS mise à jour.")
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
                "Fin anticipée de la période d’accès libre — règles réactivées."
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

    /* ==================== V37 AUTONOMOUS AI COACH BRIDGE ==================== */

    private fun resolveCoachState(call: PluginCall) {
        try {
            val json = CoachEventEngine.buildCoachStateJson(context)
            call.resolve(JSObject(json.toString()))
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible de charger l’état du Coach.")
        }
    }

    @PluginMethod
    fun getCoachState(call: PluginCall) {
        Thread { resolveCoachState(call) }.start()
    }

    @PluginMethod
    fun setupCoachContract(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                val coachName = call.getString("coachName", "Léa")?.trim().orEmpty().ifEmpty { "Léa" }
                val userName = call.getString("userName", "")?.trim().orEmpty()
                val rawPers = call.getString("gfPersonality", "caline")?.trim().orEmpty()
                val gfPersonality = if (rawPers in setOf("caline", "taquine", "romantique", "complice")) rawPers else "caline"
                val geminiKey = call.getString("geminiApiKey", "")?.trim().orEmpty()
                val groqKey = call.getString("groqApiKey", "")?.trim().orEmpty()
                val avatarDataUrl = call.getString("avatarDataUrl", "")?.trim().orEmpty()
                val photoBankPath = call.getString("photoBankFolderPath", "")?.trim().orEmpty()
                val voiceStyle = call.getString("voiceStyle", "teasing")?.trim().orEmpty()
                    .let { if (it in setOf("direct", "teasing", "mentor")) it else "teasing" }
                val customBio = call.getString("customBio", "")?.trim().orEmpty()

                if (avatarDataUrl.isNotEmpty()) {
                    store.saveAvatarFromDataUrl(avatarDataUrl)
                }
                if (photoBankPath.isNotEmpty()) {
                    store.photoBankFolderPath = photoBankPath
                    CoachPhotoBankHelper.invalidateCache()
                }
                if (geminiKey.isNotEmpty() && geminiKey != "__KEEP__") {
                    store.geminiApiKey = geminiKey
                }
                if (groqKey.isNotEmpty() && groqKey != "__KEEP__") {
                    store.groqApiKey = groqKey
                }

                store.coachEnabled = true
                store.coachName = coachName
                store.userName = userName
                store.gfPersonality = gfPersonality
                store.voiceStyle = voiceStyle
                store.customBio = customBio
                store.migrateToGirlfriendV53(context, prefs)

                prefs.parentManaged = false
                prefs.onboardingCompleted = true
                prefs.userManuallyStopped = false
                prefs.autoStartOnBoot = true

                CameraForegroundService.startFromUi(context)
                CoachEventEngine.start(context)
                CoachNotificationHelper.ensureChannel(context)

                if (store.db.queryRecentMessages(1).isEmpty()) {
                    val uGreeting = if (userName.isNotEmpty()) " $userName" else ""
                    val intro1 = "Coucou$uGreeting ❤️ C’est $coachName, trop contente qu’on se retrouve enfin ici !"
                    val intro2 = "Tu peux me parler de tout, me demander des photos ou vidéos de ma galerie, ou me dire de rester affichée sur ton écran aussi longtemps que tu veux 😘"
                    CoachEventEngine.postProactiveCoachMessage(context, store, intro1, notify = false)
                    CoachEventEngine.postProactiveCoachMessage(context, store, intro2, notify = false)
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’activer Mimi IA.")
            }
        }.start()
    }

    @PluginMethod
    fun sendCoachMessage(call: PluginCall) {
        val text = call.getString("text", "")?.trim().orEmpty()
        if (text.isEmpty()) {
            call.reject("Message vide.")
            return
        }
        Thread {
            try {
                CoachEventEngine.handleUserMessage(context, text, notifyReply = false)
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Erreur d’envoi.")
            }
        }.start()
    }

    @PluginMethod
    fun acceptCoachQuote(call: PluginCall) {
        val quoteId = call.getString("quoteId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = CoachControlExecutor.acceptQuote(context, quoteId)
            CoachEventEngine.notifyCoachStateChanged()
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun declineCoachQuote(call: PluginCall) {
        val quoteId = call.getString("quoteId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = CoachControlExecutor.declineQuote(context, quoteId)
            CoachEventEngine.notifyCoachStateChanged()
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun startCoachChallenge(call: PluginCall) {
        val id = call.getString("challengeId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = CoachControlExecutor.startChallenge(context, id)
            CoachEventEngine.notifyCoachStateChanged()
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun completeCoachChallenge(call: PluginCall) {
        val id = call.getString("challengeId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = CoachControlExecutor.completeChallengeNow(context, id)
            CoachEventEngine.notifyCoachStateChanged()
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun coachDepositSavings(call: PluginCall) {
        val amount = call.getInt("amount") ?: 50
        Thread {
            val store = CoachStore(context)
            val (ok, msg) = store.depositToSavings(amount)
            if (ok) {
                store.adjustMood(-4, "A placé $amount ${store.currencyLabel} en épargne")
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } else {
                call.reject(msg)
            }
        }.start()
    }

    @PluginMethod
    fun coachWithdrawSavings(call: PluginCall) {
        val amount = call.getInt("amount") ?: 50
        Thread {
            val store = CoachStore(context)
            val penalty = if (store.getMoodState() == CoachStore.MOOD_INFLEXIBLE) 15 else if (store.getMoodState() == CoachStore.MOOD_SEVERITE) 10 else 0
            val (ok, msg) = store.withdrawFromSavings(amount, penalty)
            if (ok) {
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } else {
                call.reject(msg)
            }
        }.start()
    }

    private fun hasValidPinIfCoachActive(store: CoachStore, call: PluginCall): Boolean {
        if (store.v53GirlfriendMigrated) return true
        if (!store.coachEnabled) return true
        if (!prefs.hasAdminPin()) return true
        val pin = call.getString("pin", "")?.trim().orEmpty()
        return pin.isNotEmpty() && prefs.verifyAdminPin(pin)
    }

    @PluginMethod
    fun updateCoachAvatar(call: PluginCall) {
        val dataUrl = call.getString("dataUrl", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("Réglage verrouillé : saisis ton code PIN d’urgence ou demande au Conseil dans le chat.")
                return@Thread
            }
            if (dataUrl.isEmpty()) {
                store.clearAvatar()
            } else {
                val saved = store.saveAvatarFromDataUrl(dataUrl)
                if (!saved) {
                    call.reject("Image illisible.")
                    return@Thread
                }
            }
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun updateCoachApiKeys(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                if (!hasValidPinIfCoachActive(store, call)) {
                    call.reject("Accès technique verrouillé : saisis ton code PIN d’urgence pour modifier la clé API.")
                    return@Thread
                }
                call.getString("geminiApiKey")?.let {
                    if (it != "__KEEP__") {
                        store.geminiApiKey = it.trim()
                        store.geminiCooldownUntilMs = 0L
                        store.geminiLiteCooldownUntilMs = 0L
                    }
                }
                call.getString("groqApiKey")?.let {
                    if (it != "__KEEP__") {
                        store.groqApiKey = it.trim()
                        store.groqCooldownUntilMs = 0L
                    }
                }
                call.getString("preferredProvider")?.let {
                    if (it in setOf("auto", "gemini", "groq", "offline")) {
                        store.preferredProvider = it
                    }
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’enregistrer les clés.")
            }
        }.start()
    }

    @PluginMethod
    fun testCoachApiKey(call: PluginCall) {
        val provider = call.getString("provider", "gemini") ?: "gemini"
        val rawKey = call.getString("apiKey", "")?.trim().orEmpty()
        Thread {
            val st = CoachStore(context)
            val resolvedKey = if (rawKey.isEmpty() || rawKey == "__KEEP__") {
                if (provider == "groq") st.groqApiKey else st.geminiApiKey
            } else rawKey
            val (ok, msg) = CoachLlmClient.testApiKey(provider, resolvedKey)
            call.resolve(JSObject().apply {
                put("ok", ok)
                put("message", msg)
            })
        }.start()
    }

    @PluginMethod
    fun clearPendingNegotiation(call: PluginCall) {
        val store = CoachStore(context)
        store.pendingNegotiatePkg = ""
        store.pendingNegotiateAppName = ""
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun browseDeviceFolders(call: PluginCall) {
        val rawPath = call.getString("path")
        Thread {
            try {
                val res = CoachPhotoBankHelper.browseFolders(rawPath)
                val foldersArr = JSArray()
                for (f in res.folders) {
                    foldersArr.put(JSObject().apply {
                        put("name", f.name)
                        put("path", f.path)
                        put("isHidden", f.isHidden)
                        put("hasChildren", f.hasChildren)
                    })
                }
                call.resolve(JSObject().apply {
                    put("currentPath", res.currentPath)
                    put("parentPath", res.parentPath ?: JSONObject.NULL)
                    put("rootPath", res.rootPath)
                    put("photoCountRecursive", res.photoCountRecursive)
                    put("videoCountRecursive", res.videoCountRecursive)
                    put("folders", foldersArr)
                })
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de parcourir les dossiers.")
            }
        }.start()
    }

    @PluginMethod
    fun updateCoachPhotoBank(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                if (!hasValidPinIfCoachActive(store, call)) {
                    call.reject("Aucun réglage hors code PIN : saisis ton PIN d’urgence pour changer le dossier média.")
                    return@Thread
                }
                call.getString("folderPath")?.let {
                    store.photoBankFolderPath = it.trim()
                    CoachPhotoBankHelper.invalidateCache()
                }
                // All frequencies, durations & video playback stay extreme & AI-managed while Coach is active!
                if (!store.coachEnabled) {
                    call.getBoolean("videosEnabled")?.let { store.photoBankVideosEnabled = it }
                    call.getBoolean("videoAudioEnabled")?.let { store.photoBankVideoAudioEnabled = it }
                    call.getInt("mediaDropFrequency")?.let { store.mediaDropFrequency = it.coerceIn(1, 3) }
                    val minSec = call.getInt("minSec")?.coerceIn(10, 180)
                    val maxSec = call.getInt("maxSec")?.coerceIn(10, 180)
                    if (minSec != null) store.photoBankMinSec = minSec
                    if (maxSec != null) store.photoBankMaxSec = maxSec.coerceAtLeast(store.photoBankMinSec)
                    call.getBoolean("autoEnabled")?.let { store.photoBankAutoEnabled = it }
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’enregistrer la banque de photos.")
            }
        }.start()
    }

    @PluginMethod
    fun updateCoachProactivity(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Aucun réglage hors code PIN — l’IA décide de tout.")
                return@Thread
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun updateCoachVoiceProfile(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                if (store.coachEnabled) {
                    call.reject("Aucun réglage hors code PIN — seule l’IA décide de son ton et de ses règles.")
                    return@Thread
                }
                call.getString("voiceStyle")?.trim()?.let { style ->
                    if (style in setOf("direct", "teasing", "mentor")) {
                        store.voiceStyle = style
                    }
                }
                if (call.data.has("customBio")) {
                    store.customBio = call.getString("customBio", "")?.trim().orEmpty()
                }
                call.getString("coachName")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    store.coachName = it.take(24)
                }
                if (call.data.has("userName")) {
                    store.userName = call.getString("userName", "")?.trim().orEmpty().take(24)
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Mise à jour du profil vocal impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun completeCoachRitual(call: PluginCall) {
        val kind = call.getString("kind", "")?.trim()?.lowercase().orEmpty()
        Thread {
            try {
                val store = CoachStore(context)
                val arr = org.json.JSONArray().put(
                    JSONObject().put("tool", "manage_device_discipline").put("op", "complete_ritual").put("kind", kind)
                )
                val res = CoachControlExecutor.executeActionList(context, arr, store)
                if (res.firstOrNull()?.ok == true) {
                    CoachEventEngine.notifyCoachStateChanged()
                    resolveCoachState(call)
                } else {
                    call.reject(res.firstOrNull()?.detail ?: "Rituel déjà validé.")
                }
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de valider le rituel.")
            }
        }.start()
    }

    @PluginMethod
    fun lockCoachSavingsVault(call: PluginCall) {
        val days = (call.getInt("days") ?: 7).coerceIn(3, 30)
        Thread {
            try {
                val store = CoachStore(context)
                val arr = org.json.JSONArray().put(
                    JSONObject().put("tool", "manage_device_discipline").put("op", "lock_savings_vault").put("days", days)
                )
                CoachControlExecutor.executeActionList(context, arr, store)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de sceller le coffre.")
            }
        }.start()
    }

    @PluginMethod
    fun extendCoachCommitment(call: PluginCall) {
        val days = (call.getInt("days") ?: 7).coerceIn(3, 30)
        Thread {
            try {
                val store = CoachStore(context)
                val arr = org.json.JSONArray().put(
                    JSONObject().put("tool", "manage_device_discipline").put("op", "extend_commitment").put("days", days)
                )
                CoachControlExecutor.executeActionList(context, arr, store)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de prolonger le contrat.")
            }
        }.start()
    }

    @PluginMethod
    fun testCoachPhotoOrder(call: PluginCall) {
        val durSec = (call.getInt("durationSec") ?: 10).coerceIn(10, 180)
        Thread {
            try {
                val store = CoachStore(context)
                val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
                val res = CoachControlExecutor.triggerPhotoBankOrderNow(
                    context = context,
                    orderText = order,
                    durationSec = durSec,
                    rewardCredits = 30,
                    requireAck = false,
                    store = store,
                    postFollowUpChat = true,
                    preferVideo = false
                )
                if (!res.ok) {
                    call.reject(res.detail.ifBlank { "Affichage impossible." })
                    return@Thread
                }
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Test impossible.")
            }
        }.start()
    }

    /* ==================== V41 VISION PROOFS, CONTRACTS, MEMORY, FLOATING PRESENCE, VIDEOS, WALLPAPER, NOTIF SHIELD & SHOP ==================== */

    private var pendingProofTempFile: java.io.File? = null
    private var pendingProofCaption: String = ""

    @PluginMethod
    fun captureCoachPhotoProof(call: PluginCall) {
        try {
            pendingProofCaption = call.getString("caption", "")?.trim().orEmpty()
            val file = java.io.File(context.cacheDir, "coach_proof_${System.currentTimeMillis()}.jpg")
            pendingProofTempFile = file
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            grantTemporarySettingsGrace(45_000L)
            startActivityForResult(call, intent, "coachPhotoProofCallback")
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible d’ouvrir l’appareil photo.")
        }
    }

    @ActivityCallback
    fun coachPhotoProofCallback(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        val file = pendingProofTempFile
        val caption = pendingProofCaption
        pendingProofTempFile = null
        pendingProofCaption = ""
        if (result.resultCode != Activity.RESULT_OK || file == null || !file.exists() || file.length() < 1024L) {
            try { file?.delete() } catch (_: Throwable) {}
            call.reject("Capture annulée.")
            return
        }
        Thread {
            try {
                val bytes = file.readBytes()
                try { file.delete() } catch (_: Throwable) {}
                com.sentinelcam.app.coach.CoachVisionProofEngine.processLivePhotoProof(context, bytes, caption)
                resolveCoachState(call)
            } catch (t: Throwable) {
                try { file.delete() } catch (_: Throwable) {}
                call.reject(t.message ?: "Analyse photo impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun submitCoachPhotoProofDataUrl(call: PluginCall) {
        val dataUrl = call.getString("dataUrl", "")?.trim().orEmpty()
        val caption = call.getString("caption", "")?.trim().orEmpty()
        if (dataUrl.isEmpty()) {
            call.reject("Photo vide.")
            return
        }
        Thread {
            try {
                val b64 = dataUrl.substringAfter("base64,", dataUrl).trim()
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                com.sentinelcam.app.coach.CoachVisionProofEngine.processLivePhotoProof(context, bytes, caption)
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Analyse photo impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun proposeCoachContract(call: PluginCall) {
        val ruleKind = call.getString("ruleKind", com.sentinelcam.app.coach.CoachContractEngine.RULE_MONK_MODE)
            ?: com.sentinelcam.app.coach.CoachContractEngine.RULE_MONK_MODE
        val durationHours = (call.getInt("durationHours") ?: 48).coerceIn(12, 168)
        Thread {
            try {
                val store = CoachStore(context)
                com.sentinelcam.app.coach.CoachContractEngine.proposeContractInChat(context, store, ruleKind, durationHours)
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Création du contrat impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun signCoachContract(call: PluginCall) {
        val id = call.getString("contractId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = com.sentinelcam.app.coach.CoachContractEngine.signContract(context, id)
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun declineCoachContract(call: PluginCall) {
        val id = call.getString("contractId", "")?.trim().orEmpty()
        Thread {
            val (ok, msg) = com.sentinelcam.app.coach.CoachContractEngine.declineContract(context, id)
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun generateCoachWeeklyReport(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                com.sentinelcam.app.coach.CoachMemoryEngine.generateWeeklyReportNow(context, store, prefs)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Génération du bilan impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun deleteCoachLongMemory(call: PluginCall) {
        val id = call.data.optLong("id", -1L)
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Tu ne peux pas effacer sa mémoire — seule l’IA ou le PIN de réinitialisation y touche.")
                return@Thread
            }
            if (id > 0L) {
                store.db.deleteLongMemory(id)
                CoachEventEngine.notifyCoachStateChanged()
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun updateCoachAdvancedControls(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Aucun réglage hors code PIN — l’IA décide de tout (demande-lui dans le chat !).")
                return@Thread
            }
            call.getString("chatTheme")?.let {
                if (it in setOf("clean", "obsidian", "portrait_blur", "folder_blur", "velvet")) store.chatTheme = it
            }
            call.getString("wallpaperAutoMode")?.let {
                if (it in setOf("off", "daily", "mood")) store.wallpaperAutoMode = it
            }
            call.getString("wallpaperTarget")?.let {
                if (it in setOf("both", "home", "lock")) store.wallpaperTarget = it
            }
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun testCoachVideoOrder(call: PluginCall) {
        val durSec = (call.getInt("durationSec") ?: 15).coerceIn(10, 180)
        Thread {
            try {
                val store = CoachStore(context)
                val order = CoachOfflineBrain.pickPhotoOrderDirective(store)
                val res = CoachControlExecutor.triggerPhotoBankOrderNow(
                    context = context,
                    orderText = order,
                    durationSec = durSec,
                    rewardCredits = 35,
                    requireAck = false,
                    store = store,
                    postFollowUpChat = true,
                    preferVideo = true
                )
                if (!res.ok) {
                    call.reject(res.detail.ifBlank { "Aucune vidéo lisible dans le dossier configuré." })
                    return@Thread
                }
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Test vidéo impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun testCoachFloatingPresence(call: PluginCall) {
        val msg = call.getString("message", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            val spk = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store).randomOrNull()
            val text = msg.ifEmpty { "Coucou ! Je te surveille toutes les 3 secondes 👀 Viens plutôt discuter avec moi !" }
            val ok = com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.show(context, text, 9_000L, spk?.id, spk?.name)
            if (ok) resolveCoachState(call) else call.reject("Autorise la superposition par-dessus les applis.")
        }.start()
    }

    @PluginMethod
    fun applyCoachWallpaperNow(call: PluginCall) {
        val dataUrl = call.getString("dataUrl", "")?.trim().orEmpty()
        val target = call.getString("target", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("Seule l’IA décide de ton fond d’écran (demande-lui dans le chat !).")
                return@Thread
            }
            val tgt = target.ifEmpty { store.wallpaperTarget }
            val (ok, msg) = if (dataUrl.isNotEmpty()) {
                com.sentinelcam.app.coach.CoachWallpaperHelper.applyFromDataUrl(context, dataUrl, tgt)
            } else {
                com.sentinelcam.app.coach.CoachWallpaperHelper.applyRandomFromFolder(context, store, tgt)
            }
            if (ok) {
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } else {
                call.reject(msg)
            }
        }.start()
    }

    @PluginMethod
    fun requestNotificationShieldPermission(call: PluginCall) {
        try {
            grantTemporarySettingsGrace(60_000L)
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            call.resolve(buildPortalStateObject())
        } catch (t: Throwable) {
            call.reject(t.message ?: "Impossible d’ouvrir les paramètres de notifications.")
        }
    }

    @PluginMethod
    fun deliverCoachNotifDigest(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            store.db.markAllShieldedNotifsDelivered()
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun clearCoachShieldedNotifs(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            store.db.clearShieldedNotifs()
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun upsertCoachShopItem(call: PluginCall) {
        val title = call.getString("title", "")?.trim().orEmpty()
        val description = call.getString("description", "")?.trim().orEmpty()
        val price = (call.getInt("price") ?: 250).coerceIn(20, 50_000)
        val id = call.getString("id")?.trim().takeIf { !it.isNullOrEmpty() } ?: "shop-${CryptoProtocol.randomHex(4)}"
        if (title.length < 2) {
            call.reject("Nom de récompense requis.")
            return
        }
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("La boutique est gérée par l’IA (ou protégée par code PIN).")
                return@Thread
            }
            store.db.upsertShopItem(com.sentinelcam.app.coach.CoachShopItem(id, title, description, price, 0, 0L))
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun deleteCoachShopItem(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("La boutique est gérée par l’IA (ou protégée par code PIN).")
                return@Thread
            }
            if (id.isNotEmpty()) {
                store.db.deleteShopItem(id)
                CoachEventEngine.notifyCoachStateChanged()
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun redeemCoachShopItem(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            val now = System.currentTimeMillis()
            if (store.isSpendingFrozenNow(now)) {
                call.reject("Tes achats sont actuellement gelés.")
                return@Thread
            }
            val item = store.db.queryShopItems().firstOrNull { it.id == id }
            if (item == null) {
                call.reject("Récompense introuvable.")
                return@Thread
            }
            val tx = store.debit(item.price, "pass", "Privilège : ${item.title}", item.description)
            if (tx == null) {
                call.reject("Solde insuffisant (${store.balance}/${item.price} ${store.currencyLabel}).")
                return@Thread
            }
            store.db.upsertShopItem(item.copy(redeemedCount = item.redeemedCount + 1, lastRedeemedAt = now))
            val u = com.sentinelcam.app.coach.CoachVoiceStyleEngine.formatUserTag(store)
            CoachEventEngine.postProactiveCoachMessage(
                context = context,
                store = store,
                body = "Bon de privilège accordé$u : « ${item.title} » (-${item.price} ${store.currencyLabel}). Tu l’as gagné proprement — profite sans culpabilité.",
                notify = false,
                actionsJson = org.json.JSONArray().put("💎 Privilège débloqué : ${item.title}").toString()
            )
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun completeMorningRoutineNow(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            store.markMorningRoutineDone()
            store.addDisciplineXp(20)
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun deactivateCoachWithPin(call: PluginCall) {
        val pin = call.getString("pin", "")?.trim().orEmpty()
        Thread {
            try {
                val store = CoachStore(context)
                val now = System.currentTimeMillis()
                val periodExpired = store.commitmentEndMs > 0L && now >= store.commitmentEndMs
                val pinValid = !prefs.hasAdminPin() || prefs.verifyAdminPin(pin)
                if (!periodExpired && !pinValid) {
                    call.reject("Code PIN d’urgence incorrect.")
                    return@Thread
                }
                // V42 NON-DESTRUCTIVE PAUSE: unlocks the entire phone cleanly while preserving 100% of
                // configuration, Council members, avatars, API keys, folder, XP & long-term memory!
                com.sentinelcam.app.coach.CoachMediaQuarantineHelper.releaseAllNow(context, store)
                com.sentinelcam.app.coach.CoachScreenTintOverlay.hide()
                com.sentinelcam.app.coach.CoachNightMotionGuard.stop()
                com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachSimulatedCallOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachFrictionOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachAudioControlHelper.stopObserver()
                com.sentinelcam.app.coach.CoachLiveTakeoverAgent.abortNow("pin_pause")
                com.sentinelcam.app.coach.CoachFrictionGateActivity.clearAllGrace()
                com.sentinelcam.app.coach.CoachScrollQuotaEngine.resetAllSessions()
                store.pauseWithoutReset(now)

                prefs.parentManaged = false
                prefs.clearAllAppLocks()
                prefs.setBlockedAppCategories(emptySet())
                prefs.curfewEnabled = false
                prefs.screenPausedUntilMs = 0L
                prefs.schoolModeUntilMs = 0L
                prefs.readOnlyUntilMs = 0L
                scStore.dnsVpnEnabled = false
                scStore.nuclearDetoxUntilMs = 0L
                SentinelDnsVpnService.stopService(context)
                com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
                com.sentinelcam.app.control.ReadOnlyScreenOverlay.hide()
                CameraForegroundService.stopPortal(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Erreur de mise en pause.")
            }
        }.start()
    }

    @PluginMethod
    fun resumeCoachAfterPause(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                val now = System.currentTimeMillis()
                store.resumeFromEmergencyPause(now)
                store.enforceFullAutonomousControlSuite(prefs, force = true)

                prefs.parentManaged = true
                prefs.onboardingCompleted = true
                prefs.userManuallyStopped = false
                prefs.autoStartOnBoot = true
                prefs.surgicalSettingsPinEnabled = true
                prefs.backdoorGuardEnabled = true
                prefs.multiWindowGuardEnabled = true
                prefs.settingsUnlockUntilMs = 0L

                val lockUntil = maxOf(store.commitmentEndMs, now + 7L * 24L * 3600_000L)
                for (p in store.getManagedDistractionPackages()) {
                    val label = ScreenTimeHelper.resolveAppName(context.packageManager, p)
                    prefs.setAppLockRule(p, label, lockUntil)
                }
                if (scStore.getDnsCategories().isNotEmpty() && SentinelDnsVpnService.hasVpnConsent(context)) {
                    scStore.dnsVpnEnabled = true
                    SentinelDnsVpnService.ensureRunningIfEnabled(context)
                }

                CameraForegroundService.startFromUi(context)
                CameraForegroundService.syncAccessChannels(context)
                CoachEventEngine.start(context)

                val u = com.sentinelcam.app.coach.CoachVoiceStyleEngine.formatUserTag(store)
                val members = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store)
                val lead = members.first()
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Te revoilà$u. On a gardé toute ta configuration et surtout toute notre mémoire — y compris ta pause au code d’urgence (${store.emergencyPauseCount}×). On reprend les choses sérieusement.",
                    notify = false,
                    actionsJson = org.json.JSONArray().put("🔄 Reprise · Mémoire conservée").toString(),
                    speakerId = lead.id,
                    speakerName = lead.name
                )
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de réactiver.")
            }
        }.start()
    }

    @PluginMethod
    fun factoryResetCoachWithPin(call: PluginCall) {
        val pin = call.getString("pin", "")?.trim().orEmpty()
        Thread {
            try {
                val store = CoachStore(context)
                val pinValid = !prefs.hasAdminPin() || prefs.verifyAdminPin(pin)
                if (!pinValid) {
                    call.reject("Code PIN d’urgence incorrect.")
                    return@Thread
                }
                com.sentinelcam.app.coach.CoachMediaQuarantineHelper.releaseAllNow(context, store)
                com.sentinelcam.app.coach.CoachScreenTintOverlay.hide()
                com.sentinelcam.app.coach.CoachNightMotionGuard.stop()
                com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachSimulatedCallOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachFrictionOverlay.dismissNow()
                com.sentinelcam.app.coach.CoachAudioControlHelper.stopObserver()
                com.sentinelcam.app.coach.CoachLiveTakeoverAgent.abortNow("pin_pause")
                com.sentinelcam.app.coach.CoachFrictionGateActivity.clearAllGrace()
                com.sentinelcam.app.coach.CoachScrollQuotaEngine.resetAllSessions()
                store.deactivateAndResetAll()
                prefs.revokeAllParentRightsAndReset()
                scStore.dnsVpnEnabled = false
                scStore.nuclearDetoxUntilMs = 0L
                SentinelDnsVpnService.stopService(context)
                com.sentinelcam.app.control.AccessibilityPinShieldOverlay.hide()
                com.sentinelcam.app.control.ReadOnlyScreenOverlay.hide()
                CameraForegroundService.stopPortal(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Réinitialisation impossible.")
            }
        }.start()
    }

    /* ==================== V42 PRIVATE COUNCIL, SIMULATED CALL, MEDIA QUARANTINE & RESTORED CONTROLS ==================== */

    @PluginMethod
    fun upsertCouncilMember(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                if (!hasValidPinIfCoachActive(store, call)) {
                    call.reject("Aucun réglage hors code PIN : saisis ton code PIN pour modifier le Conseil.")
                    return@Thread
                }
                val all = com.sentinelcam.app.coach.CoachCouncilEngine.ensureDefaultCouncil(store)
                val rawId = call.getString("id")?.trim().orEmpty()
                val existing = all.firstOrNull { it.id == rawId }
                if (existing == null && all.size >= 5) {
                    call.reject("Le Conseil Privé est limité à 5 personnalités maximum.")
                    return@Thread
                }
                val id = existing?.id ?: "m-${CryptoProtocol.randomHex(4)}"
                val name = call.getString("name", existing?.name ?: "Chloé")?.trim().orEmpty().take(24)
                if (name.length < 2) {
                    call.reject("Prénom trop court.")
                    return@Thread
                }
                val roleKey = call.getString("roleKey", existing?.roleKey ?: "mentor")
                    ?.takeIf { it in com.sentinelcam.app.coach.CoachCouncilEngine.ROLE_PRESETS.keys } ?: "mentor"
                val preset = com.sentinelcam.app.coach.CoachCouncilEngine.ROLE_PRESETS[roleKey]
                val roleLabel = call.getString("roleLabel", existing?.roleLabel ?: preset?.first ?: "Coach")
                    ?.trim().orEmpty().ifEmpty { preset?.first ?: "Coach" }
                val strictness = (call.getInt("strictness") ?: existing?.strictness ?: 3).coerceIn(1, 4)
                val voiceStyle = call.getString("voiceStyle", existing?.voiceStyle ?: "teasing")
                    ?.takeIf { it in setOf("direct", "teasing", "mentor") } ?: "teasing"
                val note = call.getString("personalityNote", existing?.personalityNote ?: preset?.second ?: "")
                    ?.trim().orEmpty()
                val enabled = call.getBoolean("enabled", existing?.enabled ?: true) ?: true

                if (existing?.isLead == true) {
                    store.coachName = name
                }
                store.db.upsertCouncilMember(
                    com.sentinelcam.app.coach.CoachCouncilMember(
                        id = id,
                        name = name,
                        roleKey = roleKey,
                        roleLabel = roleLabel,
                        strictness = strictness,
                        voiceStyle = voiceStyle,
                        personalityNote = note,
                        isLead = existing?.isLead ?: false,
                        enabled = enabled,
                        sortOrder = existing?.sortOrder ?: all.size
                    )
                )
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’enregistrer cette membre.")
            }
        }.start()
    }

    @PluginMethod
    fun deleteCouncilMember(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("Aucun réglage hors code PIN : saisis ton code PIN pour modifier le Conseil.")
                return@Thread
            }
            val all = com.sentinelcam.app.coach.CoachCouncilEngine.ensureDefaultCouncil(store)
            val target = all.firstOrNull { it.id == id }
            if (target == null || target.isLead) {
                call.reject("Impossible de supprimer la directrice principale.")
                return@Thread
            }
            store.db.deleteCouncilMember(id)
            store.clearCouncilAvatar(id)
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun updateCouncilMemberAvatar(call: PluginCall) {
        val memberId = call.getString("memberId", "")?.trim().orEmpty()
        val dataUrl = call.getString("dataUrl", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            if (!hasValidPinIfCoachActive(store, call)) {
                call.reject("Aucun réglage hors code PIN : saisis ton code PIN pour changer un portrait.")
                return@Thread
            }
            if (memberId == "lead") {
                if (dataUrl.isEmpty()) store.clearAvatar() else store.saveAvatarFromDataUrl(dataUrl)
            } else if (memberId.isNotEmpty()) {
                if (dataUrl.isEmpty()) store.clearCouncilAvatar(memberId) else store.saveCouncilAvatarDataUrl(memberId, dataUrl)
            }
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun testCoachSimulatedCall(call: PluginCall) {
        val callerId = call.getString("callerId", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            val members = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store)
            val caller = members.firstOrNull { it.id == callerId } ?: members.random()
            val u = com.sentinelcam.app.coach.CoachVoiceStyleEngine.formatUserTag(store)
            val script = "Allô$u ? C’est ${caller.name} ! Petit test en direct : je te surveille toutes les 3 secondes et je veux toute ton attention dans le chat !"
            val ok = com.sentinelcam.app.coach.CoachSimulatedCallActivity.launch(
                context,
                caller.id,
                caller.name,
                "Appel entrant · ${caller.roleLabel}",
                script
            )
            if (ok) resolveCoachState(call) else call.reject("Lancement de l’appel impossible.")
        }.start()
    }

    @PluginMethod
    fun quarantineCoachMediaNow(call: PluginCall) {
        val count = (call.getInt("count") ?: 2).coerceIn(1, 8)
        val hours = (call.getInt("durationHours") ?: 12).coerceIn(1, 168)
        Thread {
            val store = CoachStore(context)
            val (moved, detail) = com.sentinelcam.app.coach.CoachMediaQuarantineHelper.quarantineRecentMedia(
                context, store, count, hours, "Quarantaine locale sécurisée", store.coachName
            )
            if (moved > 0) {
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } else {
                call.reject(detail)
            }
        }.start()
    }

    @PluginMethod
    fun releaseCoachQuarantinedMedia(call: PluginCall) {
        val pin = call.getString("pin", "")?.trim().orEmpty()
        Thread {
            val store = CoachStore(context)
            // V45: While Coach is active, user CANNOT manually release quarantined media without valid Emergency PIN!
            if (store.coachEnabled && (!prefs.hasAdminPin() || pin.isEmpty() || !prefs.verifyAdminPin(pin))) {
                call.reject("Seul le Conseil peut restituer ces médias avant échéance (ou le code PIN d’urgence).")
                return@Thread
            }
            com.sentinelcam.app.coach.CoachMediaQuarantineHelper.releaseAllNow(context, store)
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun updateCoachV42Settings(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Aucun réglage hors code PIN — l’IA décide de tout.")
                return@Thread
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun testCoachScreenFreeze(call: PluginCall) {
        val sec = (call.getInt("durationSec") ?: 15).coerceIn(10, 60)
        Thread {
            try {
                val store = CoachStore(context)
                val members = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store)
                val spk = members.randomOrNull()
                val spkId = spk?.id ?: "lead"
                val spkName = spk?.name ?: store.coachName
                val canOverlay = com.sentinelcam.app.control.FlashOverlayManager.canShowOverlay(context)
                if (!canOverlay) {
                    call.reject("Autorise d’abord « Superposition écran » ou « Accessibilité » ci-dessus.")
                    return@Thread
                }
                val until = System.currentTimeMillis() + sec * 1_000L
                prefs.readOnlyUntilMs = until
                com.sentinelcam.app.control.ReadOnlyScreenOverlay.showIntenseFreeze(
                    context = context,
                    untilMs = until,
                    speakerId = spkId,
                    speakerName = spkName,
                    message = "Test en direct ! Je garde ton écran rien que pour moi pendant ${sec}s…",
                    rivalAppName = "Tes distractions"
                )
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de lancer le gel d’écran.")
            }
        }.start()
    }

    /* ==================== V43 CONTROL SUITE (#3, #7, #12, #14, #15, #17, #18) ==================== */

    @PluginMethod
    fun updateCoachV43Controls(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Contrôle verrouillé par le Conseil. Négocie dans le chat ou utilise ton code PIN d’urgence.")
                return@Thread
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun killCoachMediaNow(call: PluginCall) {
        Thread {
            try {
                com.sentinelcam.app.coach.CoachAudioControlHelper.killActiveMediaPlayback(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Coupure média impossible.")
            }
        }.start()
    }

    /* ==================== V44 LIVE SCREEN TAKEOVER ("TEAMVIEWER IA") ==================== */

    @PluginMethod
    fun updateCoachLiveTakeoverSettings(call: PluginCall) {
        Thread {
            val store = CoachStore(context)
            if (store.coachEnabled) {
                call.reject("Contrôle verrouillé par le Conseil. Négocie dans le chat ou utilise ton code PIN d’urgence.")
                return@Thread
            }
            resolveCoachState(call)
        }.start()
    }

    @PluginMethod
    fun triggerCoachLiveTakeoverNow(call: PluginCall) {
        val mode = call.getString("mode", com.sentinelcam.app.coach.CoachLiveTakeoverAgent.MODE_FREE_PILOT)?.trim().orEmpty()
        val goal = call.getString("goal", "")?.trim().orEmpty()
        val noteText = call.getString("noteText", "")?.trim().orEmpty()
        val delaySec = (call.getInt("delaySec") ?: 2).coerceIn(0, 8)
        Thread {
            val (ok, msg) = com.sentinelcam.app.coach.CoachLiveTakeoverAgent.startSession(
                context = context,
                mode = mode.ifEmpty { com.sentinelcam.app.coach.CoachLiveTakeoverAgent.MODE_FREE_PILOT },
                goal = goal,
                initialNoteText = noteText,
                maxSteps = 4,
                maxDurationSec = 36,
                delayStartMs = delaySec * 1_000L
            )
            if (ok) resolveCoachState(call) else call.reject(msg)
        }.start()
    }

    @PluginMethod
    fun abortCoachLiveTakeoverNow(call: PluginCall) {
        Thread {
            com.sentinelcam.app.coach.CoachLiveTakeoverAgent.abortNow("manual_ui")
            CoachEventEngine.notifyCoachStateChanged()
            resolveCoachState(call)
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

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)

        return JSObject().apply {
            put("camera", camGranted)
            put("microphone", micGranted)
            put("notifications", notifGranted)
            put("batteryOptimizationIgnored", batteryIgnored)
            put("contacts", false)
            put("location", locationGranted)
            put("backgroundLocation", bgLocationGranted)
            put("sms", false)
            put("readSms", false)
            put("callLog", false)
            put("callScreening", false)
            put("writeSettings", SystemControlHelper.canWriteSystemSettings(context))
            put("notificationListener", com.sentinelcam.app.control.SentinelNotificationShieldService.isEnabled(context))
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

    @PluginMethod
    fun playCoachVoiceNote(call: PluginCall) {
        val text = call.getString("text", "")?.trim().orEmpty()
        val speakerId = call.getString("speakerId", "lead")?.trim().orEmpty().ifEmpty { "lead" }
        val speakerName = call.getString("speakerName", "")?.trim().orEmpty()
        if (text.isEmpty()) {
            call.reject("Texte vocal vide.")
            return
        }
        com.sentinelcam.app.coach.CoachVoiceEngine.speakWithPersona(
            context = context,
            text = text,
            speakerId = speakerId,
            speakerName = speakerName,
            duckMedia = true
        )
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun stopCoachVoiceNote(call: PluginCall) {
        com.sentinelcam.app.coach.CoachVoiceEngine.stop()
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun testCoachWhisper(call: PluginCall) {
        val store = CoachStore(context)
        val spk = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store).randomOrNull()
        val name = spk?.name ?: store.coachName
        com.sentinelcam.app.coach.CoachVoiceEngine.speakOverAppAudio(
            context = context,
            text = "C’est $name. Je peux te parler directement par-dessus tes vidéos sans même afficher d’écran.",
            speakerId = spk?.id ?: "lead",
            speakerName = name
        )
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun testCoachInteractiveTaunt(call: PluginCall) {
        val store = CoachStore(context)
        val spk = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store).randomOrNull()
        val ok = com.sentinelcam.app.coach.CoachFloatingPresenceOverlay.showInteractive(
            context = context,
            message = "Test de confrontation flottante : tu peux me répondre en un clic par-dessus n’importe quelle appli.",
            speakerId = spk?.id ?: "lead",
            speakerName = spk?.name ?: store.coachName,
            choices = listOf("Je ferme tout", "Laisse 5 min", "On parie")
        )
        call.resolve(JSObject().put("ok", ok))
    }

    @PluginMethod
    fun testCoachAppDisableDemo(call: PluginCall) {
        val store = CoachStore(context)
        val spk = com.sentinelcam.app.coach.CoachCouncilEngine.getActiveMembers(store).firstOrNull()
        val ok = com.sentinelcam.app.coach.CoachAppBlockOverlay.show(
            context = context,
            mode = com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK,
            pkg = "demo.app",
            appName = "Démo Appli Désactivée",
            untilMs = System.currentTimeMillis() + 15_000L,
            customReason = "Aperçu 0 ms de la désactivation temporaire d’une appli (+ version Web bloquée automatiquement).",
            speakerNameOverride = spk?.name ?: store.coachName
        )
        call.resolve(JSObject().put("ok", ok))
    }

    @PluginMethod
    fun listCoachMediaGallery(call: PluginCall) {
        val offset = (call.getInt("offset") ?: 0).coerceAtLeast(0)
        val limit = (call.getInt("limit") ?: 24).coerceIn(1, 60)
        val filter = call.getString("filter", "all")?.trim()?.lowercase() ?: "all"
        Thread {
            try {
                val store = CoachStore(context)
                val page = CoachPhotoBankHelper.listMediaGallery(store.photoBankFolderPath, offset, limit, filter)
                val arr = JSArray()
                for (item in page.items) {
                    arr.put(JSObject().apply {
                        put("path", item.path)
                        put("name", item.name)
                        put("folderName", item.folderName)
                        put("isVideo", item.isVideo)
                        put("thumbDataUrl", item.thumbDataUrl)
                        put("durationSec", item.durationSec)
                        put("lastModified", item.lastModified)
                    })
                }
                call.resolve(JSObject().apply {
                    put("totalCount", page.totalPhotos + page.totalVideos)
                    put("photoCount", page.totalPhotos)
                    put("videoCount", page.totalVideos)
                    put("hasMore", page.hasMore)
                    put("items", arr)
                })
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de charger la galerie.")
            }
        }.start()
    }

    @PluginMethod
    fun launchMediaOverlay(call: PluginCall) {
        val filePath = call.getString("filePath")?.trim().orEmpty()
        val mediaType = call.getString("mediaType", "photo")?.trim()?.lowercase() ?: "photo"
        val rawDur = call.getInt("durationSec") ?: 0
        val durSec = if (rawDur <= 0) 0 else rawDur.coerceIn(1, 604_800)
        val withAudio = call.getBoolean("withAudio", true) ?: true
        val slideSec = (call.getInt("slideIntervalSec") ?: 15).coerceIn(5, 120)
        val caption = call.getString("caption", "")?.trim().orEmpty().take(180)
        Thread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                    call.reject("Autorise d’abord l’affichage par-dessus les applis.")
                    return@Thread
                }
                val store = CoachStore(context)
                val spkName = store.coachName
                val (ok, detail) = when (mediaType) {
                    "slideshow" -> com.sentinelcam.app.control.FlashOverlayManager.showSlideshow(
                        context = context,
                        folderPath = store.photoBankFolderPath,
                        durationSeconds = durSec,
                        slideIntervalSec = slideSec,
                        caption = caption,
                        speakerId = "lead",
                        speakerName = spkName
                    )
                    "video" -> {
                        val targetFile = filePath.takeIf { it.isNotEmpty() && java.io.File(it).exists() }
                            ?: CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = true)?.file?.absolutePath
                        if (targetFile == null) {
                            Pair(false, "Aucune vidéo trouvée dans ta galerie.")
                        } else {
                            store.lastSharedMediaPath = targetFile
                            store.lastSharedMediaType = "video"
                            com.sentinelcam.app.control.FlashOverlayManager.showVideo(
                                context = context,
                                videoFilePath = targetFile,
                                caption = caption,
                                durationSeconds = durSec,
                                withAudio = withAudio,
                                speakerId = "lead",
                                speakerName = spkName
                            )
                        }
                    }
                    else -> {
                        val targetFile = filePath.takeIf { it.isNotEmpty() && java.io.File(it).exists() }
                            ?: CoachPhotoBankHelper.pickMediaByHint(store, preferVideo = false)?.file?.absolutePath
                        if (targetFile == null) {
                            Pair(false, "Aucune photo trouvée dans ta galerie.")
                        } else {
                            store.lastSharedMediaPath = targetFile
                            store.lastSharedMediaType = "photo"
                            com.sentinelcam.app.control.FlashOverlayManager.showImageFile(
                                context = context,
                                filePath = targetFile,
                                caption = caption,
                                durationSeconds = durSec,
                                speakerId = "lead",
                                speakerName = spkName
                            )
                        }
                    }
                }
                CoachEventEngine.notifyCoachStateChanged()
                call.resolve(JSObject().apply {
                    put("ok", ok)
                    put("detail", detail ?: "")
                    put("activeOverlayShowing", com.sentinelcam.app.control.FlashOverlayManager.isShowing)
                    put("activeOverlaySummary", com.sentinelcam.app.control.FlashOverlayManager.activeOverlaySummary)
                    put("activeOverlayUntilMs", com.sentinelcam.app.control.FlashOverlayManager.activeOverlayUntilMs)
                    put("activeOverlayUnlimited", com.sentinelcam.app.control.FlashOverlayManager.activeOverlayUnlimited)
                })
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de lancer l’écran imposé.")
            }
        }.start()
    }

    @PluginMethod
    fun dismissMediaOverlay(call: PluginCall) {
        com.sentinelcam.app.control.FlashOverlayManager.dismissNow()
        CoachEventEngine.notifyCoachStateChanged()
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun sendUserGalleryPhoto(call: PluginCall) {
        val raw = call.getString("dataUrl", "")?.trim().orEmpty()
        val caption = call.getString("caption", "")?.trim().orEmpty().take(160)
        if (raw.isEmpty()) {
            call.reject("Image vide.")
            return
        }
        Thread {
            try {
                val b64 = if (raw.contains(",")) raw.substringAfter(",") else raw
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                com.sentinelcam.app.coach.CoachVisionProofEngine.processLivePhotoProof(context, bytes, caption)
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’envoyer la photo.")
            }
        }.start()
    }

    @PluginMethod
    fun updateGirlfriendProfile(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                call.getString("coachName")?.trim()?.takeIf { it.isNotEmpty() }?.let { store.coachName = it.take(28) }
                call.getString("userName")?.trim()?.let { store.userName = it.take(28) }
                call.getString("gfPersonality")?.trim()?.let {
                    if (it in setOf("caline", "taquine", "romantique", "complice")) {
                        store.gfPersonality = it
                    }
                }
                call.getString("chatTheme")?.trim()?.let {
                    if (it in setOf("clean", "obsidian", "velvet", "portrait_blur", "folder_blur")) {
                        store.chatTheme = it
                    }
                }
                call.getBoolean("gfProactiveMessagesEnabled")?.let { store.gfProactiveMessagesEnabled = it }
                call.getBoolean("gfProactiveMediaEnabled")?.let { store.gfProactiveMediaEnabled = it }
                call.getBoolean("gfSpontaneousOverlayEnabled")?.let { store.gfSpontaneousOverlayEnabled = it }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de sauvegarder le profil.")
            }
        }.start()
    }

    @PluginMethod
    fun clearCoachConversation(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                store.db.clearChatMessagesOnly()
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’effacer l’historique.")
            }
        }.start()
    }

    @PluginMethod
    fun saveGirlfriendSlideshow(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                val id = call.getString("id")?.trim().orEmpty()
                    .ifEmpty { "diapo-${CryptoProtocol.randomHex(6)}" }
                val name = call.getString("name", "Mon Diapo")?.trim().orEmpty().ifEmpty { "Mon Diapo" }.take(64)
                val sourceMode = call.getString("sourceMode", "folder")?.trim().orEmpty()
                    .let { if (it in setOf("folder", "selection")) it else "folder" }
                val folderPath = call.getString("folderPath", "")?.trim().orEmpty()
                val mediaArr = org.json.JSONArray()
                call.getArray("mediaPaths")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val p = arr.optString(i, "").trim()
                        if (p.isNotEmpty()) mediaArr.put(p)
                    }
                }
                val capsArr = org.json.JSONArray()
                call.getArray("captions")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val c = arr.optString(i, "").trim()
                        if (c.isNotEmpty()) capsArr.put(c)
                    }
                }
                val slideIntervalSec = (call.getInt("slideIntervalSec") ?: 12).coerceIn(3, 180)
                val rawDur = call.getInt("durationSec") ?: 0
                val durationSec = if (rawDur <= 0) 0 else rawDur.coerceIn(5, 604_800)
                val shuffle = call.getBoolean("shuffle", true) ?: true
                val includeVideos = call.getBoolean("includeVideos", true) ?: true
                val withAudio = call.getBoolean("withAudio", true) ?: true
                val autoCaptions = call.getBoolean("autoCaptions", true) ?: true

                store.db.upsertGirlfriendSlideshow(
                    com.sentinelcam.app.coach.GirlfriendSlideshow(
                        id = id,
                        name = name,
                        sourceMode = sourceMode,
                        folderPath = folderPath,
                        mediaPathsJson = mediaArr.toString(),
                        slideIntervalSec = slideIntervalSec,
                        durationSec = durationSec,
                        shuffle = shuffle,
                        includeVideos = includeVideos,
                        withAudio = withAudio,
                        captionsJson = capsArr.toString(),
                        autoCaptions = autoCaptions,
                        createdAt = System.currentTimeMillis()
                    )
                )
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’enregistrer le diaporama.")
            }
        }.start()
    }

    @PluginMethod
    fun deleteGirlfriendSlideshow(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        Thread {
            try {
                if (id.isNotEmpty()) {
                    CoachStore(context).db.deleteGirlfriendSlideshow(id)
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Suppression impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun launchGirlfriendSlideshow(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        val hasDur = call.hasOption("durationSec")
        val rawDur = if (hasDur) (call.getInt("durationSec") ?: 0) else -1
        val overrideDur = if (!hasDur) null else if (rawDur <= 0) 0 else rawDur.coerceIn(5, 604_800)
        Thread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                    call.reject("Autorise d’abord l’affichage par-dessus les applis.")
                    return@Thread
                }
                val store = CoachStore(context)
                val slide = store.db.getGirlfriendSlideshow(id)
                if (slide == null) {
                    call.reject("Diaporama introuvable.")
                    return@Thread
                }
                val (ok, detail) = com.sentinelcam.app.coach.GirlfriendUsageEngine.launchSlideshowByObject(
                    context = context,
                    store = store,
                    slideshow = slide,
                    overrideDurationSec = overrideDur
                )
                CoachEventEngine.notifyCoachStateChanged()
                call.resolve(JSObject().apply {
                    put("ok", ok)
                    put("detail", detail ?: "")
                })
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible de lancer le diaporama.")
            }
        }.start()
    }

    @PluginMethod
    fun saveGirlfriendAppRule(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                val id = call.getString("id")?.trim().orEmpty()
                    .ifEmpty { "rule-${CryptoProtocol.randomHex(6)}" }
                val pkg = call.getString("packageName", "__any_social__")?.trim().orEmpty().ifEmpty { "__any_social__" }
                val appName = call.getString("appName", pkg)?.trim().orEmpty().ifEmpty { pkg }
                val enabled = call.getBoolean("enabled", true) ?: true
                val trigKind = call.getString("triggerKind", "session_minutes")?.trim().orEmpty()
                    .let { if (it in setOf("on_open", "session_minutes", "daily_minutes", "scroll_count")) it else "session_minutes" }
                val thresh = (call.getInt("thresholdValue") ?: 10).coerceIn(1, 600)
                val actKind = call.getString("actionKind", "slideshow")?.trim().orEmpty()
                    .let { if (it in setOf("slideshow", "overlay_photo", "overlay_video", "floating_bubble", "voice_call", "chat_message", "gentle_pause")) it else "slideshow" }
                val slideshowId = call.getString("slideshowId", "")?.trim().orEmpty()
                val rawDur = call.getInt("overlayDurationSec") ?: 45
                val durSec = if (rawDur <= 0) 0 else rawDur.coerceIn(5, 604_800)
                val coolMin = (call.getInt("cooldownMin") ?: 10).coerceIn(1, 240)
                val customMsg = call.getString("customMessage", "")?.trim().orEmpty().take(240)
                val schedStart = call.getInt("scheduleStartMin") ?: -1
                val schedEnd = call.getInt("scheduleEndMin") ?: -1

                store.db.upsertGirlfriendAppRule(
                    com.sentinelcam.app.coach.GirlfriendAppRule(
                        id = id,
                        packageName = pkg,
                        appName = appName,
                        enabled = enabled,
                        triggerKind = trigKind,
                        thresholdValue = thresh,
                        actionKind = actKind,
                        slideshowId = slideshowId,
                        overlayDurationSec = durSec,
                        cooldownMin = coolMin,
                        customMessage = customMsg,
                        scheduleStartMin = schedStart,
                        scheduleEndMin = schedEnd,
                        lastTriggeredAt = 0L,
                        triggerCountToday = 0,
                        dayKey = ""
                    )
                )
                CoachEventEngine.ensureCompanionTickerArmed(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Impossible d’enregistrer la règle.")
            }
        }.start()
    }

    @PluginMethod
    fun deleteGirlfriendAppRule(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        Thread {
            try {
                if (id.isNotEmpty()) CoachStore(context).db.deleteGirlfriendAppRule(id)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Suppression impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun toggleGirlfriendAppRule(call: PluginCall) {
        val id = call.getString("id", "")?.trim().orEmpty()
        val enabled = call.getBoolean("enabled", true) ?: true
        Thread {
            try {
                val db = CoachStore(context).db
                val existing = db.queryGirlfriendAppRules().firstOrNull { it.id == id }
                if (existing != null) {
                    db.upsertGirlfriendAppRule(existing.copy(enabled = enabled))
                    CoachEventEngine.ensureCompanionTickerArmed(context)
                }
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Modification impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun applyGirlfriendPresetRoutine(call: PluginCall) {
        val presetKey = call.getString("presetKey", "tiktok_jalouse")?.trim().orEmpty()
        Thread {
            try {
                com.sentinelcam.app.coach.GirlfriendUsageEngine.applyPresetRoutine(context, presetKey)
                CoachEventEngine.ensureCompanionTickerArmed(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Routine impossible à activer.")
            }
        }.start()
    }

    @PluginMethod
    fun startGirlfriendFocus(call: PluginCall) {
        val durMin = (call.getInt("durationMin") ?: 25).coerceIn(5, 240)
        val slideshowId = call.getString("slideshowId", "")?.trim().orEmpty()
        val pkgs = ArrayList<String>()
        call.getArray("apps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "").trim()
                if (p.isNotEmpty()) pkgs.add(p)
            }
        }
        Thread {
            try {
                val store = CoachStore(context)
                store.gfFocusAppsCsv = pkgs.distinct().joinToString(",").ifEmpty { "__any_social__" }
                store.gfFocusSlideshowId = slideshowId
                store.gfFocusUntilMs = System.currentTimeMillis() + durMin * 60_000L
                CoachEventEngine.ensureCompanionTickerArmed(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Focus impossible à démarrer.")
            }
        }.start()
    }

    @PluginMethod
    fun stopGirlfriendFocus(call: PluginCall) {
        Thread {
            try {
                CoachStore(context).gfFocusUntilMs = 0L
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Arrêt Focus impossible.")
            }
        }.start()
    }

    @PluginMethod
    fun updateAutoDiapoSettings(call: PluginCall) {
        Thread {
            try {
                val store = CoachStore(context)
                call.getBoolean("enabled")?.let { store.gfAutoDiapoEnabled = it }
                call.getInt("intervalMin")?.let { store.gfAutoDiapoIntervalMin = it }
                call.getString("slideshowId")?.let { store.gfAutoDiapoSlideshowId = it.trim() }
                call.getInt("durationSec")?.let { store.gfAutoDiapoDurationSec = it }
                CoachEventEngine.ensureCompanionTickerArmed(context)
                CoachEventEngine.notifyCoachStateChanged()
                resolveCoachState(call)
            } catch (t: Throwable) {
                call.reject(t.message ?: "Paramètres Auto-Diapo impossibles.")
            }
        }.start()
    }

    @PluginMethod
    fun listInstalledAppsSimple(call: PluginCall) {
        Thread {
            try {
                val raw = CoachControlExecutor.listInstalledUserApps(context)
                val socialSet = com.sentinelcam.app.coach.GirlfriendUsageEngine.SOCIAL_PACKAGES
                val sorted = raw.sortedWith(
                    compareByDescending<com.sentinelcam.app.coach.ResolvedApp> {
                        it.packageName.lowercase() in socialSet
                    }.thenBy { it.appName.lowercase() }
                )
                val arr = JSArray()
                for (app in sorted) {
                    arr.put(JSObject().apply {
                        put("packageName", app.packageName)
                        put("appName", app.appName)
                    })
                }
                call.resolve(JSObject().put("apps", arr))
            } catch (t: Throwable) {
                call.reject(t.message ?: "Liste applis indisponible.")
            }
        }.start()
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
}
