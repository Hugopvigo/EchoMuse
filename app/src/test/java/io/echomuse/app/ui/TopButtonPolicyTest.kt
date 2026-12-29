package io.echomuse.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopButtonPolicyTest {
    @Test
    fun shortPressTogglesSleep() {
        assertTrue(TopButtonPolicy.isShortPress(0L))
        assertTrue(TopButtonPolicy.isShortPress(180L))
        assertTrue(TopButtonPolicy.isShortPress(799L))
    }

    @Test
    fun longPressLeavesHardwareMicMuteAlone() {
        assertFalse(TopButtonPolicy.isShortPress(800L))
        assertFalse(TopButtonPolicy.isShortPress(1500L))
        assertFalse(TopButtonPolicy.isShortPress(-1L))
    }
}
