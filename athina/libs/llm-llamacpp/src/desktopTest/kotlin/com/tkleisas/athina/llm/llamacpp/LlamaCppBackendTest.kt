package com.tkleisas.athina.llm.llamacpp

import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmRequest
import com.tkleisas.athina.llm.LlmToolSpec
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class LlamaCppBackendTest {
    private fun repoFile(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(8) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir?.parentFile
        }
        return null
        kotlin.test.assertNull(LlamaCppBackend.parseTextToolCall("""{"name":"get_datetime","parameters":{}}""", setOf("web_search")))
        kotlin.test.assertEquals(
            """{"action":"web_search","text":"latest news"}""",
            LlamaCppBackend.parseTextToolCall(
                """{"name":"web_search","parameters":{"action":"web_search","text":"latest news"}}""",
                setOf("utility"),
            )?.argumentsJson,
        )
        kotlin.test.assertEquals(
            """{"action":"remember","text":"blue"}""",
            LlamaCppBackend.parseTextToolCall(
                """{"name":"remember","parameters":{"action":"remember","text":"blue"}""",
                setOf("utility"),
            )?.argumentsJson,
        )
        kotlin.test.assertEquals(
            """{"action":"get_datetime"}""",
            LlamaCppBackend.parseTextToolCall(
                "```json\n{\n  \"type\": \"function\",\n  \"function\": {\n    \"name\": \"utility\",\n    \"parameters\": {\"action\": \"get_datetime\"}\n  }\n}\n```",
                setOf("utility"),
            )?.argumentsJson,
        )
    }

    @Test
    fun generatesReplyAndToolCallWhenModelPresent() = runBlocking {
        val model = repoFile("models/llm/Qwen3.5-2B-Q4_K_M.gguf") ?: return@runBlocking
        LlamaCppBackend(model.absolutePath, threads = 6, contextSize = 2048, maxTokens = 96).use { backend ->
            val tools = listOf(
                LlmToolSpec(
                    "get_datetime",
                    "Get the current local date and time.",
                    """{"type":"object","properties":{},"additionalProperties":false}""",
                ),
            )
            val response = backend.complete(
                LlmRequest(
                    model = "qwen3.5-2b",
                    messages = listOf(
                        LlmMessage("system", "You are Athina, a concise voice assistant. Use tools when needed."),
                        LlmMessage("user", "What time is it right now?"),
                    ),
                    tools = tools,
                ),
            )
            println("llama.cpp reply content='${response.content}' toolCalls=${response.toolCalls} elapsed=${response.elapsedMs}ms")
            assertTrue(response.toolCalls.isNotEmpty() || response.content.isNotBlank())
            if (response.toolCalls.isNotEmpty()) {
                assertTrue(response.toolCalls.any { it.name == "get_datetime" }, response.toolCalls.toString())
            }

            val answer = backend.complete(
                LlmRequest(
                    model = "qwen3.5-2b",
                    messages = listOf(
                        LlmMessage("system", "You are Athina. Reply in the user's language, briefly."),
                        LlmMessage("user", "Say hello in Greek in one short sentence."),
                    ),
                ),
            )
            println("llama.cpp Greek-ish reply='${answer.content}' elapsed=${answer.elapsedMs}ms")
            assertTrue(answer.content.isNotBlank())
        }
    }

    @Test
    fun krikriRawJsonToolCallAndToolResultLoopWhenModelPresent() = runBlocking {
        val model = repoFile("models/llm/llama-krikri-8b-instruct-q3_k_m.gguf") ?: return@runBlocking
        LlamaCppBackend(model.absolutePath, threads = 6, contextSize = 2048, maxTokens = 64).use { backend ->
            val tools = listOf(
                LlmToolSpec(
                    "utility",
                    "Actions: get_datetime (current local date and time)",
                    """{"type":"object","properties":{"action":{"type":"string","enum":["get_datetime"]}},"required":["action"]}""",
                ),
            )
            val first = backend.complete(
                LlmRequest(
                    model = "krikri",
                    messages = listOf(
                        LlmMessage("system", "You are Athina, a concise assistant. Always call the utility tool for time/date."),
                        LlmMessage("user", "Τι ώρα είναι;"),
                    ),
                    tools = tools,
                ),
            )
            println("krikri first content='${first.content}' tools=${first.toolCalls}")
            assertTrue(first.toolCalls.isNotEmpty(), "expected a parsed utility tool call, got content: ${first.content}")
            val call = first.toolCalls.first()
            val second = backend.complete(
                LlmRequest(
                    model = "krikri",
                    messages = listOf(
                        LlmMessage("system", "You are Athina, a concise assistant. Reply briefly in Greek."),
                        LlmMessage("user", "Τι ώρα είναι;"),
                        LlmMessage("assistant", "", toolCalls = listOf(call)),
                        LlmMessage("tool", "Current local date/time: 2026-12-30 00:55 (Europe/Athens)", toolCallId = call.id, name = "utility"),
                    ),
                ),
            )
            println("krikri second content='${second.content}'")
            assertTrue(second.content.isNotBlank())
        }
    }

}
