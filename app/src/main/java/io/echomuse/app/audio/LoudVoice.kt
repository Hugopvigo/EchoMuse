package io.echomuse.app.audio

import android.util.Log
import io.github.muserooms.muse.protocol.VoicePcmSink
import java.util.Locale
import kotlin.math.pow

/**
 * Wraps a [VoicePcmSink] with [VoiceLift] adaptive loudness and [CallVolume.voiceTrimDb]
 * fine step trim, remembering the learned gain across conversations.
 */
internal class LoudVoice(
    private val out: VoicePcmSink,
    private val trimDbProvider: () -> Float = { CallVolume.voiceTrimDb },
) : VoicePcmSink by out {
    private val lift = VoiceLift(learned)

    override fun write(pcm: ByteArray): Int = out.write(lift.feed(pcm, trimDbProvider()))

    /** Persists the learned lift for the next conversation and logs audio loudness diagnostics. */
    fun ended() {
        val speech = lift.speechDb ?: return
        learned = lift.liftDb
        runCatching {
            Log.i(
                TAG,
                String.format(
                    Locale.ROOT,
                    "Muse voice: %.1f dB, lift +%.1f dB, trim %.1f dB, peaks held %.0f%%",
                    speech,
                    lift.liftDb,
                    trimDbProvider(),
                    lift.heldShare * 100f,
                ),
            )
        }
    }

    companion object {
        private const val TAG = "EchoMuseVolume"

        @Volatile
        private var learned: Float = VoiceLift.START_DB

        /** Converts a dB gain/attenuation into a linear `0f..1f` player volume scalar. */
        fun share(db: Float): Float = 10f.pow(db / 20f).coerceIn(0f, 1f)

        /** Linear player volume (`0f..1f`) for recorded Muse clips on the voice stream. */
        fun clipVolume(): Float = if (VoiceOutput.apart) share(learned + CallVolume.voiceTrimDb) else 1f
    }
}
