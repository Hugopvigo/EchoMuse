package io.echomuse.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import io.echomuse.app.service.RoomBackground
import io.echomuse.app.service.SceneKind
import java.io.File

/**
 * Renders Muse's animated room scene (looping MP4 video or image) plus state loops
 * (connect, listen, think, speak, sleep) and one-shot action clips using a single
 * MediaPlayer decoder (safe for 1 GB RAM Echo Show 5).
 */
class MuseRoomView(context: Context) : FrameLayout(context) {
    private val texture = TextureView(context)
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = View.GONE
    }
    private val freeze = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        visibility = View.GONE
    }

    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var playerFile: File? = null
    private var started = false
    private var preparingSince = 0L
    private var lastPos = -1
    private var stuckTicks = 0
    private var active = true

    private var scene: RoomBackground = RoomBackground()
    private var stateLoop: File? = null
    private var oneShotAction: File? = null
    private var videoW = 0
    private var videoH = 0
    private var currentBitmap: Bitmap? = null

    val hasScene: Boolean get() = scene.file != null
    val lookKey: Any? get() = if (player != null) null else scene.file?.let { it.absolutePath to scene.stamp }

    private val watchdog = object : Runnable {
        override fun run() {
            postDelayed(this, WATCH_MS)
            if (!active) {
                lastPos = -1
                stuckTicks = 0
                return
            }
            val p = player ?: return
            val now = SystemClock.uptimeMillis()
            if (!started) {
                if (now - preparingSince > 15_000L) {
                    Log.w(TAG, "Room clip prepare stalled; restarting")
                    stopPlayer()
                    refresh()
                }
                return
            }
            val pos = runCatching { if (p.isPlaying) p.currentPosition else -2 }.getOrDefault(-2)
            if (pos == -2 || pos == lastPos) stuckTicks++ else stuckTicks = 0
            lastPos = pos
            if (stuckTicks >= 2) {
                Log.w(TAG, "Room clip stalled at ${pos}ms; restarting")
                stuckTicks = 0
                lastPos = -1
                stopPlayer()
                refresh()
            }
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(texture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(freeze, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                surface = Surface(st)
                applyCenterCropTransform()
                refresh()
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                applyCenterCropTransform()
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopPlayer()
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(watchdog)
        postDelayed(watchdog, WATCH_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(watchdog)
        stopPlayer()
        currentBitmap?.recycle()
        currentBitmap = null
        super.onDetachedFromWindow()
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        if (!active) {
            stopPlayer()
        } else {
            refresh()
        }
    }

    fun setScene(bg: RoomBackground) {
        if (bg == scene) return
        scene = bg
        refresh()
    }

    fun setStateLoop(clip: File?) {
        if (clip?.absolutePath == stateLoop?.absolutePath) return
        stateLoop = clip
        if (oneShotAction == null) refresh()
    }

    fun playAction(clip: File) {
        oneShotAction = clip
        refresh()
    }

    fun snapshot(w: Int, h: Int): Bitmap? {
        if (w < 2 || h < 2) return null
        if (texture.visibility == View.VISIBLE && texture.isAvailable) {
            return runCatching { texture.getBitmap(w, h) }.getOrNull()
        }
        val bmp = currentBitmap ?: return null
        if (bmp.isRecycled) return null
        return runCatching { Bitmap.createScaledBitmap(bmp, w, h, true) }.getOrNull()
    }

    private fun desiredVideoFile(): File? {
        oneShotAction?.takeIf { it.isFile }?.let { return it }
        stateLoop?.takeIf { it.isFile }?.let { return it }
        return scene.file?.takeIf { scene.kind == SceneKind.VIDEO && it.isFile }
    }

    private fun refresh() {
        if (!active) return
        val videoFile = desiredVideoFile()
        if (videoFile != null) {
            image.visibility = View.GONE
            texture.visibility = View.VISIBLE
            val s = surface ?: return
            if (playerFile?.absolutePath == videoFile.absolutePath && player != null) return
            startVideo(videoFile, s, looping = oneShotAction == null)
            return
        }

        stopPlayer()
        texture.visibility = View.GONE
        val imgFile = scene.file?.takeIf { scene.kind == SceneKind.IMAGE && it.isFile }
        if (imgFile != null) {
            val decoded = runCatching { BitmapFactory.decodeFile(imgFile.absolutePath) }.getOrNull()
            if (decoded != null) {
                val old = currentBitmap
                currentBitmap = decoded
                image.setImageBitmap(decoded)
                image.visibility = View.VISIBLE
                old?.recycle()
                return
            }
        }
        image.setImageDrawable(null)
        image.visibility = View.GONE
    }

    private fun startVideo(file: File, s: Surface, looping: Boolean) {
        // Hold last frame briefly to prevent black flash when swapping clips.
        if (texture.isAvailable && width > 0 && height > 0) {
            runCatching { texture.getBitmap(width / 2, height / 2) }.getOrNull()?.let { snap ->
                freeze.setImageBitmap(snap)
                freeze.alpha = 1f
                freeze.visibility = View.VISIBLE
            }
        }
        stopPlayer()
        playerFile = file
        started = false
        preparingSince = SystemClock.uptimeMillis()
        lastPos = -1
        stuckTicks = 0

        val mp = MediaPlayer()
        player = mp
        try {
            mp.setSurface(s)
            mp.setVolume(0f, 0f)
            mp.isLooping = looping
            mp.setDataSource(file.absolutePath)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w
                videoH = h
                applyCenterCropTransform()
            }
            mp.setOnPreparedListener { p ->
                if (player !== p) return@setOnPreparedListener
                started = true
                p.start()
                if (freeze.visibility == View.VISIBLE) {
                    freeze.animate().alpha(0f).setDuration(140L).withEndAction {
                        freeze.visibility = View.GONE
                        freeze.setImageDrawable(null)
                    }.start()
                }
            }
            mp.setOnCompletionListener { p ->
                if (player !== p) return@setOnCompletionListener
                if (oneShotAction != null) {
                    oneShotAction = null
                    refresh()
                }
            }
            mp.setOnErrorListener { p, _, _ ->
                if (player === p) {
                    stopPlayer()
                    if (oneShotAction != null) {
                        oneShotAction = null
                        refresh()
                    }
                }
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to play room clip ${file.name}: ${e.message}")
            stopPlayer()
        }
    }

    private fun stopPlayer() {
        val p = player
        player = null
        playerFile = null
        started = false
        if (p != null) {
            runCatching { p.stop() }
            runCatching { p.release() }
        }
    }

    private fun applyCenterCropTransform() {
        if (width <= 0 || height <= 0 || videoW <= 0 || videoH <= 0) return
        val viewRatio = width.toFloat() / height.toFloat()
        val videoRatio = videoW.toFloat() / videoH.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewRatio / videoRatio
        }
        val m = Matrix()
        m.setScale(scaleX, scaleY, width / 2f, height / 2f)
        texture.setTransform(m)
    }

    private companion object {
        const val TAG = "EchoMuseRoom"
        const val WATCH_MS = 3_000L
    }
}
