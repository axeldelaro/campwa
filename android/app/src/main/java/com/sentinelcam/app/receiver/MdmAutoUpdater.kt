package com.sentinelcam.app.receiver

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
 * Official Android Enterprise Device Owner Managed Update Engine (v29.0):
 * - Checks GitHub Releases (`axeldelaro/campwa`) on boot, periodically (4h), or on Parent demand.
 * - Verifies package name (`com.sentinelcam.app`) and version code/name before installing.
 * - Installs updates via standard Android `PackageInstaller.Session` (Device Owner policy install).
 * - When `forceRebootOnUpdate` is enabled and a version change completes, triggers an official
 *   `DevicePolicyManager.reboot(admin)` restart so all managed services boot cleanly on the new release.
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

    const val ACTION_OTA_INSTALL_RESULT = "com.sentinelcam.app.action.MDM_OTA_INSTALL_RESULT"
    private const val RELEASES_API_URL = "https://api.github.com/repos/axeldelaro/campwa/releases/latest"
    private const val MIN_CHECK_INTERVAL_MS = 4L * 3600_000L

    private val inFlight = AtomicBoolean(false)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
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
            val vName = pi.versionName ?: "29.0.0"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            Pair(vName, vCode)
        } catch (_: Throwable) {
            Pair("29.0.0", 33L)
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

    private fun setOtaProgress(context: Context, state: String, message: String, pct: Int) {
        prefs(context).edit()
            .putString(KEY_OTA_STATE, state)
            .putString(KEY_OTA_MESSAGE, message)
            .putInt(KEY_OTA_PROGRESS, pct.coerceIn(0, 100))
            .commit()
    }

    /**
     * Parses semantic numbers from release tag e.g. `v29.0.64` -> Triple(29, 0, 64)
     * and installed versionName e.g. `29.0.0` -> Triple(29, 0, 0).
     */
    private fun parseVersionTuple(raw: String): Triple<Int, Int, Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val parts = cleaned.split(".")
        val maj = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val min = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        return Triple(maj, min, patch)
    }

    fun isTagNewerThanInstalled(releaseTag: String, installedVersionName: String, lastAppliedTag: String): Boolean {
        if (releaseTag.isBlank()) return false
        if (lastAppliedTag.equals(releaseTag, ignoreCase = true)) return false
        val rel = parseVersionTuple(releaseTag)
        val cur = parseVersionTuple(installedVersionName)
        if (rel.first != cur.first) return rel.first > cur.first
        if (rel.second != cur.second) return rel.second > cur.second
        if (lastAppliedTag.isNotBlank()) {
            val applied = parseVersionTuple(lastAppliedTag)
            if (rel.first == applied.first && rel.second == applied.second) {
                return rel.third > applied.third
            }
        }
        return false
    }

    fun scheduleCheckAsync(context: Context, trigger: String, forceInstall: Boolean = false) {
        val appCtx = context.applicationContext
        Thread({
            checkAndUpdateSync(appCtx, trigger = trigger, installIfAvailable = true, forceInstall = forceInstall)
        }, "SentinelMdmOta").apply {
            isDaemon = true
            start()
        }
    }

    fun checkAndUpdateSync(
        context: Context,
        trigger: String,
        installIfAvailable: Boolean = true,
        forceInstall: Boolean = false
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
            setOtaProgress(appCtx, "checking", "Vérification de la dernière version…", 5)
            val req = Request.Builder()
                .url(RELEASES_API_URL)
                .header("User-Agent", "SentinelCam-MDM-OTA/29")
                .header("Accept", "application/vnd.github+json")
                .build()

            var releaseTag = ""
            var apkDownloadUrl = ""
            var apkExpectedSize = 0L

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    setOtaProgress(appCtx, "error", "Serveur GitHub indisponible (HTTP ${resp.code}).", 0)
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
                setOtaProgress(appCtx, "up_to_date", "Déjà à jour ($curName · $releaseTag).", 100)
                return Pair(true, "Application déjà à jour (v$curName · $releaseTag).")
            }

            if (!installIfAvailable) {
                setOtaProgress(appCtx, "available", "Nouvelle version disponible : $releaseTag", 0)
                return Pair(true, "Nouvelle version disponible : $releaseTag")
            }

            if (!isDo) {
                setOtaProgress(appCtx, "available", "Version $releaseTag prête (MDM requis pour installation auto).", 0)
                return Pair(false, "Mode Appareil Géré (MDM) requis pour la mise à jour silencieuse.")
            }

            if (apkDownloadUrl.isEmpty()) {
                setOtaProgress(appCtx, "error", "Fichier APK introuvable dans la release $releaseTag.", 0)
                return Pair(false, "Aucun fichier APK trouvé dans la release $releaseTag.")
            }

            // Download signed APK to private storage
            setOtaProgress(appCtx, "downloading", "Téléchargement de $releaseTag…", 15)
            val otaDir = File(appCtx.filesDir, "ota").apply { mkdirs() }
            val apkFile = File(otaDir, "SentinelCam-ota.apk")
            if (apkFile.exists()) apkFile.delete()

            val dlReq = Request.Builder()
                .url(apkDownloadUrl)
                .header("User-Agent", "SentinelCam-MDM-OTA/29")
                .build()

            httpClient.newCall(dlReq).execute().use { dlResp ->
                if (!dlResp.isSuccessful) {
                    setOtaProgress(appCtx, "error", "Échec téléchargement (HTTP ${dlResp.code}).", 0)
                    return Pair(false, "Téléchargement échoué (HTTP ${dlResp.code}).")
                }
                val body = dlResp.body ?: run {
                    setOtaProgress(appCtx, "error", "Flux APK vide.", 0)
                    return Pair(false, "Flux APK vide.")
                }
                val totalLen = body.contentLength().takeIf { it > 0L } ?: apkExpectedSize
                var downloaded = 0L
                var lastPct = 15
                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { out ->
                        val buf = ByteArray(32_768)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            downloaded += r
                            if (totalLen > 0L) {
                                val pct = (15 + ((downloaded * 70L) / totalLen).toInt()).coerceIn(15, 85)
                                if (pct >= lastPct + 10) {
                                    lastPct = pct
                                    setOtaProgress(appCtx, "downloading", "Téléchargement $releaseTag ($pct %)…", pct)
                                }
                            }
                        }
                        out.flush()
                    }
                }
            }

            if (!apkFile.exists() || apkFile.length() < 5_000_000L) {
                apkFile.delete()
                setOtaProgress(appCtx, "error", "Fichier APK incomplet.", 0)
                return Pair(false, "Téléchargement incomplet.")
            }

            // Validate APK archive metadata before installing
            setOtaProgress(appCtx, "verifying", "Vérification de l’APK $releaseTag…", 88)
            val archiveInfo = try {
                appCtx.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            } catch (_: Throwable) {
                null
            }
            if (archiveInfo == null || archiveInfo.packageName != appCtx.packageName) {
                apkFile.delete()
                setOtaProgress(appCtx, "error", "Package APK invalide.", 0)
                return Pair(false, "L’APK téléchargé ne correspond pas à SentinelCam.")
            }
            val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                archiveInfo.versionCode.toLong()
            }
            val archiveName = archiveInfo.versionName ?: ""

            // Prevent infinite update/reboot loops if downloaded APK is not newer (unless explicitly forced by Parent)
            val versionActuallyChanged = archiveCode > curCode || (archiveName.isNotEmpty() && archiveName != curName)
            if (!versionActuallyChanged && !forceInstall) {
                prefs(appCtx).edit().putString(KEY_LAST_APPLIED_TAG, releaseTag).commit()
                apkFile.delete()
                setOtaProgress(appCtx, "up_to_date", "Déjà sur la dernière build ($curName).", 100)
                return Pair(true, "Aucune nouvelle version à installer ($curName).")
            }

            // Record pending reboot state BEFORE PackageInstaller replaces our own process!
            val shouldReboot = isForceRebootEnabled(appCtx)
            prefs(appCtx).edit()
                .putBoolean(KEY_PENDING_REBOOT, shouldReboot)
                .putString(KEY_PENDING_TAG, releaseTag)
                .commit()

            setOtaProgress(appCtx, "installing", "Installation MDM silencieuse de $releaseTag…", 94)
            PortalPreferences(appCtx).appendSecurityEvent(
                kind = "admin",
                title = "Mise à jour MDM $releaseTag",
                detail = if (shouldReboot) {
                    "Installation silencieuse lancée (redémarrage automatique prévu)."
                } else {
                    "Installation silencieuse lancée."
                }
            )

            val installedOk = installApkSilently(appCtx, apkFile)
            if (!installedOk) {
                prefs(appCtx).edit().putBoolean(KEY_PENDING_REBOOT, false).commit()
                setOtaProgress(appCtx, "error", "Échec session PackageInstaller.", 0)
                return Pair(false, "Impossible de lancer l’installation MDM.")
            }

            return Pair(
                true,
                if (shouldReboot) {
                    "Mise à jour MDM $releaseTag en cours — redémarrage automatique du téléphone dès la fin."
                } else {
                    "Mise à jour MDM $releaseTag en cours d’installation silencieuse."
                }
            )
        } catch (t: Throwable) {
            setOtaProgress(appCtx, "error", "Erreur OTA : ${t.message ?: "réseau"}", 0)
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
            }
            val sessionId = pi.createSession(params)
            val session = pi.openSession(sessionId)
            session.openWrite("sentinelcam_ota", 0L, apkFile.length()).use { out ->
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
     * Called right after `ACTION_MY_PACKAGE_REPLACED` or `OtaInstallResultReceiver(STATUS_SUCCESS)`
     * to finalize OTA state and execute the Device Owner enforced reboot!
     */
    fun handlePostUpdateRebootIfPending(context: Context, source: String) {
        val appCtx = context.applicationContext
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

        // Clean up temporary OTA APK file
        try {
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
                // Retry cleanly if an active voice call temporarily deferred dpm.reboot()
                if (attempt < 4) {
                    triggerEnforcedRebootWithRetry(appCtx, attempt + 1)
                }
            }
        }, delayMs)
    }

    fun onInstallResultReceived(context: Context, status: Int, message: String) {
        val appCtx = context.applicationContext
        if (status == PackageInstaller.STATUS_SUCCESS) {
            handlePostUpdateRebootIfPending(appCtx, "installer")
        } else {
            prefs(appCtx).edit().putBoolean(KEY_PENDING_REBOOT, false).commit()
            setOtaProgress(appCtx, "error", "Installation refusée ($status): $message", 0)
            try {
                PortalPreferences(appCtx).appendSecurityEvent(
                    kind = "admin",
                    title = "Échec mise à jour MDM",
                    detail = "Code $status : $message"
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
