package com.sentinelcam.app.control

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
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
import android.widget.Toast
import com.sentinelcam.app.coach.CoachAudioControlHelper
import com.sentinelcam.app.coach.CoachControlExecutor
import com.sentinelcam.app.coach.CoachPhotoBankHelper
import com.sentinelcam.app.coach.CoachStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Intense Full-Bleed Triple-Fail-Safe Overlay Manager (v46):
 * - Edge-to-edge full-screen image (`CENTER_CROP`), looping video (`TextureView` + `MediaPlayer`),
 *   or bold spotlight text takeover with:
 *   * 100 % touch absorption (cannot tap through or accidentally dismiss),
 *   * Pulsing crimson-rose neon perimeter border + brightness boost,
 *   * Top-left active Council speaker portrait pill + top-right live countdown pill,
 *   * Smooth shrinking bottom progress bar + high-contrast frosted directive banner,
 *   * Haptic double-pulse + automatic background media kill (for images/text),
 *   * Triple fail-safe auto-dismiss (primary timer + +1.5s watchdog + instant cleanup).
 */
object FlashOverlayManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeWindowManager: WindowManager? = null
    private var activeBitmap: Bitmap? = null
    private var activeAvatarBitmap: Bitmap? = null
    private var activeBorderAnim: ObjectAnimator? = null
    private var activeMediaPlayer: MediaPlayer? = null
    private var activeVideoSurface: Surface? = null
    private var primaryDismissRunnable: Runnable? = null
    private var hardWatchdogRunnable: Runnable? = null
    private var countdownTickRunnable: Runnable? = null
    private var slideshowRunnable: Runnable? = null
    private var pendingOnFinished: (() -> Unit)? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    @Volatile
    var activeOverlaySummary: String = ""
        private set

    @Volatile
    var activeOverlayUntilMs: Long = 0L
        private set

    @Volatile
    var activeOverlayUnlimited: Boolean = false
        private set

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
        durationSeconds: Int = 4,
        speakerId: String? = null,
        speakerName: String? = null,
        onFinished: (() -> Unit)? = null
    ): Pair<Boolean, String?> {
        val cleanMsg = message.trim().take(280)
        if (cleanMsg.isEmpty()) return Pair(false, "Message vide.")
        val safeSec = durationSeconds.coerceIn(1, 60)
        val appCtx = context.applicationContext

        wakeScreenBriefly(appCtx)
        fireHapticAndOptionalMediaKill(appCtx, killAudio = true)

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
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val container = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.parseColor("#07080F"))
                    alpha = 1f
                    visibility = View.VISIBLE
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                val border = createPulsingNeonBorder(uiCtx, dp)
                container.addView(
                    border,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                )

                val speakerBadge = buildSpeakerHeaderPill(appCtx, uiCtx, dp, speakerId, speakerName)
                container.addView(
                    speakerBadge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ).apply {
                        topMargin = dp(44)
                        leftMargin = dp(16)
                    }
                )

                val timerPill = buildIntenseTimerPill(uiCtx, dp, formatTimer(safeSec))
                container.addView(
                    timerPill,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = dp(44)
                        rightMargin = dp(16)
                    }
                )

                val tv = TextView(uiCtx).apply {
                    text = cleanMsg
                    setTextColor(Color.WHITE)
                    textSize = if (cleanMsg.length > 90) 21f else 27f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(30), dp(48), dp(30), dp(48))
                    setLineSpacing(dp(6).toFloat(), 1.15f)
                }
                container.addView(
                    tv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER
                    )
                )

                val (progTrack, progFill) = buildBottomProgressBar(uiCtx, dp)
                container.addView(
                    progTrack,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        dp(6),
                        Gravity.BOTTOM
                    ).apply {
                        leftMargin = dp(18)
                        rightMargin = dp(18)
                        bottomMargin = dp(24)
                    }
                )

                attachWithTripleFailsafe(
                    wm = wm,
                    view = container,
                    bitmap = null,
                    durationMs = safeSec * 1000L,
                    useA11y = useA11y,
                    timerPill = timerPill,
                    timerPrefix = "",
                    progressTrack = progTrack,
                    progressFill = progFill,
                    pulsingBorder = border,
                    onFinished = onFinished
                )
                null
            } catch (t: Throwable) {
                dismissImmediateLocked(fireCallback = false)
                t.message ?: "overlay_error"
            }
        }

        if (overlayErr == null) return Pair(true, null)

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
        durationSeconds: Int = 0,
        onFinished: (() -> Unit)? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): Pair<Boolean, String?> {
        if (imageBytes.isEmpty()) return Pair(false, "Image vide.")
        val isUnlimited = durationSeconds <= 0
        val safeSec = if (isUnlimited) 0 else durationSeconds.coerceIn(1, 604_800)
        val appCtx = context.applicationContext
        val cleanCaption = caption.trim().take(240)

        wakeScreenBriefly(appCtx)
        fireHapticAndOptionalMediaKill(appCtx, killAudio = true)

        if (!canShowOverlay(appCtx)) {
            val fallbackSec = if (isUnlimited) 180 else safeSec.coerceAtMost(180)
            val launched = FlashOverlayActivity.launch(
                appCtx,
                FlashOverlayActivity.Companion.FlashPayload(
                    mode = "image",
                    imageBytes = imageBytes,
                    caption = cleanCaption,
                    durationSec = fallbackSec,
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
            while (maxDim / sample > 1440) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
                ?: return Pair(false, "Image illisible.")
            applyExifOrientationIfNeeded(rawBmp, imageBytes)
        } catch (_: Throwable) {
            return Pair(false, "Décodage image impossible.")
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val root = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                // Full-bleed edge-to-edge intense presentation!
                val iv = ImageView(uiCtx).apply {
                    setImageBitmap(decoded)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                root.addView(
                    iv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )

                // Top dark vignette scrim for crisp speaker & countdown legibility
                val topScrim = View(uiCtx).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(Color.argb(200, 5, 6, 12), Color.TRANSPARENT)
                    )
                }
                root.addView(
                    topScrim,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(130), Gravity.TOP)
                )

                // Soft pulsing rose-violet neon border
                val border = createPulsingNeonBorder(uiCtx, dp)
                root.addView(
                    border,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                )

                val speakerBadge = buildSpeakerHeaderPill(appCtx, uiCtx, dp, speakerId, speakerName)
                root.addView(
                    speakerBadge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ).apply {
                        topMargin = dp(44)
                        leftMargin = dp(16)
                    }
                )

                val timerPill = buildIntenseTimerPill(uiCtx, dp, if (isUnlimited) "♾️ Sans limite" else formatTimer(safeSec))
                val closePill = buildDismissPill(uiCtx, dp, isUnlimited)
                val topRightRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(timerPill)
                    addView(closePill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        leftMargin = dp(8)
                    })
                }
                root.addView(
                    topRightRow,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = dp(44)
                        rightMargin = dp(16)
                    }
                )

                // Bottom frosted directive container + animated countdown progress bar
                val bottomWrap = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable(
                        GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(Color.argb(242, 7, 8, 16), Color.argb(195, 10, 11, 20), Color.TRANSPARENT)
                    )
                    setPadding(dp(20), dp(26), dp(20), dp(34))
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                if (cleanCaption.isNotEmpty()) {
                    val tv = TextView(uiCtx).apply {
                        text = cleanCaption
                        setTextColor(Color.WHITE)
                        textSize = if (cleanCaption.length > 110) 16f else 18.5f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setLineSpacing(dp(3).toFloat(), 1.12f)
                    }
                    bottomWrap.addView(tv)
                }
                val (progTrack, progFill) = buildBottomProgressBar(uiCtx, dp)
                bottomWrap.addView(
                    progTrack,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(6)
                    ).apply { topMargin = dp(14) }
                )
                root.addView(
                    bottomWrap,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM
                    )
                )

                activeOverlaySummary = if (isUnlimited) "Photo imposée (illimitée)" else "Photo imposée (${formatTimer(safeSec)})"
                attachWithTripleFailsafe(
                    wm = wm,
                    view = root,
                    bitmap = decoded,
                    durationMs = if (isUnlimited) 0L else safeSec * 1000L,
                    useA11y = useA11y,
                    timerPill = timerPill,
                    timerPrefix = "",
                    progressTrack = progTrack,
                    progressFill = progFill,
                    pulsingBorder = border,
                    isUnlimited = isUnlimited,
                    onFinished = onFinished
                )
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

        val fallbackSec = if (isUnlimited) 180 else safeSec.coerceAtMost(180)
        val fallbackOk = FlashOverlayActivity.launch(
            appCtx,
            FlashOverlayActivity.Companion.FlashPayload(
                mode = "image",
                imageBytes = imageBytes,
                caption = cleanCaption,
                durationSec = fallbackSec,
                onFinished = onFinished
            )
        )
        return if (fallbackOk) {
            Pair(true, null)
        } else {
            Pair(false, "Affichage image impossible ($overlayErr).")
        }
    }

    /** Displays a specific image file path in full-screen overlay (durationSeconds <= 0 = unlimited). */
    fun showImageFile(
        context: Context,
        filePath: String,
        caption: String = "",
        durationSeconds: Int = 0,
        onFinished: (() -> Unit)? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): Pair<Boolean, String?> {
        val f = File(filePath)
        if (!f.exists() || !f.isFile || f.length() < 512L) {
            return Pair(false, "Photo introuvable.")
        }
        val bytes = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1440) sample *= 2
            val raw = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return Pair(false, "Photo illisible.")
            val oriented = applyFileExifOrientationLocal(raw, f.absolutePath)
            val bos = java.io.ByteArrayOutputStream()
            oriented.compress(Bitmap.CompressFormat.JPEG, 88, bos)
            oriented.recycle()
            bos.toByteArray()
        } catch (_: Throwable) {
            return Pair(false, "Impossible de décoder la photo.")
        }
        return showImage(context, bytes, caption, durationSeconds, onFinished, speakerId, speakerName)
    }

    /**
     * Custom Slideshow Overlay (v54): supports mixed photos & videos, shuffle or ordered,
     * manual Prev/Next skip buttons, slide index pill (1/N), rotating girlfriend captions,
     * live audio toggle, and timed or unlimited (`durationSeconds <= 0`) display.
     */
    fun showCustomSlideshow(
        context: Context,
        mediaFiles: List<File>,
        title: String = "Diaporama",
        durationSeconds: Int = 0,
        slideIntervalSec: Int = 12,
        shuffle: Boolean = true,
        withAudio: Boolean = true,
        captions: List<String> = emptyList(),
        onFinished: (() -> Unit)? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): Pair<Boolean, String?> {
        val validFiles = mediaFiles.filter { it.exists() && it.isFile }
        if (validFiles.isEmpty()) return Pair(false, "Aucun média trouvé pour le diaporama.")
        val ordered = if (shuffle) validFiles.shuffled() else validFiles
        val appCtx = context.applicationContext
        if (!canShowOverlay(appCtx)) {
            return Pair(false, "Autorisez « Afficher par-dessus les autres applis » pour le diaporama.")
        }
        val isUnlimited = durationSeconds <= 0
        val safeSec = if (isUnlimited) 0 else durationSeconds.coerceIn(5, 604_800)
        val intervalMs = slideIntervalSec.coerceIn(3, 180) * 1_000L
        var audioMuted = !withAudio
        val hasAnyVideo = ordered.any { CoachPhotoBankHelper.isSupportedVideo(it.name) }
        val cleanCaptions = captions.map { it.trim().take(200) }.filter { it.isNotEmpty() }

        fun decodeSlide(f: File): Bitmap? = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1440) sample *= 2
            val raw = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            raw?.let { applyFileExifOrientationLocal(it, f.absolutePath) }
        } catch (_: Throwable) { null }

        wakeScreenBriefly(appCtx)
        fireHapticAndOptionalMediaKill(appCtx, killAudio = !hasAnyVideo)
        if (hasAnyVideo && withAudio) {
            try { CoachAudioControlHelper.pauseBackgroundMediaOnly(appCtx) } catch (_: Throwable) {}
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val root = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                val iv = ImageView(uiCtx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                root.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

                val videoContainer = FrameLayout(uiCtx).apply {
                    visibility = View.GONE
                }
                root.addView(videoContainer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

                val border = createPulsingNeonBorder(uiCtx, dp)
                root.addView(border, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })

                val speakerBadge = buildSpeakerHeaderPill(appCtx, uiCtx, dp, speakerId, speakerName)
                root.addView(speakerBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                    topMargin = dp(44)
                    leftMargin = dp(16)
                })

                val countPill = TextView(uiCtx).apply {
                    text = "1/${ordered.size}"
                    setTextColor(Color.WHITE)
                    textSize = 11.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(180, 15, 18, 30))
                        cornerRadius = dp(99).toFloat()
                    }
                }
                val timerPill = buildIntenseTimerPill(uiCtx, dp, if (isUnlimited) "🎞 ♾️" else "🎞 ${formatTimer(safeSec)}")
                val closePill = buildDismissPill(uiCtx, dp, isUnlimited)

                val topRightRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (hasAnyVideo) {
                    val audioPill = TextView(uiCtx).apply {
                        text = if (audioMuted) "🔇" else "🔊"
                        setTextColor(Color.WHITE)
                        textSize = 13f
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = GradientDrawable().apply {
                            setColor(Color.argb(190, 15, 18, 30))
                            cornerRadius = dp(99).toFloat()
                            setStroke(dp(1), Color.argb(140, 255, 255, 255))
                        }
                        setOnClickListener { v ->
                            audioMuted = !audioMuted
                            val vol = if (audioMuted) 0f else 1f
                            try { activeMediaPlayer?.setVolume(vol, vol) } catch (_: Throwable) {}
                            (v as TextView).text = if (audioMuted) "🔇" else "🔊"
                        }
                    }
                    topRightRow.addView(audioPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(6)
                    })
                }
                topRightRow.addView(countPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(6)
                })
                topRightRow.addView(timerPill)
                topRightRow.addView(closePill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(6)
                })
                root.addView(topRightRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(44)
                    rightMargin = dp(16)
                })

                val bottomWrap = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable(
                        GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(Color.argb(242, 7, 8, 16), Color.argb(190, 10, 11, 20), Color.TRANSPARENT)
                    )
                    setPadding(dp(20), dp(22), dp(20), dp(30))
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val captionTv = TextView(uiCtx).apply {
                    text = cleanCaptions.firstOrNull().orEmpty()
                    visibility = if (cleanCaptions.isEmpty()) View.GONE else View.VISIBLE
                    setTextColor(Color.WHITE)
                    textSize = 17f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
                bottomWrap.addView(captionTv)

                val navRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    visibility = if (ordered.size > 1) View.VISIBLE else View.GONE
                }
                val prevBtn = TextView(uiCtx).apply {
                    text = "⏮"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(45, 255, 255, 255))
                        cornerRadius = dp(99).toFloat()
                    }
                }
                val nextBtn = TextView(uiCtx).apply {
                    text = "⏭"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(45, 255, 255, 255))
                        cornerRadius = dp(99).toFloat()
                    }
                }
                navRow.addView(prevBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(18)
                })
                navRow.addView(nextBtn)
                bottomWrap.addView(navRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                })

                val (progTrack, progFill) = buildBottomProgressBar(uiCtx, dp)
                bottomWrap.addView(progTrack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(12)
                })
                root.addView(bottomWrap, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

                val cleanTitle = title.trim().ifEmpty { "Diaporama" }
                activeOverlaySummary = if (isUnlimited) "Diapo « $cleanTitle » (illimité)" else "Diapo « $cleanTitle » (${formatTimer(safeSec)})"
                attachWithTripleFailsafe(
                    wm = wm,
                    view = root,
                    bitmap = null,
                    durationMs = if (isUnlimited) 0L else safeSec * 1000L,
                    useA11y = useA11y,
                    timerPill = timerPill,
                    timerPrefix = "🎞 ",
                    progressTrack = progTrack,
                    progressFill = progFill,
                    pulsingBorder = border,
                    isUnlimited = isUnlimited,
                    onFinished = onFinished
                )

                var curIdx = 0
                var slideAdvanceTask: Runnable? = null

                fun showSlideAt(targetIndex: Int) {
                    if (activeView !== root || !isShowing) return
                    val wrapped = ((targetIndex % ordered.size) + ordered.size) % ordered.size
                    curIdx = wrapped
                    val slideFile = ordered[wrapped]
                    countPill.text = "${wrapped + 1}/${ordered.size}"
                    if (cleanCaptions.isNotEmpty()) {
                        captionTv.text = cleanCaptions[wrapped % cleanCaptions.size]
                        captionTv.visibility = View.VISIBLE
                    }
                    slideAdvanceTask?.let { mainHandler.removeCallbacks(it) }
                    releaseVideoPlayerLocked()
                    videoContainer.removeAllViews()

                    val isVideo = CoachPhotoBankHelper.isSupportedVideo(slideFile.name)
                    if (isVideo) {
                        iv.visibility = View.GONE
                        videoContainer.visibility = View.VISIBLE
                        val tv = TextureView(uiCtx).apply { isOpaque = false }
                        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                if (activeView !== root || !isShowing) return
                                try {
                                    val surf = Surface(st)
                                    activeVideoSurface = surf
                                    val mp = MediaPlayer().apply {
                                        setDataSource(slideFile.absolutePath)
                                        setSurface(surf)
                                        isLooping = ordered.size == 1
                                        val vol = if (audioMuted) 0f else 1f
                                        setVolume(vol, vol)
                                        setOnVideoSizeChangedListener { _, vw, vh ->
                                            if (vw > 0 && vh > 0 && width > 0 && height > 0) {
                                                val vr = width.toFloat() / height.toFloat()
                                                val vidR = vw.toFloat() / vh.toFloat()
                                                val sx = if (vidR > vr) vidR / vr else 1f
                                                val sy = if (vidR > vr) 1f else vr / vidR
                                                val m = Matrix()
                                                m.setScale(sx, sy, width / 2f, height / 2f)
                                                tv.setTransform(m)
                                            }
                                        }
                                        setOnPreparedListener { p ->
                                            try { p.start() } catch (_: Throwable) {}
                                        }
                                        setOnCompletionListener {
                                            if (ordered.size > 1 && activeView === root && isShowing) {
                                                mainHandler.post { showSlideAt(curIdx + 1) }
                                            }
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            if (ordered.size > 1 && activeView === root && isShowing) {
                                                mainHandler.post { showSlideAt(curIdx + 1) }
                                            }
                                            true
                                        }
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
                        videoContainer.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                        if (ordered.size > 1) {
                            val adv = Runnable { showSlideAt(curIdx + 1) }
                            slideAdvanceTask = adv
                            slideshowRunnable = adv
                            mainHandler.postDelayed(adv, maxOf(intervalMs, 20_000L))
                        }
                    } else {
                        videoContainer.visibility = View.GONE
                        iv.visibility = View.VISIBLE
                        Thread {
                            val bmp = decodeSlide(slideFile)
                            mainHandler.post {
                                if (activeView !== root || !isShowing) {
                                    try { if (bmp != null && !bmp.isRecycled) bmp.recycle() } catch (_: Throwable) {}
                                    return@post
                                }
                                if (bmp != null) {
                                    val prev = activeBitmap
                                    activeBitmap = bmp
                                    iv.setImageBitmap(bmp)
                                    if (prev != null && prev !== bmp) {
                                        try { if (!prev.isRecycled) prev.recycle() } catch (_: Throwable) {}
                                    }
                                }
                            }
                        }.start()
                        if (ordered.size > 1) {
                            val adv = Runnable { showSlideAt(curIdx + 1) }
                            slideAdvanceTask = adv
                            slideshowRunnable = adv
                            mainHandler.postDelayed(adv, intervalMs)
                        }
                    }
                }

                prevBtn.setOnClickListener { showSlideAt(curIdx - 1) }
                nextBtn.setOnClickListener { showSlideAt(curIdx + 1) }
                showSlideAt(0)
                null
            } catch (t: Throwable) {
                dismissImmediateLocked(fireCallback = false)
                t.message ?: "custom_slideshow_error"
            }
        }
        return if (overlayErr == null) Pair(true, null) else Pair(false, "Diaporama impossible ($overlayErr).")
    }

    /** Fullscreen cycling slideshow of photos from `folderPath` (durationSeconds <= 0 = unlimited!). */
    fun showSlideshow(
        context: Context,
        folderPath: String,
        durationSeconds: Int = 0,
        slideIntervalSec: Int = 15,
        caption: String = "",
        onFinished: (() -> Unit)? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): Pair<Boolean, String?> {
        val files = CoachPhotoBankHelper.scanImagesRecursive(folderPath)
        if (files.isEmpty()) return Pair(false, "Aucune photo trouvée dans le dossier.")
        val caps = caption.trim().takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList()
        return showCustomSlideshow(
            context = context,
            mediaFiles = files,
            title = "Galerie",
            durationSeconds = durationSeconds,
            slideIntervalSec = slideIntervalSec,
            shuffle = true,
            withAudio = false,
            captions = caps,
            onFinished = onFinished,
            speakerId = speakerId,
            speakerName = speakerName
        )
    }

    /**
     * Intense Fullscreen Imposed Local Video Overlay (v46):
     * Full touch-absorption + pulsing neon border + speaker identity badge + live progress bar +
     * hardware-decoded TextureView + MediaPlayer + triple fail-safe cleanup!
     */
    fun showVideo(
        context: Context,
        videoFilePath: String,
        caption: String = "",
        durationSeconds: Int = 20,
        withAudio: Boolean = true,
        onFinished: (() -> Unit)? = null,
        speakerId: String? = null,
        speakerName: String? = null
    ): Pair<Boolean, String?> {
        val file = File(videoFilePath)
        if (!file.exists() || !file.isFile || file.length() < 4096L) {
            return Pair(false, "Vidéo introuvable ou illisible.")
        }
        val isUnlimited = durationSeconds <= 0
        val safeSec = if (isUnlimited) 0 else durationSeconds.coerceIn(2, 604_800)
        val appCtx = context.applicationContext
        val cleanCaption = caption.trim().take(240)
        var audioMuted = !withAudio

        wakeScreenBriefly(appCtx)
        // Pause rival media cleanly WITHOUT holding AUDIOFOCUS_GAIN_TRANSIENT over our own video MediaPlayer!
        try {
            CoachControlExecutor.vibratePattern(appCtx, "strict_double")
            if (CoachStore(appCtx).autoKillMediaOnOrder) {
                if (withAudio) {
                    CoachAudioControlHelper.pauseBackgroundMediaOnly(appCtx)
                } else {
                    CoachAudioControlHelper.killActiveMediaPlayback(appCtx)
                }
            }
        } catch (_: Throwable) {}

        if (!canShowOverlay(appCtx)) {
            return Pair(false, "Autorisez « Afficher par-dessus les autres applis » pour la vidéo imposée.")
        }

        val overlayErr = runOnMainBlocking {
            try {
                dismissImmediateLocked(fireCallback = false)
                val (uiCtx, wm, useA11y) = resolveOverlayHost(appCtx)
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val root = FrameLayout(uiCtx).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 1f
                    visibility = View.VISIBLE
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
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
                                        // Full-bleed center-crop video scaling!
                                        val sx: Float
                                        val sy: Float
                                        if (videoRatio > viewRatio) {
                                            sx = videoRatio / viewRatio
                                            sy = 1f
                                        } else {
                                            sx = 1f
                                            sy = viewRatio / videoRatio
                                        }
                                        val m = Matrix()
                                        m.setScale(sx, sy, width / 2f, height / 2f)
                                        textureView.setTransform(m)
                                    }
                                }
                                setOnPreparedListener { player ->
                                    try { player.start() } catch (_: Throwable) {}
                                }
                                setOnErrorListener { _, _, _ ->
                                    // Never strand the user on a silent black screen if a codec is unsupported!
                                    mainHandler.post {
                                        val fallbackTv = TextView(uiCtx).apply {
                                            text = if (cleanCaption.isNotEmpty()) cleanCaption else "Vidéo non supportée sur cet appareil."
                                            setTextColor(Color.WHITE)
                                            textSize = 20f
                                            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                                            gravity = Gravity.CENTER
                                            setPadding(dp(28), dp(28), dp(28), dp(28))
                                        }
                                        root.addView(
                                            fallbackTv,
                                            FrameLayout.LayoutParams(
                                                FrameLayout.LayoutParams.MATCH_PARENT,
                                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                                Gravity.CENTER
                                            )
                                        )
                                    }
                                    true
                                }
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

                val border = createPulsingNeonBorder(uiCtx, dp)
                root.addView(
                    border,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                )

                val speakerBadge = buildSpeakerHeaderPill(appCtx, uiCtx, dp, speakerId, speakerName)
                root.addView(
                    speakerBadge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ).apply {
                        topMargin = dp(44)
                        leftMargin = dp(16)
                    }
                )

                val timerPill = buildIntenseTimerPill(uiCtx, dp, if (isUnlimited) "🎬 ♾️" else "🎬 ${formatTimer(safeSec)}")
                val audioPill = TextView(uiCtx).apply {
                    text = if (audioMuted) "🔇" else "🔊"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(dp(11), dp(7), dp(11), dp(7))
                    background = GradientDrawable().apply {
                        setColor(Color.argb(190, 15, 18, 30))
                        cornerRadius = dp(99).toFloat()
                        setStroke(dp(1), Color.argb(140, 255, 255, 255))
                    }
                    setOnClickListener { v ->
                        audioMuted = !audioMuted
                        val vol = if (audioMuted) 0f else 1f
                        try { activeMediaPlayer?.setVolume(vol, vol) } catch (_: Throwable) {}
                        (v as TextView).text = if (audioMuted) "🔇" else "🔊"
                    }
                }
                val closePill = buildDismissPill(uiCtx, dp, isUnlimited)
                val topRightRow = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(audioPill)
                    addView(timerPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        leftMargin = dp(8)
                    })
                    addView(closePill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        leftMargin = dp(8)
                    })
                }
                root.addView(
                    topRightRow,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = dp(44)
                        rightMargin = dp(16)
                    }
                )

                val bottomWrap = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable(
                        GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(Color.argb(242, 7, 8, 16), Color.argb(190, 10, 11, 20), Color.TRANSPARENT)
                    )
                    setPadding(dp(20), dp(24), dp(20), dp(34))
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                if (cleanCaption.isNotEmpty()) {
                    val tv = TextView(uiCtx).apply {
                        text = cleanCaption
                        setTextColor(Color.WHITE)
                        textSize = if (cleanCaption.length > 110) 16f else 18.5f
                        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                        gravity = Gravity.CENTER
                    }
                    bottomWrap.addView(tv)
                }
                val (progTrack, progFill) = buildBottomProgressBar(uiCtx, dp)
                bottomWrap.addView(
                    progTrack,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(6)
                    ).apply { topMargin = dp(14) }
                )
                root.addView(
                    bottomWrap,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM
                    )
                )

                activeOverlaySummary = if (isUnlimited) "Vidéo imposée (illimitée)" else "Vidéo imposée (${formatTimer(safeSec)})"
                attachWithTripleFailsafe(
                    wm = wm,
                    view = root,
                    bitmap = null,
                    durationMs = if (isUnlimited) 0L else safeSec * 1000L,
                    useA11y = useA11y,
                    timerPill = timerPill,
                    timerPrefix = "🎬 ",
                    progressTrack = progTrack,
                    progressFill = progFill,
                    pulsingBorder = border,
                    isUnlimited = isUnlimited,
                    onFinished = onFinished
                )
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

    private fun fireHapticAndOptionalMediaKill(appCtx: Context, killAudio: Boolean) {
        try {
            CoachControlExecutor.vibratePattern(appCtx, "strict_double")
            if (killAudio) {
                val store = CoachStore(appCtx)
                if (store.autoKillMediaOnOrder) {
                    CoachAudioControlHelper.killActiveMediaPlayback(appCtx)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun createPulsingNeonBorder(uiCtx: Context, dp: (Int) -> Int): View {
        return View(uiCtx).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(4), Color.parseColor("#F43F5E"))
                cornerRadius = dp(16).toFloat()
            }
        }
    }

    private fun buildSpeakerHeaderPill(
        appCtx: Context,
        uiCtx: Context,
        dp: (Int) -> Int,
        speakerId: String?,
        speakerName: String?
    ): View {
        val store = CoachStore(appCtx)
        val name = speakerName?.trim().orEmpty().ifEmpty { store.coachName }
        val row = LinearLayout(uiCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(12), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 15, 18, 30))
                cornerRadius = 999f
                setStroke(dp(1), Color.argb(180, 244, 63, 94))
            }
        }
        val avSize = dp(26)
        val bytes = if (!speakerId.isNullOrBlank() && speakerId != "lead") {
            store.getCouncilAvatarBytes(speakerId) ?: store.getAvatarBytes()
        } else {
            store.getAvatarBytes()
        }
        val circ = bytes?.let { buildCircularMiniAvatar(it, avSize) }
        if (circ != null) {
            activeAvatarBitmap = circ
            val iv = ImageView(uiCtx).apply {
                setImageBitmap(circ)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            row.addView(iv, LinearLayout.LayoutParams(avSize, avSize))
        } else {
            val dot = TextView(uiCtx).apply {
                text = name.take(1).uppercase()
                setTextColor(Color.WHITE)
                textSize = 11f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#E11D48"))
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(avSize, avSize))
        }
        val lbl = TextView(uiCtx).apply {
            text = "  $name 💕"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        row.addView(lbl)
        return row
    }

    private fun buildDismissPill(uiCtx: Context, dp: (Int) -> Int, isUnlimited: Boolean): TextView {
        var armedAt = 0L
        return TextView(uiCtx).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.argb(200, 15, 18, 30))
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), Color.argb(140, 255, 255, 255))
            }
            setOnClickListener { v ->
                val tv = v as TextView
                val now = System.currentTimeMillis()
                if (isUnlimited) {
                    if (now - armedAt < 2_600L) {
                        dismissImmediateLocked(fireCallback = false)
                    } else {
                        armedAt = now
                        tv.text = "Fermer ?"
                        mainHandler.postDelayed({
                            if (isShowing) tv.text = "✕"
                        }, 2_600L)
                    }
                } else {
                    try { Toast.makeText(uiCtx, "Maintiens appui pour fermer", Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
                }
            }
            setOnLongClickListener {
                dismissImmediateLocked(fireCallback = false)
                true
            }
        }
    }

    private fun buildIntenseTimerPill(uiCtx: Context, dp: (Int) -> Int, initialText: String): TextView {
        return TextView(uiCtx).apply {
            text = initialText
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(13), dp(7), dp(13), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 225, 29, 72))
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), Color.argb(170, 255, 255, 255))
            }
        }
    }

    private fun buildBottomProgressBar(uiCtx: Context, dp: (Int) -> Int): Pair<FrameLayout, View> {
        val track = FrameLayout(uiCtx).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(70, 255, 255, 255))
                cornerRadius = 999f
            }
        }
        val fill = View(uiCtx).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F43F5E"))
                cornerRadius = 999f
            }
        }
        track.addView(fill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(6)))
        return Pair(track, fill)
    }

    private fun buildCircularMiniAvatar(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val sq = Bitmap.createBitmap(raw, (raw.width - side) / 2, (raw.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(sq, sizePx.coerceAtLeast(24), sizePx.coerceAtLeast(24), true)
            if (sq !== raw) sq.recycle()
            raw.recycle()
            val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val r = scaled.width / 2f
            canvas.drawCircle(r, r, r, paint)
            scaled.recycle()
            out
        } catch (_: Throwable) {
            null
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
        timerPrefix: String = "",
        progressTrack: View? = null,
        progressFill: View? = null,
        pulsingBorder: View? = null,
        isUnlimited: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        val type = when {
            useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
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
            screenBrightness = 0.85f
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        wm.addView(view, params)
        activeView = view
        activeWindowManager = wm
        activeBitmap = bitmap
        pendingOnFinished = onFinished
        isShowing = true
        activeOverlayUnlimited = isUnlimited || durationMs <= 0L

        if (pulsingBorder != null) {
            activeBorderAnim = ObjectAnimator.ofFloat(pulsingBorder, "alpha", 1f, 0.30f).apply {
                duration = 700L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }

        if (isUnlimited || durationMs <= 0L) {
            activeOverlayUntilMs = 0L
            timerPill?.text = "${timerPrefix}♾️ Sans limite"
            progressTrack?.visibility = View.GONE
            return
        }

        val startedAt = System.currentTimeMillis()
        val endsAt = startedAt + durationMs
        activeOverlayUntilMs = endsAt
        val tick = object : Runnable {
            override fun run() {
                if (activeView !== view) return
                val remMs = (endsAt - System.currentTimeMillis()).coerceAtLeast(0L)
                val remSec = ((remMs + 499L) / 1000L).toInt().coerceAtLeast(0)
                timerPill?.text = "$timerPrefix${formatTimer(remSec)}"
                if (progressTrack != null && progressFill != null && progressTrack.width > 0) {
                    val frac = (remMs.toFloat() / durationMs.coerceAtLeast(1_000L).toFloat()).coerceIn(0f, 1f)
                    val lp = progressFill.layoutParams
                    val targetW = (progressTrack.width * frac).toInt().coerceAtLeast(0)
                    if (lp.width != targetW) {
                        lp.width = targetW
                        progressFill.layoutParams = lp
                    }
                }
                if (remMs > 0L) {
                    mainHandler.postDelayed(this, 200L)
                }
            }
        }
        countdownTickRunnable = tick
        mainHandler.postDelayed(tick, 180L)

        // 1. Primary deterministic dismiss timer (no stuck fade animation!)
        val primary = Runnable {
            if (activeView === view) {
                dismissImmediateLocked(fireCallback = true)
            }
        }
        primaryDismissRunnable = primary
        mainHandler.postDelayed(primary, durationMs)

        // 2. Hard watchdog fail-safe (+2.0s) guarantees overlay can NEVER stay stuck
        val watchdog = Runnable {
            if (activeView === view) {
                dismissImmediateLocked(fireCallback = true)
            }
        }
        hardWatchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, durationMs + 2_000L)
    }

    private fun formatTimer(totalSec: Int): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%dh %02dm %02ds".format(h, m, s) else "%02d:%02d".format(m, s)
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
        try {
            activeBorderAnim?.cancel()
        } catch (_: Throwable) {}
        activeBorderAnim = null
        primaryDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        hardWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        slideshowRunnable?.let { mainHandler.removeCallbacks(it) }
        primaryDismissRunnable = null
        hardWatchdogRunnable = null
        countdownTickRunnable = null
        slideshowRunnable = null

        val v = activeView
        val wm = activeWindowManager
        val cb = pendingOnFinished
        activeView = null
        activeWindowManager = null
        pendingOnFinished = null
        isShowing = false
        activeOverlaySummary = ""
        activeOverlayUntilMs = 0L
        activeOverlayUnlimited = false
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

        val avBmp = activeAvatarBitmap
        activeAvatarBitmap = null
        if (avBmp != null) {
            try {
                if (!avBmp.isRecycled) avBmp.recycle()
            } catch (_: Throwable) {
            }
        }

        if (fireCallback && cb != null) {
            Thread {
                try {
                    cb.invoke()
                } catch (_: Throwable) {
                }
            }.start()
        }
    }

    private fun applyExifOrientationIfNeeded(src: Bitmap, imageBytes: ByteArray): Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return src
        return try {
            val exif = android.media.ExifInterface(java.io.ByteArrayInputStream(imageBytes))
            val ori = exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
            val m = Matrix()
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

    private fun applyFileExifOrientationLocal(src: Bitmap, path: String): Bitmap {
        return try {
            val exif = android.media.ExifInterface(path)
            val ori = exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
            val m = Matrix()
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
}
