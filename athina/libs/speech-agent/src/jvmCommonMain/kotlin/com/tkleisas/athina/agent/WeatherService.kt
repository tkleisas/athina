package com.tkleisas.athina.agent

import com.tkleisas.athina.speech.core.DeviceLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

data class WeatherReport(
    val place: String,
    val nowTempC: Double?,
    val feelsLikeC: Double?,
    val humidityPercent: Int?,
    val windKmh: Double?,
    val precipitationMm: Double?,
    val nowCode: Int?,
    val todayMinC: Double?,
    val todayMaxC: Double?,
    val todayCode: Int?,
    val todayPrecipProb: Int?,
    val tomorrowMinC: Double?,
    val tomorrowMaxC: Double?,
    val tomorrowCode: Int?,
    val tomorrowPrecipProb: Int?,
    val timezone: String? = null,
)

data class WeatherResult(
    val report: WeatherReport? = null,
    val error: String? = null,
)

/** Weather lookup used by the utility tool; injectable for tests/offline use. */
interface WeatherService {
    suspend fun weather(place: String?, location: DeviceLocation?, language: String? = null): WeatherResult
}

/**
 * Keyless weather and geocoding via Open-Meteo (https://open-meteo.com, CC BY 4.0 data).
 * No API key required; uses HttpURLConnection so it works on desktop and Android.
 */
class OpenMeteoWeatherService(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : WeatherService {
    override suspend fun weather(place: String?, location: DeviceLocation?, language: String?): WeatherResult = withContext(Dispatchers.IO) {
        try {
            val lang = if (language == "el") "el" else "en"
            val query = place?.trim().orEmpty()
            val resolved: ResolvedPlace? = if (query.isNotEmpty()) {
                geocode(query, lang)
            } else if (location != null) {
                ResolvedPlace(
                    name = location.place?.takeIf { it.isNotBlank() } ?: "Current location",
                    latitude = location.latitude,
                    longitude = location.longitude,
                )
            } else {
                null
            }
            if (resolved == null) {
                return@withContext WeatherResult(
                    error = if (query.isNotEmpty()) {
                        "Could not find a place named '$query'."
                    } else {
                        "No device location available; specify a city (e.g. get_weather with text='Athens')."
                    },
                )
            }
            val url = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${fmt(resolved.latitude)}&longitude=${fmt(resolved.longitude)}" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=2&temperature_unit=celsius&wind_speed_unit=kmh&precipitation_unit=mm"
            val body = httpGet(url)
            val report = parseForecast(body, resolved.name)
                ?: return@withContext WeatherResult(error = "Weather service returned an unexpected response.")
            WeatherResult(report)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            WeatherResult(error = t.message ?: t.javaClass.simpleName)
        }
    }

    internal data class ResolvedPlace(val name: String, val latitude: Double, val longitude: Double)

    private fun geocode(query: String, language: String): ResolvedPlace? {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(query, "UTF-8") + "&count=1&language=$language&format=json"
        val body = runCatching { httpGet(url) }.getOrNull() ?: return null
        return parseOpenMeteoGeocode(body)
    }

    private fun httpGet(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AthinaVoiceAssistant/0.1 (https://github.com/tkleisas/athina)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) error("HTTP $status")
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%.4f", value)

    companion object {
        internal fun parseOpenMeteoGeocode(json: String): ResolvedPlace? {
            val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
            val first = root["results"]?.jsonArray?.firstOrNull()?.let { it as? JsonObject } ?: return null
            val name = first["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val lat = first["latitude"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return null
            val lon = first["longitude"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return null
            if (name.isEmpty()) return null
            val admin = first["admin1"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val country = first["country"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val label = buildList {
                add(name)
                if (admin.isNotBlank() && !admin.equals(name, ignoreCase = true)) add(admin)
                if (country.isNotBlank() && !country.equals(name, ignoreCase = true)) add(country)
            }.joinToString(", ")
            return ResolvedPlace(label, lat, lon)
        }

        internal fun parseForecast(json: String, place: String): WeatherReport? {
            val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
            val current = root["current"]?.jsonObject
            val daily = root["daily"]?.jsonObject
            fun num(obj: JsonObject?, key: String): Double? =
                obj?.get(key)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            fun dailyNum(key: String, index: Int): Double? =
                daily?.get(key)?.jsonArray?.getOrNull(index)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            fun dailyCode(key: String, index: Int): Int? = dailyNum(key, index)?.toInt()
            return WeatherReport(
                place = place,
                nowTempC = num(current, "temperature_2m"),
                feelsLikeC = num(current, "apparent_temperature"),
                humidityPercent = num(current, "relative_humidity_2m")?.toInt(),
                windKmh = num(current, "wind_speed_10m"),
                precipitationMm = num(current, "precipitation"),
                nowCode = num(current, "weather_code")?.toInt(),
                todayMinC = dailyNum("temperature_2m_min", 0),
                todayMaxC = dailyNum("temperature_2m_max", 0),
                todayCode = dailyCode("weather_code", 0),
                todayPrecipProb = dailyNum("precipitation_probability_max", 0)?.toInt(),
                tomorrowMinC = dailyNum("temperature_2m_min", 1),
                tomorrowMaxC = dailyNum("temperature_2m_max", 1),
                tomorrowCode = dailyCode("weather_code", 1),
                tomorrowPrecipProb = dailyNum("precipitation_probability_max", 1)?.toInt(),
                timezone = root["timezone"]?.jsonPrimitive?.contentOrNull,
            )
        }

        fun weatherCodeDescription(code: Int?, language: String = "en"): String {
            if (language == "el") {
                return when (code) {
                    null -> "άγνωστες συνθήκες"
                    0 -> "αίθριος"
                    1 -> "σχεδόν αίθριος"
                    2 -> "μερικώς συννεφιασμένος"
                    3 -> "συννεφιασμένος"
                    45, 48 -> "ομίχλη"
                    51 -> "ελαφρύ ψιλόβροχο"
                    53 -> "μέτριο ψιλόβροχο"
                    55 -> "πυκνό ψιλόβροχο"
                    56, 57 -> "ψιλόβροχο με παγετό"
                    61 -> "ελαφριά βροχή"
                    63 -> "μέτρια βροχή"
                    65 -> "δυνατή βροχή"
                    66, 67 -> "βροχή με παγετό"
                    71 -> "ελαφριά χιονόπτωση"
                    73 -> "μέτρια χιονόπτωση"
                    75 -> "δυνατή χιονόπτωση"
                    77 -> "χιόνι σε κόκκους"
                    80 -> "ελαφριές μπόρες"
                    81 -> "μέτριες μπόρες"
                    82 -> "δυνατές μπόρες"
                    85 -> "ελαφριές χιονομπόρες"
                    86 -> "δυνατές χιονομπόρες"
                    95 -> "καταιγίδα"
                    96, 99 -> "καταιγίδα με χαλάζι"
                    else -> "κωδικός καιρού $code"
                }
            }
            return when (code) {
                null -> "unknown conditions"
                0 -> "clear sky"
                1 -> "mainly clear"
                2 -> "partly cloudy"
                3 -> "overcast"
                45, 48 -> "fog"
                51 -> "light drizzle"
                53 -> "moderate drizzle"
                55 -> "dense drizzle"
                56, 57 -> "freezing drizzle"
                61 -> "light rain"
                63 -> "moderate rain"
                65 -> "heavy rain"
                66, 67 -> "freezing rain"
                71 -> "light snow"
                73 -> "moderate snow"
                75 -> "heavy snow"
                77 -> "snow grains"
                80 -> "light rain showers"
                81 -> "moderate rain showers"
                82 -> "heavy rain showers"
                85 -> "light snow showers"
                86 -> "heavy snow showers"
                95 -> "thunderstorm"
                96, 99 -> "thunderstorm with hail"
                else -> "weather code $code"
            }
        }

        fun formatReport(
            report: WeatherReport,
            now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
            language: String = "en",
        ): String {
            val greek = language == "el"
            fun temp(value: Double?): String = value?.let { "${it.roundToInt()}°C" } ?: "?"
            fun range(min: Double?, max: Double?): String =
                if (greek) "εύρος ${temp(min)} – ${temp(max)}" else "range ${temp(min)} – ${temp(max)}"
            fun desc(code: Int?) = weatherCodeDescription(code, language)
            return buildString {
                appendLine(
                    if (greek) "Καιρός για ${report.place} (${currentDateTimeContext(now, "el")}; °C, km/h, mm)."
                    else "Weather for ${report.place} (${currentDateTimeContext(now, "en")}; °C, km/h, mm).",
                )
                val nowParts = buildList {
                    val t = report.nowTempC?.let { if (greek) "θερμοκρασία ${temp(it)}" else "temperature ${temp(it)}" }
                    val feels = report.feelsLikeC?.let { if (greek) "αίσθηση ${temp(it)}" else "feels like ${temp(it)}" }
                    if (greek) add(desc(report.nowCode)) else add(desc(report.nowCode))
                    if (t != null) add(t)
                    if (feels != null) add(feels)
                    report.humidityPercent?.let { add(if (greek) "υγρασία $it%" else "humidity $it%") }
                    report.windKmh?.let { add(if (greek) "άνεμος ${it.roundToInt()} km/h" else "wind ${it.roundToInt()} km/h") }
                    report.precipitationMm?.let {
                        add(if (greek) "βροχόπτωση ${"%.1f".format(Locale.US, it)} mm" else "precipitation ${"%.1f".format(Locale.US, it)} mm")
                    }
                }
                appendLine((if (greek) "Τώρα: " else "Now: ") + nowParts.joinToString(", ") + ".")
                val today = buildList {
                    if (report.todayMinC != null || report.todayMaxC != null) add(range(report.todayMinC, report.todayMaxC))
                    add(desc(report.todayCode))
                    report.todayPrecipProb?.let { add(if (greek) "πιθανότητα βροχής $it%" else "rain chance $it%") }
                }
                appendLine((if (greek) "Σήμερα: " else "Today: ") + today.joinToString(", ") + ".")
                if (report.tomorrowMinC != null || report.tomorrowMaxC != null || report.tomorrowCode != null) {
                    val tomorrow = buildList {
                        if (report.tomorrowMinC != null || report.tomorrowMaxC != null) add(range(report.tomorrowMinC, report.tomorrowMaxC))
                        add(desc(report.tomorrowCode))
                        report.tomorrowPrecipProb?.let { add(if (greek) "πιθανότητα βροχής $it%" else "rain chance $it%") }
                    }
                    append((if (greek) "Αύριο: " else "Tomorrow: ") + tomorrow.joinToString(", ") + ".")
                }
            }.trim()
        }
    }
}
