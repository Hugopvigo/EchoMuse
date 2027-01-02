package io.echomuse.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessScaleTest {

    @Test
    fun silenceMapsToZero() {
        val scale = LoudnessScale(quietestPeak = 6f, forget = 0.99f, rangeDb = 30f)
        assertEquals(0f, scale.of(0f), 0.0001f)
        assertEquals(0f, scale.of(-1f), 0.0001f)
    }

    @Test
    fun risingPeakReachesFullScaleAndLowVolumeAdaptsAfterDecay() {
        val scale = LoudnessScale(quietestPeak = 6f, forget = 0.90f, rangeDb = 30f)
        assertEquals(1f, scale.of(60f), 0.0001f)

        val immediateQuiet = scale.of(12f)
        assertTrue("Expected lower level right after loud peak, got $immediateQuiet", immediateQuiet < 0.65f)

        var adapted = immediateQuiet
        repeat(40) {
            adapted = scale.of(12f)
        }
        assertTrue("Expected quiet sustained signal to adapt near 1.0, got $adapted", adapted > 0.95f)
    }

    @Test
    fun noiseBelowQuietestPeakNeverSaturatesToOne() {
        val scale = LoudnessScale(quietestPeak = 6f, forget = 0.95f, rangeDb = 30f)
        val lowNoise = scale.of(1.5f)
        assertTrue("Expected sub-floor noise to stay well below 1.0, got $lowNoise", lowNoise < 0.7f)
    }

    @Test
    fun waveformRmsComputesUnsignedEightBitCenteredAmplitude() {
        assertEquals(0f, MusicLevel.waveformRms(ByteArray(0)), 0.0001f)
        assertEquals(0f, MusicLevel.waveformRms(ByteArray(16) { 128.toByte() }), 0.0001f)

        val fullSwing = ByteArray(16) { i -> if (i % 2 == 0) 0.toByte() else 255.toByte() }
        val rms = MusicLevel.waveformRms(fullSwing)
        assertEquals(127.5f, rms, 0.1f)
    }
}
