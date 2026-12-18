package com.tkleisas.athina.llm.openai

import com.tkleisas.athina.llm.LlmBackend
import com.tkleisas.athina.llm.LlmException
import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmRequest
import com.tkleisas.athina.llm.LlmResponse
import com.tkleisas.athina.llm.LlmToolCall
import com.tkleisas.athina.llm.stripThinkingTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI-compatible `/chat/completions` backend with tool-calling support. */
class OpenAiHttpBackend(
    private val baseUrl: String,
    private val apiKey: String = "",
    private val readTimeoutMs: Int = 300_000,
) : LlmBackend {
    override val name: String = "OpenAI-compatible"

    override suspend fun complete(request: LlmRequest): LlmResponse = withContext(Dispatchers.IO) {
        val url = chatCompletionsUrl(baseUrl)
        val payload = buildRequestJson(request).toString()
        val headers = buildMap {
            if (apiKey.isNotBlank()) put("Authorization", "Bearer ${apiKey.trim()}")
            put("Accept", "application/json")
        }
        val started = System.nanoTime()
        val response = httpPostText(url, headers, payload, readTimeoutMs)
        val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        val root = runCatching { Json.parseToJsonElement(response.body).jsonObject }.getOrNull()
        if (response.status !in 200..299) {
            val apiMessage = root?.let { errorMessage(it) }
            val detail = apiMessage ?: response.body.trim().take(300).ifBlank { "empty response" }
            throw LlmException("HTTP ${response.status}: $detail")
        }
        if (root == null) {
            throw LlmException("LLM endpoint returned non-JSON content: ${response.body.take(160)}")
        }
        parseResponse(root, elapsedMs)
    }

    companion object {
        fun chatCompletionsUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            if (clean.isEmpty()) throw IllegalArgumentException("LLM base URL is empty.")
            return when {
                clean.endsWith("/chat/completions") -> clean
                clean.endsWith("/v1") -> "$clean/chat/completions"
                else -> "$clean/v1/chat/completions"
            }
        }

        fun buildRequestJson(request: LlmRequest): JsonObject = buildJsonObject {
            put("model", request.model.trim())
            put("stream", false)
            put("messages", buildJsonArray {
                request.messages.forEach { message -> add(messageJson(message)) }
            })
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    request.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", parseJsonOrEmptySchema(tool.parametersJson))
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
            request.temperature?.let { put("temperature", it) }
            request.maxTokens?.let { put("max_tokens", it) }
        }

        private fun messageJson(message: LlmMessage): JsonObject = buildJsonObject {
            put("role", message.role)
            when {
                message.role == "assistant" && message.toolCalls.isNotEmpty() -> {
                    if (message.content.isEmpty()) put("content", JsonNull) else put("content", message.content)
                    put("tool_calls", buildJsonArray {
                        message.toolCalls.forEach { call ->
                            add(buildJsonObject {
                                put("id", call.id)
                                put("type", "function")
                                put("function", buildJsonObject {
                                    put("name", call.name)
                                    put("arguments", call.argumentsJson)
                                })
                            })
                        }
                    })
                }
                message.role == "tool" -> {
                    put("tool_call_id", message.toolCallId ?: "")
                    if (!message.name.isNullOrBlank()) put("name", message.name)
                    put("content", message.content)
                }
                else -> put("content", message.content)
            }
        }

        private fun parseJsonOrEmptySchema(schema: String): JsonElement =
            runCatching { Json.parseToJsonElement(schema) }.getOrElse {
                throw LlmException("Tool schema is not valid JSON: ${schema.take(120)}")
            }

        private fun parseResponse(root: JsonObject, elapsedMs: Long): LlmResponse {
            val choices = root["choices"] as? JsonArray ?: throw LlmException("LLM response is missing 'choices'.")
            val choice = choices.firstOrNull()?.jsonObject ?: throw LlmException("LLM response has no choices.")
            val message = choice["message"]?.jsonObject ?: throw LlmException("LLM response is missing choices[0].message.")
            val content = stripThinkingTags(extractContent(message["content"]))
            val toolCalls = (message["tool_calls"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val function = obj["function"]?.jsonObject ?: return@mapNotNull null
                val name = function["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val args = when (val raw = function["arguments"]) {
                    null -> ""
                    is JsonPrimitive -> raw.contentOrNull ?: ""
                    else -> raw.toString()
                }
                LlmToolCall(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "call_${name}_${toolCallsHash(element)}",
                    name = name,
                    argumentsJson = args,
                )
            }
            if (content.isBlank() && toolCalls.isEmpty()) {
                val reason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
                throw LlmException("The model returned an empty reply${reason?.let { " (finish_reason=$it)" } ?: ""}.")
            }
            val usage = root["usage"]?.jsonObject
            return LlmResponse(
                content = content.trim(),
                toolCalls = toolCalls,
                finishReason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull,
                promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull,
                completionTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull,
                elapsedMs = elapsedMs,
            )
        }

        private fun toolCallsHash(element: JsonElement): String = element.toString().hashCode().toUInt().toString(16).take(8)

        private fun extractContent(content: JsonElement?): String = when (content) {
            null -> ""
            is JsonNull -> ""
            is JsonPrimitive -> content.contentOrNull ?: ""
            is JsonArray -> content.joinToString("") { part ->
                when (part) {
                    is JsonObject -> part["text"]?.jsonPrimitive?.contentOrNull ?: ""
                    is JsonPrimitive -> part.contentOrNull ?: ""
                    else -> ""
                }
            }
            else -> ""
        }

        private fun errorMessage(root: JsonObject): String? {
            val error = root["error"]
            return when (error) {
                is JsonObject -> (error["message"] as? JsonPrimitive)?.content
                is JsonPrimitive -> error.content
                else -> null
            }
        }

        internal fun httpPostText(
            url: String,
            headers: Map<String, String>,
            body: String,
            readTimeoutMs: Int = 300_000,
        ): HttpResult {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = readTimeoutMs
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return HttpResult(status, text)
            } finally {
                connection.disconnect()
            }
        }
    }
}

data class HttpResult(val status: Int, val body: String)
