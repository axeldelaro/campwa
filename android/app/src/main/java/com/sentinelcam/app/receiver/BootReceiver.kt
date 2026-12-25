package com.sentinelcam.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sentinelcam.app.control.AppLockMonitor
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
            action == Intent.ACTION_USER_UNLOCKED ||
            action == Intent.ACTION_USER_PRESENT ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_POWER_CONNECTED ||
            action == Intent.ACTION_POWER_DISCONNECTED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            try {
                val appCtx = context.applicationContext
                val prefs = PortalPreferences(appCtx)
                val sc = SelfControlStore(appCtx)
                if (sc.selfControlEnabled) {
                    sc.selfControlEnabled = false
                }
                if (sc.dnsVpnEnabled) {
                    SentinelDnsVpnService.ensureRunningIfEnabled(appCtx)
                }

                val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                    action == "android.intent.action.QUICKBOOT_POWERON" ||
                    action == "com.htc.intent.action.QUICKBOOT_POWERON"

                // Always start persistent service on boot/update for configured devices
                if ((prefs.onboardingCompleted || prefs.parentManaged) && !prefs.userManuallyStopped) {
                    if (prefs.parentManaged) {
                        // Never allow a prior Settings PIN unlock to survive a reboot; arm 90s ultra-fast Settings guard!
                        if (isBootOrUpdate || action == Intent.ACTION_USER_UNLOCKED) {
                            prefs.settingsUnlockUntilMs = 0L
                        }
                        AppLockMonitor.armPostBootSettingsGuard(90_000L)
                    }
                    PortalWatchdogJobService.scheduleWatchdog(appCtx)
                    KeepAliveReceiver.scheduleNextPulse(appCtx)
                    if (prefs.autoStartOnBoot ||
                        prefs.parentManaged ||
                        action == Intent.ACTION_USER_PRESENT ||
                        action == Intent.ACTION_USER_UNLOCKED ||
                        isBootOrUpdate
                    ) {
                        CameraForegroundService.ensureRunningSafely(appCtx)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
