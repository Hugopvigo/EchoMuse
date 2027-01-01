package io.echomuse.app.integrations

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.roundToInt

data class WeatherSnapshot(
    val entityId: String = "",
    val state: String = "",
    val temperature: String = "",
    val unit: String = "°C",
)

data class HaMediaSnapshot(
    val entityId: String = "",
    val state: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val entityPictureUrl: String = "",
    val volumeLevel: Double? = null,
    val durationSec: Double? = null,
    val positionSec: Double? = null,
    val positionUpdatedAtMs: Long = 0L,
    val artwork: Bitmap? = null,
)

data class HaEntityState(
    val entityId: String,
    val friendlyName: String,
    val state: String,
    val brightness: Int? = null,
    val colorTempKelvin: Int? = null,
    val supportsBrightness: Boolean = false,
    val supportsColorTemp: Boolean = false,
    val currentTemperature: Double? = null,
    val targetTemperature: Double? = null,
    val coverPosition: Int? = null,
    val unitOfMeasurement: String = "",
)

class HomeAssistantClient(
    private val scope: CoroutineScope,
    private val configProvider: () -> EchoMuseConfig,
    private val onEvent: (type: String, data: JSONObject) -> Unit,
) {
    companion object {
        const val MAX_ENTITIES_PER_CALL = 20
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 10_000
        private const val WS_CONNECT_TIMEOUT_MS = 10_000
        private const val WS_SO_TIMEOUT_MS = 90_000
        private const val RECONNECT_DELAY_MS = 15_000L
        private const val MAX_HTTP_BODY_BYTES = 4 * 1024 * 1024
        private const val MAX_ERROR_BODY_BYTES = 4 * 1024
        private const val MAX_WS_FRAME_BYTES = 256 * 1024
        private const val MAX_ARTWORK_BYTES = 2 * 1024 * 1024
        private const val MAX_ARTWORK_DIM = 256
        private const val MAX_AUTO_QUICK_ENTITIES = 20
        private const val MAX_DISCOVER_ENTITIES = 250
        private val AUTO_QUICK_DOMAINS = listOf("light", "switch", "scene", "fan", "input_boolean", "script")
        private val DISCOVER_DOMAINS = setOf(
            "light",
            "switch",
            "climate",
            "cover",
            "sensor",
            "binary_sensor",
            "scene",
            "script",
            "fan",
            "weather",
            "media_player",
        )
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private val ENTITY_ID_REGEX = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")
        private val DOMAIN_OR_SERVICE_REGEX = Regex("^[a-z0-9_]{1,80}$")
        private val FORBIDDEN_DATA_KEYS = setOf("target", "area_id", "device_id", "floor_id", "label_id")
        val ALLOWED_SERVICE_DOMAINS: Set<String> = setOf(
            "light",
            "switch",
            "scene",
            "script",
            "climate",
            "cover",
            "fan",
            "media_player",
            "input_boolean",
            "input_number",
            "input_select",
            "input_button",
            "humidifier",
            "vacuum",
            "water_heater",
            "number",
            "select",
            "button",
        )

        private fun isPrivateOrLocalHost(host: String): Boolean {
            val h = host.lowercase().removePrefix("[").removeSuffix("]")
            if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home")) {
                return true
            }
            if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.")) {
                return true
            }
            if (h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")) return true
            val parts = h.split('.')
            if (parts.size == 4) {
                val a = parts[0].toIntOrNull()
                val b = parts[1].toIntOrNull()
                if (a == 172 && b != null && b in 16..31) return true
                if (a == 100 && b != null && b in 64..127) return true
            }
            // Single-label local hostnames (e.g. "homeassistant") without a dot
            if (!h.contains('.') && !h.contains(':')) return true
            return false
        }

        fun validateBaseUrl(url: String): String {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException("Home Assistant URL is empty")
            if (trimmed.contains('?')) throw IllegalArgumentException("Home Assistant URL must not contain a query string")
            if (trimmed.contains('#')) throw IllegalArgumentException("Home Assistant URL must not contain a fragment")
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid Home Assistant URL")
            }
            val scheme = uri.scheme?.lowercase()
                ?: throw IllegalArgumentException("Home Assistant URL must include http:// or https://")
            if (scheme != "http" && scheme != "https") {
                throw IllegalArgumentException("Home Assistant URL scheme must be http or https")
            }
            if (uri.rawUserInfo != null || uri.userInfo != null || uri.rawAuthority?.contains('@') == true) {
                throw IllegalArgumentException("Home Assistant URL must not contain embedded credentials")
            }
            if (uri.rawQuery != null) throw IllegalArgumentException("Home Assistant URL must not contain a query string")
            if (uri.rawFragment != null) throw IllegalArgumentException("Home Assistant URL must not contain a fragment")
            val host = uri.host ?: throw IllegalArgumentException("Home Assistant URL must include a host")
            if (host.isBlank()) throw IllegalArgumentException("Home Assistant URL host is empty")
            if (scheme == "http" && !isPrivateOrLocalHost(host)) {
                throw IllegalArgumentException("Home Assistant HTTP is only allowed for private LAN or .local hosts; use HTTPS for public hosts")
            }
            val port = uri.port
            if (port != -1 && port !in 1..65535) {
                throw IllegalArgumentException("Home Assistant URL port is invalid")
            }
            val cleanHost = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
            val portPart = if (port != -1) ":$port" else ""
            val pathPart = uri.rawPath.orEmpty().trimEnd('/')
            return "$scheme://$cleanHost$portPart$pathPart"
        }

        fun validateEntityId(id: String): String {
            val trimmed = id.trim()
            if (!ENTITY_ID_REGEX.matches(trimmed)) {
                throw IllegalArgumentException("Invalid Home Assistant entity_id")
            }
            return trimmed
        }

        fun validateDomainOrService(v: String): String {
            val trimmed = v.trim()
            if (!DOMAIN_OR_SERVICE_REGEX.matches(trimmed)) {
                throw IllegalArgumentException("Invalid Home Assistant domain or service name")
            }
            return trimmed
        }

        fun validateServiceCall(
            domain: String,
            service: String,
            entityIdsRaw: String,
            data: JSONObject?,
        ): Triple<String, String, List<String>> {
            val validDomain = validateDomainOrService(domain)
            if (validDomain !in ALLOWED_SERVICE_DOMAINS) {
                throw IllegalArgumentException("Home Assistant domain '$validDomain' is not allowed")
            }
            val validService = validateDomainOrService(service)
            val entities = entityIdsRaw
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { validateEntityId(it) }
                .distinct()
            if (entities.isEmpty()) {
                throw IllegalArgumentException("At least one explicit entity_id is required")
            }
            if (entities.size > MAX_ENTITIES_PER_CALL) {
                throw IllegalArgumentException("Too many entities (max $MAX_ENTITIES_PER_CALL)")
            }
            if (data != null) {
                validateDataObject(data)
            }
            return Triple(validDomain, validService, entities)
        }

        private fun validateDataObject(obj: JSONObject) {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val lower = key.lowercase()
                if (lower in FORBIDDEN_DATA_KEYS) {
                    throw IllegalArgumentException("Forbidden wildcard/target field '$key' in service data")
                }
                val value = obj.opt(key)
                if (lower == "entity_id") {
                    validateDataEntityId(value)
                } else if (value is JSONObject) {
                    validateDataObject(value)
                } else if (value is JSONArray) {
                    validateDataArray(value)
                }
            }
        }

        private fun validateDataArray(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is JSONObject -> validateDataObject(item)
                    is JSONArray -> validateDataArray(item)
                }
            }
        }

        private fun validateDataEntityId(value: Any?) {
            when (value) {
                is String -> validateEntityId(value)
                is JSONArray -> {
                    if (value.length() > MAX_ENTITIES_PER_CALL) {
                        throw IllegalArgumentException("Too many entities in data.entity_id (max $MAX_ENTITIES_PER_CALL)")
                    }
                    for (i in 0 until value.length()) {
                        val s = value.opt(i) as? String
                            ?: throw IllegalArgumentException("Invalid entity_id entry in service data")
                        validateEntityId(s)
                    }
                }
                else -> throw IllegalArgumentException("Invalid entity_id value in service data")
            }
        }

        internal fun parseEntityState(obj: JSONObject): HaEntityState? {
            val entityId = obj.optString("entity_id").trim()
            if (entityId.isEmpty()) return null
            val state = obj.optString("state")
            val attrs = obj.optJSONObject("attributes")
            val friendlyName = attrs?.optString("friendly_name").orEmpty().ifBlank { entityId }

            val brightness = optNullableDouble(attrs, "brightness")
                ?.roundToInt()
                ?.coerceIn(0, 255)

            val colorTempKelvin = optNullableDouble(attrs, "color_temp_kelvin")
                ?.takeIf { it > 0.0 }
                ?.roundToInt()
                ?: optNullableDouble(attrs, "color_temp")
                    ?.takeIf { it > 0.0 }
                    ?.let { (1_000_000.0 / it).roundToInt() }

            val colorModes = buildSet {
                val arr = attrs?.optJSONArray("supported_color_modes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val mode = arr.optString(i).trim().lowercase()
                        if (mode.isNotEmpty()) add(mode)
                    }
                }
            }

            val supportsBrightness = brightness != null ||
                colorModes.any { it != "onoff" && it != "unknown" }

            val supportsColorTemp = colorTempKelvin != null ||
                "color_temp" in colorModes ||
                optNullableDouble(attrs, "min_color_temp_kelvin") != null ||
                optNullableDouble(attrs, "min_mireds") != null

            val currentTemperature = optNullableDouble(attrs, "current_temperature")
            val targetTemperature = optNullableDouble(attrs, "temperature")
            val coverPosition = optNullableDouble(attrs, "current_position")
                ?.roundToInt()
                ?.coerceIn(0, 100)
            val unitOfMeasurement = attrs?.optString("unit_of_measurement").orEmpty()

            return HaEntityState(
                entityId = entityId,
                friendlyName = friendlyName,
                state = state,
                brightness = brightness,
                colorTempKelvin = colorTempKelvin,
                supportsBrightness = supportsBrightness,
                supportsColorTemp = supportsColorTemp,
                currentTemperature = currentTemperature,
                targetTemperature = targetTemperature,
                coverPosition = coverPosition,
                unitOfMeasurement = unitOfMeasurement,
            )
        }

        internal fun parseMediaSnapshot(
            baseUrl: String,
            obj: JSONObject,
            existingArtwork: Bitmap? = null,
        ): HaMediaSnapshot {
            val entityId = obj.optString("entity_id").trim()
            val state = obj.optString("state")
            val attrs = obj.optJSONObject("attributes")
            val rawPicture = attrs?.optString("entity_picture").orEmpty().trim()
            val pictureUrl = resolveArtworkRequest(baseUrl, rawPicture)?.first.orEmpty()
            val volume = optNullableDouble(attrs, "volume_level")
            val durationSec = optNullableDouble(attrs, "media_duration")?.takeIf { it >= 0.0 }
            val positionSec = optNullableDouble(attrs, "media_position")?.takeIf { it >= 0.0 }
            val positionUpdatedAtMs = parseIsoTimestampMs(attrs?.optString("media_position_updated_at").orEmpty())
            return HaMediaSnapshot(
                entityId = entityId,
                state = state,
                title = attrs?.optString("media_title").orEmpty(),
                artist = attrs?.optString("media_artist").orEmpty(),
                album = attrs?.optString("media_album_name").orEmpty(),
                entityPictureUrl = pictureUrl,
                volumeLevel = volume,
                durationSec = durationSec,
                positionSec = positionSec,
                positionUpdatedAtMs = positionUpdatedAtMs,
                artwork = existingArtwork,
            )
        }

        /**
         * Resolves an artwork URL from `entity_picture` and decides whether the HA Bearer token
         * may be attached. Relative `/api/...` paths and same-origin URLs receive the Bearer
         * header; external `https://` URLs are allowed WITHOUT the Bearer header; external
         * `http://`, protocol-relative `//`, and credential-bearing URLs are rejected.
         */
        internal fun resolveArtworkRequest(baseUrl: String, rawUrl: String): Pair<String, Boolean>? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("/")) {
                if (trimmed.startsWith("//")) return null
                return (baseUrl.trimEnd('/') + trimmed) to true
            }
            val targetUri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = targetUri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (targetUri.rawUserInfo != null || targetUri.userInfo != null || targetUri.rawAuthority?.contains('@') == true) {
                return null
            }
            val targetHost = targetUri.host?.takeIf { it.isNotBlank() } ?: return null
            val baseUri = runCatching { URI(baseUrl) }.getOrNull()
            val sameOrigin = baseUri != null &&
                baseUri.scheme.equals(scheme, ignoreCase = true) &&
                baseUri.host.equals(targetHost, ignoreCase = true) &&
                effectivePort(baseUri) == effectivePort(targetUri)
            if (sameOrigin) {
                return trimmed to true
            }
            if (scheme == "https") {
                return trimmed to false
            }
            return null
        }

        private fun effectivePort(uri: URI): Int =
            if (uri.port != -1) uri.port else if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80

        private fun optNullableDouble(attrs: JSONObject?, key: String): Double? {
            if (attrs == null || !attrs.has(key) || attrs.isNull(key)) return null
            val v = attrs.optDouble(key)
            return if (v.isNaN() || v.isInfinite()) null else v
        }

        private fun parseIsoTimestampMs(raw: String): Long {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return 0L
            return runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
                .getOrDefault(0L)
        }
    }

    private val _connectedFlow = MutableStateFlow(false)
    val connectedFlow: StateFlow<Boolean> = _connectedFlow.asStateFlow()

    private val _weatherFlow = MutableStateFlow(WeatherSnapshot())
    val weatherFlow: StateFlow<WeatherSnapshot> = _weatherFlow.asStateFlow()

    private val _mediaFlow = MutableStateFlow(HaMediaSnapshot())
    val mediaFlow: StateFlow<HaMediaSnapshot> = _mediaFlow.asStateFlow()

    private val _quickEntitiesFlow = MutableStateFlow<List<HaEntityState>>(emptyList())
    val quickEntitiesFlow: StateFlow<List<HaEntityState>> = _quickEntitiesFlow.asStateFlow()

    private val quickStatesMap = LinkedHashMap<String, HaEntityState>()
    private val stateLock = Any()
    private val artworkLock = Any()
    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private val wsLock = Any()
    private var wsJob: Job? = null
    @Volatile private var activeSocket: Socket? = null
    private val random = SecureRandom()

    suspend fun status(): JSONObject = withContext(Dispatchers.IO) {
        val (baseUrl, token) = requireConfig()
        val (code, body) = httpRequest(baseUrl, token, "GET", "/api/", null)
        if (code !in 200..299) {
            throw IOException("Home Assistant status failed (HTTP $code)")
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        JSONObject()
            .put("ok", true)
            .put("http_status", code)
            .put("message", json?.optString("message").orEmpty())
    }

    suspend fun getStates(entityId: String? = null): JSONObject = withContext(Dispatchers.IO) {
        val (baseUrl, token) = requireConfig()
        val target = entityId?.trim()?.takeIf { it.isNotEmpty() }
        if (target != null) {
            val validId = validateEntityId(target)
            val (code, body) = httpRequest(baseUrl, token, "GET", "/api/states/$validId", null)
            if (code !in 200..299) {
                throw IOException("Home Assistant get state failed (HTTP $code)")
            }
            val obj = JSONObject(body)
            applyStateObject(baseUrl, configProvider(), obj)
            return@withContext obj
        }
        val (code, body) = httpRequest(baseUrl, token, "GET", "/api/states", null)
        if (code !in 200..299) {
            throw IOException("Home Assistant get states failed (HTTP $code)")
        }
        val array = JSONArray(body)
        JSONObject()
            .put("count", array.length())
            .put("states", array)
    }

    suspend fun callService(
        domain: String,
        service: String,
        entityIdsRaw: String,
        data: JSONObject? = null,
    ): JSONObject {
        if (!configProvider().haActionsEnabled) {
            throw SecurityException("Home Assistant actions are disabled in local settings")
        }
        return callServiceInternal(domain, service, entityIdsRaw, data)
    }

    suspend fun toggleLocalEntity(entityId: String): JSONObject {
        val validId = validateEntityId(entityId)
        val domain = validId.substringBefore('.')
        val service = when (domain) {
            "scene", "script" -> "turn_on"
            else -> "toggle"
        }
        val res = callServiceInternal(domain, service, validId, null)
        runCatching { getStates(validId) }
        return res
    }

    suspend fun setLightBrightness(entityId: String, brightnessPct: Int): JSONObject {
        val validId = validateEntityId(entityId)
        if (!validId.startsWith("light.")) {
            throw IllegalArgumentException("Entity must be a light entity")
        }
        val clamped = brightnessPct.coerceIn(0, 100)
        val res = if (clamped == 0) {
            callServiceInternal("light", "turn_off", validId, null)
        } else {
            callServiceInternal("light", "turn_on", validId, JSONObject().put("brightness_pct", clamped))
        }
        runCatching { getStates(validId) }
        return res
    }

    suspend fun setLightColorTemp(entityId: String, kelvin: Int): JSONObject {
        val validId = validateEntityId(entityId)
        if (!validId.startsWith("light.")) {
            throw IllegalArgumentException("Entity must be a light entity")
        }
        val clamped = kelvin.coerceIn(1500, 9000)
        val res = callServiceInternal("light", "turn_on", validId, JSONObject().put("kelvin", clamped))
        runCatching { getStates(validId) }
        return res
    }

    suspend fun setClimateTemperature(entityId: String, temperature: Double): JSONObject {
        val validId = validateEntityId(entityId)
        if (!validId.startsWith("climate.")) {
            throw IllegalArgumentException("Entity must be a climate entity")
        }
        if (temperature.isNaN() || temperature.isInfinite() || temperature !in -50.0..150.0) {
            throw IllegalArgumentException("Invalid climate target temperature")
        }
        val res = callServiceInternal(
            "climate",
            "set_temperature",
            validId,
            JSONObject().put("temperature", temperature),
        )
        runCatching { getStates(validId) }
        return res
    }

    suspend fun controlCover(entityId: String, action: String): JSONObject {
        val validId = validateEntityId(entityId)
        if (!validId.startsWith("cover.")) {
            throw IllegalArgumentException("Entity must be a cover entity")
        }
        val service = when (action.trim().lowercase()) {
            "open_cover", "open" -> "open_cover"
            "stop_cover", "stop" -> "stop_cover"
            "close_cover", "close" -> "close_cover"
            else -> throw IllegalArgumentException("Unsupported cover action: $action")
        }
        val res = callServiceInternal("cover", service, validId, null)
        runCatching { getStates(validId) }
        return res
    }

    suspend fun fetchHomeCoordinates(): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        try {
            val (baseUrl, token) = requireConfig()
            val (code, body) = httpRequest(baseUrl, token, "GET", "/api/config", null)
            if (code !in 200..299) return@withContext null
            val json = JSONObject(body)
            val lat = optNullableDouble(json, "latitude") ?: return@withContext null
            val lon = optNullableDouble(json, "longitude") ?: return@withContext null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@withContext null
            lat to lon
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun discoverEntities(): List<HaEntityState> = withContext(Dispatchers.IO) {
        val (baseUrl, token) = requireConfig()
        val (code, body) = httpRequest(baseUrl, token, "GET", "/api/states", null)
        if (code !in 200..299) {
            throw IOException("Home Assistant discover entities failed (HTTP $code)")
        }
        val array = JSONArray(body)
        val result = ArrayList<HaEntityState>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val parsed = parseEntityState(obj) ?: continue
            val domain = parsed.entityId.substringBefore('.')
            if (domain in DISCOVER_DOMAINS) {
                result.add(parsed)
            }
        }
        result
            .sortedWith(compareBy<HaEntityState> { it.entityId.substringBefore('.') }.thenBy { it.friendlyName.lowercase() })
            .take(MAX_DISCOVER_ENTITIES)
    }

    suspend fun fetchMediaArtwork(baseUrl: String, token: String, rawUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        val (resolvedUrl, sendHaAuth) = resolveArtworkRequest(baseUrl, rawUrl) ?: return@withContext null
        synchronized(artworkLock) {
            val existing = cachedArtworkBitmap
            if (resolvedUrl == cachedArtworkUrl && existing != null && !existing.isRecycled) {
                return@withContext existing
            }
        }

        val conn = try {
            URL(resolvedUrl).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return@withContext null
        }

        val bytes = try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            if (sendHaAuth && token.isNotEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer $token")
            }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext null
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_ARTWORK_BYTES) return@withContext null
            readBytesCapped(conn.inputStream, MAX_ARTWORK_BYTES) ?: return@withContext null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext null
        } finally {
            conn.disconnect()
        }

        val decoded = decodeArtworkBitmap(bytes) ?: return@withContext null
        synchronized(artworkLock) {
            cachedArtworkUrl = resolvedUrl
            cachedArtworkBitmap = decoded
        }
        decoded
    }

    private fun readBytesCapped(stream: InputStream, maxBytes: Int): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    private fun decodeArtworkBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        while ((w / sample) > MAX_ARTWORK_DIM || (h / sample) > MAX_ARTWORK_DIM) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        if (sampled.width <= MAX_ARTWORK_DIM && sampled.height <= MAX_ARTWORK_DIM) {
            return sampled
        }
        val scale = minOf(
            MAX_ARTWORK_DIM.toFloat() / sampled.width.toFloat(),
            MAX_ARTWORK_DIM.toFloat() / sampled.height.toFloat(),
        )
        val targetW = (sampled.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (sampled.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(sampled, targetW, targetH, true)
        if (scaled !== sampled) {
            sampled.recycle()
        }
        return scaled
    }

    internal suspend fun callMediaServiceForConfiguredEntity(
        service: String,
        entityId: String,
        data: JSONObject? = null,
    ): JSONObject {
        val configured = configProvider().haMediaEntity.trim()
        if (configured.isEmpty() || entityId.trim() != configured) {
            throw SecurityException("Entity is not the configured HA media entity")
        }
        return callServiceInternal("media_player", service, entityId, data)
    }

    private suspend fun callServiceInternal(
        domain: String,
        service: String,
        entityIdsRaw: String,
        data: JSONObject?,
    ): JSONObject = withContext(Dispatchers.IO) {
        if (!configProvider().haActionsEnabled) {
            throw SecurityException("Home Assistant actions are disabled in local settings")
        }
        val (baseUrl, token) = requireConfig()
        val (validDomain, validService, entities) = validateServiceCall(domain, service, entityIdsRaw, data)
        val payload = JSONObject()
        if (data != null) {
            val keys = data.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.lowercase() == "entity_id") continue
                payload.put(key, data.opt(key))
            }
        }
        if (entities.size == 1) {
            payload.put("entity_id", entities[0])
        } else {
            payload.put("entity_id", JSONArray(entities))
        }
        val (code, body) = httpRequest(baseUrl, token, "POST", "/api/services/$validDomain/$validService", payload)
        if (code !in 200..299) {
            val snippet = sanitizeText(body, token).take(160)
            throw IOException("Home Assistant service $validDomain.$validService failed (HTTP $code)" +
                if (snippet.isNotBlank()) ": $snippet" else "")
        }
        JSONObject()
            .put("ok", true)
            .put("domain", validDomain)
            .put("service", validService)
            .put("entities", JSONArray(entities))
            .put("http_status", code)
    }

    suspend fun refreshDashboardEntities() = withContext(Dispatchers.IO) {
        val config = configProvider()
        if (config.haUrl.isBlank() || config.haToken.isBlank()) return@withContext
        val baseUrl = try {
            validateBaseUrl(config.haUrl)
        } catch (_: IllegalArgumentException) {
            return@withContext
        }
        val token = config.haToken.trim()

        if (config.haQuickEntities.isEmpty()) {
            // Auto-discover lights, switches, scenes, weather, and media from /api/states
            try {
                val (code, body) = httpRequest(baseUrl, token, "GET", "/api/states", null)
                if (code in 200..299) {
                    val all = JSONArray(body)
                    val discovered = mutableListOf<Pair<Int, HaEntityState>>()
                    var foundWeather = false
                    var fallbackWeather: JSONObject? = null
                    var foundMedia = false
                    var fallbackMedia: JSONObject? = null
                    for (i in 0 until all.length()) {
                        val obj = all.optJSONObject(i) ?: continue
                        val eid = obj.optString("entity_id").trim()
                        val st = obj.optString("state").trim()
                        if (eid.isEmpty()) continue
                        if (eid == config.haWeatherEntity.trim()) {
                            applyStateObject(baseUrl, config, obj)
                            foundWeather = true
                        } else if (fallbackWeather == null && eid.startsWith("weather.") && st != "unavailable") {
                            fallbackWeather = obj
                        }
                        if (eid == config.haMediaEntity.trim() && eid.isNotEmpty()) {
                            applyStateObject(baseUrl, config, obj)
                            foundMedia = true
                        } else if (fallbackMedia == null && eid.startsWith("media_player.") && st == "playing") {
                            fallbackMedia = obj
                        }
                        val domain = eid.substringBefore('.')
                        val rank = AUTO_QUICK_DOMAINS.indexOf(domain)
                        if (rank >= 0 && st != "unavailable" && st != "unknown") {
                            parseEntityState(obj)?.let { parsed ->
                                discovered.add(rank to parsed)
                            }
                        }
                    }
                    if (!foundWeather && fallbackWeather != null) {
                        applyWeatherObject(fallbackWeather)
                    }
                    if (!foundMedia && fallbackMedia != null) {
                        applyMediaObject(baseUrl, fallbackMedia)
                    }
                    val top = discovered
                        .sortedWith(compareBy<Pair<Int, HaEntityState>> { it.first }.thenBy { it.second.friendlyName.lowercase() })
                        .take(MAX_AUTO_QUICK_ENTITIES)
                        .map { it.second }
                    synchronized(stateLock) {
                        quickStatesMap.clear()
                        top.forEach { quickStatesMap[it.entityId] = it }
                        _quickEntitiesFlow.value = top
                    }
                    return@withContext
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall through to individual target refresh below
            }
        }

        val targets = linkedSetOf<String>()
        config.haWeatherEntity.trim().takeIf { it.isNotEmpty() }?.let(targets::add)
        config.haMediaEntity.trim().takeIf { it.isNotEmpty() }?.let(targets::add)
        config.haQuickEntities.forEach { id -> id.trim().takeIf { it.isNotEmpty() }?.let(targets::add) }
        for (rawId in targets) {
            val validId = try {
                validateEntityId(rawId)
            } catch (_: IllegalArgumentException) {
                continue
            }
            try {
                val (code, body) = httpRequest(baseUrl, token, "GET", "/api/states/$validId", null)
                if (code in 200..299) {
                    applyStateObject(baseUrl, config, JSONObject(body))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep last known snapshot for transient entity errors.
            }
        }
    }

    private class AuthInvalidException : IOException("Home Assistant auth_invalid")

    fun start() {
        synchronized(wsLock) {
            if (wsJob?.isActive == true) return
            wsJob = scope.launch(Dispatchers.IO) {
                var backoffMs = 5_000L
                while (isActive) {
                    val config = configProvider()
                    val baseUrl = if (config.haUrl.isNotBlank() && config.haToken.isNotBlank()) {
                        runCatching { validateBaseUrl(config.haUrl) }.getOrNull()
                    } else {
                        null
                    }
                    if (baseUrl == null) {
                        _connectedFlow.value = false
                        delay(RECONNECT_DELAY_MS)
                        continue
                    }
                    try {
                        runWebSocketSession(baseUrl, config.haToken.trim()) {
                            backoffMs = 5_000L
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: AuthInvalidException) {
                        _connectedFlow.value = false
                        break
                    } catch (_: Exception) {
                        // Do not log tokens or raw auth payloads.
                    } finally {
                        _connectedFlow.value = false
                        closeActiveSocket()
                    }
                    if (isActive) {
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2L).coerceAtMost(60_000L)
                    }
                }
            }
        }
    }

    fun stop() {
        synchronized(wsLock) {
            wsJob?.cancel()
            wsJob = null
            closeActiveSocket()
            _connectedFlow.value = false
        }
    }

    private fun closeActiveSocket() {
        val sock = activeSocket
        activeSocket = null
        if (sock != null) {
            runCatching { sock.close() }
        }
    }

    private fun requireConfig(): Pair<String, String> {
        val cfg = configProvider()
        val baseUrl = validateBaseUrl(cfg.haUrl)
        val token = cfg.haToken.trim()
        if (token.isEmpty()) throw IllegalStateException("Home Assistant token is not configured")
        return baseUrl to token
    }

    private fun httpRequest(
        baseUrl: String,
        token: String,
        method: String,
        path: String,
        body: JSONObject?,
    ): Pair<Int, String> {
        val fullUrl = URL(baseUrl + path)
        val conn = fullUrl.openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                throw IOException("Home Assistant HTTP redirect blocked (HTTP $code)")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val limit = if (code in 200..299) MAX_HTTP_BODY_BYTES else MAX_ERROR_BODY_BYTES
            val text = if (stream != null) readStreamCapped(stream, limit) else ""
            return code to sanitizeText(text, token)
        } finally {
            conn.disconnect()
        }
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
        out.toString(StandardCharsets.UTF_8.name())
    }

    private suspend fun runWebSocketSession(
        baseUrl: String,
        token: String,
        onAuthOk: () -> Unit = {},
    ) {
        val uri = URI(baseUrl)
        val secure = uri.scheme.equals("https", ignoreCase = true)
        val host = uri.host ?: throw IOException("Missing host")
        val port = if (uri.port != -1) uri.port else if (secure) 443 else 80
        val wsPath = uri.rawPath.orEmpty().trimEnd('/') + "/api/websocket"

        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(host, port), WS_CONNECT_TIMEOUT_MS)
        val socket: Socket = if (secure) {
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(rawSocket, host, port, true) as SSLSocket
            val params = ssl.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            ssl.sslParameters = params
            ssl.startHandshake()
            ssl
        } else {
            rawSocket
        }
        socket.soTimeout = WS_SO_TIMEOUT_MS
        activeSocket = socket

        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = socket.getOutputStream()
        val writeLock = Any()

        val keyBytes = ByteArray(16)
        random.nextBytes(keyBytes)
        val wsKey = Base64.getEncoder().encodeToString(keyBytes)
        val hostHeader = if (uri.port != -1) "$host:$port" else host
        val request = buildString {
            append("GET ").append(wsPath).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n\r\n")
        }
        synchronized(writeLock) {
            output.write(request.toByteArray(StandardCharsets.ISO_8859_1))
            output.flush()
        }

        verifyUpgradeResponse(input, wsKey)

        var subscribed = false
        var messageBuffer = ByteArrayOutputStream()
        var currentOpcode = -1
        var pingJob: Job? = null
        var nextMsgId = 2

        try {
            while (currentCoroutineContext().isActive && activeSocket === socket) {
                val (fin, opcode, payload) = readWsFrame(input)
                when (opcode) {
                    8 -> { // Close
                        runCatching { synchronized(writeLock) { writeWsFrame(output, 8, ByteArray(0)) } }
                        return
                    }
                    9 -> { // Ping -> Pong
                        synchronized(writeLock) { writeWsFrame(output, 10, payload) }
                    }
                    10 -> Unit // Pong
                    0, 1 -> { // Continuation or Text
                        if (opcode == 1) {
                            currentOpcode = 1
                            messageBuffer = ByteArrayOutputStream()
                        }
                        if (currentOpcode != 1) continue
                        if (messageBuffer.size() + payload.size > MAX_WS_FRAME_BYTES) {
                            throw IOException("WebSocket message exceeded limit")
                        }
                        messageBuffer.write(payload)
                        if (fin) {
                            val text = messageBuffer.toString(StandardCharsets.UTF_8.name())
                            messageBuffer.reset()
                            currentOpcode = -1
                            val msg = runCatching { JSONObject(text) }.getOrNull() ?: continue
                            when (msg.optString("type")) {
                                "auth_required" -> {
                                    val auth = JSONObject()
                                        .put("type", "auth")
                                        .put("access_token", token)
                                    synchronized(writeLock) { writeWsText(output, auth.toString()) }
                                }
                                "auth_ok" -> {
                                    _connectedFlow.value = true
                                    onAuthOk()
                                    if (!subscribed) {
                                        subscribed = true
                                        val sub = JSONObject()
                                            .put("id", 1)
                                            .put("type", "subscribe_events")
                                            .put("event_type", "state_changed")
                                        synchronized(writeLock) { writeWsText(output, sub.toString()) }
                                        scope.launch { refreshDashboardEntities() }
                                    }
                                    if (pingJob == null) {
                                        pingJob = scope.launch(Dispatchers.IO) {
                                            while (isActive && activeSocket === socket) {
                                                delay(30_000L)
                                                val ping = JSONObject()
                                                    .put("id", nextMsgId++)
                                                    .put("type", "ping")
                                                try {
                                                    synchronized(writeLock) { writeWsText(output, ping.toString()) }
                                                } catch (_: Exception) {
                                                    break
                                                }
                                            }
                                        }
                                    }
                                }
                                "auth_invalid" -> {
                                    _connectedFlow.value = false
                                    throw AuthInvalidException()
                                }
                                "event" -> {
                                    handleStateChangedEvent(baseUrl, msg)
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            pingJob?.cancel()
        }
    }

    private fun verifyUpgradeResponse(input: DataInputStream, wsKey: String) {
        val statusLine = readHeaderLine(input) ?: throw EOFException("Closed during WebSocket handshake")
        val parts = statusLine.split(' ')
        if (parts.size < 2 || parts[1] != "101") {
            throw IOException("WebSocket upgrade failed")
        }
        var acceptHeader: String? = null
        var totalBytes = statusLine.length
        while (true) {
            val line = readHeaderLine(input) ?: throw EOFException("Closed during WebSocket headers")
            if (line.isEmpty()) break
            totalBytes += line.length
            if (totalBytes > 8192) throw IOException("WebSocket headers too large")
            val idx = line.indexOf(':')
            if (idx > 0) {
                val name = line.substring(0, idx).trim()
                if (name.equals("Sec-WebSocket-Accept", ignoreCase = true)) {
                    acceptHeader = line.substring(idx + 1).trim()
                }
            }
        }
        val expected = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((wsKey + WS_GUID).toByteArray(StandardCharsets.ISO_8859_1)),
        )
        if (acceptHeader != expected) {
            throw IOException("Invalid Sec-WebSocket-Accept header")
        }
    }

    private fun readHeaderLine(input: DataInputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString(StandardCharsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, StandardCharsets.ISO_8859_1)
            }
            if (out.size() >= 4096) throw IOException("Header line too long")
            out.write(b)
        }
    }

    private fun readWsFrame(input: DataInputStream): Triple<Boolean, Int, ByteArray> {
        val b0 = input.readUnsignedByte()
        val b1 = input.readUnsignedByte()
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            len = input.readUnsignedShort().toLong()
        } else if (len == 127L) {
            len = input.readLong()
        }
        if (len < 0 || len > MAX_WS_FRAME_BYTES) {
            throw IOException("WebSocket frame length out of bounds")
        }
        val mask = if (masked) ByteArray(4).also { input.readFully(it) } else null
        val payload = ByteArray(len.toInt())
        input.readFully(payload)
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
        }
        return Triple(fin, opcode, payload)
    }

    @Synchronized
    private fun writeWsText(output: OutputStream, text: String) {
        writeWsFrame(output, 1, text.toByteArray(StandardCharsets.UTF_8))
    }

    @Synchronized
    private fun writeWsFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        val header = ByteArrayOutputStream()
        header.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> header.write(0x80 or len)
            len <= 65535 -> {
                header.write(0x80 or 126)
                header.write((len ushr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                val longLen = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((longLen ushr shift) and 0xFF).toInt())
                }
            }
        }
        val mask = ByteArray(4)
        random.nextBytes(mask)
        header.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) {
            masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        output.write(header.toByteArray())
        output.write(masked)
        output.flush()
    }

    private fun handleStateChangedEvent(baseUrl: String, message: JSONObject) {
        val data = message.optJSONObject("event")?.optJSONObject("data") ?: return
        val entityId = data.optString("entity_id").trim()
        if (entityId.isEmpty()) return
        val newState = data.optJSONObject("new_state") ?: return
        val oldState = data.optJSONObject("old_state")
        val config = configProvider()
        applyStateObject(baseUrl, config, newState)
        if (config.haEventsEnabled && entityId in config.haWatchedEntities) {
            val attrs = newState.optJSONObject("attributes")
            val eventPayload = JSONObject()
                .put("entity_id", entityId)
                .put("state", newState.optString("state"))
                .put("old_state", oldState?.optString("state").orEmpty())
                .put("friendly_name", attrs?.optString("friendly_name").orEmpty())
            onEvent("home.state", eventPayload)
        }
    }

    private fun applyStateObject(baseUrl: String, config: EchoMuseConfig, obj: JSONObject) {
        val entityId = obj.optString("entity_id").trim()
        if (entityId.isEmpty()) return
        val state = obj.optString("state")
        val attrs = obj.optJSONObject("attributes")

        if (entityId == config.haWeatherEntity.trim() && entityId.isNotEmpty()) {
            applyWeatherObject(obj)
        }

        if (entityId == config.haMediaEntity.trim() && entityId.isNotEmpty()) {
            applyMediaObject(baseUrl, obj)
        }

        val inExplicitList = entityId in config.haQuickEntities
        val inAutoList = config.haQuickEntities.isEmpty() && synchronized(stateLock) { entityId in quickStatesMap }
        if (inExplicitList || inAutoList) {
            val parsed = parseEntityState(obj) ?: return
            synchronized(stateLock) {
                quickStatesMap[entityId] = parsed
                val ordered = if (config.haQuickEntities.isNotEmpty()) {
                    config.haQuickEntities.mapNotNull { quickStatesMap[it] }
                } else {
                    quickStatesMap.values.toList()
                }
                _quickEntitiesFlow.value = ordered
            }
        }
    }

    private fun applyWeatherObject(obj: JSONObject) {
        val entityId = obj.optString("entity_id").trim()
        val state = obj.optString("state")
        val attrs = obj.optJSONObject("attributes")
        val temp = attrs?.opt("temperature")?.toString().orEmpty()
        val unit = attrs?.optString("temperature_unit").orEmpty().ifBlank { "°C" }
        _weatherFlow.value = WeatherSnapshot(
            entityId = entityId,
            state = state,
            temperature = temp,
            unit = unit,
        )
    }

    private fun applyMediaObject(baseUrl: String, obj: JSONObject) {
        val rawPicture = obj.optJSONObject("attributes")?.optString("entity_picture").orEmpty().trim()
        val resolvedUrl = resolveArtworkRequest(baseUrl, rawPicture)?.first.orEmpty()
        val existingArtwork = synchronized(artworkLock) {
            val bmp = cachedArtworkBitmap
            if (resolvedUrl.isNotEmpty() && resolvedUrl == cachedArtworkUrl && bmp != null && !bmp.isRecycled) {
                bmp
            } else {
                null
            }
        }
        val snapshot = parseMediaSnapshot(baseUrl, obj, existingArtwork)
        _mediaFlow.value = snapshot

        if (resolvedUrl.isEmpty()) {
            synchronized(artworkLock) {
                cachedArtworkUrl = null
                cachedArtworkBitmap = null
            }
        } else if (existingArtwork == null) {
            val token = configProvider().haToken.trim()
            scope.launch(Dispatchers.IO) {
                val bmp = fetchMediaArtwork(baseUrl, token, rawPicture) ?: return@launch
                val current = _mediaFlow.value
                if (current.entityPictureUrl == resolvedUrl && !bmp.isRecycled) {
                    _mediaFlow.value = current.copy(artwork = bmp)
                }
            }
        }
    }

    private fun sanitizeText(text: String, token: String): String =
        if (token.isNotEmpty() && text.contains(token)) text.replace(token, "[redacted]") else text
}
