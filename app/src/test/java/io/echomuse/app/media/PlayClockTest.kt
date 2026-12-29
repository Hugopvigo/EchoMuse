package io.echomuse.app.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayClockTest {
    @Test
    fun normalPlaybackKeepsPositionAndSpeed() {
        val clock = PlayClock()
        val r1 = clock.report(positionMs = 10_000L, at = 1_000L, speed = 1f, fast = false)
        assertEquals(10_000L, r1.positionMs)
        assertEquals(1f, r1.speed, 0.01f)

        val r2 = clock.report(positionMs = 15_000L, at = 6_000L, speed = 1f, fast = false)
        assertEquals(15_000L, r2.positionMs)
        assertEquals(1f, r2.speed, 0.01f)
    }

    @Test
    fun fastForwardMeasuresRealQuarterStepSpeed() {
        val clock = PlayClock()
        val r1 = clock.report(positionMs = 10_000L, at = 0L, speed = 3f, fast = true)
        assertEquals(2f, r1.speed, 0.01f) // defaults to 2x before measurement

        // After 12s real time, phone reports +18s progress => 1.5x speed
        val r2 = clock.report(positionMs = 28_000L, at = 12_000L, speed = 3f, fast = true)
        assertEquals(28_000L, r2.positionMs)
        assertEquals(1.5f, r2.speed, 0.01f)
    }
}
