package com.tkleisas.athina

import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmToolCall
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionStoreTest {
    @Test
    fun roundTripsRecentHistoryAndToolConversation() {
        val file = File.createTempFile("athina-session-", ".json")
        try {
            val history = listOf(
                HistoryEntry(
                    id = 42,
                    text = "Τι καιρό κάνει στην Καλαμάτα;",
                    source = "Wake word",
                    audioSeconds = 2.4,
                    elapsedMs = 120,
                    language = LanguageOption.GREEK,
                    style = TranscriptStyle.CLEAN,
                    timeLabel = "02:10",
                ),
            )
            val conversation = listOf(
                LlmMessage("user", "Τι καιρό κάνει στην Καλαμάτα;"),
                LlmMessage(
                    "assistant",
                    "",
                    toolCalls = listOf(LlmToolCall("call_0", "utility", """{"action":"get_weather","text":"Καλαμάτα"}""")),
                ),
                LlmMessage("tool", "Καιρός για Καλαμάτα: 9°C, αίθριος", toolCallId = "call_0", name = "utility"),
                LlmMessage("assistant", "Στην Καλαμάτα έχει 9 βαθμούς Κελσίου."),
            )
            SessionStore(file).save(history, conversation)

            val loaded = SessionStore(file).load()
            assertEquals(history, loaded.history)
            assertEquals(conversation, loaded.conversation)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingOrCorruptSessionFileReturnsEmptyState() {
        val missing = File.createTempFile("athina-session-missing-", ".json").apply { delete() }
        assertTrue(SessionStore(missing).load().history.isEmpty())
        assertTrue(SessionStore(missing).load().conversation.isEmpty())

        val corrupt = File.createTempFile("athina-session-corrupt-", ".json")
        try {
            corrupt.writeText("{not valid json")
            assertEquals(PersistedSession(), SessionStore(corrupt).load())
        } finally {
            corrupt.delete()
            missing.delete()
        }
    }

    @Test
    fun capsSavedRecentHistoryAtFortyEntries() {
        val file = File.createTempFile("athina-session-cap-", ".json")
        try {
            val entries = (1..50).map { index ->
                HistoryEntry(
                    id = index.toLong(),
                    text = "entry $index",
                    source = "Microphone",
                    audioSeconds = 1.0,
                    elapsedMs = 10,
                    language = LanguageOption.ENGLISH,
                    style = TranscriptStyle.VERBATIM,
                    timeLabel = "00:00",
                )
            }
            SessionStore(file).save(entries, emptyList())
            val loaded = SessionStore(file).load()
            assertEquals(40, loaded.history.size)
            assertEquals(1L, loaded.history.first().id)
            assertEquals(40L, loaded.history.last().id)
            assertTrue(loaded.conversation.isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun ignoresUnknownToolCallFieldsAndMissingToolNames() {
        val file = File.createTempFile("athina-session-tool-", ".json")
        try {
            file.writeText(
                """{"version":1,"history":[],"conversation":[{"role":"tool","content":"done","toolCallId":"c1"},{"role":"assistant","content":"ok"}]}""",
            )
            val loaded = SessionStore(file).load()
            assertEquals(2, loaded.conversation.size)
            assertEquals("c1", loaded.conversation[0].toolCallId)
            assertNull(loaded.conversation[0].name)
            assertEquals("ok", loaded.conversation[1].content)
        } finally {
            file.delete()
        }
    }
}
