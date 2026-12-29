package com.tkleisas.athina.llm.llamacpp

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
import java.io.File

/** JNI declarations implemented by libs/llm-llamacpp/native/llama_jni.cpp. Class name is part of the ABI. */
internal object LlamaJni {
    external fun nativeLoad(modelPath: String, threads: Int, contextSize: Int): Long
    external fun nativeComplete(handle: Long, requestJson: String): String
    external fun nativeCancel(handle: Long)
    external fun nativeUnload(handle: Long)
    external fun nativeVersion(): String
}

/** Loads libllama_jni.so on Android (System.loadLibrary) or desktop (bundled resource). */
internal object LlamaLibrary {
    private val loaded: Unit by lazy { load() }

    fun ensureLoaded() {
        loaded
    }

    private fun load() {
        val explicit = System.getProperty("athina.llama.lib") ?: System.getenv("ATHINA_LLAMA_LIB")
        if (!explicit.isNullOrBlank()) {
            val file = File(explicit)
            if (file.isFile) {
                System.load(file.absolutePath)
                return
            }
        }
        try {
            System.loadLibrary("llama_jni")
            return
        } catch (_: UnsatisfiedLinkError) {
            // Fall through to the copy bundled in this library's JVM resources.
        }
        val resourcePath = "/native/linux-x64/libllama_jni.so"
        val stream = LlamaLibrary::class.java.getResourceAsStream(resourcePath)
            ?: error("Native library not found ($resourcePath). Run libs/llm-llamacpp/scripts/build-native.sh desktop.")
        val extracted = stream.use { input ->
            val temp = File.createTempFile("llama_jni-", ".so")
            temp.deleteOnExit()
            temp.outputStream().use { output -> input.copyTo(output) }
            temp.setExecutable(true)
            temp
        }
        System.load(extracted.absolutePath)
    }
}

/**
 * Embedded llama.cpp chat backend: runs a GGUF model directly in process on
 * CPU (no server, no network). Tool calling uses the model's own chat template
 * through llama.cpp's common chat parser.
 */
class LlamaCppBackend(
    private val modelPath: String,
    private val threads: Int = defaultThreads(),
    private val contextSize: Int = 4096,
    private val maxTokens: Int = 512,
    private val temperature: Float = 0.3f,
) : LlmBackend {
    override val name: String = "llama.cpp"

    private val modelFile = File(modelPath)
    private val handle: Long
    @Volatile
    private var closed = false

    init {
        require(modelFile.isFile) { "GGUF model not found: $modelPath" }
        LlamaLibrary.ensureLoaded()
        handle = LlamaJni.nativeLoad(modelFile.absolutePath, threads.coerceAtLeast(1), contextSize)
        check(handle != 0L) { "llama.cpp failed to load model: $modelPath" }
    }

    override suspend fun complete(request: LlmRequest): LlmResponse = withContext(Dispatchers.Default) {
        check(!closed) { "llama.cpp backend is closed" }
        val payload = buildRequestJson(request).toString()
        val raw = try {
            LlamaJni.nativeComplete(handle, payload)
        } catch (t: Throwable) {
            throw LlmException(t.message ?: "llama.cpp inference failed", t)
        }
        val response = parseResponse(raw, request.tools.map { it.name }.toSet())
        println(
            "Athina LLM: prompt=${response.promptTokens} completion=${response.completionTokens} " +
                "elapsed=${response.elapsedMs}ms toolCalls=${response.toolCalls.size} contentLen=${response.content.length}",
        )
        response
    }

    override fun cancel() {
        if (!closed) runCatching { LlamaJni.nativeCancel(handle) }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { LlamaJni.nativeUnload(handle) }
    }

    private fun buildRequestJson(request: LlmRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("enableThinking", false)
        put("maxTokens", request.maxTokens ?: maxTokens)
        put("temperature", request.temperature ?: temperature)
        put("messages", buildJsonArray {
            request.messages.forEach { message -> add(messageJson(message)) }
        })
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.parametersJson)
                    })
                }
            })
        }
    }

    private fun messageJson(message: LlmMessage): JsonObject = buildJsonObject {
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
                        put("arguments", call.argumentsJson)
                    })
                }
            })
        }
    }

    private fun parseResponse(raw: String, toolNames: Set<String> = emptySet()): LlmResponse {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrElse {
            throw LlmException("llama.cpp returned invalid JSON: ${raw.take(160)}")
        }
        var content = stripThinkingTags((root["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()).trim()
        val reasoning = (root["reasoning"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        var toolCalls = (root["toolCalls"] as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val args = when (val rawArgs = obj["arguments"]) {
                is JsonPrimitive -> rawArgs.contentOrNull ?: "{}"
                null -> "{}"
                else -> rawArgs.toString()
            }
            LlmToolCall(
                id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "call_$name",
                name = name,
                argumentsJson = args.ifBlank { "{}" },
            )
        }
        if (toolCalls.isEmpty() && content.isNotBlank()) {
            val fallback = parseTextToolCall(content, toolNames)
            if (fallback != null) {
                toolCalls = listOf(fallback)
                content = ""
            }
        }
        if (content.isBlank() && toolCalls.isEmpty()) {
            val cancelled = (root["cancelled"] as? JsonPrimitive)?.contentOrNull == "true"
            if (cancelled) throw LlmException("Cancelled")
            throw LlmException("The on-device model returned an empty reply.")
        }
        val reused = root["reusedTokens"]?.jsonPrimitive?.intOrNull ?: 0
        println("Athina LLM cache: reused=$reused tokens")
        return LlmResponse(
            content = content,
            toolCalls = toolCalls,
            finishReason = if (toolCalls.isNotEmpty()) "tool_calls" else "stop",
            promptTokens = root["promptTokens"]?.jsonPrimitive?.intOrNull,
            completionTokens = root["completionTokens"]?.jsonPrimitive?.intOrNull,
            elapsedMs = root["elapsedMs"]?.jsonPrimitive?.intOrNull?.toLong() ?: 0L,
        )
    }

    companion object {
        private val UTILITY_ACTIONS = setOf(
            "get_datetime", "get_location", "get_weather", "remember", "recall", "forget", "web_search", "web_fetch",
        )

        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        /**
         * Some chat templates (e.g. Llama 3.1/Krikri) instruct the model to emit a raw JSON tool call
         * `{"name": "utility", "parameters": {...}}` in content; llama.cpp's parser may not classify
         * that as a tool call. Recognise that shape (and shorthand action names like `get_datetime`
         * mapped back to the utility tool) without touching ordinary JSON answers.
         */
        internal fun parseTextToolCall(content: String, toolNames: Set<String>): LlmToolCall? {
            var text = content.trim()
            val pythonTag = "<|python_tag|>"
            if (text.startsWith(pythonTag)) text = text.removePrefix(pythonTag).trim()
            val fenced = Regex("""```(?:json)?\s*(\{.*\})\s*```""", RegexOption.DOT_MATCHES_ALL).find(text)
            if (fenced != null) {
                text = fenced.groupValues[1].trim()
            } else {
                if (text.startsWith("```")) {
                    text = text.lines().drop(1).joinToString("\n").removeSuffix("```").trim()
                }
                if (!text.startsWith("{")) {
                    val start = text.indexOf('{')
                    if (start < 0) return null
                    text = text.substring(start)
                }
            }
            val parsed = parseJsonWithRepair(text) ?: return null
            // Some models wrap the call in an OpenAI-style {"type":"function","function":{...}} object.
            val obj = (parsed["function"] as? JsonObject) ?: parsed
            val rawName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (rawName.isEmpty()) return null
            val paramsElement = obj["parameters"] ?: obj["arguments"] ?: return null
            val argsObj: JsonObject = when (paramsElement) {
                is JsonObject -> paramsElement
                is JsonPrimitive -> runCatching { Json.parseToJsonElement(paramsElement.content).jsonObject }.getOrNull() ?: return null
                else -> return null
            }
            val targetName: String
            val arguments: JsonObject
            if (rawName in toolNames) {
                targetName = rawName
                arguments = argsObj
            } else if (rawName in UTILITY_ACTIONS && "utility" in toolNames) {
                targetName = "utility"
                val hasAction = (argsObj["action"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
                arguments = if (hasAction) {
                    argsObj
                } else {
                    buildJsonObject {
                        put("action", rawName)
                        argsObj.forEach { (key, value) -> if (key != "action") put(key, value) }
                    }
                }
            } else {
                return null
            }
            return LlmToolCall("call_${targetName}_0", targetName, arguments.toString())
        }

        private fun parseJsonWithRepair(text: String): JsonObject? {
            val candidates = listOf(text, "$text}", "$text}}", "$text}}}")
            for (candidate in candidates) {
                val obj = runCatching { Json.parseToJsonElement(candidate).jsonObject }.getOrNull()
                if (obj != null) return obj
            }
            return null
        }

        fun nativeVersion(): String {
            LlamaLibrary.ensureLoaded()
            return LlamaJni.nativeVersion()
        }
    }
}
