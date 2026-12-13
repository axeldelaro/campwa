package com.sentinelcam.app.coach

import android.content.Context
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import com.sentinelcam.app.control.SentinelAccessibilityService

/**
 * #14 Persistent Audio Volume Cap / Force Mute & #15 Instant Kill Media Playback (v43):
 * - Enforces a real-time ceiling (0% = Force Mute .. 80%) on STREAM_MUSIC globally or on distraction apps,
 *   automatically clamping back down via a lightweight Settings ContentObserver if the user hits Volume+.
 * - `killActiveMediaPlayback` cleanly pauses Spotify, YouTube, Netflix, podcasts & videos using transient
 *   AudioFocus gain + KEYCODE_MEDIA_PAUSE so the Council gets immediate attention.
 */
object CoachAudioControlHelper {

    @Volatile
    private var observerRegistered = false
    private var volumeObserver: ContentObserver? = null
    private var appCtx: Context? = null
    @Volatile
    private var lastClampMs: Long = 0L
    @Volatile
    private var lastToastMs: Long = 0L

    fun startObserver(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (observerRegistered) return
        try {
            val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    super.onChange(selfChange)
                    val c = appCtx ?: return
                    val now = System.currentTimeMillis()
                    if (now - lastClampMs < 450L) return
                    val store = try { CoachStore(c) } catch (_: Throwable) { return }
                    if (!store.coachEnabled || !store.volumeCapEnabled) return
                    val fg = SentinelAccessibilityService.lastWindowPackage.orEmpty()
                    val clamped = enforceVolumeCapIfApplicable(c, store, fg)
                    if (clamped && (now - lastToastMs) > 15_000L) {
                        lastToastMs = now
                        val txt = if (store.volumeCapPct == 0) {
                            "Inutile de monter le son : je le laisse coupé tant que tu restes là."
                        } else {
                            "Tu peux appuyer autant que tu veux, le volume reste bloqué à ${store.volumeCapPct} %."
                        }
                        CoachFloatingPresenceOverlay.show(c, txt, 4_500L)
                    }
                }
            }
            ctx.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                obs
            )
            volumeObserver = obs
            observerRegistered = true
        } catch (_: Throwable) {
        }
    }

    fun stopObserver() {
        if (!observerRegistered) return
        try {
            volumeObserver?.let { appCtx?.contentResolver?.unregisterContentObserver(it) }
        } catch (_: Throwable) {
        }
        volumeObserver = null
        observerRegistered = false
    }

    /**
     * Clamps STREAM_MUSIC if `volumeCapEnabled` applies to the current foreground package.
     * Returns true if volume was actually reduced.
     */
    fun enforceVolumeCapIfApplicable(
        context: Context,
        store: CoachStore = CoachStore(context),
        fgPkg: String = SentinelAccessibilityService.lastWindowPackage.orEmpty()
    ): Boolean {
        if (!store.coachEnabled || !store.volumeCapEnabled) return false
        // Never mute/clamp her own imposed video drops, simulated calls, or voice whispers!
        if (com.sentinelcam.app.control.FlashOverlayManager.isShowing ||
            CoachSimulatedCallOverlay.isShowing ||
            CoachVoiceEngine.isSpeaking
        ) {
            return false
        }
        if (store.volumeCapOnlyDistractions) {
            if (fgPkg.isEmpty() || !store.isDistractionPackage(fgPkg)) return false
        }
        if (fgPkg.isNotEmpty() && store.hasActivePassFor(fgPkg)) return false
        return clampMediaVolumeToPercent(context, store.volumeCapPct)
    }

    /** Cleanly pauses rival media players WITHOUT holding AUDIOFOCUS_GAIN_TRANSIENT over our own MediaPlayer! */
    fun pauseBackgroundMediaOnly(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val now = android.os.SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** V51 Stealth Media Sabotage: quietly pauses video/music mid-playback + subtle double tap pulse! */
    fun sabotageMediaPulse(context: Context): Boolean {
        val paused = pauseBackgroundMediaOnly(context)
        CoachControlExecutor.vibratePattern(context, "tap")
        return paused
    }

    fun clampMediaVolumeToPercent(context: Context, maxPercent: Int): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val allowed = ((max * maxPercent.coerceIn(0, 100)) / 100).coerceIn(0, max)
            if (current > allowed) {
                lastClampMs = System.currentTimeMillis()
                am.setStreamVolume(AudioManager.STREAM_MUSIC, allowed, 0)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * #15 Instant Kill Media Playback:
     * Cleanly pauses Spotify, YouTube, Netflix, Twitch, podcasts, and any active audio/video session.
     */
    fun killActiveMediaPlayback(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            // 1. Dispatch standard MEDIA_PAUSE hardware key event (works across media players)
            try {
                val now = android.os.SystemClock.uptimeMillis()
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
            } catch (_: Throwable) {
            }

            // 2. Request transient exclusive audio focus briefly so stubborn players stop playback cleanly
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                am.requestAudioFocus(focusReq)
                Handler(Looper.getMainLooper()).postDelayed({
                    try { am.abandonAudioFocusRequest(focusReq) } catch (_: Throwable) {}
                }, 750L)
            } else {
                @Suppress("DEPRECATION")
                val listener = AudioManager.OnAudioFocusChangeListener { }
                @Suppress("DEPRECATION")
                am.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                Handler(Looper.getMainLooper()).postDelayed({
                    @Suppress("DEPRECATION")
                    try { am.abandonAudioFocus(listener) } catch (_: Throwable) {}
                }, 750L)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
