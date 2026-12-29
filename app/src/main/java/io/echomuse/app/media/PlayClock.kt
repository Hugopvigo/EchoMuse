package io.echomuse.app.media

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tracks real playback position and speed over AVRCP, including 1.5x/2x playback where phones
 * report [android.media.session.PlaybackState.STATE_FAST_FORWARDING] without an explicit speed.
 */
class PlayClock {
    data class Reading(val positionMs: Long, val at: Long, val speed: Float)

    private var raw: Reading? = null
    private var shown: Reading? = null
    private var ownMs = 0L
    private var fastMs = 0L
    private var normalMs = 0L
    private var wasFast = false
    private var fastSpeed = DEFAULT_SPEED

    fun report(positionMs: Long, at: Long, speed: Float, fast: Boolean): Reading {
        val before = raw
        val last = shown
        val passed = if (before == null) 0L else (at - before.at).coerceAtLeast(0L)
        if (before != null) {
            if (wasFast) fastMs += passed else normalMs += (passed * before.speed).toLong()
        }
        val androidsOwn = before != null && last != null &&
            abs(positionMs - (before.positionMs + (passed * before.speed).toLong())) <= SAME_MS
        val position = if (androidsOwn) {
            last!!.positionMs + (passed * last.speed).toLong()
        } else {
            measure(positionMs)
            ownMs = positionMs
            fastMs = 0L
            normalMs = 0L
            positionMs
        }
        raw = Reading(positionMs, at, speed)
        wasFast = fast
        return Reading(position, at, if (fast) fastSpeed else speed).also { shown = it }
    }

    fun reset() {
        raw = null
        shown = null
        wasFast = false
        fastMs = 0L
        normalMs = 0L
    }

    private fun measure(positionMs: Long) {
        if (fastMs < MEASURE_MS) return
        val measured = (positionMs - ownMs - normalMs).toFloat() / fastMs
        val step = (measured * 4f).roundToInt() / 4f
        if (step in 1.25f..3f && abs(measured - step) <= 0.08f) {
            fastSpeed = step
        }
    }

    private companion object {
        const val DEFAULT_SPEED = 2f
        const val SAME_MS = 20L
        const val MEASURE_MS = 10_000L
    }
}
