package io.echomuse.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class VoiceLiftTest {
    @Test
    fun silenceDoesNotSetSpeechDbOrChangeLift() {
        val lift = VoiceLift(startDb = 10f)
        val silence = ShortArray(480)
        repeat(100) {
            val out = lift.feed(silence, trimDb = 0f)
            assertEquals(480, out.size)
            assertEquals(0, out.maxOf { abs(it.toInt()) })
        }
        assertNull(lift.speechDb)
        assertEquals(10f, lift.liftDb, 1e-4f)
        assertEquals(0f, lift.heldShare, 1e-4f)
    }

    @Test
    fun quietSpeechAdaptsLiftUpwardTowardTargetDb() {
        val lift = VoiceLift(startDb = 6f, mostDb = 14f)
        // Sine wave at -28 dBFS RMS (amplitude ~ 1840)
        val quietFrame = sineFrame(samples = 480, amplitude = 1840.0)
        repeat(200) { // 4 seconds at 20 ms/frame
            lift.feed(quietFrame, trimDb = 0f)
        }
        val speechDb = lift.speechDb
        assertNotNull(speechDb)
        assertTrue("Expected speechDb around -28 dB, got $speechDb", speechDb!! in -30f..-26f)
        assertTrue("Expected liftDb to rise toward 14 dB, got ${lift.liftDb}", lift.liftDb > 12f)
    }

    @Test
    fun loudSpeechAdaptsLiftDownward() {
        val lift = VoiceLift(startDb = 12f, mostDb = 14f)
        // Sine wave at ~ -12 dBFS RMS (amplitude ~ 11600) -> already above TARGET_DB (-14 dB)
        val loudFrame = sineFrame(samples = 480, amplitude = 11_600.0)
        repeat(250) { // 5 seconds
            lift.feed(loudFrame, trimDb = 0f)
        }
        assertTrue("Expected liftDb to drop near 0 dB, got ${lift.liftDb}", lift.liftDb < 2f)
    }

    @Test
    fun peakLimiterPreventsHardClippingOnHotSignal() {
        val lift = VoiceLift(startDb = 14f)
        val hotFrame = sineFrame(samples = 480, amplitude = 20_000.0)
        val out = lift.feed(hotFrame, trimDb = 0f)
        val maxSample = out.maxOf { abs(it.toInt()) }
        assertTrue("Expected soft ceiling below 32767, got $maxSample", maxSample < 32_767)
        assertTrue("Expected heldShare > 0 when peaks were limited", lift.heldShare > 0f)
    }

    @Test
    fun negativeTrimDbAttenuatesOutput() {
        val liftA = VoiceLift(startDb = 10f)
        val liftB = VoiceLift(startDb = 10f)
        val frame = sineFrame(samples = 480, amplitude = 2000.0)
        val full = liftA.feed(frame, trimDb = 0f)
        val trimmed = liftB.feed(frame, trimDb = -10f)
        val rmsFull = rms(full)
        val rmsTrimmed = rms(trimmed)
        val ratioDb = 20.0 * kotlin.math.log10(rmsTrimmed / rmsFull)
        assertEquals(-10.0, ratioDb, 0.5)
    }

    @Test
    fun byteArrayRoundTripPreservesLengthAndBoostsSpeech() {
        val lift = VoiceLift(startDb = 10f)
        val frame = sineFrame(samples = 480, amplitude = 1500.0)
        val bytes = ByteArray(frame.size * 2)
        for (i in frame.indices) {
            val s = frame[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        val outBytes = lift.feed(bytes, trimDb = 0f)
        assertEquals(bytes.size, outBytes.size)
        val outShorts = ShortArray(frame.size) { i ->
            val lo = outBytes[i * 2].toInt() and 0xFF
            val hi = outBytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
        val expectedGain = 10.0.pow(10.0 / 20.0)
        assertEquals(rms(frame) * expectedGain, rms(outShorts), 50.0)
    }

    @Test
    fun loudVoiceShareConvertsDbToLinearClamped() {
        assertEquals(1f, LoudVoice.share(0f), 1e-5f)
        assertEquals(1f, LoudVoice.share(6f), 1e-5f)
        assertEquals(0.501187f, LoudVoice.share(-6f), 1e-3f)
        assertEquals(0.1f, LoudVoice.share(-20f), 1e-4f)
    }

    private fun sineFrame(samples: Int, amplitude: Double, freqHz: Double = 440.0, rate: Int = 24_000): ShortArray =
        ShortArray(samples) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / rate)).toInt().toShort()
        }

    private fun rms(samples: ShortArray): Double {
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s.toDouble()
        return sqrt(sum / samples.size)
    }
}
