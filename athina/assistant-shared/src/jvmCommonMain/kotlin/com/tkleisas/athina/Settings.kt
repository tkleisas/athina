package com.tkleisas.athina

import com.tkleisas.athina.llm.LlmCatalog
import com.tkleisas.athina.llm.ModelKind
import com.tkleisas.athina.llm.ModelProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

class PersistedSettings(
    val activeProfileId: String = LlmCatalog.ON_DEVICE_ID,
    val profileOverrides: Map<String, ProfileOverride> = emptyMap(),
    val ttsVoice: String = "F2",
    val ttsSpeed: Float = 1.0f,
    val echoTranscript: Boolean = true,
    val agentEnabled: Boolean = true,
    val systemPrompt: String = UiState.DEFAULT_SYSTEM_PROMPT,
    val progressVoiceMode: ProgressVoiceMode = ProgressVoiceMode.BRIEF,
    val maxToolSteps: Int = UiState.DEFAULT_MAX_TOOL_STEPS,
    val contextTokens: Int = UiState.DEFAULT_CONTEXT_TOKENS,
    val historyWindowMessages: Int = UiState.DEFAULT_HISTORY_MESSAGES,
    val locationContextEnabled: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val language: LanguageOption = LanguageOption.AUTO,
    val style: TranscriptStyle = TranscriptStyle.VERBATIM,
    val sttModelPath: String? = null,
    val ttsDir: String? = null,
) {
    data class ProfileOverride(
        val baseUrl: String? = null,
        val model: String? = null,
        val apiKey: String? = null,
        val localModelPath: String? = null,
    )
}

/** Persists Athina's editable settings as a small JSON file in the app data dir. */
class SettingsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): PersistedSettings {
        if (!file.isFile) return PersistedSettings()
        return runCatching {
            val root = json.parseToJsonElement(file.readText()).jsonObject
            val overrides = mutableMapOf<String, PersistedSettings.ProfileOverride>()
            (root["profiles"] as? JsonObject)?.forEach { (id, element) ->
                val obj = element as? JsonObject ?: return@forEach
                overrides[id] = PersistedSettings.ProfileOverride(
                    baseUrl = obj.str("baseUrl"),
                    model = obj.str("model"),
                    apiKey = obj.str("apiKey"),
                    localModelPath = obj.str("localModelPath"),
                )
            }
            PersistedSettings(
                activeProfileId = root.str("activeProfileId") ?: LlmCatalog.ON_DEVICE_ID,
                profileOverrides = overrides,
                ttsVoice = root.str("ttsVoice") ?: "F2",
                ttsSpeed = (root["ttsSpeed"] as? JsonPrimitive)?.floatOrNull ?: 1.0f,
                echoTranscript = root.bool("echoTranscript") ?: true,
                agentEnabled = root.bool("agentEnabled") ?: true,
                systemPrompt = migrateSystemPrompt(root.str("systemPrompt")),
                progressVoiceMode = root.str("progressVoiceMode")
                    ?.let { name -> ProgressVoiceMode.entries.firstOrNull { it.name == name } }
                    ?: ProgressVoiceMode.BRIEF,
                maxToolSteps = ((root["maxToolSteps"] as? JsonPrimitive)?.intOrNull
                    ?: UiState.DEFAULT_MAX_TOOL_STEPS).coerceIn(UiState.MIN_TOOL_STEPS, UiState.MAX_TOOL_STEPS),
                contextTokens = ((root["contextTokens"] as? JsonPrimitive)?.intOrNull
                    ?: UiState.DEFAULT_CONTEXT_TOKENS).coerceIn(UiState.MIN_CONTEXT_TOKENS, UiState.MAX_CONTEXT_TOKENS),
                historyWindowMessages = ((root["historyWindowMessages"] as? JsonPrimitive)?.intOrNull
                    ?: UiState.DEFAULT_HISTORY_MESSAGES).coerceIn(UiState.MIN_HISTORY_MESSAGES, UiState.MAX_HISTORY_MESSAGES),
                locationContextEnabled = root.bool("locationContextEnabled") ?: true,
                wakeWordEnabled = root.bool("wakeWordEnabled") ?: false,
                language = root.str("language")?.let { name -> LanguageOption.entries.firstOrNull { it.name == name } }
                    ?: LanguageOption.AUTO,
                style = root.str("style")?.let { name -> TranscriptStyle.entries.firstOrNull { it.name == name } }
                    ?: TranscriptStyle.VERBATIM,
                sttModelPath = root.str("sttModelPath"),
                ttsDir = root.str("ttsDir"),
            )
        }.getOrElse { PersistedSettings() }
    }

    fun save(state: UiState) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = buildJsonObject {
                put("activeProfileId", state.activeProfileId)
                put("profiles", buildJsonObject {
                    state.profiles.forEach { profile ->
                        put(profile.id, buildJsonObject {
                            put("baseUrl", profile.baseUrl)
                            put("model", profile.model)
                            put("apiKey", profile.apiKey)
                            put("localModelPath", profile.localModelPath)
                        })
                    }
                })
                put("ttsVoice", state.ttsVoice)
                put("ttsSpeed", state.ttsSpeed)
                put("echoTranscript", state.echoTranscript)
                put("agentEnabled", state.agentEnabled)
                put("systemPrompt", state.systemPrompt)
                put("progressVoiceMode", state.progressVoiceMode.name)
                put("maxToolSteps", state.maxToolSteps)
                put("contextTokens", state.contextTokens)
                put("historyWindowMessages", state.historyWindowMessages)
                put("locationContextEnabled", state.locationContextEnabled)
                put("wakeWordEnabled", state.wakeWordEnabled)
                put("language", state.language.name)
                put("style", state.style.name)
                state.modelPath?.let { put("sttModelPath", it) }
                state.ttsDir?.let { put("ttsDir", it) }
            }
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(root.toString())
            if (!temp.renameTo(file)) {
                file.writeText(root.toString())
                temp.delete()
            }
        }
    }

    companion object {
        fun mergeProfiles(settings: PersistedSettings): List<ModelProfile> {
            val defaults = LlmCatalog.defaults()
            val known = defaults.map { profile ->
                val override = settings.profileOverrides[profile.id]
                if (override == null) profile else profile.copy(
                    baseUrl = override.baseUrl ?: profile.baseUrl,
                    model = override.model ?: profile.model,
                    apiKey = override.apiKey ?: profile.apiKey,
                    localModelPath = override.localModelPath ?: profile.localModelPath,
                )
            }.toMutableList()
            // Keep any custom profiles stored in the file that are not in the built-in catalog.
            for ((id, override) in settings.profileOverrides) {
                if (known.none { it.id == id }) {
                    known += ModelProfile(
                        id = id,
                        label = id,
                        kind = if (override.baseUrl.isNullOrBlank()) ModelKind.LLAMACPP else ModelKind.HTTP,
                        baseUrl = override.baseUrl.orEmpty(),
                        model = override.model.orEmpty(),
                        apiKey = override.apiKey.orEmpty(),
                        localModelPath = override.localModelPath.orEmpty(),
                    )
                }
            }
            return known
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

        private fun migrateSystemPrompt(raw: String?): String {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return UiState.DEFAULT_SYSTEM_PROMPT
            if (value in UiState.LEGACY_SYSTEM_PROMPTS) return UiState.DEFAULT_SYSTEM_PROMPT
            if (value.startsWith("You are Athina (Αθηνά), a concise voice assistant.") &&
                !value.contains("Use at most 2 web_search")
            ) {
                return UiState.DEFAULT_SYSTEM_PROMPT
            }
            return value
        }
    }
}
