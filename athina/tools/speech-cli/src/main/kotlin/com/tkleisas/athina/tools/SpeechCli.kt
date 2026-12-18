package com.tkleisas.athina.tools

import com.tkleisas.athina.speech.core.PcmAudio
import com.tkleisas.athina.speech.core.SpeechLanguages
import com.tkleisas.athina.speech.core.TtsRequest
import com.tkleisas.athina.speech.core.TranscribeOptions
import com.tkleisas.athina.speech.core.WavCodec
import com.tkleisas.athina.speech.stt.CohereSpeechRecognizer
import com.tkleisas.athina.speech.tts.SupertonicSynthesizer
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * Command-line front-end for Athina's reusable speech libraries:
 *   speech-cli voices <ttsDir>
 *   speech-cli speak <ttsDir> <out.wav> <text...> [--voice F2] [--lang en] [--speed 1.0]
 *   speech-cli transcribe <sttModel.gguf> <audio.wav> [--lang el] [--clean]
 */
fun main(args: Array<String>) = runBlocking {
    if (args.isEmpty()) usage()
    when (args[0]) {
        "voices" -> voices(args.drop(1))
        "speak" -> speak(args.drop(1))
        "transcribe" -> transcribe(args.drop(1))
        else -> usage()
    }
}

private fun usage(): Nothing {
    System.err.println(
        """
        Usage:
          speech-cli voices <ttsModelDir>
          speech-cli speak <ttsModelDir> <out.wav> <text...> [--voice F2] [--lang en] [--speed 1.0]
          speech-cli transcribe <sttModel.gguf> <audio.wav> [--lang el] [--clean]
        """.trimIndent(),
    )
    exitProcess(2)
}

private fun voices(args: List<String>) {
    if (args.isEmpty()) usage()
    val dir = File(args[0])
    val synth = SupertonicSynthesizer(dir, preferInt8 = detectInt8(dir), threads = defaultThreads())
    try {
        println("Supertonic 3 TTS loaded from ${dir.absolutePath}")
        println("Sample rate: ${synth.sampleRateHz} Hz")
        println("Voices: " + synth.voices.joinToString(", ") { "${it.id} (${it.gender})" })
    } finally {
        synth.close()
    }
}

private suspend fun speak(args: List<String>) {
    if (args.size < 3) usage()
    val dir = File(args[0])
    val out = File(args[1])
    val textParts = mutableListOf<String>()
    var voice = "F2"
    var lang = "en"
    var speed = 1.0f
    var i = 2
    while (i < args.size) {
        when (args[i]) {
            "--voice" -> voice = args.getOrNull(++i) ?: usage()
            "--lang" -> lang = args.getOrNull(++i) ?: usage()
            "--speed" -> speed = (args.getOrNull(++i) ?: usage()).toFloat()
            else -> textParts += args[i]
        }
        i++
    }
    val text = textParts.joinToString(" ")
    if (text.isBlank()) usage()
    if (lang == "auto") lang = SpeechLanguages.detect(text)
    val synth = SupertonicSynthesizer(dir, preferInt8 = detectInt8(dir), threads = defaultThreads())
    try {
        val mark = TimeSource.Monotonic.markNow()
        val audio = synth.synthesize(TtsRequest(text = text, language = lang, voice = voice, speed = speed))
        val elapsedMs = mark.elapsedNow().inWholeMilliseconds
        out.parentFile?.mkdirs()
        out.writeBytes(WavCodec.encode(audio))
        println(
            "Synthesized ${"%.2f".format(audio.durationSeconds)} s (voice=$voice, lang=$lang) in ${elapsedMs} ms " +
                "(${"%.2f".format(elapsedMs / 1000.0 / audio.durationSeconds)}x real time) -> ${out.absolutePath}",
        )
    } finally {
        synth.close()
    }
}

private suspend fun transcribe(args: List<String>) {
    if (args.size < 2) usage()
    val model = File(args[0])
    val wav = File(args[1])
    var lang: String? = null
    var clean = false
    var i = 2
    while (i < args.size) {
        when (args[i]) {
            "--lang" -> lang = args.getOrNull(++i) ?: usage()
            "--clean" -> clean = true
            else -> usage()
        }
        i++
    }
    val decoded = WavCodec.decode(wav.readBytes(), wav.name, targetSampleRateHz = 16_000)
    val recognizer = CohereSpeechRecognizer(model.absolutePath, threads = defaultThreads())
    try {
        val mark = TimeSource.Monotonic.markNow()
        val result = recognizer.transcribe(decoded.audio, TranscribeOptions(language = lang, clean = clean))
        val elapsed = mark.elapsedNow().inWholeMilliseconds
        println(result.text)
        println(
            "language=${result.language} audio=${"%.2f".format(decoded.audio.durationSeconds)} s " +
                "elapsed=${elapsed} ms (${"%.1f".format(decoded.audio.durationSeconds * 1000.0 / elapsed)}x real time)",
        )
    } finally {
        recognizer.close()
    }
}

private fun detectInt8(dir: File): Boolean {
    val hasInt8 = dir.listFiles { f -> f.isFile && f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true
    val hasFp = dir.listFiles { f -> f.isFile && f.name.endsWith(".onnx") && !f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true
    if (hasInt8 && !hasFp) return true
    val onnxDir = File(dir, "onnx")
    val hasInt8Sub = onnxDir.listFiles { f -> f.isFile && f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true
    val hasFpSub = onnxDir.listFiles { f -> f.isFile && f.name.endsWith(".onnx") && !f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true
    return hasInt8Sub && !hasFpSub
}

private fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
