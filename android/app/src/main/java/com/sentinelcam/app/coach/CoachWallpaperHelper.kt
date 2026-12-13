package com.sentinelcam.app.coach

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import java.io.File

/**
 * Local Device Wallpaper Manager Helper (v41):
 * - Applies a crisp center-cropped wallpaper to Android Home Screen, Lock Screen, or Both
 *   using photos from the user's defined Media Bank folder OR a custom picked image.
 * - Supports automatic daily rotation or strict-mood / contract discipline wallpaper swap!
 * - 100% local & OOM-safe.
 */
object CoachWallpaperHelper {

    fun applyRandomFromFolder(
        context: Context,
        store: CoachStore = CoachStore(context),
        target: String = store.wallpaperTarget
    ): Pair<Boolean, String> {
        val file = CoachPhotoBankHelper.pickRandomPhotoFile(store)
            ?: return Pair(false, "Aucune photo trouvée dans le dossier configuré.")
        val ok = applyBitmapFromFile(context, file, target)
        return if (ok) {
            store.lastWallpaperChangeDay = store.todayDateKey()
            store.recordPhotoBankPath(file.absolutePath)
            Pair(true, "Fond d’écran mis à jour (${file.name}).")
        } else {
            Pair(false, "Impossible d’appliquer le fond d’écran sur cet appareil.")
        }
    }

    fun applyFromFilePath(
        context: Context,
        filePath: String,
        target: String = "both"
    ): Pair<Boolean, String> {
        val f = File(filePath)
        if (!f.exists() || !f.isFile) {
            return Pair(false, "Fichier introuvable pour le fond d’écran.")
        }
        val ok = applyBitmapFromFile(context, f, target)
        return if (ok) {
            Pair(true, "Fond d’écran appliqué (${f.name}) ✓")
        } else {
            Pair(false, "Impossible d’appliquer ce fond d’écran.")
        }
    }

    fun applyFromDataUrl(
        context: Context,
        dataUrl: String,
        target: String = "both"
    ): Pair<Boolean, String> {
        return try {
            val cleanB64 = dataUrl.substringAfter("base64,", dataUrl).trim()
            val bytes = Base64.decode(cleanB64, Base64.DEFAULT)
            val bmp = decodeCenterCroppedForScreen(context, bytes = bytes, file = null)
                ?: return Pair(false, "Image illisible.")
            val ok = setWallpaperBitmap(context, bmp, target)
            bmp.recycle()
            if (ok) Pair(true, "Fond d’écran appliqué ✓") else Pair(false, "Échec de l’application du fond d’écran.")
        } catch (t: Throwable) {
            Pair(false, t.message ?: "Erreur fond d’écran.")
        }
    }

    private fun applyBitmapFromFile(context: Context, file: File, target: String): Boolean {
        val bmp = decodeCenterCroppedForScreen(context, bytes = null, file = file) ?: return false
        return try {
            setWallpaperBitmap(context, bmp, target)
        } finally {
            try { if (!bmp.isRecycled) bmp.recycle() } catch (_: Throwable) {}
        }
    }

    private fun setWallpaperBitmap(context: Context, bmp: Bitmap, target: String): Boolean {
        return try {
            val wm = WallpaperManager.getInstance(context.applicationContext)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val flags = when (target) {
                    "home" -> WallpaperManager.FLAG_SYSTEM
                    "lock" -> WallpaperManager.FLAG_LOCK
                    else -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                }
                wm.setBitmap(bmp, null, true, flags)
            } else {
                wm.setBitmap(bmp)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun decodeCenterCroppedForScreen(context: Context, bytes: ByteArray?, file: File?): Bitmap? {
        return try {
            val dm = context.resources.displayMetrics
            val targetW = dm.widthPixels.coerceIn(720, 1440)
            val targetH = dm.heightPixels.coerceIn(1280, 2880)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            else if (file != null) BitmapFactory.decodeFile(file.absolutePath, bounds)

            var sample = 1
            while ((bounds.outWidth / sample) > targetW * 2 && (bounds.outHeight / sample) > targetH * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = if (bytes != null) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } else if (file != null) {
                BitmapFactory.decodeFile(file.absolutePath, opts)
            } else null ?: return null

            val srcW = raw.width.coerceAtLeast(1)
            val srcH = raw.height.coerceAtLeast(1)
            val scale = maxOf(targetW.toFloat() / srcW, targetH.toFloat() / srcH)
            val scaledW = (srcW * scale).toInt().coerceAtLeast(targetW)
            val scaledH = (srcH * scale).toInt().coerceAtLeast(targetH)
            val scaled = Bitmap.createScaledBitmap(raw, scaledW, scaledH, true)
            if (scaled !== raw) raw.recycle()

            val x = ((scaledW - targetW) / 2).coerceAtLeast(0)
            val y = ((scaledH - targetH) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(scaled, x, y, targetW.coerceAtMost(scaledW - x), targetH.coerceAtMost(scaledH - y))
            if (cropped !== scaled) scaled.recycle()
            cropped
        } catch (_: Throwable) {
            null
        }
    }
}
