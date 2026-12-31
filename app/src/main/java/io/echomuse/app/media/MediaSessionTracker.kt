package io.echomuse.app.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import io.echomuse.app.service.MediaAccessService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocalMediaState(
    val active: Boolean = false,
    val playing: Boolean = false,
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artwork: Bitmap? = null,
)

class MediaSessionTracker {
    companion object {
        private const val MAX_ARTWORK_PX = 256
    }

    private val _stateFlow = MutableStateFlow(LocalMediaState())
    val stateFlow: StateFlow<LocalMediaState> = _stateFlow.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    private var component: ComponentName? = null
    private var activeController: MediaController? = null
    private var started = false

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        attachToBestController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishCurrent()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishCurrent()
        }

        override fun onSessionDestroyed() {
            detachController()
            refreshSessions()
        }
    }

    fun start(context: Context) {
        if (started) return
        val appContext = context.applicationContext
        val sessionManager = appContext.getSystemService(MediaSessionManager::class.java) ?: return
        val listenerComponent = ComponentName(appContext, MediaAccessService::class.java)
        manager = sessionManager
        component = listenerComponent
        started = true
        try {
            sessionManager.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
            attachToBestController(sessionManager.getActiveSessions(listenerComponent))
        } catch (_: SecurityException) {
            _stateFlow.value = LocalMediaState()
        }
    }

    fun stop() {
        if (!started) return
        started = false
        detachController()
        runCatching { manager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
        manager = null
        component = null
        _stateFlow.value = LocalMediaState()
    }

    fun sendAction(action: String): Boolean {
        val controller = activeController ?: run {
            refreshSessions()
            activeController
        } ?: return false
        return sendActionToController(controller, action)
    }

    fun togglePackage(packages: Set<String>): Boolean {
        val mgr = manager ?: return false
        val comp = component ?: return false
        val controllers = try {
            mgr.getActiveSessions(comp)
        } catch (_: SecurityException) {
            return false
        }
        val target = controllers.firstOrNull {
            it.packageName in packages && it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull {
            it.packageName in packages
        } ?: return false
        return sendActionToController(target, "toggle")
    }

    private fun sendActionToController(controller: MediaController, action: String): Boolean {
        val controls = controller.transportControls
        val playbackState = controller.playbackState?.state
        when (action.trim().lowercase()) {
            "play" -> controls.play()
            "pause" -> controls.pause()
            "toggle" -> {
                if (playbackState == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            }
            "next" -> controls.skipToNext()
            "previous" -> controls.skipToPrevious()
            "stop" -> controls.stop()
            else -> return false
        }
        return true
    }

    private fun refreshSessions() {
        val mgr = manager ?: return
        val comp = component ?: return
        try {
            attachToBestController(mgr.getActiveSessions(comp))
        } catch (_: SecurityException) {
            detachController()
            _stateFlow.value = LocalMediaState()
        }
    }

    private fun attachToBestController(controllers: List<MediaController>) {
        val preferred = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull()

        if (preferred?.sessionToken != activeController?.sessionToken) {
            detachController()
            activeController = preferred
            preferred?.registerCallback(controllerCallback, mainHandler)
        }
        publishCurrent()
    }

    private fun detachController() {
        activeController?.let { controller ->
            runCatching { controller.unregisterCallback(controllerCallback) }
        }
        activeController = null
    }

    private fun publishCurrent() {
        val controller = activeController
        if (controller == null) {
            _stateFlow.value = LocalMediaState()
            return
        }
        val metadata = controller.metadata
        val state = controller.playbackState
        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val compactArt = rawArt?.let(::downsampleArtwork)
        _stateFlow.value = LocalMediaState(
            active = true,
            playing = state?.state == PlaybackState.STATE_PLAYING,
            packageName = controller.packageName.orEmpty(),
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            artwork = compactArt,
        )
    }

    private fun downsampleArtwork(source: Bitmap): Bitmap {
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 0 || srcH <= 0) return source
        val scale = minOf(
            MAX_ARTWORK_PX.toFloat() / srcW.toFloat(),
            MAX_ARTWORK_PX.toFloat() / srcH.toFloat(),
            1f,
        )
        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)
        if (dstW == srcW && dstH == srcH && source.config == Bitmap.Config.RGB_565) {
            return source
        }
        val target = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.RGB_565)
        val canvas = Canvas(target)
        canvas.drawBitmap(source, null, Rect(0, 0, dstW, dstH), null)
        return target
    }
}
