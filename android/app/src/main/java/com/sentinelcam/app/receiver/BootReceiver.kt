package com.sentinelcam.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
                if (sc.selfControlEnabled) {
                    sc.selfControlEnabled = false
                }
                if (prefs.getEffectiveFreeModeUntilMs() <= 0L) {
                    com.sentinelcam.app.control.SystemControlHelper.restoreMdmAfterFreeModeIfNeeded(appCtx)
                }
                if (sc.dnsVpnEnabled) {
                    SentinelDnsVpnService.ensureRunningIfEnabled(appCtx)
                }

                val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                    action == "android.intent.action.QUICKBOOT_POWERON" ||
                    action == "com.htc.intent.action.QUICKBOOT_POWERON"

                // Always start persistent service on boot/update for managed or Device Owner devices
                // (OTA boot check runs inside CameraForegroundService so Android never kills it after 10s!)
                if ((prefs.onboardingCompleted || prefs.parentManaged || MdmAutoUpdater.isDeviceOwner(appCtx)) &&
                    !prefs.userManuallyStopped
                ) {
                    PortalWatchdogJobService.scheduleWatchdog(appCtx)
                    KeepAliveReceiver.scheduleNextPulse(appCtx)
                    if (prefs.autoStartOnBoot ||
                        prefs.parentManaged ||
                        MdmAutoUpdater.isDeviceOwner(appCtx) ||
                        action == Intent.ACTION_USER_PRESENT ||
                        isBootOrUpdate
                    ) {
                        CameraForegroundService.ensureRunningSafely(appCtx)
                        if (action == Intent.ACTION_BOOT_COMPLETED ||
                            action == Intent.ACTION_USER_PRESENT ||
                            action == Intent.ACTION_POWER_CONNECTED
                        ) {
                            MdmAutoUpdater.nudgeBootCheckIfPending(appCtx)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
