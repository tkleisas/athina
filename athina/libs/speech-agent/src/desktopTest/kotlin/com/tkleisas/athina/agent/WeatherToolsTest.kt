package com.tkleisas.athina.agent

import com.tkleisas.athina.speech.core.DeviceLocation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeatherToolsTest {
    private val sampleForecast = """
        {
          "timezone": "Europe/Athens",
          "current": {
            "temperature_2m": 12.4,
            "apparent_temperature": 10.1,
            "relative_humidity_2m": 65,
            "precipitation": 0.2,
            "weather_code": 61,
            "wind_speed_10m": 8.3
          },
          "daily": {
            "weather_code": [61, 3],
            "temperature_2m_max": [15.2, 17.0],
            "temperature_2m_min": [8.1, 9.5],
            "precipitation_probability_max": [20, 10]
          }
        }
    """.trimIndent()

    @Test
    fun parsesGeocodingAndForecast() {
        val geo = OpenMeteoWeatherService.parseOpenMeteoGeocode(
            """{"results":[{"name":"Athens","latitude":37.98376,"longitude":23.72784,"admin1":"Attica","country":"Greece"}]}""",
        )
        assertTrue(geo != null)
        assertEquals("Athens, Attica, Greece", geo!!.name)
        assertEquals(37.98376, geo.latitude)

        val report = OpenMeteoWeatherService.parseForecast(sampleForecast, "Athens, Greece")
        assertTrue(report != null)
        assertEquals(12.4, report!!.nowTempC)
        assertEquals(61, report.nowCode)
        assertEquals(20, report.todayPrecipProb)
        assertEquals(17.0, report.tomorrowMaxC)
        assertEquals(3, report.tomorrowCode)
        assertEquals("light rain", OpenMeteoWeatherService.weatherCodeDescription(61))
        assertEquals("clear sky", OpenMeteoWeatherService.weatherCodeDescription(0))
    }

    @Test
    fun formatsConciseWeatherReport() {
        val report = OpenMeteoWeatherService.parseForecast(sampleForecast, "Athens, Greece")!!
        val now = ZonedDateTime.of(2026, 12, 30, 9, 15, 0, 0, ZoneId.of("Europe/Athens"))
        val text = OpenMeteoWeatherService.formatReport(report, now)
        assertTrue(text.contains("Weather for Athens, Greece"), text)
        assertTrue(text.contains("2026-12-30 09:15"), text)
        assertTrue(text.contains("temperature 12°C"), text)
        assertTrue(text.contains("feels like 10°C"), text)
        assertTrue(text.contains("light rain"), text)
        assertTrue(text.contains("humidity 65%"), text)
        assertTrue(text.contains("wind 8 km/h"), text)
        assertTrue(text.contains("Today: range 8°C – 15°C, light rain, rain chance 20%."), text)
        assertTrue(text.contains("Tomorrow: range 10°C – 17°C, overcast, rain chance 10%."), text)

        val greek = OpenMeteoWeatherService.formatReport(report, now, "el")
        assertTrue(greek.contains("Καιρός για Athens, Greece"), greek)
        assertTrue(greek.contains("Τώρα:"), greek)
        assertTrue(greek.contains("Σήμερα: εύρος 8°C – 15°C, ελαφριά βροχή, πιθανότητα βροχής 20%."), greek)
        assertTrue(greek.contains("Αύριο: εύρος 10°C – 17°C, συννεφιασμένος, πιθανότητα βροχής 10%."), greek)
    }

    @Test
    fun utilityToolGetWeatherUsesServiceAndLocation() = runBlocking {
        val file = File.createTempFile("athina-weather-unused", ".json")
        try {
            val received = mutableListOf<Triple<String?, DeviceLocation?, String?>>()
            val report = OpenMeteoWeatherService.parseForecast(sampleForecast, "Athens, Greece")!!
            val fake = object : WeatherService {
                override suspend fun weather(place: String?, location: DeviceLocation?, language: String?): WeatherResult {
                    received += Triple(place, location, language)
                    return WeatherResult(report)
                }
            }
            val loc = DeviceLocation(37.98, 23.72, place = "Athens, Greece")
            val tool = BuiltinTools.create(
                MemoryStore(file),
                weatherService = fake,
                locationProvider = { loc },
            ).single()
            assertEquals("Checking the weather", tool.title(JsonObject(mapOf("action" to JsonPrimitive("get_weather")))))

            val city = tool.execute(
                Json.parseToJsonElement("""{"action":"get_weather","text":"Athens"}""") as JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(city.output.contains("Weather for Athens, Greece"), city.output)
            assertTrue(city.summary.startsWith("Athens, Greece"), city.summary)
            assertEquals(Triple("Athens", null, "en"), received[0])

            val current = tool.execute(
                Json.parseToJsonElement("""{"action":"get_weather"}""") as JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(current.output.contains("Weather for Athens, Greece"), current.output)
            assertEquals(Triple(null, loc, "en"), received[1])

            val greek = tool.execute(
                Json.parseToJsonElement("""{"action":"get_weather","text":"Αθήνα"}""") as JsonObject,
                ToolContext(language = "el") { _, _ -> },
            )
            assertTrue(greek.output.contains("Καιρός για Athens, Greece"), greek.output)
            assertTrue(greek.output.contains("Τώρα:"), greek.output)
            assertTrue(greek.output.contains("Απάντησε σύντομα στα ελληνικά"), greek.output)
            assertEquals(Triple("Αθήνα", null, "el"), received[2])

            val sharedCounts = mutableMapOf<String, Int>()
            val loopTool = BuiltinTools.create(MemoryStore(file), weatherService = fake).single()
            val weatherCtx = ToolContext(language = "el", toolCounts = sharedCounts) { _, _ -> }
            val firstWeather = loopTool.execute(
                Json.parseToJsonElement("""{"action":"get_weather","text":"Αθήνα"}""") as JsonObject,
                weatherCtx,
            )
            assertTrue(!firstWeather.requestFinalAnswer)
            val blockedSearch = loopTool.execute(
                Json.parseToJsonElement("""{"action":"web_search","text":"καιρός Αθήνα"}""") as JsonObject,
                ToolContext(language = "el", toolCounts = sharedCounts) { _, _ -> },
            )
            assertTrue(blockedSearch.requestFinalAnswer, "web_search after get_weather must force final answer")
            assertTrue(blockedSearch.output.contains("get_weather"), blockedSearch.output)
            assertTrue(blockedSearch.output.contains("στα ελληνικά"), blockedSearch.output)
            val secondWeather = loopTool.execute(
                Json.parseToJsonElement("""{"action":"get_weather","text":"Αθήνα"}""") as JsonObject,
                ToolContext(language = "en", toolCounts = sharedCounts) { _, _ -> },
            )
            assertTrue(secondWeather.requestFinalAnswer)

            val missingFake = object : WeatherService {
                override suspend fun weather(place: String?, location: DeviceLocation?, language: String?) =
                    WeatherResult(error = "No device location available; specify a city.")
            }
            val missingTool = BuiltinTools.create(MemoryStore(file), weatherService = missingFake).single()
            val unavailable = missingTool.execute(
                Json.parseToJsonElement("""{"action":"get_weather"}""") as JsonObject,
                ToolContext { _, _ -> },
            )
            assertTrue(unavailable.output.contains("Weather unavailable"), unavailable.output)
        } finally {
            file.delete()
        }
    }
}
