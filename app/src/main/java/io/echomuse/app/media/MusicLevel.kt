package io.echomuse.app.media

import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlin.math.sqrt

/**
 * Measures the live loudness of system audio output (including Bluetooth A2DP sink
 * and local Radio/Spotify playback) using Android's global output-mix [Visualizer].
 *
 * The [HandlerThread] and [Visualizer] are created lazily and released immediately
 * when [listen] is turned off so standby clocks that do not use it incur zero overhead.
 */
internal class MusicLevel {
    private val thread = lazy { HandlerThread("music-level").apply { start() } }
    private val handler by lazy { Handler(thread.value.looper) }
    private var listening = false
    @Volatile private var level: Float? = null

    // Accessed only on the handler thread.
    private var visualizer: Visualizer? = null
    private var wave = ByteArray(0)
    private var scale = newScale()

    /** Current normalized loudness in [0f, 1f], or null if unavailable / inactive. */
    fun now(): Float? = level

    /** Call on the main thread. */
    fun listen(on: Boolean) {
        if (listening == on) return
        listening = on
        if (!on && !thread.isInitialized()) return
        handler.removeCallbacks(poll)
        if (on) handler.post(poll) else handler.post(::close)
    }

    /** Releases all resources; the instance must not be used after this. */
    fun end() {
        if (!thread.isInitialized()) return
        listen(false)
        thread.value.quitSafely()
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!listening) {
                close()
                return
            }
            val source = visualizer ?: open()
            val heard = source != null &&
                runCatching { source.getWaveForm(wave) }.getOrNull() == Visualizer.SUCCESS
            if (heard) {
                level = scale.of(waveformRms(wave))
            } else {
                close()
            }
            if (listening) {
                handler.postDelayed(this, if (heard) STEP_MS else RETRY_MS)
            }
        }
    }

    private fun open(): Visualizer? = try {
        Visualizer(WHOLE_DEVICE_SESSION).also {
            visualizer = it
            it.captureSize = Visualizer.getCaptureSizeRange()[1]
            it.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED
            it.enabled = true
            wave = ByteArray(it.captureSize)
            scale = newScale()
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Visualizer unavailable: ${e.javaClass.simpleName}")
        close()
        null
    }

    private fun close() {
        runCatching { visualizer?.release() }
        visualizer = null
        level = null
    }

    companion object {
        private const val TAG = "MusicLevel"
        private const val WHOLE_DEVICE_SESSION = 0
        private const val STEP_MS = 40L
        private const val RETRY_MS = 2_000L

        private fun newScale() = LoudnessScale(
            quietestPeak = 6f,
            forget = 0.992f,
            rangeDb = 30f,
        )

        /** RMS of unsigned 8-bit PCM waveform centered at 128 (range 0..128). */
        internal fun waveformRms(wave: ByteArray): Float {
            if (wave.isEmpty()) return 0f
            var sumSq = 0.0
            for (b in wave) {
                val centered = (b.toInt() and 0xFF) - 128
                sumSq += (centered * centered).toDouble()
            }
            return sqrt(sumSq / wave.size).toFloat()
        }
    }
}
