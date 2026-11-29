package com.sentinelcam.app.receiver

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import com.sentinelcam.app.MainActivity
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences

/**
 * Standard Android Device Administration Receiver (Parental Control / Background Protection).
 * Protects the background portal against accidental stopping or uninstallation when explicitly
 * activated by the device owner with an Administrator PIN code.
 */
class SentinelDeviceAdminReceiver : DeviceAdminReceiver() {

    @Suppress("DEPRECATION")
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        try {
            val persistable = intent.getParcelableExtra<PersistableBundle>(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE
            )
            val bundle = intent.getBundleExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE
            )
            MdmProvisioningHelper.applyManagedDeviceProvisioning(
                context = context,
                persistableExtras = persistable,
                bundleExtras = bundle
            )
            // On Android 8–10 (before ADMIN_POLICY_COMPLIANCE), launch MainActivity cleanly
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(launch)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        try {
            val prefs = PortalPreferences(context)
            prefs.adminProtectionEnabled = true
            prefs.appendLog("security", "Protection administrateur activée.")
            CameraForegroundService.syncAccessChannels(context)
        } catch (_: Throwable) {
        }
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        try {
            val prefs = PortalPreferences(context)
            val sc = com.sentinelcam.app.selfcontrol.SelfControlStore(context)
            val now = System.currentTimeMillis()
            val protectedNow = (prefs.parentManaged && prefs.settingsUnlockUntilMs <= now && prefs.parentFreeModeUntilMs <= now) ||
                sc.isSettingsProtectedNow(now)
            if (protectedNow) {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                try { dpm?.lockNow() } catch (_: Throwable) {}
                prefs.appendSecurityEvent(
                    kind = "intruder",
                    title = "Tentative de désactivation Administrateur",
                    detail = "Écran verrouillé automatiquement pour empêcher la désinstallation de SentinelCam."
                )
                CameraForegroundService.reportAdminPinIntrusion(context, 1, "Droits administrateur")
                try {
                    val shield = Intent(context.applicationContext, com.sentinelcam.app.control.AppBlockActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(com.sentinelcam.app.control.AppBlockActivity.EXTRA_MODE, com.sentinelcam.app.control.AppBlockActivity.MODE_BYPASS)
                        putExtra(com.sentinelcam.app.control.AppBlockActivity.EXTRA_PACKAGE, context.packageName)
                        putExtra(com.sentinelcam.app.control.AppBlockActivity.EXTRA_APP_NAME, "Droits Administrateur")
                        putExtra(com.sentinelcam.app.control.AppBlockActivity.EXTRA_UNTIL_MS, now + 3_600_000L)
                    }
                    context.applicationContext.startActivity(shield)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }
        return "La désactivation de la protection administrateur est réservée au Parent (code administrateur requis)."
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        try {
            val prefs = PortalPreferences(context)
            prefs.adminProtectionEnabled = false
            prefs.appendLog("security", "Protection administrateur désactivée.")
            if (prefs.parentManaged) {
                prefs.appendSecurityEvent(
                    "admin",
                    "Droits administrateur retirés",
                    "La protection anti-désinstallation a été désactivée sur l’appareil."
                )
            }
            CameraForegroundService.syncAccessChannels(context)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        try {
            val prefs = PortalPreferences(context)
            val fails = prefs.lockscreenFailCount + 1
            prefs.lockscreenFailCount = fails
            if (fails >= 3) {
                CameraForegroundService.reportLockscreenIntrusion(context, fails)
            }
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        super.onPasswordSucceeded(context, intent)
        try {
            PortalPreferences(context).lockscreenFailCount = 0
        } catch (_: Throwable) {
        }
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context.applicationContext, SentinelDeviceAdminReceiver::class.java)
        }
    }
}
