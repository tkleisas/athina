package com.tkleisas.athina

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.tkleisas.athina.speech.core.DeviceLocation
import com.tkleisas.athina.speech.core.PcmAudio
import com.tkleisas.athina.speech.core.StreamingSpeechSegmenter
import com.tkleisas.athina.speech.core.StreamingVadConfig
import com.tkleisas.athina.speech.core.WavCodec
import com.tkleisas.athina.speech.core.pcm16ToFloats
import com.tkleisas.athina.speech.tts.TtsFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
actual fun rememberSpeechPlatform(): SpeechPlatform {
    val context = LocalContext.current.applicationContext
    val platform = remember(context) { AndroidSpeechPlatform(context) }

    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        platform.onAudioPicked(uri)
    }
    val modelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        platform.onModelPicked(uri)
    }
    val llmLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        platform.onLlmModelPicked(uri)
    }
    val ttsDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        platform.onTtsDirPicked(uri)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        platform.onMicPermission(granted)
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        platform.onNotificationPermission(granted)
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        platform.onLocationPermission(result)
    }

    DisposableEffect(platform, audioLauncher, modelLauncher, llmLauncher, ttsDirLauncher, permissionLauncher, notificationLauncher, locationLauncher) {
        platform.attachLaunchers(
            audioLauncher,
            modelLauncher,
            llmLauncher,
            ttsDirLauncher,
            permissionLauncher,
            notificationLauncher,
            locationLauncher,
        )
        onDispose { platform.detach() }
    }
    return platform
}

private data class RecordCallbacks(
    val onLevel: (Float) -> Unit,
    val onFinished: (FloatArray) -> Unit,
    val onError: (String) -> Unit,
)

private class AndroidSpeechPlatform(private val context: Context) : SpeechPlatform {
    override val displayName: String = "Android"
    override val defaultThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    override val preferInt8Tts: Boolean = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val externalFilesRoot: File = context.getExternalFilesDir(null) ?: context.filesDir
    private val externalModelsDir: File = File(externalFilesRoot, "models")
    private val internalModelsDir: File = File(context.filesDir, "models")

    private var audioLauncher: ActivityResultLauncher<Array<String>>? = null
    private var modelLauncher: ActivityResultLauncher<Array<String>>? = null
    private var llmLauncher: ActivityResultLauncher<Array<String>>? = null
    private var ttsDirLauncher: ActivityResultLauncher<Uri?>? = null
    private var permissionLauncher: ActivityResultLauncher<String>? = null
    private var notificationLauncher: ActivityResultLauncher<String>? = null
    private var locationLauncher: ActivityResultLauncher<Array<String>>? = null

    private var pendingAudio: CompletableDeferred<PickedAudio?>? = null
    private var pendingModel: CompletableDeferred<String?>? = null
    private var pendingLlm: CompletableDeferred<String?>? = null
    private var pendingTtsDir: CompletableDeferred<String?>? = null
    private var pendingRecord: RecordCallbacks? = null
    private var pendingMicPermission: ((Boolean) -> Unit)? = null
    private var recorder: AndroidRecorder? = null
    private var wakeCapture: AndroidWakeCapture? = null
    private var wakeServiceStarted = false
    private var wakeStopCallback: (() -> Unit)? = null
    private var playbackTask: AndroidPlaybackTask? = null
    private var pendingNotification: Pair<String, String>? = null
    private var notificationRequestInFlight = false
    private var pendingLocationPermission: CompletableDeferred<Boolean>? = null

    fun attachLaunchers(
        audio: ActivityResultLauncher<Array<String>>,
        model: ActivityResultLauncher<Array<String>>,
        llm: ActivityResultLauncher<Array<String>>,
        ttsDir: ActivityResultLauncher<Uri?>,
        permission: ActivityResultLauncher<String>,
        notifications: ActivityResultLauncher<String>,
        location: ActivityResultLauncher<Array<String>>,
    ) {
        audioLauncher = audio
        modelLauncher = model
        llmLauncher = llm
        ttsDirLauncher = ttsDir
        permissionLauncher = permission
        notificationLauncher = notifications
        locationLauncher = location
    }

    fun detach() {
        recorder?.cancel()
        recorder = null
        pendingRecord = null
        pendingMicPermission = null
        wakeCapture?.stop()
        wakeCapture = null
        if (wakeServiceStarted) {
            runCatching { WakeWordService.stop(context) }
            wakeServiceStarted = false
        }
        pendingAudio?.complete(null)
        pendingAudio = null
        pendingModel?.complete(null)
        pendingModel = null
        pendingLlm?.complete(null)
        pendingLlm = null
        pendingTtsDir?.complete(null)
        pendingTtsDir = null
        pendingLocationPermission?.complete(false)
        pendingLocationPermission = null
        audioLauncher = null
        modelLauncher = null
        llmLauncher = null
        ttsDirLauncher = null
        permissionLauncher = null
        notificationLauncher = null
        locationLauncher = null
    }

    override fun dataDir(): String = context.filesDir.absolutePath

    // ── STT model discovery ──

    override fun sttLocationHint(): String = "Android/data/${context.packageName}/files/models/"

    override fun suggestedSttModelPath(): String? {
        val dirs = listOf(externalModelsDir, internalModelsDir)
        for (dir in dirs) {
            val candidate = dir.listFiles { file ->
                file.isFile && file.name.endsWith(".gguf", ignoreCase = true) && file.length() > 10L * 1024 * 1024
            }?.maxByOrNull { it.length() }
            if (candidate != null) return candidate.absolutePath
        }
        return null
    }

    override suspend fun pickSttModelFile(): String? {
        val deferred = CompletableDeferred<String?>()
        pendingModel?.complete(null)
        pendingModel = deferred
        val launcher = modelLauncher
        if (launcher == null) {
            deferred.completeExceptionally(IllegalStateException("File picker is not ready yet."))
        } else {
            launcher.launch(arrayOf("*/*"))
        }
        return deferred.await()
    }

    fun onModelPicked(uri: Uri?) {
        val deferred = pendingModel ?: return
        pendingModel = null
        if (uri == null) {
            deferred.complete(null)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rawName = displayName(uri)
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .let { if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf" }
                    internalModelsDir.mkdirs()
                    val target = File(internalModelsDir, safeName)
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Could not open the selected file.")
                    input.use { source ->
                        target.outputStream().use { sink -> source.copyTo(sink, bufferSize = 1024 * 1024) }
                    }
                    target.absolutePath
                }
            }
            result.onSuccess { deferred.complete(it) }.onFailure { deferred.completeExceptionally(it) }
        }
    }

    override suspend fun pickLlmModelFile(): String? {
        val deferred = CompletableDeferred<String?>()
        pendingLlm?.complete(null)
        pendingLlm = deferred
        val launcher = llmLauncher
        if (launcher == null) {
            deferred.completeExceptionally(IllegalStateException("File picker is not ready yet."))
        } else {
            launcher.launch(arrayOf("*/*"))
        }
        return deferred.await()
    }

    fun onLlmModelPicked(uri: Uri?) {
        val deferred = pendingLlm ?: return
        pendingLlm = null
        if (uri == null) {
            deferred.complete(null)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rawName = displayName(uri)
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .let { if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf" }
                    val dir = File(context.filesDir, "llm").apply { mkdirs() }
                    val target = File(dir, safeName)
                    val temp = File(dir, ".$safeName.part")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Could not open the selected file.")
                    input.use { source ->
                        temp.outputStream().use { sink -> source.copyTo(sink, bufferSize = 1024 * 1024) }
                    }
                    if (temp.length() <= 0L) {
                        temp.delete()
                        error("The selected LLM file is empty.")
                    }
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    target.absolutePath
                }
            }
            result.onSuccess { deferred.complete(it) }.onFailure { deferred.completeExceptionally(it) }
        }
    }

    // ── TTS model discovery ──

    private fun ttsCandidateDirs(): List<File> = listOf(
        File(context.filesDir, "tts/supertonic-3"),
        File(context.filesDir, "tts"),
        File(context.filesDir, "models/tts/supertonic-3"),
        File(externalFilesRoot, "tts/supertonic-3"),
        File(externalFilesRoot, "tts"),
        File(externalFilesRoot, "models/tts/supertonic-3"),
    )

    override fun ttsLocationHint(): String = "files/tts/supertonic-3/ (app storage)"

    override fun suggestedTtsDir(): String? =
        ttsCandidateDirs().firstOrNull { TtsFiles.isComplete(it) }?.absolutePath

    override suspend fun pickTtsDirectory(): String? {
        val deferred = CompletableDeferred<String?>()
        pendingTtsDir?.complete(null)
        pendingTtsDir = deferred
        val launcher = ttsDirLauncher
        if (launcher == null) {
            deferred.completeExceptionally(IllegalStateException("Folder picker is not ready yet."))
        } else {
            launcher.launch(null)
        }
        return deferred.await()
    }

    fun onTtsDirPicked(uri: Uri?) {
        val deferred = pendingTtsDir ?: return
        pendingTtsDir = null
        if (uri == null) {
            deferred.complete(null)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.filesDir, "tts/import-tmp-${System.currentTimeMillis()}")
                    if (temp.exists()) temp.deleteRecursively()
                    temp.mkdirs()
                    try {
                        copyDocumentTree(uri, temp)
                        if (!TtsFiles.isComplete(temp)) {
                            error(
                                "Selected folder is not a complete Supertonic 3 model " +
                                    "(needs ONNX models, tts.json, unicode_indexer.json and voice_styles).",
                            )
                        }
                        val target = File(context.filesDir, "tts/supertonic-3")
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.deleteRecursively()
                        if (!temp.renameTo(target)) {
                            temp.copyRecursively(target, overwrite = true)
                            temp.deleteRecursively()
                        }
                        target.absolutePath
                    } catch (t: Throwable) {
                        temp.deleteRecursively()
                        throw t
                    }
                }
            }
            result.onSuccess { deferred.complete(it) }.onFailure { deferred.completeExceptionally(it) }
        }
    }

    private fun copyDocumentTree(treeUri: Uri, targetDir: File) {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        copyDocumentChildren(treeUri, rootId, targetDir)
    }

    private fun copyDocumentChildren(treeUri: Uri, parentDocId: String, targetDir: File) {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val cursor = resolver.query(childrenUri, projection, null, null, null)
            ?: error("Could not list the selected folder.")
        cursor.use { rows ->
            while (rows.moveToNext()) {
                val docId = rows.getString(0)
                val rawName = rows.getString(1) ?: continue
                val mime = rows.getString(2)
                val safeName = rawName.replace(Regex("[/\\]"), "_")
                if (safeName.isBlank() || safeName == "." || safeName == "..") continue
                val child = File(targetDir, safeName)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    child.mkdirs()
                    copyDocumentChildren(treeUri, docId, child)
                } else {
                    child.parentFile?.mkdirs()
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val input = resolver.openInputStream(docUri)
                        ?: error("Could not read $rawName from the selected folder.")
                    input.use { source ->
                        child.outputStream().use { sink -> source.copyTo(sink, bufferSize = 1024 * 1024) }
                    }
                }
            }
        }
    }

    // ── On-device LLM discovery ──

    private fun llmCandidateFiles(): List<File> {
        val dirs = listOf(
            File(context.filesDir, "llm"),
            File(context.filesDir, "models/llm"),
            File(context.filesDir, "models"),
            File(externalFilesRoot, "llm"),
            File(externalFilesRoot, "models/llm"),
            File(externalFilesRoot, "models"),
        )
        return dirs.flatMap { dir ->
            dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }?.toList().orEmpty()
        }
    }

    override fun llmLocationHint(): String = "files/llm/ (app storage)"

    override fun suggestedLlmModelPath(): String? {
        val files = llmCandidateFiles().filter { it.length() > 100L * 1024 * 1024 }
        val preferred = files.filter { it.name.contains("qwen", ignoreCase = true) }.maxByOrNull { it.length() }
            ?: files.maxByOrNull { it.length() }
        return preferred?.absolutePath
    }

    override fun availableLlmModelPaths(): List<String> =
        llmCandidateFiles()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 100L * 1024 * 1024 }
            .distinctBy { it.absolutePath }
            .sortedBy { it.name.lowercase() }
            .map { it.absolutePath }

    // ── Audio input ──

    override suspend fun pickAudioFile(): PickedAudio? {
        val deferred = CompletableDeferred<PickedAudio?>()
        pendingAudio?.complete(null)
        pendingAudio = deferred
        val launcher = audioLauncher
        if (launcher == null) {
            deferred.completeExceptionally(IllegalStateException("File picker is not ready yet."))
        } else {
            launcher.launch(arrayOf("audio/*"))
        }
        return deferred.await()
    }

    fun onAudioPicked(uri: Uri?) {
        val deferred = pendingAudio ?: return
        pendingAudio = null
        if (uri == null) {
            deferred.complete(null)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = displayName(uri)
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Could not open the selected audio file.")
                    val decoded = WavCodec.decode(bytes, name, targetSampleRateHz = 16_000)
                    PickedAudio(decoded.name, decoded.audio.samples, decoded.sourceSampleRateHz)
                }
            }
            result.onSuccess { deferred.complete(it) }.onFailure { deferred.completeExceptionally(it) }
        }
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val value = cursor.getString(index)
                        if (!value.isNullOrBlank()) return value
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "audio.wav"
    }

    // ── Recording ──

    override fun startRecording(
        onLevel: (Float) -> Unit,
        onFinished: (FloatArray) -> Unit,
        onError: (String) -> Unit,
    ) {
        val callbacks = RecordCallbacks(onLevel, onFinished, onError)
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            beginRecording(callbacks)
            return
        }
        pendingRecord = callbacks
        val launcher = permissionLauncher
        if (launcher == null) {
            pendingRecord = null
            onError("Microphone permission launcher is not ready.")
        } else {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun onMicPermission(granted: Boolean) {
        val callbacks = pendingRecord
        pendingRecord = null
        if (callbacks != null) {
            if (granted) beginRecording(callbacks) else callbacks.onError("Microphone permission is required to record audio.")
        }
        val permissionCallback = pendingMicPermission
        pendingMicPermission = null
        permissionCallback?.invoke(granted)
    }

    override fun requestMicPermission(onResult: (Boolean) -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onResult(true)
            return
        }
        val launcher = permissionLauncher
        if (launcher == null) {
            onResult(false)
            return
        }
        val delivered: (Boolean) -> Unit = { granted ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onResult(granted)
            } else {
                Handler(Looper.getMainLooper()).post { onResult(granted) }
                Unit
            }
        }
        val launchAction = Runnable {
            pendingMicPermission = delivered
            if (pendingRecord == null) {
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            launchAction.run()
        } else {
            Handler(Looper.getMainLooper()).post(launchAction)
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginRecording(callbacks: RecordCallbacks) {
        recorder?.cancel()
        val newRecorder = AndroidRecorder(callbacks.onLevel, callbacks.onFinished, callbacks.onError)
        recorder = newRecorder
        newRecorder.start()
    }

    override fun stopRecording() {
        recorder?.stop()
    }

    override fun cancelRecording() {
        recorder?.cancel()
        recorder = null
    }

    // ── Wake word (continuous capture + microphone foreground service) ──

    override val supportsWakeWord: Boolean = true

    override fun startWakeCapture(
        onSegment: (PcmAudio) -> Unit,
        onError: (String) -> Unit,
        maxSegmentMs: Int,
        silenceMs: Int,
        padMs: Int,
    ) {
        wakeCapture?.stop()
        wakeCapture = null
        val capture = AndroidWakeCapture(onSegment, onError, maxSegmentMs, silenceMs, padMs)
        try {
            if (!wakeServiceStarted) {
                WakeWordServiceBridge.onStopRequested = { wakeStopCallback?.invoke() }
                WakeWordService.start(context)
                wakeServiceStarted = true
            }
            wakeCapture = capture
            capture.start()
        } catch (t: Throwable) {
            capture.stop()
            wakeCapture = null
            if (wakeServiceStarted) {
                runCatching { WakeWordService.stop(context) }
                wakeServiceStarted = false
            }
            onError(t.message ?: "Could not start wake word capture.")
        }
    }

    override fun stopWakeCapture() {
        wakeCapture?.stop()
        wakeCapture = null
    }

    override fun releaseWakeWord() {
        stopWakeCapture()
        if (wakeServiceStarted) {
            runCatching { WakeWordService.stop(context) }
            wakeServiceStarted = false
        }
    }

    override fun setWakeWordStopCallback(callback: (() -> Unit)?) {
        wakeStopCallback = callback
        WakeWordServiceBridge.onStopRequested = { wakeStopCallback?.invoke() }
    }

    // ── Playback ──

    override suspend fun playPcm(audio: PcmAudio) {
        if (audio.samples.isEmpty()) return
        val task = AndroidPlaybackTask()
        playbackTask?.cancel()
        playbackTask = task
        try {
            withContext(Dispatchers.IO) {
                AndroidPcmPlayer.play(audio.mono(), task)
            }
        } finally {
            if (playbackTask === task) playbackTask = null
        }
    }

    override fun stopPlayback() {
        playbackTask?.cancel()
    }

    override fun copyToClipboard(text: String): Boolean = runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("Athina", text))
        true
    }.getOrDefault(false)

    override fun nowLabel(): String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    // ── Location ──

    override val supportsLocation: Boolean = true

    override fun locationHint(): String = "Not shared yet — tap Enable location to grant Android location access."

    override fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun onLocationPermission(result: Map<String, Boolean>) {
        val deferred = pendingLocationPermission ?: return
        pendingLocationPermission = null
        deferred.complete(result.values.any { it } || hasLocationPermission())
    }

    private suspend fun ensureLocationPermission(): Boolean {
        if (hasLocationPermission()) return true
        val deferred = pendingLocationPermission ?: CompletableDeferred<Boolean>()
        if (pendingLocationPermission == null) {
            val launcher = locationLauncher ?: return false
            pendingLocationPermission = deferred
            withContext(Dispatchers.Main.immediate) {
                launcher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
            }
        }
        return withTimeoutOrNull(120_000) { deferred.await() } ?: false
    }

    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(): DeviceLocation? {
        if (!hasLocationPermission() && !ensureLocationPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val location = withContext(Dispatchers.IO) {
            runCatching { resolveAndroidLocation(manager) }.getOrNull()
        } ?: return null
        val place = withContext(Dispatchers.IO) { reverseGeocode(location.latitude, location.longitude) }
        return DeviceLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            place = place,
            provider = location.provider,
        )
    }

    private suspend fun resolveAndroidLocation(manager: LocationManager): Location? {
        val lastKnown = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            @Suppress("DEPRECATION")
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.minByOrNull { locationScore(it) }
        val ageMs = lastKnown?.let { (System.currentTimeMillis() - it.time).coerceAtLeast(0L) }
        if (lastKnown != null && ageMs != null && ageMs <= 2 * 60_000L) return lastKnown
        for ((provider, timeoutMs) in listOf(LocationManager.NETWORK_PROVIDER to 2500L, LocationManager.GPS_PROVIDER to 3500L)) {
            val current = requestCurrentLocation(manager, provider, timeoutMs)
            if (current != null) return current
        }
        return lastKnown?.takeIf { ageMs != null && ageMs <= 30 * 60_000L }
    }

    private fun locationScore(location: Location): Double {
        val ageSeconds = (System.currentTimeMillis() - location.time).coerceAtLeast(0L) / 1000.0
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else 500.0
        return accuracy + ageSeconds * 2.0
    }

    private suspend fun requestCurrentLocation(manager: LocationManager, provider: String, timeoutMs: Long): Location? {
        if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) return null
        val deferred = CompletableDeferred<Location?>()
        val signal = CancellationSignal()
        val started = runCatching {
            LocationManagerCompat.getCurrentLocation(
                manager,
                provider,
                signal,
                ContextCompat.getMainExecutor(context),
            ) { location -> deferred.complete(location) }
        }.isSuccess
        if (!started) return null
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            runCatching { signal.cancel() }
        }
    }

    private suspend fun reverseGeocode(latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) return null
        return runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            val addresses: List<Address>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val deferred = CompletableDeferred<List<Address>?>()
                withContext(Dispatchers.Main.immediate) {
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                deferred.complete(addresses)
                            }

                            override fun onError(errorMessage: String?) {
                                deferred.complete(null)
                            }
                        },
                    )
                }
                withTimeoutOrNull(3500) { deferred.await() }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)
                }
            }
            addresses?.firstOrNull()?.let { address -> describeAddress(address) }
        }.getOrNull()
    }

    private fun describeAddress(address: Address): String? {
        val locality = address.locality ?: address.subLocality ?: address.subAdminArea ?: address.adminArea
        val parts = listOfNotNull(
            locality,
            address.adminArea?.takeIf { it.isNotBlank() && it != locality },
            address.countryName,
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    // ── Notifications ──

    override fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        if (notificationRequestInFlight) return
        val launcher = notificationLauncher ?: return
        notificationRequestInFlight = true
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun onNotificationPermission(granted: Boolean) {
        notificationRequestInFlight = false
        val pending = pendingNotification
        pendingNotification = null
        if (granted && pending != null) postNotification(pending.first, pending.second)
    }

    override fun notify(title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotification = title to text
            ensureNotificationPermission()
            if (pendingNotification != null) return
        }
        postNotification(title, text)
    }

    private fun postNotification(title: String, text: String) {
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "athina_tasks"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(channelId, "Athina tasks", NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build()
            manager.notify((System.currentTimeMillis() % 20_000).toInt() + 1000, notification)
        }
    }
}

private class AndroidPlaybackTask {
    @Volatile
    var cancelled: Boolean = false

    fun cancel() {
        cancelled = true
    }
}

private object AndroidPcmPlayer {
    fun play(audio: PcmAudio, task: AndroidPlaybackTask) {
        val sampleRate = audio.sampleRateHz
        val shorts = ShortArray(audio.samples.size) { i ->
            (audio.samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
        }
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "AudioTrack does not support ${sampleRate} Hz mono PCM16 (code $minBuffer)." }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED) {
            track.release()
            "Audio output could not be initialized."
        }
        try {
            track.play()
            var offset = 0
            while (offset < shorts.size && !task.cancelled) {
                val count = minOf(1024, shorts.size - offset)
                val written = track.write(shorts, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) error("AudioTrack write failed ($written).")
                offset += written
            }
            if (!task.cancelled) {
                val durationMs = shorts.size.toLong() * 1000L / sampleRate
                val deadline = System.currentTimeMillis() + durationMs + 2500L
                while (!task.cancelled && track.playbackHeadPosition < shorts.size && System.currentTimeMillis() < deadline) {
                    Thread.sleep(12)
                }
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}

private class AndroidWakeCapture(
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
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        thread = Thread({
            var rec: AudioRecord? = null
            try {
                val minBuffer = AudioRecord.getMinBufferSize(
                    WAKE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    WAKE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2,
                )
                record = rec
                if (rec.state != AudioRecord.STATE_INITIALIZED) error("Microphone could not be initialized for wake word.")
                val segmenter = StreamingSpeechSegmenter(
                    StreamingVadConfig(
                        sampleRateHz = WAKE_SAMPLE_RATE,
                        speechThresholdRms = 0.008f,
                        adaptiveThreshold = true,
                        minSpeechMs = 200,
                        minSilenceMs = silenceMs,
                        maxSegmentMs = maxSegmentMs,
                        padMs = padMs,
                    ),
                )
                val shorts = ShortArray(320)
                val floats = FloatArray(320)
                rec.startRecording()
                while (running) {
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n > 0) {
                        for (i in 0 until n) floats[i] = shorts[i] / 32768f
                        val segments = segmenter.feed(floats, 0, n)
                        if (!running || cancelled) break
                        for (segment in segments) {
                            if (running && !cancelled) onSegment(segment)
                        }
                    } else if (n < 0) {
                        if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) {
                            error("Microphone read failed ($n).")
                        }
                    }
                }
                runCatching { rec.stop() }
            } catch (t: Throwable) {
                if (!cancelled) onError(t.message ?: "Microphone wake listener failed.")
            } finally {
                runCatching { record?.release() }
                record = null
            }
        }, "AthinaWakeCapture").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        cancelled = true
        running = false
        runCatching { record?.stop() }
        val t = thread
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(700) }
        }
        thread = null
    }

    private companion object {
        const val WAKE_SAMPLE_RATE = 16_000
    }
}

private class AndroidRecorder(
    private val onLevel: (Float) -> Unit,
    private val onFinished: (FloatArray) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile
    private var running = true
    @Volatile
    private var cancelled = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        thread = Thread({
            var record: AudioRecord? = null
            try {
                val minBuffer = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2,
                )
                if (record.state != AudioRecord.STATE_INITIALIZED) error("Microphone could not be initialized.")
                val out = ByteArrayOutputStream(SAMPLE_RATE * 2 * 8)
                val buffer = ShortArray(1600)
                record.startRecording()
                while (running) {
                    val n = record.read(buffer, 0, buffer.size)
                    if (n > 0) {
                        val bytes = ByteArray(n * 2)
                        var sumSquares = 0.0
                        for (i in 0 until n) {
                            val s = buffer[i].toInt()
                            bytes[i * 2] = (s and 0xFF).toByte()
                            bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                            val f = s / 32768.0
                            sumSquares += f * f
                        }
                        out.write(bytes, 0, bytes.size)
                        if (!cancelled) {
                            val rms = sqrt(sumSquares / n)
                            onLevel((rms * 6.0).toFloat().coerceIn(0f, 1f))
                        }
                    } else if (n < 0) {
                        error("Microphone read failed ($n).")
                    }
                }
                runCatching { record.stop() }
                if (!cancelled) {
                    val bytes = out.toByteArray()
                    onFinished(pcm16ToFloats(bytes, bytes.size))
                }
            } catch (t: Throwable) {
                if (!cancelled) onError(t.message ?: "Microphone error.")
            } finally {
                runCatching { record?.release() }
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

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
