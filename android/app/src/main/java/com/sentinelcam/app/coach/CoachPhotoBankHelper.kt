package com.sentinelcam.app.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.Normalizer
import java.util.Locale

data class FolderBrowserEntry(
    val name: String,
    val path: String,
    val isHidden: Boolean,
    val hasChildren: Boolean
)

data class FolderBrowseResult(
    val currentPath: String,
    val parentPath: String?,
    val rootPath: String,
    val photoCountRecursive: Int,
    val videoCountRecursive: Int = 0,
    val folders: List<FolderBrowserEntry>
)

data class PickedMediaBankItem(
    val isVideo: Boolean,
    val file: File,
    val imageBytes: ByteArray? = null
)

data class GalleryMediaItem(
    val path: String,
    val name: String,
    val folderName: String,
    val isVideo: Boolean,
    val durationSec: Int,
    val thumbDataUrl: String,
    val lastModified: Long
)

data class GalleryPageResult(
    val items: List<GalleryMediaItem>,
    val totalPhotos: Int,
    val totalVideos: Int,
    val hasMore: Boolean
)

/**
 * Recursive Local Photo & Video Bank Scanner & Non-Repeating Picker (v41):
 * - Scans a user-defined folder on internal/shared storage recursively for BOTH photos & videos.
 * - Explicitly reads nested subfolders AND hidden directories/files (names starting with `.`
 *   and directories containing `.nomedia` files!).
 * - Zero cloud uploads: all decoding & playback happens 100% locally on-device.
 */
object CoachPhotoBankHelper {

    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp")
    private const val MAX_DEPTH = 10
    private const val MAX_SCAN_FILES = 3000

    @Volatile private var cachedCountPath: String = ""
    @Volatile private var cachedPhotoCount: Int = 0
    @Volatile private var cachedVideoCount: Int = 0
    @Volatile private var cachedCountAtMs: Long = 0L

    fun invalidateCache() {
        cachedCountAtMs = 0L
    }

    fun getDefaultStorageRoot(): String {
        return try {
            Environment.getExternalStorageDirectory().absolutePath
        } catch (_: Throwable) {
            "/storage/emulated/0"
        }
    }

    fun resolveFolder(rawPath: String): File {
        val root = getDefaultStorageRoot()
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return File(root)
        return if (trimmed.startsWith("/")) {
            File(trimmed)
        } else {
            File(root, trimmed)
        }
    }

    /** Recursively collects all image files including inside hidden `.folders` and `.nomedia` subdirectories. */
    fun scanImagesRecursive(folderPath: String, maxFiles: Int = MAX_SCAN_FILES): List<File> {
        val trimmed = folderPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        val rootDir = resolveFolder(trimmed)
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()

        val out = ArrayList<File>()
        val visited = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH || out.size >= maxFiles) return
            val canonical = try { dir.canonicalPath } catch (_: Throwable) { dir.absolutePath }
            if (!visited.add(canonical)) return

            val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in children) {
                if (out.size >= maxFiles) break
                try {
                    if (f.isDirectory) {
                        // Skip Android system junk folders only if scanning storage root directly
                        val name = f.name
                        if (depth == 0 && rootDir.absolutePath == getDefaultStorageRoot() &&
                            (name == "Android" || name == ".thumbnails")
                        ) {
                            continue
                        }
                        walk(f, depth + 1)
                    } else if (f.isFile && f.length() >= 2_048L && isSupportedImage(f.name)) {
                        out.add(f)
                    }
                } catch (_: Throwable) {
                }
            }
        }

        walk(rootDir, 0)
        return out
    }

    fun countImagesRecursive(folderPath: String): Int {
        val now = System.currentTimeMillis()
        if (folderPath == cachedCountPath && (now - cachedCountAtMs) < 30_000L) {
            return cachedPhotoCount
        }
        val imgs = scanImagesRecursive(folderPath, maxFiles = 2000).size
        val vids = scanVideosRecursive(folderPath, maxFiles = 1000).size
        cachedCountPath = folderPath
        cachedPhotoCount = imgs
        cachedVideoCount = vids
        cachedCountAtMs = now
        return imgs
    }

    /** Recursively collects all video files including inside hidden `.folders` and `.nomedia` subdirectories. */
    fun scanVideosRecursive(folderPath: String, maxFiles: Int = 1000): List<File> {
        val trimmed = folderPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        val rootDir = resolveFolder(trimmed)
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()

        val out = ArrayList<File>()
        val visited = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH || out.size >= maxFiles) return
            val canonical = try { dir.canonicalPath } catch (_: Throwable) { dir.absolutePath }
            if (!visited.add(canonical)) return

            val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in children) {
                if (out.size >= maxFiles) break
                try {
                    if (f.isDirectory) {
                        val name = f.name
                        if (depth == 0 && rootDir.absolutePath == getDefaultStorageRoot() &&
                            (name == "Android" || name == ".thumbnails")
                        ) {
                            continue
                        }
                        walk(f, depth + 1)
                    } else if (f.isFile && f.length() >= 16_384L && isSupportedVideo(f.name)) {
                        out.add(f)
                    }
                } catch (_: Throwable) {
                }
            }
        }

        walk(rootDir, 0)
        return out
    }

    fun countVideosRecursive(folderPath: String): Int {
        val now = System.currentTimeMillis()
        if (folderPath == cachedCountPath && (now - cachedCountAtMs) < 30_000L) {
            return cachedVideoCount
        }
        countImagesRecursive(folderPath)
        return cachedVideoCount
    }

    /** Lists immediate subfolders (INCLUDING hidden `.folders`!) for the in-app folder picker UI. */
    fun browseFolders(rawPath: String?): FolderBrowseResult {
        val rootPath = getDefaultStorageRoot()
        val target = if (rawPath.isNullOrBlank()) File(rootPath) else resolveFolder(rawPath)
        val safeDir = if (target.exists() && target.isDirectory) target else File(rootPath)

        val entries = ArrayList<FolderBrowserEntry>()
        val children = try { safeDir.listFiles() } catch (_: Throwable) { null }
        if (children != null) {
            for (c in children) {
                try {
                    if (!c.isDirectory) continue
                    val name = c.name
                    if (safeDir.absolutePath == rootPath && name == "Android") continue
                    val subChildren = try { c.listFiles() } catch (_: Throwable) { null }
                    val hasSub = subChildren?.any { it.isDirectory } == true
                    entries.add(
                        FolderBrowserEntry(
                            name = name,
                            path = c.absolutePath,
                            isHidden = name.startsWith("."),
                            hasChildren = hasSub
                        )
                    )
                } catch (_: Throwable) {
                }
            }
        }

        entries.sortWith(compareBy<FolderBrowserEntry> { !it.isHidden }.thenBy { it.name.lowercase(Locale.FRENCH) })

        val parent = safeDir.parentFile?.takeIf {
            it.absolutePath.startsWith(rootPath) && safeDir.absolutePath != rootPath
        }?.absolutePath

        val photoCount = if (safeDir.absolutePath == rootPath) {
            scanImagesRecursive(safeDir.absolutePath, maxFiles = 200).size
        } else {
            scanImagesRecursive(safeDir.absolutePath, maxFiles = 1500).size
        }
        val videoCount = if (safeDir.absolutePath == rootPath) {
            scanVideosRecursive(safeDir.absolutePath, maxFiles = 100).size
        } else {
            scanVideosRecursive(safeDir.absolutePath, maxFiles = 600).size
        }

        return FolderBrowseResult(
            currentPath = safeDir.absolutePath,
            parentPath = parent,
            rootPath = rootPath,
            photoCountRecursive = photoCount,
            videoCountRecursive = videoCount,
            folders = entries
        )
    }

    /** Picks a random photo from the configured Media Bank without repeating recently displayed ones. */
    fun pickRandomPhotoBytes(context: Context, store: CoachStore = CoachStore(context)): Pair<ByteArray, String>? {
        val file = pickRandomPhotoFile(store) ?: return null
        val bytes = decodeBoundedJpeg(file, maxDimension = 1280) ?: return null
        store.recordPhotoBankPath(file.absolutePath)
        return Pair(bytes, file.name)
    }

    fun pickRandomPhotoFile(store: CoachStore): File? {
        val path = store.photoBankFolderPath
        if (path.isBlank()) return null
        val files = scanImagesRecursive(path)
        if (files.isEmpty()) return null
        val recent = store.getRecentPhotoBankPaths().toSet()
        val fresh = files.filterNot { it.absolutePath in recent }
        val pool = if (fresh.isNotEmpty()) fresh else files
        return pool.random()
    }

    fun pickRandomVideoFile(store: CoachStore): File? {
        val path = store.photoBankFolderPath
        if (path.isBlank()) return null
        val files = scanVideosRecursive(path)
        if (files.isEmpty()) return null
        val recent = store.getRecentPhotoBankPaths().toSet()
        val fresh = files.filterNot { it.absolutePath in recent }
        val pool = if (fresh.isNotEmpty()) fresh else files
        val chosen = pool.random()
        store.recordPhotoBankPath(chosen.absolutePath)
        return chosen
    }

    /** Picks either a photo or a video (weighted ~45% video when videos exist & enabled) for rich variety! */
    fun pickRandomMedia(
        context: Context,
        store: CoachStore = CoachStore(context),
        preferVideo: Boolean? = null
    ): PickedMediaBankItem? {
        val allowVideo = store.photoBankVideosEnabled
        val wantVideo = when {
            preferVideo == true -> true
            preferVideo == false -> false
            !allowVideo -> false
            else -> kotlin.random.Random.nextInt(100) < 45
        }
        if (wantVideo) {
            val vid = pickRandomVideoFile(store)
            if (vid != null) return PickedMediaBankItem(isVideo = true, file = vid, imageBytes = null)
        }
        val photoFile = pickRandomPhotoFile(store)
        if (photoFile != null) {
            val bytes = decodeBoundedJpeg(photoFile, maxDimension = 1280)
            if (bytes != null) {
                store.recordPhotoBankPath(photoFile.absolutePath)
                return PickedMediaBankItem(isVideo = false, file = photoFile, imageBytes = bytes)
            }
        }
        if (allowVideo && !wantVideo) {
            val vid = pickRandomVideoFile(store)
            if (vid != null) return PickedMediaBankItem(isVideo = true, file = vid, imageBytes = null)
        }
        return null
    }

    /** Generates a compact JPEG data URL thumbnail for both photos & videos (100 % local). */
    fun generateThumbnailDataUrl(file: File, isVideo: Boolean, maxDim: Int = 640): String? {
        if (!file.exists() || !file.isFile) return null
        if (!isVideo) {
            val bytes = decodeBoundedJpeg(file, maxDimension = maxDim) ?: return null
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val raw = mmr.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: mmr.getFrameAtTime(0L)
                ?: return null
            val scale = maxDim.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1).toFloat()
            val bmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== raw) raw.recycle() }
            } else raw
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, bos)
            bmp.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
    }

    fun getVideoDurationSec(file: File): Int {
        if (!file.exists() || !file.isFile) return 0
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (ms / 1000L).toInt().coerceAtLeast(0)
        } catch (_: Throwable) {
            0
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
    }

    fun listSubfolderNames(folderPath: String, maxCount: Int = 12): List<String> {
        val trimmed = folderPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        val rootDir = resolveFolder(trimmed)
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val rootCanonical = try { rootDir.canonicalPath } catch (_: Throwable) { rootDir.absolutePath }
        val names = LinkedHashSet<String>()
        val files = scanImagesRecursive(trimmed, maxFiles = 300) + scanVideosRecursive(trimmed, maxFiles = 150)
        for (f in files) {
            val parent = f.parentFile ?: continue
            val pCanonical = try { parent.canonicalPath } catch (_: Throwable) { parent.absolutePath }
            if (pCanonical != rootCanonical) {
                names.add(parent.name)
                if (names.size >= maxCount) break
            }
        }
        return names.toList()
    }

    /** Returns (subfolderName, absolutePath) pairs for custom slideshow source selection. */
    fun listSubfolderEntries(folderPath: String, maxCount: Int = 30): List<Pair<String, String>> {
        val trimmed = folderPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        val rootDir = resolveFolder(trimmed)
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val rootCanonical = try { rootDir.canonicalPath } catch (_: Throwable) { rootDir.absolutePath }
        val seen = LinkedHashMap<String, String>()
        val files = scanImagesRecursive(trimmed, maxFiles = 500) + scanVideosRecursive(trimmed, maxFiles = 200)
        for (f in files) {
            val parent = f.parentFile ?: continue
            val pCanonical = try { parent.canonicalPath } catch (_: Throwable) { parent.absolutePath }
            if (pCanonical != rootCanonical && !seen.containsKey(pCanonical)) {
                seen[pCanonical] = parent.name
                if (seen.size >= maxCount) break
            }
        }
        return seen.entries.map { Pair(it.value, it.key) }.sortedBy { it.first.lowercase(Locale.FRENCH) }
    }

    /** Picks a photo or video optionally matching a keyword hint (filename or subfolder name), avoiding repeats. */
    fun pickMediaByHint(
        store: CoachStore,
        preferVideo: Boolean?,
        keywordHint: String? = null
    ): PickedMediaBankItem? {
        val folderPath = store.photoBankFolderPath.trim()
        if (folderPath.isEmpty()) return null
        val wantVideo = preferVideo == true
        val normHint = keywordHint?.trim()?.takeIf { it.length >= 3 }?.let { normalizeText(it) }
        val recent = store.getRecentPhotoBankPaths().toSet()

        if (wantVideo) {
            val allVids = scanVideosRecursive(folderPath)
            if (allVids.isEmpty()) return null
            val hinted = if (normHint != null) {
                allVids.filter { normalizeText("${it.parentFile?.name.orEmpty()} ${it.name}").contains(normHint) }
            } else emptyList()
            val candidatePool = if (hinted.isNotEmpty()) hinted else allVids
            val fresh = candidatePool.filterNot { it.absolutePath in recent }
            val chosen = (if (fresh.isNotEmpty()) fresh else candidatePool).random()
            store.recordPhotoBankPath(chosen.absolutePath)
            return PickedMediaBankItem(isVideo = true, file = chosen, imageBytes = null)
        }

        val allImgs = scanImagesRecursive(folderPath)
        if (allImgs.isNotEmpty()) {
            val hinted = if (normHint != null) {
                allImgs.filter { normalizeText("${it.parentFile?.name.orEmpty()} ${it.name}").contains(normHint) }
            } else emptyList()
            val candidatePool = if (hinted.isNotEmpty()) hinted else allImgs
            val fresh = candidatePool.filterNot { it.absolutePath in recent }
            val chosen = (if (fresh.isNotEmpty()) fresh else candidatePool).random()
            val bytes = decodeBoundedJpeg(chosen, maxDimension = 1280)
            if (bytes != null) {
                store.recordPhotoBankPath(chosen.absolutePath)
                return PickedMediaBankItem(isVideo = false, file = chosen, imageBytes = bytes)
            }
        }
        return if (preferVideo == null) pickMediaByHint(store, preferVideo = true, keywordHint = keywordHint) else null
    }

    /** Paginated local visual gallery sorted newest-first for the Galerie tab. */
    fun listMediaGallery(
        folderPath: String,
        offset: Int = 0,
        limit: Int = 24,
        filter: String = "all"
    ): GalleryPageResult {
        val trimmed = folderPath.trim()
        if (trimmed.isEmpty()) return GalleryPageResult(emptyList(), 0, 0, false)
        val photos = scanImagesRecursive(trimmed)
        val videos = scanVideosRecursive(trimmed)
        val combined = ArrayList<Pair<File, Boolean>>(photos.size + videos.size)
        if (filter == "all" || filter == "photo") {
            for (p in photos) combined.add(Pair(p, false))
        }
        if (filter == "all" || filter == "video") {
            for (v in videos) combined.add(Pair(v, true))
        }
        combined.sortByDescending { it.first.lastModified() }

        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 60)
        val endIdx = minOf(safeOffset + safeLimit, combined.size)
        val slice = if (safeOffset < combined.size) combined.subList(safeOffset, endIdx) else emptyList()

        val items = ArrayList<GalleryMediaItem>(slice.size)
        for ((f, isVid) in slice) {
            val thumb = generateThumbnailDataUrl(f, isVid, maxDim = 260) ?: ""
            if (thumb.isEmpty()) continue
            val dur = if (isVid) getVideoDurationSec(f) else 0
            items.add(
                GalleryMediaItem(
                    path = f.absolutePath,
                    name = f.name,
                    folderName = f.parentFile?.name.orEmpty(),
                    isVideo = isVid,
                    durationSec = dur,
                    thumbDataUrl = thumb,
                    lastModified = f.lastModified()
                )
            )
        }
        return GalleryPageResult(
            items = items,
            totalPhotos = photos.size,
            totalVideos = videos.size,
            hasMore = endIdx < combined.size
        )
    }

    private fun normalizeText(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.FRENCH), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    fun isSupportedVideo(fileName: String): Boolean {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.length - 1) return false
        val ext = fileName.substring(dot + 1).lowercase(Locale.US)
        return ext in VIDEO_EXTS
    }

    private fun decodeBoundedJpeg(file: File, maxDimension: Int): ByteArray? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > maxDimension) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val bmp = applyFileExifOrientation(rawBmp, file.absolutePath)
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 86, bos)
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyFileExifOrientation(src: Bitmap, path: String): Bitmap {
        return try {
            val exif = android.media.ExifInterface(path)
            val ori = exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
            val m = android.graphics.Matrix()
            when (ori) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                else -> return src
            }
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (rotated !== src) {
                try { src.recycle() } catch (_: Throwable) {}
            }
            rotated
        } catch (_: Throwable) {
            src
        }
    }

    private fun isSupportedImage(fileName: String): Boolean {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.length - 1) return false
        val ext = fileName.substring(dot + 1).lowercase(Locale.US)
        return ext in IMAGE_EXTS
    }
}
