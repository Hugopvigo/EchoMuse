package io.echomuse.app.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MicPreampProcessorTest {
    @Test fun defaultGainTargetsCheckersOnly() {
        assertEquals(MicPreampProcessor.DEFAULT_CHECKERS_GAIN_DB, MicPreampProcessor.defaultGainDbForDevice("checkers"))
        assertEquals(6, MicPreampProcessor.defaultGainDbForDevice("checkers"))
        assertEquals(0, MicPreampProcessor.defaultGainDbForDevice("raven"))
        assertEquals(0, MicPreampProcessor.defaultGainDbForDevice(""))
        assertEquals(0, MicPreampProcessor.defaultGainDbForDevice(null))
    }

    @Test fun gainMultiplierClampsToSupportedRange() {
        assertEquals(1.0f, MicPreampProcessor.gainMultiplier(-5), 1e-4f)
        assertEquals(1.0f, MicPreampProcessor.gainMultiplier(0), 1e-4f)
        assertEquals(1.99526f, MicPreampProcessor.gainMultiplier(6), 1e-3f)
        assertEquals(5.62341f, MicPreampProcessor.gainMultiplier(15), 1e-3f)
        assertEquals(MicPreampProcessor.gainMultiplier(15), MicPreampProcessor.gainMultiplier(30), 1e-5f)
    }

    @Test fun detectsAllZeroFrame() {
        val pcm = ByteArray(16)
        val shorts = ShortArray(8)
        assertTrue(MicPreampProcessor.processFrame24k(pcm, shorts, gainDb = 6))
        assertArrayEquals(ShortArray(8), shorts)
    }

    @Test fun decodesLittleEndianSignedSamplesWithoutGain() {
        val samples = shortArrayOf(0, 1, -1, 1000, -1000, 32767, -32768)
        val pcm = encodeLe(samples)
        val originalCopy = pcm.copyOf()
        val out = ShortArray(samples.size)

        val allZero = MicPreampProcessor.processFrame24k(pcm, out, gainDb = 0)
        assertFalse(allZero)
        assertArrayEquals(samples, out)
        assertArrayEquals(originalCopy, pcm)
    }

    @Test fun appliesGainInPlaceWithoutOverflowOrWraparound() {
        val samples = shortArrayOf(1000, -1000, 20000, -20000, 32767, -32768)
        val pcm = encodeLe(samples)
        val out = ShortArray(samples.size)

        val allZero = MicPreampProcessor.processFrame24k(pcm, out, gainDb = 12, mutatePcmInPlace = true)
        assertFalse(allZero)

        // Quiet samples stay roughly linear (~4x for +12 dB).
        assertTrue(out[0] in 3900..4050)
        assertTrue(out[1] in -4050..-3900)

        // Loud samples must retain sign and never wrap around.
        assertTrue(out[2] > 28000)
        assertTrue(out[3] < -28000)
        assertTrue(out[4] in 32000..32767)
        assertTrue(out[5] in -32768..-32000)

        // Mutated PCM bytes must match outShorts exactly.
        val decoded = ShortArray(samples.size)
        MicPreampProcessor.processFrame24k(pcm, decoded, gainDb = 0, mutatePcmInPlace = false)
        assertArrayEquals(out, decoded)
    }

    @Test fun mutateFalseLeavesPcmBytesUntouched() {
        val samples = shortArrayOf(500, -500, 25000, -25000)
        val pcm = encodeLe(samples)
        val snapshot = pcm.copyOf()
        val out = ShortArray(samples.size)

        MicPreampProcessor.processFrame24k(pcm, out, gainDb = 6, mutatePcmInPlace = false)
        assertArrayEquals(snapshot, pcm)
        assertTrue(out[0] > 900)
        assertTrue(out[1] < -900)
    }

    @Test fun softClippingIsMonotonicForPositiveAndNegativeSweeps() {
        val count = 32768 / 256
        val pos = ShortArray(count) { i -> (i * 256).toShort() }
        val posOut = ShortArray(count)
        MicPreampProcessor.processFrame24k(encodeLe(pos), posOut, gainDb = 15, mutatePcmInPlace = false)
        for (i in 1 until count) {
            assertTrue("Expected monotonic increase at index $i", posOut[i] >= posOut[i - 1])
        }

        val neg = ShortArray(count) { i -> (-(i * 256)).toShort() }
        val negOut = ShortArray(count)
        MicPreampProcessor.processFrame24k(encodeLe(neg), negOut, gainDb = 15, mutatePcmInPlace = false)
        for (i in 1 until count) {
            assertTrue("Expected monotonic decrease at index $i", negOut[i] <= negOut[i - 1])
        }
    }

    @Test fun highPassFilterRemovesDcOffsetAndPreservesSpeechBand() {
        val hpf = MicHighPassFilter()
        // Feed 0.25 s of constant DC offset (4000) -> output should settle near zero.
        val dcFrame = ShortArray(960) { 4000 }
        val out = ShortArray(960)
        repeat(7) {
            MicPreampProcessor.processFrame24k(
                encodeLe(dcFrame),
                out,
                gainDb = 0,
                mutatePcmInPlace = true,
                highPassFilter = hpf,
            )
        }
        assertTrue("Expected DC tail near zero, got ${out.last()}", abs(out.last().toInt()) < 50)

        // Feed a 1 kHz speech-band sine wave -> amplitude should stay > 95%.
        hpf.reset()
        val amplitude = 10_000.0
        val sine = ShortArray(2400) { n ->
            (amplitude * sin(2.0 * PI * 1000.0 * n / 24_000.0)).toInt().toShort()
        }
        val sinePcm = encodeLe(sine)
        val sineOut = ShortArray(sine.size)
        MicPreampProcessor.processFrame24k(
            sinePcm,
            sineOut,
            gainDb = 0,
            mutatePcmInPlace = true,
            highPassFilter = hpf,
        )
        // Measure RMS on the second half (steady state).
        var sumSq = 0.0
        for (i in 1200 until sineOut.size) {
            val v = sineOut[i].toDouble()
            sumSq += v * v
        }
        val rmsOut = sqrt(sumSq / 1200.0)
        val expectedRms = amplitude / sqrt(2.0)
        assertTrue("Expected 1 kHz RMS near $expectedRms, got $rmsOut", rmsOut > expectedRms * 0.95)

        // Mutated PCM bytes must match outShorts even when gainDb == 0.
        val decoded = ShortArray(sine.size)
        MicPreampProcessor.processFrame24k(sinePcm, decoded, gainDb = 0, mutatePcmInPlace = false)
        assertArrayEquals(sineOut, decoded)
    }

    @Test fun highPassFilterPreservesRawAllZeroMuteDetection() {
        val hpf = MicHighPassFilter()
        // Prime filter state with non-zero input.
        val loud = encodeLe(ShortArray(64) { 8000 })
        val out = ShortArray(64)
        assertFalse(MicPreampProcessor.processFrame24k(loud, out, gainDb = 6, highPassFilter = hpf))

        // Next frame is all zeros (hardware mute): must still report allZero = true.
        val zeros = ByteArray(128)
        assertTrue(MicPreampProcessor.processFrame24k(zeros, out, gainDb = 6, highPassFilter = hpf))
    }

    private fun encodeLe(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }
}
