package com.sentinelcam.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.sentinelcam.app.selfcontrol.SelfControlStore
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.service.PortalWatchdogJobService
import com.sentinelcam.app.storage.PortalPreferences
import com.sentinelcam.app.vpn.SentinelDnsVpnService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_USER_PRESENT ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_POWER_CONNECTED ||
            action == Intent.ACTION_POWER_DISCONNECTED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            try {
                val appCtx = context.applicationContext
                if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    MdmAutoUpdater.handlePostUpdateRebootIfPending(appCtx, "package_replaced")
                }

                val prefs = PortalPreferences(appCtx)
                val sc = SelfControlStore(appCtx)
                if (sc.dnsVpnEnabled) {
                    SentinelDnsVpnService.ensureRunningIfEnabled(appCtx)
                }
                if ((prefs.onboardingCompleted || sc.selfControlEnabled) && !prefs.userManuallyStopped) {
                    PortalWatchdogJobService.scheduleWatchdog(appCtx)
                    KeepAliveReceiver.scheduleNextPulse(appCtx)
                    if (prefs.autoStartOnBoot ||
                        prefs.parentManaged ||
                        sc.selfControlEnabled ||
                        action == Intent.ACTION_USER_PRESENT ||
                        action == Intent.ACTION_MY_PACKAGE_REPLACED
                    ) {
                        CameraForegroundService.ensureRunningSafely(appCtx)
                    }
                }

                // Official MDM Device Owner Auto-Update check right after device boot (waits 20s for Wi-Fi/4G)
                if (action == Intent.ACTION_BOOT_COMPLETED ||
                    action == "android.intent.action.QUICKBOOT_POWERON" ||
                    action == "com.htc.intent.action.QUICKBOOT_POWERON"
                ) {
                    if (MdmAutoUpdater.isDeviceOwner(appCtx) && MdmAutoUpdater.isAutoOtaEnabled(appCtx)) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            MdmAutoUpdater.scheduleCheckAsync(appCtx, trigger = "boot", forceInstall = false)
                        }, 20_000L)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
