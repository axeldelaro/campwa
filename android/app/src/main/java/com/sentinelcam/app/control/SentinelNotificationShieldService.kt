package com.sentinelcam.app.control

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.sentinelcam.app.coach.CoachContractEngine
import com.sentinelcam.app.coach.CoachEventEngine
import com.sentinelcam.app.coach.CoachStore
import com.sentinelcam.app.storage.PortalPreferences

/**
 * Local Opt-In Notification Shield & Deferred Digest Service (v41):
 * - Silently intercepts & dismisses distracting notifications from locked/managed apps while
 *   Focus Mode, Curfew, Pomodoro, Monk Contract, or App Locks are active.
 * - Stores a clean local-only digest in SQLite (`coach_shielded_notifs`) so nothing is ever lost
 *   and the Coach can summarize what was shielded at the end of the session!
 * - NEVER intercepts AdminHub, phone calls, alarms, banking, or protected system notifications.
 */
class SentinelNotificationShieldService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == applicationContext.packageName) return
        if (sbn.isOngoing) return
        if (ScreenTimeHelper.isProtectedSystemPackage(applicationContext, pkg)) return

        try {
            val store = CoachStore(applicationContext)
            if (!store.coachEnabled || !store.notifShieldEnabled) return
            val prefs = PortalPreferences(applicationContext)
            val now = System.currentTimeMillis()
            if (prefs.getEffectiveFreeModeUntilMs(now) > now) return

            val focusOrCurfewActive = prefs.isCurfewActiveNow(now) ||
                prefs.schoolModeUntilMs > now ||
                prefs.screenPausedUntilMs > now ||
                CoachContractEngine.hasActiveMonkOrStrictContract(store, now)

            val isLockedPkg = prefs.getActiveAppLockRules(now).any { it.packageName == pkg }
            val isManagedDistraction = pkg in store.getManagedDistractionPackages() ||
                ScreenTimeHelper.getAppCategoryForPackage(applicationContext, pkg) in setOf("social", "video", "games", "shopping")

            // Shield whenever: app is actively locked OR (focus/curfew/monk is active AND app is a distraction)!
            val shouldShield = isLockedPkg || (focusOrCurfewActive && isManagedDistraction)
            if (!shouldShield) return

            // Allow if user currently has an active paid pass for this specific app!
            val hasActivePass = store.db.queryActivePasses(now).any {
                it.targetPkg == pkg || it.targetPkg == "__global__"
            }
            if (hasActivePass && !focusOrCurfewActive) return

            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val appName = ScreenTimeHelper.resolveAppName(packageManager, pkg)

            store.db.insertShieldedNotif(pkg, appName, title.ifEmpty { appName }, text.ifEmpty { "Notification mise en attente" })
            try {
                cancelNotification(sbn.key)
            } catch (_: Throwable) {
            }
            CoachEventEngine.notifyCoachStateChanged()
        } catch (_: Throwable) {
        }
    }

    companion object {
        @Volatile
        var connected: Boolean = false
            private set

        fun isEnabled(context: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
                val expected = ComponentName(context, SentinelNotificationShieldService::class.java).flattenToString()
                flat.contains(expected) || flat.contains(context.packageName)
            } catch (_: Throwable) {
                false
            }
        }
    }
}
