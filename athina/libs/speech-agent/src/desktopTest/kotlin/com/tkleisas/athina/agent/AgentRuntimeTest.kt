package com.tkleisas.athina.agent

import com.tkleisas.athina.llm.LlmBackend
import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmRequest
import com.tkleisas.athina.llm.LlmResponse
import com.tkleisas.athina.llm.LlmToolCall
import com.tkleisas.athina.llm.LlmToolSpec
import com.tkleisas.athina.speech.core.DeviceLocation
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeBackend(private val responses: MutableList<LlmResponse>) : LlmBackend {
    override val name = "fake"
    val requests = mutableListOf<LlmRequest>()
    override suspend fun complete(request: LlmRequest): LlmResponse {
        requests += request
        return responses.removeAt(0)
    }
}

private class EchoTool : AgentTool {
    override val name = "lookup"
    override val description = "Looks up a value"
    override val parametersJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""
    override fun title(arguments: kotlinx.serialization.json.JsonObject) = "Looking up"
    override suspend fun execute(arguments: kotlinx.serialization.json.JsonObject, context: ToolContext): ToolResult {
        context.progress("halfway", 0.5f)
        val q = arguments["query"]?.toString()?.trim('"') ?: ""
        return ToolResult("result for $q", "Found ${q.uppercase()}")
    }
}

class AgentRuntimeTest {
    @Test
    fun runsToolLoopAndEmitsProgressEvents() = runBlocking {
        val backend = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("call_1", "lookup", """{"query":"athens"}"""))),
                LlmResponse(content = "It is sunny in Athens."),
            ),
        )
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())))
        val events = mutableListOf<AgentEvent>()
        val result = runtime.run(
            model = "test-model",
            systemPrompt = "You are Athina.",
            history = listOf(LlmMessage("user", "hi"), LlmMessage("assistant", "hello")),
            userText = "Weather in Athens?",
            onEvent = { events += it },
        )
        assertEquals("It is sunny in Athens.", result.finalText)
        assertEquals(4, result.newMessages.size) // user + assistant tool_call + tool + final assistant
        assertEquals(2, backend.requests.size)
        assertEquals(1, backend.requests[1].messages.count { it.role == "tool" })
        assertTrue(backend.requests[0].messages.first().role == "system")
        assertEquals(1, backend.requests[0].tools.size)

        val types = events.map { it::class.simpleName }
        assertEquals(
            listOf("TurnStarted", "Thinking", "ToolStarted", "ToolProgress", "ToolFinished", "Thinking", "ReplyReady", "TurnFinished"),
            types,
        )
        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertTrue(finished.ok)
        assertEquals("Found ATHENS", finished.summary)
    }

    @Test
    fun unknownToolFeedsErrorBackToModel() = runBlocking {
        val backend = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c1", "missing_tool", "{}"))),
                LlmResponse(content = "Sorry, I could not do that."),
            ),
        )
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())))
        val result = runtime.run("m", "sys", emptyList(), "do it")
        assertEquals("Sorry, I could not do that.", result.finalText)
        val toolMsg = backend.requests[1].messages.last { it.role == "tool" }
        assertTrue(toolMsg.content.contains("Unknown tool"))
    }

    @Test
    fun memoryToolPersistsAcrossInstances() = runBlocking {
        val file = File.createTempFile("athina-memory-test-", ".json")
        file.delete()
        try {
            val store = MemoryStore(file)
            val registry = ToolRegistry(BuiltinTools.create(store))
            fun args(json: String) = kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject
            val noProgress = ToolContext { _, _ -> }
            val utility = registry.find("utility")!!
            assertEquals(1, registry.size)
            utility.execute(args("""{"action":"remember","text":"My favourite colour is blue"}"""), noProgress)

            val reloaded = ToolRegistry(BuiltinTools.create(MemoryStore(file)))
            val found = reloaded.find("utility")!!.execute(args("""{"action":"recall","text":"blue"}"""), noProgress)
            assertTrue(found.output.contains("blue"), found.output)

            val forgot = reloaded.find("utility")!!.execute(args("""{"action":"forget","text":"blue"}"""), noProgress)
            assertTrue(forgot.output.contains("Forgot 1"), forgot.output)
            assertTrue(MemoryStore(file).all().isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun supportsMoreThanFiveToolSteps() = runBlocking {
        val responses = mutableListOf<LlmResponse>()
        for (i in 1..8) {
            responses += LlmResponse(
                content = "",
                toolCalls = listOf(LlmToolCall("call_$i", "lookup", """{"query":"item$i"}""")),
            )
        }
        responses += LlmResponse(content = "Done after 8 tool calls.")
        val backend = FakeBackend(responses)
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())), maxIterations = 20)
        val result = runtime.run("m", "sys", emptyList(), "go")
        assertEquals("Done after 8 tool calls.", result.finalText)
        assertEquals(9, backend.requests.size)
        assertEquals(8, result.newMessages.count { it.role == "tool" })
    }

    @Test
    fun stopsAtConfiguredStepLimit() = runBlocking {
        val responses = MutableList(8) {
            LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c$it", "lookup", """{"query":"x"}""")))
        }
        val backend = FakeBackend(responses)
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())), maxIterations = 5)
        val error = kotlin.test.assertFailsWith<com.tkleisas.athina.llm.LlmException> {
            runtime.run("m", "sys", emptyList(), "go")
        }
        assertTrue(error.message!!.contains("maximum of 5 tool steps"), error.message)
    }

    @Test
    fun thirdIdenticalToolCallIsBlockedAndFinalAnswerForced() = runBlocking {
        val backend = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c1", "lookup", """{"query":"x"}"""))),
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c2", "lookup", """{"query":"x"}"""))),
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c3", "lookup", """{"query":"x"}"""))),
                LlmResponse(content = "Final answer from prior results."),
            ),
        )
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())), maxIterations = 5)
        val result = runtime.run("m", "sys", emptyList(), "go")
        assertEquals("Final answer from prior results.", result.finalText)
        assertEquals(4, backend.requests.size)
        assertTrue(backend.requests[3].tools.isEmpty(), "final forced call must not expose tools")
        val finalMessages = backend.requests[3].messages
        assertEquals("user", finalMessages.last().role)
        assertTrue(finalMessages.last().content.contains("using ONLY the real tool data"), finalMessages.last().content)
        assertTrue(finalMessages.last().content.contains("result for x"), "gathered tool output must be restated in final prompt")
        assertTrue(finalMessages.last().content.contains("do not call any more tools"), finalMessages.last().content)
        assertEquals(3, result.newMessages.count { it.role == "tool" })
        assertTrue(result.newMessages.last { it.role == "tool" }.content.contains("Do not call more tools"))
    }

    @Test
    fun finalAnswerDirectiveIsGreekAndIncludesGatheredFacts() = runBlocking {
        val backend = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c1", "lookup", """{"query":"kalamata"}"""))),
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c2", "lookup", """{"query":"kalamata"}"""))),
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c3", "lookup", """{"query":"kalamata"}"""))),
                LlmResponse(content = "Στην Καλαμάτα έχει 9 βαθμούς Κελσίου."),
            ),
        )
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(EchoTool())), maxIterations = 5)
        val result = runtime.run("m", "sys", emptyList(), "Τι καιρό κάνει στην Καλαμάτα;")
        assertEquals("Στην Καλαμάτα έχει 9 βαθμούς Κελσίου.", result.finalText)
        val directive = backend.requests[3].messages.last()
        assertEquals("user", directive.role)
        assertTrue(directive.content.contains("Απάντησε τώρα κατευθείαν στα ελληνικά"), directive.content)
        assertTrue(directive.content.contains("result for kalamata"), directive.content)
        assertTrue(directive.content.contains("Μη πεις «όπως αναφέρθηκε»"), directive.content)
    }

    @Test
    fun toolContextCarriesUserLanguage() = runBlocking {
        var seenLanguage: String? = null
        val langTool = object : AgentTool {
            override val name = "probe"
            override val description = "Probe"
            override val parametersJson = """{"type":"object","properties":{}}"""
            override suspend fun execute(arguments: kotlinx.serialization.json.JsonObject, context: ToolContext): ToolResult {
                seenLanguage = context.language
                return ToolResult("ok")
            }
        }
        val backend = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c1", "probe", "{}"))),
                LlmResponse(content = "Εντάξει."),
            ),
        )
        val runtime = AgentRuntime(backend, ToolRegistry(listOf(langTool)))
        runtime.run("m", "sys", emptyList(), "Τι ώρα είναι;")
        assertEquals("el", seenLanguage)
        seenLanguage = null
        val backend2 = FakeBackend(
            mutableListOf(
                LlmResponse(content = "", toolCalls = listOf(LlmToolCall("c2", "probe", "{}"))),
                LlmResponse(content = "Okay."),
            ),
        )
        AgentRuntime(backend2, ToolRegistry(listOf(langTool))).run("m", "sys", emptyList(), "What time is it?")
        assertEquals("en", seenLanguage)
    }

    @Test
    fun dateTimeActionReportsTime() = runBlocking {
        val file = File.createTempFile("athina-mem-unused", ".json")
        try {
            val tool = BuiltinTools.create(MemoryStore(file)).single()
            val result = tool.execute(
                kotlinx.serialization.json.Json.parseToJsonElement("""{"action":"get_datetime"}""") as kotlinx.serialization.json.JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(result.output.contains("Current local date/time:"), result.output)
            assertTrue(result.output.contains("Weekday:"), result.output)
            assertTrue(result.summary.startsWith("Local time"), result.summary)
        } finally {
            file.delete()
        }
    }

    @Test
    fun dateTimeFormatterUsesIsoDateAndEnglishWeekday() {
        val zdt = java.time.ZonedDateTime.of(2026, 12, 18, 16, 21, 5, 0, java.time.ZoneId.of("Europe/Athens"))
        val text = formatDateTime(zdt)
        assertTrue(text.contains("2026-12-18 16:21:05"), text)
        assertTrue(text.contains("Weekday: Friday"), text)
        assertTrue(text.contains("ISO weekday 5"), text)
        assertTrue(!text.contains("Saturday"), text)
    }

    @Test
    fun locationActionUsesProviderAndFormatsPlace() = runBlocking {
        val file = File.createTempFile("athina-mem-unused", ".json")
        try {
            val tool = BuiltinTools.create(MemoryStore(file)) {
                DeviceLocation(
                    latitude = 37.9838,
                    longitude = 23.7275,
                    accuracyMeters = 35f,
                    place = "Athens, Attica, Greece",
                    provider = "network",
                )
            }.single()
            val result = tool.execute(
                kotlinx.serialization.json.Json.parseToJsonElement("""{"action":"get_location"}""") as kotlinx.serialization.json.JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(result.output.contains("37.98380, 23.72750"), result.output)
            assertTrue(result.output.contains("Athens, Attica, Greece"), result.output)
            assertTrue(result.output.contains("±35 m"), result.output)
            assertEquals("Near Athens, Attica, Greece", result.summary)
        } finally {
            file.delete()
        }
    }

    @Test
    fun locationActionReportsUnavailableWhenNoProviderOrPermission() = runBlocking {
        val file = File.createTempFile("athina-mem-unused", ".json")
        try {
            val tool = BuiltinTools.create(MemoryStore(file)) { null }.single()
            val result = tool.execute(
                kotlinx.serialization.json.Json.parseToJsonElement("""{"action":"get_location"}""") as kotlinx.serialization.json.JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(result.output.contains("Device location unavailable"), result.output)
            assertEquals("Location unavailable", result.summary)
        } finally {
            file.delete()
        }
    }
}
