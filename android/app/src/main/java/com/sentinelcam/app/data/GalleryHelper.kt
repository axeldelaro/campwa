package com.sentinelcam.app.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

/**
 * #25: Public Photo & Video Gallery Reader + Quarantine Vault (MediaStore)
 * Strictly excludes hidden folders, dot-prefixed directories, .nomedia directories,
 * vault/private buckets, and trashed items.
 */
object GalleryHelper {

    private val HIDDEN_BUCKET_KEYWORDS = setOf(
        "hidden",
        "private",
        "locked",
        "secret",
        "vault",
        "coffre",
        "trash",
        "bin",
        "recycle",
        "corbeille",
        "thumbnails",
        "cache",
        "safefolder",
        "securefolder",
        "masqué",
        "masque"
    )

    fun hasGalleryPermission(context: Context): Boolean {
        if (hasStorageManagePermission(context)) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasVideoReadPermission(context: Context): Boolean {
        if (hasStorageManagePermission(context)) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasStorageManagePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Environment.isExternalStorageManager()
            } catch (_: Throwable) {
                false
            }
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isHiddenPath(relativePath: String?, dataPath: String?, bucketName: String?): Boolean {
        val bucketLower = bucketName.orEmpty().lowercase(Locale.FRENCH)
        if (bucketLower.startsWith(".")) return true
        for (kw in HIDDEN_BUCKET_KEYWORDS) {
            if (bucketLower.contains(kw)) return true
        }

        val combinedPath = (relativePath.orEmpty() + "/" + dataPath.orEmpty()).replace('\\', '/')
        for (seg in combinedPath.split('/')) {
            val clean = seg.trim()
            if (clean.startsWith(".") && clean.length > 1) return true
            val low = clean.lowercase(Locale.FRENCH)
            if (low == ".nomedia" || low == ".thumbnails" || low == ".trash" || low == ".private") {
                return true
            }
        }

        if (!dataPath.isNullOrBlank()) {
            try {
                val parent = File(dataPath).parentFile
                if (parent != null) {
                    if (parent.name.startsWith(".")) return true
                    if (File(parent, ".nomedia").exists()) return true
                    val grandParent = parent.parentFile
                    if (grandParent != null && File(grandParent, ".nomedia").exists()) return true
                }
            } catch (_: Throwable) {
            }
        }
        return false
    }

    private data class RawMedia(
        val rawId: Long,
        val isVideo: Boolean,
        val name: String,
        val album: String,
        val dateMs: Long,
        val width: Int,
        val height: Int,
        val durationSec: Int,
        val sizeBytes: Long
    ) {
        val wireId: String get() = if (isVideo) "v_$rawId" else rawId.toString()
    }

    fun listGalleryPage(
        context: Context,
        page: Int = 0,
        pageSize: Int = 18,
        albumFilter: String = ""
    ): JSONObject {
        if (!hasGalleryPermission(context)) {
            return JSONObject().apply {
                put("error", "Autorisation Galerie (Photos & Vidéos) manquante sur le smartphone.")
                put("items", JSONArray())
                put("albums", JSONArray())
                put("totalCount", 0)
                put("hasMore", false)
            }
        }

        val safePage = page.coerceAtLeast(0)
        val safePageSize = pageSize.coerceIn(6, 24)
        val cleanAlbum = albumFilter.trim()

        val allVisible = ArrayList<RawMedia>()
        val albumCounts = LinkedHashMap<String, Int>()

        // 1. Collect public Images
        queryMediaCollection(
            context = context,
            collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            isVideo = false,
            cleanAlbum = cleanAlbum,
            outList = allVisible,
            albumCounts = albumCounts
        )

        // 2. Collect public Videos (#25)
        if (hasVideoReadPermission(context)) {
            queryMediaCollection(
                context = context,
                collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                isVideo = true,
                cleanAlbum = cleanAlbum,
                outList = allVisible,
                albumCounts = albumCounts
            )
        }

        allVisible.sortByDescending { it.dateMs }

        val start = safePage * safePageSize
        val slice = if (start < allVisible.size) {
            allVisible.subList(start, minOf(allVisible.size, start + safePageSize))
        } else {
            emptyList()
        }

        val itemsArr = JSONArray()
        for (m in slice) {
            val thumb = loadMediaThumbnailBase64(context, m.rawId, m.isVideo) ?: continue
            itemsArr.put(
                JSONObject().apply {
                    put("id", m.wireId)
                    put("name", m.name)
                    put("album", m.album)
                    put("dateTaken", m.dateMs)
                    put("width", m.width)
                    put("height", m.height)
                    put("mediaType", if (m.isVideo) "video" else "image")
                    if (m.isVideo) {
                        put("durationSec", m.durationSec)
                        put("sizeBytes", m.sizeBytes)
                    }
                    put("thumbBase64", thumb)
                }
            )
        }

        val albumsArr = JSONArray()
        for ((alb, cnt) in albumCounts.entries.sortedByDescending { it.value }.take(16)) {
            albumsArr.put(
                JSONObject().apply {
                    put("name", alb)
                    put("count", cnt)
                }
            )
        }

        return JSONObject().apply {
            put("items", itemsArr)
            put("albums", albumsArr)
            put("page", safePage)
            put("totalCount", allVisible.size)
            put("hasMore", start + slice.size < allVisible.size)
            put("quarantineCount", readQuarantineIndex(context).length())
            put("canManageFiles", hasStorageManagePermission(context))
        }
    }

    private fun queryMediaCollection(
        context: Context,
        collectionUri: Uri,
        isVideo: Boolean,
        cleanAlbum: String,
        outList: MutableList<RawMedia>,
        albumCounts: MutableMap<String, Int>
    ) {
        val projection = ArrayList<String>().apply {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.SIZE)
            if (isVideo) {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.IS_PENDING)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.IS_TRASHED)
            }
            @Suppress("DEPRECATION")
            add(MediaStore.MediaColumns.DATA)
        }.toTypedArray()

        try {
            context.contentResolver.query(
                collectionUri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                val idxId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val idxName = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val idxBucket = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val idxDateTaken = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val idxDateAdded = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val idxWidth = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val idxHeight = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val idxSize = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val idxDur = if (isVideo) c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1
                val idxRel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                val idxPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                } else -1
                val idxTrashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else -1
                @Suppress("DEPRECATION")
                val idxData = c.getColumnIndex(MediaStore.MediaColumns.DATA)

                var countInType = 0
                while (c.moveToNext() && countInType < 1000) {
                    if (idxPending >= 0 && c.getInt(idxPending) != 0) continue
                    if (idxTrashed >= 0 && c.getInt(idxTrashed) != 0) continue

                    val relPath = if (idxRel >= 0) c.getString(idxRel) else null
                    val dataPath = if (idxData >= 0) c.getString(idxData) else null
                    val defaultBucket = if (isVideo) "Vidéos" else "Photos"
                    val bucket = (if (idxBucket >= 0) c.getString(idxBucket) else null)
                        ?.trim()?.ifEmpty { defaultBucket } ?: defaultBucket

                    if (isHiddenPath(relPath, dataPath, bucket)) continue

                    albumCounts[bucket] = (albumCounts[bucket] ?: 0) + 1
                    countInType++
                    if (cleanAlbum.isNotEmpty() && !bucket.equals(cleanAlbum, ignoreCase = true)) {
                        continue
                    }

                    val id = c.getLong(idxId)
                    val fallbackExt = if (isVideo) "mp4" else "jpg"
                    val name = (if (idxName >= 0) c.getString(idxName) else null)
                        ?: "Media_$id.$fallbackExt"
                    val taken = if (idxDateTaken >= 0) c.getLong(idxDateTaken) else 0L
                    val added = if (idxDateAdded >= 0) c.getLong(idxDateAdded) * 1000L else 0L
                    val width = if (idxWidth >= 0) c.getInt(idxWidth) else 0
                    val height = if (idxHeight >= 0) c.getInt(idxHeight) else 0
                    val sizeBytes = if (idxSize >= 0) c.getLong(idxSize) else 0L
                    val durMs = if (idxDur >= 0) c.getLong(idxDur) else 0L

                    outList.add(
                        RawMedia(
                            rawId = id,
                            isVideo = isVideo,
                            name = name,
                            album = bucket,
                            dateMs = if (taken > 0L) taken else added,
                            width = width,
                            height = height,
                            durationSec = ((durMs + 500L) / 1000L).toInt().coerceAtLeast(0),
                            sizeBytes = sizeBytes
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun parseWireMediaId(mediaIdStr: String): Pair<Boolean, Long>? {
        val clean = mediaIdStr.trim()
        return if (clean.startsWith("v_")) {
            val id = clean.removePrefix("v_").toLongOrNull() ?: return null
            Pair(true, id)
        } else {
            val id = clean.toLongOrNull() ?: return null
            Pair(false, id)
        }
    }

    private fun uriForMedia(isVideo: Boolean, mediaId: Long): Uri {
        val base = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return ContentUris.withAppendedId(base, mediaId)
    }

    /* ==================== REMOTE DELETE & LOCKED QUARANTINE VAULT ==================== */

    private fun getQuarantineDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "quarantine_vault")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getQuarantineIndexFile(context: Context): File {
        return File(getQuarantineDir(context), "index.json")
    }

    private fun readQuarantineIndex(context: Context): JSONArray {
        return try {
            val f = getQuarantineIndexFile(context)
            if (!f.exists()) JSONArray() else JSONArray(f.readText())
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun writeQuarantineIndex(context: Context, arr: JSONArray) {
        try {
            getQuarantineIndexFile(context).writeText(arr.toString())
        } catch (_: Throwable) {
        }
    }

    private data class LookedUpMediaInfo(
        val path: String?,
        val name: String,
        val album: String,
        val mimeType: String,
        val durationSec: Int
    )

    private fun lookupMediaFileInfo(context: Context, isVideo: Boolean, mediaId: Long): LookedUpMediaInfo {
        val uri = uriForMedia(isVideo, mediaId)
        val defaultMime = if (isVideo) "video/mp4" else "image/jpeg"
        val defaultName = if (isVideo) "Video_$mediaId.mp4" else "Photo_$mediaId.jpg"
        val cols = ArrayList<String>().apply {
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            @Suppress("DEPRECATION")
            add(MediaStore.MediaColumns.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
            if (isVideo) {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
        }.toTypedArray()

        return try {
            context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                if (!c.moveToFirst()) {
                    return LookedUpMediaInfo(null, defaultName, "Galerie", defaultMime, 0)
                }
                val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: defaultName
                val album = c.getString(1)?.takeIf { it.isNotBlank() } ?: "Galerie"
                val mime = c.getString(2)?.takeIf { it.isNotBlank() } ?: defaultMime
                var path = c.getString(3)?.takeIf { it.isNotBlank() }
                var nextIdx = 4
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    if (path == null && c.columnCount > nextIdx) {
                        val rel = c.getString(nextIdx)?.trim().orEmpty()
                        if (rel.isNotEmpty()) {
                            @Suppress("DEPRECATION")
                            val root = Environment.getExternalStorageDirectory()
                            path = File(File(root, rel), name).absolutePath
                        }
                    }
                    nextIdx++
                }
                val durSec = if (isVideo && c.columnCount > nextIdx) {
                    ((c.getLong(nextIdx) + 500L) / 1000L).toInt().coerceAtLeast(0)
                } else 0
                LookedUpMediaInfo(path, name, album, mime, durSec)
            } ?: LookedUpMediaInfo(null, defaultName, "Galerie", defaultMime, 0)
        } catch (_: Throwable) {
            LookedUpMediaInfo(null, defaultName, "Galerie", defaultMime, 0)
        }
    }

    fun deletePublicPhoto(context: Context, mediaIdStr: String): Pair<Boolean, String?> {
        val (isVideo, mediaId) = parseWireMediaId(mediaIdStr)
            ?: return Pair(false, "Identifiant média invalide.")
        val uri = uriForMedia(isVideo, mediaId)
        val info = lookupMediaFileInfo(context, isVideo, mediaId)

        var fileDeleted = false
        var storeDeleted = false
        var fileExisted = false

        if (!info.path.isNullOrBlank()) {
            try {
                val f = File(info.path)
                fileExisted = f.exists()
                if (fileExisted && f.delete()) {
                    fileDeleted = true
                    try {
                        val parentPath = f.parentFile?.absolutePath
                        val toScan = if (parentPath != null) arrayOf(info.path, parentPath) else arrayOf(info.path)
                        MediaScannerConnection.scanFile(context, toScan, null, null)
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }

        try {
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows > 0) storeDeleted = true
        } catch (_: Throwable) {
        }

        val goneFromDisk = if (!info.path.isNullOrBlank()) {
            try { !File(info.path).exists() } catch (_: Throwable) { false }
        } else {
            storeDeleted
        }

        val deleted = fileDeleted || (storeDeleted && (!fileExisted || goneFromDisk))

        return if (deleted) {
            Pair(true, null)
        } else if (!hasStorageManagePermission(context)) {
            Pair(
                false,
                "Activez « Gestion des fichiers médias » dans AdminHub sur l’appareil pour autoriser la suppression et la quarantaine."
            )
        } else {
            Pair(false, "Suppression impossible pour ce média.")
        }
    }

    fun quarantinePhoto(context: Context, mediaIdStr: String): Pair<Boolean, String?> {
        if (!hasGalleryPermission(context)) {
            return Pair(false, "Autorisation Galerie manquante.")
        }
        val (isVideo, mediaId) = parseWireMediaId(mediaIdStr)
            ?: return Pair(false, "Identifiant média invalide.")
        val uri = uriForMedia(isVideo, mediaId)
        val info = lookupMediaFileInfo(context, isVideo, mediaId)

        // Pre-capture thumbnail before moving public file
        val preThumb = loadMediaThumbnailBase64(context, mediaId, isVideo)

        val qId = "q_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val ext = if (isVideo) "mp4" else "jpg"
        val dir = getQuarantineDir(context)
        val targetFile = File(dir, "$qId.$ext")

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return Pair(false, "Lecture du média impossible.")
            input.use { src ->
                FileOutputStream(targetFile).use { dst ->
                    src.copyTo(dst)
                }
            }
        } catch (t: Throwable) {
            targetFile.delete()
            return Pair(false, "Copie en quarantaine impossible : ${t.message}")
        }

        val (removed, err) = deletePublicPhoto(context, mediaIdStr)
        if (!removed) {
            targetFile.delete()
            return Pair(false, err ?: "Impossible de retirer le média de la galerie.")
        }

        if (!preThumb.isNullOrEmpty()) {
            try {
                File(dir, "$qId.thumb").writeText(preThumb)
            } catch (_: Throwable) {
            }
        }

        val idx = readQuarantineIndex(context)
        val entry = JSONObject().apply {
            put("id", qId)
            put("name", info.name)
            put("album", info.album)
            put("file", targetFile.name)
            put("mediaType", if (isVideo) "video" else "image")
            put("mimeType", info.mimeType)
            put("durationSec", info.durationSec)
            put("sizeBytes", targetFile.length())
            put("quarantinedAt", System.currentTimeMillis())
        }
        val next = JSONArray().apply {
            put(entry)
            for (i in 0 until idx.length()) put(idx.getJSONObject(i))
        }
        writeQuarantineIndex(context, next)
        return Pair(true, null)
    }

    fun listQuarantineItems(context: Context): JSONObject {
        val dir = getQuarantineDir(context)
        val idx = readQuarantineIndex(context)
        val items = JSONArray()
        val kept = JSONArray()

        for (i in 0 until idx.length()) {
            val obj = idx.optJSONObject(i) ?: continue
            val qId = obj.optString("id")
            val fileName = obj.optString("file", "")
            val f = File(dir, fileName)
            if (!f.exists()) continue
            kept.put(obj)
            val isVideo = obj.optString("mediaType") == "video" || fileName.endsWith(".mp4", true)
            val cachedThumbFile = File(dir, "$qId.thumb")
            val thumb = if (cachedThumbFile.exists()) {
                try { cachedThumbFile.readText().takeIf { it.isNotBlank() } } catch (_: Throwable) { null }
            } else null
            val finalThumb = thumb ?: loadFileThumbnailBase64(f, isVideo) ?: continue
            items.put(
                JSONObject().apply {
                    put("id", qId)
                    put("name", obj.optString("name", if (isVideo) "Video.mp4" else "Photo.jpg"))
                    put("album", obj.optString("album", "Quarantaine"))
                    put("dateTaken", obj.optLong("quarantinedAt", f.lastModified()))
                    put("width", 0)
                    put("height", 0)
                    put("mediaType", if (isVideo) "video" else "image")
                    if (isVideo) {
                        put("durationSec", obj.optInt("durationSec", 0))
                        put("sizeBytes", f.length())
                    }
                    put("thumbBase64", finalThumb)
                    put("quarantined", true)
                }
            )
        }
        if (kept.length() != idx.length()) {
            writeQuarantineIndex(context, kept)
        }
        return JSONObject().apply {
            put("items", items)
            put("totalCount", items.length())
        }
    }

    fun loadQuarantineMediaBytes(context: Context, qId: String): Triple<ByteArray?, String, String?> {
        val dir = getQuarantineDir(context)
        val idx = readQuarantineIndex(context)
        var targetObj: JSONObject? = null
        for (i in 0 until idx.length()) {
            val obj = idx.optJSONObject(i) ?: continue
            if (obj.optString("id") == qId) {
                targetObj = obj
                break
            }
        }
        val obj = targetObj ?: return Triple(null, "image/jpeg", "Média introuvable en quarantaine.")
        val f = File(dir, obj.optString("file", ""))
        if (!f.exists()) return Triple(null, "image/jpeg", "Fichier introuvable.")
        val isVideo = obj.optString("mediaType") == "video" || f.name.endsWith(".mp4", true)
        if (isVideo) {
            if (f.length() > 24L * 1024L * 1024L) {
                return Triple(null, "video/mp4", "Vidéo trop volumineuse (> 24 Mo) pour le transfert direct.")
            }
            return try {
                val mime = obj.optString("mimeType", "video/mp4").ifBlank { "video/mp4" }
                Triple(f.readBytes(), mime, null)
            } catch (t: Throwable) {
                Triple(null, "video/mp4", "Erreur lecture vidéo : ${t.message}")
            }
        }

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1280) sample *= 2
            val raw = BitmapFactory.decodeFile(
                f.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return Triple(null, "image/jpeg", "Image illisible.")
            val out = ByteArrayOutputStream()
            raw.compress(Bitmap.CompressFormat.JPEG, 76, out)
            raw.recycle()
            Triple(out.toByteArray(), "image/jpeg", null)
        } catch (t: Throwable) {
            Triple(null, "image/jpeg", "Erreur lecture quarantaine : ${t.message}")
        }
    }

    fun loadQuarantineMediaBase64(context: Context, qId: String): Triple<String?, String, String?> {
        val (bytes, mime, err) = loadQuarantineMediaBytes(context, qId)
        return Triple(bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }, mime, err)
    }

    fun loadQuarantinePhotoBase64(context: Context, qId: String): Pair<String?, String?> {
        val (b64, _, err) = loadQuarantineMediaBase64(context, qId)
        return Pair(b64, err)
    }

    fun restoreQuarantinedPhoto(context: Context, qId: String): Pair<Boolean, String?> {
        val dir = getQuarantineDir(context)
        val idx = readQuarantineIndex(context)
        var found: JSONObject? = null
        val remaining = JSONArray()
        for (i in 0 until idx.length()) {
            val obj = idx.optJSONObject(i) ?: continue
            if (obj.optString("id") == qId && found == null) {
                found = obj
            } else {
                remaining.put(obj)
            }
        }
        val entry = found ?: return Pair(false, "Média introuvable.")
        val f = File(dir, entry.optString("file", ""))
        if (!f.exists()) {
            writeQuarantineIndex(context, remaining)
            return Pair(false, "Fichier introuvable.")
        }

        val isVideo = entry.optString("mediaType") == "video" || f.name.endsWith(".mp4", true)
        return try {
            val defaultName = if (isVideo) {
                "Restored_${System.currentTimeMillis()}.mp4"
            } else {
                "Restored_${System.currentTimeMillis()}.jpg"
            }
            val name = entry.optString("name", defaultName)
            val mime = entry.optString("mimeType", if (isVideo) "video/mp4" else "image/jpeg")
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val relDir = if (isVideo) {
                "${Environment.DIRECTORY_MOVIES}/AdminHub"
            } else {
                "${Environment.DIRECTORY_PICTURES}/AdminHub"
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val inserted = resolver.insert(collection, values)
                ?: return Pair(false, "Restauration impossible.")
            resolver.openOutputStream(inserted)?.use { out ->
                f.inputStream().use { inp -> inp.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(inserted, done, null, null)
            }
            f.delete()
            File(dir, "$qId.thumb").delete()
            writeQuarantineIndex(context, remaining)
            Pair(true, null)
        } catch (t: Throwable) {
            Pair(false, "Erreur restauration : ${t.message}")
        }
    }

    fun deleteQuarantinedPhoto(context: Context, qId: String): Pair<Boolean, String?> {
        val dir = getQuarantineDir(context)
        val idx = readQuarantineIndex(context)
        val remaining = JSONArray()
        var removed = false
        for (i in 0 until idx.length()) {
            val obj = idx.optJSONObject(i) ?: continue
            if (obj.optString("id") == qId) {
                File(dir, obj.optString("file", "")).delete()
                File(dir, "$qId.thumb").delete()
                removed = true
            } else {
                remaining.put(obj)
            }
        }
        writeQuarantineIndex(context, remaining)
        return if (removed) Pair(true, null) else Pair(false, "Média introuvable.")
    }

    private fun loadFileThumbnailBase64(file: File, isVideo: Boolean = false): String? {
        val bmp: Bitmap? = try {
            if (isVideo) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(file.absolutePath)
                    mmr.getFrameAtTime(0L)
                } finally {
                    try { mmr.release() } catch (_: Throwable) {}
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                var sample = 1
                while (maxDim / sample > 240) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        } catch (_: Throwable) {
            null
        }
        if (bmp == null) return null
        return compressThumbBitmap(bmp)
    }

    fun loadHighResMediaBytes(context: Context, mediaIdStr: String): Triple<ByteArray?, String, String?> {
        if (!hasGalleryPermission(context)) {
            return Triple(null, "image/jpeg", "Autorisation Galerie manquante.")
        }
        val (isVideo, mediaId) = parseWireMediaId(mediaIdStr)
            ?: return Triple(null, "image/jpeg", "Identifiant média invalide.")
        val uri = uriForMedia(isVideo, mediaId)

        // Verify not hidden / trashed
        var mimeType = if (isVideo) "video/mp4" else "image/jpeg"
        var sizeBytes = 0L
        try {
            val cols = ArrayList<String>().apply {
                add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                add(MediaStore.MediaColumns.MIME_TYPE)
                add(MediaStore.MediaColumns.SIZE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.RELATIVE_PATH)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.MediaColumns.IS_TRASHED)
                @Suppress("DEPRECATION")
                add(MediaStore.MediaColumns.DATA)
            }.toTypedArray()

            context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return Triple(null, mimeType, "Média introuvable.")
                val idxBucket = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val idxMime = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val idxSize = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val idxRel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                val idxTrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else -1
                @Suppress("DEPRECATION")
                val idxData = c.getColumnIndex(MediaStore.MediaColumns.DATA)

                if (idxTrash >= 0 && c.getInt(idxTrash) != 0) {
                    return Triple(null, mimeType, "Média masqué ou supprimé.")
                }
                if (idxMime >= 0) {
                    c.getString(idxMime)?.takeIf { it.isNotBlank() }?.let { mimeType = it }
                }
                if (idxSize >= 0) sizeBytes = c.getLong(idxSize)
                val bucket = if (idxBucket >= 0) c.getString(idxBucket) else null
                val rel = if (idxRel >= 0) c.getString(idxRel) else null
                val data = if (idxData >= 0) c.getString(idxData) else null
                if (isHiddenPath(rel, data, bucket)) {
                    return Triple(null, mimeType, "Dossier masqué exclu.")
                }
            }
        } catch (_: Throwable) {
        }

        if (isVideo) {
            if (sizeBytes > 24L * 1024L * 1024L) {
                return Triple(
                    null,
                    mimeType,
                    "Vidéo de ${sizeBytes / (1024 * 1024)} Mo (> 24 Mo max en lecture directe)."
                )
            }
            return try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return Triple(null, mimeType, "Lecture vidéo impossible.")
                if (bytes.size > 24 * 1024 * 1024) {
                    return Triple(null, mimeType, "Vidéo trop volumineuse (> 24 Mo).")
                }
                Triple(bytes, mimeType, null)
            } catch (t: Throwable) {
                Triple(null, mimeType, "Erreur chargement vidéo : ${t.message}")
            }
        }

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1280) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return Triple(null, "image/jpeg", "Lecture de l’image impossible.")

            val targetMax = 1080
            val scale = targetMax.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1)
            val bmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                raw
            }
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 74, out)
            if (bmp !== raw) bmp.recycle()
            raw.recycle()
            Triple(out.toByteArray(), "image/jpeg", null)
        } catch (t: Throwable) {
            Triple(null, "image/jpeg", "Erreur chargement photo : ${t.message}")
        }
    }

    fun loadHighResMediaBase64(context: Context, mediaIdStr: String): Triple<String?, String, String?> {
        val (bytes, mime, err) = loadHighResMediaBytes(context, mediaIdStr)
        return Triple(bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }, mime, err)
    }

    fun loadHighResPhotoBase64(context: Context, mediaIdStr: String): Pair<String?, String?> {
        val (b64, _, err) = loadHighResMediaBase64(context, mediaIdStr)
        return Pair(b64, err)
    }

    private fun loadMediaThumbnailBase64(context: Context, mediaId: Long, isVideo: Boolean): String? {
        val uri = uriForMedia(isVideo, mediaId)
        val bmp: Bitmap? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(168, 168), null)
            } else if (isVideo) {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver,
                    mediaId,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null
                ) ?: run {
                    val info = lookupMediaFileInfo(context, true, mediaId)
                    if (!info.path.isNullOrBlank()) {
                        @Suppress("DEPRECATION")
                        ThumbnailUtils.createVideoThumbnail(
                            info.path,
                            MediaStore.Images.Thumbnails.MINI_KIND
                        )
                    } else null
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Thumbnails.getThumbnail(
                    context.contentResolver,
                    mediaId,
                    MediaStore.Images.Thumbnails.MINI_KIND,
                    null
                )
            }
        } catch (_: Throwable) {
            if (!isVideo) {
                try {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                } catch (_: Throwable) {
                    null
                }
            } else null
        }
        if (bmp == null) return null
        return compressThumbBitmap(bmp)
    }

    private fun compressThumbBitmap(bmp: Bitmap): String? {
        return try {
            val maxDim = 156
            val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                bmp
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 54, out)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            try { bmp.recycle() } catch (_: Throwable) {}
            null
        }
    }
}
