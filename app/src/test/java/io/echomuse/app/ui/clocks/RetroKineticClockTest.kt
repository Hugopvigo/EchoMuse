package io.echomuse.app.ui.clocks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetroKineticClockTest {

    @Test
    fun vuNeedleAngleDegMapsAndClampsMonotonically() {
        assertEquals(-45f, RetroKineticClockDrawer.vuNeedleAngleDeg(0f), 0.001f)
        assertEquals(0f, RetroKineticClockDrawer.vuNeedleAngleDeg(0.5f), 0.001f)
        assertEquals(45f, RetroKineticClockDrawer.vuNeedleAngleDeg(1f), 0.001f)

        // Clamping outside 0..1
        assertEquals(-45f, RetroKineticClockDrawer.vuNeedleAngleDeg(-1.5f), 0.001f)
        assertEquals(45f, RetroKineticClockDrawer.vuNeedleAngleDeg(2.5f), 0.001f)

        // Monotonic sweep across 0..1
        var prev = RetroKineticClockDrawer.vuNeedleAngleDeg(0f)
        for (i in 1..10) {
            val next = RetroKineticClockDrawer.vuNeedleAngleDeg(i / 10f)
            assertTrue("expected monotonic increase ($prev -> $next)", next > prev)
            prev = next
        }
    }

    @Test
    fun smoothNeedleUsesFastAttackSlowerReleaseAndStaysInBounds() {
        // Fast attack (0.35f)
        val attacked = RetroKineticClockDrawer.smoothNeedle(current = 0f, target = 1f)
        assertEquals(0.35f, attacked, 0.0001f)

        // Slower release (0.12f)
        val released = RetroKineticClockDrawer.smoothNeedle(current = 1f, target = 0f)
        assertEquals(0.88f, released, 0.0001f)

        val attackDelta = attacked - 0f
        val releaseDelta = 1f - released
        assertTrue("attack ($attackDelta) faster than release ($releaseDelta)", attackDelta > releaseDelta)

        // Stationary target stays steady
        assertEquals(0.5f, RetroKineticClockDrawer.smoothNeedle(0.5f, 0.5f), 0.0001f)

        // Out-of-bounds clamping
        val low = RetroKineticClockDrawer.smoothNeedle(-2f, -1f)
        val high = RetroKineticClockDrawer.smoothNeedle(3f, 5f)
        assertTrue("low clamped to 0..1 ($low)", low in 0f..1f)
        assertTrue("high clamped to 0..1 ($high)", high in 0f..1f)
        assertEquals(0f, low, 0.0001f)
        assertEquals(1f, high, 0.0001f)
    }

    @Test
    fun splitFlapCharCyclesIntermediateCharactersAndRespectsEndpoints() {
        // Exact endpoints
        assertEquals('0', RetroKineticClockDrawer.splitFlapChar('0', '9', 0f))
        assertEquals('9', RetroKineticClockDrawer.splitFlapChar('0', '9', 1f))
        assertEquals('0', RetroKineticClockDrawer.splitFlapChar('0', '9', -0.5f))
        assertEquals('9', RetroKineticClockDrawer.splitFlapChar('0', '9', 1.5f))

        // Intermediate character in between for digits
        val midDigit = RetroKineticClockDrawer.splitFlapChar('0', '9', 0.5f)
        assertNotEquals('0', midDigit)
        assertNotEquals('9', midDigit)
        assertTrue("mid digit between 1..8 (got $midDigit)", midDigit in '1'..'8')

        // Intermediate character in between for letters
        val midLetter = RetroKineticClockDrawer.splitFlapChar('A', 'Z', 0.5f)
        assertNotEquals('A', midLetter)
        assertNotEquals('Z', midLetter)
        assertTrue("mid letter between B..Y (got $midLetter)", midLetter in 'B'..'Y')

        // Same char stays constant throughout
        assertEquals('7', RetroKineticClockDrawer.splitFlapChar('7', '7', 0.5f))

        // Wrap-around on drum (e.g. '9' -> '0')
        val midWrap = RetroKineticClockDrawer.splitFlapChar('9', '0', 0.5f)
        assertNotEquals('9', midWrap)
        assertNotEquals('0', midWrap)
    }
}
