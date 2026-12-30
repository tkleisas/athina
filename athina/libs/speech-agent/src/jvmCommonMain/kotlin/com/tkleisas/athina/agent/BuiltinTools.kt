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
            val lang = if (context.language == "el") "el" else "en"
            val greek = lang == "el"
            fun tr(en: String, el: String): String = if (greek) el else en
            val actionCount = (context.toolCounts[action] ?: 0) + 1
            context.toolCounts[action] = actionCount
            if (action == "web_search" && (context.toolCounts["get_weather"] ?: 0) > 0) {
                return ToolResult(
                    tr(
                        "Current weather was already retrieved with get_weather. Do not use web_search for weather; answer now using the get_weather result above.",
                        "Ο καιρός ανακτήθηκε ήδη με το get_weather. Μη χρησιμοποιήσεις web_search για τον καιρό· απάντησε τώρα στα ελληνικά χρησιμοποιώντας το αποτέλεσμα του get_weather.",
                    ),
                    tr("Weather already checked", "Ο καιρός ελέγχθηκε ήδη"),
                    requestFinalAnswer = true,
                    finalTitle = tr(
                        "Skipping web search (weather already checked)",
                        "Παράλειψη αναζήτησης ιστού (ο καιρός ελέγχθηκε)",
                    ),
                )
            }
            if (action == "get_weather" && actionCount > 1) {
                return ToolResult(
                    tr(
                        "Weather was already checked for this request. Answer now using the get_weather result above.",
                        "Ο καιρός ελέγχθηκε ήδη για αυτό το αίτημα. Απάντησε τώρα στα ελληνικά χρησιμοποιώντας το αποτέλεσμα του get_weather.",
                    ),
                    tr("Weather already checked", "Ο καιρός ελέγχθηκε ήδη"),
                    requestFinalAnswer = true,
                    finalTitle = tr(
                        "Skipping duplicate weather check",
                        "Παράλειψη δεύτερου ελέγχου καιρού",
                    ),
                )
            }
            if (action == "web_search" && actionCount > 2) {
                return ToolResult(
                    tr(
                        "Web search limit reached for this request (2 searches). Answer now using the information already gathered.",
                        "Έφτασες το όριο αναζητήσεων για αυτό το αίτημα (2 αναζητήσεις). Απάντησε τώρα στα ελληνικά με όσα βρήκες.",
                    ),
                    tr("Search limit reached", "Όριο αναζήτησης"),
                    requestFinalAnswer = true,
                    finalTitle = tr("Search limit reached — answering", "Όριο αναζήτησης — τελική απάντηση"),
                )
            }
            if (action == "web_fetch" && actionCount > 2) {
                return ToolResult(
                    tr(
                        "Page-reading limit reached for this request (2 pages). Answer now using the information already gathered.",
                        "Έφτασες το όριο ανάγνωσης σελίδων για αυτό το αίτημα (2 σελίδες). Απάντησε τώρα στα ελληνικά με όσα βρήκες.",
                    ),
                    tr("Page limit reached", "Όριο σελίδων"),
                    requestFinalAnswer = true,
                    finalTitle = tr("Page limit reached — answering", "Όριο σελίδων — τελική απάντηση"),
                )
            }
            return when (action) {
                "get_datetime" -> {
                    val now = java.time.ZonedDateTime.now()
                    val locale = if (greek) Locale.forLanguageTag("el") else Locale.ENGLISH
                    val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale)
                    val hm = now.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
                    ToolResult(
                        formatDateTime(now, lang),
                        tr("Local time $hm · $weekday", "Τοπική ώρα $hm · $weekday"),
                    )
                }
                "get_location" -> {
                    val loc = locationProvider?.invoke()
                    if (loc == null) {
                        ToolResult(
                            tr(
                                "Device location unavailable (location permission not granted, no location fix, or not supported on this platform).",
                                "Η τοποθεσία της συσκευής δεν είναι διαθέσιμη (δεν δόθηκε άδεια τοποθεσίας, δεν υπάρχει στίγμα ή δεν υποστηρίζεται σε αυτή τη συσκευή).",
                            ),
                            tr("Location unavailable", "Τοποθεσία μη διαθέσιμη"),
                        )
                    } else {
                        ToolResult(
                            formatLocation(loc, lang),
                            loc.place?.let { if (greek) "Κοντά σε $it" else "Near $it" }
                                ?: "±${loc.accuracyMeters?.toInt() ?: "?"} m",
                        )
                    }
                }
                "get_weather" -> {
                    val service = weatherService ?: return ToolResult(
                        tr("Weather service is not available.", "Η υπηρεσία καιρού δεν είναι διαθέσιμη."),
                        tr("Weather unavailable", "Καιρός μη διαθέσιμος"),
                    )
                    context.progress(tr("Checking the weather…", "Έλεγχος καιρού…"))
                    val location = if (text.isBlank()) locationProvider?.invoke() else null
                    val result = try {
                        service.weather(text.ifBlank { null }, location, lang)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult(
                            tr("Weather lookup failed: ${t.message ?: t.javaClass.simpleName}", "Αποτυχία αναζήτησης καιρού: ${t.message ?: t.javaClass.simpleName}"),
                            tr("Weather unavailable", "Καιρός μη διαθέσιμος"),
                        )
                    }
                    val report = result.report
                    if (report == null) {
                        ToolResult(
                            tr(
                                "Weather unavailable: ${result.error ?: "no data returned"}.",
                                "Ο καιρός δεν είναι διαθέσιμος: ${result.error ?: "δεν επιστράφηκαν δεδομένα"}.",
                            ),
                            tr("Weather unavailable", "Καιρός μη διαθέσιμος"),
                        )
                    } else {
                        val summary = buildString {
                            append(report.place)
                            report.nowTempC?.let { append(" · ${it.roundToInt()}°C") }
                            report.nowCode?.let { append(" · ${OpenMeteoWeatherService.weatherCodeDescription(it, lang)}") }
                        }
                        val instruction = if (greek) {
                            "Απάντησε σύντομα στα ελληνικά χρησιμοποιώντας αυτούς τους αριθμούς· μην επινοήσεις πρόγνωση και μη χρησιμοποιήσεις web_search για τον καιρό."
                        } else {
                            "Answer briefly in English using these numbers; do not invent a forecast or call web_search for weather."
                        }
                        ToolResult(
                            OpenMeteoWeatherService.formatReport(report, language = lang) + "\n" + instruction,
                            summary,
                        )
                    }
                }
                "remember" -> {
                    if (text.isEmpty()) return ToolResult(
                        tr("Error: 'text' is required to remember a fact.", "Σφάλμα: απαιτείται 'text' για απομνημόνευση."),
                        tr("Nothing to save", "Τίποτα για αποθήκευση"),
                    )
                    val item = memory.remember(text)
                    ToolResult(
                        tr("Remembered (id ${item.id}): $text", "Απομνημονεύτηκε (id ${item.id}): $text"),
                        tr("Saved to memory", "Αποθηκεύτηκε στη μνήμη"),
                    )
                }
                "recall" -> {
                    val found = memory.recall(text)
                    if (found.isEmpty()) {
                        ToolResult(
                            if (text.isEmpty()) {
                                tr("Long-term memory is empty.", "Η μακροπρόθεσμη μνήμη είναι κενή.")
                            } else {
                                tr("No memories matched '$text'.", "Δεν βρέθηκαν αναμνήσεις για '$text'.")
                            },
                            tr("No matching memories", "Δεν βρέθηκαν αναμνήσεις"),
                        )
                    } else {
                        val joined = found.joinToString("\n") { "- ${it.text}" }
                        ToolResult(
                            tr("Memories:\n$joined", "Αναμνήσεις:\n$joined"),
                            if (greek) "Ανακτήθηκεκαν ${found.size} αναμνήσεις" else "Recalled ${found.size} memor${if (found.size == 1) "y" else "ies"}",
                        )
                    }
                }
                "forget" -> {
                    val removed = memory.forget(text)
                    val msg = if (greek) {
                        if (removed == 0) "Δεν βρέθηκαν αναμνήσεις για '$text'." else "Διαγράφηκαν $removed αναμνήσεις."
                    } else {
                        if (removed == 0) "No memories matched '$text'." else "Forgot $removed memor${if (removed == 1) "y" else "ies"}."
                    }
                    ToolResult(msg, msg)
                }
                "web_search" -> {
                    if (text.isEmpty()) return ToolResult(
                        tr("Error: 'text' (search query) is required for web_search.", "Σφάλμα: απαιτείται 'text' (ερώτημα αναζήτησης) για web_search."),
                        tr("Nothing to search", "Κανένα ερώτημα"),
                    )
                    val service = webService ?: return ToolResult(
                        tr("Web search is not available.", "Η αναζήτηση ιστού δεν είναι διαθέσιμη."),
                        tr("Web search unavailable", "Αναζήτηση μη διαθέσιμη"),
                    )
                    context.progress(tr("Searching the web…", "Αναζήτηση στον ιστό…"))
                    val response = try {
                        service.search(text, 4)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult(
                            tr("Web search failed: ${t.message ?: t.javaClass.simpleName}", "Αποτυχία αναζήτησης ιστού: ${t.message ?: t.javaClass.simpleName}"),
                            tr("Web search failed", "Αποτυχία αναζήτησης"),
                        )
                    }
                    if (response.results.isEmpty()) {
                        ToolResult(
                            if (greek) {
                                "Δεν βρέθηκαν αποτελέσματα αναζήτησης για '$text'${response.error?.let { " ($it)" } ?: ""}."
                            } else {
                                "No web search results for '$text'${response.error?.let { " ($it)" } ?: ""}."
                            },
                            tr("No results", "Δεν βρέθηκαν αποτελέσματα"),
                        )
                    } else {
                        val out = buildString {
                            if (greek) {
                                append("Αποτελέσματα αναζήτησης για \"$text\" (${currentDateTimeContext(language = "el")}).\n")
                                append("Χρησιμοποίησε web_fetch σε URL αποτελέσματος αν χρειάζεσαι περισσότερες λεπτομέρειες. Σύνοψε τα βασικά σημεία στα ελληνικά σε 1-2 σύντομες προτάσεις· μην διαβάζεις URL δυνατά.\n")
                            } else {
                                append("Web search results for \"$text\" (${currentDateTimeContext(language = "en")}).\n")
                                append("Use web_fetch on a result URL if you need more detail. Summarize the key points for the user in at most 2 short spoken sentences; never read URLs aloud.\n")
                            }
                            response.results.forEachIndexed { index, result ->
                                append("${index + 1}. ${result.title.take(160)}\n")
                                append("   URL: ${result.url}\n")
                                if (result.snippet.isNotBlank()) append("   ${result.snippet.take(240)}\n")
                            }
                        }
                        ToolResult(
                            out.trimEnd(),
                            if (greek) "Βρέθηκαν ${response.results.size} αποτελέσματα"
                            else "Found ${response.results.size} result${if (response.results.size == 1) "" else "s"}",
                        )
                    }
                }
                "web_fetch" -> {
                    if (text.isEmpty()) return ToolResult(
                        tr("Error: 'text' (URL) is required for web_fetch.", "Σφάλμα: απαιτείται 'text' (URL) για web_fetch."),
                        tr("Nothing to open", "Καμία διεύθυνση"),
                    )
                    val service = webService ?: return ToolResult(
                        tr("Web browser is not available.", "Το πρόγραμμα περιήγησης δεν είναι διαθέσιμο."),
                        tr("Web page unavailable", "Σελίδα μη διαθέσιμη"),
                    )
                    println("Athina web_fetch: url='${text.take(300)}'")
                    context.progress(tr("Opening web page…", "Άνοιγμα ιστοσελίδας…"))
                    val page = try {
                        service.fetch(text, WEB_FETCH_MAX_CHARS)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        return ToolResult(
                            tr("Could not open web page: ${t.message ?: t.javaClass.simpleName}", "Δεν ήταν δυνατό το άνοιγμα της σελίδας: ${t.message ?: t.javaClass.simpleName}"),
                            tr("Page unavailable", "Σελίδα μη διαθέσιμη"),
                        )
                    }
                    println("Athina web_fetch: final='${page.url}' error='${page.error}' chars=${page.text.length}")
                    if (page.error != null && page.text.isBlank()) {
                        ToolResult(
                            if (greek) "Δεν ήταν δυνατό το άνοιγμα της σελίδας '$text': ${page.error}"
                            else "Could not open web page '$text': ${page.error}",
                            tr("Page unavailable", "Σελίδα μη διαθέσιμη"),
                        )
                    } else {
                        val title = page.title?.takeIf { it.isNotBlank() } ?: page.url
                        val out = buildString {
                            if (greek) {
                                append("Ιστοσελίδα: $title\n")
                                append("URL: ${page.url}\n")
                                page.error?.let { append("Σημείωση: $it\n") }
                                append("Σύνοψε τα σχετικά σημεία στα ελληνικά σε 1-2 σύντομες προτάσεις.\n\n")
                            } else {
                                append("Web page: $title\n")
                                append("URL: ${page.url}\n")
                                page.error?.let { append("Note: $it\n") }
                                append("Summarize the relevant points for the user in at most 2 short spoken sentences.\n\n")
                            }
                            append(page.text)
                        }
                        val host = runCatching { java.net.URI(page.url).host }.getOrNull() ?: page.url
                        ToolResult(
                            out,
                            if (greek) "Ανάγνωση ${title.take(60)}${if (title.length > 60) "…" else ""} · $host"
                            else "Read ${title.take(60)}${if (title.length > 60) "…" else ""} · $host",
                        )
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
fun currentDateTimeContext(
    now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    language: String = "en",
): String {
    val greek = language == "el"
    val iso = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH))
    val locale = if (greek) Locale.forLanguageTag("el") else Locale.ENGLISH
    val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale)
    return if (greek) "Τρέχουσα τοπική ημερομηνία/ώρα: $iso (${now.zone.id}), $weekday"
    else "Current local date/time: $iso (${now.zone.id}), $weekday"
}

/**
 * Formats date/time for the model with an explicit ISO date and English/Greek weekday so small
 * multilingual models do not misread localized weekday names.
 */
internal fun formatDateTime(now: java.time.ZonedDateTime, language: String = "en"): String {
    val greek = language == "el"
    val iso = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH))
    val locale = if (greek) Locale.forLanguageTag("el") else Locale.ENGLISH
    val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale)
    val weekdayNumber = now.dayOfWeek.value // Monday=1 .. Sunday=7
    return if (greek) {
        "Τρέχουσα τοπική ημερομηνία/ώρα: $iso (${now.zone.id})\n" +
            "Ημέρα: $weekday (ISO ημέρα $weekdayNumber, Δευτέρα=1; ημερομηνία ${now.toLocalDate()})."
    } else {
        "Current local date/time: $iso (${now.zone.id})\n" +
            "Weekday: $weekday (ISO weekday $weekdayNumber, Monday=1; date ${now.toLocalDate()})."
    }
}

internal fun formatLocation(location: DeviceLocation, language: String = "en"): String = buildString {
    val greek = language == "el"
    append(if (greek) "Τοποθεσία συσκευής: " else "Device location: ")
    append(String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude))
    val details = buildList {
        location.accuracyMeters?.let { add("±${it.toInt()} m") }
        location.provider?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (details.isNotEmpty()) append(" (${details.joinToString(", ")})")
    location.place?.takeIf { it.isNotBlank() }?.let { place ->
        append(if (greek) "\nΠεριοχή (κατά προσέγγιση): " else "\nApproximate place: ")
        append(place)
    }
}
