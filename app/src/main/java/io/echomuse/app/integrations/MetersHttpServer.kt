package io.echomuse.app.integrations

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class MetersHttpServer(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    interface CompanionBridge {
        fun loadAssetHtml(): String?
        fun getConfigJson(): JSONObject
        fun updateConfigJson(body: JSONObject): JSONObject
        fun discoverHaEntities(): JSONArray
        fun searchWeatherCities(query: String): JSONArray
        fun searchRadioStations(query: String): JSONArray
        fun getPhotosDir(): File?
        fun exportBackupJson(): JSONObject
        fun importBackupJson(body: JSONObject): JSONObject
    }

    companion object {
        const val DEFAULT_PORT = 8181
        const val MAX_BODY_BYTES = 8 * 1024
        const val MAX_CONFIG_BODY_BYTES = 32 * 1024
        const val MAX_BACKUP_BODY_BYTES = 64 * 1024
        const val MAX_PHOTO_BODY_BYTES = 256 * 1024
        const val MAX_PHOTOS = 20
        const val DEFAULT_COMPANION_WINDOW_MS = 15L * 60_000L

        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val MAX_PHOTO_SERVE_BYTES = 2 * 1024 * 1024
        private const val MAX_ROWS = 4
        private const val SOCKET_TIMEOUT_MS = 10_000
        private const val CSP_HEADER =
            "default-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'"
        private val PHOTO_NAME_REGEX = Regex("^[a-zA-Z0-9_-]{1,48}\\.(jpg|jpeg|webp|png)$")
    }

    private val _boardFlow = MutableStateFlow<JSONObject?>(null)
    val boardFlow: StateFlow<JSONObject?> = _boardFlow.asStateFlow()

    private val lock = Any()
    private val pinLock = Any()
    private val secureRandom = SecureRandom()

    @Volatile private var running = false
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var companionBridge: CompanionBridge? = null
    private var serverThread: Thread? = null
    private var workerPool: ThreadPoolExecutor? = null

    private var configuredPort: Int = DEFAULT_PORT
    private var configuredKeyProvider: () -> String = { "" }

    private var companionPin: String? = null
    private var companionPinExpiryElapsedMs: Long = 0L

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    fun setCompanionBridge(bridge: CompanionBridge?) {
        companionBridge = bridge
    }

    fun start(port: Int = DEFAULT_PORT, keyProvider: () -> String) = synchronized(lock) {
        stopLocked()
        configuredPort = port
        configuredKeyProvider = keyProvider
        if (keyProvider().isBlank() && activeCompanionPin() == null) return
        bindAndStartLocked(port, keyProvider)
    }

    fun openCompanionWindow(
        durationMs: Long = DEFAULT_COMPANION_WINDOW_MS,
        nowElapsedMs: Long = clock(),
    ): String {
        val pin = String.format(Locale.US, "%06d", secureRandom.nextInt(1_000_000))
        synchronized(pinLock) {
            companionPin = pin
            companionPinExpiryElapsedMs = nowElapsedMs + durationMs
        }
        synchronized(lock) {
            if (!running || serverSocket == null || serverSocket?.isClosed == true) {
                bindAndStartLocked(configuredPort, configuredKeyProvider)
            }
        }
        return pin
    }

    fun activeCompanionPin(nowElapsedMs: Long = clock()): String? = synchronized(pinLock) {
        val pin = companionPin ?: return null
        if (nowElapsedMs >= companionPinExpiryElapsedMs) {
            companionPin = null
            companionPinExpiryElapsedMs = 0L
            return null
        }
        pin
    }

    fun closeCompanionWindow() {
        synchronized(pinLock) {
            companionPin = null
            companionPinExpiryElapsedMs = 0L
        }
        synchronized(lock) {
            if (configuredKeyProvider().isBlank()) {
                stopLocked()
            }
        }
    }

    fun stop() = synchronized(lock) {
        synchronized(pinLock) {
            companionPin = null
            companionPinExpiryElapsedMs = 0L
        }
        stopLocked()
    }

    fun pushLocalBoard(board: JSONObject) {
        _boardFlow.value = board
    }

    private fun bindAndStartLocked(port: Int, keyProvider: () -> String) {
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
        val rawTarget = parts[1]
        val queryIdx = rawTarget.indexOf('?')
        val path = if (queryIdx >= 0) rawTarget.substring(0, queryIdx) else rawTarget
        val queryString = if (queryIdx >= 0) rawTarget.substring(queryIdx + 1) else ""

        val headers = readHeaders(input, requestLine.length) ?: run {
            writeResponse(output, 400, "Bad Request")
            return
        }

        if (rawTarget == "/meters") {
            handleMeters(client, input, output, method, headers, keyProvider)
            return
        }

        val bridge = companionBridge
        if (bridge == null) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 404, "Not Found")
            return
        }

        if (path == "/") {
            if (method != "GET") {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 405, "Method Not Allowed")
                return
            }
            val html = bridge.loadAssetHtml()
            if (html == null) {
                writeResponse(output, 404, "Not Found")
                return
            }
            writeHtmlResponse(output, html)
            return
        }

        if (!path.startsWith("/api/")) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 404, "Not Found")
            return
        }

        val expectedKey = keyProvider().trim()
        val activePin = activeCompanionPin()
        if (!isAuthorized(headers["authorization"], expectedKey, activePin)) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeJsonResponse(output, 401, "Unauthorized", JSONObject().put("error", "unauthorized").toString())
            return
        }

        try {
            when {
                path == "/api/config" -> handleConfig(client, input, output, method, headers, bridge)
                path == "/api/ha/discover" -> handleHaDiscover(input, output, method, headers, bridge)
                path == "/api/weather/search" -> handleWeatherSearch(input, output, method, headers, queryString, bridge)
                path == "/api/radio/search" -> handleRadioSearch(input, output, method, headers, queryString, bridge)
                path == "/api/photos" -> handlePhotosCollection(client, input, output, method, headers, bridge)
                path.startsWith("/api/photos/") -> handlePhotoItem(input, output, method, headers, path.removePrefix("/api/photos/"), bridge)
                path == "/api/backup" -> handleBackup(client, input, output, method, headers, bridge)
                else -> {
                    drainPending(input, headers["content-length"]?.toIntOrNull())
                    writeResponse(output, 404, "Not Found")
                }
            }
        } catch (_: IllegalArgumentException) {
            writeJsonResponse(output, 400, "Bad Request", JSONObject().put("error", "bad_request").toString())
        } catch (_: JSONException) {
            writeJsonResponse(output, 400, "Bad Request", JSONObject().put("error", "invalid_json").toString())
        } catch (_: Exception) {
            writeJsonResponse(output, 500, "Internal Server Error", JSONObject().put("error", "internal_error").toString())
        }
    }

    private fun handleMeters(
        client: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        keyProvider: () -> String,
    ) {
        if (method != "POST") {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 405, "Method Not Allowed")
            return
        }

        val expectedKey = keyProvider().trim()
        val activePin = activeCompanionPin()
        if (!isAuthorized(headers["authorization"], expectedKey, activePin)) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 403, "Forbidden")
            return
        }

        val bodyBytes = when (val result = readBody(input, headers, MAX_BODY_BYTES)) {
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

    private fun handleConfig(
        client: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        bridge: CompanionBridge,
    ) {
        when (method) {
            "GET" -> {
                val safe = sanitizeConfigJson(bridge.getConfigJson())
                writeJsonResponse(output, 200, "OK", safe.toString())
            }
            "POST" -> {
                val body = readJsonObjectBody(client, input, output, headers, MAX_CONFIG_BODY_BYTES) ?: return
                val updated = sanitizeConfigJson(bridge.updateConfigJson(body))
                writeJsonResponse(output, 200, "OK", updated.toString())
            }
            else -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 405, "Method Not Allowed")
            }
        }
    }

    private fun handleHaDiscover(
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        bridge: CompanionBridge,
    ) {
        if (method != "GET") {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 405, "Method Not Allowed")
            return
        }
        val entities = bridge.discoverHaEntities()
        writeJsonResponse(output, 200, "OK", entities.toString())
    }

    private fun handleWeatherSearch(
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        queryString: String,
        bridge: CompanionBridge,
    ) {
        if (method != "GET") {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 405, "Method Not Allowed")
            return
        }
        val q = parseQueryParam(queryString, "q").trim().take(120)
        val result = if (q.isEmpty()) JSONArray() else bridge.searchWeatherCities(q)
        writeJsonResponse(output, 200, "OK", result.toString())
    }

    private fun handleRadioSearch(
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        queryString: String,
        bridge: CompanionBridge,
    ) {
        if (method != "GET") {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 405, "Method Not Allowed")
            return
        }
        val q = parseQueryParam(queryString, "q").trim().take(120)
        val result = if (q.isEmpty()) JSONArray() else bridge.searchRadioStations(q)
        writeJsonResponse(output, 200, "OK", result.toString())
    }

    private fun handlePhotosCollection(
        client: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        bridge: CompanionBridge,
    ) {
        when (method) {
            "GET" -> {
                val dir = bridge.getPhotosDir()
                val arr = JSONArray()
                if (dir != null && dir.isDirectory) {
                    val files = dir.listFiles()
                        ?.filter { it.isFile && PHOTO_NAME_REGEX.matches(it.name) }
                        ?.sortedByDescending { it.lastModified() }
                        ?: emptyList()
                    for (f in files) {
                        arr.put(
                            JSONObject()
                                .put("name", f.name)
                                .put("size", f.length())
                                .put("url", "/api/photos/${f.name}"),
                        )
                    }
                }
                writeJsonResponse(output, 200, "OK", arr.toString())
            }
            "POST" -> {
                val bytes = when (val result = readBody(input, headers, MAX_PHOTO_BODY_BYTES)) {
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
                val ext = detectImageExtension(bytes)
                if (ext == null) {
                    writeJsonResponse(
                        output,
                        400,
                        "Bad Request",
                        JSONObject().put("error", "unsupported_image").toString(),
                    )
                    return
                }
                val dir = bridge.getPhotosDir()
                if (dir == null) {
                    writeJsonResponse(
                        output,
                        503,
                        "Service Unavailable",
                        JSONObject().put("error", "photos_unavailable").toString(),
                    )
                    return
                }
                if (!dir.exists() && !dir.mkdirs()) {
                    writeJsonResponse(
                        output,
                        500,
                        "Internal Server Error",
                        JSONObject().put("error", "storage_error").toString(),
                    )
                    return
                }
                val existingCount = dir.listFiles()
                    ?.count { it.isFile && PHOTO_NAME_REGEX.matches(it.name) }
                    ?: 0
                if (existingCount >= MAX_PHOTOS) {
                    writeJsonResponse(
                        output,
                        409,
                        "Conflict",
                        JSONObject().put("error", "max_photos_reached").toString(),
                    )
                    return
                }
                val randHex = String.format(Locale.US, "%04x", secureRandom.nextInt(0x10000))
                val filename = "photo_${System.currentTimeMillis()}_$randHex.$ext"
                val target = File(dir, filename)
                target.writeBytes(bytes)
                val body = JSONObject()
                    .put("name", filename)
                    .put("size", bytes.size)
                    .put("url", "/api/photos/$filename")
                writeJsonResponse(output, 201, "Created", body.toString())
            }
            else -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 405, "Method Not Allowed")
            }
        }
    }

    private fun handlePhotoItem(
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        rawName: String,
        bridge: CompanionBridge,
    ) {
        if (!PHOTO_NAME_REGEX.matches(rawName)) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 400, "Bad Request")
            return
        }
        val dir = bridge.getPhotosDir()
        if (dir == null || !dir.isDirectory) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 404, "Not Found")
            return
        }
        val target = File(dir, rawName)
        if (target.canonicalFile.parentFile != dir.canonicalFile) {
            drainPending(input, headers["content-length"]?.toIntOrNull())
            writeResponse(output, 400, "Bad Request")
            return
        }
        when (method) {
            "GET" -> {
                if (!target.isFile) {
                    writeResponse(output, 404, "Not Found")
                    return
                }
                if (target.length() > MAX_PHOTO_SERVE_BYTES) {
                    writeResponse(output, 413, "Payload Too Large")
                    return
                }
                val bytes = target.readBytes()
                val contentType = when (rawName.substringAfterLast('.').lowercase(Locale.US)) {
                    "webp" -> "image/webp"
                    "png" -> "image/png"
                    else -> "image/jpeg"
                }
                writeBinaryResponse(output, 200, "OK", contentType, bytes)
            }
            "DELETE" -> {
                if (!target.isFile) {
                    writeResponse(output, 404, "Not Found")
                    return
                }
                if (!target.delete()) {
                    writeJsonResponse(
                        output,
                        500,
                        "Internal Server Error",
                        JSONObject().put("error", "delete_failed").toString(),
                    )
                    return
                }
                writeResponse(output, 204, "No Content")
            }
            else -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 405, "Method Not Allowed")
            }
        }
    }

    private fun handleBackup(
        client: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        method: String,
        headers: Map<String, String>,
        bridge: CompanionBridge,
    ) {
        when (method) {
            "GET" -> {
                val backup = bridge.exportBackupJson()
                writeJsonResponse(
                    output,
                    200,
                    "OK",
                    backup.toString(),
                    extraHeaders = "Content-Disposition: attachment; filename=\"echomuse-backup.json\"\r\n",
                )
            }
            "POST" -> {
                val body = readJsonObjectBody(client, input, output, headers, MAX_BACKUP_BODY_BYTES) ?: return
                val result = bridge.importBackupJson(body)
                writeJsonResponse(output, 200, "OK", result.toString())
            }
            else -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 405, "Method Not Allowed")
            }
        }
    }

    private fun readJsonObjectBody(
        client: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        headers: Map<String, String>,
        maxBytes: Int,
    ): JSONObject? {
        val bodyBytes = when (val result = readBody(input, headers, maxBytes)) {
            is BodyResult.Ok -> result.bytes
            is BodyResult.TooLarge -> {
                drainPending(input, headers["content-length"]?.toIntOrNull())
                writeResponse(output, 413, "Payload Too Large")
                runCatching { client.shutdownOutput() }
                return null
            }
            is BodyResult.LengthRequired -> {
                writeResponse(output, 411, "Length Required")
                return null
            }
            is BodyResult.BadRequest -> {
                writeResponse(output, 400, "Bad Request")
                return null
            }
        }
        val raw = bodyBytes.toString(StandardCharsets.UTF_8).trim()
        if (!raw.startsWith("{")) {
            writeResponse(output, 400, "Bad Request")
            return null
        }
        return JSONObject(raw)
    }

    private fun readHeaders(input: BufferedInputStream, initialBytes: Int): Map<String, String>? {
        val headers = HashMap<String, String>()
        var headerBytes = initialBytes
        while (true) {
            val line = readLineCapped(input, 4096) ?: return null
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) return null
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                if ((name == "content-length" || name == "authorization") && headers.containsKey(name)) {
                    return null
                }
                headers[name] = value
            }
        }
        return headers
    }

    private fun sanitizeConfigJson(src: JSONObject): JSONObject {
        val copy = JSONObject(src.toString())
        if (copy.has("haToken")) {
            if (!copy.has("hasHaToken")) {
                copy.put("hasHaToken", copy.optString("haToken").isNotBlank())
            }
            copy.remove("haToken")
        }
        if (copy.has("metersKey")) {
            if (!copy.has("hasMetersKey")) {
                copy.put("hasMetersKey", copy.optString("metersKey").isNotBlank())
            }
            copy.remove("metersKey")
        }
        return copy
    }

    private fun detectImageExtension(bytes: ByteArray): String? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "jpg"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "webp"
        }
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return "png"
        }
        return null
    }

    private fun parseQueryParam(queryString: String, key: String): String {
        if (queryString.isEmpty()) return ""
        for (pair in queryString.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            if (k == key) {
                val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
                return try {
                    URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                } catch (_: Exception) {
                    rawVal
                }
            }
        }
        return ""
    }

    private sealed class BodyResult {
        class Ok(val bytes: ByteArray) : BodyResult()
        data object TooLarge : BodyResult()
        data object LengthRequired : BodyResult()
        data object BadRequest : BodyResult()
    }

    private fun readBody(input: BufferedInputStream, headers: Map<String, String>, maxBytes: Int): BodyResult {
        val transferEncoding = headers["transfer-encoding"]?.lowercase(Locale.US)
        return if (transferEncoding == "chunked") {
            readChunkedBody(input, maxBytes)
        } else {
            val contentLengthHeader = headers["content-length"]
                ?: return BodyResult.LengthRequired
            val length = contentLengthHeader.toIntOrNull()
            if (length == null || length < 0) return BodyResult.BadRequest
            if (length > maxBytes) return BodyResult.TooLarge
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

    private fun readChunkedBody(input: BufferedInputStream, maxBytes: Int): BodyResult {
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
            if (out.size() + chunkSize > maxBytes) return BodyResult.TooLarge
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

    private fun isAuthorized(authHeader: String?, expectedKey: String, activePin: String?): Boolean {
        if (authHeader == null) return false
        val prefix = "Bearer "
        if (!authHeader.startsWith(prefix, ignoreCase = true)) return false
        val provided = authHeader.substring(prefix.length).trim()
        if (provided.isEmpty()) return false
        val providedBytes = provided.toByteArray(StandardCharsets.UTF_8)
        val keyMatch = expectedKey.isNotEmpty() &&
            MessageDigest.isEqual(providedBytes, expectedKey.toByteArray(StandardCharsets.UTF_8))
        val pinMatch = !activePin.isNullOrEmpty() &&
            MessageDigest.isEqual(providedBytes, activePin.toByteArray(StandardCharsets.UTF_8))
        return keyMatch || pinMatch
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

    private fun writeHtmlResponse(output: OutputStream, html: String) {
        val body = html.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Security-Policy: ").append(CSP_HEADER).append("\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun writeJsonResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        json: String,
        extraHeaders: String = "",
    ) {
        val body = json.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            if (extraHeaders.isNotEmpty()) append(extraHeaders)
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun writeBinaryResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: private, max-age=60\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }
}
