package io.echomuse.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStepsTest {
    // Representative Echo Show 5 curves: 16 music levels (0..15) and 5 voice steps (1..5).
    private val musicDb = listOf(
        -96f, -42f, -38f, -34f, -30f, -26f, -23f, -20f,
        -17f, -14f, -11f, -8f, -6f, -4f, -2f, 0f,
    )
    private val voiceDb = listOf(-30f, -20f, -12f, -5f, 0f)
    private val steps = VoiceSteps(musicDb, voiceDb, least = 1)

    @Test
    fun picksVoiceStepWithRoomDbHeadroomAndExactTrim() {
        // Music at 5 (-26 dB) -> voice targets music[6] = -23 dB.
        // Needs voiceDb >= -23 + 10 = -13 dB -> step 3 (-12 dB), trim = -23 - (-12) = -11 dB.
        val step = steps.of(5)
        assertEquals(3, step.index)
        assertEquals(-11f, step.trimDb, 1e-4f)
    }

    @Test
    fun staysAudibleAtMusicZeroWithoutDroppingBelowLowestVoiceStep() {
        // Music at 0 -> above(0)=1 (-42 dB), clamped to lowest voice step (-30 dB).
        // Needs voiceDb >= -30 + 10 = -20 dB -> step 2 (-20 dB), trim = -10 dB.
        val step = steps.of(0)
        assertEquals(2, step.index)
        assertEquals(-10f, step.trimDb, 1e-4f)
    }

    @Test
    fun capsAtHighestVoiceStepNearTop() {
        // Music at 14 (-2 dB) -> voice targets music[15] = 0 dB -> step 5 (0 dB), trim = 0 dB.
        val step = steps.of(14)
        assertEquals(5, step.index)
        assertEquals(0f, step.trimDb, 1e-4f)
    }

    @Test
    fun consecutiveMusicStepsProduceMonotonicEffectiveVoiceLoudness() {
        var prevEffective = Float.NEGATIVE_INFINITY
        for (m in 0..14) {
            val s = steps.of(m)
            val effective = voiceDb[s.index - 1]!! + s.trimDb
            assertTrue(
                "Expected monotonic effective voice loudness at music=$m: prev=$prevEffective, now=$effective",
                effective >= prevEffective - 1e-4f,
            )
            prevEffective = effective
        }
    }

    @Test
    fun fallsBackToProportionalStepWithZeroTrimWhenDbUnavailable() {
        val noDb = VoiceSteps(
            musicDb = List(16) { null },
            voiceDb = List(5) { null },
            least = 1,
        )
        val mid = noDb.of(7)
        assertTrue(mid.index in 1..5)
        assertEquals(0f, mid.trimDb, 1e-4f)
        assertEquals(5, noDb.of(14).index)
    }
}
