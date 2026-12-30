package io.echomuse.app.audio

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * First-order high-pass filter (default 80 Hz at 24 kHz) to remove DC offset,
 * mains hum, fan rumble, and desk vibrations before preamp gain and wake-word detection.
 * Stateful across frames; call [reset] if the capture stream restarts.
 */
class MicHighPassFilter(
    cutoffHz: Double = DEFAULT_CUTOFF_HZ,
    sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
) {
    private val alpha: Float = (1.0 / (1.0 + (2.0 * PI * cutoffHz) / sampleRateHz.toDouble())).toFloat()
    private var prevIn = 0f
    private var prevOut = 0f

    fun process(sample: Float): Float {
        val out = alpha * (prevOut + sample - prevIn)
        prevIn = sample
        prevOut = out
        return out
    }

    fun reset() {
        prevIn = 0f
        prevOut = 0f
    }

    companion object {
        const val DEFAULT_CUTOFF_HZ = 80.0
        const val DEFAULT_SAMPLE_RATE_HZ = 24_000
    }
}

object MicPreampProcessor {
    const val DEFAULT_CHECKERS_GAIN_DB = 6
    private const val MIN_GAIN_DB = 0
    private const val MAX_GAIN_DB = 15

    // Smooth C1-continuous soft-clipping knee: linear up to 28000, asymptotic to 32767.
    private const val SOFT_CLIP_KNEE = 28000f
    private const val SOFT_CLIP_HEADROOM = 32767f - SOFT_CLIP_KNEE

    private val GAIN_TABLE = FloatArray(MAX_GAIN_DB + 1) { db ->
        if (db == 0) 1f else 10.0.pow(db / 20.0).toFloat()
    }

    fun defaultGainDbForDevice(device: String? = Build.DEVICE): Int {
        return if (device != null && device.equals("checkers", ignoreCase = true)) {
            DEFAULT_CHECKERS_GAIN_DB
        } else {
            0
        }
    }

    fun gainMultiplier(gainDb: Int): Float {
        val clamped = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        return GAIN_TABLE[clamped]
    }

    /**
     * Single-pass, zero-allocation 16-bit Little-Endian PCM decoder with optional
     * high-pass filtering and preamp gain.
     *
     * @return `true` if every raw input sample in the frame was exactly zero.
     */
    fun processFrame24k(
        pcmBytes: ByteArray,
        outShorts: ShortArray,
        gainDb: Int,
        mutatePcmInPlace: Boolean = true,
        highPassFilter: MicHighPassFilter? = null,
    ): Boolean {
        val sampleCount = minOf(pcmBytes.size ushr 1, outShorts.size)
        val clampedGainDb = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        val applyGain = clampedGainDb > 0
        val gain = GAIN_TABLE[clampedGainDb]
        val transform = applyGain || highPassFilter != null
        var allZero = true

        var i = 0
        while (i < sampleCount) {
            val byteIdx = i shl 1
            val lo = pcmBytes[byteIdx].toInt() and 0xFF
            val hi = pcmBytes[byteIdx + 1].toInt()
            val sample = (hi shl 8) or lo

            if (sample != 0) {
                allZero = false
            }

            if (transform) {
                val base = highPassFilter?.process(sample.toFloat()) ?: sample.toFloat()
                val outSample = if (applyGain) {
                    softClip(base * gain)
                } else {
                    base.roundToInt().coerceIn(-32768, 32767).toShort()
                }
                outShorts[i] = outSample
                if (mutatePcmInPlace) {
                    val outInt = outSample.toInt()
                    pcmBytes[byteIdx] = (outInt and 0xFF).toByte()
                    pcmBytes[byteIdx + 1] = ((outInt ushr 8) and 0xFF).toByte()
                }
            } else {
                outShorts[i] = sample.toShort()
            }
            i++
        }
        return allZero
    }

    private fun softClip(value: Float): Short {
        val absVal = if (value < 0f) -value else value
        if (absVal <= SOFT_CLIP_KNEE) {
            return value.roundToInt().toShort()
        }
        val excess = (absVal - SOFT_CLIP_KNEE) / SOFT_CLIP_HEADROOM
        val compressed = SOFT_CLIP_KNEE + SOFT_CLIP_HEADROOM * tanh(excess.toDouble()).toFloat()
        val limited = if (compressed > 32767f) 32767f else compressed
        val signed = if (value < 0f) -limited else limited
        return signed.roundToInt().coerceIn(-32768, 32767).toShort()
    }

    fun attachHardwareAudioEffects(audioSessionId: Int): List<AutoCloseable> {
        if (audioSessionId <= 0) return emptyList()
        val handles = ArrayList<AutoCloseable>(2)

        try {
            if (AcousticEchoCanceler.isAvailable()) {
                val aec = AcousticEchoCanceler.create(audioSessionId)
                if (aec != null) {
                    try {
                        aec.enabled = true
                        handles.add(AutoCloseable {
                            try {
                                aec.enabled = false
                            } catch (_: Throwable) {
                            }
                            try {
                                aec.release()
                            } catch (_: Throwable) {
                            }
                        })
                    } catch (_: Throwable) {
                        try {
                            aec.release()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }

        try {
            if (NoiseSuppressor.isAvailable()) {
                val ns = NoiseSuppressor.create(audioSessionId)
                if (ns != null) {
                    try {
                        ns.enabled = true
                        handles.add(AutoCloseable {
                            try {
                                ns.enabled = false
                            } catch (_: Throwable) {
                            }
                            try {
                                ns.release()
                            } catch (_: Throwable) {
                            }
                        })
                    } catch (_: Throwable) {
                        try {
                            ns.release()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }

        return handles
    }
}
