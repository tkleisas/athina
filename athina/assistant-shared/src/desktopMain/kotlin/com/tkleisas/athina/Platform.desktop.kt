package com.tkleisas.athina

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.tkleisas.athina.speech.core.DeviceLocation
import com.tkleisas.athina.speech.core.PcmAudio
import com.tkleisas.athina.speech.core.StreamingSpeechSegmenter
import com.tkleisas.athina.speech.core.StreamingVadConfig
import com.tkleisas.athina.speech.core.WavCodec
import com.tkleisas.athina.speech.core.pcm16ToFloats
import com.tkleisas.athina.speech.tts.TtsFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
actual fun rememberSpeechPlatform(): SpeechPlatform = remember { DesktopSpeechPlatform() }

private data class RecordCallbacks(
    val onLevel: (Float) -> Unit,
    val onFinished: (FloatArray) -> Unit,
    val onError: (String) -> Unit,
)

private class DesktopSpeechPlatform : SpeechPlatform {
    override val displayName: String = "Linux"
    override val defaultThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
    override val preferInt8Tts: Boolean = false
    private var recorder: DesktopRecorder? = null
    private var playbackTask: DesktopPlaybackTask? = null
    private var wakeCapture: DesktopWakeCapture? = null

    private fun repoRoot(): File? {
        val explicit = System.getProperty("localspeech.repo.root") ?: System.getProperty("athina.repo.root")
        if (!explicit.isNullOrBlank()) return File(explicit)
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (dir != null && File(dir, "models/tts/supertonic-3").isDirectory) return dir
            dir = dir?.parentFile
        }
        return null
    }

    override fun dataDir(): String {
        val explicit = System.getProperty("athina.data.dir") ?: System.getenv("ATHINA_DATA_DIR")
        val dir = if (!explicit.isNullOrBlank()) File(explicit) else File(System.getProperty("user.home"), ".local/share/athina")
        dir.mkdirs()
        return dir.absolutePath
    }

    // ── STT model discovery ──

    private fun sttCandidateFiles(): List<File> {
        val names = listOf("cohere-nano-Q8_0.gguf", "cohere-nano-Q4_K_M.gguf")
        val roots = buildList {
            System.getenv("COHERE_MODEL")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("athina.stt.model")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("localspeech.model")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            repoRoot()?.let { root -> names.forEach { add(File(root, "models/cohere-nano/$it")) } }
            val cwd = File(System.getProperty("user.dir"))
            names.forEach { add(File(cwd, "models/cohere-nano/$it")) }
            names.forEach { add(File(cwd, "../models/cohere-nano/$it")) }
        }
        return roots
    }

    override fun sttLocationHint(): String =
        sttCandidateFiles().firstOrNull()?.absolutePath ?: "models/cohere-nano/cohere-nano-Q8_0.gguf"

    override fun suggestedSttModelPath(): String? = sttCandidateFiles().firstOrNull { it.isFile }?.absolutePath

    override suspend fun pickSttModelFile(): String? {
        val file = chooseFile(
            title = "Choose a Cohere GGUF model",
            description = "GGUF models (*.gguf)",
            extensions = listOf("gguf"),
            startDirectory = sttCandidateFiles().firstOrNull { it.isFile }?.parentFile,
        ) ?: return null
        return file.absolutePath
    }

    // ── TTS model discovery ──

    private fun ttsCandidateDirs(): List<File> {
        val root = repoRoot()
        val cwd = File(System.getProperty("user.dir"))
        val names = listOf("models/tts/supertonic-3", "models/tts/supertonic-3-int8", "models/tts/supertonic-3/onnx")
        return buildList {
            System.getenv("SUPERTONIC_DIR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("athina.tts.dir")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            root?.let { r -> names.forEach { add(File(r, it)) } }
            names.forEach { add(File(cwd, it)) }
            names.forEach { add(File(cwd, "../$it")) }
        }
    }

    override fun ttsLocationHint(): String =
        ttsCandidateDirs().firstOrNull()?.absolutePath ?: "models/tts/supertonic-3"

    override fun suggestedTtsDir(): String? =
        ttsCandidateDirs().firstOrNull { TtsFiles.isComplete(it) }?.absolutePath

    override suspend fun pickTtsDirectory(): String? {
        val start = ttsCandidateDirs().firstOrNull { TtsFiles.isComplete(it) }
            ?: ttsCandidateDirs().firstOrNull { it.isDirectory }
        val dir = chooseDirectory(title = "Choose a Supertonic 3 TTS folder", startDirectory = start)
            ?: return null
        if (!TtsFiles.isComplete(dir)) {
            error("Selected folder is not a complete Supertonic 3 model (needs ONNX models, tts.json, unicode_indexer.json and voice_styles).")
        }
        return dir.absolutePath
    }

    // ── LLM model discovery ──

    private fun llmCandidateFiles(): List<File> {
        val files = mutableListOf<File>()
        System.getenv("ATHINA_LLM_MODEL")?.takeIf { it.isNotBlank() }?.let { files += File(it) }
        System.getProperty("athina.llm.model")?.takeIf { it.isNotBlank() }?.let { files += File(it) }
        val roots = listOfNotNull(repoRoot(), File(System.getProperty("user.dir")), File(System.getProperty("user.dir")).parentFile)
        for (root in roots.distinct()) {
            val dir = File(root, "models/llm")
            dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.let { files += it }
        }
        return files
    }

    override fun llmLocationHint(): String =
        llmCandidateFiles().firstOrNull()?.absolutePath
            ?: File(repoRoot() ?: File("."), "models/llm/Qwen3.5-2B-Q4_K_M.gguf").path

    override fun suggestedLlmModelPath(): String? {
        // Explicit override wins (env or -Dathina.llm.model).
        System.getProperty("athina.llm.model")?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }?.let { return it.absolutePath }
        System.getenv("ATHINA_LLM_MODEL")?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }?.let { return it.absolutePath }
        val files = llmCandidateFiles().filter { it.isFile }.distinctBy { it.absolutePath }
        val preference = listOf("krikri", "gemma-4-e2b", "gemma-4", "gemma", "qwen")
        val preferred = preference.firstNotNullOfOrNull { key ->
            files.filter { it.name.contains(key, ignoreCase = true) }.maxByOrNull { it.length() }
        } ?: files.maxByOrNull { it.length() }
        return preferred?.absolutePath
    }

    override fun availableLlmModelPaths(): List<String> =
        llmCandidateFiles()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 50L * 1024 * 1024 }
            .distinctBy { it.absolutePath }
            .sortedBy { it.name.lowercase() }
            .map { it.absolutePath }

    override suspend fun pickLlmModelFile(): String? {
        val start = llmCandidateFiles().firstOrNull { it.isFile }?.parentFile
        val file = chooseFile(
            title = "Choose an on-device LLM GGUF model",
            description = "GGUF models (*.gguf)",
            extensions = listOf("gguf"),
            startDirectory = start,
        ) ?: return null
        if (!file.name.endsWith(".gguf", ignoreCase = true)) error("Selected file is not a .gguf model.")
        return file.absolutePath
    }

    // ── Audio input ──

    override suspend fun pickAudioFile(): PickedAudio? {
        val start = File(System.getProperty("localspeech.repo.root") ?: System.getProperty("athina.repo.root") ?: System.getProperty("user.dir"))
            .let { root -> File(root, "audio/eval_clean").takeIf { it.isDirectory } ?: root }
        val file = chooseFile(
            title = "Choose a WAV recording",
            description = "WAV audio (*.wav)",
            extensions = listOf("wav"),
            startDirectory = start,
        ) ?: return null
        return withContext(Dispatchers.IO) {
            val decoded = WavCodec.decode(file.readBytes(), file.name, targetSampleRateHz = 16_000)
            PickedAudio(decoded.name, decoded.audio.samples, decoded.sourceSampleRateHz)
        }
    }

    private suspend fun chooseFile(
        title: String,
        description: String,
        extensions: List<String>,
        startDirectory: File?,
    ): File? {
        val deferred = CompletableDeferred<File?>()
        SwingUtilities.invokeLater {
            try {
                val chooser = JFileChooser(startDirectory?.takeIf { it.isDirectory } ?: File(System.getProperty("user.home")))
                chooser.dialogTitle = title
                chooser.fileSelectionMode = JFileChooser.FILES_ONLY
                chooser.isMultiSelectionEnabled = false
                chooser.fileFilter = FileNameExtensionFilter(description, *extensions.toTypedArray())
                val result = chooser.showOpenDialog(null)
                deferred.complete(if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null)
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        return deferred.await()
    }

    private suspend fun chooseDirectory(title: String, startDirectory: File?): File? {
        val deferred = CompletableDeferred<File?>()
        SwingUtilities.invokeLater {
            try {
                val chooser = JFileChooser(startDirectory?.takeIf { it.isDirectory } ?: File(System.getProperty("user.home")))
                chooser.dialogTitle = title
                chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                chooser.isMultiSelectionEnabled = false
                val result = chooser.showOpenDialog(null)
                deferred.complete(if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null)
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        return deferred.await()
    }

    // ── Recording ──

    override fun startRecording(
        onLevel: (Float) -> Unit,
        onFinished: (FloatArray) -> Unit,
        onError: (String) -> Unit,
    ) {
        recorder?.cancel()
        val next = DesktopRecorder(onLevel, onFinished, onError)
        recorder = next
        next.start()
    }

    override fun stopRecording() {
        recorder?.stop()
    }

    override fun cancelRecording() {
        recorder?.cancel()
        recorder = null
    }

    // ── Continuous wake-word capture ──

    override val supportsWakeWord: Boolean = true

    override fun startWakeCapture(
        onSegment: (PcmAudio) -> Unit,
        onError: (String) -> Unit,
        maxSegmentMs: Int,
        silenceMs: Int,
        padMs: Int,
    ) {
        wakeCapture?.stop()
        val capture = DesktopWakeCapture(onSegment, onError, maxSegmentMs, silenceMs, padMs)
        wakeCapture = capture
        capture.start()
    }

    override fun stopWakeCapture() {
        wakeCapture?.stop()
        wakeCapture = null
    }

    // ── Playback ──

    override suspend fun playPcm(audio: PcmAudio) {
        if (audio.samples.isEmpty()) return
        val task = DesktopPlaybackTask()
        playbackTask?.cancel()
        playbackTask = task
        try {
            withContext(Dispatchers.IO) {
                val mono = audio.mono()
                val format = AudioFormat(mono.sampleRateHz.toFloat(), 16, 1, true, false)
                val info = DataLine.Info(SourceDataLine::class.java, format)
                if (!AudioSystem.isLineSupported(info)) {
                    error("No audio output line for ${mono.sampleRateHz} Hz mono PCM16.")
                }
                val line = AudioSystem.getLine(info) as SourceDataLine
                task.line = line
                line.open(format, maxOf(mono.sampleRateHz / 2, 8192))
                line.start()
                try {
                    val bytes = ByteArray(mono.samples.size * 2)
                    for (i in mono.samples.indices) {
                        val value = (mono.samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
                        bytes[i * 2] = (value and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
                    }
                    var offset = 0
                    while (offset < bytes.size && !task.cancelled) {
                        val count = minOf(4096, bytes.size - offset)
                        val written = line.write(bytes, offset, count)
                        if (written <= 0) break
                        offset += written
                    }
                    if (!task.cancelled) {
                        val expectedFrames = mono.samples.size.toLong()
                        val deadline = System.currentTimeMillis() + expectedFrames * 1000L / mono.sampleRateHz + 2500L
                        while (!task.cancelled && line.framePosition < expectedFrames && System.currentTimeMillis() < deadline) {
                            Thread.sleep(10)
                        }
                    }
                } finally {
                    runCatching { line.stop() }
                    runCatching { line.flush() }
                    runCatching { line.close() }
                }
            }
        } finally {
            if (playbackTask === task) playbackTask = null
        }
    }

    override fun stopPlayback() {
        playbackTask?.cancel()
    }

    override fun copyToClipboard(text: String): Boolean = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        true
    }.getOrDefault(false)

    override fun nowLabel(): String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    // ── Location ──

    private fun configuredLocationRaw(): String? =
        System.getProperty("athina.location")?.takeIf { it.isNotBlank() }
            ?: System.getenv("ATHINA_LOCATION")?.takeIf { it.isNotBlank() }

    override val supportsLocation: Boolean = true

    override fun hasLocationPermission(): Boolean = parseLocationSpec(configuredLocationRaw()) != null

    override fun locationHint(): String =
        "Set ATHINA_LOCATION=\"lat,lon,Place\" (or -Dathina.location=...) to provide desktop location context."

    override suspend fun currentLocation(): DeviceLocation? = parseLocationSpec(configuredLocationRaw())
}

private class DesktopWakeCapture(
    private val onSegment: (PcmAudio) -> Unit,
    private val onError: (String) -> Unit,
    private val maxSegmentMs: Int,
    private val silenceMs: Int,
    private val padMs: Int,
) {
    @Volatile
    private var running = true
    @Volatile
    private var cancelled = false
    @Volatile
    private var line: TargetDataLine? = null
    private var thread: Thread? = null

    fun start() {
        thread = Thread({
            try {
                val format = listOf(16_000f, 48_000f, 44_100f).firstNotNullOfOrNull { rate ->
                    val candidate = AudioFormat(rate, 16, 1, true, false)
                    val info = DataLine.Info(TargetDataLine::class.java, candidate)
                    if (AudioSystem.isLineSupported(info)) candidate else null
                } ?: error("No microphone capture line found (16 kHz / 48 kHz mono). Connect a microphone and try again.")
                val sampleRate = format.sampleRate.toInt()
                val info = DataLine.Info(TargetDataLine::class.java, format)
                val captureLine = AudioSystem.getLine(info) as TargetDataLine
                line = captureLine
                captureLine.open(format, maxOf(sampleRate / 5, 3_200))
                captureLine.start()
                val segmenter = StreamingSpeechSegmenter(
                    StreamingVadConfig(
                        sampleRateHz = sampleRate,
                        speechThresholdRms = 0.008f,
                        adaptiveThreshold = true,
                        minSpeechMs = 200,
                        minSilenceMs = silenceMs,
                        maxSegmentMs = maxSegmentMs,
                        padMs = padMs,
                    ),
                )
                val frameBytes = (sampleRate * 20 / 1000) * 2
                val buffer = ByteArray(frameBytes)
                while (running) {
                    val n = captureLine.read(buffer, 0, buffer.size)
                    if (n < 0) break
                    if (n == 0) continue
                    val floats = pcm16ToFloats(buffer, n)
                    val segments = segmenter.feed(floats)
                    if (!running || cancelled) break
                    for (segment in segments) {
                        val at16k = if (segment.sampleRateHz == 16_000) segment else segment.resample(16_000)
                        if (running && !cancelled) onSegment(at16k)
                    }
                }
                runCatching { captureLine.stop() }
                runCatching { captureLine.close() }
            } catch (t: Throwable) {
                runCatching { line?.stop() }
                runCatching { line?.close() }
                if (!cancelled) onError(t.message ?: "Microphone wake listener failed.")
            }
        }, "AthinaWakeCapture").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        cancelled = true
        running = false
        runCatching { line?.stop() }
        runCatching { line?.close() }
        val t = thread
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(700) }
        }
        thread = null
    }
}

private class DesktopPlaybackTask {
    @Volatile
    var cancelled: Boolean = false
    @Volatile
    var line: SourceDataLine? = null

    fun cancel() {
        cancelled = true
        runCatching { line?.stop() }
        runCatching { line?.flush() }
    }
}

private class DesktopRecorder(
    private val onLevel: (Float) -> Unit,
    private val onFinished: (FloatArray) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile
    private var running = true
    @Volatile
    private var cancelled = false
    private var thread: Thread? = null

    fun start() {
        thread = Thread({
            var line: TargetDataLine? = null
            try {
                val format = listOf(16_000f, 48_000f, 44_100f).firstNotNullOfOrNull { rate ->
                    val candidate = AudioFormat(rate, 16, 1, true, false)
                    val info = DataLine.Info(TargetDataLine::class.java, candidate)
                    if (AudioSystem.isLineSupported(info)) candidate else null
                } ?: error("No microphone capture line found (16 kHz / 48 kHz mono). Connect a microphone and try again.")

                val info = DataLine.Info(TargetDataLine::class.java, format)
                line = (AudioSystem.getLine(info) as TargetDataLine).apply {
                    open(format, 16_000)
                    start()
                }
                val sampleRate = format.sampleRate.toInt()
                val buffer = ByteArray(3_200)
                val out = ByteArrayOutputStream(sampleRate * 2 * 8)
                while (running) {
                    val n = line.read(buffer, 0, buffer.size)
                    if (n > 0) {
                        out.write(buffer, 0, n)
                        if (!cancelled) onLevel(levelFromPcm16(buffer, n))
                    } else if (n < 0) {
                        break
                    }
                }
                runCatching { line.stop() }
                runCatching { line.close() }
                if (!cancelled) {
                    val bytes = out.toByteArray()
                    val captured = pcm16ToFloats(bytes, bytes.size)
                    val samples = if (sampleRate == 16_000) captured else com.tkleisas.athina.speech.core.Resampler.resample(captured, sampleRate, 16_000)
                    onFinished(samples)
                }
            } catch (t: Throwable) {
                runCatching { line?.stop() }
                runCatching { line?.close() }
                if (!cancelled) onError(t.message ?: "Microphone error.")
            }
        }, "AthinaRecorder").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
    }

    fun cancel() {
        cancelled = true
        running = false
    }

    private fun levelFromPcm16(bytes: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples == 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            val v = (lo or (hi shl 8)).toShort() / 32768.0
            sum += v * v
        }
        return (sqrt(sum / samples) * 6.0).toFloat().coerceIn(0f, 1f)
    }
}
