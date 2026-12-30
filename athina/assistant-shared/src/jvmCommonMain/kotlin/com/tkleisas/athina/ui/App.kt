package com.tkleisas.athina.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tkleisas.athina.AgentStepView
import com.tkleisas.athina.AppController
import com.tkleisas.athina.HistoryEntry
import com.tkleisas.athina.LanguageOption
import com.tkleisas.athina.ProgressVoiceMode
import com.tkleisas.athina.SpeechPlatform
import com.tkleisas.athina.StepState
import com.tkleisas.athina.TranscriptStyle
import com.tkleisas.athina.UiState
import com.tkleisas.athina.describeDeviceLocation
import com.tkleisas.athina.llm.ModelKind
import com.tkleisas.athina.llm.ModelProfile
import com.tkleisas.athina.rememberSpeechPlatform
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun App() {
    val platform = rememberSpeechPlatform()
    val controller = remember(platform) { AppController(platform) }
    LaunchedEffect(controller) { controller.initialize() }
    DisposableEffect(controller) {
        onDispose { controller.shutdown() }
    }
    LocalSpeechTheme {
        AppScreen(controller, platform)
    }
}

@Composable
private fun AppScreen(controller: AppController, platform: SpeechPlatform) {
    val state = controller.state
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(AppColors.BackgroundTop, AppColors.BackgroundBottom))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val accentCenter = Offset(size.width * 0.12f, size.height * 0.02f)
            val accentRadius = size.width * 0.55f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(AppColors.Accent.copy(alpha = 0.11f), Color.Transparent),
                    center = accentCenter,
                    radius = accentRadius,
                ),
                radius = accentRadius,
                center = accentCenter,
            )
            val warmCenter = Offset(size.width * 0.95f, size.height * 0.95f)
            val warmRadius = size.width * 0.45f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(AppColors.Warm.copy(alpha = 0.05f), Color.Transparent),
                    center = warmCenter,
                    radius = warmRadius,
                ),
                radius = warmRadius,
                center = warmCenter,
            )
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            val wide = maxWidth >= 840.dp
            if (wide) {
                WideContent(controller, platform, state, maxWidth)
            } else {
                NarrowContent(controller, platform, state)
            }
        }
    }
}

@Composable
private fun WideContent(controller: AppController, platform: SpeechPlatform, state: UiState, maxWidth: Dp) {
    val leftWidth = if (maxWidth >= 1180.dp) 440.dp else 370.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 20.dp)) {
        AppHeader(state, platform, compact = false)
        Spacer(Modifier.height(16.dp))
        state.errorMessage?.let { message ->
            ErrorBanner(message, controller::dismissError)
            Spacer(Modifier.height(14.dp))
        }
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .width(leftWidth)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SttModelCard(controller, platform, state)
                InputCard(controller, platform, state)
                VoiceCard(controller, platform, state)
                AgentCard(controller, platform, state)
                OptionsCard(controller, state)
                Spacer(Modifier.height(2.dp))
            }
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TranscriptCard(controller, state, Modifier.weight(1.65f).fillMaxWidth())
                HistoryCard(controller, state, Modifier.weight(0.7f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun NarrowContent(controller: AppController, platform: SpeechPlatform, state: UiState) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
        AppHeader(state, platform, compact = true)
        Spacer(Modifier.height(14.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            state.errorMessage?.let { message ->
                item(key = "error") { ErrorBanner(message, controller::dismissError) }
            }
            item(key = "model") { SttModelCard(controller, platform, state) }
            item(key = "input") { InputCard(controller, platform, state) }
            item(key = "transcript") {
                TranscriptCard(controller, state, Modifier.fillMaxWidth().height(680.dp))
            }
            item(key = "voice") { VoiceCard(controller, platform, state) }
            item(key = "agent") { AgentCard(controller, platform, state) }
            item(key = "options") { OptionsCard(controller, state) }
            item(key = "history") {
                HistoryCard(controller, state, Modifier.fillMaxWidth().height(280.dp))
            }
        }
    }
}

@Composable
private fun AppHeader(state: UiState, platform: SpeechPlatform, compact: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(AppColors.Accent, AppColors.AccentDeep))),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(AppIcon.Wave, Modifier.size(26.dp), AppColors.AccentInk)
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Athina",
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
                    color = AppColors.TextPrimary,
                )
                Spacer(Modifier.width(9.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = AppColors.Accent.copy(alpha = 0.14f)) {
                    Text(
                        text = "ΑΘΗΝΆ",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                        color = AppColors.Accent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (compact) {
                    "English & Greek · on-device voice"
                } else {
                    "English & Greek voice assistant · on-device STT + TTS · local or remote LLM"
                },
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact) {
            StatusPill(
                text = if (state.modelLoaded) "STT READY" else "STT NOT LOADED",
                dotColor = if (state.modelLoaded) AppColors.Success else AppColors.Warm,
            )
            Spacer(Modifier.width(8.dp))
        }
        StatusPill(
            text = "${state.platformName.uppercase()} · v${state.engineVersion.ifBlank { "…" }}",
            dotColor = AppColors.Accent,
        )
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = AppColors.ErrorBg,
        border = BorderStroke(1.dp, AppColors.ErrorBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(24.dp).clip(CircleShape).background(AppColors.Error.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("!", style = MaterialTheme.typography.labelLarge, color = AppColors.Error, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(11.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            GhostButton("Dismiss", onDismiss, icon = AppIcon.Close, tint = AppColors.Error)
        }
    }
}

@Composable
private fun SttModelCard(controller: AppController, platform: SpeechPlatform, state: UiState) {
    PanelCard {
        SectionHeader(
            icon = AppIcon.Model,
            title = "Speech-to-text · Cohere",
            trailing = {
                val (label, color) = when {
                    state.loadingModel -> "LOADING" to AppColors.Warm
                    state.modelLoaded -> "LOADED" to AppColors.Success
                    else -> "NOT LOADED" to AppColors.TextMuted
                }
                StatusPill(text = label, dotColor = color)
            },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = state.modelFileName ?: "No STT model file yet",
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = state.modelPath ?: "Import a Cohere Transcribe 2 Nano GGUF file to begin.",
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Cohere Transcribe 2 Nano · 450M params · 14 languages including English & Greek",
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        if (state.loadingModel) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = AppColors.Accent,
                trackColor = AppColors.CardSoft,
            )
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryActionButton(
                text = if (state.modelLoaded) "Reload" else "Load STT",
                onClick = { controller.loadModel() },
                icon = AppIcon.Bolt,
                enabled = !state.interactionLocked && state.modelPath != null,
                modifier = Modifier.weight(1f),
            )
            SecondaryActionButton(
                text = "Import .gguf",
                onClick = controller::importModel,
                icon = AppIcon.Folder,
                enabled = !state.interactionLocked,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.modelLoaded) {
            Spacer(Modifier.height(4.dp))
            GhostButton(
                text = "Unload STT",
                onClick = controller::unloadModel,
                enabled = !state.interactionLocked,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        if (!state.modelLoaded && !state.loadingModel) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = AppColors.CardSoft,
                border = BorderStroke(1.dp, AppColors.Border),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        text = "Where the STT model lives",
                        style = MaterialTheme.typography.labelSmall,
                        color = AppColors.Accent,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = platform.sttLocationHint(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        color = AppColors.TextSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Only Cohere GGUF models are supported (Q4_K_M ≈ 335 MB, Q8_0 ≈ 528 MB).",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceCard(controller: AppController, platform: SpeechPlatform, state: UiState) {
    PanelCard {
        SectionHeader(
            icon = AppIcon.Volume,
            title = "Voice · Supertonic 3",
            trailing = {
                val (label, color) = when {
                    state.ttsLoading -> "LOADING" to AppColors.Warm
                    state.ttsLoaded -> "READY" to AppColors.Success
                    else -> "NOT FOUND" to AppColors.TextMuted
                }
                StatusPill(text = label, dotColor = color)
            },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Supertonic 3 · 99M params · 31 languages incl. English & Greek · 44.1 kHz on-device",
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.ttsDir ?: platform.ttsLocationHint(),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            color = AppColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        state.ttsError?.let { error ->
            Spacer(Modifier.height(6.dp))
            Text(error, style = MaterialTheme.typography.bodySmall, color = AppColors.Error)
        }
        if (state.ttsLoading) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = AppColors.Accent,
                trackColor = AppColors.CardSoft,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("Voice", style = MaterialTheme.typography.labelMedium, color = AppColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        val voices = state.ttsVoices
        if (state.ttsLoaded && voices.isNotEmpty()) {
            val female = voices.filter { it.id.startsWith("F", ignoreCase = true) }
            val male = voices.filter { !it.id.startsWith("F", ignoreCase = true) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (female.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        female.forEach { voice ->
                            ChoiceChip(
                                text = voice.id,
                                selected = state.ttsVoice == voice.id,
                                onClick = { controller.selectVoice(voice.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (male.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        male.forEach { voice ->
                            ChoiceChip(
                                text = voice.id,
                                selected = state.ttsVoice == voice.id,
                                onClick = { controller.selectVoice(voice.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = if (state.ttsLoading) "Loading voices…" else "F1–F5 (female) and M1–M5 (male) appear here once the Supertonic 3 folder is found.",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextMuted,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", style = MaterialTheme.typography.labelMedium, color = AppColors.TextSecondary, modifier = Modifier.weight(1f))
            Text(
                text = formatSpeed(state.ttsSpeed),
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = AppColors.TextSecondary,
            )
        }
        AppSlider(
            value = state.ttsSpeed,
            onValueChange = controller::updateTtsSpeed,
            valueRange = 0.75f..1.5f,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        ToggleRow(
            title = "Echo transcript",
            description = "Speak the recognized text back before the agent answers.",
            checked = state.echoTranscript,
            onCheckedChange = controller::setEchoTranscript,
        )
        Spacer(Modifier.height(12.dp))
        val speechBusy = state.speaking || state.thinking
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryActionButton(
                text = if (speechBusy) "Stop" else "Test voice",
                onClick = { if (speechBusy) controller.stopSpeaking() else controller.testVoice() },
                icon = if (speechBusy) AppIcon.Stop else AppIcon.Volume,
                enabled = speechBusy || state.ttsLoaded || state.ttsLoading,
                modifier = Modifier.weight(1f),
            )
            SecondaryActionButton(
                text = "Reload",
                onClick = controller::reloadTts,
                icon = AppIcon.Bolt,
                enabled = !state.interactionLocked && !state.ttsLoading,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        SecondaryActionButton(
            text = "Import folder",
            onClick = controller::importTtsFolder,
            icon = AppIcon.Folder,
            enabled = !state.interactionLocked && !state.thinking && !state.speaking && !state.ttsLoading,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                state.ttsLoaded -> "ONNX Runtime on CPU · compact int8 weights on Android, fp32 on desktop · F2 is the default voice."
                state.platformName == "Android" -> "Import the compact int8 Supertonic 3 folder, or place it in the app's files/tts/supertonic-3/ directory (see README)."
                else -> "Import a Supertonic 3 folder (ONNX models + voice_styles/*.json), or use models/tts/supertonic-3."
            },
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextMuted,
        )
    }
}

@Composable
private fun AgentCard(controller: AppController, platform: SpeechPlatform, state: UiState) {
    val profile = state.activeProfile
    PanelCard {
        SectionHeader(
            icon = AppIcon.Sparkle,
            title = "Agent · model & tools",
            trailing = {
                val (label, color) = when {
                    state.llmLoading -> "LOADING" to AppColors.Warm
                    state.thinking -> "THINKING" to AppColors.Warm
                    state.agentEnabled -> "ON" to AppColors.Success
                    else -> "OFF" to AppColors.TextMuted
                }
                StatusPill(text = label, dotColor = color)
            },
        )
        Spacer(Modifier.height(10.dp))
        ToggleRow(
            title = "Use an LLM agent",
            description = "Run tools (time, location, memory, web) and answer through the selected model. Turn off to only echo transcripts.",
            checked = state.agentEnabled,
            onCheckedChange = controller::setAgentEnabled,
        )
        Spacer(Modifier.height(12.dp))
        FieldLabel("Model profile")
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.profiles.forEach { item ->
                ChoiceChip(
                    text = item.label,
                    selected = item.id == state.activeProfileId,
                    onClick = { controller.selectProfile(item.id) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when (profile.kind) {
            ModelKind.LLAMACPP -> LocalLlmSummary(controller, platform, state, profile)
            ModelKind.HTTP -> HttpLlmFields(controller, profile)
        }
        Spacer(Modifier.height(10.dp))
        FieldLabel("System prompt")
        Spacer(Modifier.height(4.dp))
        AppTextField(
            value = state.systemPrompt,
            onValueChange = controller::updateSystemPrompt,
            singleLine = false,
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        FieldLabel("Spoken progress")
        Spacer(Modifier.height(6.dp))
        SegmentedSelector(
            options = ProgressVoiceMode.entries,
            selected = state.progressVoiceMode,
            label = { it.label },
            onSelect = controller::setProgressVoiceMode,
        )
        Spacer(Modifier.height(5.dp))
        Text(state.progressVoiceMode.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                FieldLabel("Max tool steps")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Tool-call rounds allowed per command (${UiState.MIN_TOOL_STEPS}–${UiState.MAX_TOOL_STEPS}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextMuted,
                )
            }
            GhostButton(
                text = "−",
                onClick = { controller.setMaxToolSteps(state.maxToolSteps - 1) },
                enabled = state.maxToolSteps > UiState.MIN_TOOL_STEPS,
            )
            Text(
                text = state.maxToolSteps.toString(),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(32.dp),
            )
            GhostButton(
                text = "+",
                onClick = { controller.setMaxToolSteps(state.maxToolSteps + 1) },
                enabled = state.maxToolSteps < UiState.MAX_TOOL_STEPS,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(5, 10, 20, 50).forEach { preset ->
                ChoiceChip(
                    text = preset.toString(),
                    selected = state.maxToolSteps == preset,
                    onClick = { controller.setMaxToolSteps(preset) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                FieldLabel("On-device context window")
                Spacer(Modifier.height(2.dp))
                val maxContext = controller.maxContextTokensForActiveProfile()
                Text(
                    text = if (maxContext < UiState.MAX_CONTEXT_TOKENS) {
                        "Qwen3.5-2B supports up to 256K; Athina caps it at 32K. The selected 8B full-attention model is capped at ${maxContext / 1024}K to avoid running out of memory."
                    } else {
                        "Qwen3.5-2B supports up to 256K; Athina caps it at 32K. Larger windows use more RAM and reload the model."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextMuted,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            UiState.CONTEXT_PRESETS.forEach { preset ->
                ChoiceChip(
                    text = "${preset / 1024}K",
                    selected = state.contextTokens == preset,
                    onClick = { controller.setContextTokens(preset) },
                    enabled = !state.thinking && !state.llmLoading && preset <= controller.maxContextTokensForActiveProfile(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Column {
            FieldLabel("Conversation history")
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Recent messages kept for context (whole turns, default 64). On-device trims further if the context window is tight.",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextMuted,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            UiState.HISTORY_PRESETS.forEach { preset ->
                ChoiceChip(
                    text = preset.toString(),
                    selected = state.historyWindowMessages == preset,
                    onClick = { controller.setHistoryWindowMessages(preset) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        ToggleRow(
            title = "Location context",
            description = "Share the approximate device location with the agent and allow its get_location tool. " +
                "On Android the location permission is requested when you enable or update it, or when the agent asks.",
            checked = state.locationContextEnabled,
            onCheckedChange = controller::setLocationContextEnabled,
        )
        if (state.locationContextEnabled) {
            Spacer(Modifier.height(6.dp))
            val location = state.location
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        state.locationLoading -> "Locating…"
                        location != null -> describeDeviceLocation(location)
                        state.locationError != null -> state.locationError
                        else -> platform.locationHint()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (location != null && !state.locationLoading) AppColors.TextSecondary else AppColors.TextMuted,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                GhostButton(
                    text = if (location == null) "Enable location" else "Update",
                    onClick = controller::refreshLocationContext,
                    enabled = platform.supportsLocation && !state.locationLoading,
                    tint = if (state.locationLoading) AppColors.TextMuted else AppColors.Accent,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${state.chatTurnCount} turn${if (state.chatTurnCount == 1) "" else "s"} in context · ${state.memoryCount} memories",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextMuted,
                modifier = Modifier.weight(1f),
            )
            GhostButton(
                text = "Clear chat",
                onClick = controller::clearConversation,
                icon = AppIcon.Trash,
                enabled = state.chatTurnCount > 0 || state.replyText.isNotBlank() || state.thinking,
            )
        }
    }
}

@Composable
private fun LocalLlmSummary(controller: AppController, platform: SpeechPlatform, state: UiState, profile: ModelProfile) {
    val localPath = profile.localModelPath.takeIf { it.isNotBlank() && File(it).isFile }
        ?: state.llmModelPath
        ?: platform.suggestedLlmModelPath()
    val loaded = state.llmLoadedPath != null && state.llmLoadedPath == localPath
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = AppColors.CardSoft,
        border = BorderStroke(1.dp, AppColors.Border),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "On-device · ${localPath?.let { File(it).nameWithoutExtension } ?: profile.model.ifBlank { "Qwen3.5-2B" }}",
                    style = MaterialTheme.typography.titleSmall,
                    color = AppColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                InfoChip(
                    text = when {
                        loaded -> "LOADED"
                        state.llmLoading -> "LOADING…"
                        localPath != null -> "READY"
                        else -> "NOT FOUND"
                    },
                    tint = when {
                        loaded -> AppColors.Success
                        localPath != null -> AppColors.Accent
                        else -> AppColors.Warm
                    },
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = "Embedded llama.cpp inside Athina — local model, local STT/TTS. Web tools use the network only when called. Tools: date/time, weather, location, memory, web search & page reader.",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = localPath ?: "Expected GGUF: ${platform.llmLocationHint()}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                color = AppColors.TextMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            SecondaryActionButton(
                text = "Import .gguf",
                onClick = controller::importLlmModel,
                icon = AppIcon.Folder,
                enabled = !state.interactionLocked && !state.thinking && !state.llmLoading,
                modifier = Modifier.fillMaxWidth(),
            )
            val modelOptions = (platform.availableLlmModelPaths() + listOfNotNull(localPath))
                .filter { File(it).isFile }
                .distinct()
            if (modelOptions.size > 1) {
                val ordered = modelOptions.sortedBy { path ->
                    val n = File(path).name.lowercase()
                    when {
                        n.contains("krikri") -> 0
                        n.contains("gemma-4-e4b") -> 1
                        n.contains("gemma-4-e2b") -> 2
                        n.contains("qwen") -> 3
                        else -> 4
                    }
                }
                Spacer(Modifier.height(8.dp))
                FieldLabel("On-device model")
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ordered.chunked(2).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { option ->
                                ChoiceChip(
                                    text = localLlmShortLabel(File(option).nameWithoutExtension),
                                    selected = localPath == option,
                                    onClick = { controller.selectLocalLlmModel(option) },
                                    enabled = !state.thinking && !state.llmLoading,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            state.llmError?.let { error ->
                Spacer(Modifier.height(5.dp))
                Text(error, style = MaterialTheme.typography.bodySmall, color = AppColors.Error)
            }
        }
    }
}

private fun localLlmShortLabel(fileName: String): String {
    val lower = fileName.lowercase()
    return when {
        lower.contains("krikri") && lower.contains("q3_k_m") -> "Krikri 8B (Q3_K_M)"
        lower.contains("krikri") && lower.contains("q4_k_m") -> "Krikri 8B (Q4_K_M)"
        lower.contains("krikri") && lower.contains("iq3_m") -> "Krikri 8B (IQ3_M)"
        lower.contains("krikri") -> "Krikri 8B"
        lower.contains("gemma-4-e4b") && lower.contains("qat") -> "Gemma 4 E4B (QAT)"
        lower.contains("gemma-4-e4b") -> "Gemma 4 E4B"
        lower.contains("gemma-4-e2b") && lower.contains("qat") -> "Gemma 4 E2B (QAT)"
        lower.contains("gemma-4-e2b") -> "Gemma 4 E2B"
        lower.contains("gemma-4") -> "Gemma 4"
        lower.contains("qwen3.5-2b") -> "Qwen3.5-2B (Q4)"
        else -> fileName.take(28)
    }
}

@Composable
private fun HttpLlmFields(controller: AppController, profile: ModelProfile) {
    Column {
        FieldLabel("Base URL")
        Spacer(Modifier.height(4.dp))
        AppTextField(
            value = profile.baseUrl,
            onValueChange = controller::updateBaseUrl,
            placeholder = "http://127.0.0.1:11434/v1",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(9.dp))
        FieldLabel("Model")
        Spacer(Modifier.height(4.dp))
        AppTextField(
            value = profile.model,
            onValueChange = controller::updateModel,
            placeholder = profile.exampleModels.ifBlank { "model name" },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(9.dp))
        FieldLabel("API key (optional)")
        Spacer(Modifier.height(4.dp))
        AppTextField(
            value = profile.apiKey,
            onValueChange = controller::updateApiKey,
            placeholder = "leave empty for local servers",
            isPassword = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = buildString {
                append(profile.description)
                if (profile.exampleModels.isNotBlank()) append(" Examples: ${profile.exampleModels}.")
                append(" On Android, 127.0.0.1 is the device itself — use your computer's LAN IP for a local server.")
            },
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextMuted,
        )
    }
}

@Composable
private fun OptionsCard(controller: AppController, state: UiState) {
    PanelCard {
        SectionHeader(icon = AppIcon.Wave, title = "Transcription")
        Spacer(Modifier.height(14.dp))
        Text("Language", style = MaterialTheme.typography.labelMedium, color = AppColors.TextSecondary)
        Spacer(Modifier.height(7.dp))
        SegmentedSelector(
            options = LanguageOption.entries,
            selected = state.language,
            label = { it.label },
            onSelect = controller::selectLanguage,
            enabled = !state.busy,
        )
        Spacer(Modifier.height(6.dp))
        Text(state.language.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
        Spacer(Modifier.height(15.dp))
        Text("Output style", style = MaterialTheme.typography.labelMedium, color = AppColors.TextSecondary)
        Spacer(Modifier.height(7.dp))
        SegmentedSelector(
            options = TranscriptStyle.entries,
            selected = state.style,
            label = { it.label },
            onSelect = controller::selectStyle,
            enabled = !state.busy,
        )
        Spacer(Modifier.height(6.dp))
        Text(state.style.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
    }
}

@Composable
private fun InputCard(controller: AppController, platform: SpeechPlatform, state: UiState) {
    val canRecord = state.modelLoaded && !state.loadingModel && !state.busy
    val canPick = state.modelLoaded && !state.interactionLocked
    PanelCard {
        SectionHeader(icon = AppIcon.Mic, title = "Input")
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            RecordButton(
                recording = state.recording,
                enabled = if (state.recording) true else canRecord,
                onClick = controller::toggleRecording,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (state.recording) "Stop & transcribe" else "Talk to Athina",
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
            )
            Spacer(Modifier.height(5.dp))
            if (state.recording) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(AppColors.Coral))
                    Text(
                        text = AppController.formatRecordTime(state.recordSeconds),
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        color = AppColors.Warm,
                    )
                    LevelMeter(state.recordLevel)
                }
                Spacer(Modifier.height(2.dp))
                GhostButton("Cancel recording", controller::cancelRecording, tint = AppColors.TextSecondary)
            } else {
                Text(
                    text = if (state.modelLoaded) "Speak English or Greek — audio never leaves this device."
                    else if (state.loadingModel) "Loading the STT model, please wait…"
                    else "Load the STT model to enable recording.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = AppColors.Border)
        Spacer(Modifier.height(10.dp))
        SecondaryActionButton(
            text = "Transcribe a WAV file",
            onClick = controller::pickAudioAndTranscribe,
            icon = AppIcon.AudioFile,
            enabled = canPick,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "WAV · 16 kHz mono ideal · other rates resampled in-app",
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (platform.supportsWakeWord) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = AppColors.Border)
            Spacer(Modifier.height(10.dp))
            ToggleRow(
                title = "Wake word · ${UiState.WAKE_WORD_PHRASE}",
                description = "Hands-free on-device listening with local STT. Say “${UiState.WAKE_WORD_PHRASE}”, " +
                    "then your command — or everything in one phrase. Allows ~1.2–1.8 s pauses; hands-free " +
                    "requests up to 30 s. Audio stays local and is only transcribed while listening; nothing is stored.",
                checked = state.wakeWordEnabled,
                onCheckedChange = controller::setWakeWordEnabled,
                enabled = !state.loadingModel && !state.recording && (state.modelLoaded || state.wakeWordEnabled),
            )
            Spacer(Modifier.height(6.dp))
            val listening = state.wakeWordEnabled && state.wakeWordListening
            val awaiting = state.wakeWordEnabled && state.wakeWordAwaitingCommand
            val dotColor = when {
                state.wakeWordError != null -> AppColors.Error
                awaiting -> AppColors.Warm
                listening -> AppColors.Success
                else -> AppColors.TextMuted
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Text(
                    text = state.wakeWordError ?: if (!state.wakeWordEnabled) {
                        "Off — enable to listen for “${UiState.WAKE_WORD_PHRASE}”"
                    } else {
                        state.wakeWordStatus
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        state.wakeWordError != null -> AppColors.Error
                        listening || awaiting -> AppColors.TextPrimary
                        else -> AppColors.TextMuted
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(128.dp)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val baseRadius = size.minDimension * 0.32f
            val ringWidth = 1.6.dp.toPx()
            if (recording) {
                drawCircle(color = AppColors.Coral.copy(alpha = 0.12f), radius = baseRadius + size.minDimension * 0.15f, center = c)
                drawCircle(color = AppColors.Coral.copy(alpha = 0.20f), radius = baseRadius + size.minDimension * 0.08f, center = c)
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(AppColors.Coral, Color(0xFFE0564B)),
                        start = Offset(c.x - baseRadius, c.y - baseRadius),
                        end = Offset(c.x + baseRadius, c.y + baseRadius),
                    ),
                    radius = baseRadius,
                    center = c,
                )
            } else {
                drawCircle(color = AppColors.Accent.copy(alpha = 0.09f), radius = baseRadius + size.minDimension * 0.10f, center = c)
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(AppColors.Accent, AppColors.AccentDeep),
                        start = Offset(c.x - baseRadius, c.y - baseRadius),
                        end = Offset(c.x + baseRadius, c.y + baseRadius),
                    ),
                    radius = baseRadius,
                    center = c,
                )
            }
            drawCircle(color = Color.White.copy(alpha = 0.28f), radius = baseRadius, center = c, style = Stroke(width = ringWidth))
        }
        AppIcon(
            icon = if (recording) AppIcon.Stop else AppIcon.Mic,
            modifier = Modifier.size(36.dp),
            tint = if (recording) Color.White else AppColors.AccentInk,
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
        )
    }
}

@Composable
private fun LevelMeter(level: Float) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 0 until 5) {
            val active = level > (i + 0.5f) * 0.16f
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height((7 + i * 3).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (active) AppColors.Accent else AppColors.BorderBright),
            )
        }
    }
}

@Composable
private fun TranscriptCard(controller: AppController, state: UiState, modifier: Modifier = Modifier) {
    val scrollState = rememberScrollState()
    val focusManager = LocalFocusManager.current
    val last = state.lastResult
    val showReplySection = state.replyVisible
    LaunchedEffect(state.replyText, state.thinking, state.steps.size) {
        if (state.thinking || state.replyText.isNotBlank() || state.steps.isNotEmpty()) {
            delay(60)
            runCatching { scrollState.animateScrollTo(scrollState.maxValue) }
        }
    }
    PanelCard(modifier = modifier, padding = PaddingValues(22.dp)) {
        SectionHeader(
            icon = AppIcon.Sparkle,
            title = "Transcript & reply",
            trailing = {
                GhostButton(
                    text = if (state.copied) "Copied" else "Copy",
                    onClick = controller::copyTranscript,
                    icon = if (state.copied) AppIcon.Check else AppIcon.Copy,
                    enabled = state.transcript.isNotBlank() && !state.busy,
                    tint = if (state.copied) AppColors.Success else AppColors.TextSecondary,
                )
            },
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(AppColors.CardSoft)
                .border(1.dp, AppColors.Border, RoundedCornerShape(18.dp)),
        ) {
            when {
                state.busy -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(Modifier.size(36.dp), color = AppColors.Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = state.busyLabel ?: "Working…",
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = when {
                            state.busyLabel?.startsWith("Transcribing") == true -> "Cohere is transcribing on this device"
                            state.busyLabel?.startsWith("Choose") == true -> "Pick a file to continue"
                            else -> "Preparing audio…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                }
                state.transcript.isBlank() && !showReplySection -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WaveformDecoration(Modifier.width(190.dp).height(46.dp), color = AppColors.Accent)
                    Spacer(Modifier.height(16.dp))
                    Text("Hello, I'm Athina", style = MaterialTheme.typography.titleMedium, color = AppColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (state.modelLoaded) {
                            "Tap the mic, pick a WAV file, or type a command. English and Greek are supported — replies can be spoken back."
                        } else {
                            "Load the STT model, then record, pick a WAV file, or type a message below."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    if (state.transcript.isNotBlank()) {
                        val meta = if (last != null && last.text == state.transcript) last else null
                        if (meta != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                InfoChip(meta.producedLanguage.label, tint = AppColors.Accent)
                                InfoChip(if (meta.style == TranscriptStyle.VERBATIM) "Verbatim" else "Clean")
                                InfoChip(if (meta.source.length > 24) meta.source.take(24) + "…" else meta.source)
                            }
                            Spacer(Modifier.height(6.dp))
                            MetadataLine(
                                "${AppController.formatOneDecimal(meta.audioSeconds)} s audio  ·  ${formatElapsed(meta.elapsedMs)}  ·  " +
                                    "${AppController.formatOneDecimal(meta.speedX)}× realtime",
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                InfoChip("Typed", tint = AppColors.Accent)
                                InfoChip("Command")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SelectionContainer {
                            Text(
                                text = state.transcript,
                                style = TextStyle(
                                    fontSize = 21.sp,
                                    lineHeight = 31.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppColors.TextPrimary,
                                    letterSpacing = 0.1.sp,
                                ),
                            )
                        }
                    }
                    if (showReplySection) {
                        if (state.transcript.isNotBlank()) {
                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider(color = AppColors.Border)
                            Spacer(Modifier.height(12.dp))
                        }
                        ReplySection(controller, state)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(
                value = state.composerText,
                onValueChange = controller::updateComposerText,
                placeholder = "Type a command or message…",
                modifier = Modifier.weight(1f),
                enabled = !state.loadingModel,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    focusManager.clearFocus()
                    controller.sendTypedMessage()
                }),
            )
            PrimaryActionButton(
                text = "Send",
                onClick = {
                    focusManager.clearFocus()
                    controller.sendTypedMessage()
                },
                icon = AppIcon.Send,
                enabled = state.canSendText,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(AppIcon.Model, Modifier.size(14.dp), AppColors.TextMuted)
            Spacer(Modifier.width(6.dp))
            val profile = state.activeProfile
            val llmLabel = when {
                !state.agentEnabled -> "LLM off"
                profile.kind == ModelKind.LLAMACPP -> "On-device · ${controller.activeModelDisplayName()}"
                else -> "${profile.label} · ${profile.model.trim().ifBlank { "not configured" }}"
            }
            Text(
                text = "Cohere STT + Supertonic TTS · $llmLabel",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReplySection(controller: AppController, state: UiState) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(AppIcon.Sparkle, Modifier.size(16.dp), AppColors.Accent)
            Spacer(Modifier.width(7.dp))
            val title = if (state.replyText.isBlank() && !state.thinking) "ECHO" else "ASSISTANT"
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = AppColors.TextSecondary,
                letterSpacing = 1.4.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            val (statusText, statusColor) = when {
                state.thinking -> "THINKING" to AppColors.Warm
                state.speaking -> "SPEAKING" to AppColors.Accent
                state.replyText.isNotBlank() -> "REPLY" to AppColors.Success
                else -> "IDLE" to AppColors.TextMuted
            }
            StatusPill(text = statusText, dotColor = statusColor)
            if ((state.thinking || state.speaking) && state.replyText.isBlank()) {
                Spacer(Modifier.width(6.dp))
                GhostButton("Stop", controller::stopSpeaking, icon = AppIcon.Stop, tint = AppColors.Coral)
            }
        }
        val replyMeta = buildString {
            state.replyModel?.takeIf { it.isNotBlank() }?.let { append("via $it") }
            state.replyLanguage?.let {
                if (isNotEmpty()) append(" · ")
                append(if (it == "el") "Ελληνικά" else "English")
            }
        }
        if (replyMeta.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            MetadataLine(replyMeta)
        }
        if (state.steps.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.steps.forEach { step -> StepRow(step) }
            }
        }
        if (state.thinking && state.steps.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), color = AppColors.Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Thinking…", style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary)
            }
        }
        if (state.speaking && state.replyText.isBlank()) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WaveformDecoration(Modifier.width(64.dp).height(20.dp), color = AppColors.Accent)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = state.speakingLabel ?: "Speaking…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextSecondary,
                )
            }
        }
        if (state.replyText.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            SelectionContainer {
                Text(
                    text = state.replyText,
                    style = TextStyle(
                        fontSize = 18.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.Normal,
                        color = AppColors.TextPrimary,
                    ),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (state.speaking) state.speakingLabel ?: "Speaking…" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.Accent,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                GhostButton(
                    text = if (state.replyCopied) "Copied" else "Copy reply",
                    onClick = controller::copyReply,
                    icon = if (state.replyCopied) AppIcon.Check else AppIcon.Copy,
                    tint = if (state.replyCopied) AppColors.Success else AppColors.TextSecondary,
                )
                GhostButton(
                    text = if (state.speaking) "Stop" else "Replay",
                    onClick = { if (state.speaking) controller.stopSpeaking() else controller.replayReply() },
                    icon = if (state.speaking) AppIcon.Stop else AppIcon.Volume,
                    tint = if (state.speaking) AppColors.Coral else AppColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun StepRow(step: AgentStepView) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            when (step.state) {
                StepState.RUNNING -> CircularProgressIndicator(Modifier.size(13.dp), color = AppColors.Warm, strokeWidth = 2.dp)
                StepState.DONE -> AppIcon(AppIcon.Check, Modifier.size(14.dp), AppColors.Success)
                StepState.FAILED -> AppIcon(AppIcon.Close, Modifier.size(14.dp), AppColors.Error)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = step.title,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = if (step.state == StepState.FAILED) AppColors.Error else AppColors.TextPrimary,
            )
            val detail = buildString {
                step.detail?.takeIf { it.isNotBlank() }?.let { append(it) }
                step.elapsedMs?.let {
                    if (isNotEmpty()) append(" · ")
                    append(formatElapsed(it))
                }
            }
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HistoryCard(controller: AppController, state: UiState, modifier: Modifier = Modifier) {
    PanelCard(modifier = modifier, padding = PaddingValues(20.dp)) {
        SectionHeader(
            icon = AppIcon.Clock,
            title = "Recent · ${state.history.size}",
            trailing = {
                if (state.history.isNotEmpty()) {
                    GhostButton("Clear", controller::clearHistory, icon = AppIcon.Trash)
                }
            },
        )
        Spacer(Modifier.height(12.dp))
        if (state.history.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = "Your recent transcriptions will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.history, key = { it.id }) { entry ->
                    val selected = state.lastResult?.let {
                        it.text == entry.text && it.elapsedMs == entry.elapsedMs && it.source == entry.source
                    } == true
                    HistoryRow(entry, selected) { controller.showHistory(entry) }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) AppColors.CardElevated else AppColors.CardSoft,
        border = BorderStroke(1.dp, if (selected) AppColors.Accent.copy(alpha = 0.55f) else AppColors.Border),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) AppColors.Accent.copy(alpha = 0.16f) else AppColors.Card),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(
                    icon = if (entry.source == "Microphone") AppIcon.Mic else AppIcon.AudioFile,
                    modifier = Modifier.size(17.dp),
                    tint = if (selected) AppColors.Accent else AppColors.TextSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                MetadataLine(
                    "${entry.timeLabel} · ${entry.producedLanguage.label} · " +
                        "${AppController.formatOneDecimal(entry.audioSeconds)} s · " +
                        "${AppController.formatOneDecimal(entry.speedX)}× RT",
                )
            }
        }
    }
}

private fun formatElapsed(ms: Long): String =
    if (ms < 1_000L) "$ms ms" else "${AppController.formatOneDecimal(ms / 1000.0)} s"

private fun formatSpeed(speed: Float): String {
    val hundredths = (speed * 100f + 0.5f).toInt()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}×"
}
