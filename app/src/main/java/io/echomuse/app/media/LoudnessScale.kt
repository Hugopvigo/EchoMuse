package io.echomuse.app.media

import kotlin.math.log10

/**
 * Compares each RMS level with the loudest sound of the last few seconds so that
 * low-volume playback still uses the full [0f, 1f] meter range.
 */
internal class LoudnessScale(
    /** Noise floor below which a sound never counts as full-scale loud. */
    private val quietestPeak: Float,
    /** Exponential decay factor applied to the tracked peak on each step. */
    private val forget: Float,
    /** Dynamic range in dB mapped onto [0f, 1f]. */
    private val rangeDb: Float,
) {
    private var loudest = quietestPeak

    /** Maps [rms] to [0f, 1f] (0 = silence, 1 = loudest recent sound). */
    fun of(rms: Float): Float {
        loudest = maxOf(rms, loudest * forget, quietestPeak)
        return if (rms <= 0f) 0f else (1f + 20f * log10(rms / loudest) / rangeDb).coerceIn(0f, 1f)
    }
}
