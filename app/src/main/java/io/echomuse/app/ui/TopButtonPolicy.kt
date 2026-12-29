package io.echomuse.app.ui

/**
 * Classifies Echo Show 5 top privacy button presses (remapped from KEY_POWER to KEYCODE_F12).
 * Short press (< 800 ms) toggles the soft sleep/rest screen; long press (>= 800 ms) is handled
 * by the Echo Show hardware to cut the microphone and toggle the red LED.
 */
object TopButtonPolicy {
    const val SHORT_PRESS_MAX_MS = 800L

    fun isShortPress(holdDurationMs: Long): Boolean =
        holdDurationMs in 0L until SHORT_PRESS_MAX_MS
}
