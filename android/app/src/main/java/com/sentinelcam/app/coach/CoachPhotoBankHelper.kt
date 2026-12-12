package com.sentinelcam.app.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import java.io.ByteArrayOutputStream
import java.io.File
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
    val folders: List<FolderBrowserEntry>
)

/**
 * Recursive Local Photo Bank Scanner & Non-Repeating Picker (v37):
 * - Scans a user-defined folder on internal/shared storage recursively.
 * - Explicitly reads nested subfolders AND hidden directories/files (names starting with `.`
 *   and directories containing `.nomedia` files!).
 * - Zero cloud uploads: all decoding & resizing happens 100% locally on-device.
 */
object CoachPhotoBankHelper {

    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp")
    private const val MAX_DEPTH = 10
    private const val MAX_SCAN_FILES = 3000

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
        return scanImagesRecursive(folderPath, maxFiles = 2000).size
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
            // Quick shallow count on root so browsing root stays instantaneous
            scanImagesRecursive(safeDir.absolutePath, maxFiles = 200).size
        } else {
            scanImagesRecursive(safeDir.absolutePath, maxFiles = 1500).size
        }

        return FolderBrowseResult(
            currentPath = safeDir.absolutePath,
            parentPath = parent,
            rootPath = rootPath,
            photoCountRecursive = photoCount,
            folders = entries
        )
    }

    /** Picks a random photo from the configured Photo Bank without repeating recently displayed ones. */
    fun pickRandomPhotoBytes(context: Context, store: CoachStore = CoachStore(context)): Pair<ByteArray, String>? {
        val path = store.photoBankFolderPath
        if (path.isBlank()) return null
        val files = scanImagesRecursive(path)
        if (files.isEmpty()) return null

        val recent = store.getRecentPhotoBankPaths().toSet()
        val fresh = files.filterNot { it.absolutePath in recent }
        val pool = if (fresh.isNotEmpty()) fresh else files
        val chosen = pool.random()

        val bytes = decodeBoundedJpeg(chosen, maxDimension = 1280) ?: return null
        store.recordPhotoBankPath(chosen.absolutePath)
        return Pair(bytes, chosen.name)
    }

    private fun decodeBoundedJpeg(file: File, maxDimension: Int): ByteArray? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > maxDimension) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 86, bos)
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSupportedImage(fileName: String): Boolean {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.length - 1) return false
        val ext = fileName.substring(dot + 1).lowercase(Locale.US)
        return ext in IMAGE_EXTS
    }
}
