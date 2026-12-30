package io.echomuse.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import io.github.muserooms.muse.protocol.VoiceCall
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

object LowLatencyEarcons {
    private const val SAMPLE_RATE = VoiceCall.SAMPLE_RATE

    const val WAKE_MUTE_WINDOW_MS = 140L
    const val READY_MUTE_WINDOW_MS = 110L
    private const val WAKE_DURATION_MS = 110L
    private const val READY_DURATION_MS = 90L
    private const val END_DURATION_MS = 180L

    @Volatile
    var onPlaybackStarted: ((durationMs: Long) -> Unit)? = null

    private data class ToneSpec(
        val freqHz: Double,
        val durationMs: Int,
        val startOffsetMs: Int,
        val amplitude: Double,
        val decayRate: Double,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "echomuse-earcon-ll").apply { isDaemon = true }
    }

    private val audioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }

    private val audioFormat: AudioFormat by lazy {
        AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
    }

    // Crisp ~110 ms ascending two-note wake chime.
    private val wakePcm: ByteArray by lazy {
        synthesize(
            totalDurationMs = 110,
            tones = listOf(
                ToneSpec(freqHz = 587.33, durationMs = 55, startOffsetMs = 0, amplitude = 0.56, decayRate = 18.0),
                ToneSpec(freqHz = 880.00, durationMs = 70, startOffsetMs = 40, amplitude = 0.62, decayRate = 16.0),
            ),
        )
    }

    // Crisp ~90 ms ready chime.
    private val readyPcm: ByteArray by lazy {
        synthesize(
            totalDurationMs = 90,
            tones = listOf(
                ToneSpec(freqHz = 1046.50, durationMs = 88, startOffsetMs = 0, amplitude = 0.48, decayRate = 18.0),
            ),
        )
    }

    // Crisp ~180 ms descending end chime.
    private val endPcm: ByteArray by lazy {
        synthesize(
            totalDurationMs = 180,
            tones = listOf(
                ToneSpec(freqHz = 783.99, durationMs = 80, startOffsetMs = 0, amplitude = 0.48, decayRate = 14.0),
                ToneSpec(freqHz = 523.25, durationMs = 115, startOffsetMs = 65, amplitude = 0.50, decayRate = 12.0),
            ),
        )
    }

    private var wakeTrack: AudioTrack? = null
    private var readyTrack: AudioTrack? = null
    private var endTrack: AudioTrack? = null

    fun prepare() {
        executor.execute {
            if (!isTrackReady(wakeTrack)) {
                releaseTrack(wakeTrack)
                wakeTrack = createStaticTrack(wakePcm)
            }
            if (!isTrackReady(readyTrack)) {
                releaseTrack(readyTrack)
                readyTrack = createStaticTrack(readyPcm)
            }
            if (!isTrackReady(endTrack)) {
                releaseTrack(endTrack)
                endTrack = createStaticTrack(endPcm)
            }
        }
    }

    fun playWake() {
        onPlaybackStarted?.invoke(WAKE_DURATION_MS)
        executor.execute {
            wakeTrack = replayOrRecreate(wakeTrack, wakePcm)
        }
    }

    fun playReady() {
        onPlaybackStarted?.invoke(READY_DURATION_MS)
        executor.execute {
            readyTrack = replayOrRecreate(readyTrack, readyPcm)
        }
    }

    fun playEnd() {
        onPlaybackStarted?.invoke(END_DURATION_MS)
        executor.execute {
            endTrack = replayOrRecreate(endTrack, endPcm)
        }
    }

    fun release() {
        executor.execute {
            releaseTrack(wakeTrack)
            wakeTrack = null
            releaseTrack(readyTrack)
            readyTrack = null
            releaseTrack(endTrack)
            endTrack = null
        }
    }

    private fun replayOrRecreate(existing: AudioTrack?, pcm: ByteArray): AudioTrack? {
        if (isTrackReady(existing)) {
            val track = existing!!
            try {
                track.stop()
                if (track.reloadStaticData() == AudioTrack.SUCCESS) {
                    track.play()
                    return track
                }
            } catch (_: IllegalStateException) {
            } catch (_: RuntimeException) {
            }
            releaseTrack(track)
        }

        val fresh = createStaticTrack(pcm) ?: return null
        return try {
            fresh.play()
            fresh
        } catch (_: IllegalStateException) {
            releaseTrack(fresh)
            null
        } catch (_: RuntimeException) {
            releaseTrack(fresh)
            null
        }
    }

    private fun createStaticTrack(pcm: ByteArray): AudioTrack? {
        val lowLatency = buildTrack(pcm.size, AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        val track = if (lowLatency != null && isTrackReady(lowLatency)) {
            lowLatency
        } else {
            releaseTrack(lowLatency)
            buildTrack(pcm.size, AudioTrack.PERFORMANCE_MODE_NONE)
        }
        if (track == null || !isTrackReady(track)) {
            releaseTrack(track)
            return null
        }
        return try {
            val written = track.write(pcm, 0, pcm.size)
            if (written < 0) {
                releaseTrack(track)
                null
            } else {
                track
            }
        } catch (_: RuntimeException) {
            releaseTrack(track)
            null
        }
    }

    private fun buildTrack(bufferSizeBytes: Int, performanceMode: Int): AudioTrack? {
        return try {
            AudioTrack.Builder()
                .setAudioAttributes(audioAttributes)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSizeBytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setPerformanceMode(performanceMode)
                .build()
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun isTrackReady(track: AudioTrack?): Boolean {
        return try {
            track != null && track.state == AudioTrack.STATE_INITIALIZED
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            track.stop()
        } catch (_: RuntimeException) {
        }
        try {
            track.release()
        } catch (_: RuntimeException) {
        }
    }

    private fun synthesize(totalDurationMs: Int, tones: List<ToneSpec>): ByteArray {
        val totalSamples = (SAMPLE_RATE * totalDurationMs) / 1000
        val mix = DoubleArray(totalSamples)
        for (tone in tones) {
            val startIdx = (SAMPLE_RATE * tone.startOffsetMs) / 1000
            val lenSamples = (SAMPLE_RATE * tone.durationMs) / 1000
            val attackSamples = ((SAMPLE_RATE * 5) / 1000).coerceAtLeast(1)
            val releaseSamples = ((SAMPLE_RATE * 14) / 1000).coerceAtLeast(1)
            for (i in 0 until lenSamples) {
                val outIdx = startIdx + i
                if (outIdx >= totalSamples) break
                val t = i.toDouble() / SAMPLE_RATE
                val attack = if (i < attackSamples) {
                    0.5 * (1.0 - cos(PI * i / attackSamples))
                } else {
                    1.0
                }
                val rem = lenSamples - 1 - i
                val release = if (rem < releaseSamples) {
                    0.5 * (1.0 - cos(PI * rem / releaseSamples))
                } else {
                    1.0
                }
                val env = attack * release * exp(-tone.decayRate * t)
                val wave = 0.82 * sin(2.0 * PI * tone.freqHz * t) +
                    0.18 * sin(2.0 * PI * (tone.freqHz * 2.0) * t)
                mix[outIdx] += tone.amplitude * env * wave
            }
        }
        val bytes = ByteArray(totalSamples * 2)
        for (i in 0 until totalSamples) {
            val clamped = mix[i].coerceIn(-0.95, 0.95)
            val sample = (clamped * 32767.0).roundToInt()
            val byteIdx = i shl 1
            bytes[byteIdx] = (sample and 0xFF).toByte()
            bytes[byteIdx + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return bytes
    }
}
