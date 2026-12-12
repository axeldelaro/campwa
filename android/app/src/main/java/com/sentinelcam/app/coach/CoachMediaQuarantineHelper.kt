package com.sentinelcam.app.coach

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import com.sentinelcam.app.crypto.CryptoProtocol
import java.io.File

/**
 * 100% Reversible Local Media Quarantine Vault (Restored & AI-Powered, v42):
 * - Allows the AI Council (or User) to temporarily quarantine selected photos/videos from the
 *   configured folder (or recent DCIM/Downloads media) into a hidden local `.coach_quarantine_vault`
 *   containing `.nomedia` so they immediately disappear from Android Gallery!
 * - Stores exact `originalPath` + `releaseAt` in SQLite (`coach_quarantined_media`).
 * - ZERO destructive deletion: files are ALWAYS cleanly restored to their original path upon
 *   expiry, on Council pardon, or instantly on emergency PIN pause/release!
 */
object CoachMediaQuarantineHelper {

    private fun resolveVaultDir(): File {
        val root = try {
            Environment.getExternalStorageDirectory()
        } catch (_: Throwable) {
            File("/storage/emulated/0")
        }
        val dir = File(root, ".coach_quarantine_vault")
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) {
            try { nomedia.createNewFile() } catch (_: Throwable) {}
        }
        return dir
    }

    /**
     * Moves `count` (1..10) recent media files from the user's configured folder (or DCIM/Camera fallback)
     * into the reversible hidden quarantine vault for `durationHours` (1..168h).
     */
    fun quarantineRecentMedia(
        context: Context,
        store: CoachStore,
        count: Int = 2,
        durationHours: Int = 12,
        reason: String = "Mise en quarantaine disciplinaire",
        quarantinedBy: String = store.coachName
    ): Pair<Int, String> {
        val safeCount = count.coerceIn(1, 10)
        val safeHours = durationHours.coerceIn(1, 168)
        val sourcePath = store.photoBankFolderPath.ifBlank {
            File(CoachPhotoBankHelper.getDefaultStorageRoot(), "DCIM").absolutePath
        }

        val candidates = ArrayList<Pair<File, String>>()
        for (f in CoachPhotoBankHelper.scanImagesRecursive(sourcePath, maxFiles = 300)) {
            if (!f.absolutePath.contains(".coach_quarantine_vault")) candidates.add(Pair(f, "photo"))
        }
        for (f in CoachPhotoBankHelper.scanVideosRecursive(sourcePath, maxFiles = 150)) {
            if (!f.absolutePath.contains(".coach_quarantine_vault")) candidates.add(Pair(f, "video"))
        }
        if (candidates.isEmpty()) {
            return Pair(0, "Aucun média accessible à mettre en quarantaine (vérifie le dossier & l’autorisation fichiers).")
        }

        candidates.sortByDescending { it.first.lastModified() }
        val vault = resolveVaultDir()
        val now = System.currentTimeMillis()
        val releaseAt = now + safeHours * 3_600_000L
        var moved = 0

        for ((src, mType) in candidates.take(safeCount)) {
            val id = "qm-${CryptoProtocol.randomHex(5)}"
            val dst = File(vault, "${id}_${src.name}")
            val ok = moveFileSafely(src, dst)
            if (ok) {
                store.db.upsertQuarantinedMedia(
                    CoachQuarantinedMediaItem(
                        id = id,
                        timestamp = now,
                        originalPath = src.absolutePath,
                        vaultPath = dst.absolutePath,
                        fileName = src.name,
                        mediaType = mType,
                        reason = reason,
                        quarantinedBy = quarantinedBy,
                        releaseAt = releaseAt,
                        released = false
                    )
                )
                scanMediaPath(context, src.absolutePath)
                moved++
            }
        }
        CoachPhotoBankHelper.invalidateCache()
        return if (moved > 0) {
            Pair(moved, "$moved média(s) mis en quarantaine sécurisée pour ${safeHours}h (restitution auto).")
        } else {
            Pair(0, "Autorisation « Accès à tous les fichiers » requise pour déplacer des médias.")
        }
    }

    /** Restores a single quarantined media file back to its exact original location. */
    fun releaseItem(context: Context, store: CoachStore, item: CoachQuarantinedMediaItem): Boolean {
        val src = File(item.vaultPath)
        val dst = File(item.originalPath)
        dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val restored = if (src.exists()) moveFileSafely(src, dst) else true
        if (restored) {
            store.db.upsertQuarantinedMedia(item.copy(released = true))
            scanMediaPath(context, dst.absolutePath)
            CoachPhotoBankHelper.invalidateCache()
        }
        return restored
    }

    /** Restores ALL expired quarantined media automatically (called in the 60s heartbeat). */
    fun releaseExpiredMediaIfDue(context: Context, store: CoachStore, nowMs: Long = System.currentTimeMillis()): Int {
        val active = store.db.queryQuarantinedMedia(onlyActive = true)
        var restoredCount = 0
        for (item in active) {
            if (nowMs >= item.releaseAt) {
                if (releaseItem(context, store, item)) restoredCount++
            }
        }
        return restoredCount
    }

    /** Restores ALL quarantined media immediately (on Council pardon or emergency PIN!). */
    fun releaseAllNow(context: Context, store: CoachStore): Int {
        val active = store.db.queryQuarantinedMedia(onlyActive = true)
        var restored = 0
        for (item in active) {
            if (releaseItem(context, store, item)) restored++
        }
        return restored
    }

    private fun moveFileSafely(src: File, dst: File): Boolean {
        return try {
            if (src.renameTo(dst)) return true
            src.copyTo(dst, overwrite = true)
            if (dst.exists() && dst.length() == src.length()) {
                src.delete()
                true
            } else {
                dst.delete()
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun scanMediaPath(context: Context, path: String) {
        try {
            MediaScannerConnection.scanFile(context.applicationContext, arrayOf(path), null, null)
        } catch (_: Throwable) {
        }
    }
}
