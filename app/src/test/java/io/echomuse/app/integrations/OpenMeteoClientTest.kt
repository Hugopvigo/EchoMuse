package io.echomuse.app.integrations

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OpenMeteoClientTest {

    @Test
    fun iconForWmoCode_mapsAllSupportedCategories() {
        assertEquals(WeatherIconKind.SUN, OpenMeteoClient.iconForWmoCode(0))
        assertEquals(WeatherIconKind.PARTLY_CLOUDY, OpenMeteoClient.iconForWmoCode(1))
        assertEquals(WeatherIconKind.PARTLY_CLOUDY, OpenMeteoClient.iconForWmoCode(2))
        assertEquals(WeatherIconKind.CLOUDY, OpenMeteoClient.iconForWmoCode(3))
        assertEquals(WeatherIconKind.FOG, OpenMeteoClient.iconForWmoCode(45))
        assertEquals(WeatherIconKind.FOG, OpenMeteoClient.iconForWmoCode(48))
        for (code in listOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82)) {
            assertEquals("code=$code", WeatherIconKind.RAIN, OpenMeteoClient.iconForWmoCode(code))
        }
        for (code in listOf(71, 73, 75, 77, 85, 86)) {
            assertEquals("code=$code", WeatherIconKind.SNOW, OpenMeteoClient.iconForWmoCode(code))
        }
        for (code in listOf(95, 96, 99)) {
            assertEquals("code=$code", WeatherIconKind.STORM, OpenMeteoClient.iconForWmoCode(code))
        }
        assertEquals(WeatherIconKind.PARTLY_CLOUDY, OpenMeteoClient.iconForWmoCode(999))
    }

    @Test
    fun conditionEsForWmoCode_returnsConciseSpanishLabels() {
        assertEquals("Despejado", OpenMeteoClient.conditionEsForWmoCode(0))
        assertEquals("Poco nuboso", OpenMeteoClient.conditionEsForWmoCode(1))
        assertEquals("Poco nuboso", OpenMeteoClient.conditionEsForWmoCode(2))
        assertEquals("Nublado", OpenMeteoClient.conditionEsForWmoCode(3))
        assertEquals("Niebla", OpenMeteoClient.conditionEsForWmoCode(45))
        assertEquals("Llovizna", OpenMeteoClient.conditionEsForWmoCode(53))
        assertEquals("Lluvia", OpenMeteoClient.conditionEsForWmoCode(61))
        assertEquals("Nieve", OpenMeteoClient.conditionEsForWmoCode(73))
        assertEquals("Chubascos", OpenMeteoClient.conditionEsForWmoCode(80))
        assertEquals("Tormenta", OpenMeteoClient.conditionEsForWmoCode(95))
        assertEquals("Variable", OpenMeteoClient.conditionEsForWmoCode(-1))
    }

    @Test
    fun parseResponse_parsesFullSevenDayOpenMeteoFixture() {
        val json = """
            {
              "latitude": 42.25,
              "longitude": -8.75,
              "current": {
                "time": "2026-12-27T16:15",
                "temperature_2m": 13.6,
                "weather_code": 2
              },
              "daily": {
                "time": [
                  "2026-12-27",
                  "2026-12-28",
                  "2026-12-29",
                  "2026-12-30",
                  "2026-12-31",
                  "2027-01-01",
                  "2027-01-02"
                ],
                "weather_code": [2, 61, 3, 0, 45, 71, 95],
                "temperature_2m_max": [14.4, 12.6, 11.2, 13.8, 10.1, 6.9, 9.5],
                "temperature_2m_min": [8.2, 7.8, 6.4, 5.1, 4.9, 1.2, 3.6],
                "precipitation_probability_max": [20, 85, 35, 5, 10, 60, 90]
              }
            }
        """.trimIndent()

        val now = 1_798_388_281_000L
        val snapshot = OpenMeteoClient.parseResponse(json, nowMs = now, locale = Locale("es", "ES"))

        assertEquals(14, snapshot.currentTemp)
        assertEquals("Poco nuboso", snapshot.currentCondition)
        assertEquals(WeatherIconKind.PARTLY_CLOUDY, snapshot.currentIcon)
        assertEquals(14, snapshot.todayMax)
        assertEquals(8, snapshot.todayMin)
        assertEquals(now, snapshot.updatedAtMs)
        assertEquals(7, snapshot.days.size)

        assertEquals(DailyForecast("Hoy", WeatherIconKind.PARTLY_CLOUDY, 14, 8, 20), snapshot.days[0])
        assertEquals(DailyForecast("28(L)", WeatherIconKind.RAIN, 13, 8, 85), snapshot.days[1])
        assertEquals(DailyForecast("29(M)", WeatherIconKind.CLOUDY, 11, 6, 35), snapshot.days[2])
        assertEquals(DailyForecast("30(X)", WeatherIconKind.SUN, 14, 5, 5), snapshot.days[3])
        assertEquals(DailyForecast("31(J)", WeatherIconKind.FOG, 10, 5, 10), snapshot.days[4])
        assertEquals(DailyForecast("1(V)", WeatherIconKind.SNOW, 7, 1, 60), snapshot.days[5])
        assertEquals(DailyForecast("2(S)", WeatherIconKind.STORM, 10, 4, 90), snapshot.days[6])
    }

    @Test
    fun parseResponse_handlesSundayLabelAndNullFields() {
        val json = """
            {
              "current": {
                "temperature_2m": null,
                "weather_code": 0
              },
              "daily": {
                "time": ["2027-01-02", "2027-01-03", "2027-01-04"],
                "weather_code": [0, null, 80],
                "temperature_2m_max": [12.0, 11.0, null],
                "temperature_2m_min": [4.0, 3.0, 2.0],
                "precipitation_probability_max": [0, null, 120]
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoClient.parseResponse(json, nowMs = 1234L, locale = Locale("es", "ES"))

        assertNull(snapshot.currentTemp)
        assertEquals("Despejado", snapshot.currentCondition)
        assertEquals(WeatherIconKind.SUN, snapshot.currentIcon)
        assertEquals(12, snapshot.todayMax)
        assertEquals(4, snapshot.todayMin)
        assertEquals(2, snapshot.days.size)
        assertEquals(DailyForecast("Hoy", WeatherIconKind.SUN, 12, 4, 0), snapshot.days[0])
        assertEquals(DailyForecast("3(D)", WeatherIconKind.PARTLY_CLOUDY, 11, 3, 0), snapshot.days[1])
    }

    @Test
    fun parseResponse_clampsPrecipProbabilityAndLimitsToSevenDays() {
        val json = """
            {
              "daily": {
                "time": [
                  "2026-12-27", "2026-12-28", "2026-12-29", "2026-12-30",
                  "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03"
                ],
                "weather_code": [0, 0, 0, 0, 0, 0, 0, 0],
                "temperature_2m_max": [10, 10, 10, 10, 10, 10, 10, 10],
                "temperature_2m_min": [5, 5, 5, 5, 5, 5, 5, 5],
                "precipitation_probability_max": [-5, 110, 50, 0, 100, 12, 34, 99]
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoClient.parseResponse(json, nowMs = 42L, locale = Locale("es", "ES"))
        assertEquals(7, snapshot.days.size)
        assertEquals(0, snapshot.days[0].precipProb)
        assertEquals(100, snapshot.days[1].precipProb)
        assertEquals("2(S)", snapshot.days.last().dayLabel)
    }

    @Test
    fun parseResponse_supportsEnglishLocale() {
        val json = """
            {
              "current": { "temperature_2m": 19.2, "weather_code": 0 },
              "daily": {
                "time": ["2026-12-27", "2026-12-28", "2026-12-29"],
                "weather_code": [0, 61, 95],
                "temperature_2m_max": [20.0, 15.0, 12.0],
                "temperature_2m_min": [11.0, 8.0, 6.0],
                "precipitation_probability_max": [0, 80, 90]
              }
            }
        """.trimIndent()
        val snapshot = OpenMeteoClient.parseResponse(json, nowMs = 100L, locale = Locale.US)
        assertEquals("Clear", snapshot.currentCondition)
        assertEquals(DailyForecast("Today", WeatherIconKind.SUN, 20, 11, 0), snapshot.days[0])
        assertEquals(DailyForecast("28(Mo)", WeatherIconKind.RAIN, 15, 8, 80), snapshot.days[1])
        assertEquals(DailyForecast("29(Tu)", WeatherIconKind.STORM, 12, 6, 90), snapshot.days[2])
    }

    @Test(expected = JSONException::class)
    fun parseResponse_throwsOnMalformedJson() {
        OpenMeteoClient.parseResponse("{not valid json")
    }

    @Test
    fun buildForecastUrl_containsExpectedParameters() {
        val url = OpenMeteoClient.buildForecastUrl(42.2406, -8.7207)
        assertTrue(url.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue(url.contains("latitude=42.2406"))
        assertTrue(url.contains("longitude=-8.7207"))
        assertTrue(url.contains("current=temperature_2m,weather_code"))
        assertTrue(url.contains("hourly=temperature_2m,precipitation_probability,weather_code"))
        assertTrue(url.contains("forecast_hours=12"))
        assertTrue(url.contains("daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"))
        assertTrue(url.contains("timezone=auto"))
        assertTrue(url.contains("forecast_days=7"))
    }

    @Test
    fun parseResponse_parsesUpToTwelveHourlyEntries() {
        val json = """
            {
              "current": { "temperature_2m": 15.0, "weather_code": 1 },
              "hourly": {
                "time": [
                  "2026-12-27T10:00", "2026-12-27T11:00", "2026-12-27T12:00",
                  "2026-12-27T13:00", "2026-12-27T14:00", "2026-12-27T15:00",
                  "2026-12-27T16:00", "2026-12-27T17:00", "2026-12-27T18:00",
                  "2026-12-27T19:00", "2026-12-27T20:00", "2026-12-27T21:00",
                  "2026-12-27T22:00"
                ],
                "temperature_2m": [11.2, 12.6, 14.0, 15.1, 15.8, 15.4, 14.7, 13.9, 12.5, 11.8, 11.0, 10.4, 9.9],
                "precipitation_probability": [0, 10, 25, 40, 85, 110, -5, 20, 15, 5, 0, 0, 0],
                "weather_code": [0, 1, 2, 3, 61, 80, 95, 45, 71, 0, 0, 0, 0]
              }
            }
        """.trimIndent()

        val snapshot = OpenMeteoClient.parseResponse(json, nowMs = 500L, locale = Locale("es", "ES"))
        assertEquals(12, snapshot.hourly.size)
        assertEquals(HourlyForecast("10:00", 11, 0, WeatherIconKind.SUN), snapshot.hourly[0])
        assertEquals(HourlyForecast("11:00", 13, 10, WeatherIconKind.PARTLY_CLOUDY), snapshot.hourly[1])
        assertEquals(HourlyForecast("14:00", 16, 85, WeatherIconKind.RAIN), snapshot.hourly[4])
        assertEquals(HourlyForecast("15:00", 15, 100, WeatherIconKind.RAIN), snapshot.hourly[5])
        assertEquals(HourlyForecast("16:00", 15, 0, WeatherIconKind.STORM), snapshot.hourly[6])
        assertEquals(HourlyForecast("21:00", 10, 0, WeatherIconKind.SUN), snapshot.hourly[11])
    }

    @Test
    fun parseCitySearchResponse_parsesGeocodingResultsAndBuildsUrl() {
        val url = OpenMeteoClient.buildGeocodingUrl("San Sebastián", "es")
        assertTrue(url.startsWith("https://geocoding-api.open-meteo.com/v1/search?name="))
        assertTrue(url.contains("count=6"))
        assertTrue(url.contains("language=es"))

        val json = """
            {
              "results": [
                {
                  "name": "Vigo",
                  "admin1": "Galicia",
                  "country": "España",
                  "latitude": 42.23282,
                  "longitude": -8.72264
                },
                {
                  "name": "InvalidNoCoords",
                  "admin1": "Nowhere"
                },
                {
                  "name": "Madrid",
                  "admin1": "Madrid",
                  "country": "España",
                  "latitude": 40.4165,
                  "longitude": -3.70256
                }
              ]
            }
        """.trimIndent()

        val cities = OpenMeteoClient.parseCitySearchResponse(json)
        assertEquals(2, cities.size)
        assertEquals(CityResult("Vigo", "Galicia", "España", 42.23282, -8.72264), cities[0])
        assertEquals(CityResult("Madrid", "Madrid", "España", 40.4165, -3.70256), cities[1])
        assertTrue(OpenMeteoClient.parseCitySearchResponse("{}").isEmpty())
    }
}
