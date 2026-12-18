package com.tkleisas.athina.tools

import com.tkleisas.athina.agent.AgentRuntime
import com.tkleisas.athina.agent.BuiltinTools
import com.tkleisas.athina.agent.MemoryStore
import com.tkleisas.athina.agent.ToolRegistry
import com.tkleisas.athina.llm.llamacpp.LlamaCppBackend
import com.tkleisas.athina.speech.core.EnergyVad
import com.tkleisas.athina.speech.core.G711
import com.tkleisas.athina.speech.core.PcmAudio
import com.tkleisas.athina.speech.core.SpeechLanguages
import com.tkleisas.athina.speech.core.TranscribeOptions
import com.tkleisas.athina.speech.core.TtsRequest
import com.tkleisas.athina.speech.core.VadConfig
import com.tkleisas.athina.speech.core.WavCodec
import com.tkleisas.athina.speech.stt.CohereSpeechRecognizer
import com.tkleisas.athina.speech.tts.SupertonicSynthesizer
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * Reference IVR-style pipeline built only from Athina's reusable libraries:
 *
 *   WAV or raw 8 kHz μ-law audio -> VAD -> Cohere STT -> tool-calling agent (llama.cpp optional)
 *     -> Supertonic TTS -> 16 kHz PCM WAV + 8 kHz G.711 μ-law (telephony payload)
 *
 * Examples:
 *   ivr-demo --audio audio/eval_clean/el/000.wav --stt models/cohere-nano/cohere-nano-Q8_0.gguf \
 *            --tts models/tts/supertonic-3 --llm models/llm/Qwen3.5-2B-Q4_K_M.gguf --lang el --out /tmp/opencode/ivr-out
 *   ivr-demo --text "What time is it?" --tts models/tts/supertonic-3 --llm models/llm/Qwen3.5-2B-Q4_K_M.gguf --out /tmp/opencode/ivr-out
 */
fun main(args: Array<String>) = runBlocking {
    var audioPath: String? = null
    var sttModel: String? = null
    var ttsDir: String? = null
    var llmModel: String? = null
    var text: String? = null
    var voice = "F2"
    var lang: String? = null
    var outDir = File("/tmp/opencode/ivr-out")
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--audio" -> audioPath = args.getOrNull(++i)
            "--stt" -> sttModel = args.getOrNull(++i)
            "--tts" -> ttsDir = args.getOrNull(++i)
            "--llm" -> llmModel = args.getOrNull(++i)
            "--text" -> text = args.getOrNull(++i)
            "--voice" -> voice = args.getOrNull(++i) ?: voice
            "--lang" -> lang = args.getOrNull(++i)
            "--out" -> outDir = File(args.getOrNull(++i) ?: outDir.path)
            else -> {
                System.err.println("Unknown argument: ${args[i]}")
                exitProcess(2)
            }
        }
        i++
    }
    if (audioPath == null && text == null) {
        System.err.println("Provide --audio <file.wav|file.ulaw> and/or --text <utterance>.")
        exitProcess(2)
    }
    outDir.mkdirs()
    println("=== Athina IVR demo ===")

    // 1. Ingest audio: WAV (any PCM rate) or raw 8 kHz μ-law telephony payload.
    val utterances: List<String> = if (audioPath != null) {
        val file = File(audioPath)
        val audio16k: PcmAudio = if (file.name.endsWith(".ulaw", ignoreCase = true)) {
            val pcm8k = PcmAudio(G711.decodeMuLaw(file.readBytes()), 8_000, 1)
            println("Loaded ${file.name}: raw 8 kHz μ-law, ${"%.2f".format(pcm8k.durationSeconds)} s")
            pcm8k.resample(16_000)
        } else {
            val decoded = WavCodec.decode(file.readBytes(), file.name, targetSampleRateHz = 16_000)
            println("Loaded ${file.name}: ${decoded.sourceSampleRateHz} Hz -> 16 kHz mono, ${"%.2f".format(decoded.audio.durationSeconds)} s")
            decoded.audio
        }
        val segments = EnergyVad.segment(audio16k, VadConfig(minSilenceMs = 350))
        println("VAD found ${segments.size} utterance(s): " + segments.joinToString { "${"%.2f".format(it.durationSeconds)}s" })
        if (sttModel != null && segments.isNotEmpty()) {
            val recognizer = CohereSpeechRecognizer(sttModel, threads = threads(4))
            try {
                segments.take(3).mapIndexed { index, segment ->
                    val mark = TimeSource.Monotonic.markNow()
                    val result = recognizer.transcribe(segment, TranscribeOptions(language = lang))
                    val elapsed = mark.elapsedNow().inWholeMilliseconds
                    println(
                        "[STT ${index + 1}] \"${result.text}\" (lang=${result.language}, ${"%.2f".format(segment.durationSeconds)} s audio, " +
                            "$elapsed ms, ${"%.1f".format(segment.durationSeconds * 1000.0 / elapsed)}x RT)",
                    )
                    result.text
                }.filter { it.isNotBlank() }
            } finally {
                recognizer.close()
            }
        } else if (segments.isNotEmpty()) {
            println("No --stt model supplied: skipping recognition.")
            emptyList()
        } else emptyList()
    } else emptyList()

    val prompts = if (!text.isNullOrBlank()) listOf(text) else utterances
    if (prompts.isEmpty()) {
        println("Nothing to answer.")
        return@runBlocking
    }

    // 2. Optional llama.cpp agent (tools: date/time + long-term memory).
    val localLlm = llmModel?.let { LlamaCppBackend(File(it).absolutePath, threads = threads(4), contextSize = 4096, maxTokens = 384, temperature = 0.3f) }
    val memory = MemoryStore(File(outDir, "memory.json"))
    val tools = ToolRegistry(BuiltinTools.create(memory))
    val runtime = localLlm?.let { AgentRuntime(it, tools, maxIterations = 4, maxTokens = 384, temperature = 0.3f) }

    // 3. TTS + telephony (8 kHz μ-law) output.
    val synth = ttsDir?.let { SupertonicSynthesizer(File(it), preferInt8 = detectInt8(File(it)), threads = threads(8)) }
    try {
        prompts.forEachIndexed { index, prompt ->
            val promptLang = SpeechLanguages.detect(prompt)
            println("\n--- Turn ${index + 1} (${if (promptLang == "el") "Greek" else "English"}) ---")
            println("Caller: $prompt")
            val reply: String
            if (runtime != null) {
                val mark = TimeSource.Monotonic.markNow()
                val result = runtime.run(
                    model = "Qwen3.5-2B (on-device)",
                    systemPrompt = "You are Athina, a concise IVR voice assistant. Reply in the caller's language in one short sentence.",
                    history = emptyList(),
                    userText = prompt,
                ) { event ->
                    when (event) {
                        is com.tkleisas.athina.agent.AgentEvent.Thinking ->
                            println("  [agent] thinking (step ${event.iteration + 1})…")
                        is com.tkleisas.athina.agent.AgentEvent.ToolStarted -> println("  [agent] tool: ${event.title}")
                        is com.tkleisas.athina.agent.AgentEvent.ToolFinished ->
                            println("  [agent] tool done: ${event.summary} (${event.elapsedMs} ms)")
                        else -> Unit
                    }
                }
                val elapsed = mark.elapsedNow().inWholeMilliseconds
                reply = result.finalText
                println("Athina: $reply  [LLM ${elapsed} ms]")
            } else {
                reply = prompt
                println("Athina (echo, no --llm): $reply")
            }
            if (synth != null) {
                val replyLang = SpeechLanguages.detect(reply).let { if (it == "en" && promptLang == "el") "el" else it }
                val mark = TimeSource.Monotonic.markNow()
                val pcm = synth.synthesize(TtsRequest(text = reply, language = replyLang, voice = voice, speed = 1.0f))
                val synthMs = mark.elapsedNow().inWholeMilliseconds
                val wavOut = File(outDir, "ivr-reply-${index + 1}.wav")
                wavOut.writeBytes(WavCodec.encode(pcm))
                // Telephony leg: resample 44.1 kHz -> 8 kHz, G.711 μ-law.
                val pcm8k = pcm.resample(8_000)
                val ulaw = G711.encodeMuLaw(pcm8k.samples)
                val ulawOut = File(outDir, "ivr-reply-${index + 1}.ulaw")
                ulawOut.writeBytes(ulaw)
                println(
                    "  [TTS] ${"%.2f".format(pcm.durationSeconds)} s @ ${synth.sampleRateHz} Hz in $synthMs ms -> ${wavOut.name}; " +
                        "8 kHz μ-law ${ulaw.size} bytes -> ${ulawOut.name}",
                )
                println("  [Telephony] ${"%.2f".format(pcm8k.durationSeconds)} s @ 8 kHz, G.711 μ-law ready for RTP/SIP/WebSocket media")
            }
        }
    } finally {
        synth?.close()
        localLlm?.close()
    }
    println("\nOutputs in ${outDir.absolutePath}")
}

private fun detectInt8(dir: File): Boolean {
    val hasInt8 = (listOf(dir, File(dir, "onnx")).any { d -> d.listFiles { f -> f.isFile && f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true })
    val hasFp = (listOf(dir, File(dir, "onnx")).any { d -> d.listFiles { f -> f.isFile && f.name.endsWith(".onnx") && !f.name.endsWith(".int8.onnx") }?.isNotEmpty() == true })
    return hasInt8 && !hasFp
}

private fun threads(cap: Int): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, cap)
