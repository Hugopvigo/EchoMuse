package io.echomuse.app.audio

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure-stdlib Radio Browser API client and favorites serializer.
 *
 * [RadioStation] is scoped inside [RadioBrowserClient] to avoid colliding with the existing
 * top-level `io.echomuse.app.audio.RadioStation` declared in `RadioStreamPlayer.kt`.
 */
object RadioBrowserClient {
    data class RadioStation(
        val name: String,
        val url: String,
        val country: String = "",
        val tags: String = "",
        val bitrate: Int = 0,
    )

    private const val SEARCH_ENDPOINT = "https://de1.api.radio-browser.info/json/stations/search"
    private const val USER_AGENT = "EchoMuse/2.0"
    private const val TIMEOUT_MS = 6_000
    private const val MAX_RESPONSE_BYTES = 128 * 1024
    private const val MAX_LIMIT = 50

    fun buildSearchUrl(query: String, limit: Int = 15): String {
        val trimmed = query.trim()
        val cappedLimit = limit.coerceIn(1, MAX_LIMIT)
        val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
        return "$SEARCH_ENDPOINT?name=$encoded&limit=$cappedLimit&hidebroken=true&order=clickcount&reverse=true"
    }

    fun search(query: String, limit: Int = 15): List<RadioStation> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val url = URL(buildSearchUrl(trimmed, limit))
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Radio Browser HTTP $code")
            }
            val stream = conn.inputStream ?: throw IOException("Radio Browser empty response body")
            val body = readStreamCapped(stream, MAX_RESPONSE_BYTES)
            return parseSearchResponse(body)
        } finally {
            conn.disconnect()
        }
    }

    fun parseSearchResponse(json: String): List<RadioStation> {
        if (json.isBlank()) return emptyList()
        val array = JSONArray(json)
        val seenUrls = LinkedHashSet<String>()
        val stations = ArrayList<RadioStation>(array.length())

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val resolvedUrl = item.optString("url_resolved", "").trim()
            val fallbackUrl = item.optString("url", "").trim()
            val chosenUrl = when {
                isValidHttpUrl(resolvedUrl) -> resolvedUrl
                isValidHttpUrl(fallbackUrl) -> fallbackUrl
                else -> continue
            }
            if (!seenUrls.add(chosenUrl)) continue

            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue

            val country = item.optString("country", "").trim()
                .ifEmpty { item.optString("countrycode", "").trim() }
            val tags = item.optString("tags", "").trim()
            val bitrate = item.optInt("bitrate", 0).coerceAtLeast(0)

            stations.add(
                RadioStation(
                    name = name,
                    url = chosenUrl,
                    country = country,
                    tags = tags,
                    bitrate = bitrate,
                ),
            )
        }
        return stations
    }

    fun encodeStationList(list: List<RadioStation>): String {
        val array = JSONArray()
        for (station in list) {
            val url = station.url.trim()
            val name = station.name.trim()
            if (name.isEmpty() || !isValidHttpUrl(url)) continue
            array.put(
                JSONObject()
                    .put("name", name)
                    .put("url", url)
                    .put("country", station.country.trim())
                    .put("tags", station.tags.trim())
                    .put("bitrate", station.bitrate.coerceAtLeast(0)),
            )
        }
        return array.toString()
    }

    fun decodeStationList(json: String): List<RadioStation> {
        if (json.isBlank()) return emptyList()
        val array = try {
            JSONArray(json)
        } catch (_: Exception) {
            return emptyList()
        }
        val seenUrls = LinkedHashSet<String>()
        val stations = ArrayList<RadioStation>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            val url = obj.optString("url", "").trim()
            if (name.isEmpty() || !isValidHttpUrl(url)) continue
            if (!seenUrls.add(url)) continue
            stations.add(
                RadioStation(
                    name = name,
                    url = url,
                    country = obj.optString("country", "").trim(),
                    tags = obj.optString("tags", "").trim(),
                    bitrate = obj.optInt("bitrate", 0).coerceAtLeast(0),
                ),
            )
        }
        return stations
    }

    private fun isValidHttpUrl(url: String): Boolean {
        if (url.isEmpty()) return false
        val hasScheme = url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        if (!hasScheme) return false
        return url.none { it.isWhitespace() || it.code < 0x20 }
    }

    private fun readStreamCapped(stream: InputStream, maxBytes: Int): String = stream.use { input ->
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
            throw IOException("Radio Browser response exceeded $maxBytes bytes")
        }
        out.toString(StandardCharsets.UTF_8.name())
    }
}
