package io.echomuse.app.audio

import io.echomuse.app.audio.RadioBrowserClient.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioBrowserClientTest {

    @Test
    fun buildSearchUrl_encodesQueryAndClampsLimit() {
        val url = RadioBrowserClient.buildSearchUrl("  jazz café  ", limit = 15)
        assertTrue(url.startsWith("https://de1.api.radio-browser.info/json/stations/search?"))
        assertTrue(url.contains("name=jazz+caf%C3%A9"))
        assertTrue(url.contains("limit=15"))
        assertTrue(url.contains("hidebroken=true"))
        assertTrue(url.contains("order=clickcount"))
        assertTrue(url.contains("reverse=true"))

        val clampedLow = RadioBrowserClient.buildSearchUrl("rock", limit = 0)
        assertTrue(clampedLow.contains("limit=1"))

        val clampedHigh = RadioBrowserClient.buildSearchUrl("rock", limit = 999)
        assertTrue(clampedHigh.contains("limit=50"))
    }

    @Test
    fun parseSearchResponse_filtersNonHttpDeduplicatesAndTrims() {
        val json = """
            [
              {
                "name": "  Radio 3  ",
                "url": "http://fallback.example/r3",
                "url_resolved": "  https://stream.example.com/r3.mp3  ",
                "country": "  Spain ",
                "tags": " indie, rock ",
                "bitrate": 128
              },
              {
                "name": "Duplicate URL",
                "url_resolved": "https://stream.example.com/r3.mp3",
                "country": "Spain",
                "tags": "dup",
                "bitrate": 64
              },
              {
                "name": "Fallback Only",
                "url": "http://live.example.org/jazz",
                "url_resolved": "rtsp://unsupported.example/jazz",
                "country": "",
                "countrycode": "US",
                "tags": "jazz",
                "bitrate": -10
              },
              {
                "name": "Bad Scheme",
                "url": "ftp://files.example.org/stream.mp3",
                "url_resolved": "javascript:alert(1)"
              },
              {
                "name": "   ",
                "url_resolved": "https://stream.example.com/unnamed.mp3"
              },
              {
                "name": "Space In Url",
                "url_resolved": "https://stream.example.com/bad url.mp3"
              }
            ]
        """.trimIndent()

        val result = RadioBrowserClient.parseSearchResponse(json)
        assertEquals(2, result.size)
        assertEquals(
            RadioStation(
                name = "Radio 3",
                url = "https://stream.example.com/r3.mp3",
                country = "Spain",
                tags = "indie, rock",
                bitrate = 128,
            ),
            result[0],
        )
        assertEquals(
            RadioStation(
                name = "Fallback Only",
                url = "http://live.example.org/jazz",
                country = "US",
                tags = "jazz",
                bitrate = 0,
            ),
            result[1],
        )
    }

    @Test
    fun encodeAndDecodeStationList_roundTripsAndSanitizes() {
        val input = listOf(
            RadioStation("  Lofi Girl ", " https://stream.lofi.example/live ", "FR", "lofi,chill", 192),
            RadioStation("Invalid Scheme", "file:///etc/passwd", "XX", "", 0),
            RadioStation("   ", "https://valid.example/empty-name"),
            RadioStation("Duplicate", "https://stream.lofi.example/live", "FR", "dup", 64),
            RadioStation("Classical", "http://classical.example/stream", "DE", "classical", 320),
        )

        val encoded = RadioBrowserClient.encodeStationList(input)
        val decoded = RadioBrowserClient.decodeStationList(encoded)

        assertEquals(2, decoded.size)
        assertEquals(
            RadioStation("Lofi Girl", "https://stream.lofi.example/live", "FR", "lofi,chill", 192),
            decoded[0],
        )
        assertEquals(
            RadioStation("Classical", "http://classical.example/stream", "DE", "classical", 320),
            decoded[1],
        )
    }

    @Test
    fun decodeStationList_handlesBlankAndMalformedJsonGracefully() {
        assertTrue(RadioBrowserClient.decodeStationList("").isEmpty())
        assertTrue(RadioBrowserClient.decodeStationList("   ").isEmpty())
        assertTrue(RadioBrowserClient.decodeStationList("{not an array").isEmpty())
        assertTrue(RadioBrowserClient.parseSearchResponse("   ").isEmpty())
    }
}
