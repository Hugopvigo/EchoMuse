package io.echomuse.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmbientLightControllerTest {
    @Test fun transitionsToNightModeOnlyAfterHysteresis() {
        var nowMs = 1_000L
        val controller = AmbientLightController(
            darkThresholdLux = 3f,
            brightThresholdLux = 8f,
            hysteresisMs = 15_000L,
            clockMs = { nowMs },
        )

        assertNull(controller.onLuxSample(2.0f))

        nowMs = 15_999L
        assertNull(controller.onLuxSample(1.5f))

        nowMs = 16_000L
        assertEquals(true, controller.onLuxSample(1.5f))

        // Already in night mode; staying dark emits no further transitions.
        nowMs = 40_000L
        assertNull(controller.onLuxSample(0.5f))
    }

    @Test fun bounceAboveDarkThresholdCancelsPendingNightTransition() {
        var nowMs = 0L
        val controller = AmbientLightController(
            darkThresholdLux = 3f,
            brightThresholdLux = 8f,
            hysteresisMs = 15_000L,
            clockMs = { nowMs },
        )

        assertNull(controller.onLuxSample(1.0f))

        nowMs = 10_000L
        // Deadband sample cancels pending timer.
        assertNull(controller.onLuxSample(4.0f))

        nowMs = 11_000L
        assertNull(controller.onLuxSample(1.0f))

        // Only 14s elapsed since restart of dark window.
        nowMs = 25_000L
        assertNull(controller.onLuxSample(1.0f))

        // Full 15s elapsed now.
        nowMs = 26_000L
        assertEquals(true, controller.onLuxSample(1.0f))
    }

    @Test fun transitionsBackToDayModeAfterBrightHysteresis() {
        var nowMs = 0L
        val controller = AmbientLightController(
            darkThresholdLux = 3f,
            brightThresholdLux = 8f,
            hysteresisMs = 15_000L,
            clockMs = { nowMs },
        )

        assertNull(controller.onLuxSample(1.0f))
        nowMs = 15_000L
        assertEquals(true, controller.onLuxSample(1.0f))

        // Deadband does not leave night mode.
        nowMs = 20_000L
        assertNull(controller.onLuxSample(7.5f))
        nowMs = 40_000L
        assertNull(controller.onLuxSample(8.0f))

        // Strictly above brightThresholdLux starts day timer.
        nowMs = 41_000L
        assertNull(controller.onLuxSample(12.0f))

        // Dip cancels pending day transition.
        nowMs = 50_000L
        assertNull(controller.onLuxSample(5.0f))

        // Restart bright window.
        nowMs = 52_000L
        assertNull(controller.onLuxSample(15.0f))
        nowMs = 66_999L
        assertNull(controller.onLuxSample(15.0f))
        nowMs = 67_000L
        assertEquals(false, controller.onLuxSample(15.0f))
    }

    @Test fun ignoresNegativeAndNaNSamples() {
        var nowMs = 0L
        val controller = AmbientLightController(
            darkThresholdLux = 3f,
            brightThresholdLux = 8f,
            hysteresisMs = 15_000L,
            clockMs = { nowMs },
        )

        assertNull(controller.onLuxSample(Float.NaN))
        assertNull(controller.onLuxSample(-1f))
        nowMs = 20_000L
        assertNull(controller.onLuxSample(Float.NaN))
    }
}
