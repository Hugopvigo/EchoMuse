package io.echomuse.app.audio

import android.os.SystemClock

/**
 * Tracks local speaker playback (earcons, `sound.play`) plus a room reverberation tail
 * so wake-word detection can suppress false triggers caused by the device's own speaker.
 */
internal class PlaybackEchoGuard(
    private val echoTailMs: Long = DEFAULT_ECHO_TAIL_MS,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val lock = Any()
    private var activePlaybacks = 0
    private var guardUntilElapsedMs = Long.MIN_VALUE

    fun beginPlayback() {
        synchronized(lock) {
            activePlaybacks++
        }
    }

    fun endPlayback(nowElapsedMs: Long = clock()) {
        synchronized(lock) {
            if (activePlaybacks > 0) {
                activePlaybacks--
            }
            extendGuardLocked(nowElapsedMs + echoTailMs)
        }
    }

    fun markPlaybackFor(durationMs: Long, nowElapsedMs: Long = clock()) {
        val safeDuration = durationMs.coerceAtLeast(0L)
        synchronized(lock) {
            extendGuardLocked(nowElapsedMs + safeDuration + echoTailMs)
        }
    }

    fun isPlayingOrInEchoTail(nowElapsedMs: Long = clock()): Boolean = synchronized(lock) {
        activePlaybacks > 0 || nowElapsedMs < guardUntilElapsedMs
    }

    fun reset() {
        synchronized(lock) {
            activePlaybacks = 0
            guardUntilElapsedMs = Long.MIN_VALUE
        }
    }

    private fun extendGuardLocked(untilElapsedMs: Long) {
        if (untilElapsedMs > guardUntilElapsedMs) {
            guardUntilElapsedMs = untilElapsedMs
        }
    }

    companion object {
        const val DEFAULT_ECHO_TAIL_MS = 220L
    }
}
