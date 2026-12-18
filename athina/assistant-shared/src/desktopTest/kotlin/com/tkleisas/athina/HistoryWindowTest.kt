package com.tkleisas.athina

import com.tkleisas.athina.llm.LlmMessage
import com.tkleisas.athina.llm.LlmToolCall
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryWindowTest {
    private fun turn(i: Int): List<LlmMessage> = listOf(
        LlmMessage("user", "question $i"),
        LlmMessage("assistant", "answer $i"),
    )

    @Test
    fun keepsMostRecentWholeTurnsWithinMessageLimit() {
        val history = (1..20).flatMap { turn(it) } // 40 messages
        val kept = selectHistoryWindow(history, maxMessages = 64)
        assertEquals(40, kept.size)
        assertEquals("user", kept.first().role)

        val smaller = selectHistoryWindow(history, maxMessages = 16)
        assertEquals(16, smaller.size)
        assertEquals("question 13", smaller.first().content)
        assertEquals("answer 20", smaller.last().content)
        assertTrue(smaller.first().role == "user")
    }

    @Test
    fun keepsToolGroupsTogetherOnUserBoundary() {
        val history = buildList {
            add(LlmMessage("user", "what time is it?"))
            add(LlmMessage("assistant", "", toolCalls = listOf(LlmToolCall("c1", "utility", """{"action":"get_datetime"}"""))))
            add(LlmMessage("tool", "Current local date/time: ...", toolCallId = "c1", name = "utility"))
            add(LlmMessage("assistant", "It is 4:20 PM."))
            add(LlmMessage("user", "thanks"))
            add(LlmMessage("assistant", "You're welcome!"))
        }
        // Limit of 4 messages: cannot start at the tool-call turn (first 4 messages), so keep only the last turn.
        val kept = selectHistoryWindow(history, maxMessages = 4)
        assertEquals(2, kept.size)
        assertEquals("thanks", kept.first().content)
        assertEquals("assistant", kept.last().role)
    }

    @Test
    fun trimsByCharacterBudgetForSmallOnDeviceContext() {
        val longAnswer = "x".repeat(500)
        val history = listOf(
            LlmMessage("user", "old question"),
            LlmMessage("assistant", longAnswer),
            LlmMessage("user", "new question"),
            LlmMessage("assistant", "short answer"),
        )
        val kept = selectHistoryWindow(history, maxMessages = 64, maxChars = 500)
        assertEquals(2, kept.size)
        assertEquals("new question", kept.first().content)
        assertEquals("short answer", kept.last().content)
    }
}
