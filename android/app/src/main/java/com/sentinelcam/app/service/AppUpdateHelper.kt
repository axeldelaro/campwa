package com.sentinelcam.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.sentinelcam.app.control.AccessibilityPinShieldOverlay
import com.sentinelcam.app.control.ReadOnlyScreenOverlay
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Cryptographically Verified OTA Auto-Updater for AdminHub.
 * - Checks official GitHub Releases (`axeldelaro/campwa`) automatically on boot, every 6h, or on parent demand.
 * - Verifies packageName (`com.sentinelcam.app`), strictly higher `versionCode`, AND matching RSA/SHA-256 signing certificate
 *   before EVER allowing installation.
 * - Opens a short 90-second verified self-update window so updates succeed even while parental locks/pause/curfew are active,
 *   without ever weakening anti-uninstall protection.
 */
object AppUpdateHelper {

    private const val GITHUB_LATEST_RELEASE_API = "https://api.github.com/repos/axeldelaro/campwa/releases/latest"
    private const val FALLBACK_APK_URL = "https://github.com/axeldelaro/campwa/releases/latest/download/SentinelCam.apk"
    private const val PREFS_NAME = "sentinel_ota_updater_v1"
    private const val UPDATE_NOTIF_CHANNEL_ID = "adminhub_updates"
    private const val UPDATE_NOTIF_ID = 49012

    private val lock = Any()

    @Volatile
    var selfUpdateWindowUntilMs: Long = 0L
        private set

    @Volatile
    var downloading: Boolean = false
        private set

    @Volatile
    var pendingPromptOnScreenOn: Boolean = false
        private set

    @Volatile
    var lastCheckMs: Long = 0L
        private set

    @Volatile
    var latestRemoteTag: String = ""
        private set

    @Volatile
    var readyApkVersionCode: Long = 0L
        private set

    @Volatile
    var readyApkVersionName: String = ""
        private set

    @Volatile
    var lastStatusMessage: String = "À jour"
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun isSelfUpdateWindowActive(now: Long = System.currentTimeMillis()): Boolean {
        return selfUpdateWindowUntilMs > now
    }

    fun openSelfUpdateWindow(context: Context, durationMs: Long = 90_000L) {
        selfUpdateWindowUntilMs = System.currentTimeMillis() + durationMs.coerceIn(15_000L, 120_000L)
        try {
            AccessibilityPinShieldOverlay.hide()
            ReadOnlyScreenOverlay.syncWithUntilMs(context.applicationContext, 0L)
        } catch (_: Throwable) {
        }
    }

    fun isPackageInstallerPkg(pkgLower: String): Boolean {
        return pkgLower.contains("packageinstaller") ||
            pkgLower == "com.oplus.appdetail" ||
            pkgLower == "com.coloros.safecenter" ||
            pkgLower == "com.vivo.packageinstaller"
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.applicationContext.packageManager.canRequestPackageInstalls()
            } catch (_: Throwable) {
                false
            }
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val appCtx = context.applicationContext
        openSelfUpdateWindow(appCtx, 90_000L)
        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appCtx.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appCtx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun getUpdatesDir(context: Context): File {
        val dir = File(context.applicationContext.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getReadyApkFile(context: Context): File {
        return File(getUpdatesDir(context), "AdminHub-update.apk")
    }

    fun getCurrentVersionInfo(context: Context): Pair<String, Long> {
        return try {
            val appCtx = context.applicationContext
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.packageManager.getPackageInfo(appCtx.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            Pair(pi.versionName ?: "61.0.0", code)
        } catch (_: Throwable) {
            Pair("61.0.0", 68L)
        }
    }

    fun getStatusJson(context: Context): JSONObject {
        val appCtx = context.applicationContext
        val (curName, curCode) = getCurrentVersionInfo(appCtx)
        val readyFile = getReadyApkFile(appCtx)
        val ready = readyFile.exists() && readyFile.length() > 1_000_000L && readyApkVersionCode > curCode
        return JSONObject().apply {
            put("currentVersion", curName)
            put("currentVersionCode", curCode)
            put("latestTag", latestRemoteTag.ifBlank { "v$curName" })
            put("updateAvailable", ready)
            put("readyVersion", readyApkVersionName)
            put("readyVersionCode", if (ready) readyApkVersionCode else curCode)
            put("downloading", downloading)
            put("canInstallUnknownApps", canInstallPackages(appCtx))
            put("lastCheckMs", lastCheckMs)
            put("statusMessage", lastStatusMessage)
            if (!lastError.isNullOrBlank()) put("error", lastError)
        }
    }

    /**
     * Checks GitHub Releases, downloads & cryptographically verifies any newer APK,
     * and optionally launches Android's PackageInstaller (even while locked by parent).
     */
    fun checkAndDownloadUpdate(
        context: Context,
        autoPromptInstall: Boolean = true,
        forcePromptIfReady: Boolean = false,
        screenInteractive: Boolean = true
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (downloading) {
                return Pair(true, "Téléchargement de la mise à jour déjà en cours…")
            }
            downloading = true
            lastError = null
        }

        try {
            val (curName, curCode) = getCurrentVersionInfo(appCtx)
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val readyFile = getReadyApkFile(appCtx)

            // 1) If we already have a verified newer APK cached on disk, prompt directly if requested
            if (readyFile.exists() && readyFile.length() > 1_000_000L) {
                val cachedVer = verifyDownloadedApk(appCtx, readyFile, curCode)
                if (cachedVer != null) {
                    readyApkVersionCode = cachedVer.second
                    readyApkVersionName = cachedVer.first
                    if (forcePromptIfReady) {
                        val launched = promptOrNotifyInstall(appCtx, readyFile, cachedVer.first, screenInteractive, forceImmediate = true)
                        return Pair(true, launched)
                    }
                } else {
                    try { readyFile.delete() } catch (_: Throwable) {}
                    readyApkVersionCode = 0L
                    readyApkVersionName = ""
                }
            }

            // 2) Query GitHub Releases Latest API
            val releaseMeta = fetchLatestReleaseMeta()
            lastCheckMs = System.currentTimeMillis()
            if (releaseMeta == null) {
                lastError = "Serveur GitHub injoignable pour le moment."
                lastStatusMessage = "Vérification impossible (hors ligne)"
                return Pair(false, lastError!!)
            }

            val (tag, apkUrl) = releaseMeta
            latestRemoteTag = tag

            // Skip re-downloading if we already verified this exact tag has versionCode <= current installed version
            val lastCheckedTag = sp.getString("last_tag", "") ?: ""
            val lastCheckedCode = sp.getLong("last_tag_code", 0L)
            if (tag.isNotBlank() && tag == lastCheckedTag && lastCheckedCode <= curCode && !forcePromptIfReady) {
                lastStatusMessage = "Application à jour (v$curName)"
                return Pair(true, lastStatusMessage)
            }

            if (!isAllowedDownloadUrl(apkUrl)) {
                lastError = "URL de téléchargement refusée par sécurité."
                return Pair(false, lastError!!)
            }

            // 3) Download APK to temporary file
            lastStatusMessage = "Téléchargement de $tag…"
            val tempFile = File(getUpdatesDir(appCtx), "AdminHub-update.apk.part")
            if (tempFile.exists()) tempFile.delete()

            val dlOk = downloadApkFile(apkUrl, tempFile)
            if (!dlOk || !tempFile.exists() || tempFile.length() < 1_000_000L) {
                try { tempFile.delete() } catch (_: Throwable) {}
                lastError = "Téléchargement interrompu."
                lastStatusMessage = "Échec du téléchargement"
                return Pair(false, lastError!!)
            }

            // 4) Strict cryptographic + versionCode verification
            val verified = inspectArchiveAndSignature(appCtx, tempFile)
            if (verified == null) {
                try { tempFile.delete() } catch (_: Throwable) {}
                lastError = "APK rejeté : signature cryptographique ou paquet invalide."
                lastStatusMessage = "Mise à jour refusée (sécurité)"
                return Pair(false, lastError!!)
            }

            val (apkVerName, apkVerCode) = verified
            sp.edit()
                .putString("last_tag", tag)
                .putLong("last_tag_code", apkVerCode)
                .apply()

            if (apkVerCode <= curCode) {
                try { tempFile.delete() } catch (_: Throwable) {}
                if (readyFile.exists()) try { readyFile.delete() } catch (_: Throwable) {}
                readyApkVersionCode = 0L
                readyApkVersionName = ""
                lastStatusMessage = "Application déjà à jour (v$curName · build $curCode)"
                return Pair(true, lastStatusMessage)
            }

            if (readyFile.exists()) readyFile.delete()
            if (!tempFile.renameTo(readyFile)) {
                tempFile.copyTo(readyFile, overwrite = true)
                tempFile.delete()
            }
            readyApkVersionCode = apkVerCode
            readyApkVersionName = apkVerName
            lastStatusMessage = "Mise à jour v$apkVerName (build $apkVerCode) prête"

            if (autoPromptInstall) {
                val msg = promptOrNotifyInstall(appCtx, readyFile, apkVerName, screenInteractive, forceImmediate = forcePromptIfReady)
                return Pair(true, msg)
            }
            postUpdateReadyNotification(appCtx, readyFile, apkVerName)
            return Pair(true, lastStatusMessage)
        } catch (t: Throwable) {
            lastError = "Erreur mise à jour : ${t.message}"
            return Pair(false, lastError!!)
        } finally {
            synchronized(lock) {
                downloading = false
            }
        }
    }

    /**
     * Called when screen turns on after an overnight background download:
     * opens the verified installer dialog immediately.
     */
    fun triggerPendingInstallIfReady(context: Context) {
        if (!pendingPromptOnScreenOn) return
        val appCtx = context.applicationContext
        val readyFile = getReadyApkFile(appCtx)
        val (_, curCode) = getCurrentVersionInfo(appCtx)
        if (!readyFile.exists() || readyApkVersionCode <= curCode) {
            pendingPromptOnScreenOn = false
            return
        }
        if (!canInstallPackages(appCtx)) return
        pendingPromptOnScreenOn = false
        launchSystemInstaller(appCtx, readyFile)
    }

    private fun promptOrNotifyInstall(
        context: Context,
        apkFile: File,
        verName: String,
        screenInteractive: Boolean,
        forceImmediate: Boolean
    ): String {
        postUpdateReadyNotification(context, apkFile, verName)
        if (!canInstallPackages(context)) {
            if (forceImmediate) {
                openInstallPermissionSettings(context)
                return "Mise à jour v$verName téléchargée. Autorisez « Sources inconnues » pour AdminHub sur le téléphone."
            }
            return "Mise à jour v$verName téléchargée (autorisation Sources inconnues requise)."
        }
        if (!screenInteractive && !forceImmediate) {
            pendingPromptOnScreenOn = true
            return "Mise à jour v$verName téléchargée — installation proposée dès le réveil de l’écran."
        }
        val launched = launchSystemInstaller(context, apkFile)
        return if (launched) {
            "Installation de AdminHub v$verName lancée (autorisée même verrouillé)."
        } else {
            "Mise à jour v$verName prête dans la notification système."
        }
    }

    fun launchSystemInstaller(context: Context, apkFile: File = getReadyApkFile(context)): Boolean {
        val appCtx = context.applicationContext
        if (!apkFile.exists() || apkFile.length() < 1_000_000L) return false
        val (_, curCode) = getCurrentVersionInfo(appCtx)
        // Re-verify signature right before launching installer
        if (verifyDownloadedApk(appCtx, apkFile, curCode) == null) return false

        // Open verified 90s self-update window so parent locks/pause/curfew/read-only don't cover PackageInstaller
        openSelfUpdateWindow(appCtx, 90_000L)

        return try {
            val contentUri = FileProvider.getUriForFile(
                appCtx,
                "${appCtx.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appCtx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun postUpdateReadyNotification(context: Context, apkFile: File, verName: String) {
        try {
            val appCtx = context.applicationContext
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    UPDATE_NOTIF_CHANNEL_ID,
                    "Mises à jour AdminHub",
                    NotificationManager.IMPORTANCE_HIGH
                )
                nm.createNotificationChannel(ch)
            }

            val installIntent = if (canInstallPackages(appCtx)) {
                val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", apkFile)
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${appCtx.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                return
            }

            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pending = PendingIntent.getActivity(appCtx, UPDATE_NOTIF_ID, installIntent, piFlags)

            val notif = NotificationCompat.Builder(appCtx, UPDATE_NOTIF_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Mise à jour AdminHub v$verName prête")
                .setContentText("Appuyez pour installer (fonctionne même sous verrouillage)")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()

            nm.notify(UPDATE_NOTIF_ID, notif)
        } catch (_: Throwable) {
        }
    }

    private fun fetchLatestReleaseMeta(): Pair<String, String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(GITHUB_LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AdminHub-Android-Updater")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            var apkUrl = FALLBACK_APK_URL
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name", "")
                    val url = a.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                        apkUrl = url
                        break
                    }
                }
            }
            Pair(tag, apkUrl)
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun isAllowedDownloadUrl(urlStr: String): Boolean {
        return try {
            val u = URL(urlStr)
            if (!u.protocol.equals("https", ignoreCase = true)) return false
            val host = u.host.lowercase(Locale.US)
            host == "github.com" ||
                host.endsWith(".github.com") ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")
        } catch (_: Throwable) {
            false
        }
    }

    private fun downloadApkFile(urlStr: String, destFile: File): Boolean {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            if (!isAllowedDownloadUrl(currentUrl)) return false
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    setRequestProperty("User-Agent", "AdminHub-Android-Updater")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: return false
                    currentUrl = loc
                    redirects++
                    continue
                }
                if (code !in 200..299) return false

                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            // Hard safety cap: reject abnormal files > 120 MB
                            if (total > 120L * 1024L * 1024L) return false
                            output.write(buf, 0, read)
                        }
                        output.flush()
                    }
                }
                return true
            } catch (_: Throwable) {
                return false
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return false
    }

    private fun verifyDownloadedApk(context: Context, apkFile: File, currentVersionCode: Long): Pair<String, Long>? {
        val info = inspectArchiveAndSignature(context, apkFile) ?: return null
        return if (info.second > currentVersionCode) info else null
    }

    private fun inspectArchiveAndSignature(context: Context, apkFile: File): Pair<String, Long>? {
        return try {
            val pm = context.applicationContext.packageManager
            val archiveInfo: PackageInfo = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            }) ?: return null

            if (archiveInfo.packageName != context.packageName) return null

            val installedSigs = getInstalledSignatureDigests(context)
            val archiveSigs = extractSignatureDigests(archiveInfo)
            if (installedSigs.isEmpty() || archiveSigs.isEmpty()) return null
            val sigMatches = archiveSigs.any { installedSigs.contains(it) }
            if (!sigMatches) return null

            val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                archiveInfo.versionCode.toLong()
            }
            val verName = archiveInfo.versionName ?: "61.0.0"
            Pair(verName, verCode)
        } catch (_: Throwable) {
            null
        }
    }

    private fun getInstalledSignatureDigests(context: Context): Set<String> {
        return try {
            val pm = context.applicationContext.packageManager
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
            extractSignatureDigests(pi)
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private fun extractSignatureDigests(pi: PackageInfo): Set<String> {
        val out = HashSet<String>()
        try {
            val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.signingInfo?.let { si ->
                    if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pi.signatures
            } ?: return emptySet()
            val md = MessageDigest.getInstance("SHA-256")
            for (s in sigs) {
                val hash = md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
                out.add(hash)
            }
        } catch (_: Throwable) {
        }
        return out
    }
}
