package io.echomuse.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

data class RadioStation(
    val name: String,
    val url: String,
    val country: String = "",
    val favicon: String = "",
)

data class RadioState(
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val stationName: String = "",
    val streamUrl: String = "",
    val error: String = "",
)

object RadioStreamPlayer {
    private const val RADIO_BROWSER_ENDPOINT = "https://de1.api.radio-browser.info/json/stations/byname/"
    private const val HTTP_TIMEOUT_MS = 5_000
    private const val MAX_RESPONSE_BYTES = 256 * 1024
    private const val DUCK_VOLUME = 0.2f
    private const val FULL_VOLUME = 1.0f

    private val lock = Any()
    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()

    private val mediaAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }

    private var player: MediaPlayer? = null
    private var prepared = false
    private var pausedForVoice = false
    private var hasAudioFocus = false
    private var ducked = false
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(lock) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasAudioFocus = false
                    stopLocked()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    hasAudioFocus = false
                    val mp = player
                    if (mp != null) {
                        if (prepared && safeIsPlaying(mp)) {
                            try {
                                mp.pause()
                            } catch (_: IllegalStateException) {
                            }
                            _state.value = _state.value.copy(playing = false, buffering = false)
                        } else if (!prepared) {
                            pausedForVoice = true
                            _state.value = _state.value.copy(playing = false, buffering = false)
                        }
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    applyVolumeLocked(DUCK_VOLUME)
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    applyVolumeLocked(if (ducked) DUCK_VOLUME else FULL_VOLUME)
                    if (!pausedForVoice) {
                        val mp = player
                        if (mp != null && prepared && !safeIsPlaying(mp)) {
                            try {
                                mp.start()
                                _state.value = _state.value.copy(playing = true, buffering = false, error = "")
                            } catch (_: IllegalStateException) {
                            }
                        }
                    }
                }
            }
        }
    }

    fun play(context: Context, url: String, name: String = "") {
        val cleanUrl = url.trim()
        if (!isValidStreamUrl(cleanUrl)) {
            synchronized(lock) {
                stopLocked()
                _state.value = RadioState(
                    stationName = name.trim(),
                    streamUrl = cleanUrl,
                    error = "Invalid stream URL (http/https required)",
                )
            }
            return
        }

        val appContext = context.applicationContext
        val stationName = name.trim().ifEmpty { cleanUrl }

        synchronized(lock) {
            // Keep existing AudioFocus and state while switching stations so background apps
            // (like Spotify) do not receive AUDIOFOCUS_GAIN and hijack playback mid-switch.
            stopLocked(keepFocus = true, keepState = true)
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager = manager
            if (manager != null && (focusRequest == null || !hasAudioFocus)) {
                val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(mediaAttributes)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                    .also { focusRequest = it }
                val result = manager.requestAudioFocus(request)
                if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    hasAudioFocus = false
                    _state.value = RadioState(
                        stationName = stationName,
                        streamUrl = cleanUrl,
                        error = "Audio focus denied",
                    )
                    abandonFocusLocked()
                    return
                }
                hasAudioFocus = true
            }

            _state.value = RadioState(
                playing = false,
                buffering = true,
                stationName = stationName,
                streamUrl = cleanUrl,
                error = "",
            )

            var created: MediaPlayer? = null
            try {
                val mp = MediaPlayer().apply {
                    created = this
                    setAudioAttributes(mediaAttributes)
                    setVolume(
                        if (ducked) DUCK_VOLUME else FULL_VOLUME,
                        if (ducked) DUCK_VOLUME else FULL_VOLUME,
                    )
                    setDataSource(cleanUrl)
                    setOnPreparedListener { readyPlayer ->
                        synchronized(lock) {
                            if (player !== readyPlayer) return@synchronized
                            prepared = true
                            if (pausedForVoice) {
                                _state.value = _state.value.copy(playing = false, buffering = false)
                                return@synchronized
                            }
                            try {
                                readyPlayer.start()
                                _state.value = _state.value.copy(playing = true, buffering = false, error = "")
                            } catch (e: Exception) {
                                _state.value = _state.value.copy(
                                    playing = false,
                                    buffering = false,
                                    error = e.message ?: "Failed to start playback",
                                )
                                stopLocked(keepError = true)
                            }
                        }
                    }
                    setOnInfoListener { infoPlayer, what, _ ->
                        synchronized(lock) {
                            if (player !== infoPlayer) return@synchronized false
                            when (what) {
                                MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                                    _state.value = _state.value.copy(buffering = true)
                                    true
                                }
                                MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                                    _state.value = _state.value.copy(buffering = false)
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    setOnCompletionListener { donePlayer ->
                        synchronized(lock) {
                            if (player !== donePlayer) return@synchronized
                            stopLocked()
                        }
                    }
                    setOnErrorListener { errorPlayer, what, extra ->
                        synchronized(lock) {
                            if (player !== errorPlayer) return@synchronized true
                            _state.value = _state.value.copy(
                                playing = false,
                                buffering = false,
                                error = "Playback error ($what/$extra)",
                            )
                            stopLocked(keepError = true)
                            true
                        }
                    }
                }
                player = mp
                prepared = false
                pausedForVoice = false
                mp.prepareAsync()
            } catch (e: Exception) {
                if (created != null && player !== created) {
                    try {
                        created?.release()
                    } catch (_: Exception) {
                    }
                }
                _state.value = RadioState(
                    playing = false,
                    buffering = false,
                    stationName = stationName,
                    streamUrl = cleanUrl,
                    error = e.message ?: "Failed to open stream",
                )
                stopLocked(keepError = true)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    fun pauseForVoice() {
        synchronized(lock) {
            val mp = player ?: return
            pausedForVoice = true
            if (prepared && safeIsPlaying(mp)) {
                try {
                    mp.pause()
                } catch (_: IllegalStateException) {
                }
            }
            _state.value = _state.value.copy(playing = false, buffering = false)
        }
    }

    fun resumeAfterVoice() {
        synchronized(lock) {
            if (!pausedForVoice) return
            pausedForVoice = false
            val mp = player ?: return
            val manager = audioManager
            val req = focusRequest
            if (manager != null && req != null) {
                val result = manager.requestAudioFocus(req)
                if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    hasAudioFocus = false
                    return
                }
                hasAudioFocus = true
            }
            if (!prepared) return
            try {
                applyVolumeLocked(if (ducked) DUCK_VOLUME else FULL_VOLUME)
                mp.start()
                _state.value = _state.value.copy(playing = true, buffering = false, error = "")
            } catch (_: IllegalStateException) {
            }
        }
    }

    fun setDucking(duck: Boolean) {
        synchronized(lock) {
            ducked = duck
            applyVolumeLocked(if (duck) DUCK_VOLUME else FULL_VOLUME)
        }
    }

    suspend fun searchRadioBrowser(query: String, limit: Int = 5): List<RadioStation> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()
        val safeLimit = limit.coerceIn(1, 20)

        return withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val encoded = URLEncoder.encode(trimmedQuery, "UTF-8").replace("+", "%20")
                val endpoint = "$RADIO_BROWSER_ENDPOINT$encoded?limit=$safeLimit&order=votes&reverse=true&hidebroken=true"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = HTTP_TIMEOUT_MS
                    readTimeout = HTTP_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "EchoMuse/0.2.0")
                }

                if (connection.responseCode !in 200..299) {
                    return@withContext emptyList()
                }

                val body = readCappedUtf8(connection, MAX_RESPONSE_BYTES) ?: return@withContext emptyList()
                parseStations(body, safeLimit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            } finally {
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun parseStations(jsonBody: String, limit: Int): List<RadioStation> {
        val array = JSONArray(jsonBody)
        val result = ArrayList<RadioStation>(minOf(array.length(), limit))
        for (i in 0 until array.length()) {
            if (result.size >= limit) break
            val item = array.optJSONObject(i) ?: continue
            val resolved = item.optString("url_resolved", "").trim()
            val fallback = item.optString("url", "").trim()
            val url = if (isValidStreamUrl(resolved)) resolved else fallback
            if (!isValidStreamUrl(url)) continue

            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue
            val country = item.optString("country", "").trim()
            val rawFavicon = item.optString("favicon", "").trim()
            val favicon = if (isValidStreamUrl(rawFavicon)) rawFavicon else ""
            result.add(RadioStation(name = name, url = url, country = country, favicon = favicon))
        }
        return result
    }

    private fun readCappedUtf8(connection: HttpURLConnection, maxBytes: Int): String? {
        connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    private fun isValidStreamUrl(raw: String): Boolean {
        if (raw.isEmpty()) return false
        val lower = raw.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        return try {
            val uri = URI(raw)
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun applyVolumeLocked(volume: Float) {
        val mp = player ?: return
        try {
            mp.setVolume(volume, volume)
        } catch (_: IllegalStateException) {
        }
    }

    private fun safeIsPlaying(mp: MediaPlayer): Boolean {
        return try {
            mp.isPlaying
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun stopLocked(
        keepError: Boolean = false,
        keepFocus: Boolean = false,
        keepState: Boolean = false,
    ) {
        val mp = player
        player = null
        prepared = false
        pausedForVoice = false
        if (mp != null) {
            try {
                mp.stop()
            } catch (_: RuntimeException) {
            }
            try {
                mp.reset()
            } catch (_: RuntimeException) {
            }
            try {
                mp.release()
            } catch (_: RuntimeException) {
            }
        }
        if (!keepFocus) {
            abandonFocusLocked()
        }
        if (!keepError && !keepState) {
            _state.value = RadioState()
        }
    }

    private fun abandonFocusLocked() {
        val manager = audioManager
        val req = focusRequest
        focusRequest = null
        hasAudioFocus = false
        if (manager != null && req != null) {
            try {
                manager.abandonAudioFocusRequest(req)
            } catch (_: RuntimeException) {
            }
        }
    }
}
