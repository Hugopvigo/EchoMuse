package io.echomuse.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Adaptive speech loudness processor for 16-bit mono PCM (24 kHz by default).
 *
 * Commercial music is mastered much louder than conversational speech, so at the same
 * system volume Muse's voice can sound quiet. [VoiceLift] measures speech RMS (ignoring
 * silence and pauses), slowly adjusts a single broadband gain up to [mostDb] toward
 * [TARGET_DB], ducks instantaneously on peaks, rises gently with a 2 ms ramp, and applies
 * a `tanh` soft ceiling above [CEILING] to avoid harsh clipping.
 *
 * Pure DSP, no Android dependencies.
 */
internal class VoiceLift(
    startDb: Float = START_DB,
    private val mostDb: Float = MOST_DB,
    private val rate: Int = MUSE_RATE,
) {
    /** Current adaptive speech gain in dB (`0f..mostDb`). */
    @Volatile
    var liftDb: Float = startDb.coerceIn(0f, mostDb)
        private set

    /** Measured speech level in dBFS, or null before any speech frame has been observed. */
    @Volatile
    var speechDb: Float? = null
        private set

    /** Fraction (`0f..1f`) of speech frames where the peak limiter held back requested gain. */
    val heldShare: Float
        get() = if (spoken == 0) 0f else held.toFloat() / spoken

    private var power = 0.0
    private var spoken = 0
    private var held = 0
    private var heard = 0L
    private var gain = -1f

    /** Processes little-endian 16-bit mono PCM bytes with additional step trim [trimDb]. */
    fun feed(pcm: ByteArray, trimDb: Float): ByteArray {
        val sampleCount = pcm.size / 2
        if (sampleCount == 0) return pcm
        val samples = ShortArray(sampleCount)
        ByteBuffer.wrap(pcm, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        val out = ByteArray(sampleCount * 2)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(feed(samples, trimDb))
        return out
    }

    /** Processes 16-bit mono PCM samples with additional step trim [trimDb]. */
    fun feed(input: ShortArray, trimDb: Float): ShortArray {
        val n = input.size
        if (n == 0) return input
        var sum = 0.0
        var peak = 0
        for (i in 0 until n) {
            val s = input[i].toInt()
            sum += s.toDouble() * s
            val a = abs(s)
            if (a > peak) peak = a
        }
        val speech = learn(sum / n / FULL / FULL, n)

        val asked = 10f.pow((liftDb + trimDb) / 20f)
        val fits = if (peak == 0) asked else (CEILING / peak).toFloat()
        val target = minOf(asked, fits)
        if (speech) {
            spoken++
            if (fits < asked) held++
        }

        // Drop immediately for peaks, recover slowly to avoid pumping.
        val from = if (gain < 0f) target else gain
        val to = if (target < from) {
            target
        } else {
            minOf(target, from * 10f.pow(RISE_DB_PER_S * n / rate / 20f))
        }
        gain = to

        val ramp = minOf(n, (rate / RAMPS_PER_S).coerceAtLeast(1))
        return ShortArray(n) { i ->
            val g = if (i < ramp) from + (to - from) * i / ramp else to
            softLimit(input[i] * g.toDouble())
        }
    }

    /** Returns true when the frame represents active speech (not silence or a pause). */
    private fun learn(framePower: Double, samples: Int): Boolean {
        val db = db(framePower)
        if (db < SILENCE_DB || speechDb?.let { db < it - PAUSE_DB } == true) return false
        val part = samples.toDouble() / rate / MEMORY_S
        // Weight early frames higher until speech level converges.
        val weight = maxOf(part, 1.0 / (spoken + 1)).coerceAtMost(1.0)
        power += (framePower - power) * weight
        val level = db(power)
        speechDb = level
        heard += samples
        if (heard < rate * SURE_AFTER_S) return true
        val step = SLOW_DB_PER_S * samples / rate
        val desired = (TARGET_DB - level).coerceIn(0f, mostDb)
        liftDb += (desired - liftDb).coerceIn(-step, step)
        return true
    }

    private fun db(power: Double): Float = if (power <= 0.0) -120f else (10.0 * log10(power)).toFloat()

    /** Soft-clips samples above [CEILING] using tanh instead of hard-clipping. */
    private fun softLimit(v: Double): Short {
        val a = abs(v)
        if (a <= CEILING) return v.toInt().toShort()
        val headroom = FULL - 1.0 - CEILING
        val bent = CEILING + headroom * tanh((a - CEILING) / headroom)
        return (if (v < 0) -bent else bent).toInt().toShort()
    }

    companion object {
        /** Target active speech loudness in dBFS to match typical music loudness. */
        const val TARGET_DB = -14f
        /** Maximum adaptive gain in dB. */
        const val MOST_DB = 14f
        /** Initial gain in dB so the first words of a session start clear and loud. */
        const val START_DB = 10f
        private const val SILENCE_DB = -45f
        private const val PAUSE_DB = 14f
        private const val MUSE_RATE = 24_000
        private const val MEMORY_S = 5.0
        private const val SURE_AFTER_S = 0.5f
        private const val SLOW_DB_PER_S = 3f
        private const val FULL = 32_768.0
        private const val CEILING = FULL * 0.89
        /** 2 ms gain ramp. */
        private const val RAMPS_PER_S = 500
        private const val RISE_DB_PER_S = 21f
    }
}
