package com.sentinelcam.app.receiver

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import com.sentinelcam.app.service.CameraForegroundService
import com.sentinelcam.app.storage.PortalPreferences
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Official Android Enterprise Device Owner Managed Update Engine (v31.0):
 * - Reliably checks GitHub Releases (`axeldelaro/campwa`) inside persistent ForegroundService on boot
 *   (with automatic network-ready retries at 15s / 50s / 120s), periodically (2h), and on Admin demand.
 * - Handles upgrades from ANY older version (v27/v28/v29/v30 -> latest) AND same-major patch builds.
 * - Uses `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` for silent Android 12-15 Device Owner install.
 * - Runs remote Admin updates asynchronously with live progress push + enforced `dpm.reboot(admin)` on version change.
 */
object MdmAutoUpdater {

    private const val PREFS_NAME = "sentinel_mdm_ota_v29"
    private const val KEY_AUTO_OTA_ENABLED = "auto_ota_enabled"
    private const val KEY_FORCE_REBOOT = "force_reboot_on_update"
    private const val KEY_PENDING_REBOOT = "pending_reboot_after_ota"
    private const val KEY_PENDING_TAG = "pending_ota_tag"
    private const val KEY_LAST_APPLIED_TAG = "last_applied_tag"
    private const val KEY_LATEST_TAG = "latest_release_tag"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_OTA_STATE = "ota_state"
    private const val KEY_OTA_MESSAGE = "ota_message"
    private const val KEY_OTA_PROGRESS = "ota_progress_pct"
    private const val KEY_OTA_RESTORE_INSTALL_APPS = "ota_restore_disallow_install_apps"
    private const val KEY_OTA_RESTORE_UNKNOWN_SRC = "ota_restore_disallow_unknown_src"

    const val ACTION_OTA_INSTALL_RESULT = "com.sentinelcam.app.action.MDM_OTA_INSTALL_RESULT"
    private const val RELEASES_API_URL = "https://api.github.com/repos/axeldelaro/campwa/releases/latest"
    private const val MIN_CHECK_INTERVAL_MS = 2L * 3600_000L

    private val inFlight = AtomicBoolean(false)
    private val bootCheckScheduled = AtomicBoolean(false)
    private val bootCheckSucceededThisBoot = AtomicBoolean(false)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .callTimeout(600, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private fun prefs(context: Context) =
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.applicationContext.createDeviceProtectedStorageContext()
        } else {
            context.applicationContext
        }).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDeviceOwner(context: Context): Boolean {
        return try {
            val dpm = context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.isDeviceOwnerApp(context.applicationContext.packageName) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasInternetNow(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
    }

    fun isAutoOtaEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_OTA_ENABLED, true)

    fun setAutoOtaEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_OTA_ENABLED, enabled).commit()
    }

    fun isForceRebootEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FORCE_REBOOT, true)

    fun setForceRebootEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FORCE_REBOOT, enabled).commit()
    }

    fun getInstalledVersionInfo(context: Context): Pair<String, Long> {
        return try {
            val pi = context.applicationContext.packageManager.getPackageInfo(context.applicationContext.packageName, 0)
            val vName = pi.versionName ?: "32.0.0"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            Pair(vName, vCode)
        } catch (_: Throwable) {
            Pair("32.0.0", 36L)
        }
    }

    fun readOtaStatusJson(context: Context): JSONObject {
        val sp = prefs(context)
        val (vName, vCode) = getInstalledVersionInfo(context)
        val latestTag = sp.getString(KEY_LATEST_TAG, "") ?: ""
        val lastApplied = sp.getString(KEY_LAST_APPLIED_TAG, "") ?: ""
        val updateAvail = latestTag.isNotEmpty() && isTagNewerThanInstalled(latestTag, vName, lastApplied)
        return JSONObject().apply {
            put("deviceOwner", isDeviceOwner(context))
            put("installedVersionName", vName)
            put("installedVersionCode", vCode)
            put("latestReleaseTag", latestTag)
            put("lastAppliedTag", lastApplied)
            put("updateAvailable", updateAvail)
            put("autoOtaEnabled", isAutoOtaEnabled(context))
            put("forceRebootOnUpdate", isForceRebootEnabled(context))
            put("otaState", sp.getString(KEY_OTA_STATE, "idle") ?: "idle")
            put("otaMessage", sp.getString(KEY_OTA_MESSAGE, "") ?: "")
            put("otaProgressPct", sp.getInt(KEY_OTA_PROGRESS, 0))
            put("lastCheckMs", sp.getLong(KEY_LAST_CHECK_MS, 0L))
        }
    }

    private fun setOtaProgress(
        context: Context,
        state: String,
        message: String,
        pct: Int,
        onProgress: (() -> Unit)? = null
    ) {
        prefs(context).edit()
            .putString(KEY_OTA_STATE, state)
            .putString(KEY_OTA_MESSAGE, message)
            .putInt(KEY_OTA_PROGRESS, pct.coerceIn(0, 100))
            .commit()
        try {
            onProgress?.invoke()
        } catch (_: Throwable) {
        }
    }

    private fun parseVersionTuple(raw: String): Triple<Int, Int, Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val parts = cleaned.split(".")
        val maj = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val min = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        return Triple(maj, min, patch)
    }

    /**
     * Compares release tag (e.g. `v31.0.66`) against installed version (`28.1.0`, `29.0.0`, `30.0.0`, `31.0.0`)
     * AND lastAppliedTag so older versions AND newer CI run builds are ALWAYS recognized properly!
     */
    fun isTagNewerThanInstalled(releaseTag: String, installedVersionName: String, lastAppliedTag: String): Boolean {
        if (releaseTag.isBlank()) return false
        if (lastAppliedTag.equals(releaseTag, ignoreCase = true)) return false
        val rel = parseVersionTuple(releaseTag)
        val cur = parseVersionTuple(installedVersionName)
        if (rel.first != cur.first) return rel.first > cur.first
        if (rel.second != cur.second) return rel.second > cur.second
        // Same major.minor (e.g. installed 31.0.0 vs tag v31.0.67): compare patch against lastAppliedTag if known
        if (lastAppliedTag.isNotBlank()) {
            val applied = parseVersionTuple(lastAppliedTag)
            if (rel.first == applied.first && rel.second == applied.second) {
                return rel.third > applied.third
            }
        }
        return rel.third > cur.third
    }

    /**
     * Reliable boot-time OTA check called from persistent ForegroundService:
     * waits for Wi-Fi/4G connectivity cleanly with retries at 15s, 50s, and 120s.
     */
    fun scheduleBootCheckWithRetry(context: Context) {
        val appCtx = context.applicationContext
        if (!isDeviceOwner(appCtx) || !isAutoOtaEnabled(appCtx)) return
        if (bootCheckSucceededThisBoot.get()) return
        if (!bootCheckScheduled.compareAndSet(false, true)) return

        val handler = Handler(Looper.getMainLooper())
        fun attempt(tryNum: Int, delayMs: Long) {
            handler.postDelayed({
                Thread({
                    if (!hasInternetNow(appCtx)) {
                        if (tryNum < 3) {
                            attempt(tryNum + 1, if (tryNum == 1) 35_000L else 70_000L)
                        } else {
                            bootCheckScheduled.set(false)
                        }
                        return@Thread
                    }
                    val (ok, _) = checkAndUpdateSync(
                        context = appCtx,
                        trigger = "boot",
                        installIfAvailable = true,
                        forceInstall = false
                    )
                    if (ok) {
                        bootCheckSucceededThisBoot.set(true)
                        bootCheckScheduled.set(false)
                    } else if (tryNum < 3) {
                        attempt(tryNum + 1, 60_000L)
                    } else {
                        bootCheckScheduled.set(false)
                    }
                }, "AdminHubOtaBoot-$tryNum").apply {
                    isDaemon = true
                    start()
                }
            }, delayMs)
        }
        attempt(1, 15_000L)
    }

    /** Called on ACTION_BOOT_COMPLETED / ACTION_USER_PRESENT if Direct Boot ran before Wi-Fi was ready. */
    fun nudgeBootCheckIfPending(context: Context) {
        val appCtx = context.applicationContext
        if (bootCheckSucceededThisBoot.get()) return
        if (!isDeviceOwner(appCtx) || !isAutoOtaEnabled(appCtx)) return
        scheduleBootCheckWithRetry(appCtx)
    }

    fun scheduleCheckAsync(
        context: Context,
        trigger: String,
        installIfAvailable: Boolean = true,
        forceInstall: Boolean = false,
        onProgress: (() -> Unit)? = null,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        Thread({
            val (ok, msg) = checkAndUpdateSync(
                context = appCtx,
                trigger = trigger,
                installIfAvailable = installIfAvailable,
                forceInstall = forceInstall,
                onProgress = onProgress
            )
            try {
                onFinished?.invoke(ok, msg)
            } catch (_: Throwable) {
            }
        }, "AdminHubMdmOta").apply {
            isDaemon = true
            start()
        }
    }

    fun checkAndUpdateSync(
        context: Context,
        trigger: String,
        installIfAvailable: Boolean = true,
        forceInstall: Boolean = false,
        onProgress: (() -> Unit)? = null
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val isDo = isDeviceOwner(appCtx)
        if (!forceInstall && trigger == "periodic") {
            val last = prefs(appCtx).getLong(KEY_LAST_CHECK_MS, 0L)
            if (System.currentTimeMillis() - last < MIN_CHECK_INTERVAL_MS) {
                return Pair(true, "Vérification récente déjà effectuée.")
            }
        }
        if (!forceInstall && (trigger == "boot" || trigger == "periodic") && (!isDo || !isAutoOtaEnabled(appCtx))) {
            return Pair(false, "Mise à jour automatique MDM désactivée.")
        }
        if (!inFlight.compareAndSet(false, true)) {
            return Pair(true, "Une mise à jour MDM est déjà en cours.")
        }

        try {
            setOtaProgress(appCtx, "checking", "Vérification de la dernière version…", 5, onProgress)
            val req = Request.Builder()
                .url(RELEASES_API_URL)
                .header("User-Agent", "AdminHub-MDM-OTA/32")
                .header("Accept", "application/vnd.github+json")
                .build()

            val releaseTag: String
            var apkDownloadUrl = ""
            var apkExpectedSize = 0L

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    setOtaProgress(appCtx, "error", "Serveur GitHub indisponible (HTTP ${resp.code}).", 0, onProgress)
                    return Pair(false, "Impossible de consulter GitHub Releases (HTTP ${resp.code}).")
                }
                val bodyStr = resp.body?.string().orEmpty()
                val json = JSONObject(bodyStr)
                releaseTag = json.optString("tag_name", "").trim()
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        if (name.equals("SentinelCam.apk", ignoreCase = true) || name.endsWith(".apk", ignoreCase = true)) {
                            apkDownloadUrl = a.optString("browser_download_url", "")
                            apkExpectedSize = a.optLong("size", 0L)
                            if (name.equals("SentinelCam.apk", ignoreCase = true)) break
                        }
                    }
                }
            }

            val now = System.currentTimeMillis()
            prefs(appCtx).edit()
                .putString(KEY_LATEST_TAG, releaseTag)
                .putLong(KEY_LAST_CHECK_MS, now)
                .commit()

            val (curName, curCode) = getInstalledVersionInfo(appCtx)
            val lastApplied = prefs(appCtx).getString(KEY_LAST_APPLIED_TAG, "") ?: ""
            val newer = isTagNewerThanInstalled(releaseTag, curName, lastApplied)

            if (!newer && !forceInstall) {
                setOtaProgress(appCtx, "up_to_date", "Déjà à jour (v$curName · $releaseTag).", 100, onProgress)
                return Pair(true, "Application déjà à jour (v$curName · $releaseTag).")
            }

            if (!installIfAvailable) {
                setOtaProgress(appCtx, "available", "Nouvelle version disponible : $releaseTag", 0, onProgress)
                return Pair(true, "Nouvelle version disponible : $releaseTag")
            }

            if (!isDo) {
                setOtaProgress(appCtx, "available", "Version $releaseTag prête (MDM requis pour installation auto).", 0, onProgress)
                return Pair(false, "Mode Appareil Géré (MDM) requis pour la mise à jour silencieuse.")
            }

            if (apkDownloadUrl.isEmpty()) {
                setOtaProgress(appCtx, "error", "Fichier APK introuvable dans la release $releaseTag.", 0, onProgress)
                return Pair(false, "Aucun fichier APK trouvé dans la release $releaseTag.")
            }

            setOtaProgress(appCtx, "downloading", "Téléchargement de $releaseTag…", 12, onProgress)
            val otaDir = File(appCtx.filesDir, "ota").apply { mkdirs() }
            val apkFile = File(otaDir, "AdminHub-ota.apk")
            if (apkFile.exists()) apkFile.delete()

            val dlReq = Request.Builder()
                .url(apkDownloadUrl)
                .header("User-Agent", "AdminHub-MDM-OTA/32")
                .build()

            httpClient.newCall(dlReq).execute().use { dlResp ->
                if (!dlResp.isSuccessful) {
                    setOtaProgress(appCtx, "error", "Échec téléchargement (HTTP ${dlResp.code}).", 0, onProgress)
                    return Pair(false, "Téléchargement échoué (HTTP ${dlResp.code}).")
                }
                val body = dlResp.body ?: run {
                    setOtaProgress(appCtx, "error", "Flux APK vide.", 0, onProgress)
                    return Pair(false, "Flux APK vide.")
                }
                val totalLen = body.contentLength().takeIf { it > 0L } ?: apkExpectedSize
                var downloaded = 0L
                var lastPct = 12
                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { out ->
                        val buf = ByteArray(65_536)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            downloaded += r
                            if (totalLen > 0L) {
                                val pct = (12 + ((downloaded * 74L) / totalLen).toInt()).coerceIn(12, 86)
                                if (pct >= lastPct + 12) {
                                    lastPct = pct
                                    setOtaProgress(appCtx, "downloading", "Téléchargement $releaseTag ($pct %)…", pct, onProgress)
                                }
                            }
                        }
                        out.flush()
                    }
                }
            }

            if (!apkFile.exists() || apkFile.length() < 5_000_000L) {
                apkFile.delete()
                setOtaProgress(appCtx, "error", "Fichier APK incomplet.", 0, onProgress)
                return Pair(false, "Téléchargement incomplet.")
            }

            setOtaProgress(appCtx, "verifying", "Vérification de l’APK $releaseTag…", 89, onProgress)
            val archiveInfo = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.packageManager.getPackageArchiveInfo(
                        apkFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(0L)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                }
            } catch (_: Throwable) {
                null
            }
            if (archiveInfo == null || archiveInfo.packageName != appCtx.packageName) {
                apkFile.delete()
                setOtaProgress(appCtx, "error", "Package APK invalide.", 0, onProgress)
                return Pair(false, "L’APK téléchargé ne correspond pas à cet agent.")
            }
            val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                archiveInfo.versionCode.toLong()
            }
            val archiveName = archiveInfo.versionName ?: ""

            // Prevent downgrade errors (Android rejects archiveCode < curCode)
            if (archiveCode < curCode) {
                apkFile.delete()
                prefs(appCtx).edit().putString(KEY_LAST_APPLIED_TAG, releaseTag).commit()
                setOtaProgress(appCtx, "up_to_date", "Déjà sur une version plus récente (v$curName).", 100, onProgress)
                return Pair(true, "L’appareil dispose déjà d’une version plus récente (v$curName).")
            }

            // Avoid infinite boot reboot loop when same build is already installed (unless Admin explicitly forced reinstall)
            val versionActuallyChanged = archiveCode > curCode || (archiveName.isNotEmpty() && archiveName != curName)
            if (!versionActuallyChanged && !forceInstall) {
                prefs(appCtx).edit().putString(KEY_LAST_APPLIED_TAG, releaseTag).commit()
                apkFile.delete()
                setOtaProgress(appCtx, "up_to_date", "Déjà à jour (v$curName · $releaseTag).", 100, onProgress)
                return Pair(true, "Déjà sur la dernière version (v$curName).")
            }

            // Persist pending reboot BEFORE PackageInstaller restarts our process!
            val shouldReboot = isForceRebootEnabled(appCtx) && (versionActuallyChanged || forceInstall)
            prefs(appCtx).edit()
                .putBoolean(KEY_PENDING_REBOOT, shouldReboot)
                .putString(KEY_PENDING_TAG, releaseTag)
                .commit()

            setOtaProgress(appCtx, "installing", "Installation MDM silencieuse de $releaseTag…", 95, onProgress)
            PortalPreferences(appCtx).appendSecurityEvent(
                kind = "admin",
                title = "Mise à jour MDM $releaseTag",
                detail = if (shouldReboot) {
                    "Installation silencieuse lancée (redémarrage imposé prévu)."
                } else {
                    "Installation silencieuse lancée."
                }
            )

            temporarilyClearInstallBlocksForSelfUpdate(appCtx)
            val installedOk = installApkSilently(appCtx, apkFile)
            if (!installedOk) {
                restoreInstallBlocksAfterSelfUpdate(appCtx)
                prefs(appCtx).edit().putBoolean(KEY_PENDING_REBOOT, false).commit()
                setOtaProgress(appCtx, "error", "Échec session PackageInstaller.", 0, onProgress)
                return Pair(false, "Impossible de lancer l’installation MDM.")
            }

            return Pair(
                true,
                if (shouldReboot) {
                    "Mise à jour MDM $releaseTag lancée — redémarrage automatique dès la fin."
                } else {
                    "Mise à jour MDM $releaseTag en cours d’installation silencieuse."
                }
            )
        } catch (t: Throwable) {
            setOtaProgress(appCtx, "error", "Erreur OTA : ${t.message ?: "réseau"}", 0, onProgress)
            return Pair(false, "Erreur mise à jour MDM : ${t.message ?: "échec réseau"}")
        } finally {
            inFlight.set(false)
        }
    }

    private fun installApkSilently(context: Context, apkFile: File): Boolean {
        return try {
            val pi = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInstallReason(PackageManager.INSTALL_REASON_POLICY)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = pi.createSession(params)
            val session = pi.openSession(sessionId)
            session.openWrite("adminhub_ota", 0L, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input ->
                    val buf = ByteArray(65_536)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                    session.fsync(out)
                }
            }
            val intent = Intent(context, OtaInstallResultReceiver::class.java).apply {
                action = ACTION_OTA_INSTALL_RESULT
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, 2901, intent, flags)
            session.commit(pendingIntent.intentSender)
            session.close()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Temporarily clears DISALLOW_INSTALL_APPS / DISALLOW_INSTALL_UNKNOWN_SOURCES right before
     * committing our own Device Owner OTA PackageInstaller session (prevents OEM STATUS_FAILURE_BLOCKED!),
     * and persists flags in DeviceProtectedStorage so they are ALWAYS restored after install or error.
     */
    private fun temporarilyClearInstallBlocksForSelfUpdate(context: Context) {
        try {
            val dpm = context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
            val admin = SentinelDeviceAdminReceiver.getComponentName(context)
            if (!dpm.isDeviceOwnerApp(context.packageName)) return
            val r = dpm.getUserRestrictions(admin)
            val hadInstallBlock = r.getBoolean(UserManager.DISALLOW_INSTALL_APPS, false)
            val hadUnknownBlock = r.getBoolean(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, false)
            if (hadInstallBlock || hadUnknownBlock) {
                prefs(context).edit()
                    .putBoolean(KEY_OTA_RESTORE_INSTALL_APPS, hadInstallBlock)
                    .putBoolean(KEY_OTA_RESTORE_UNKNOWN_SRC, hadUnknownBlock)
                    .commit()
                if (hadInstallBlock) {
                    try { dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS) } catch (_: Throwable) {}
                }
                if (hadUnknownBlock) {
                    try { dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun restoreInstallBlocksAfterSelfUpdate(context: Context) {
        try {
            val sp = prefs(context)
            val restoreInstall = sp.getBoolean(KEY_OTA_RESTORE_INSTALL_APPS, false)
            val restoreUnknown = sp.getBoolean(KEY_OTA_RESTORE_UNKNOWN_SRC, false)
            if (!restoreInstall && !restoreUnknown) return
            sp.edit()
                .putBoolean(KEY_OTA_RESTORE_INSTALL_APPS, false)
                .putBoolean(KEY_OTA_RESTORE_UNKNOWN_SRC, false)
                .commit()
            val dpm = context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
            val admin = SentinelDeviceAdminReceiver.getComponentName(context)
            if (!dpm.isDeviceOwnerApp(context.packageName)) return
            if (restoreInstall) {
                try { dpm.addUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS) } catch (_: Throwable) {}
            }
            if (restoreUnknown) {
                try { dpm.addUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }
    }

    fun handlePostUpdateRebootIfPending(context: Context, source: String) {
        val appCtx = context.applicationContext
        restoreInstallBlocksAfterSelfUpdate(appCtx)
        val sp = prefs(appCtx)
        val pendingReboot = sp.getBoolean(KEY_PENDING_REBOOT, false)
        val pendingTag = sp.getString(KEY_PENDING_TAG, "") ?: ""
        if (pendingTag.isNotEmpty()) {
            sp.edit()
                .putString(KEY_LAST_APPLIED_TAG, pendingTag)
                .putString(KEY_PENDING_TAG, "")
                .putBoolean(KEY_PENDING_REBOOT, false)
                .putString(KEY_OTA_STATE, "installed")
                .putString(KEY_OTA_MESSAGE, "Version $pendingTag installée ($source).")
                .putInt(KEY_OTA_PROGRESS, 100)
                .commit()
        } else if (pendingReboot) {
            sp.edit().putBoolean(KEY_PENDING_REBOOT, false).commit()
        }

        try {
            File(appCtx.filesDir, "ota/AdminHub-ota.apk").delete()
            File(appCtx.filesDir, "ota/SentinelCam-ota.apk").delete()
        } catch (_: Throwable) {
        }

        if (pendingReboot && isDeviceOwner(appCtx)) {
            try {
                PortalPreferences(appCtx).appendSecurityEvent(
                    kind = "admin",
                    title = "Redémarrage MDM post-mise à jour",
                    detail = "Nouvelle version ${pendingTag.ifBlank { getInstalledVersionInfo(appCtx).first }} installée → redémarrage imposé."
                )
            } catch (_: Throwable) {
            }
            triggerEnforcedRebootWithRetry(appCtx, attempt = 1)
        }
    }

    private fun triggerEnforcedRebootWithRetry(context: Context, attempt: Int) {
        val appCtx = context.applicationContext
        val delayMs = if (attempt == 1) 2_500L else 25_000L
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val dpm = appCtx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                val admin = SentinelDeviceAdminReceiver.getComponentName(appCtx)
                if (dpm != null && dpm.isDeviceOwnerApp(appCtx.packageName) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    dpm.reboot(admin)
                }
            } catch (_: Throwable) {
                if (attempt < 4) {
                    triggerEnforcedRebootWithRetry(appCtx, attempt + 1)
                }
            }
        }, delayMs)
    }

    fun onInstallResultReceived(context: Context, status: Int, message: String) {
        val appCtx = context.applicationContext
        restoreInstallBlocksAfterSelfUpdate(appCtx)
        if (status == PackageInstaller.STATUS_SUCCESS) {
            handlePostUpdateRebootIfPending(appCtx, "installer")
        } else {
            prefs(appCtx).edit().putBoolean(KEY_PENDING_REBOOT, false).commit()
            val reasonFr = when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    "Confirmation utilisateur demandée par Android (MDM Device Owner requis pour mise à jour silencieuse)."
                PackageInstaller.STATUS_FAILURE_BLOCKED ->
                    "Installation bloquée par une restriction système ($message)."
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    "Conflit de signature APK ($message)."
                PackageInstaller.STATUS_FAILURE_STORAGE ->
                    "Espace de stockage insuffisant sur l’appareil."
                else -> "Installation refusée ($status): $message"
            }
            setOtaProgress(appCtx, "error", reasonFr, 0)
            try {
                PortalPreferences(appCtx).appendSecurityEvent(
                    kind = "admin",
                    title = "Échec mise à jour MDM",
                    detail = reasonFr
                )
                CameraForegroundService.notifySecurityEventExternal()
            } catch (_: Throwable) {
            }
        }
    }
}

class OtaInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != MdmAutoUpdater.ACTION_OTA_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        MdmAutoUpdater.onInstallResultReceived(context, status, msg)
    }
}
