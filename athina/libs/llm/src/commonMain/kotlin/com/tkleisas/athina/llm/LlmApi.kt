package com.tkleisas.athina.llm

/** A chat message in OpenAI's chat-completions shape (also used by local llama.cpp). */
data class LlmMessage(
    val role: String,
    val content: String = "",
    val toolCalls: List<LlmToolCall> = emptyList(),
    val toolCallId: String? = null,
    val name: String? = null,
)

/** A tool invocation requested by the model. [argumentsJson] is a JSON object string. */
data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

/** Declaration of a callable tool. [parametersJson] is a JSON Schema object string. */
data class LlmToolSpec(
    val name: String,
    val description: String,
    val parametersJson: String,
)

data class LlmRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val tools: List<LlmToolSpec> = emptyList(),
    val maxTokens: Int? = null,
    val temperature: Float? = null,
)

data class LlmResponse(
    val content: String,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val finishReason: String? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val elapsedMs: Long = 0L,
)

/** Common interface for HTTP (OpenAI-compatible) and embedded llama.cpp backends. */
interface LlmBackend : AutoCloseable {
    val name: String
    suspend fun complete(request: LlmRequest): LlmResponse
    fun cancel() {}
    override fun close() {}
}

class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Removes Qwen/DeepSeek style thinking blocks that some local models leave in `content`. */
fun stripThinkingTags(text: String): String {
    if (!text.contains("<think>")) return text
    var out = text.replace(Regex("(?s)<think>.*?</think>"), "")
    val unclosed = out.indexOf("<think>")
    if (unclosed >= 0) out = out.substring(0, unclosed)
    out = out.replace("</think>", "")
    return out.trim()
}

enum class ModelKind { HTTP, LLAMACPP }

/**
 * A selectable model profile. HTTP profiles talk to any OpenAI-compatible
 * endpoint; LLAMACPP profiles run a bundled GGUF model inside Athina.
 */
data class ModelProfile(
    val id: String,
    val label: String,
    val kind: ModelKind,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val description: String = "",
    val exampleModels: String = "",
    val localModelPath: String = "",
)

/** Built-in model profiles. Users can edit Base URL / Model / API key for any of them. */
object LlmCatalog {
    const val ON_DEVICE_ID = "on-device"
    const val DEFAULT_ON_DEVICE_MODEL = "Qwen3.5-2B-Q4_K_M.gguf"

    fun defaults(): List<ModelProfile> = listOf(
        ModelProfile(
            id = ON_DEVICE_ID,
            label = "On-device",
            kind = ModelKind.LLAMACPP,
            model = "Qwen3.5-2B Q4_K_M",
            description = "Runs locally in Athina (llama.cpp) — no server, no network.",
        ),
        ModelProfile(
            id = "ollama",
            label = "Ollama",
            kind = ModelKind.HTTP,
            baseUrl = "http://127.0.0.1:11434/v1",
            description = "Local Ollama server (OpenAI-compatible).",
            exampleModels = "qwen3.5:2b, qwen3.5:4b, qwen3.5:9b",
        ),
        ModelProfile(
            id = "lmstudio",
            label = "LM Studio",
            kind = ModelKind.HTTP,
            baseUrl = "http://localhost:1234/v1",
            description = "Local LM Studio server.",
            exampleModels = "qwen3.5-4b, gemma-4-12b",
        ),
        ModelProfile(
            id = "llamacpp",
            label = "llama.cpp",
            kind = ModelKind.HTTP,
            baseUrl = "http://localhost:8080/v1",
            description = "Local llama-server endpoint.",
            exampleModels = "model name shown by llama-server",
        ),
        ModelProfile(
            id = "openai",
            label = "OpenAI",
            kind = ModelKind.HTTP,
            baseUrl = "https://api.openai.com/v1",
            description = "Remote OpenAI API.",
            exampleModels = "gpt-5.4-mini, gpt-5-mini, gpt-4o-mini",
        ),
        ModelProfile(
            id = "openrouter",
            label = "OpenRouter",
            kind = ModelKind.HTTP,
            baseUrl = "https://openrouter.ai/api/v1",
            description = "Remote OpenRouter API.",
            exampleModels = "openai/gpt-5.4-mini, google/gemini-3.5-flash",
        ),
        ModelProfile(
            id = "deepseek",
            label = "DeepSeek",
            kind = ModelKind.HTTP,
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-flash",
            description = "Remote DeepSeek API (deepseek-flash or deepseek-v4-pro).",
            exampleModels = "deepseek-flash, deepseek-v4-pro",
        ),
        ModelProfile(
            id = "opencode",
            label = "OpenCode Zen",
            kind = ModelKind.HTTP,
            baseUrl = "https://opencode.ai/zen/v1",
            model = "deepseek-v4.1-flash-free",
            description = "OpenCode Zen gateway (OpenAI-compatible).",
            exampleModels = "deepseek-v4.1-flash-free, gpt-5.4-mini, claude-haiku-4-5",
        ),
    )
}
