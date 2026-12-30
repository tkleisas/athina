package com.tkleisas.athina.agent

import com.tkleisas.athina.llm.LlmBackend
import com.tkleisas.athina.llm.LlmException
import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmRequest
import com.tkleisas.athina.llm.LlmToolCall
import com.tkleisas.athina.llm.LlmToolSpec
import com.tkleisas.athina.speech.core.SpeechLanguages
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

/** Structured progress events emitted by the agent runtime for UI / voice feedback. */
sealed interface AgentEvent {
    data class TurnStarted(val model: String) : AgentEvent
    data class Thinking(val iteration: Int, val model: String) : AgentEvent
    data class ToolStarted(val callId: String, val tool: String, val title: String) : AgentEvent
    data class ToolProgress(val callId: String, val message: String, val fraction: Float? = null) : AgentEvent
    data class ToolFinished(
        val callId: String,
        val tool: String,
        val ok: Boolean,
        val summary: String,
        val elapsedMs: Long,
        /** Optional replacement for the progress step title after a skipped/blocked call. */
        val finalTitle: String? = null,
    ) : AgentEvent
    data class ReplyReady(val content: String) : AgentEvent
    data class TurnFinished(val content: String, val elapsedMs: Long) : AgentEvent
    data class TurnFailed(val message: String) : AgentEvent
}

data class AgentTurnResult(
    val finalText: String,
    /** Messages to append to the caller's conversation history (user + tool loop + final reply). */
    val newMessages: List<LlmMessage>,
    val elapsedMs: Long,
)

/** Context passed to tools so long-running ones can report sub-progress to the UI and localize results. */
class ToolContext(
    /** User's language for this turn: "el" or "en". */
    val language: String? = null,
    /** Per-turn counter of tool actions, shared across calls so tools can enforce loop budgets. */
    val toolCounts: MutableMap<String, Int> = mutableMapOf(),
    private val onProgress: suspend (message: String, fraction: Float?) -> Unit = { _, _ -> },
) {
    suspend fun progress(message: String, fraction: Float? = null) = onProgress(message, fraction)
}

data class ToolResult(
    /** Text handed back to the model as the tool's result. */
    val output: String,
    /** Short human-readable summary shown in the progress timeline. */
    val summary: String = output.take(90),
    /** When true, the next model call is made without tools so it must answer using gathered results. */
    val requestFinalAnswer: Boolean = false,
    /** Optional replacement for the progress step title (e.g. when a call is skipped). */
    val finalTitle: String? = null,
)

/** A callable agent tool (Pi-style minimal registry: name, description, JSON schema, handler). */
interface AgentTool {
    val name: String
    val description: String
    /** JSON Schema object string for the arguments. */
    val parametersJson: String
    fun title(arguments: JsonObject): String = "Running ${name.replace('_', ' ')}"
    suspend fun execute(arguments: JsonObject, context: ToolContext): ToolResult
}

class ToolRegistry(tools: List<AgentTool>) {
    private val byName: Map<String, AgentTool> = tools.associateBy { it.name }

    init {
        require(byName.size == tools.size) { "Duplicate tool names in registry" }
    }

    val specs: List<LlmToolSpec> = tools.map { LlmToolSpec(it.name, it.description, it.parametersJson) }
    fun find(name: String): AgentTool? = byName[name]
    val size: Int get() = byName.size
}

/**
 * Minimal tool-calling agent loop inspired by Pi: send messages + tool schemas,
 * execute requested tools, feed results back, repeat until the model answers or
 * [maxIterations] is reached. Emits [AgentEvent]s for progress indication.
 */
class AgentRuntime(
    private val backend: LlmBackend,
    private val tools: ToolRegistry,
    private val maxIterations: Int = 6,
    private val maxTokens: Int? = 512,
    private val temperature: Float? = 0.3f,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun run(
        model: String,
        systemPrompt: String,
        history: List<LlmMessage>,
        userText: String,
        onEvent: suspend (AgentEvent) -> Unit = {},
    ): AgentTurnResult {
        val started = TimeSource.Monotonic.markNow()
        val toolLanguage = SpeechLanguages.detect(userText)
        val turnToolCounts = mutableMapOf<String, Int>()
        val executedCalls = mutableMapOf<String, Int>()
        var forceFinalAnswer = false
        val gatheredResults = ArrayList<Pair<String, String>>()
        val work = ArrayList<LlmMessage>(history.size + 4)
        work += history
        work += LlmMessage("user", content = userText)
        val historySize = history.size

        onEvent(AgentEvent.TurnStarted(model))
        try {
            for (iteration in 0 until maxIterations) {
                onEvent(AgentEvent.Thinking(iteration, model))
                val requestMessages = buildRequestMessages(systemPrompt, work).let { base ->
                    if (forceFinalAnswer) {
                        base + LlmMessage(
                            "user",
                            buildFinalAnswerDirective(toolLanguage, gatheredResults),
                        )
                    } else {
                        base
                    }
                }
                val request = LlmRequest(
                    model = model,
                    messages = requestMessages,
                    tools = if (forceFinalAnswer) emptyList() else tools.specs,
                    maxTokens = maxTokens,
                    temperature = temperature,
                )
                val response = try {
                    backend.complete(request)
                } catch (e: LlmException) {
                    if (e.message == "Cancelled") throw AgentCancelledException()
                    throw e
                }

                if (response.toolCalls.isNotEmpty()) {
                    work += LlmMessage(
                        role = "assistant",
                        content = response.content,
                        toolCalls = response.toolCalls,
                    )
                    for (call in response.toolCalls) {
                        val tool = tools.find(call.name)
                        if (tool == null) {
                            val message = "Unknown tool '${call.name}'. Available tools: ${toolNames()}."
                            onEvent(AgentEvent.ToolStarted(call.id, call.name, "Unknown tool ${call.name}"))
                            onEvent(AgentEvent.ToolFinished(call.id, call.name, false, "Tool not found", 0))
                            work += LlmMessage("tool", content = message, toolCallId = call.id, name = call.name)
                            continue
                        }
                        val arguments = parseArguments(call)
                        val callKey = call.name + "|" + call.argumentsJson.trim()
                        val seenCount = (executedCalls[callKey] ?: 0) + 1
                        executedCalls[callKey] = seenCount
                        if (seenCount > 2) {
                            onEvent(AgentEvent.ToolStarted(call.id, tool.name, "Stopping repeated tool call"))
                            onEvent(
                                AgentEvent.ToolFinished(
                                    call.id,
                                    tool.name,
                                    false,
                                    "Repeated call blocked",
                                    0,
                                    finalTitle = "Stopping repeated tool call",
                                ),
                            )
                            work += LlmMessage(
                                "tool",
                                content = "This exact tool call was already repeated. Do not call more tools; answer the user now using the information already gathered.",
                                toolCallId = call.id,
                                name = call.name,
                            )
                            forceFinalAnswer = true
                            continue
                        }
                        val toolStart = TimeSource.Monotonic.markNow()
                        val title = runCatching { tool.title(arguments) }.getOrDefault("Running ${tool.name}")
                        onEvent(AgentEvent.ToolStarted(call.id, tool.name, title))
                        println("Athina tool: ${call.name} ${call.argumentsJson.take(200)}")
                        val result = try {
                            tool.execute(
                                arguments,
                                ToolContext(language = toolLanguage, toolCounts = turnToolCounts) { message, fraction ->
                                    onEvent(AgentEvent.ToolProgress(call.id, message, fraction))
                                },
                            )
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            val failed = ToolResult("Error: ${t.message ?: "tool execution failed"}", "Failed")
                            ToolResult(
                                output = failed.output,
                                summary = "Failed: ${t.message ?: t::class.simpleName}",
                            ).also {
                                onEvent(
                                    AgentEvent.ToolFinished(
                                        call.id, tool.name, false, it.summary,
                                        toolStart.elapsedNow().inWholeMilliseconds,
                                    ),
                                )
                            }.also {
                                work += LlmMessage("tool", content = it.output, toolCallId = call.id, name = tool.name)
                            }
                            null
                        }
                        if (result != null) {
                            val elapsed = toolStart.elapsedNow().inWholeMilliseconds
                            onEvent(
                                AgentEvent.ToolFinished(
                                    call.id,
                                    tool.name,
                                    true,
                                    result.summary,
                                    elapsed,
                                    finalTitle = result.finalTitle,
                                ),
                            )
                            work += LlmMessage("tool", content = result.output, toolCallId = call.id, name = tool.name)
                            if (result.requestFinalAnswer) {
                                forceFinalAnswer = true
                            } else if (result.output.isNotBlank()) {
                                gatheredResults += call.name to result.output
                            }
                        }
                    }
                    continue
                }

                val finalText = response.content.trim()
                if (finalText.isEmpty()) throw LlmException("The model returned an empty reply.")
                work += LlmMessage("assistant", content = finalText)
                val elapsed = started.elapsedNow().inWholeMilliseconds
                onEvent(AgentEvent.ReplyReady(finalText))
                onEvent(AgentEvent.TurnFinished(finalText, elapsed))
                return AgentTurnResult(
                    finalText = finalText,
                    newMessages = work.drop(historySize),
                    elapsedMs = elapsed,
                )
            }
            throw LlmException("The agent exceeded its maximum of $maxIterations tool steps.")
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            val message = t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName ?: "Agent failed"
            onEvent(AgentEvent.TurnFailed(message))
            throw t
        }
    }

    private fun buildRequestMessages(systemPrompt: String, work: List<LlmMessage>): List<LlmMessage> =
        if (systemPrompt.isBlank()) work else listOf(LlmMessage("system", systemPrompt)) + work

    /**
     * When tools have to be hidden to force a final reply, small local models only see their
     * tool messages through the chat template (which can drop or de-emphasize them once the
     * tools schema is absent). Repeat the gathered facts in a regular user message and ask
     * explicitly for a direct spoken answer so the model states the actual numbers/details
     * instead of replying "as mentioned".
     */
    private fun buildFinalAnswerDirective(language: String, results: List<Pair<String, String>>): String {
        val greek = language == "el"
        val facts = if (results.isEmpty()) {
            if (greek) "Δεν υπάρχουν διαθέσιμα δεδομένα εργαλείων." else "No tool data is available."
        } else {
            results.joinToString("\n\n") { (_, output) ->
                val trimmed = output.trim()
                if (trimmed.length > 1800) trimmed.take(1800) + "…" else trimmed
            }
        }
        return if (greek) {
            "Απάντησε τώρα κατευθείαν στα ελληνικά σε 1-2 σύντομες προτάσεις, χρησιμοποιώντας ΜΟΝΟ τα πραγματικά δεδομένα παρακάτω. " +
                "Ανέφερε συγκεκριμένα την τοποθεσία και τους αριθμούς/θερμοκρασία/κατάσταση που υπάρχουν. " +
                "Μη πεις «όπως αναφέρθηκε», μην αναφέρεις εργαλεία και μην καλέσεις άλλα εργαλεία.\n\n" +
                "Δεδομένα εργαλείων:\n$facts"
        } else {
            "Answer the user's question now in one or two short spoken sentences, using ONLY the real tool data below. " +
                "State the concrete location and numbers/conditions it contains. " +
                "Do not say \"as mentioned\", do not mention tools, and do not call any more tools.\n\n" +
                "Tool data:\n$facts"
        }
    }

    private fun parseArguments(call: LlmToolCall): JsonObject {
        val raw = call.argumentsJson.trim()
        if (raw.isEmpty()) return buildJsonObject { }
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { buildJsonObject { } }
    }

    private fun toolNames(): String = tools.specs.joinToString(", ") { it.name }
}

class AgentCancelledException : Exception("Cancelled")

/** Helper for tools to report a simple string result. */
fun toolJson(vararg pairs: Pair<String, String>): String = buildJsonObject {
    pairs.forEach { (key, value) -> put(key, value) }
}.toString()
