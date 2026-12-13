package com.sentinelcam.app.coach

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * V51 Multi-Persona French Voice Engine & Stealth Audio-Ducking Whisper System:
 * - Gives every Council persona her own distinct vocal signature (pitch, speech rate & preferred fr-FR voice):
 *   * Claire (Stratège) : posée, plus grave, autoritaire (pitch 0.91, rate 0.94)
 *   * Léa (Good Cop)    : légère, taquine, faussement douce (pitch 1.12, rate 1.04)
 *   * Nadia (Bad Cop)   : sèche, rapide, tranchante (pitch 0.97, rate 1.09)
 * - `speakOverAppAudio`: ducks YouTube/TikTok/Spotify audio (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`),
 *   speaks a sharp 1-sentence remark directly over the user's video WITHOUT any visual popup,
 *   then restores focus cleanly on completion.
 * - `playVoiceNote`: plays chat Voice Note bubbles cleanly on tap and exposes `stop()` + `isSpeaking`.
 */
object CoachVoiceEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var activeFocusRequest: AudioFocusRequest? = null
    private var activeAudioManager: AudioManager? = null
    private var pendingUtterance: PendingSpeech? = null

    @Volatile
    var isSpeaking: Boolean = false
        private set

    private data class PendingSpeech(
        val text: String,
        val speakerId: String,
        val speakerName: String,
        val duckMedia: Boolean,
        val onDone: (() -> Unit)?
    )

    private fun resolveVoiceSignature(context: Context, speakerId: String, speakerName: String): Pair<Float, Float> {
        val idLow = speakerId.lowercase(Locale.US)
        val nameLow = speakerName.lowercase(Locale.FRENCH)
        val role = try {
            CoachStore(context).db.queryCouncilMembers(onlyEnabled = false)
                .firstOrNull { it.id == speakerId || it.name.equals(speakerName, ignoreCase = true) }
                ?.roleKey.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        return when {
            role == "psychologist" || idLow.contains("lea") || nameLow.contains("léa") || nameLow.contains("camille") ->
                Pair(1.12f, 1.04f)
            role == "financier" || idLow.contains("nadia") || nameLow.contains("nadia") || nameLow.contains("inès") ->
                Pair(0.97f, 1.09f)
            else ->
                Pair(0.91f, 0.94f)
        }
    }

    /** Speaks directly over YouTube/TikTok/Spotify audio (ducking briefly, zero popup!). */
    fun speakOverAppAudio(
        context: Context,
        text: String,
        speakerId: String = "lead",
        speakerName: String = "",
        onDone: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val clean = text.trim().take(260)
        if (clean.isEmpty()) return
        // Respect silent/DND ringer mode for stealth background whispers!
        try {
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        } catch (_: Throwable) {}
        enqueueSpeech(appCtx, PendingSpeech(clean, speakerId, speakerName, duckMedia = true, onDone = onDone))
    }

    /** Plays a chat voice note or live call reply immediately in the persona's signature voice. */
    fun speakWithPersona(
        context: Context,
        text: String,
        speakerId: String = "lead",
        speakerName: String = "",
        duckMedia: Boolean = true,
        onDone: (() -> Unit)? = null
    ) {
        val clean = text.trim().take(480)
        if (clean.isEmpty()) return
        enqueueSpeech(context.applicationContext, PendingSpeech(clean, speakerId, speakerName, duckMedia, onDone))
    }

    fun stop() {
        synchronized(lock) {
            pendingUtterance = null
            isSpeaking = false
            try { tts?.stop() } catch (_: Throwable) {}
            abandonDuckFocusLocked()
        }
    }

    private fun enqueueSpeech(appCtx: Context, req: PendingSpeech) {
        mainHandler.post {
            synchronized(lock) {
                if (tts == null) {
                    pendingUtterance = req
                    tts = TextToSpeech(appCtx) { status ->
                        synchronized(lock) {
                            if (status == TextToSpeech.SUCCESS) {
                                ready = true
                                configureBestFrenchVoiceLocked()
                                val pending = pendingUtterance
                                pendingUtterance = null
                                if (pending != null) {
                                    speakLocked(appCtx, pending)
                                }
                            } else {
                                ready = false
                                tts = null
                                pendingUtterance = null
                            }
                        }
                    }
                    return@post
                }
                if (!ready) {
                    pendingUtterance = req
                    return@post
                }
                speakLocked(appCtx, req)
            }
        }
    }

    private fun configureBestFrenchVoiceLocked() {
        val engine = tts ?: return
        try {
            engine.language = Locale.FRANCE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val voices = engine.voices?.filter { v ->
                    v.locale != null && v.locale.language.equals("fr", ignoreCase = true) && !v.isNetworkConnectionRequired
                }.orEmpty()
                val preferred = voices.firstOrNull { it.quality >= android.speech.tts.Voice.QUALITY_HIGH }
                    ?: voices.firstOrNull()
                if (preferred != null) {
                    engine.voice = preferred
                }
            }
        } catch (_: Throwable) {}
    }

    private fun speakLocked(appCtx: Context, req: PendingSpeech) {
        val engine = tts ?: return
        try {
            if (req.duckMedia) requestDuckFocusLocked(appCtx)
            val (pitch, rate) = resolveVoiceSignature(appCtx, req.speakerId, req.speakerName)
            engine.setPitch(pitch)
            engine.setSpeechRate(rate)
            val uid = "coach_voice_${UUID.randomUUID().toString().take(8)}"
            isSpeaking = true
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                }
                override fun onDone(utteranceId: String?) {
                    synchronized(lock) {
                        isSpeaking = false
                        abandonDuckFocusLocked()
                    }
                    req.onDone?.let { mainHandler.post(it) }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    synchronized(lock) {
                        isSpeaking = false
                        abandonDuckFocusLocked()
                    }
                    req.onDone?.let { mainHandler.post(it) }
                }
            })
            engine.speak(req.text, TextToSpeech.QUEUE_FLUSH, null, uid)
            // Safety timeout in case TTS engine never fires onDone
            mainHandler.postDelayed({
                synchronized(lock) {
                    if (isSpeaking) {
                        isSpeaking = false
                        abandonDuckFocusLocked()
                    }
                }
            }, 22_000L)
        } catch (_: Throwable) {
            isSpeaking = false
            abandonDuckFocusLocked()
        }
    }

    private fun requestDuckFocusLocked(appCtx: Context) {
        try {
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            activeAudioManager = am
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                activeFocusRequest = focus
                am.requestAudioFocus(focus)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (_: Throwable) {}
    }

    private fun abandonDuckFocusLocked() {
        try {
            val am = activeAudioManager
            val req = activeFocusRequest
            activeFocusRequest = null
            if (am != null && req != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                am.abandonAudioFocusRequest(req)
            }
        } catch (_: Throwable) {}
    }
}
