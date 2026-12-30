package com.tkleisas.athina

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tkleisas.athina.agent.AgentEvent
import com.tkleisas.athina.agent.AgentRuntime
import com.tkleisas.athina.agent.BuiltinTools
import com.tkleisas.athina.agent.MemoryStore
import com.tkleisas.athina.agent.ToolRegistry
import com.tkleisas.athina.agent.currentDateTimeContext
import com.tkleisas.athina.llm.LlmBackend
import com.tkleisas.athina.llm.LlmCatalog
import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.ModelKind
import com.tkleisas.athina.llm.ModelProfile
import com.tkleisas.athina.llm.llamacpp.LlamaCppBackend
import com.tkleisas.athina.llm.openai.OpenAiHttpBackend
import com.tkleisas.athina.speech.core.DeviceLocation
import com.tkleisas.athina.speech.core.PcmAudio
import com.tkleisas.athina.speech.core.SpeechLanguages
import com.tkleisas.athina.speech.core.TranscribeOptions
import com.tkleisas.athina.speech.core.TtsRequest
import com.tkleisas.athina.speech.stt.CohereSpeechRecognizer
import com.tkleisas.athina.speech.tts.SupertonicSynthesizer
import com.tkleisas.athina.speech.tts.TtsFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.TimeSource

class AppController(private val platform: SpeechPlatform) {
    var state by mutableStateOf(
        UiState(
            platformName = platform.displayName,
            language = LanguageOption.AUTO,
            style = TranscriptStyle.VERBATIM,
        )
    )
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dataDir: File = File(platform.dataDir()).apply { mkdirs() }
    private val settingsStore = SettingsStore(File(dataDir, "settings.json"))
    private val memoryStore = MemoryStore(File(dataDir, "memory.json"))
    private val sessionStore = SessionStore(File(dataDir, "session.json"))
    private val tools = ToolRegistry(BuiltinTools.create(memoryStore) { locationForTool() })

    private var initialized = false
    private var nextHistoryId = 1L
    private var recordTimerJob: Job? = null
    private var stopRequested = false
    private var persisted: PersistedSettings = PersistedSettings()

    // STT
    private var sttEngine: CohereSpeechRecognizer? = null

    // TTS
    private var ttsEngine: SupertonicSynthesizer? = null
    private var ttsLoadJob: Job? = null
    private var speechJob: Job? = null
    private var speechGeneration = 0L

    // Agent
    private val conversationHistory = mutableListOf<LlmMessage>()
    private var localLlm: LlamaCppBackend? = null
    private var localLlmPath: String? = null
    private var localLlmContext: Int = 0
    private var turnJob: Job? = null
    private var progressCueJob: Job? = null
    private var turnGeneration = 0L

    // Wake word (continuous listener; desktop first)
    private var wakeCaptureActive = false
    private var wakeSegmentBusy = false
    private var wakeCaptureBlocked = false
    private var wakeAwaitingCommand = false
    private var wakeAwaitingJob: Job? = null
    private var wakeCooldownUntilMs: Long = 0L
    private var wakeToggleToken = 0L
    private var wakePermissionPending = false

    fun initialize() {
        if (initialized) return
        initialized = true

        persisted = settingsStore.load()
        val profiles = SettingsStore.mergeProfiles(persisted)
        val activeId = persisted.activeProfileId.takeIf { id -> profiles.any { it.id == id } } ?: LlmCatalog.ON_DEVICE_ID
        val detectedLlmPath = platform.suggestedLlmModelPath()
        val persistedSttPath = persisted.sttModelPath?.takeIf { File(it).isFile }
        val persistedTtsDir = persisted.ttsDir?.takeIf { TtsFiles.isComplete(File(it)) }
        val detectedSttPath = persistedSttPath ?: platform.suggestedSttModelPath()
        val detectedTtsDir = persistedTtsDir ?: platform.suggestedTtsDir()

        val version = runCatching { CohereSpeechRecognizer.nativeVersion() }.getOrNull().orEmpty()
        state = state.copy(
            engineVersion = version,
            language = persisted.language,
            style = persisted.style,
            profiles = profiles,
            activeProfileId = activeId,
            systemPrompt = persisted.systemPrompt,
            progressVoiceMode = persisted.progressVoiceMode,
            maxToolSteps = persisted.maxToolSteps.coerceIn(UiState.MIN_TOOL_STEPS, UiState.MAX_TOOL_STEPS),
            contextTokens = persisted.contextTokens.coerceIn(UiState.MIN_CONTEXT_TOKENS, UiState.MAX_CONTEXT_TOKENS),
            historyWindowMessages = persisted.historyWindowMessages.coerceIn(UiState.MIN_HISTORY_MESSAGES, UiState.MAX_HISTORY_MESSAGES),
            locationContextEnabled = persisted.locationContextEnabled,
            wakeWordEnabled = persisted.wakeWordEnabled && platform.supportsWakeWord,
            wakeWordStatus = when {
                !platform.supportsWakeWord -> "Available on desktop first."
                persisted.wakeWordEnabled -> "Starting listener…"
                else -> "Off"
            },
            ttsVoice = persisted.ttsVoice.ifBlank { "F2" },
            ttsSpeed = persisted.ttsSpeed.coerceIn(0.75f, 1.5f),
            echoTranscript = persisted.echoTranscript,
            agentEnabled = persisted.agentEnabled,
            memoryCount = memoryStore.all().size,
            modelPath = detectedSttPath ?: state.modelPath,
            ttsDir = detectedTtsDir,
            llmModelPath = detectedLlmPath ?: state.profiles.firstOrNull { it.id == activeId }?.localModelPath?.takeIf { File(it).isFile },
            ttsError = if (detectedTtsDir == null) {
                "Supertonic 3 TTS folder not found. Expected it in ${platform.ttsLocationHint()}"
            } else {
                null
            },
        )
        val session = sessionStore.load()
        val restoredConversation = selectHistoryWindow(session.conversation, state.historyWindowMessages)
        conversationHistory.clear()
        conversationHistory.addAll(restoredConversation)
        nextHistoryId = (session.history.maxOfOrNull { it.id } ?: 0L) + 1
        if (session.history.isNotEmpty() || restoredConversation.isNotEmpty()) {
            state = state.copy(
                history = session.history.take(SessionStore.MAX_RECENT_HISTORY),
                chatTurnCount = restoredConversation.count { it.role == "user" },
            )
        }
        if (version.isNotEmpty() && detectedSttPath != null) loadSttInternal(detectedSttPath)
        if (detectedTtsDir != null) loadTts(detectedTtsDir)
        val initialModelPath = resolveLocalModelPath(state.activeProfile)
        val initialContextLimit = contextLimitForModelPath(initialModelPath)
        if (state.contextTokens > initialContextLimit) {
            state = state.copy(contextTokens = initialContextLimit)
            persist()
            println("Athina LLM: context capped to $initialContextLimit tokens for ${initialModelPath?.let { File(it).name }} to avoid memory pressure")
        }
        // Refresh approximate location silently on launch if permission is already granted.
        if (state.locationContextEnabled && platform.supportsLocation && platform.hasLocationPermission()) {
            scope.launch { fetchLocation() }
        }
        if (platform.supportsWakeWord) {
            platform.setWakeWordStopCallback { setWakeWordEnabled(false) }
            scope.launch {
                while (isActive) {
                    syncWakeListener()
                    delay(150)
                }
            }
        }
    }

    private fun persist() {
        if (initialized) settingsStore.save(state)
    }

    /** Saves recent transcripts and the agent's conversation context so both survive app restarts. */
    private fun saveSession() {
        if (initialized) sessionStore.save(state.history, conversationHistory.toList())
    }

    // ────────────────────────────── Speech-to-text ──────────────────────────────

    fun selectLanguage(option: LanguageOption) {
        if (state.busy) return
        state = state.copy(language = option)
        persist()
    }

    fun selectStyle(style: TranscriptStyle) {
        if (state.busy) return
        state = state.copy(style = style)
        persist()
    }

    fun loadModel(pathOverride: String? = null) {
        if (state.interactionLocked) return
        val path = pathOverride ?: state.modelPath ?: platform.suggestedSttModelPath()
        if (path.isNullOrBlank()) {
            state = state.copy(errorMessage = "No STT model file selected. Import a Cohere GGUF model first.")
            return
        }
        loadSttInternal(path)
    }

    private fun loadSttInternal(path: String) {
        state = state.copy(
            loadingModel = true,
            busyLabel = "Loading STT model…",
            errorMessage = null,
            modelPath = path,
        )
        scope.launch {
            val old = sttEngine
            sttEngine = null
            val result = withContext(Dispatchers.Default) {
                if (old != null) runCatching { old.close() }
                runCatching { CohereSpeechRecognizer(path, platform.defaultThreads) }
            }
            result.onSuccess { engine ->
                sttEngine = engine
                state = state.copy(
                    loadingModel = false,
                    busyLabel = null,
                    modelLoaded = true,
                    modelLoadedName = File(path).name,
                )
                persist()
                syncWakeListener()
            }.onFailure { error ->
                state = state.copy(
                    loadingModel = false,
                    busyLabel = null,
                    modelLoaded = false,
                    modelLoadedName = null,
                    errorMessage = "Could not load STT model: ${describeError(error)}",
                )
            }
        }
    }

    fun unloadModel() {
        if (state.interactionLocked) return
        interruptWakeForUserActivity()
        runCatching { platform.releaseWakeWord() }
        val old = sttEngine
        sttEngine = null
        state = state.copy(
            modelLoaded = false,
            modelLoadedName = null,
            errorMessage = null,
            busyLabel = null,
            wakeWordListening = false,
            wakeWordStatus = if (state.wakeWordEnabled) "Paused — STT model unloaded" else "Off",
        )
        if (old != null) scope.launch { withContext(Dispatchers.Default) { runCatching { old.close() } } }
    }

    fun importModel() {
        if (state.interactionLocked) return
        state = state.copy(loadingModel = true, busyLabel = "Choose a Cohere GGUF model…", errorMessage = null)
        scope.launch {
            val picked = runCatching { platform.pickSttModelFile() }
                .onFailure { error ->
                    state = state.copy(
                        loadingModel = false,
                        busyLabel = null,
                        errorMessage = "Could not import model: ${describeError(error)}",
                    )
                }
                .getOrNull()
            if (picked == null) {
                if (state.loadingModel) state = state.copy(loadingModel = false, busyLabel = null)
                return@launch
            }
            loadSttInternal(picked)
        }
    }

    /** Lets the user add an on-device LLM GGUF; Android copies it into app storage, desktop uses the chosen path. */
    fun importLlmModel() {
        if (state.interactionLocked || state.thinking || state.llmLoading) return
        interruptWakeForUserActivity()
        state = state.copy(busy = true, busyLabel = "Choose an on-device GGUF model…", errorMessage = null, llmError = null)
        scope.launch {
            val picked = runCatching { platform.pickLlmModelFile() }
                .onFailure { error ->
                    state = state.copy(
                        busy = false,
                        busyLabel = null,
                        llmError = "Could not import model: ${describeError(error)}",
                    )
                }
                .getOrNull()
            if (picked == null) {
                if (state.busy) state = state.copy(busy = false, busyLabel = null)
                return@launch
            }
            state = state.copy(busy = false, busyLabel = null)
            val file = File(picked)
            if (!file.isFile || !file.name.endsWith(".gguf", ignoreCase = true)) {
                state = state.copy(llmError = "Selected file is not an on-device .gguf model.")
                return@launch
            }
            selectLocalLlmModel(file.absolutePath)
            if (state.llmModelPath == file.absolutePath) {
                state = state.copy(llmError = null, errorMessage = null)
            }
        }
    }

    // ────────────────────────────── Recording & WAV input ──────────────────────────────

    fun pickAudioAndTranscribe() {
        if (state.interactionLocked) return
        if (!state.modelLoaded || sttEngine == null) {
            state = state.copy(errorMessage = "Load the STT model before transcribing.")
            return
        }
        interruptWakeForUserActivity()
        stopSpeakingInternal()
        state = state.copy(
            busy = true,
            busyLabel = "Choose a WAV file…",
            errorMessage = null,
            replyText = "",
            replyModel = null,
            replyLanguage = null,
            replyCopied = false,
            steps = emptyList(),
        )
        scope.launch {
            val picked = runCatching { platform.pickAudioFile() }
                .onFailure { error ->
                    state = state.copy(
                        busy = false,
                        busyLabel = null,
                        errorMessage = "Could not open audio: ${describeError(error)}",
                    )
                }
                .getOrNull()
            if (picked == null) {
                if (state.busy) state = state.copy(busy = false, busyLabel = null)
                return@launch
            }
            transcribeInternal(PcmAudio(picked.samples, 16_000, 1), picked.name)
        }
    }

    fun toggleRecording() {
        if (state.recording) {
            stopRecording()
            return
        }
        if (state.interactionLocked) return
        if (!state.modelLoaded || sttEngine == null) {
            state = state.copy(errorMessage = "Load the STT model before recording.")
            return
        }
        interruptWakeForUserActivity()
        stopSpeakingInternal()
        stopRequested = false
        state = state.copy(
            recording = true,
            recordSeconds = 0.0,
            recordLevel = 0f,
            errorMessage = null,
            copied = false,
            replyText = "",
            replyModel = null,
            replyLanguage = null,
            replyCopied = false,
            steps = emptyList(),
        )
        startRecordTimer()
        platform.startRecording(
            onLevel = { level ->
                scope.launch {
                    if (state.recording) state = state.copy(recordLevel = level.coerceIn(0f, 1f))
                }
            },
            onFinished = { samples ->
                scope.launch {
                    recordTimerJob?.cancel()
                    recordTimerJob = null
                    stopRequested = false
                    if (!state.recording) return@launch
                    state = state.copy(recording = false, recordLevel = 0f)
                    if (samples.size < 1_600) {
                        state = state.copy(
                            errorMessage = "Recording was too short. Hold on a little longer and try again.",
                        )
                    } else if (sttEngine == null) {
                        state = state.copy(errorMessage = "STT model was unloaded while recording.")
                    } else {
                        transcribeInternal(PcmAudio(samples, 16_000, 1), "Microphone")
                    }
                }
            },
            onError = { message ->
                scope.launch {
                    recordTimerJob?.cancel()
                    recordTimerJob = null
                    stopRequested = false
                    state = state.copy(recording = false, recordLevel = 0f, errorMessage = message)
                }
            },
        )
    }

    fun stopRecording() {
        if (!state.recording || stopRequested) return
        stopRequested = true
        state = state.copy(busyLabel = "Finishing recording…")
        platform.stopRecording()
    }

    fun cancelRecording() {
        if (!state.recording) return
        stopRequested = true
        recordTimerJob?.cancel()
        recordTimerJob = null
        platform.cancelRecording()
        state = state.copy(recording = false, recordLevel = 0f, recordSeconds = 0.0, busyLabel = null)
        stopRequested = false
    }

    private fun startRecordTimer() {
        recordTimerJob?.cancel()
        recordTimerJob = scope.launch {
            val mark = TimeSource.Monotonic.markNow()
            while (isActive && state.recording) {
                state = state.copy(recordSeconds = mark.elapsedNow().inWholeMilliseconds / 1000.0)
                delay(100)
            }
        }
    }

    private fun transcribeInternal(audio: PcmAudio, source: String) {
        val engine = sttEngine
        if (engine == null) {
            state = state.copy(busy = false, busyLabel = null, errorMessage = "Load the STT model before transcribing.")
            return
        }
        if (audio.samples.isEmpty()) {
            state = state.copy(busy = false, busyLabel = null, errorMessage = "Audio is empty.")
            return
        }
        val language = state.language
        val style = state.style
        val audioSeconds = audio.durationSeconds
        state = state.copy(
            busy = true,
            busyLabel = "Transcribing ${formatDuration(audioSeconds)}…",
            errorMessage = null,
            copied = false,
        )
        scope.launch {
            val mark = TimeSource.Monotonic.markNow()
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    engine.transcribe(
                        audio,
                        TranscribeOptions(language = language.code, clean = style == TranscriptStyle.CLEAN),
                    )
                }
            }
            val elapsedMs = mark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
            result.onSuccess { transcript ->
                val text = transcript.text.trim()
                if (text.isEmpty()) {
                    state = state.copy(
                        busy = false,
                        busyLabel = null,
                        transcript = "",
                        lastResult = LastResult(
                            text = "",
                            source = source,
                            audioSeconds = audioSeconds,
                            elapsedMs = elapsedMs,
                            language = language,
                            style = style,
                        ),
                        errorMessage = "No speech was recognized in that clip.",
                    )
                } else {
                    val last = LastResult(
                        text = text,
                        source = source,
                        audioSeconds = transcript.audioSeconds,
                        elapsedMs = transcript.processingMs,
                        language = language,
                        style = style,
                    )
                    val entry = HistoryEntry(
                        id = nextHistoryId++,
                        text = text,
                        source = source,
                        audioSeconds = transcript.audioSeconds,
                        elapsedMs = transcript.processingMs,
                        language = language,
                        style = style,
                        timeLabel = platform.nowLabel(),
                    )
                    state = state.copy(
                        busy = false,
                        busyLabel = null,
                        transcript = text,
                        lastResult = last,
                        history = (listOf(entry) + state.history).take(SessionStore.MAX_RECENT_HISTORY),
                        errorMessage = null,
                    )
                    saveSession()
                    handleUserCommand(text, SpeechLanguages.detect(text))
                }
            }.onFailure { error ->
                state = state.copy(
                    busy = false,
                    busyLabel = null,
                    errorMessage = error.message ?: "Transcription failed (${error::class.simpleName}).",
                )
            }
        }
    }

    // ────────────────────────────── Agent & model profiles ──────────────────────────────

    fun selectProfile(id: String) {
        if (state.profiles.none { it.id == id }) return
        state = state.copy(activeProfileId = id, errorMessage = null)
        persist()
    }

    fun updateBaseUrl(value: String) = updateActiveProfile { it.copy(baseUrl = value) }
    fun updateModel(value: String) = updateActiveProfile { it.copy(model = value) }
    fun updateApiKey(value: String) = updateActiveProfile { it.copy(apiKey = value) }

    private fun updateActiveProfile(transform: (ModelProfile) -> ModelProfile) {
        val id = state.activeProfileId
        state = state.copy(profiles = state.profiles.map { if (it.id == id) transform(it) else it })
        persist()
    }

    fun updateSystemPrompt(value: String) {
        state = state.copy(systemPrompt = value)
        persist()
    }

    fun setAgentEnabled(enabled: Boolean) {
        state = state.copy(agentEnabled = enabled)
        persist()
    }

    fun setProgressVoiceMode(mode: ProgressVoiceMode) {
        state = state.copy(progressVoiceMode = mode)
        persist()
    }

    fun setMaxToolSteps(steps: Int) {
        state = state.copy(maxToolSteps = steps.coerceIn(UiState.MIN_TOOL_STEPS, UiState.MAX_TOOL_STEPS))
        persist()
    }

    // ────────────────────────────── Location context ──────────────────────────────

    fun setLocationContextEnabled(enabled: Boolean) {
        if (enabled == state.locationContextEnabled) return
        state = state.copy(
            locationContextEnabled = enabled,
            location = if (enabled) state.location else null,
            locationError = null,
        )
        persist()
        if (enabled && platform.supportsLocation) {
            scope.launch { fetchLocation() }
        }
    }

    /** Triggered from the UI: prompts for Android location permission if needed, then refreshes. */
    fun refreshLocationContext() {
        if (state.locationLoading || !platform.supportsLocation) return
        scope.launch { fetchLocation() }
    }

    private suspend fun locationForTool(): DeviceLocation? {
        if (!state.locationContextEnabled) return null
        return fetchLocation()
    }

    private suspend fun fetchLocation(): DeviceLocation? {
        if (!state.locationContextEnabled) return null
        state = state.copy(locationLoading = true, locationError = null)
        val result = runCatching { platform.currentLocation() }
        val location = result.getOrNull()
        if (!state.locationContextEnabled) {
            state = state.copy(locationLoading = false, location = null, locationError = null)
            return null
        }
        return if (location != null) {
            state = state.copy(locationLoading = false, location = location, locationError = null)
            location
        } else {
            val error = result.exceptionOrNull()?.let { describeError(it) } ?: if (!platform.hasLocationPermission()) {
                "Location permission not granted."
            } else {
                "Location unavailable — check that Location is turned on."
            }
            state = state.copy(locationLoading = false, locationError = error)
            null
        }
    }

    /** Number of recent conversation messages kept for agent context (whole turns, trimmed at user boundaries). */
    fun setHistoryWindowMessages(messages: Int) {
        val clamped = messages.coerceIn(UiState.MIN_HISTORY_MESSAGES, UiState.MAX_HISTORY_MESSAGES)
        if (clamped == state.historyWindowMessages) return
        val trimmed = selectHistoryWindow(conversationHistory.toList(), clamped)
        conversationHistory.clear()
        conversationHistory.addAll(trimmed)
        state = state.copy(
            historyWindowMessages = clamped,
            chatTurnCount = trimmed.count { it.role == "user" },
        )
        persist()
        saveSession()
    }

    /** Changes the on-device llama.cpp context window; the GGUF is reloaded on the next on-device turn. */
    fun setContextTokens(tokens: Int) {
        val limit = contextLimitForModelPath(resolveLocalModelPath(state.activeProfile))
        val clamped = tokens.coerceIn(UiState.MIN_CONTEXT_TOKENS, limit)
        if (clamped == state.contextTokens) return
        if (state.thinking || state.llmLoading) return
        state = state.copy(contextTokens = clamped)
        persist()
        val old = localLlm
        localLlm = null
        localLlmPath = null
        localLlmContext = 0
        if (old != null) {
            scope.launch { withContext(Dispatchers.Default) { runCatching { old.close() } } }
            state = state.copy(llmLoadedPath = null)
        }
    }

    fun updateComposerText(value: String) {
        state = state.copy(composerText = value)
    }

    fun sendTypedMessage() {
        if (!state.canSendText) return
        val text = state.composerText.trim()
        if (text.isEmpty()) return
        state = state.copy(
            composerText = "",
            transcript = text,
            lastResult = null,
            copied = false,
            errorMessage = null,
        )
        handleUserCommand(text, SpeechLanguages.detect(text))
    }

    fun clearConversation() {
        stopSpeakingInternal()
        conversationHistory.clear()
        state = state.copy(
            replyText = "",
            replyModel = null,
            replyLanguage = null,
            replyCopied = false,
            steps = emptyList(),
            chatTurnCount = 0,
            errorMessage = null,
        )
        saveSession()
    }

    private fun resolveLocalModelPath(profile: ModelProfile): String? {
        profile.localModelPath.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        state.llmModelPath?.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        return platform.suggestedLlmModelPath()
    }

    private fun profileDisplayName(profile: ModelProfile): String = when (profile.kind) {
        ModelKind.LLAMACPP -> resolveLocalModelPath(profile)?.let { File(it).nameWithoutExtension }
            ?: profile.model.ifBlank { "Qwen3.5-2B" }
        ModelKind.HTTP -> profile.model.trim().ifBlank { profile.label }
    }

    fun localModelOptions(): List<String> = platform.availableLlmModelPaths()

    fun activeModelDisplayName(): String = profileDisplayName(state.activeProfile)

    /** Switch the active on-device profile to another local GGUF; closes the loaded engine so it reloads next turn. */
    fun selectLocalLlmModel(path: String) {
        if (state.thinking || state.llmLoading) return
        val profile = state.activeProfile
        if (profile.kind != ModelKind.LLAMACPP) return
        val file = File(path)
        if (!file.isFile || !file.name.endsWith(".gguf", ignoreCase = true)) return
        val displayName = file.nameWithoutExtension
        val changed = state.llmModelPath != file.absolutePath || profile.localModelPath != file.absolutePath
        if (!changed && profile.model == displayName) return
        val clampedContext = state.contextTokens.coerceAtMost(contextLimitForModelPath(file.absolutePath))
        val contextChanged = clampedContext != state.contextTokens
        state = state.copy(
            profiles = state.profiles.map {
                if (it.id == state.activeProfileId) it.copy(localModelPath = file.absolutePath, model = displayName) else it
            },
            llmModelPath = file.absolutePath,
            llmLoadedPath = null,
            llmError = null,
            contextTokens = clampedContext,
        )
        if (contextChanged) {
            println("Athina LLM: context capped to $clampedContext tokens for $displayName to avoid memory pressure")
        }
        persist()
        val old = localLlm
        localLlm = null
        localLlmPath = null
        localLlmContext = 0
        if (old != null) {
            scope.launch { withContext(Dispatchers.Default) { runCatching { old.close() } } }
        }
    }

    /**
     * Dense 8B full-attention models (e.g. Krikri/Llama 3.1) need ~128 KB/token of f16 KV cache,
     * so 32K context alone would consume ~4 GB. Cap them at 8K by default to avoid OOM on
     * 12 GB devices/desktops. Gemma 4's sliding-window layers and Qwen3.5's hybrid attention
     * stay much smaller, so they keep the full configured window.
     */
    private fun contextLimitForModelPath(path: String?): Int {
        if (path.isNullOrBlank()) return UiState.MAX_CONTEXT_TOKENS
        val file = File(path)
        val name = file.name.lowercase()
        if (name.contains("krikri")) return 8_192
        if (!name.contains("gemma") && !name.contains("qwen") && file.length() > 3L * 1024 * 1024 * 1024) return 8_192
        return UiState.MAX_CONTEXT_TOKENS
    }

    fun maxContextTokensForActiveProfile(): Int =
        contextLimitForModelPath(resolveLocalModelPath(state.activeProfile))

    private fun deviceTuning(name: String): Int? {
        System.getProperty("athina.$name")?.toIntOrNull()?.let { return it }
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val method = cls.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, "debug.athina.$name", "") as? String)?.toIntOrNull()
        }.getOrNull()
    }

    private suspend fun ensureLocalLlm(profile: ModelProfile): LlamaCppBackend {
        val path = resolveLocalModelPath(profile)
            ?: throw IllegalStateException("On-device model not found. Expected it in ${platform.llmLocationHint()}")
        val contextSize = state.contextTokens.coerceIn(
            UiState.MIN_CONTEXT_TOKENS,
            contextLimitForModelPath(path),
        )
        localLlm?.takeIf { localLlmPath == path && localLlmContext == contextSize }?.let { return it }
        state = state.copy(llmLoading = true, llmError = null)
        state = state.copy(
            steps = state.steps.map {
                if (it.id.startsWith("think-") && it.state == StepState.RUNNING) it.copy(detail = "Loading on-device model…") else it
            },
        )
        val threads = deviceTuning("llm.threads") ?: platform.defaultThreads
        val maxTokens = deviceTuning("llm.maxTokens") ?: 160
        val engine = withContext(Dispatchers.Default) {
            runCatching {
                val old = localLlm
                val created = LlamaCppBackend(
                    modelPath = path,
                    threads = threads,
                    contextSize = contextSize,
                    maxTokens = maxTokens,
                    temperature = 0.3f,
                )
                if (old != null) runCatching { old.close() }
                created
            }
        }.getOrElse { error ->
            state = state.copy(llmLoading = false, llmError = describeError(error))
            throw error
        }
        println("Athina LLM loaded: threads=$threads ctx=$contextSize maxTokens=$maxTokens")
        localLlm = engine
        localLlmPath = path
        localLlmContext = contextSize
        state = state.copy(llmLoading = false, llmLoadedPath = path, llmModelPath = path, llmError = null)
        return engine
    }

    private fun handleUserCommand(text: String, langCode: String) {
        interruptWakeForUserActivity()
        stopSpeakingInternal()
        val echo = state.echoTranscript
        val agentOn = state.agentEnabled
        val profile = state.activeProfile
        val endpointIssue = when {
            !agentOn -> null
            profile.kind == ModelKind.HTTP && (profile.baseUrl.isBlank() || profile.model.isBlank()) ->
                "${profile.label} needs a Base URL and Model. Fill them in the Agent card, or switch to On-device."
            profile.kind == ModelKind.LLAMACPP && resolveLocalModelPath(profile) == null ->
                "On-device model not found. Place Qwen3.5-2B Q4_K_M in ${platform.llmLocationHint()}, or switch profile."
            else -> null
        }
        val shouldRunAgent = agentOn && endpointIssue == null
        state = state.copy(
            replyText = "",
            replyModel = null,
            replyLanguage = null,
            replyCopied = false,
            steps = emptyList(),
            errorMessage = endpointIssue,
        )
        if (!echo && !shouldRunAgent) return
        val myTurn = turnGeneration
        val langForTts = langCode

        turnJob = scope.launch {
            val echoJob = if (echo) startSpeech(text, langForTts, "Echoing transcript…") else null
            if (!shouldRunAgent) return@launch
            state = state.copy(
                thinking = true,
                steps = listOf(AgentStepView("think-0", "Thinking with ${profileDisplayName(profile)}")),
            )
            progressCueJob?.cancel()
            progressCueJob = launch { scheduleProgressCue(myTurn, langForTts) }
            var notifyJob: Job? = null
            notifyJob = launch {
                delay(6_000)
                if (myTurn == turnGeneration && state.thinking) {
                    platform.ensureNotificationPermission()
                    platform.notify("Athina is working", "Still working on your request…")
                }
            }
            val backend: LlmBackend = try {
                when (profile.kind) {
                    ModelKind.HTTP -> OpenAiHttpBackend(profile.baseUrl, profile.apiKey)
                    ModelKind.LLAMACPP -> ensureLocalLlm(profile)
                }
            } catch (ce: CancellationException) {
                notifyJob?.cancel()
                throw ce
            } catch (t: Throwable) {
                notifyJob?.cancel()
                if (myTurn == turnGeneration) {
                    state = state.copy(
                        thinking = false,
                        llmLoading = false,
                        errorMessage = "Could not start agent: ${describeError(t)}",
                        steps = state.steps.map { if (it.state == StepState.RUNNING) it.copy(state = StepState.FAILED, detail = describeError(t)) else it },
                    )
                }
                return@launch
            }
            if (myTurn != turnGeneration) {
                notifyJob?.cancel()
                return@launch
            }
            val useTools = profile.kind == ModelKind.HTTP || likelyNeedsTools(text)
            val maxToolSteps = state.maxToolSteps.coerceIn(UiState.MIN_TOOL_STEPS, UiState.MAX_TOOL_STEPS)
            val runtime = AgentRuntime(
                backend = backend,
                tools = if (useTools) tools else EMPTY_TOOLS,
                maxIterations = maxToolSteps,
                maxTokens = if (profile.kind == ModelKind.LLAMACPP) (deviceTuning("llm.maxTokens") ?: 160) else 512,
                temperature = if (profile.kind == ModelKind.LLAMACPP) 0.1f else 0.3f,
            )
            val baseSystemPrompt = if (profile.kind == ModelKind.LLAMACPP && !useTools) NO_TOOL_SYSTEM_PROMPT else state.systemPrompt
            val systemForTurn = appendDeviceContext(baseSystemPrompt, state.location, state.locationContextEnabled)
            val historyWindow = state.historyWindowMessages.coerceIn(UiState.MIN_HISTORY_MESSAGES, UiState.MAX_HISTORY_MESSAGES)
            val baseHistory = if (useTools) {
                conversationHistory.toList()
            } else {
                conversationHistory.filter { (it.role == "user" || it.role == "assistant") && it.toolCalls.isEmpty() && it.content.isNotBlank() }
            }
            val historySnapshot = if (profile.kind == ModelKind.LLAMACPP) {
                val reserveTokens = if (useTools) 1800 else 700
                val budgetChars = ((state.contextTokens - reserveTokens).coerceAtLeast(800)) * 3
                selectHistoryWindow(baseHistory, historyWindow, budgetChars)
            } else {
                selectHistoryWindow(baseHistory, historyWindow)
            }
            val modelId = when (profile.kind) {
                ModelKind.LLAMACPP -> profile.model.ifBlank { "Qwen3.5-2B" }
                ModelKind.HTTP -> profile.model.trim()
            }
            val userMessageWithContext = "$text\n\n[${currentDateTimeContext()}]"
            try {
                val result = runtime.run(modelId, systemForTurn, historySnapshot, userMessageWithContext) { event ->
                    if (myTurn == turnGeneration) handleAgentEvent(event, profile)
                }
                notifyJob?.cancel()
                if (myTurn != turnGeneration) return@launch
                conversationHistory += result.newMessages
                val trimmedHistory = selectHistoryWindow(conversationHistory.toList(), historyWindow)
                conversationHistory.clear()
                conversationHistory.addAll(trimmedHistory)
                saveSession()
                val replyLang = SpeechLanguages.detect(result.finalText)
                println(
                    "Athina agent: profile=${profile.label} model=${profileDisplayName(profile)} maxSteps=$maxToolSteps " +
                        "elapsed=${result.elapsedMs}ms steps=${state.steps.joinToString(" | ") { "${it.title}[${it.state}]" }}",
                )
                state = state.copy(
                    replyText = result.finalText,
                    replyModel = profileDisplayName(profile),
                    replyLanguage = replyLang,
                    thinking = false,
                    steps = state.steps.map { if (it.state == StepState.RUNNING) it.copy(state = StepState.DONE) else it },
                    chatTurnCount = conversationHistory.count { it.role == "user" },
                    memoryCount = memoryStore.all().size,
                    llmError = null,
                )
                if (result.elapsedMs >= 6_000) {
                    platform.notify("Athina", result.finalText.take(180))
                }
                echoJob?.join()
                if (myTurn != turnGeneration) return@launch
                startSpeech(result.finalText, replyLang, "Speaking reply…")
            } catch (ce: CancellationException) {
                notifyJob?.cancel()
                throw ce
            } catch (t: Throwable) {
                notifyJob?.cancel()
                if (myTurn == turnGeneration) {
                    progressCueJob?.cancel()
                    state = state.copy(
                        thinking = false,
                        errorMessage = "Agent request failed: ${describeError(t)}",
                        steps = state.steps.map {
                            if (it.state == StepState.RUNNING) it.copy(state = StepState.FAILED, detail = describeError(t)) else it
                        },
                    )
                    echoJob?.join()
                }
            }
        }
    }

    private fun handleAgentEvent(event: AgentEvent, profile: ModelProfile) {
        when (event) {
            is AgentEvent.TurnStarted -> Unit
            is AgentEvent.Thinking -> {
                val id = "think-${event.iteration}"
                val title = if (event.iteration == 0) {
                    "Thinking with ${profileDisplayName(profile)}"
                } else {
                    "Reviewing tool result"
                }
                val existing = state.steps.firstOrNull { it.id == id }
                state = if (existing != null) {
                    state.copy(
                        steps = state.steps.map {
                            if (it.id == id) it.copy(title = title, detail = if (it.detail == "Loading on-device model…") null else it.detail) else it
                        },
                    )
                } else {
                    val done = state.steps.map {
                        if (it.id.startsWith("think-") && it.state == StepState.RUNNING) it.copy(state = StepState.DONE) else it
                    }
                    state.copy(steps = done + AgentStepView(id, title))
                }
            }
            is AgentEvent.ToolStarted -> {
                val done = state.steps.map { if (it.state == StepState.RUNNING) it.copy(state = StepState.DONE) else it }
                state = state.copy(steps = done + AgentStepView("tool-${event.callId}", event.title))
            }
            is AgentEvent.ToolProgress -> {
                state = state.copy(
                    steps = state.steps.map {
                        if (it.id == "tool-${event.callId}") it.copy(detail = event.message) else it
                    },
                )
            }
            is AgentEvent.ToolFinished -> {
                state = state.copy(
                    steps = state.steps.map {
                        if (it.id == "tool-${event.callId}") {
                            it.copy(
                                title = event.finalTitle ?: it.title,
                                state = if (event.ok) StepState.DONE else StepState.FAILED,
                                detail = event.summary,
                                elapsedMs = event.elapsedMs,
                            )
                        } else {
                            it
                        }
                    },
                )
            }
            is AgentEvent.ReplyReady -> {
                state = state.copy(
                    steps = state.steps.map { if (it.state == StepState.RUNNING) it.copy(state = StepState.DONE) else it },
                )
            }
            is AgentEvent.TurnFinished -> Unit
            is AgentEvent.TurnFailed -> {
                state = state.copy(
                    steps = state.steps.map {
                        if (it.state == StepState.RUNNING) it.copy(state = StepState.FAILED, detail = event.message) else it
                    },
                )
            }
        }
    }

    private suspend fun scheduleProgressCue(myTurn: Long, langCode: String) {
        val mode = state.progressVoiceMode
        if (mode == ProgressVoiceMode.SILENT) return
        delay(if (mode == ProgressVoiceMode.BRIEF) 4_500L else 1_500L)
        if (myTurn != turnGeneration || !state.thinking || state.speaking) return
        val greek = langCode == "el" || SpeechLanguages.isGreek(state.transcript)
        val running = state.steps.lastOrNull { it.state == StepState.RUNNING }
        val message = when {
            greek -> "Μισό λεπτό, παρακαλώ."
            mode == ProgressVoiceMode.BRIEF -> "One moment, please."
            else -> {
                val title = running?.title?.lowercase()?.removePrefix("checking ")?.removePrefix("searching ")?.removePrefix("saving ")
                if (title.isNullOrBlank()) "One moment, please." else "One moment, I'm $title."
            }
        }
        startSpeech(message, if (greek) "el" else "en", "Giving an update…")
    }

    // ────────────────────────────── Text-to-speech ──────────────────────────────

    fun loadTts(pathOverride: String? = null) {
        if (state.ttsLoading) return
        val dir = pathOverride?.takeIf { TtsFiles.isComplete(File(it)) }
            ?: state.ttsDir?.takeIf { TtsFiles.isComplete(File(it)) }
            ?: platform.suggestedTtsDir()
        if (dir == null || !TtsFiles.isComplete(File(dir))) {
            state = state.copy(
                ttsDir = dir,
                ttsLoaded = ttsEngine != null,
                ttsError = "Supertonic 3 TTS folder not found. Expected it in ${platform.ttsLocationHint()}",
            )
            return
        }
        state = state.copy(ttsDir = dir, ttsLoading = true, ttsError = null)
        val threads = platform.defaultThreads
        val preferInt8 = platform.preferInt8Tts
        ttsLoadJob = scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching { SupertonicSynthesizer(File(dir), preferInt8 = preferInt8, threads = threads) }
            }
            result.onSuccess { synth ->
                val old = ttsEngine
                ttsEngine = synth
                val voices = synth.voices
                state = state.copy(
                    ttsLoading = false,
                    ttsLoaded = true,
                    ttsVoices = voices,
                    ttsVoice = if (voices.any { it.id == state.ttsVoice }) state.ttsVoice else voices.firstOrNull()?.id ?: state.ttsVoice,
                    ttsError = null,
                )
                if (old != null && old !== synth) {
                    withContext(Dispatchers.Default) { runCatching { old.close() } }
                }
                persist()
            }.onFailure { error ->
                state = state.copy(
                    ttsLoading = false,
                    ttsLoaded = ttsEngine != null,
                    ttsError = "Could not load TTS model: ${describeError(error)}",
                )
                persist()
            }
        }
    }

    fun reloadTts() {
        if (state.interactionLocked) return
        val dir = state.ttsDir?.takeIf { TtsFiles.isComplete(File(it)) } ?: platform.suggestedTtsDir()
        if (dir == null) {
            state = state.copy(errorMessage = "Supertonic 3 TTS folder not found. Place it in ${platform.ttsLocationHint()}")
            return
        }
        loadTts(dir)
    }

    /** Lets the user pick a Supertonic 3 folder; Android copies it into app storage, desktop remembers the path. */
    fun importTtsFolder() {
        if (state.interactionLocked || state.thinking || state.speaking) return
        interruptWakeForUserActivity()
        state = state.copy(
            busy = true,
            busyLabel = "Choose a Supertonic 3 folder…",
            errorMessage = null,
            ttsError = null,
        )
        scope.launch {
            val picked = runCatching { platform.pickTtsDirectory() }
                .onFailure { error ->
                    state = state.copy(
                        busy = false,
                        busyLabel = null,
                        ttsError = "Could not import TTS folder: ${describeError(error)}",
                    )
                }
                .getOrNull()
            if (picked == null) {
                if (state.busy) state = state.copy(busy = false, busyLabel = null)
                return@launch
            }
            state = state.copy(busy = false, busyLabel = null)
            if (!TtsFiles.isComplete(File(picked))) {
                state = state.copy(
                    ttsError = "Selected folder is not a complete Supertonic 3 model (needs ONNX models, tts.json, unicode_indexer.json and voice_styles).",
                )
                return@launch
            }
            loadTts(picked)
        }
    }

    fun selectVoice(voice: String) {
        if (state.ttsVoices.isNotEmpty() && state.ttsVoices.none { it.id == voice }) return
        state = state.copy(ttsVoice = voice)
        persist()
    }

    fun updateTtsSpeed(speed: Float) {
        state = state.copy(ttsSpeed = speed.coerceIn(0.75f, 1.5f))
        persist()
    }

    fun setEchoTranscript(enabled: Boolean) {
        state = state.copy(echoTranscript = enabled)
        persist()
    }

    fun testVoice() {
        stopSpeakingInternal()
        startSpeech("Hello! This is a quick test of Athina's voice.", "en", "Speaking test…")
    }

    fun replayReply() {
        val text = state.replyText
        if (text.isBlank() || state.thinking) return
        stopSpeakingInternal()
        startSpeech(text, state.replyLanguage ?: SpeechLanguages.detect(text), "Speaking reply…")
    }

    fun stopSpeaking() {
        stopSpeakingInternal()
    }

    private fun stopSpeakingInternal() {
        speechGeneration++
        turnGeneration++
        progressCueJob?.cancel()
        progressCueJob = null
        turnJob?.cancel()
        turnJob = null
        speechJob?.cancel()
        speechJob = null
        localLlm?.cancel()
        runCatching { platform.stopPlayback() }
        wakeCooldownUntilMs = System.currentTimeMillis() + 450L
        state = state.copy(
            speaking = false,
            speakingLabel = null,
            speakingText = null,
            thinking = false,
            llmLoading = false,
        )
        syncWakeListener()
    }

    private suspend fun ensureTtsReady(): SupertonicSynthesizer {
        ttsEngine?.takeIf { it.isLoaded }?.let { return it }
        if (state.ttsLoading) {
            ttsLoadJob?.join()
        } else {
            val dir = state.ttsDir?.takeIf { TtsFiles.isComplete(File(it)) } ?: platform.suggestedTtsDir()
            if (dir != null) {
                loadTts(dir)
                ttsLoadJob?.join()
            }
        }
        return ttsEngine?.takeIf { it.isLoaded }
            ?: throw IllegalStateException(
                state.ttsError ?: "Supertonic 3 TTS model not found. Expected it in ${platform.ttsLocationHint()}",
            )
    }

    private fun startSpeech(text: String, langCode: String, label: String): Job {
        if (platform.supportsWakeWord && wakeCaptureActive) {
            stopWakeCaptureInternal(updateStatus = true, status = wakePausedStatus())
        }
        val gen = ++speechGeneration
        speechJob?.cancel()
        runCatching { platform.stopPlayback() }
        val voice = state.ttsVoice
        val speed = state.ttsSpeed
        val language = if (langCode == "el") "el" else "en"
        val job = scope.launch {
            try {
                state = state.copy(speaking = true, speakingLabel = label, speakingText = text)
                val synth = ensureTtsReady()
                val request = TtsRequest(
                    text = text,
                    language = language,
                    voice = voice,
                    speed = speed,
                    maxChunkChars = 300,
                )
                coroutineScope {
                    val channel = Channel<PcmAudio>(capacity = Channel.RENDEZVOUS)
                    val producer = launch(Dispatchers.Default) {
                        val mark = TimeSource.Monotonic.markNow()
                        try {
                            synth.stream(request).collect { chunk ->
                                println(
                                    "Athina TTS: ${chunk.durationSeconds}s chunk ready at ${mark.elapsedNow().inWholeMilliseconds}ms " +
                                        "(voice=$voice, lang=$language)",
                                )
                                channel.send(chunk)
                            }
                        } finally {
                            channel.close()
                        }
                    }
                    try {
                        for (chunk in channel) {
                            if (gen != speechGeneration) break
                            state = state.copy(speaking = true, speakingLabel = label, speakingText = text)
                            platform.playPcm(chunk)
                            if (gen != speechGeneration) break
                        }
                    } finally {
                        producer.cancel()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (gen == speechGeneration) {
                    state = state.copy(errorMessage = "Speech failed: ${describeError(t)}")
                }
            } finally {
                if (gen == speechGeneration) {
                    wakeCooldownUntilMs = System.currentTimeMillis() + 450L
                    state = state.copy(speaking = false, speakingLabel = null, speakingText = null)
                    syncWakeListener()
                }
            }
        }
        speechJob = job
        return job
    }

    // ────────────────────────────── Wake word (desktop first) ──────────────────────────────

    fun setWakeWordEnabled(enabled: Boolean) {
        if (!platform.supportsWakeWord) return
        val token = ++wakeToggleToken
        if (enabled) {
            if (!state.modelLoaded || sttEngine == null) {
                state = state.copy(
                    wakeWordEnabled = false,
                    wakeWordListening = false,
                    wakeWordStatus = "Off",
                    wakeWordError = "Load the STT model before enabling the wake word.",
                )
                return
            }
            wakeCaptureBlocked = false
            wakeAwaitingCommand = false
            wakeAwaitingJob?.cancel()
            wakeAwaitingJob = null
            wakePermissionPending = true
            state = state.copy(
                wakeWordEnabled = true,
                wakeWordAwaitingCommand = false,
                wakeWordError = null,
                wakeWordStatus = "Waiting for microphone permission…",
            )
            // Calls back immediately on desktop; Android may show the runtime microphone dialog first.
            platform.requestMicPermission { granted ->
                if (token != wakeToggleToken) return@requestMicPermission
                wakePermissionPending = false
                scope.launch {
                    if (!granted) {
                        state = state.copy(
                            wakeWordEnabled = false,
                            wakeWordListening = false,
                            wakeWordAwaitingCommand = false,
                            wakeWordStatus = "Off",
                            wakeWordError = "Microphone permission is required for the wake word.",
                        )
                        persist()
                        return@launch
                    }
                    if (token != wakeToggleToken) return@launch
                    wakeCaptureBlocked = false
                    wakeAwaitingCommand = false
                    wakeAwaitingJob?.cancel()
                    wakeAwaitingJob = null
                    state = state.copy(
                        wakeWordEnabled = true,
                        wakeWordAwaitingCommand = false,
                        wakeWordError = null,
                        wakeWordStatus = "Starting listener…",
                    )
                    persist()
                    syncWakeListener()
                }
            }
        } else {
            wakePermissionPending = false
            wakeAwaitingJob?.cancel()
            wakeAwaitingJob = null
            wakeAwaitingCommand = false
            stopWakeCaptureInternal(updateStatus = false)
            runCatching { platform.releaseWakeWord() }
            state = state.copy(
                wakeWordEnabled = false,
                wakeWordListening = false,
                wakeWordAwaitingCommand = false,
                wakeWordStatus = "Off",
                wakeWordError = null,
            )
            persist()
        }
    }

    private fun wakePausedStatus(): String = when {
        wakePermissionPending -> "Waiting for microphone permission…"
        !state.modelLoaded -> "Paused — load the STT model"
        state.loadingModel -> "Paused while loading the STT model…"
        state.recording -> "Paused while recording…"
        state.speaking -> "Paused while speaking…"
        state.thinking || state.llmLoading -> "Paused while thinking…"
        state.busy -> "Paused while working…"
        wakeSegmentBusy -> "Checking wake word…"
        else -> "Paused"
    }

    private fun syncWakeListener() {
        if (!initialized || !platform.supportsWakeWord) return
        val want = state.wakeWordEnabled &&
            !wakePermissionPending &&
            !wakeCaptureBlocked &&
            state.modelLoaded &&
            sttEngine != null &&
            !state.loadingModel &&
            !state.busy &&
            !state.recording &&
            !state.thinking &&
            !state.speaking &&
            !state.llmLoading &&
            !wakeSegmentBusy &&
            System.currentTimeMillis() >= wakeCooldownUntilMs
        if (want && !wakeCaptureActive) {
            startWakeCaptureInternal()
        } else if (!want && wakeCaptureActive) {
            stopWakeCaptureInternal(updateStatus = true, status = wakePausedStatus())
        } else if (!want && !wakeSegmentBusy && state.wakeWordEnabled && !wakeCaptureBlocked) {
            val paused = wakePausedStatus()
            if (state.wakeWordListening || state.wakeWordStatus != paused) {
                state = state.copy(wakeWordListening = false, wakeWordStatus = paused)
            }
        }
    }

    private fun startWakeCaptureInternal() {
        if (wakeCaptureActive || wakeCaptureBlocked) return
        wakeCaptureActive = true
        val status = if (wakeAwaitingCommand) {
            "Listening for your command…"
        } else {
            "Listening for ${UiState.WAKE_WORD_PHRASE}…"
        }
        state = state.copy(wakeWordListening = true, wakeWordStatus = status, wakeWordError = null)
        val maxSegmentMs = if (wakeAwaitingCommand) WAKE_COMMAND_MAX_MS else WAKE_LISTEN_MAX_MS
        val silenceMs = if (wakeAwaitingCommand) WAKE_COMMAND_SILENCE_MS else WAKE_LISTEN_SILENCE_MS
        val started = runCatching {
            platform.startWakeCapture(
                onSegment = { audio -> scope.launch { onWakeSegment(audio) } },
                onError = { message ->
                    scope.launch {
                        wakeCaptureActive = false
                        wakeCaptureBlocked = true
                        if (state.wakeWordEnabled) {
                            state = state.copy(
                                wakeWordListening = false,
                                wakeWordStatus = "Wake word paused",
                                wakeWordError = message,
                            )
                        }
                    }
                },
                maxSegmentMs = maxSegmentMs,
                silenceMs = silenceMs,
                padMs = WAKE_PAD_MS,
            )
        }
        if (started.isFailure) {
            val message = started.exceptionOrNull()?.message ?: "Could not start the wake listener."
            wakeCaptureActive = false
            wakeCaptureBlocked = true
            state = state.copy(
                wakeWordListening = false,
                wakeWordStatus = "Wake word paused",
                wakeWordError = message,
            )
        }
    }

    private fun stopWakeCaptureInternal(updateStatus: Boolean = false, status: String? = null) {
        val wasActive = wakeCaptureActive
        wakeCaptureActive = false
        if (wasActive) runCatching { platform.stopWakeCapture() }
        if (updateStatus && (state.wakeWordListening || status != null)) {
            state = state.copy(
                wakeWordListening = false,
                wakeWordStatus = status ?: state.wakeWordStatus,
            )
        }
    }

    /** Stop listening before a user action (PTT, typed command, WAV file, TTS) so the mic is free. */
    private fun interruptWakeForUserActivity() {
        if (!platform.supportsWakeWord) return
        if (wakeAwaitingCommand) {
            wakeAwaitingCommand = false
            wakeAwaitingJob?.cancel()
            wakeAwaitingJob = null
            state = state.copy(wakeWordAwaitingCommand = false)
        }
        if (wakeCaptureActive) {
            stopWakeCaptureInternal(updateStatus = true, status = wakePausedStatus())
        } else if (state.wakeWordEnabled && state.wakeWordListening) {
            state = state.copy(wakeWordListening = false, wakeWordStatus = wakePausedStatus())
        }
    }

    private fun onWakeSegment(audio: PcmAudio) {
        scope.launch {
            if (wakeSegmentBusy || !state.wakeWordEnabled || !platform.supportsWakeWord) return@launch
            wakeSegmentBusy = true
            stopWakeCaptureInternal(updateStatus = true, status = "Checking for “${UiState.WAKE_WORD_PHRASE}”…")
            try {
                processWakeSegment(audio)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                println("Athina wake: check failed: ${t.message}")
            } finally {
                wakeSegmentBusy = false
                syncWakeListener()
            }
        }
    }

    private suspend fun processWakeSegment(audio: PcmAudio) {
        val engine = sttEngine ?: return
        if (!state.wakeWordEnabled) return
        if (wakeAwaitingCommand) {
            wakeAwaitingCommand = false
            wakeAwaitingJob?.cancel()
            wakeAwaitingJob = null
            state = state.copy(wakeWordAwaitingCommand = false)
            transcribeInternal(audio, "Wake word")
            return
        }
        val mark = TimeSource.Monotonic.markNow()
        val transcript = withContext(Dispatchers.Default) {
            runCatching { engine.transcribe(audio, TranscribeOptions(language = "el", clean = false)) }.getOrNull()
        }
        val text = transcript?.text?.trim().orEmpty()
        println(
            "Athina wake: heard '$text' (${formatOneDecimal(audio.durationSeconds)}s audio, " +
                "${mark.elapsedNow().inWholeMilliseconds}ms)",
        )
        if (text.isEmpty()) return
        val match = WakeWordMatcher.match(text, UiState.WAKE_WORD_PHRASE) ?: return
        if (!state.wakeWordEnabled) return
        var usedTranscript = transcript!!
        var remainder = match.remainder
        if (remainder.isNotBlank() && !SpeechLanguages.isGreek(remainder)) {
            // The wake phrase is Greek but the command may be English; re-run auto-detect for a better remainder.
            val auto = withContext(Dispatchers.Default) {
                runCatching { engine.transcribe(audio, TranscribeOptions(language = null, clean = false)) }.getOrNull()
            }
            val autoText = auto?.text?.trim().orEmpty()
            val autoMatch = if (autoText.isNotEmpty()) WakeWordMatcher.match(autoText, UiState.WAKE_WORD_PHRASE) else null
            if (auto != null && autoMatch != null) {
                usedTranscript = auto
                remainder = autoMatch.remainder
            }
        }
        println("Athina wake: matched “${UiState.WAKE_WORD_PHRASE}”; remainder='${remainder}'")
        if (remainder.isNotBlank()) {
            wakeAwaitingCommand = false
            state = state.copy(wakeWordAwaitingCommand = false)
            commitWakeTranscript(remainder, usedTranscript, audio)
        } else {
            wakeAwaitingCommand = true
            state = state.copy(
                wakeWordAwaitingCommand = true,
                wakeWordStatus = "Yes? Listening for your command…",
            )
            wakeAwaitingJob?.cancel()
            wakeAwaitingJob = scope.launch {
                delay(UiState.WAKE_FOLLOWUP_WINDOW_MS)
                if (wakeAwaitingCommand) {
                    wakeAwaitingCommand = false
                    state = state.copy(wakeWordAwaitingCommand = false)
                    if (state.wakeWordEnabled) {
                        if (wakeCaptureActive) {
                            state = state.copy(wakeWordStatus = "Listening for ${UiState.WAKE_WORD_PHRASE}…")
                        } else {
                            syncWakeListener()
                        }
                    }
                }
            }
        }
    }

    private fun commitWakeTranscript(text: String, transcript: com.tkleisas.athina.speech.core.Transcript, audio: PcmAudio) {
        val audioSeconds = audio.durationSeconds
        val elapsedMs = transcript.processingMs.coerceAtLeast(1L)
        val language = state.language
        val style = state.style
        val last = LastResult(
            text = text,
            source = "Wake word",
            audioSeconds = audioSeconds,
            elapsedMs = elapsedMs,
            language = language,
            style = style,
        )
        val entry = HistoryEntry(
            id = nextHistoryId++,
            text = text,
            source = "Wake word",
            audioSeconds = audioSeconds,
            elapsedMs = elapsedMs,
            language = language,
            style = style,
            timeLabel = platform.nowLabel(),
        )
        state = state.copy(
            transcript = text,
            lastResult = last,
            history = (listOf(entry) + state.history).take(SessionStore.MAX_RECENT_HISTORY),
            errorMessage = null,
            copied = false,
        )
        saveSession()
        handleUserCommand(text, SpeechLanguages.detect(text))
    }

    // ────────────────────────────── Transcript helpers ──────────────────────────────

    fun showHistory(entry: HistoryEntry) {
        state = state.copy(
            transcript = entry.text,
            lastResult = LastResult(
                text = entry.text,
                source = entry.source,
                audioSeconds = entry.audioSeconds,
                elapsedMs = entry.elapsedMs,
                language = entry.language,
                style = entry.style,
            ),
            copied = false,
        )
    }

    fun clearHistory() {
        state = state.copy(history = emptyList())
        saveSession()
    }

    fun copyTranscript() {
        val text = state.transcript
        if (text.isBlank()) return
        if (platform.copyToClipboard(text)) {
            state = state.copy(copied = true)
            scope.launch {
                delay(1_600)
                state = state.copy(copied = false)
            }
        }
    }

    fun copyReply() {
        val text = state.replyText
        if (text.isBlank()) return
        if (platform.copyToClipboard(text)) {
            state = state.copy(replyCopied = true)
            scope.launch {
                delay(1_600)
                state = state.copy(replyCopied = false)
            }
        }
    }

    fun dismissError() {
        state = state.copy(errorMessage = null)
    }

    fun shutdown() {
        recordTimerJob?.cancel()
        recordTimerJob = null
        speechGeneration++
        turnGeneration++
        progressCueJob?.cancel()
        progressCueJob = null
        turnJob?.cancel()
        turnJob = null
        wakeAwaitingJob?.cancel()
        wakeAwaitingJob = null
        wakeAwaitingCommand = false
        wakeCaptureActive = false
        runCatching { platform.releaseWakeWord() }
        runCatching { platform.setWakeWordStopCallback(null) }
        speechJob?.cancel()
        speechJob = null
        ttsLoadJob?.cancel()
        ttsLoadJob = null
        saveSession()
        runCatching { platform.stopPlayback() }
        runCatching { platform.cancelRecording() }
        scope.cancel()
        sttEngine?.let { runCatching { it.close() } }
        sttEngine = null
        ttsEngine?.let { runCatching { it.close() } }
        ttsEngine = null
        localLlm?.let { runCatching { it.close() } }
        localLlm = null
        localLlmPath = null
        localLlmContext = 0
    }

    companion object {
        private val EMPTY_TOOLS = ToolRegistry(emptyList())

        private const val WAKE_LISTEN_MAX_MS = 20_000
        private const val WAKE_LISTEN_SILENCE_MS = 1_200
        private const val WAKE_COMMAND_MAX_MS = 30_000
        private const val WAKE_COMMAND_SILENCE_MS = 1_800
        private const val WAKE_PAD_MS = 300

        private const val NO_TOOL_SYSTEM_PROMPT =
            "You are Athina (Αθηνά), a concise voice assistant. Reply in the user's language (English or Greek) " +
                "in 1-3 short spoken sentences, with no markdown. If the user asks for current or web information, " +
                "say you need to search online."

        private val TOOL_INTENT_WORDS = listOf(
            "time", "date", "day", "today", "tomorrow", "yesterday", "clock", "calendar",
            "search", "google", "look up", "lookup", "browse", "website", "web page", "webpage", "online",
            "internet", "latest", "newest", "recent", "news", "current", "price", "cost", "weather", "forecast",
            "temperature", "rain", "snow", "wind", "humidity", "sunny", "cloudy", "storm", "football",
            "soccer", "match", "match results", "standings", "league", "sports results",
            "release", "released", "stock", "exchange rate", "who won", "what happened", "2026", "2027",
            "visit", "fetch", "open the page", "read the page", "this page", "this article", "this link",
            "http://", "https://", "www.", "example.com", "wikipedia", "άρθρο", "αρθρο", "σύνδεσμο", "συνδεσμο",
            "remember", "recall", "forget", "memory", "memorize", "remind",
            "favorite", "favourite", "my name", "about me", "know about me", "who am i", "call me",
            "what did i", "do you remember",
            "ώρα", "ωρα", "ημερομηνία", "ημερομηνια", "μέρα", "μερα", "σήμερα", "σημερα", "αύριο", "αυριο",
            "ψάξε", "ψαξε", "αναζήτησ", "αναζητησ", "γκουγκλ", "διαδίκτυ", "διαδικτυ", "ίντερνετ", "ιντερνετ",
            "ιστοσελίδ", "ιστοσελιδ", "σελίδα", "σελιδα", "σύνδεσμ", "συνδεσμ", "νέα", "νεα", "ειδήσεις", "ειδησεις",
            "τελευταία", "τελευταια", "πρόσφατ", "προσφατ", "τιμή", "τιμη", "κόστος", "κοστος", "καιρ",
            "πρόγνωση", "προγνωση", "κυκλοφόρησ", "κυκλοφορησ", "αποτέλεσμα", "αποτελεσμα", "σκορ", "κερδίσει", "κερδισει",
            "συνέβη", "συνεβη", "άνοιξε", "ανοιξε", "διάβασε", "διαβασε", "επίσκεψη", "επισκεψη", "δείξε", "δειξε",
            "θερμοκρασ", "βροχ", "χιον", "άνεμ", "ανεμ", "υγρασία", "υγρασια",
            "ηλιοφάνεια", "ηλιοφανεια", "συννεφ", "καταιγίδ", "καταιγιδ", "ποδόσφαιρο", "ποδοσφαιρο",
            "αγών", "αγων", "βαθμολογία", "βαθμολογια", "πρωτάθλημα", "πρωταθλημα",
            "location", "where am i", "my location", "current location", "coordinates", "gps", "address",
            "which city", "what city", "nearby", "near me", "nearest", "around me", "local time", "timezone",
            "τοποθεσία", "τοποθεσια", "πού είμαι", "που είμαι", "θέση μου", "θεση μου", "διεύθυνση", "διευθυνση",
            "συντεταγμένες", "συντεταγμενες", "ποια πόλη", "ποια πολη", "σε ποια πόλη", "σε ποια πολη",
            "κοντά μου", "κοντα μου", "κοντιν", "γύρω μου", "γυρω μου", "ζώνη ώρας", "ζωνη ωρας",
            "θυμάσαι", "θυμασαι", "θυμηθείς", "θυμηθεις", "θυμίζω", "θυμιζω", "ξέχνα", "ξεχνα", "ξεχάσεις", "ξεχασεις",
            "μνήμη", "μνημη", "υπενθύμιση", "υπενθυμιση",
            "αγαπημέν", "αγαπημεν", "όνομά", "ονομα", "για μένα", "για μενα", "ποιος είμαι", "ποια είμαι",
        )

        private val URL_INTENT = Regex(
            """(?i)(https?://|www\.|\b[a-z0-9][a-z0-9-]*\.(?:com|org|net|gr|io|ai|edu|gov|info|dev|app|co\.uk)\b)""",
        )

        /** Lightweight on-device routing: avoid paying the ~300-token tool prompt cost for plain chat. */
        internal fun likelyNeedsTools(text: String): Boolean {
            val lower = text.lowercase()
            return TOOL_INTENT_WORDS.any { lower.contains(it) } || URL_INTENT.containsMatchIn(lower)
        }

        private fun describeError(error: Throwable): String =
            error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName ?: "unknown error"

        fun formatDuration(seconds: Double): String {
            if (seconds < 60.0) return "${formatOneDecimal(seconds)} s"
            val total = seconds.toInt()
            return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
        }

        fun formatOneDecimal(value: Double): String {
            val tenths = (value * 10.0 + 0.5).toInt()
            return "${tenths / 10}.${tenths % 10}"
        }

        fun formatRecordTime(seconds: Double): String {
            val totalTenths = (seconds * 10.0 + 0.5).toInt()
            val mins = totalTenths / 600
            val secs = (totalTenths / 10) % 60
            val tenth = totalTenths % 10
            return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}.$tenth"
        }
    }
}
