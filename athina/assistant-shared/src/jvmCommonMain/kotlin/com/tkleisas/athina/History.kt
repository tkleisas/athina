package com.tkleisas.athina

import com.tkleisas.athina.llm.LlmMessage

/** Rough character cost of a message (content + tool-call payload) for context budgeting. */
internal fun estimateMessageChars(message: LlmMessage): Int {
    val toolChars = message.toolCalls.sumOf { it.id.length + it.name.length + it.argumentsJson.length + 24 }
    return message.content.length + toolChars + 24
}

/**
 * Keeps the most recent messages that fit [maxMessages] and optionally [maxChars],
 * always starting on a `user` message so assistant tool-call / tool-result groups
 * are never split from their turn.
 */
internal fun selectHistoryWindow(
    history: List<LlmMessage>,
    maxMessages: Int,
    maxChars: Int? = null,
): List<LlmMessage> {
    if (history.isEmpty()) return emptyList()
    val limit = maxMessages.coerceAtLeast(1)
    val cutPoints = history.indices.filter { history[it].role == "user" } + history.size
    for (start in cutPoints) {
        val slice = history.subList(start, history.size)
        if (slice.size > limit) continue
        if (maxChars != null && slice.sumOf { estimateMessageChars(it) } > maxChars) continue
        return slice.toList()
    }
    return emptyList()
}
