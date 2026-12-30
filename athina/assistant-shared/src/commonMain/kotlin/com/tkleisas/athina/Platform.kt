package com.tkleisas.athina

import androidx.compose.runtime.Composable
import com.tkleisas.athina.speech.core.DeviceLocation
import com.tkleisas.athina.speech.core.PcmAudio

class PickedAudio(
    val name: String,
    val samples: FloatArray,
    val originalSampleRate: Int,
) {
    val durationSeconds: Double get() = samples.size / 16_000.0
}

/** Everything that necessarily differs between Android and the Linux desktop. */
interface SpeechPlatform {
    val displayName: String
    val defaultThreads: Int
    /** Android ships the compact int8 Supertonic weights; desktop prefers fp32. */
    val preferInt8Tts: Boolean

    /** Writable app data directory (settings, memory store). */
    fun dataDir(): String

    /** Where the app looks for the STT model, shown in the UI as a hint. */
    fun sttLocationHint(): String

    /** Existing default STT model path, or null if none is present. */
    fun suggestedSttModelPath(): String?

    /** Opens a file picker and returns the local path of the chosen GGUF (copying it on Android if needed). */
    suspend fun pickSttModelFile(): String?

    /** Opens a file picker for an on-device LLM GGUF; Android copies it into app storage. */
    suspend fun pickLlmModelFile(): String? = null

    /** Where the app looks for the Supertonic 3 TTS folder. */
    fun ttsLocationHint(): String

    /** Existing Supertonic 3 TTS model directory, or null if none is present. */
    fun suggestedTtsDir(): String?

    /** Opens a folder picker for a Supertonic 3 model; Android copies it into app storage. */
    suspend fun pickTtsDirectory(): String? = null

    /** Where the app looks for the on-device LLM GGUF (Qwen3.5-2B). */
    fun llmLocationHint(): String

    /** Existing on-device LLM GGUF, or null if none is present. */
    fun suggestedLlmModelPath(): String?

    /** All local GGUF files that can be selected for the on-device profile. */
    fun availableLlmModelPaths(): List<String> = listOfNotNull(suggestedLlmModelPath())

    /** Opens a file picker, decodes the chosen WAV and returns 16 kHz mono samples. */
    suspend fun pickAudioFile(): PickedAudio?

    fun startRecording(
        onLevel: (Float) -> Unit,
        onFinished: (FloatArray) -> Unit,
        onError: (String) -> Unit,
    )

    fun stopRecording()

    fun cancelRecording()

    /** Plays mono audio and suspends until playback ends or is stopped. */
    suspend fun playPcm(audio: PcmAudio)

    /** Interrupts the current [playPcm] call, if any. */
    fun stopPlayback()

    fun copyToClipboard(text: String): Boolean

    fun nowLabel(): String

    /** Posts a platform notification (Android notification shade; no-op on desktop). */
    fun notify(title: String, text: String) {}

    /** Requests notification permission if needed (Android 13+); safe no-op elsewhere. */
    fun ensureNotificationPermission() {}

    /** Whether approximate device location is available on this platform. */
    val supportsLocation: Boolean get() = false

    /** True when location access is already available without prompting. */
    fun hasLocationPermission(): Boolean = false

    /**
     * Returns the device's approximate location, prompting for permission on Android if
     * needed and waiting briefly for a fix. Returns null when unavailable or denied.
     */
    suspend fun currentLocation(): DeviceLocation? = null

    /** Shown under the Location context toggle when no location is cached yet. */
    fun locationHint(): String = "Location is not available on ${displayName}."

    /** Whether continuous wake-word listening is implemented on this platform. */
    val supportsWakeWord: Boolean get() = false

    /**
     * Opens the microphone for continuous wake-word listening. Calls [onSegment] with
     * completed speech utterances from the platform VAD and [onError] if capture fails.
     * [silenceMs] is the pause tolerance before an utterance ends; [maxSegmentMs] caps
     * the length of a single captured utterance. [stopWakeCapture] releases the mic.
     */
    fun startWakeCapture(
        onSegment: (PcmAudio) -> Unit,
        onError: (String) -> Unit,
        maxSegmentMs: Int = 20_000,
        silenceMs: Int = 1_200,
        padMs: Int = 300,
    ) {}

    /** Pauses capture, keeping any platform wake foreground service alive for a quick resume. */
    fun stopWakeCapture() {}

    /** Releases any platform resources tied to wake word (e.g. Android foreground service). */
    fun releaseWakeWord() { stopWakeCapture() }

    /** Requests microphone permission if needed; callback is invoked once with the result. */
    fun requestMicPermission(onResult: (Boolean) -> Unit) { onResult(true) }

    /** Platform callback when the user stops wake listening from a system notification. */
    fun setWakeWordStopCallback(callback: (() -> Unit)?) {}
}

@Composable
expect fun rememberSpeechPlatform(): SpeechPlatform
