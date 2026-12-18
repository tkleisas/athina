package com.tkleisas.athina.agent

import com.tkleisas.athina.speech.core.DeviceLocation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import java.util.UUID

data class MemoryItem(val id: String, val text: String, val createdAtEpochMs: Long)

/**
 * Tiny persistent long-term memory: a JSON file of facts the user asked Athina
 * to remember. Thread-safe and dependency-free.
 */
class MemoryStore(private val file: File) {
    private val mutex = Any()
    private val items = mutableListOf<MemoryItem>()

    init {
        load()
    }

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val arr = root["items"] as? JsonArray ?: return
            items.clear()
            for (element in arr) {
                val obj = element as? JsonObject ?: continue
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: continue
                val ts = obj["createdAt"]?.jsonPrimitive?.intOrNull?.toLong() ?: 0L
                items += MemoryItem(id, text, ts)
            }
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val root = buildJsonObject {
                put("items", buildJsonArray {
                    items.forEach { item ->
                        add(buildJsonObject {
                            put("id", item.id)
                            put("text", item.text)
                            put("createdAt", item.createdAtEpochMs)
                        })
                    }
                })
            }
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(root.toString())
            if (!temp.renameTo(file)) {
                file.writeText(root.toString())
                temp.delete()
            }
        }
    }

    fun remember(text: String): MemoryItem = synchronized(mutex) {
        val item = MemoryItem(UUID.randomUUID().toString().take(8), text.trim(), System.currentTimeMillis())
        items += item
        save()
        item
    }

    fun recall(query: String, limit: Int = 5): List<MemoryItem> = synchronized(mutex) {
        val q = query.trim()
        val matched = if (q.isEmpty()) items.reversed() else items.filter { it.text.contains(q, ignoreCase = true) }.reversed()
        matched.take(limit)
    }

    fun forget(query: String): Int = synchronized(mutex) {
        val q = query.trim()
        val removed = if (q.isEmpty()) items.size else items.count { it.text.contains(q, ignoreCase = true) }
        if (q.isEmpty()) items.clear() else items.removeAll { it.text.contains(q, ignoreCase = true) }
        if (removed > 0) save()
        removed
    }

    fun all(): List<MemoryItem> = synchronized(mutex) { items.toList() }
}

/**
 * Built-in safe tools for Athina. Deliberately one compact `utility` tool:
 * every extra tool schema costs ~165 prompt tokens on small on-device models.
 */
object BuiltinTools {
    fun create(
        memory: MemoryStore,
        locationProvider: (suspend () -> DeviceLocation?)? = null,
    ): List<AgentTool> = listOf(UtilityTool(memory, locationProvider))

    class UtilityTool(
        private val memory: MemoryStore,
        private val locationProvider: (suspend () -> DeviceLocation?)? = null,
    ) : AgentTool {
        override val name = "utility"
        override val description =
            "Actions: get_datetime (current local date and time), get_location (approximate device location), " +
                "remember (save a fact in long-term memory), recall (search long-term memory), forget (delete matching memories). " +
                "'text' is the fact or query for memory actions."
        override val parametersJson =
            """{"type":"object","properties":{"action":{"type":"string","enum":["get_datetime","get_location","remember","recall","forget"]},"text":{"type":"string"}},"required":["action"]}"""

        override fun title(arguments: JsonObject): String = when (arguments.str("action")?.lowercase()) {
            "get_datetime" -> "Checking local date & time"
            "get_location" -> "Checking device location"
            "remember" -> "Saving to memory"
            "recall" -> "Searching memory"
            "forget" -> "Updating memory"
            else -> "Running utility"
        }

        override suspend fun execute(arguments: JsonObject, context: ToolContext): ToolResult {
            val action = arguments.str("action").orEmpty().lowercase()
            val text = arguments.str("text").orEmpty().trim()
            return when (action) {
                "get_datetime" -> {
                    val now = java.time.ZonedDateTime.now()
                    ToolResult(formatDateTime(now), "Local time ${now.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ENGLISH))} · ${now.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}")
                }
                "get_location" -> {
                    val loc = locationProvider?.invoke()
                    if (loc == null) {
                        ToolResult(
                            "Device location unavailable (location permission not granted, no location fix, or not supported on this platform).",
                            "Location unavailable",
                        )
                    } else {
                        ToolResult(
                            formatLocation(loc),
                            loc.place?.let { "Near $it" } ?: "±${loc.accuracyMeters?.toInt() ?: "?"} m",
                        )
                    }
                }
                "remember" -> {
                    if (text.isEmpty()) return ToolResult("Error: 'text' is required to remember a fact.", "Nothing to save")
                    val item = memory.remember(text)
                    ToolResult("Remembered (id ${item.id}): $text", "Saved to memory")
                }
                "recall" -> {
                    val found = memory.recall(text)
                    if (found.isEmpty()) {
                        ToolResult(
                            if (text.isEmpty()) "Long-term memory is empty." else "No memories matched '$text'.",
                            "No matching memories",
                        )
                    } else {
                        val joined = found.joinToString("\n") { "- ${it.text}" }
                        ToolResult("Memories:\n$joined", "Recalled ${found.size} memor${if (found.size == 1) "y" else "ies"}")
                    }
                }
                "forget" -> {
                    val removed = memory.forget(text)
                    val msg = if (removed == 0) "No memories matched '$text'." else "Forgot $removed memor${if (removed == 1) "y" else "ies"}."
                    ToolResult(msg, msg)
                }
                else -> ToolResult("Error: unknown action '$action' (use get_datetime, get_location, remember, recall or forget).", "Unknown action")
            }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}

/**
 * Formats date/time for the model with an explicit ISO date and English weekday so small
 * multilingual models do not misread a localized weekday name (e.g. Greek "Παρασκευή").
 */
internal fun formatDateTime(now: java.time.ZonedDateTime): String {
    val iso = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ENGLISH))
    val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
    val weekdayNumber = now.dayOfWeek.value // Monday=1 .. Sunday=7
    return "Current local date/time: $iso (${now.zone.id})\n" +
        "Weekday: $weekday (ISO weekday $weekdayNumber, Monday=1; date ${now.toLocalDate()})."
}

internal fun formatLocation(location: DeviceLocation): String = buildString {
    append("Device location: ")
    append(String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude))
    val details = buildList {
        location.accuracyMeters?.let { add("±${it.toInt()} m") }
        location.provider?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (details.isNotEmpty()) append(" (${details.joinToString(", ")})")
    location.place?.takeIf { it.isNotBlank() }?.let { place ->
        append("\nApproximate place: ")
        append(place)
    }
}
