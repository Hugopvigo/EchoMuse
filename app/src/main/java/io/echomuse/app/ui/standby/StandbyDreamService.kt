package io.echomuse.app.ui.standby

import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.widget.FrameLayout
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import io.echomuse.app.ui.clocks.StandbyClockData
import io.echomuse.app.ui.clocks.StandbyClockView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Low-power screensaver displaying StandbyClockView with minute-by-minute anti burn-in wander.
 */
class StandbyDreamService : DreamService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val secFormat = SimpleDateFormat("ss", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    private val wanderOffsets = arrayOf(
        0f to 0f,
        6f to -4f,
        -5f to 5f,
        4f to 4f,
        -6f to -3f,
    )

    private var clockView: StandbyClockView? = null
    private var wanderIndex = 0
    private var dreaming = false

    private val minuteTick = object : Runnable {
        override fun run() {
            if (!dreaming) return
            updateClock(applyWander = true)
            val now = System.currentTimeMillis()
            val delayMs = (60_000L - (now % 60_000L)).coerceAtLeast(1_000L)
            mainHandler.postDelayed(this, delayMs)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false

        val view = StandbyClockView(this)
        clockView = view
        val container = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        setContentView(container)
        updateClock(applyWander = false)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        dreaming = true
        mainHandler.removeCallbacks(minuteTick)
        updateClock(applyWander = false)
        val now = System.currentTimeMillis()
        val delayMs = (60_000L - (now % 60_000L)).coerceAtLeast(1_000L)
        mainHandler.postDelayed(minuteTick, delayMs)
    }

    override fun onDreamingStopped() {
        dreaming = false
        mainHandler.removeCallbacks(minuteTick)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        dreaming = false
        mainHandler.removeCallbacks(minuteTick)
        clockView = null
        super.onDetachedFromWindow()
    }

    private fun updateClock(applyWander: Boolean) {
        val view = clockView ?: return
        val now = Date()
        val data = StandbyClockData(
            timeText = timeFormat.format(now),
            secondsText = secFormat.format(now),
            dateText = dateFormat.format(now),
        )
        // Use NIGHT_RED during late hours (22:00..06:59) and OBSIDIAN otherwise
        val hour = data.timeText.substringBefore(':').toIntOrNull() ?: 0
        val useNightRed = hour >= 22 || hour < 7
        val style = if (useNightRed) ClockStyle.NIGHT_RED else ClockStyle.OVERLAP
        val skin = if (useNightRed) ClockSkin.NIGHT_RED else ClockSkin.OBSIDIAN
        view.update(style, skin, data)

        if (applyWander) {
            wanderIndex = (wanderIndex + 1) % wanderOffsets.size
            val (dx, dy) = wanderOffsets[wanderIndex]
            view.translationX = dx
            view.translationY = dy
        }
    }
}
