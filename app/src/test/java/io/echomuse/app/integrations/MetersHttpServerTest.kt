package io.echomuse.app.integrations

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class MetersHttpServerTest {

    private val server = MetersHttpServer()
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
}
