package io.echomuse.app.integrations

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets

class MetersHttpServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var fakeNowMs = 1_000L
    private val server = MetersHttpServer(clock = { fakeNowMs })
    private val secretKey = "test-meters-key-123"

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun startWithEmptyKey_doesNotBindSocket() {
        server.start(port = 0, keyProvider = { "" })
        assertEquals(-1, server.boundPort)
    }

    @Test
    fun postMeters_validatesAuthSizeJsonAndUpdatesFlow() {
        server.start(port = 0, keyProvider = { secretKey })
        val port = server.boundPort
        assert(port > 0)

        val validBody = JSONObject()
            .put("title", "AI Usage")
            .put("note", "Daily window")
            .put(
                "rows",
                JSONArray()
                    .put(JSONObject().put("label", "Claude").put("percent", 21).put("resets_at", 1790000000L))
                    .put(JSONObject().put("label", "Codex").put("percent", 55))
                    .put(JSONObject().put("label", "Gemini").put("percent", 12))
                    .put(JSONObject().put("label", "Extra").put("percent", 80))
                    .put(JSONObject().put("label", "Truncated").put("percent", 99)),
            )
            .toString()

        // Wrong key -> 403
        assertEquals(403, post(port, "/meters", "wrong-key", validBody))
        assertNull(server.boardFlow.value)

        // Missing auth -> 403
        assertEquals(403, post(port, "/meters", null, validBody))
        assertNull(server.boardFlow.value)

        // Wrong path -> 404
        assertEquals(404, post(port, "/other", secretKey, validBody))

        // Invalid JSON -> 400
        assertEquals(400, post(port, "/meters", secretKey, "{not json"))
        assertNull(server.boardFlow.value)

        // Oversized (> 8 KiB) -> 413
        val hugeBody = "{\"note\":\"${"x".repeat(MetersHttpServer.MAX_BODY_BYTES + 200)}\"}"
        assertEquals(413, post(port, "/meters", secretKey, hugeBody))
        assertNull(server.boardFlow.value)

        // Valid request -> 204 and publishes normalized board (max 4 rows)
        assertEquals(204, post(port, "/meters", secretKey, validBody))
        val board = server.boardFlow.value
        assertNotNull(board)
        assertEquals("AI Usage", board!!.getString("title"))
        assertEquals("Daily window", board.getString("note"))
        val rows = board.getJSONArray("rows")
        assertEquals(4, rows.length())
        assertEquals("Claude", rows.getJSONObject(0).getString("label"))
        assertEquals(21, rows.getJSONObject(0).getInt("percent"))
        assertEquals(1790000000L, rows.getJSONObject(0).getLong("resets_at"))
    }

    @Test
    fun companionPin_startsServerAuthenticatesAndExpires() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_pin"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { "" })
        assertEquals(-1, server.boundPort)

        val pin = server.openCompanionWindow(durationMs = 15_000L, nowElapsedMs = fakeNowMs)
        assertTrue("PIN must be 6 digits: $pin", Regex("^\\d{6}$").matches(pin))
        assertEquals(pin, server.activeCompanionPin(fakeNowMs + 14_999L))
        assertTrue(server.boundPort > 0)

        // Valid PIN authenticates /api/config
        val okResp = request("GET", server.boundPort, "/api/config", bearer = pin)
        assertEquals(200, okResp.code)

        // Wrong PIN fails
        val badResp = request("GET", server.boundPort, "/api/config", bearer = "000000".takeIf { it != pin } ?: "999999")
        assertEquals(401, badResp.code)

        // Advance past expiry -> PIN expires and server socket closes when metersKey is blank
        fakeNowMs += 15_000L
        assertNull(server.activeCompanionPin(fakeNowMs))
        assertEquals(-1, server.boundPort)
    }

    @Test
    fun metersKey_isScopedToMetersOnlyAndRejectedOnCompanionApi() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_scope"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })

        // metersKey works on /meters
        val metersBody = JSONObject().put("title", "OK").put("rows", JSONArray()).toString()
        assertEquals(204, post(server.boundPort, "/meters", secretKey, metersBody))

        // metersKey is NEVER accepted on /api/*
        assertEquals(401, request("GET", server.boundPort, "/api/config", bearer = secretKey).code)

        // Opening companion window allows PIN on /api/*, while metersKey is still rejected
        val pin = server.openCompanionWindow(durationMs = 15_000L, nowElapsedMs = fakeNowMs)
        assertEquals(200, request("GET", server.boundPort, "/api/config", bearer = pin).code)
        assertEquals(401, request("GET", server.boundPort, "/api/config", bearer = secretKey).code)

        // PIN expiry rejects /api/* while server stays open for /meters
        fakeNowMs += 15_000L
        assertNull(server.activeCompanionPin(fakeNowMs))
        assertTrue(server.boundPort > 0)
        assertEquals(401, request("GET", server.boundPort, "/api/config", bearer = pin).code)
        assertEquals(204, post(server.boundPort, "/meters", secretKey, metersBody))
    }

    @Test
    fun companionPin_rateLimitsAndRejectsDnsRebindingHostOrOrigin() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_rl"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { "" })
        val pin = server.openCompanionWindow(durationMs = 60_000L, nowElapsedMs = fakeNowMs)
        val wrong = if (pin == "000000") "999999" else "000000"

        // DNS rebinding Host or cross-origin Origin -> 403
        assertEquals(403, rawHttpStatus(server.boundPort, "GET", "/api/config", pin, host = "evil.example.com"))
        assertEquals(
            403,
            rawHttpStatus(server.boundPort, "GET", "/api/config", pin, host = "127.0.0.1", origin = "http://evil.example.com"),
        )

        // 4 wrong attempts -> 401; 5th triggers 429 rate-limit
        repeat(MetersHttpServer.MAX_PIN_FAILURES_PER_IP - 1) {
            assertEquals(401, request("GET", server.boundPort, "/api/config", bearer = wrong).code)
        }
        val limited = request("GET", server.boundPort, "/api/config", bearer = wrong)
        assertEquals(429, limited.code)
        assertNotNull(limited.headers["retry-after"])

        // Even the real PIN is blocked during backoff
        assertEquals(429, request("GET", server.boundPort, "/api/config", bearer = pin).code)

        // After backoff expires, valid PIN succeeds
        fakeNowMs += 10_000L
        assertEquals(200, request("GET", server.boundPort, "/api/config", bearer = pin).code)
    }

    @Test
    fun getRoot_returnsUnauthenticatedHtmlWithStrictCspAndNoCors() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_root"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })

        val resp = request("GET", server.boundPort, "/", bearer = null)
        assertEquals(200, resp.code)
        assertTrue(resp.bodyText.contains("EchoMuse Companion"))
        assertEquals(
            "default-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'",
            resp.headers["content-security-policy"],
        )
        assertEquals("DENY", resp.headers["x-frame-options"])
        assertNull(resp.headers["access-control-allow-origin"])
    }

    @Test
    fun apiConfig_requiresAuthAndMasksSecrets() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_cfg"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })
        val pin = server.openCompanionWindow(durationMs = 60_000L, nowElapsedMs = fakeNowMs)

        // Unauthenticated -> 401
        assertEquals(401, request("GET", server.boundPort, "/api/config", bearer = null).code)

        // Authenticated -> 200 and raw secrets stripped
        val getResp = request("GET", server.boundPort, "/api/config", bearer = pin)
        assertEquals(200, getResp.code)
        val cfg = JSONObject(getResp.bodyText)
        assertFalse(cfg.has("haToken"))
        assertFalse(cfg.has("metersKey"))
        assertTrue(cfg.getBoolean("hasHaToken"))
        assertTrue(cfg.getBoolean("hasMetersKey"))
        assertEquals("DASHBOARD", cfg.getString("clockStyle"))

        // POST update
        val patch = JSONObject().put("clockStyle", "NIXIE").toString()
        val postResp = request("POST", server.boundPort, "/api/config", bearer = pin, body = patch.toByteArray())
        assertEquals(200, postResp.code)
        val updated = JSONObject(postResp.bodyText)
        assertEquals("NIXIE", updated.getString("clockStyle"))
        assertFalse(updated.has("haToken"))
    }

    @Test
    fun apiPhotos_rejectsPathTraversal() {
        val dir = tempFolder.newFolder("photos_traversal")
        val outside = File(dir.parentFile, "secret.txt")
        outside.writeText("do-not-leak")

        val bridge = FakeCompanionBridge(dir)
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })
        val pin = server.openCompanionWindow(durationMs = 60_000L, nowElapsedMs = fakeNowMs)

        // Raw socket requests so URL normalization does not rewrite `..` before hitting the server.
        assertEquals(400, rawHttpStatus(server.boundPort, "GET", "/api/photos/../secret.txt", pin))
        assertEquals(400, rawHttpStatus(server.boundPort, "DELETE", "/api/photos/../secret.txt", pin))
        assertEquals(400, rawHttpStatus(server.boundPort, "GET", "/api/photos/..%2Fsecret.txt", pin))
        assertEquals(400, rawHttpStatus(server.boundPort, "GET", "/api/photos/nested/a.jpg", pin))
        assertEquals(400, rawHttpStatus(server.boundPort, "GET", "/api/photos/bad.exe", pin))
        assertTrue(outside.exists())
    }

    @Test
    fun apiPhotos_uploadListGetAndDeleteRoundtrip() {
        val dir = tempFolder.newFolder("photos_roundtrip")
        val bridge = FakeCompanionBridge(dir)
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })
        val pin = server.openCompanionWindow(durationMs = 60_000L, nowElapsedMs = fakeNowMs)

        // Reject non-image bytes
        val badUpload = request(
            "POST",
            server.boundPort,
            "/api/photos",
            bearer = pin,
            body = "not-an-image".toByteArray(StandardCharsets.UTF_8),
            contentType = "image/jpeg",
        )
        assertEquals(400, badUpload.code)

        // Upload valid JPEG bytes
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46)
        val upload = request(
            "POST",
            server.boundPort,
            "/api/photos",
            bearer = pin,
            body = jpegBytes,
            contentType = "image/jpeg",
        )
        assertEquals(201, upload.code)
        val created = JSONObject(upload.bodyText)
        val name = created.getString("name")
        assertTrue(Regex("^photo_\\d+_[0-9a-f]{4}\\.jpg$").matches(name))
        assertEquals(jpegBytes.size, created.getInt("size"))

        // List photos
        val listResp = request("GET", server.boundPort, "/api/photos", bearer = pin)
        assertEquals(200, listResp.code)
        val list = JSONArray(listResp.bodyText)
        assertEquals(1, list.length())
        assertEquals(name, list.getJSONObject(0).getString("name"))

        // Download photo
        val getResp = request("GET", server.boundPort, "/api/photos/$name", bearer = pin)
        assertEquals(200, getResp.code)
        assertEquals("image/jpeg", getResp.headers["content-type"])
        assertArrayEquals(jpegBytes, getResp.bodyBytes)

        // Delete photo
        val delResp = request("DELETE", server.boundPort, "/api/photos/$name", bearer = pin)
        assertEquals(204, delResp.code)

        // Verify empty after delete
        val afterDel = request("GET", server.boundPort, "/api/photos", bearer = pin)
        assertEquals(200, afterDel.code)
        assertEquals(0, JSONArray(afterDel.bodyText).length())
    }

    @Test
    fun apiCompanionDiscoverySearchAndBackupRoutes() {
        val bridge = FakeCompanionBridge(tempFolder.newFolder("photos_misc"))
        server.setCompanionBridge(bridge)
        server.start(port = 0, keyProvider = { secretKey })
        val pin = server.openCompanionWindow(durationMs = 60_000L, nowElapsedMs = fakeNowMs)

        val haResp = request("GET", server.boundPort, "/api/ha/discover", bearer = pin)
        assertEquals(200, haResp.code)
        assertEquals("light.desk", JSONArray(haResp.bodyText).getJSONObject(0).getString("entity_id"))

        val weatherResp = request("GET", server.boundPort, "/api/weather/search?q=Vigo", bearer = pin)
        assertEquals(200, weatherResp.code)
        assertEquals("Vigo", JSONArray(weatherResp.bodyText).getJSONObject(0).getString("name"))

        val radioResp = request("GET", server.boundPort, "/api/radio/search?q=jazz", bearer = pin)
        assertEquals(200, radioResp.code)
        assertEquals("Jazz FM", JSONArray(radioResp.bodyText).getJSONObject(0).getString("name"))

        val expResp = request("GET", server.boundPort, "/api/backup", bearer = pin)
        assertEquals(200, expResp.code)
        assertTrue(JSONObject(expResp.bodyText).getBoolean("backup"))

        val impResp = request(
            "POST",
            server.boundPort,
            "/api/backup",
            bearer = pin,
            body = JSONObject().put("version", 2).toString().toByteArray(StandardCharsets.UTF_8),
        )
        assertEquals(200, impResp.code)
        assertTrue(JSONObject(impResp.bodyText).getBoolean("restored"))
    }

    private data class HttpResp(
        val code: Int,
        val headers: Map<String, String>,
        val bodyBytes: ByteArray,
    ) {
        val bodyText: String get() = bodyBytes.toString(StandardCharsets.UTF_8)
    }

    private fun request(
        method: String,
        port: Int,
        path: String,
        bearer: String?,
        body: ByteArray? = null,
        contentType: String = "application/json",
    ): HttpResp {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            if (bearer != null) {
                conn.setRequestProperty("Authorization", "Bearer $bearer")
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k != null && v.isNotEmpty()) {
                    headers[k.lowercase()] = v.first()
                }
            }
            return HttpResp(code, headers, bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun rawHttpStatus(
        port: Int,
        method: String,
        rawPath: String,
        bearer: String,
        host: String = "127.0.0.1",
        origin: String? = null,
    ): Int {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 3_000
            val originLine = if (origin != null) "Origin: $origin\r\n" else ""
            val req = "$method $rawPath HTTP/1.1\r\nHost: $host\r\n${originLine}Authorization: Bearer $bearer\r\nConnection: close\r\n\r\n"
            sock.getOutputStream().write(req.toByteArray(StandardCharsets.ISO_8859_1))
            sock.getOutputStream().flush()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            val n = sock.getInputStream().read(buf)
            if (n > 0) out.write(buf, 0, n)
            val firstLine = out.toString(StandardCharsets.ISO_8859_1.name()).lineSequence().firstOrNull().orEmpty()
            return firstLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
        }
    }

    private fun post(port: Int, path: String, bearer: String?, body: String): Int {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (bearer != null) {
                conn.setRequestProperty("Authorization", "Bearer $bearer")
            }
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            return conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private class FakeCompanionBridge(private val photosDir: File) : MetersHttpServer.CompanionBridge {
        private var clockStyle = "DASHBOARD"

        override fun loadAssetHtml(): String = "<!doctype html><html><title>EchoMuse Companion</title></html>"

        override fun getConfigJson(): JSONObject = JSONObject()
            .put("clockStyle", clockStyle)
            .put("haToken", "super-secret-ha-token")
            .put("metersKey", "super-secret-meters-key")

        override fun updateConfigJson(body: JSONObject): JSONObject {
            if (body.has("clockStyle")) {
                clockStyle = body.getString("clockStyle")
            }
            return getConfigJson()
        }

        override fun discoverHaEntities(): JSONArray = JSONArray()
            .put(JSONObject().put("entity_id", "light.desk").put("friendly_name", "Desk Lamp").put("state", "on"))

        override fun searchWeatherCities(query: String): JSONArray = JSONArray()
            .put(JSONObject().put("name", query).put("latitude", 42.24).put("longitude", -8.72))

        override fun searchRadioStations(query: String): JSONArray = JSONArray()
            .put(JSONObject().put("name", "Jazz FM").put("url", "https://example.com/jazz.mp3"))

        override fun getPhotosDir(): File = photosDir

        override fun exportBackupJson(): JSONObject = JSONObject().put("backup", true)

        override fun importBackupJson(body: JSONObject): JSONObject = JSONObject().put("restored", true)
    }
}
