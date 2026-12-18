package com.tkleisas.athina

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tkleisas.athina.agent.AgentEvent
import com.tkleisas.athina.agent.AgentRuntime
import com.tkleisas.athina.agent.BuiltinTools
import com.tkleisas.athina.agent.MemoryStore
import com.tkleisas.athina.agent.ToolRegistry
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

    fun initialize() {
        if (initialized) return
        initialized = true

        persisted = settingsStore.load()
        val profiles = SettingsStore.mergeProfiles(persisted)
        val activeId = persisted.activeProfileId.takeIf { id -> profiles.any { it.id == id } } ?: LlmCatalog.ON_DEVICE_ID
        val detectedLlmPath = platform.suggestedLlmModelPath()
        val detectedSttPath = platform.suggestedSttModelPath()
        val detectedTtsDir = platform.suggestedTtsDir()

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
        if (version.isNotEmpty() && detectedSttPath != null) loadSttInternal(detectedSttPath)
        if (detectedTtsDir != null) loadTts(detectedTtsDir)
        // Refresh approximate location silently on launch if permission is already granted.
        if (state.locationContextEnabled && platform.supportsLocation && platform.hasLocationPermission()) {
            scope.launch { fetchLocation() }
        }
    }

    private fun persist() {
        if (initialized) settingsStore.save(state)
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
        val old = sttEngine
        sttEngine = null
        state = state.copy(
            modelLoaded = false,
            modelLoadedName = null,
            errorMessage = null,
            busyLabel = null,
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

    // ────────────────────────────── Recording & WAV input ──────────────────────────────

    fun pickAudioAndTranscribe() {
        if (state.interactionLocked) return
        if (!state.modelLoaded || sttEngine == null) {
            state = state.copy(errorMessage = "Load the STT model before transcribing.")
            return
        }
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
                        history = (listOf(entry) + state.history).take(40),
                        errorMessage = null,
                    )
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
    }

    /** Changes the on-device llama.cpp context window; the GGUF is reloaded on the next on-device turn. */
    fun setContextTokens(tokens: Int) {
        val clamped = tokens.coerceIn(UiState.MIN_CONTEXT_TOKENS, UiState.MAX_CONTEXT_TOKENS)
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
    }

    private fun resolveLocalModelPath(profile: ModelProfile): String? {
        profile.localModelPath.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        state.llmModelPath?.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        return platform.suggestedLlmModelPath()
    }

    private fun profileDisplayName(profile: ModelProfile): String = when (profile.kind) {
        ModelKind.LLAMACPP -> profile.model.ifBlank { "Qwen3.5-2B" }
        ModelKind.HTTP -> profile.model.trim().ifBlank { profile.label }
    }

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
        val contextSize = state.contextTokens.coerceIn(UiState.MIN_CONTEXT_TOKENS, UiState.MAX_CONTEXT_TOKENS)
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
            try {
                val result = runtime.run(modelId, systemForTurn, historySnapshot, text) { event ->
                    if (myTurn == turnGeneration) handleAgentEvent(event, profile)
                }
                notifyJob?.cancel()
                if (myTurn != turnGeneration) return@launch
                conversationHistory += result.newMessages
                val trimmedHistory = selectHistoryWindow(conversationHistory.toList(), historyWindow)
                conversationHistory.clear()
                conversationHistory.addAll(trimmedHistory)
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
            }.onFailure { error ->
                state = state.copy(
                    ttsLoading = false,
                    ttsLoaded = ttsEngine != null,
                    ttsError = "Could not load TTS model: ${describeError(error)}",
                )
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
        state = state.copy(
            speaking = false,
            speakingLabel = null,
            speakingText = null,
            thinking = false,
            llmLoading = false,
        )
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
                    state = state.copy(speaking = false, speakingLabel = null, speakingText = null)
                }
            }
        }
        speechJob = job
        return job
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
        speechJob?.cancel()
        speechJob = null
        ttsLoadJob?.cancel()
        ttsLoadJob = null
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

        private const val NO_TOOL_SYSTEM_PROMPT =
            "You are Athina (Αθηνά), a concise voice assistant. Reply in the user's language (English or Greek) " +
                "in 1-3 short spoken sentences, with no markdown."

        private val TOOL_INTENT_WORDS = listOf(
            "time", "date", "day", "today", "tomorrow", "yesterday", "clock", "calendar",
            "remember", "recall", "forget", "memory", "memorize", "remind",
            "favorite", "favourite", "my name", "about me", "know about me", "who am i", "call me",
            "what did i", "do you remember",
            "ώρα", "ωρα", "ημερομηνία", "ημερομηνια", "μέρα", "μερα", "σήμερα", "σημερα", "αύριο", "αυριο",
            "location", "where am i", "my location", "current location", "coordinates", "gps", "address",
            "which city", "what city", "nearby", "near me", "nearest", "around me", "local time", "timezone",
            "τοποθεσία", "τοποθεσια", "πού είμαι", "που είμαι", "θέση μου", "θεση μου", "διεύθυνση", "διευθυνση",
            "συντεταγμένες", "συντεταγμενες", "ποια πόλη", "ποια πολη", "σε ποια πόλη", "σε ποια πολη",
            "κοντά μου", "κοντα μου", "κοντιν", "γύρω μου", "γυρω μου", "ζώνη ώρας", "ζωνη ωρας",
            "θυμάσαι", "θυμασαι", "θυμηθείς", "θυμηθεις", "θυμίζω", "θυμιζω", "ξέχνα", "ξεχνα", "ξεχάσεις", "ξεχασεις",
            "μνήμη", "μνημη", "υπενθύμιση", "υπενθυμιση",
            "αγαπημέν", "αγαπημεν", "όνομά", "ονομα", "για μένα", "για μενα", "ποιος είμαι", "ποια είμαι",
        )

        /** Lightweight on-device routing: avoid paying the ~300-token tool prompt cost for plain chat. */
        internal fun likelyNeedsTools(text: String): Boolean {
            val lower = text.lowercase()
            return TOOL_INTENT_WORDS.any { lower.contains(it) }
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
