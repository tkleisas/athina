package com.tkleisas.athina

import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

/** On-disk conversation state: recent transcripts shown in the UI and the agent's LLM context. */
data class PersistedSession(
    val history: List<HistoryEntry> = emptyList(),
    val conversation: List<LlmMessage> = emptyList(),
)

/**
 * Persists Athina's recent transcript list and agent conversation context in the app data dir.
 * The file stays local to the device, just like settings.json and memory.json.
 */
class SessionStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): PersistedSession {
        if (!file.isFile) return PersistedSession()
        return runCatching {
            val root = json.parseToJsonElement(file.readText()).jsonObject
            val history = (root["history"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val text = obj.str("text") ?: return@mapNotNull null
                val language = obj.str("language")
                    ?.let { name -> LanguageOption.entries.firstOrNull { it.name == name } }
                    ?: LanguageOption.AUTO
                val style = obj.str("style")
                    ?.let { name -> TranscriptStyle.entries.firstOrNull { it.name == name } }
                    ?: TranscriptStyle.VERBATIM
                HistoryEntry(
                    id = (obj["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
                    text = text,
                    source = obj.str("source") ?: "Unknown",
                    audioSeconds = (obj["audioSeconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    elapsedMs = (obj["elapsedMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    language = language,
                    style = style,
                    timeLabel = obj.str("timeLabel") ?: "",
                )
            }.take(MAX_RECENT_HISTORY)
            val conversation = (root["conversation"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val role = obj.str("role") ?: return@mapNotNull null
                val toolCalls = (obj["toolCalls"] as? JsonArray).orEmpty().mapNotNull { callElement ->
                    val call = callElement as? JsonObject ?: return@mapNotNull null
                    val id = call.str("id") ?: return@mapNotNull null
                    val name = call.str("name") ?: return@mapNotNull null
                    LlmToolCall(
                        id = id,
                        name = name,
                        argumentsJson = call.str("argumentsJson") ?: "{}",
                    )
                }
                LlmMessage(
                    role = role,
                    content = obj.str("content") ?: "",
                    toolCalls = toolCalls,
                    toolCallId = obj.str("toolCallId"),
                    name = obj.str("name"),
                )
            }
            PersistedSession(history = history, conversation = conversation)
        }.getOrElse { PersistedSession() }
    }

    fun save(history: List<HistoryEntry>, conversation: List<LlmMessage>) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = buildJsonObject {
                put("version", 1)
                put("history", buildJsonArray {
                    history.take(MAX_RECENT_HISTORY).forEach { entry ->
                        add(buildJsonObject {
                            put("id", entry.id)
                            put("text", entry.text)
                            put("source", entry.source)
                            put("audioSeconds", entry.audioSeconds)
                            put("elapsedMs", entry.elapsedMs)
                            put("language", entry.language.name)
                            put("style", entry.style.name)
                            put("timeLabel", entry.timeLabel)
                        })
                    }
                })
                put("conversation", buildJsonArray {
                    conversation.forEach { message ->
                        add(buildJsonObject {
                            put("role", message.role)
                            put("content", message.content)
                            message.toolCallId?.let { put("toolCallId", it) }
                            message.name?.let { put("name", it) }
                            if (message.toolCalls.isNotEmpty()) {
                                put("toolCalls", buildJsonArray {
                                    message.toolCalls.forEach { call ->
                                        add(buildJsonObject {
                                            put("id", call.id)
                                            put("name", call.name)
                                            put("argumentsJson", call.argumentsJson)
                                        })
                                    }
                                })
                            }
                        })
                    }
                })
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
        const val MAX_RECENT_HISTORY = 40

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
