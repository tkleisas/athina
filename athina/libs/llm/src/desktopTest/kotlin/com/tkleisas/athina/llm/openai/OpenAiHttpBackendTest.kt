package com.tkleisas.athina.llm.openai

import com.tkleisas.athina.llm.LlmException
import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmRequest
import com.tkleisas.athina.llm.LlmToolSpec
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpenAiHttpBackendTest {
    @Test
    fun buildsChatCompletionsUrl() {
        assertEquals("http://localhost:11434/v1/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("http://localhost:11434/v1"))
        assertEquals("http://localhost:11434/v1/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("http://localhost:11434/v1/"))
        assertEquals("http://localhost:11434/v1/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("http://localhost:11434"))
        assertEquals("https://api.deepseek.com/v1/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("https://api.deepseek.com/v1"))
        assertEquals("https://opencode.ai/zen/v1/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("https://opencode.ai/zen/v1"))
        assertEquals("http://host/chat/completions", OpenAiHttpBackend.chatCompletionsUrl("http://host/chat/completions"))
    }

    @Test
    fun chatParsesReplyAndSendsAuthorization() = runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var seenAuth: String? = null
        var seenBody: String? = null
        server.createContext("/v1/chat/completions") { exchange ->
            seenAuth = exchange.requestHeaders.getFirst("Authorization")
            seenBody = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val json = """{"choices":[{"message":{"role":"assistant","content":"Γεια σου! Πώς μπορώ να βοηθήσω;"}}],"usage":{"prompt_tokens":12,"completion_tokens":7}}"""
            val bytes = json.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val backend = OpenAiHttpBackend("http://127.0.0.1:$port/v1", "sk-test")
            val reply = backend.complete(
                LlmRequest(
                    model = "demo-model",
                    messages = listOf(LlmMessage("system", "Be brief."), LlmMessage("user", "Γεια σου")),
                ),
            )
            assertEquals("Γεια σου! Πώς μπορώ να βοηθήσω;", reply.content)
            assertEquals(12, reply.promptTokens)
            assertEquals(7, reply.completionTokens)
            assertEquals("Bearer sk-test", seenAuth)
            assertNotNull(seenBody)
            assertTrue(seenBody!!.contains("\"model\":\"demo-model\""))
            assertTrue(seenBody!!.contains("\"role\":\"system\""))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sendsToolsAndParsesToolCalls() = runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var seenBody: String? = null
        server.createContext("/v1/chat/completions") { exchange ->
            seenBody = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val json = """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_abc","type":"function","function":{"name":"get_datetime","arguments":"{}"}}]}}]}"""
            val bytes = json.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val backend = OpenAiHttpBackend("http://127.0.0.1:$port/v1")
            val reply = backend.complete(
                LlmRequest(
                    model = "demo",
                    messages = listOf(LlmMessage("user", "What time is it?")),
                    tools = listOf(LlmToolSpec("get_datetime", "Gets date and time", """{"type":"object","properties":{}}""")),
                ),
            )
            assertEquals("", reply.content)
            assertEquals(1, reply.toolCalls.size)
            assertEquals("call_abc", reply.toolCalls[0].id)
            assertEquals("get_datetime", reply.toolCalls[0].name)
            assertEquals("{}", reply.toolCalls[0].argumentsJson)
            val body = seenBody!!
            assertTrue(body.contains("\"tools\":["), body)
            assertTrue(body.contains("\"tool_choice\":\"auto\""), body)
            assertTrue(body.contains("\"name\":\"get_datetime\""), body)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun chatSurfacesApiErrorMessage() = runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val json = """{"error":{"message":"model not found"}}"""
            val bytes = json.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val backend = OpenAiHttpBackend("http://127.0.0.1:$port/v1")
            val error = assertFailsWith<LlmException> {
                backend.complete(LlmRequest(model = "missing", messages = listOf(LlmMessage("user", "hi"))))
            }
            assertTrue(error.message!!.contains("HTTP 404"), error.message)
            assertTrue(error.message!!.contains("model not found"), error.message)
        } finally {
            server.stop(0)
        }
    }
}
