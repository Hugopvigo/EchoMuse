package io.echomuse.app.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

data class BtQueueEntry(
    val queueId: Long,
    val title: String,
    val artist: String,
)

data class BtMusicState(
    val connected: Boolean = false,
    val deviceName: String = "",
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val positionUpdatedAtElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val queue: List<BtQueueEntry> = emptyList(),
)

/**
 * Pure Kotlin Bluetooth A2DP Sink + AVRCP Controller client.
 *
 * Binds directly to AOSP's `BluetoothMediaBrowserService` via [MediaBrowser] + [MediaController]
 * (no NotificationListenerService required) and degrades gracefully on devices without the service.
 */
class BluetoothMusic {
    companion object {
        private val AVRCP_SERVICE_COMPONENT = ComponentName(
            "com.android.bluetooth",
            "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService",
        )
        private const val MAX_ARTWORK_PX = 256
        private const val IPHONE_PREVIOUS_THRESHOLD_MS = 3_000L
        private const val DOUBLE_PREVIOUS_DELAY_MS = 180L
        private const val RECONNECT_DELAY_MS = 10_000L
        private const val MAX_RECONNECT_DELAY_MS = 120_000L
    }

    private val _state = MutableStateFlow(BtMusicState())
    val state: StateFlow<BtMusicState> = _state.asStateFlow()

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "EchoMuse-BtArtwork").apply { isDaemon = true }
    }
    private var appContext: Context? = null
    private var mediaBrowser: MediaBrowser? = null
    private var controller: MediaController? = null
    private var subscribedRoot: String? = null
    private var discoveredDeviceName: String = ""
    @Volatile private var lastArtworkKey: String = ""
    private var reconnectDelayMs: Long = RECONNECT_DELAY_MS
    private var started = false
    private val playClock = PlayClock()

    private val doublePreviousRunnable = Runnable {
        runCatching { controller?.transportControls?.skipToPrevious() }
    }

    private val reconnectRunnable = Runnable {
        if (!started) return@Runnable
        connectBrowser()
    }

    private val rootSubscriptionCallback = object : MediaBrowser.SubscriptionCallback() {
        override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
            val firstTitle = children.firstOrNull()?.description?.title?.toString()?.trim().orEmpty()
            if (firstTitle.isNotEmpty() && firstTitle != discoveredDeviceName) {
                discoveredDeviceName = firstTitle
                publishState(updateArtwork = false)
            }
        }
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishState(updateArtwork = false)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishState(updateArtwork = true)
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            publishState(updateArtwork = false)
        }

        override fun onSessionDestroyed() {
            detachController()
            clearStateAndArtwork()
            scheduleReconnect()
        }
    }

    private val connectionCallback = object : MediaBrowser.ConnectionCallback() {
        override fun onConnected() {
            if (!started) return
            reconnectDelayMs = RECONNECT_DELAY_MS
            val browser = mediaBrowser ?: return
            val ctx = appContext ?: return
            val token = runCatching { browser.sessionToken }.getOrNull()
            if (token == null) {
                detachController()
                disconnectBrowser()
                scheduleReconnect()
                return
            }
            detachController()
            val mc = runCatching { MediaController(ctx, token) }.getOrNull()
            if (mc == null) {
                disconnectBrowser()
                scheduleReconnect()
                return
            }
            controller = mc
            runCatching { mc.registerCallback(controllerCallback, mainHandler) }

            val root = runCatching { browser.root }.getOrNull()
            if (!root.isNullOrBlank()) {
                subscribedRoot = root
                runCatching { browser.subscribe(root, rootSubscriptionCallback) }
            }
            publishState(updateArtwork = true)
        }

        override fun onConnectionSuspended() {
            detachController()
            clearStateAndArtwork()
            scheduleReconnect()
        }

        override fun onConnectionFailed() {
            detachController()
            disconnectBrowser()
            clearStateAndArtwork()
            scheduleReconnect()
        }
    }

    fun start(context: Context) {
        if (started) return
        appContext = context.applicationContext
        reconnectDelayMs = RECONNECT_DELAY_MS
        started = true
        runOnMain { connectBrowser() }
    }

    fun stop() {
        if (!started) return
        started = false
        runOnMain {
            mainHandler.removeCallbacks(doublePreviousRunnable)
            mainHandler.removeCallbacks(reconnectRunnable)
            detachController()
            disconnectBrowser()
            discoveredDeviceName = ""
            clearStateAndArtwork()
            appContext = null
        }
    }

    fun play(): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        return runCatching { controls.play() }.isSuccess
    }

    fun pause(): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        return runCatching { controls.pause() }.isSuccess
    }

    fun toggle(): Boolean = if (_state.value.playing) pause() else play()

    fun next(): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        return runCatching { controls.skipToNext() }.isSuccess
    }

    /**
     * Skips to previous track. When elapsed track position exceeds 3 seconds, sends a second
     * skip-to-previous after a short delay to work around iOS AVRCP behavior that restarts the
     * current track on the first press.
     */
    fun previous(): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        val posMs = interpolatedPositionMs(SystemClock.elapsedRealtime())
        val ok = runCatching { controls.skipToPrevious() }.isSuccess
        if (ok && posMs > IPHONE_PREVIOUS_THRESHOLD_MS) {
            mainHandler.postDelayed(doublePreviousRunnable, DOUBLE_PREVIOUS_DELAY_MS)
        }
        return ok
    }

    fun restart(): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        return runCatching { controls.seekTo(0L) }.isSuccess
    }

    fun playQueueItem(queueId: Long): Boolean {
        cancelPendingDoublePrevious()
        val controls = controller?.transportControls ?: return false
        return runCatching { controls.skipToQueueItem(queueId) }.isSuccess
    }

    fun interpolatedPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val current = _state.value
        if (!current.connected) return 0L
        val base = current.positionMs.coerceAtLeast(0L)
        val raw = if (!current.playing || current.positionUpdatedAtElapsedMs <= 0L) {
            base
        } else {
            val delta = (nowElapsedMs - current.positionUpdatedAtElapsedMs).coerceAtLeast(0L)
            base + delta
        }
        return if (current.durationMs > 0L) raw.coerceIn(0L, current.durationMs) else raw.coerceAtLeast(0L)
    }

    private fun connectBrowser() {
        if (!started) return
        val ctx = appContext ?: return
        disconnectBrowser()
        try {
            val browser = MediaBrowser(ctx, AVRCP_SERVICE_COMPONENT, connectionCallback, null)
            mediaBrowser = browser
            browser.connect()
        } catch (_: Throwable) {
            mediaBrowser = null
            clearStateAndArtwork()
            scheduleReconnect()
        }
    }

    private fun disconnectBrowser() {
        val browser = mediaBrowser ?: return
        subscribedRoot?.let { root ->
            runCatching { browser.unsubscribe(root, rootSubscriptionCallback) }
        }
        subscribedRoot = null
        runCatching {
            if (browser.isConnected) browser.disconnect()
        }
        mediaBrowser = null
    }

    private fun detachController() {
        controller?.let { mc ->
            runCatching { mc.unregisterCallback(controllerCallback) }
        }
        controller = null
    }

    private fun scheduleReconnect() {
        if (!started) return
        mainHandler.removeCallbacks(reconnectRunnable)
        val delayMs = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS)
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun cancelPendingDoublePrevious() {
        mainHandler.removeCallbacks(doublePreviousRunnable)
    }

    private fun clearStateAndArtwork() {
        lastArtworkKey = ""
        playClock.reset()
        _state.value = BtMusicState()
        replaceArtwork(null)
    }

    private fun publishState(updateArtwork: Boolean) {
        val mc = controller
        if (mc == null) {
            clearStateAndArtwork()
            return
        }
        val metadata = runCatching { mc.metadata }.getOrNull()
        val playback = runCatching { mc.playbackState }.getOrNull()
        val rawQueue = runCatching { mc.queue }.getOrNull().orEmpty()

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val durationMs = (metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)

        val pbState = playback?.state ?: PlaybackState.STATE_NONE
        val isFast = pbState == PlaybackState.STATE_FAST_FORWARDING
        val isPlaying = pbState == PlaybackState.STATE_PLAYING || isFast
        val rawPositionMs = (playback?.position ?: 0L).coerceAtLeast(0L)
        val rawUpdatedAt = playback?.lastPositionUpdateTime ?: 0L
        val updatedAtElapsedMs = if (rawUpdatedAt > 0L) rawUpdatedAt else SystemClock.elapsedRealtime()
        val rawSpeed = (playback?.playbackSpeed ?: 1f).takeIf { it > 0f } ?: 1f
        val reading = if (isPlaying) {
            playClock.report(rawPositionMs, updatedAtElapsedMs, rawSpeed, isFast)
        } else {
            PlayClock.Reading(rawPositionMs, updatedAtElapsedMs, 0f)
        }

        val queueEntries = rawQueue.map { item ->
            val desc = item.description
            BtQueueEntry(
                queueId = item.queueId,
                title = desc.title?.toString()?.trim().orEmpty(),
                artist = desc.subtitle?.toString()?.trim().orEmpty(),
            )
        }

        val connected = pbState != PlaybackState.STATE_NONE ||
            title.isNotEmpty() ||
            artist.isNotEmpty() ||
            discoveredDeviceName.isNotEmpty() ||
            queueEntries.isNotEmpty()

        _state.value = BtMusicState(
            connected = connected,
            deviceName = discoveredDeviceName,
            playing = isPlaying,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            positionMs = reading.positionMs,
            positionUpdatedAtElapsedMs = reading.at,
            playbackSpeed = reading.speed,
            queue = queueEntries,
        )

        if (updateArtwork) {
            val artKey = "$title|$artist|$album"
            if (artKey != lastArtworkKey) {
                lastArtworkKey = artKey
                if (metadata == null) {
                    replaceArtwork(null)
                } else {
                    artworkExecutor.execute {
                        val newBitmap = decodeMetadataArtwork(metadata)
                        runOnMain {
                            if (started && lastArtworkKey == artKey) {
                                replaceArtwork(newBitmap)
                            } else if (newBitmap != null && !newBitmap.isRecycled) {
                                newBitmap.recycle()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun decodeMetadataArtwork(metadata: MediaMetadata?): Bitmap? {
        if (metadata == null) return null
        val embedded = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (embedded != null && !embedded.isRecycled) {
            return downsampleToOwnedRgb565(embedded)
        }
        val uriString = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            ?: return null
        return decodeUriArtwork(uriString)
    }

    private fun decodeUriArtwork(uriString: String): Bitmap? {
        val ctx = appContext ?: return null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "content" && scheme != "file") return null
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sampleSize = 1
            while ((srcW / sampleSize) > MAX_ARTWORK_PX * 2 || (srcH / sampleSize) > MAX_ARTWORK_PX * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            if (decoded.width <= MAX_ARTWORK_PX &&
                decoded.height <= MAX_ARTWORK_PX &&
                decoded.config == Bitmap.Config.RGB_565
            ) {
                decoded
            } else {
                val scaled = downsampleToOwnedRgb565(decoded)
                if (scaled !== decoded && !decoded.isRecycled) {
                    decoded.recycle()
                }
                scaled
            }
        }.getOrNull()
    }

    private fun downsampleToOwnedRgb565(source: Bitmap): Bitmap? {
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 0 || srcH <= 0) return null
        val scale = minOf(
            MAX_ARTWORK_PX.toFloat() / srcW.toFloat(),
            MAX_ARTWORK_PX.toFloat() / srcH.toFloat(),
            1f,
        )
        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)
        val target = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.RGB_565)
        val canvas = Canvas(target)
        canvas.drawBitmap(source, null, Rect(0, 0, dstW, dstH), null)
        return target
    }

    private fun replaceArtwork(next: Bitmap?) {
        _artwork.value = next
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
