package io.echomuse.app.audio

import android.os.SystemClock
import kotlin.math.sqrt

/**
 * Zero-allocation 128-slot ring buffer tracking speaker output loudness synchronized
 * to audio playback time (`dueAt = now + queuedBytes / 48` for 24 kHz mono PCM16).
 */
object VoiceLevel {
    private const val CAPACITY = 128
    private const val MASK = CAPACITY - 1
    const val BYTES_PER_MS = 48
    const val EXPIRE_MS = 160L
    private const val RMS_GAIN = 3.5

    private val lock = Any()
    private val times = LongArray(CAPACITY)
    private val levels = FloatArray(CAPACITY)
    private var head = 0
    private var count = 0

    fun push(dueAt: Long, value: Float) {
        val clamped = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
        synchronized(lock) {
            times[head] = dueAt
            levels[head] = clamped
            head = (head + 1) and MASK
            if (count < CAPACITY) count++
        }
    }

    fun clear() {
        synchronized(lock) {
            head = 0
            count = 0
        }
    }

    /**
     * Returns the most recent speaker output level in `0f..1f` that is due at or before [now]
     * and has not expired after [EXPIRE_MS] (160 ms).
     */
    fun current(now: Long = SystemClock.elapsedRealtime()): Float {
        synchronized(lock) {
            val n = count
            if (n == 0) return 0f
            var bestTime = Long.MIN_VALUE
            var bestValue = 0f
            var i = 0
            while (i < n) {
                val idx = (head - 1 - i) and MASK
                val t = times[idx]
                if (t <= now) {
                    val age = now - t
                    if (age <= EXPIRE_MS && t >= bestTime) {
                        bestTime = t
                        bestValue = levels[idx]
                    }
                }
                i++
            }
            return bestValue
        }
    }

    /**
     * Computes 16-bit Little-Endian PCM RMS in a zero-allocation primitive loop and pushes
     * the normalized level scheduled at `now + queuedAheadBytes / 48`.
     */
    fun recordPcmChunk(
        pcm: ByteArray,
        queuedAheadBytes: Int = 0,
        now: Long = SystemClock.elapsedRealtime(),
    ) {
        val sampleCount = pcm.size ushr 1
        if (sampleCount == 0) return
        var sumSq = 0.0
        var i = 0
        while (i < sampleCount) {
            val b = i shl 1
            val lo = pcm[b].toInt() and 0xFF
            val hi = pcm[b + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble()
            sumSq += sample * sample
            i++
        }
        val rms = sqrt(sumSq / sampleCount) / 32768.0
        val level = (rms * RMS_GAIN).toFloat().coerceIn(0f, 1f)
        val aheadMs = if (queuedAheadBytes > 0) (queuedAheadBytes / BYTES_PER_MS).toLong() else 0L
        push(now + aheadMs, level)
    }
}
