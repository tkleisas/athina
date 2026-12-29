package com.tkleisas.athina.speech.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingVadTest {
    private fun tone(ms: Int, amplitude: Float, rate: Int = 16_000, freq: Double = 220.0): FloatArray {
        val n = rate * ms / 1000
        return FloatArray(n) { i -> (amplitude * kotlin.math.sin(2.0 * kotlin.math.PI * freq * i / rate)).toFloat() }
    }

    private fun silence(ms: Int, rate: Int = 16_000): FloatArray = FloatArray(rate * ms / 1000)

    private fun config() = StreamingVadConfig(
        sampleRateHz = 16_000,
        frameMs = 20,
        speechThresholdRms = 0.01f,
        adaptiveThreshold = false,
        minSpeechMs = 200,
        minSilenceMs = 400,
        maxSegmentMs = 3_000,
        padMs = 200,
    )

    @Test
    fun segmentsSpeechWithPreRollAndHangover() {
        val vad = StreamingSpeechSegmenter(config())
        val segments = mutableListOf<PcmAudio>()
        segments += vad.feed(silence(400))
        segments += vad.feed(tone(600, 0.08f))
        segments += vad.feed(silence(300)) // not enough silence yet
        assertTrue(segments.isEmpty(), "should not emit before silence hangover")
        segments += vad.feed(silence(200))
        assertEquals(1, segments.size)
        val seg = segments.single()
        assertEquals(16_000, seg.sampleRateHz)
        // 200ms pre-roll + 600ms speech + 200ms trailing pad (silence hangover is 400ms)
        assertEquals(1_000.0, seg.durationSeconds * 1000, absoluteTolerance = 40.0)
    }

    @Test
    fun ignoresShortBlipsAndKeepsTwoUtterancesSeparate() {
        val vad = StreamingSpeechSegmenter(config())
        val out = mutableListOf<PcmAudio>()
        out += vad.feed(silence(200))
        out += vad.feed(tone(100, 0.08f)) // shorter than minSpeechMs
        out += vad.feed(silence(600))
        assertTrue(out.isEmpty(), "short blip should be ignored")

        out += vad.feed(tone(400, 0.06f))
        out += vad.feed(silence(500))
        out += vad.feed(tone(500, 0.07f))
        out += vad.feed(silence(500))
        assertEquals(2, out.size)
        assertTrue(out[0].durationSeconds > 0.35, "first segment too short: ${out[0].durationSeconds}")
        assertTrue(out[1].durationSeconds > 0.45, "second segment too short: ${out[1].durationSeconds}")
    }

    @Test
    fun handlesArbitraryChunkBoundaries() {
        val vad = StreamingSpeechSegmenter(config())
        val out = mutableListOf<PcmAudio>()
        val all = silence(200) + tone(500, 0.07f) + silence(500)
        var pos = 0
        val chunkSizes = intArrayOf(37, 113, 129, 511, 73)
        var ci = 0
        while (pos < all.size) {
            val n = minOf(chunkSizes[ci % chunkSizes.size], all.size - pos)
            out += vad.feed(all, pos, n)
            pos += n
            ci++
        }
        assertEquals(1, out.size)
    }

    @Test
    fun splitsContinuousSpeechAtMaxSegmentDuration() {
        val config = config().copy(maxSegmentMs = 1_000, minSilenceMs = 5_000)
        val vad = StreamingSpeechSegmenter(config)
        val out = mutableListOf<PcmAudio>()
        out += vad.feed(tone(2_600, 0.08f))
        // max reached after 1000ms; remaining audio starts a new segment
        assertTrue(out.size >= 2, "expected at least 2 max-length segments, got ${out.size}")
        assertTrue(out[0].durationSeconds in 0.98..1.02, "unexpected first segment ${out[0].durationSeconds}")
    }

    @Test
    fun resetClearsInProgressSpeech() {
        val vad = StreamingSpeechSegmenter(config())
        assertTrue(vad.feed(tone(300, 0.08f)).isEmpty())
        vad.reset()
        assertTrue(vad.feed(silence(600)).isEmpty())
        assertEquals(1, vad.feed(tone(400, 0.08f) + silence(500)).size)
    }
}
