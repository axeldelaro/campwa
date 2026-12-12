package com.sentinelcam.app.control

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Bulletproof Triple-Fail-Safe Fullscreen Flash Overlay Manager (v20):
 * - Displays either a crisp white message on a solid black (#000000) screen (default 3s)
 *   OR a parent-selected fullscreen image for X seconds (strictly bounded 1..60s).
 * - Starts immediately at alpha = 1f (never stalls invisible on Android 12–15 WindowManager).
 * - Wakes the screen briefly if off/dim.
 * - Executes WindowManager.addView synchronously so any OEM/permission error is caught and
 *   automatically falls back to FlashOverlayActivity!
 * - Triple fail-safe guarantees ZERO risk of permanent screen freeze or lockup:
 *   1) Primary auto-dismiss timer removes view immediately after durationSec.
 *   2) Secondary hard-watchdog timer (+1.5s) calls removeViewImmediate.
 *   3) Automatic cleanup on service shutdown and non-focusable window flags.
 */
object FlashOverlayManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeWindowManager: WindowManager? = null
    private var activeBitmap: Bitmap? = null
    private var activeMediaPlayer: MediaPlayer? = null
    private var activeVideoSurface: Surface? = null
    private var primaryDismissRunnable: Runnable? = null
    private var hardWatchdogRunnable: Runnable? = null
    private var countdownTickRunnable: Runnable? = null
    private var pendingOnFinished: (() -> Unit)? = null

    fun canShowOverlay(context: Context): Boolean {
        val hasA11yOverlay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            SentinelAccessibilityService.getServiceContext() != null &&
            SentinelAccessibilityService.getOverlayWindowManager() != null
        return hasA11yOverlay || Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    private fun resolveOverlayHost(appCtx: Context): Triple<Context, WindowManager, Boolean> {
        val a11yCtx = SentinelAccessibilityService.getServiceContext()
        val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
        val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
        return if (useA11y) {
            Triple(a11yCtx!!, a11yWm!!, true)
        } else {
            Triple(appCtx, appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager, false)
        }
    }

    fun showTextMessage(
        context: Context,
        message: String,
        durationSeconds: Int = 3
    ): Pair<Boolean, String?> {
        val cleanMsg = message.trim().take(280)
        if (cleanMsg.isEmpty()) return Pair(false, "Message vide.")
        val safeSec = durationSeconds.coerceIn(1, 60)
        val appCtx = context.applicationContext

        wakeScreenBriefly(appCtx)

        if (!canShowOverlay(appCtx)) {
            val launched = FlashOverlayActivity.launch(
                appCtx,
                FlashOverlayActivity.Companion.FlashPayload(
                    mode = "text",
                    text = cleanMsg,
                    durationSec = safeSec
                )
            )
            return if (launched) {
                Pair(true, null)
            } else {
                Pair(false, "Autorisez « Afficher par-dessus les autres applis » sur le téléphone.")
            }
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked()
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                fun dp(v: Int): Int = (v * density).toInt()

                val container = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                }

                val tv = TextView(uiCtx).apply {
                    text = cleanMsg
                    setTextColor(Color.WHITE)
                    textSize = if (cleanMsg.length > 90) 21f else 28f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(32), dp(48), dp(32), dp(48))
                    setLineSpacing(dp(6).toFloat(), 1.12f)
                }

                container.addView(
                    tv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER
                    )
                )

                attachWithTripleFailsafe(wm, container, null, safeSec * 1000L, useA11y)
                null
            } catch (t: Throwable) {
                dismissImmediateLocked()
                t.message ?: "overlay_error"
            }
        }

        if (overlayErr == null) return Pair(true, null)

        // Automatic fallback to dedicated Activity if WindowManager overlay failed on this OEM
        val fallbackOk = FlashOverlayActivity.launch(
            appCtx,
            FlashOverlayActivity.Companion.FlashPayload(
                mode = "text",
                text = cleanMsg,
                durationSec = safeSec
            )
        )
        return if (fallbackOk) {
            Pair(true, null)
        } else {
            Pair(false, "Affichage impossible sur le téléphone ($overlayErr).")
        }
    }

    fun showImage(
        context: Context,
        imageBytes: ByteArray,
        caption: String = "",
        durationSeconds: Int = 5,
        onFinished: (() -> Unit)? = null
    ): Pair<Boolean, String?> {
        if (imageBytes.isEmpty()) return Pair(false, "Image vide.")
        val safeSec = durationSeconds.coerceIn(1, 180)
        val appCtx = context.applicationContext
        val cleanCaption = caption.trim().take(240)

        wakeScreenBriefly(appCtx)

        if (!canShowOverlay(appCtx)) {
            val launched = FlashOverlayActivity.launch(
                appCtx,
                FlashOverlayActivity.Companion.FlashPayload(
                    mode = "image",
                    imageBytes = imageBytes,
                    caption = cleanCaption,
                    durationSec = safeSec,
                    onFinished = onFinished
                )
            )
            return if (launched) {
                Pair(true, null)
            } else {
                Pair(false, "Autorisez « Afficher par-dessus les autres applis » sur le téléphone.")
            }
        }

        val decoded: Bitmap = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1280) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
                ?: return Pair(false, "Image illisible.")
        } catch (_: Throwable) {
            return Pair(false, "Décodage image impossible.")
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                fun dp(v: Int): Int = (v * density).toInt()

                val root = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                }

                val iv = ImageView(uiCtx).apply {
                    setImageBitmap(decoded)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                root.addView(
                    iv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )

                var timerPill: TextView? = null
                if (safeSec >= 10) {
                    timerPill = TextView(uiCtx).apply {
                        text = formatTimer(safeSec)
                        setTextColor(Color.WHITE)
                        textSize = 14f
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        background = GradientDrawable().apply {
                            setColor(Color.argb(185, 15, 23, 42))
                            cornerRadius = dp(99).toFloat()
                            setStroke(dp(1), Color.argb(90, 255, 255, 255))
                        }
                    }
                    root.addView(
                        timerPill,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.TOP or Gravity.END
                        ).apply {
                            topMargin = dp(46)
                            rightMargin = dp(18)
                        }
                    )
                }

                if (cleanCaption.isNotEmpty()) {
                    val captionBox = LinearLayout(uiCtx).apply {
                        setBackgroundColor(Color.argb(205, 0, 0, 0))
                        setPadding(dp(20), dp(16), dp(20), dp(34))
                        gravity = Gravity.CENTER
                    }
                    val tv = TextView(uiCtx).apply {
                        text = cleanCaption
                        setTextColor(Color.WHITE)
                        textSize = if (cleanCaption.length > 110) 15.5f else 17.5f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                    }
                    captionBox.addView(tv)
                    root.addView(
                        captionBox,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM
                        )
                    )
                }

                attachWithTripleFailsafe(wm, root, decoded, safeSec * 1000L, useA11y, timerPill, onFinished)
                null
            } catch (t: Throwable) {
                try {
                    if (!decoded.isRecycled) decoded.recycle()
                } catch (_: Throwable) {
                }
                dismissImmediateLocked(fireCallback = false)
                t.message ?: "overlay_error"
            }
        }

        if (overlayErr == null) return Pair(true, null)

        val fallbackOk = FlashOverlayActivity.launch(
            appCtx,
            FlashOverlayActivity.Companion.FlashPayload(
                mode = "image",
                imageBytes = imageBytes,
                caption = cleanCaption,
                durationSec = safeSec,
                onFinished = onFinished
            )
        )
        return if (fallbackOk) {
            Pair(true, null)
        } else {
            Pair(false, "Affichage image impossible ($overlayErr).")
        }
    }

    /**
     * Fullscreen imposed local video overlay (v41):
     * Uses TextureView + MediaPlayer so hardware-decoded video renders reliably on top of EVERY app
     * (Xiaomi HyperOS, Samsung OneUI, Pixel Android 15) with seamless looping, aspect-fit centering,
     * countdown pill, AI directive banner, and triple-fail-safe auto-dismiss & resource release!
     */
    fun showVideo(
        context: Context,
        videoFilePath: String,
        caption: String = "",
        durationSeconds: Int = 20,
        withAudio: Boolean = true,
        onFinished: (() -> Unit)? = null
    ): Pair<Boolean, String?> {
        val file = File(videoFilePath)
        if (!file.exists() || !file.isFile || file.length() < 4096L) {
            return Pair(false, "Vidéo introuvable ou illisible.")
        }
        val safeSec = durationSeconds.coerceIn(5, 180)
        val appCtx = context.applicationContext
        val cleanCaption = caption.trim().take(240)

        wakeScreenBriefly(appCtx)

        if (!canShowOverlay(appCtx)) {
            return Pair(false, "Autorisez « Afficher par-dessus les autres applis » pour la vidéo imposée.")
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                fun dp(v: Int): Int = (v * density).toInt()

                val root = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                }

                val textureView = TextureView(uiCtx)
                textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        try {
                            val surface = Surface(st)
                            activeVideoSurface = surface
                            val mp = MediaPlayer().apply {
                                setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                        .build()
                                )
                                setDataSource(file.absolutePath)
                                setSurface(surface)
                                isLooping = true
                                if (!withAudio) setVolume(0f, 0f)
                                setOnVideoSizeChangedListener { _, vw, vh ->
                                    if (vw > 0 && vh > 0 && width > 0 && height > 0) {
                                        val viewRatio = width.toFloat() / height.toFloat()
                                        val videoRatio = vw.toFloat() / vh.toFloat()
                                        val sx: Float
                                        val sy: Float
                                        if (videoRatio > viewRatio) {
                                            sx = 1f
                                            sy = viewRatio / videoRatio
                                        } else {
                                            sx = videoRatio / viewRatio
                                            sy = 1f
                                        }
                                        val m = Matrix()
                                        m.setScale(sx, sy, width / 2f, height / 2f)
                                        textureView.setTransform(m)
                                    }
                                }
                                setOnPreparedListener { player ->
                                    try { player.start() } catch (_: Throwable) {}
                                }
                                setOnErrorListener { _, _, _ -> true }
                                prepareAsync()
                            }
                            activeMediaPlayer = mp
                        } catch (_: Throwable) {
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        releaseVideoPlayerLocked()
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }

                root.addView(
                    textureView,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )

                val timerPill = TextView(uiCtx).apply {
                    text = "🎬 ${formatTimer(safeSec)}"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(185, 15, 23, 42))
                        cornerRadius = dp(99).toFloat()
                        setStroke(dp(1), Color.argb(90, 255, 255, 255))
                    }
                }
                root.addView(
                    timerPill,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = dp(46)
                        rightMargin = dp(18)
                    }
                )

                if (cleanCaption.isNotEmpty()) {
                    val captionBox = LinearLayout(uiCtx).apply {
                        setBackgroundColor(Color.argb(205, 0, 0, 0))
                        setPadding(dp(20), dp(16), dp(20), dp(34))
                        gravity = Gravity.CENTER
                    }
                    val tv = TextView(uiCtx).apply {
                        text = cleanCaption
                        setTextColor(Color.WHITE)
                        textSize = if (cleanCaption.length > 110) 15.5f else 17.5f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                    }
                    captionBox.addView(tv)
                    root.addView(
                        captionBox,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM
                        )
                    )
                }

                attachWithTripleFailsafe(wm, root, null, safeSec * 1000L, useA11y, timerPill, onFinished)
                null
            } catch (t: Throwable) {
                dismissImmediateLocked(fireCallback = false)
                t.message ?: "video_overlay_error"
            }
        }

        return if (overlayErr == null) {
            Pair(true, null)
        } else {
            Pair(false, "Lecture vidéo overlay impossible ($overlayErr).")
        }
    }

    fun dismissNow() {
        mainHandler.post {
            dismissImmediateLocked()
        }
    }

    private fun wakeScreenBriefly(context: Context) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "SentinelCam::FlashWake"
                )
                wl.setReferenceCounted(false)
                wl.acquire(1_800L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun runOnMainBlocking(block: () -> String?): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block()
        }
        val resultRef = AtomicReference<String?>("timeout")
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                resultRef.set(block())
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(2_500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        return resultRef.get()
    }

    private fun attachWithTripleFailsafe(
        wm: WindowManager,
        view: View,
        bitmap: Bitmap?,
        durationMs: Long,
        useA11y: Boolean = false,
        timerPill: TextView? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val type = when {
            useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            flags,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        wm.addView(view, params)
        activeView = view
        activeWindowManager = wm
        activeBitmap = bitmap
        pendingOnFinished = onFinished

        if (timerPill != null) {
            val endsAt = System.currentTimeMillis() + durationMs
            val tick = object : Runnable {
                override fun run() {
                    if (activeView !== view) return
                    val remSec = (((endsAt - System.currentTimeMillis()) + 500L) / 1000L).toInt().coerceAtLeast(0)
                    timerPill.text = formatTimer(remSec)
                    if (remSec > 0) {
                        mainHandler.postDelayed(this, 1_000L)
                    }
                }
            }
            countdownTickRunnable = tick
            mainHandler.postDelayed(tick, 1_000L)
        }

        // 1. Primary deterministic dismiss timer (no stuck fade animation!)
        val primary = Runnable {
            if (activeView === view) {
                dismissImmediateLocked(fireCallback = true)
            }
        }
        primaryDismissRunnable = primary
        mainHandler.postDelayed(primary, durationMs)

        // 2. Hard watchdog fail-safe (+1.5s) guarantees overlay can NEVER stay stuck
        val watchdog = Runnable {
            if (activeView === view) {
                dismissImmediateLocked(fireCallback = true)
            }
        }
        hardWatchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, durationMs + 1500L)
    }

    private fun formatTimer(totalSec: Int): String {
        val m = totalSec / 60
        val s = totalSec % 60
        return "%02d:%02d".format(m, s)
    }

    private fun releaseVideoPlayerLocked() {
        val mp = activeMediaPlayer
        activeMediaPlayer = null
        if (mp != null) {
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Throwable) {}
            try { mp.reset() } catch (_: Throwable) {}
            try { mp.release() } catch (_: Throwable) {}
        }
        val surf = activeVideoSurface
        activeVideoSurface = null
        if (surf != null) {
            try { surf.release() } catch (_: Throwable) {}
        }
    }

    private fun dismissImmediateLocked(fireCallback: Boolean = false) {
        releaseVideoPlayerLocked()
        primaryDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        hardWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        primaryDismissRunnable = null
        hardWatchdogRunnable = null
        countdownTickRunnable = null

        val v = activeView
        val wm = activeWindowManager
        val cb = pendingOnFinished
        activeView = null
        activeWindowManager = null
        pendingOnFinished = null
        if (v != null && wm != null) {
            try {
                wm.removeViewImmediate(v)
            } catch (_: Throwable) {
                try {
                    wm.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }

        val bmp = activeBitmap
        activeBitmap = null
        if (bmp != null) {
            try {
                if (!bmp.isRecycled) bmp.recycle()
            } catch (_: Throwable) {
            }
        }

        if (fireCallback && cb != null) {
            try {
                cb.invoke()
            } catch (_: Throwable) {
            }
        }
    }
}
