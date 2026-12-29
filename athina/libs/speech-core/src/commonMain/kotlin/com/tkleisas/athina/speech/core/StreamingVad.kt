package com.tkleisas.athina.speech.core

import kotlin.math.max
import kotlin.math.sqrt

/** Configuration for the incremental energy VAD used by continuous listening. */
data class StreamingVadConfig(
    val sampleRateHz: Int = 16_000,
    val frameMs: Int = 20,
    /** Minimum RMS threshold; with adaptive thresholding this is a floor. */
    val speechThresholdRms: Float = 0.008f,
    val adaptiveThreshold: Boolean = true,
    val minSpeechMs: Int = 200,
    val minSilenceMs: Int = 550,
    val maxSegmentMs: Int = 12_000,
    val padMs: Int = 240,
)

/**
 * Incremental energy VAD that turns a continuous microphone stream into utterances.
 *
 * Feed arbitrary-sized mono float chunks to [feed]; completed [PcmAudio] segments are
 * returned as soon as a speech region ends with enough silence (or hits the maximum
 * duration). A short pre-roll buffer keeps the onset of each phrase. With
 * [StreamingVadConfig.adaptiveThreshold] the threshold follows the background noise floor.
 *
 * Not thread-safe: call [feed] from one capture thread and call [reset] when pausing.
 */
class StreamingSpeechSegmenter(val config: StreamingVadConfig = StreamingVadConfig()) {
    private val frameSamples = (config.sampleRateHz * config.frameMs / 1000).coerceAtLeast(1)
    private val minSpeechFrames = (config.minSpeechMs / config.frameMs).coerceAtLeast(1)
    private val minSilenceFrames = (config.minSilenceMs / config.frameMs).coerceAtLeast(1)
    private val maxFrames = (config.maxSegmentMs / config.frameMs).coerceAtLeast(1)
    private val padFrames = (config.padMs / config.frameMs).coerceAtLeast(0)

    private var frameBuffer = FloatArray(frameSamples)
    private var frameFill = 0

    private val ringSize = max(1, padFrames)
    private val ring = Array(ringSize) { FloatArray(frameSamples) }
    private var ringCount = 0
    private var ringWrite = 0

    private var inSpeech = false
    private var noiseFloor = 0.0025f
    private val frames = ArrayList<FloatArray>(maxFrames.coerceAtMost(64))
    private var speechStartIndex = -1
    private var lastVoiceIndex = -1
    private var silentRun = 0

    /** Clear buffered audio and VAD state (e.g. when the user pauses listening). */
    fun reset() {
        frameFill = 0
        ringCount = 0
        ringWrite = 0
        inSpeech = false
        frames.clear()
        speechStartIndex = -1
        lastVoiceIndex = -1
        silentRun = 0
        noiseFloor = 0.0025f
    }

    /**
     * Feed mono PCM samples (values -1..1) at [StreamingVadConfig.sampleRateHz].
     * Returns zero or more completed speech segments.
     */
    fun feed(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<PcmAudio> {
        if (length <= 0) return emptyList()
        val end = (offset + length).coerceAtMost(samples.size)
        var pos = offset.coerceAtLeast(0)
        if (pos >= end) return emptyList()
        var completed: MutableList<PcmAudio>? = null
        while (pos < end) {
            val take = minOf(frameSamples - frameFill, end - pos)
            System.arraycopy(samples, pos, frameBuffer, frameFill, take)
            frameFill += take
            pos += take
            if (frameFill == frameSamples) {
                val segment = processFrame(frameBuffer)
                frameFill = 0
                if (segment != null) {
                    if (completed == null) completed = mutableListOf()
                    completed += segment
                }
            }
        }
        return completed ?: emptyList()
    }

    private fun currentThreshold(): Float {
        if (!config.adaptiveThreshold) return config.speechThresholdRms
        return max(config.speechThresholdRms, noiseFloor * 3.0f).coerceAtMost(0.06f)
    }

    private fun processFrame(frame: FloatArray): PcmAudio? {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s.toDouble()
        val rms = sqrt(sum / frame.size).toFloat()
        val threshold = currentThreshold()
        val voice = rms >= threshold

        if (!inSpeech) {
            if (!voice) {
                noiseFloor = (noiseFloor * 0.97f + rms * 0.03f).coerceIn(0.001f, 0.03f)
                ring[ringWrite] = frame.copyOf()
                ringWrite = (ringWrite + 1) % ringSize
                ringCount = minOf(ringCount + 1, ringSize)
                return null
            }
            inSpeech = true
            frames.clear()
            val preRoll = minOf(ringCount, padFrames)
            val firstRing = (ringWrite - preRoll + ringSize) % ringSize
            repeat(preRoll) { i -> frames.add(ring[(firstRing + i) % ringSize].copyOf()) }
            ringCount = 0
            ringWrite = 0
            speechStartIndex = frames.size
            frames.add(frame.copyOf())
            lastVoiceIndex = frames.size - 1
            silentRun = 0
            return null
        }

        frames.add(frame.copyOf())
        if (voice) {
            lastVoiceIndex = frames.size - 1
            silentRun = 0
        } else {
            silentRun++
        }
        val maxReached = frames.size >= maxFrames
        val silenceReached = silentRun >= minSilenceFrames
        if (!maxReached && !silenceReached) return null

        val endExclusive = if (maxReached) {
            frames.size
        } else {
            minOf(frames.size, lastVoiceIndex + 1 + padFrames)
        }
        var result: PcmAudio? = null
        if (speechStartIndex >= 0 && lastVoiceIndex >= speechStartIndex) {
            val speechSpan = lastVoiceIndex - speechStartIndex + 1
            if (speechSpan >= minSpeechFrames) {
                val out = FloatArray(endExclusive * frameSamples)
                for (i in 0 until endExclusive) {
                    System.arraycopy(frames[i], 0, out, i * frameSamples, frameSamples)
                }
                result = PcmAudio(out, config.sampleRateHz, 1)
            }
        }
        inSpeech = false
        frames.clear()
        speechStartIndex = -1
        lastVoiceIndex = -1
        silentRun = 0
        ringCount = 0
        ringWrite = 0
        return result
    }
}
