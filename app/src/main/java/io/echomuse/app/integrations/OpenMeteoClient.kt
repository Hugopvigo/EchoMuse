package io.echomuse.app.integrations

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

enum class WeatherIconKind {
    SUN,
    PARTLY_CLOUDY,
    CLOUDY,
    FOG,
    RAIN,
    SNOW,
    STORM,
}

data class DailyForecast(
    val dayLabel: String,
    val icon: WeatherIconKind,
    val maxTemp: Int,
    val minTemp: Int,
    val precipProb: Int,
)

data class HourlyForecast(
    val hourLabel: String,
    val temp: Int,
    val precipProb: Int,
    val icon: WeatherIconKind,
)

data class CityResult(
    val name: String,
    val admin1: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
)

data class ForecastSnapshot(
    val currentTemp: Int? = null,
    val currentCondition: String = "",
    val currentIcon: WeatherIconKind = WeatherIconKind.PARTLY_CLOUDY,
    val todayMax: Int? = null,
    val todayMin: Int? = null,
    val days: List<DailyForecast> = emptyList(),
    val hourly: List<HourlyForecast> = emptyList(),
    val updatedAtMs: Long = 0L,
)

class OpenMeteoClient(
    private val scope: CoroutineScope,
) {
    companion object {
        const val DEFAULT_LAT = 42.2406
        const val DEFAULT_LON = -8.7207

        private const val POLL_INTERVAL_MS = 30L * 60_000L
        private const val RETRY_INTERVAL_MS = 2L * 60_000L
        private const val TIMEOUT_MS = 8_000
        private const val MAX_RESPONSE_BYTES = 64 * 1024
        private const val MAX_FORECAST_DAYS = 7
        private const val MAX_FORECAST_HOURS = 12
        private const val MAX_CITY_RESULTS = 6

        fun buildForecastUrl(lat: Double, lon: Double): String {
            require(lat.isFinite() && lat in -90.0..90.0) { "Invalid latitude: $lat" }
            require(lon.isFinite() && lon in -180.0..180.0) { "Invalid longitude: $lon" }
            return "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code" +
                "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_hours=12" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=7"
        }

        fun buildGeocodingUrl(query: String, language: String = "es"): String {
            val encodedQuery = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
            val cleanLang = language.trim().ifBlank { "es" }
            val encodedLang = URLEncoder.encode(cleanLang, StandardCharsets.UTF_8.name())
            return "https://geocoding-api.open-meteo.com/v1/search" +
                "?name=$encodedQuery&count=$MAX_CITY_RESULTS&language=$encodedLang"
        }

        fun parseCitySearchResponse(jsonBody: String): List<CityResult> {
            val root = JSONObject(jsonBody)
            val results = root.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<CityResult>()
            val count = minOf(results.length(), MAX_CITY_RESULTS)
            for (i in 0 until count) {
                val item = results.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                val lat = item.optFiniteDouble("latitude")
                val lon = item.optFiniteDouble("longitude")
                if (name.isEmpty() || lat == null || lon == null) continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                out.add(
                    CityResult(
                        name = name,
                        admin1 = item.optString("admin1").trim(),
                        country = item.optString("country").trim(),
                        latitude = lat,
                        longitude = lon,
                    ),
                )
            }
            return out
        }

        fun searchCities(query: String, language: String = "es"): List<CityResult> {
            val trimmed = query.trim()
            if (trimmed.length < 2) return emptyList()
            return try {
                val url = URL(buildGeocodingUrl(trimmed, language))
                val conn = url.openConnection() as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "GET"
                    conn.connectTimeout = TIMEOUT_MS
                    conn.readTimeout = TIMEOUT_MS
                    conn.useCaches = false
                    conn.setRequestProperty("Accept", "application/json")
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        return emptyList()
                    }
                    val stream = conn.inputStream ?: return emptyList()
                    val body = readStreamCapped(stream, MAX_RESPONSE_BYTES)
                    parseCitySearchResponse(body)
                } finally {
                    conn.disconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun iconForWmoCode(code: Int): WeatherIconKind = when (code) {
            0 -> WeatherIconKind.SUN
            1, 2 -> WeatherIconKind.PARTLY_CLOUDY
            3 -> WeatherIconKind.CLOUDY
            45, 48 -> WeatherIconKind.FOG
            51, 53, 55, 56, 57,
            61, 63, 65, 66, 67,
            80, 81, 82,
            -> WeatherIconKind.RAIN
            71, 73, 75, 77,
            85, 86,
            -> WeatherIconKind.SNOW
            95, 96, 99 -> WeatherIconKind.STORM
            else -> WeatherIconKind.PARTLY_CLOUDY
        }

        fun conditionEsForWmoCode(code: Int): String =
            conditionForWmoCode(code, Locale("es", "ES"))

        fun conditionForWmoCode(code: Int, locale: Locale = Locale.getDefault()): String {
            val isEs = locale.language.equals("es", ignoreCase = true)
            return if (isEs) {
                when (code) {
                    0 -> "Despejado"
                    1, 2 -> "Poco nuboso"
                    3 -> "Nublado"
                    45, 48 -> "Niebla"
                    51, 53, 55, 56, 57 -> "Llovizna"
                    61, 63, 65, 66, 67 -> "Lluvia"
                    71, 73, 75, 77, 85, 86 -> "Nieve"
                    80, 81, 82 -> "Chubascos"
                    95, 96, 99 -> "Tormenta"
                    else -> "Variable"
                }
            } else {
                when (code) {
                    0 -> "Clear"
                    1, 2 -> "Partly cloudy"
                    3 -> "Cloudy"
                    45, 48 -> "Fog"
                    51, 53, 55, 56, 57 -> "Drizzle"
                    61, 63, 65, 66, 67 -> "Rain"
                    71, 73, 75, 77, 85, 86 -> "Snow"
                    80, 81, 82 -> "Showers"
                    95, 96, 99 -> "Thunderstorm"
                    else -> "Variable"
                }
            }
        }

        fun parseResponse(
            jsonBody: String,
            nowMs: Long = System.currentTimeMillis(),
            locale: Locale = Locale.getDefault(),
        ): ForecastSnapshot {
            val root = JSONObject(jsonBody)

            val currentObj = root.optJSONObject("current")
            val currentTemp = currentObj?.optFiniteDouble("temperature_2m")?.roundToInt()
            val currentCode = currentObj?.optFiniteInt("weather_code")
            val currentIcon = currentCode?.let(::iconForWmoCode) ?: WeatherIconKind.PARTLY_CLOUDY
            val currentCondition = currentCode?.let { conditionForWmoCode(it, locale) }.orEmpty()

            val dailyObj = root.optJSONObject("daily")
            val times = dailyObj?.optJSONArray("time")
            val codes = dailyObj?.optJSONArray("weather_code")
            val maxTemps = dailyObj?.optJSONArray("temperature_2m_max")
            val minTemps = dailyObj?.optJSONArray("temperature_2m_min")
            val precipProbs = dailyObj?.optJSONArray("precipitation_probability_max")

            val days = mutableListOf<DailyForecast>()
            var todayMax: Int? = null
            var todayMin: Int? = null

            if (times != null && maxTemps != null && minTemps != null) {
                val count = minOf(times.length(), MAX_FORECAST_DAYS)
                for (i in 0 until count) {
                    val dateStr = times.optString(i).trim()
                    if (dateStr.isEmpty()) continue
                    val maxD = if (i < maxTemps.length() && !maxTemps.isNull(i)) maxTemps.optDouble(i) else Double.NaN
                    val minD = if (i < minTemps.length() && !minTemps.isNull(i)) minTemps.optDouble(i) else Double.NaN
                    if (!maxD.isFinite() || !minD.isFinite()) continue

                    val maxT = maxD.roundToInt()
                    val minT = minD.roundToInt()
                    if (i == 0) {
                        todayMax = maxT
                        todayMin = minT
                    }

                    val code = if (codes != null && i < codes.length() && !codes.isNull(i)) {
                        val c = codes.optDouble(i)
                        if (c.isFinite()) c.roundToInt() else -1
                    } else {
                        -1
                    }

                    val precip = if (precipProbs != null && i < precipProbs.length() && !precipProbs.isNull(i)) {
                        val p = precipProbs.optDouble(i)
                        if (p.isFinite()) p.roundToInt().coerceIn(0, 100) else 0
                    } else {
                        0
                    }

                    val todayLabel = if (locale.language.equals("es", ignoreCase = true)) "Hoy" else "Today"
                    val label = if (days.isEmpty()) todayLabel else formatDayLabel(dateStr, locale)
                    days.add(
                        DailyForecast(
                            dayLabel = label,
                            icon = iconForWmoCode(code),
                            maxTemp = maxT,
                            minTemp = minT,
                            precipProb = precip,
                        ),
                    )
                }
            }

            val hourly = mutableListOf<HourlyForecast>()
            val hourlyObj = root.optJSONObject("hourly")
            val hourlyTimes = hourlyObj?.optJSONArray("time")
            val hourlyTemps = hourlyObj?.optJSONArray("temperature_2m")
            val hourlyPrecips = hourlyObj?.optJSONArray("precipitation_probability")
            val hourlyCodes = hourlyObj?.optJSONArray("weather_code")
            if (hourlyTimes != null && hourlyTemps != null) {
                val count = minOf(hourlyTimes.length(), MAX_FORECAST_HOURS)
                for (i in 0 until count) {
                    val rawTime = hourlyTimes.optString(i).trim()
                    if (rawTime.isEmpty()) continue
                    val tempD = if (i < hourlyTemps.length() && !hourlyTemps.isNull(i)) {
                        hourlyTemps.optDouble(i)
                    } else {
                        Double.NaN
                    }
                    if (!tempD.isFinite()) continue
                    val precip = if (hourlyPrecips != null && i < hourlyPrecips.length() && !hourlyPrecips.isNull(i)) {
                        val p = hourlyPrecips.optDouble(i)
                        if (p.isFinite()) p.roundToInt().coerceIn(0, 100) else 0
                    } else {
                        0
                    }
                    val code = if (hourlyCodes != null && i < hourlyCodes.length() && !hourlyCodes.isNull(i)) {
                        val c = hourlyCodes.optDouble(i)
                        if (c.isFinite()) c.roundToInt() else -1
                    } else {
                        -1
                    }
                    val hourLabel = rawTime.substringAfter('T', rawTime).take(5)
                    hourly.add(
                        HourlyForecast(
                            hourLabel = hourLabel,
                            temp = tempD.roundToInt(),
                            precipProb = precip,
                            icon = iconForWmoCode(code),
                        ),
                    )
                }
            }

            return ForecastSnapshot(
                currentTemp = currentTemp,
                currentCondition = currentCondition,
                currentIcon = currentIcon,
                todayMax = todayMax,
                todayMin = todayMin,
                days = days,
                hourly = hourly,
                updatedAtMs = nowMs,
            )
        }

        private fun formatDayLabel(isoDate: String, locale: Locale = Locale.getDefault()): String {
            val date = try {
                LocalDate.parse(isoDate)
            } catch (_: Exception) {
                return isoDate
            }
            val isEs = locale.language.equals("es", ignoreCase = true)
            val initial = if (isEs) {
                when (date.dayOfWeek) {
                    DayOfWeek.MONDAY -> "L"
                    DayOfWeek.TUESDAY -> "M"
                    DayOfWeek.WEDNESDAY -> "X"
                    DayOfWeek.THURSDAY -> "J"
                    DayOfWeek.FRIDAY -> "V"
                    DayOfWeek.SATURDAY -> "S"
                    DayOfWeek.SUNDAY -> "D"
                }
            } else {
                when (date.dayOfWeek) {
                    DayOfWeek.MONDAY -> "Mo"
                    DayOfWeek.TUESDAY -> "Tu"
                    DayOfWeek.WEDNESDAY -> "We"
                    DayOfWeek.THURSDAY -> "Th"
                    DayOfWeek.FRIDAY -> "Fr"
                    DayOfWeek.SATURDAY -> "Sa"
                    DayOfWeek.SUNDAY -> "Su"
                }
            }
            return "${date.dayOfMonth}($initial)"
        }

        private fun JSONObject.optFiniteDouble(key: String): Double? {
            if (!has(key) || isNull(key)) return null
            val v = optDouble(key)
            return if (v.isFinite()) v else null
        }

        private fun JSONObject.optFiniteInt(key: String): Int? =
            optFiniteDouble(key)?.roundToInt()

        internal fun readStreamCapped(stream: InputStream, maxBytes: Int): String = stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (total < maxBytes) {
                val toRead = minOf(buf.size, maxBytes - total)
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            if (total == maxBytes && input.read() != -1) {
                throw IOException("Open-Meteo response exceeded $maxBytes bytes")
            }
            out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private val _forecastFlow = MutableStateFlow(ForecastSnapshot())
    val forecastFlow: StateFlow<ForecastSnapshot> = _forecastFlow.asStateFlow()

    private val lock = Any()
    private var pollJob: Job? = null
    private var latitude: Double = DEFAULT_LAT
    private var longitude: Double = DEFAULT_LON

    fun start(lat: Double = DEFAULT_LAT, lon: Double = DEFAULT_LON) {
        synchronized(lock) {
            latitude = lat
            longitude = lon
            if (pollJob?.isActive == true) return
            launchPollingLocked()
        }
    }

    fun updateCoordinates(lat: Double, lon: Double) {
        synchronized(lock) {
            val changed = lat != latitude || lon != longitude
            latitude = lat
            longitude = lon
            if (changed && pollJob?.isActive == true) {
                pollJob?.cancel()
                launchPollingLocked()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            pollJob?.cancel()
            pollJob = null
        }
    }

    private fun launchPollingLocked() {
        val targetLat = latitude
        val targetLon = longitude
        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val delayMs = try {
                    val body = fetchForecastJson(targetLat, targetLon)
                    val snapshot = parseResponse(body)
                    if (snapshot.currentTemp != null || snapshot.days.isNotEmpty()) {
                        _forecastFlow.value = snapshot
                    }
                    POLL_INTERVAL_MS
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    RETRY_INTERVAL_MS
                }
                delay(delayMs)
            }
        }
    }

    private fun fetchForecastJson(lat: Double, lon: Double): String {
        val url = URL(buildForecastUrl(lat, lon))
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Open-Meteo HTTP $code")
            }
            val stream = conn.inputStream ?: throw IOException("Open-Meteo empty response body")
            return readStreamCapped(stream, MAX_RESPONSE_BYTES)
        } finally {
            conn.disconnect()
        }
    }
}
