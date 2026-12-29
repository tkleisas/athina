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
import kotlin.math.roundToInt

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
        webService: WebService? = HttpWebService(),
        weatherService: WeatherService? = OpenMeteoWeatherService(),
        locationProvider: (suspend () -> DeviceLocation?)? = null,
    ): List<AgentTool> = listOf(UtilityTool(memory, locationProvider, webService, weatherService))

    class UtilityTool(
        private val memory: MemoryStore,
        private val locationProvider: (suspend () -> DeviceLocation?)? = null,
        private val webService: WebService? = HttpWebService(),
        private val weatherService: WeatherService? = OpenMeteoWeatherService(),
    ) : AgentTool {
        override val name = "utility"
        override val description =
            "Actions: get_datetime (current local date/time), get_location (approximate device location), " +
                "get_weather (current conditions and today/tomorrow forecast; 'text' is an optional city, empty uses device location), " +
                "remember (save a fact), recall (search memories), forget (delete memories), " +
                "web_search (search the web; 'text' is the query), web_fetch (open a web page and return its readable text; 'text' is the full URL, e.g. https://example.com). " +
                "'text' is the fact, query, city or full URL."
        override val parametersJson =
            """{"type":"object","properties":{"action":{"type":"string","enum":["get_datetime","get_location","get_weather","remember","recall","forget","web_search","web_fetch"]},"text":{"type":"string"}},"required":["action"]}"""

        override fun title(arguments: JsonObject): String = when (arguments.str("action")?.lowercase()) {
            "get_datetime" -> "Checking local date & time"
            "get_location" -> "Checking device location"
            "get_weather" -> "Checking the weather"
            "remember" -> "Saving to memory"
            "recall" -> "Searching memory"
            "forget" -> "Updating memory"
            "web_search" -> "Searching the web"
            "web_fetch" -> "Reading web page"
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
                "get_weather" -> {
                    val service = weatherService ?: return ToolResult("Weather service is not available.", "Weather unavailable")
                    context.progress("Checking the weather…")
                    val location = if (text.isBlank()) locationProvider?.invoke() else null
                    val result = try {
                        service.weather(text.ifBlank { null }, location)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult("Weather lookup failed: ${t.message ?: t.javaClass.simpleName}", "Weather unavailable")
                    }
                    val report = result.report
                    if (report == null) {
                        ToolResult("Weather unavailable: ${result.error ?: "no data returned"}.", "Weather unavailable")
                    } else {
                        val summary = buildString {
                            append(report.place)
                            report.nowTempC?.let { append(" · ${it.roundToInt()}°C") }
                            report.nowCode?.let { append(" · ${OpenMeteoWeatherService.weatherCodeDescription(it)}") }
                        }
                        ToolResult(
                            OpenMeteoWeatherService.formatReport(report) +
                                "\nAnswer briefly in the user's language using these numbers; do not invent a forecast.",
                            summary,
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
                "web_search" -> {
                    if (text.isEmpty()) return ToolResult("Error: 'text' (search query) is required for web_search.", "Nothing to search")
                    val service = webService ?: return ToolResult("Web search is not available.", "Web search unavailable")
                    context.progress("Searching the web…")
                    val response = try {
                        service.search(text, 4)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult("Web search failed: ${t.message ?: t.javaClass.simpleName}", "Web search failed")
                    }
                    if (response.results.isEmpty()) {
                        ToolResult(
                            "No web search results for '$text'${response.error?.let { " ($it)" } ?: ""}.",
                            "No results",
                        )
                    } else {
                        val out = buildString {
                            append("Web search results for \"$text\" (${currentDateTimeContext()}).\n")
                            append("Use web_fetch on a result URL if you need more detail. Summarize the key points for the user in at most 2 short spoken sentences; never read URLs aloud.\n")
                            response.results.forEachIndexed { index, result ->
                                append("${index + 1}. ${result.title.take(160)}\n")
                                append("   URL: ${result.url}\n")
                                if (result.snippet.isNotBlank()) append("   ${result.snippet.take(240)}\n")
                            }
                        }
                        ToolResult(out.trimEnd(), "Found ${response.results.size} result${if (response.results.size == 1) "" else "s"}")
                    }
                }
                "web_fetch" -> {
                    if (text.isEmpty()) return ToolResult("Error: 'text' (URL) is required for web_fetch.", "Nothing to open")
                    val service = webService ?: return ToolResult("Web browser is not available.", "Web page unavailable")
                    println("Athina web_fetch: url='${text.take(300)}'")
                    context.progress("Opening web page…")
                    val page = try {
                        service.fetch(text, WEB_FETCH_MAX_CHARS)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult("Could not open web page: ${t.message ?: t.javaClass.simpleName}", "Page unavailable")
                    }
                    println("Athina web_fetch: final='${page.url}' error='${page.error}' chars=${page.text.length}")
                    if (page.error != null && page.text.isBlank()) {
                        ToolResult("Could not open web page '$text': ${page.error}", "Page unavailable")
                    } else {
                        val title = page.title?.takeIf { it.isNotBlank() } ?: page.url
                        val out = buildString {
                            append("Web page: $title\n")
                            append("URL: ${page.url}\n")
                            page.error?.let { append("Note: $it\n") }
                            append("Summarize the relevant points for the user in at most 2 short spoken sentences.\n\n")
                            append(page.text)
                        }
                        val host = runCatching { java.net.URI(page.url).host }.getOrNull() ?: page.url
                        ToolResult(out, "Read ${title.take(60)}${if (title.length > 60) "…" else ""} · $host")
                    }
                }
                else -> ToolResult(
                    "Error: unknown action '$action' (use get_datetime, get_location, get_weather, remember, recall, forget, web_search or web_fetch).",
                    "Unknown action",
                )
            }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        companion object {
            const val WEB_FETCH_MAX_CHARS = 3000
        }
    }
}

/**
 * Compact current date/time line used in user-turn context and tool results so models can
 * anchor searches (year/date) and prefer fresh information without changing the system prompt.
 */
fun currentDateTimeContext(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): String {
    val iso = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH))
    val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)
    return "Current local date/time: $iso (${now.zone.id}), $weekday"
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
