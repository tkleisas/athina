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

}
