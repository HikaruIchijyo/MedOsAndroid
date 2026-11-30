package com.example.myapplication.data

import android.content.Context
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * MedOS ACLS — audio + visual cues. Beeps are synthesized via [ToneGenerator]
 * (DTMF tones give distinct pitches without shipping any audio assets); voice
 * prompts use the on-device [TextToSpeech] engine; the camera torch drives a
 * visual metronome for loud rooms / hearing-impaired rescuers. Fully offline.
 *
 * Create with `remember { AclsSound(context) }` and call [release] from a
 * `DisposableEffect` when the screen leaves composition.
 */
class AclsSound(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var disposed = false
    private val toneGen: ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_MUSIC, 90)
    } catch (_: RuntimeException) {
        null
    }

    // ── Camera torch (visual metronome) ──────────────────────────────
    private val cameraManager = try {
        appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    } catch (_: Exception) { null }
    private val torchCameraId: String? by lazy {
        try {
            cameraManager?.cameraIdList?.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) { null }
    }

    init {
        tts = TextToSpeech(appContext) { status ->
            // Guard against a callback that fires after the screen was disposed.
            if (!disposed) ttsReady = status == TextToSpeech.SUCCESS
        }
        tts?.language = Locale.US
    }

    /** Soft ascending double-tone — informational (window opening, cycle warning). */
    suspend fun chime() {
        toneGen?.startTone(ToneGenerator.TONE_DTMF_5, 130)
        delay(150)
        toneGen?.startTone(ToneGenerator.TONE_DTMF_9, 180)
        delay(190)
    }

    /** Urgent triple-beep — something is due now. */
    suspend fun alarm() {
        repeat(3) {
            toneGen?.startTone(ToneGenerator.TONE_PROP_NACK, 150)
            delay(220)
        }
    }

    /** Single low tick for the CPR metronome; [accent] marks every 10th beat. */
    fun metronomeTick(accent: Boolean) {
        toneGen?.startTone(if (accent) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, if (accent) 55 else 35)
    }

    /**
     * Distinct "breathe" cue for the 30:2 ratio — clearly different in pitch and
     * length from a compression tick so the rescuer never confuses the two.
     */
    fun breathCue() {
        toneGen?.startTone(ToneGenerator.TONE_SUP_RINGTONE, 220)
    }

    /** Distinct sweep for a ventilation breath cue (advanced airway, every 6 s). */
    fun ventTone() {
        toneGen?.startTone(ToneGenerator.TONE_CDMA_HIGH_L, 260)
    }

    /** One soft tick per second of the 10-s pulse-check countdown. */
    fun countdownTick() {
        toneGen?.startTone(ToneGenerator.TONE_DTMF_1, 55)
    }

    /** Positive resolution cue (ROSC) — ascending three-tone arpeggio. */
    suspend fun fanfare() {
        toneGen?.startTone(ToneGenerator.TONE_DTMF_1, 150); delay(160)
        toneGen?.startTone(ToneGenerator.TONE_DTMF_5, 150); delay(160)
        toneGen?.startTone(ToneGenerator.TONE_DTMF_9, 320); delay(340)
    }

    /** Brief camera-torch flash for the visual metronome. Best-effort. */
    suspend fun flashPulse() {
        val id = torchCameraId ?: return
        try {
            cameraManager?.setTorchMode(id, true)
            delay(60)
            cameraManager?.setTorchMode(id, false)
        } catch (_: Exception) { /* torch busy / no permission */ }
    }

    fun torchOff() {
        val id = torchCameraId ?: return
        try { cameraManager?.setTorchMode(id, false) } catch (_: Exception) {}
    }

    /** True if the device has a controllable flash (so the UI can hide the option otherwise). */
    fun hasTorch(): Boolean = torchCameraId != null

    /** Voice prompt via TextToSpeech; falls back to nothing if unavailable/disabled. */
    fun speak(text: String, enabled: Boolean) {
        if (!enabled || disposed) return
        val t = tts
        if (ttsReady && t != null) {
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "acls-prompt")
        }
    }

    fun stopSpeaking() {
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun release() {
        disposed = true
        try { tts?.stop() } catch (_: Exception) {}
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        torchOff()
        toneGen?.release()
    }
}
