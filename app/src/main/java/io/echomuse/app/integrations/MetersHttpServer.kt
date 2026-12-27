package io.echomuse.app.integrations

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class MetersHttpServer {
    companion object {
        const val DEFAULT_PORT = 8181
        const val MAX_BODY_BYTES = 8 * 1024
        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val MAX_ROWS = 4
        private const val SOCKET_TIMEOUT_MS = 5_000
    }

    private val _boardFlow = MutableStateFlow<JSONObject?>(null)
    val boardFlow: StateFlow<JSONObject?> = _boardFlow.asStateFlow()

    private val lock = Any()
    @Volatile private var running = false
    @Volatile private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    private var workerPool: ThreadPoolExecutor? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    fun start(port: Int = DEFAULT_PORT, keyProvider: () -> String) = synchronized(lock) {
        stopLocked()
        if (keyProvider().isBlank()) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(port))
        serverSocket = socket
        running = true
        val pool = ThreadPoolExecutor(
            2,
            4,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(8),
            { r -> Thread(r, "EchoMuse-MetersWorker").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        )
        workerPool = pool
        val thread = Thread({ acceptLoop(socket, pool, keyProvider) }, "EchoMuse-MetersHttp").apply {
            isDaemon = true
        }
        serverThread = thread
        thread.start()
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    fun pushLocalBoard(board: JSONObject) {
        _boardFlow.value = board
    }

    private fun stopLocked() {
        running = false
        val socket = serverSocket
        serverSocket = null
        if (socket != null) {
            runCatching { socket.close() }
        }
        val pool = workerPool
        workerPool = null
        pool?.shutdownNow()
        val thread = serverThread
        serverThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            runCatching { thread.join(1_000L) }
        }
    }

    private fun acceptLoop(server: ServerSocket, pool: ThreadPoolExecutor, keyProvider: () -> String) {
        while (running && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                if (!running) break
                continue
            }
            try {
                pool.execute {
                    try {
                        client.soTimeout = SOCKET_TIMEOUT_MS
                        handleClient(client, keyProvider)
                    } catch (_: Exception) {
                        // Ignore malformed/aborted client connections.
                    } finally {
                        runCatching { client.close() }
                    }
                }
            } catch (_: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(client: Socket, keyProvider: () -> String) {
        val input = BufferedInputStream(client.getInputStream())
        val output = client.getOutputStream()

        val requestLine = readLineCapped(input, 2048) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) {
            writeResponse(output, 400, "Bad Request")
            return
        }
        val method = parts[0]
        val path = parts[1]
        if (path != "/meters") {
            drainPending(input)
            writeResponse(output, 404, "Not Found")
            return
        }
        if (method != "POST") {
            drainPending(input)
            writeResponse(output, 405, "Method Not Allowed")
            return
        }

        val headers = HashMap<String, String>()
        var headerBytes = requestLine.length
        while (true) {
            val line = readLineCapped(input, 4096) ?: run {
                writeResponse(output, 400, "Bad Request")
                return
            }
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) {
                writeResponse(output, 400, "Bad Request")
                return
            }
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                if ((name == "content-length" || name == "authorization") && headers.containsKey(name)) {
                    writeResponse(output, 400, "Bad Request")
                    return
                }
                headers[name] = value
            }
        }

        val expectedKey = keyProvider().trim()
        if (expectedKey.isEmpty() || !isAuthorized(headers["authorization"], expectedKey)) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 403, "Forbidden")
            return
        }

        val bodyBytes = when (val result = readBody(input, headers)) {
            is BodyResult.Ok -> result.bytes
            is BodyResult.TooLarge -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 413, "Payload Too Large")
                runCatching { client.shutdownOutput() }
                return
            }
            is BodyResult.LengthRequired -> {
                writeResponse(output, 411, "Length Required")
                return
            }
            is BodyResult.BadRequest -> {
                writeResponse(output, 400, "Bad Request")
                return
            }
        }

        val board = try {
            parseBoard(bodyBytes.toString(StandardCharsets.UTF_8))
        } catch (_: Exception) {
            writeResponse(output, 400, "Bad Request")
            return
        }
        _boardFlow.value = board
        writeResponse(output, 204, "No Content")
    }

    private sealed class BodyResult {
        class Ok(val bytes: ByteArray) : BodyResult()
        data object TooLarge : BodyResult()
        data object LengthRequired : BodyResult()
        data object BadRequest : BodyResult()
    }

    private fun readBody(input: BufferedInputStream, headers: Map<String, String>): BodyResult {
        val transferEncoding = headers["transfer-encoding"]?.lowercase()
        return if (transferEncoding == "chunked") {
            readChunkedBody(input)
        } else {
            val contentLengthHeader = headers["content-length"]
                ?: return BodyResult.LengthRequired
            val length = contentLengthHeader.toIntOrNull()
            if (length == null || length < 0) return BodyResult.BadRequest
            if (length > MAX_BODY_BYTES) return BodyResult.TooLarge
            val buf = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(buf, read, length - read)
                if (n <= 0) return BodyResult.BadRequest
                read += n
            }
            BodyResult.Ok(buf)
        }
    }

    private fun readChunkedBody(input: BufferedInputStream): BodyResult {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLineCapped(input, 128) ?: return BodyResult.BadRequest
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: return BodyResult.BadRequest
            if (chunkSize < 0) return BodyResult.BadRequest
            if (chunkSize == 0) {
                // Consume trailing CRLF/empty line.
                readLineCapped(input, 128)
                return BodyResult.Ok(out.toByteArray())
            }
            if (out.size() + chunkSize > MAX_BODY_BYTES) return BodyResult.TooLarge
            val buf = ByteArray(chunkSize)
            var read = 0
            while (read < chunkSize) {
                val n = input.read(buf, read, chunkSize - read)
                if (n <= 0) return BodyResult.BadRequest
                read += n
            }
            out.write(buf)
            // Trailing CRLF after chunk data.
            if (readLineCapped(input, 16) == null) return BodyResult.BadRequest
        }
    }

    private fun parseBoard(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) throw IllegalArgumentException("Root must be JSON object")
        val json = JSONObject(trimmed)
        val title = json.optString("title").trim().take(80)
        val note = json.optString("note").trim().take(160)
        val normalizedRows = JSONArray()
        if (json.has("rows") && !json.isNull("rows")) {
            val rows = json.getJSONArray("rows")
            val count = minOf(rows.length(), MAX_ROWS)
            for (i in 0 until count) {
                val row = rows.getJSONObject(i)
                val label = row.optString("label").trim().take(48)
                if (label.isEmpty()) throw IllegalArgumentException("Row label cannot be empty")
                val percentRaw = row.optDouble("percent")
                if (percentRaw.isNaN() || percentRaw.isInfinite()) {
                    throw IllegalArgumentException("Invalid row percent")
                }
                val entry = JSONObject()
                    .put("label", label)
                    .put("percent", percentRaw.toInt().coerceIn(0, 100))
                if (row.has("resets_at") && !row.isNull("resets_at")) {
                    entry.put("resets_at", row.getLong("resets_at"))
                }
                normalizedRows.put(entry)
            }
        }
        return JSONObject()
            .put("title", title)
            .put("note", note)
            .put("rows", normalizedRows)
            .put("updated_at", System.currentTimeMillis() / 1000L)
    }

    private fun isAuthorized(authHeader: String?, expectedKey: String): Boolean {
        if (authHeader == null) return false
        val prefix = "Bearer "
        if (!authHeader.startsWith(prefix, ignoreCase = true)) return false
        val provided = authHeader.substring(prefix.length).trim()
        val a = provided.toByteArray(StandardCharsets.UTF_8)
        val b = expectedKey.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(a, b)
    }

    private fun readLineCapped(input: BufferedInputStream, maxLen: Int): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString(StandardCharsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, StandardCharsets.ISO_8859_1)
            }
            if (out.size() >= maxLen) return null
            out.write(b)
        }
    }

    private fun drainPending(input: BufferedInputStream, contentLength: Int? = null) {
        try {
            val maxDrain = (contentLength?.coerceAtMost(16 * 1024) ?: 16 * 1024).coerceAtLeast(0)
            if (maxDrain == 0) return
            val buf = ByteArray(1024)
            var remaining = maxDrain
            while (remaining > 0) {
                if (contentLength == null && input.available() <= 0) break
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                remaining -= n
            }
        } catch (_: Exception) {
        }
    }

    private fun writeResponse(output: OutputStream, status: Int, reason: String) {
        val resp = "HTTP/1.1 $status $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        output.write(resp.toByteArray(StandardCharsets.ISO_8859_1))
        output.flush()
    }
}
