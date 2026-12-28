package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.service.FocusPhase
import io.echomuse.app.service.FocusState
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette
import java.util.Locale

/**
 * Full-screen 960x480 landscape Focus / Pomodoro overlay with big readable countdown,
 * progress bar, preset chips (25m / 50m / 5m break), Pause/Resume, and Minimize/Stop.
 */
class FocusPanelView(context: Context) : FrameLayout(context) {
    var onStartFocus: ((minutes: Int, breakMinutes: Int) -> Unit)? = null
    var onStartBreak: ((minutes: Int) -> Unit)? = null
    var onTogglePause: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onMinimize: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val badgeView = TextView(context)
    private val dndView = TextView(context)
    private val timerView = TextView(context)
    private val subtitleView = TextView(context)
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val pauseBtn = TextView(context)
    private val stopBtn = TextView(context)
    private val breakBtn = TextView(context)
    private val minBtn = TextView(context)
    private val preset25Btn = TextView(context)
    private val preset50Btn = TextView(context)
    private val presetBreakBtn = TextView(context)
    private val presetsRow = LinearLayout(context)
    private val activeRow = LinearLayout(context)

    private var accentColor = 0xFF58E4D3.toInt()
    private var accentTextColor = 0xFF071318.toInt()
    private var primaryTextColor = 0xFFF6F8FC.toInt()
    private var secondaryTextColor = 0xFF9EB0CC.toInt()
    private var secondaryBtnFill = 0xFF1F2B44.toInt()
    private var secondaryBtnStroke = 0xFF3A4B6E.toInt()
    private var lastPhase: FocusPhase = FocusPhase.IDLE

    init {
        setBackgroundColor(0xF5070B12.toInt())
        setPadding(dp(32), dp(20), dp(32), dp(24))
        isClickable = true
        isFocusable = true

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // Top bar: phase badge + DND indicator + minimize button
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        badgeView.apply {
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF071318.toInt())
            background = rounded(0xFF58E4D3.toInt(), 14f, 0xFF58E4D3.toInt())
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        topBar.addView(badgeView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        dndView.apply {
            text = context.getString(R.string.focus_dnd_badge)
            textSize = 13f
            setTextColor(0xFFA7B7D6.toInt())
            setPadding(dp(14), 0, dp(14), 0)
        }
        topBar.addView(dndView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        setupActionButton(minBtn, context.getString(R.string.focus_minimize), primary = false) {
            onMinimize?.invoke()
        }
        topBar.addView(minBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        root.addView(topBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Giant countdown
        timerView.apply {
            text = "25:00"
            textSize = 112f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(0xFFF6F8FC.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        root.addView(
            timerView,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            },
        )

        subtitleView.apply {
            textSize = 18f
            setTextColor(0xFF9EB0CC.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        root.addView(
            subtitleView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            },
        )

        progressBar.apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(0xFF58E4D3.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0xFF1F2A3D.toInt())
        }
        root.addView(
            progressBar,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(12)).apply {
                bottomMargin = dp(24)
            },
        )

        // Presets row (visible when IDLE or COMPLETED)
        setupActionButton(preset25Btn, context.getString(R.string.focus_preset_25), primary = true) {
            onStartFocus?.invoke(25, 5)
        }
        setupActionButton(preset50Btn, context.getString(R.string.focus_preset_50), primary = false) {
            onStartFocus?.invoke(50, 10)
        }
        setupActionButton(presetBreakBtn, context.getString(R.string.focus_preset_break), primary = false) {
            onStartBreak?.invoke(5)
        }
        presetsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(
                preset25Btn,
                LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(12) },
            )
            addView(
                preset50Btn,
                LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(12) },
            )
            addView(
                presetBreakBtn,
                LinearLayout.LayoutParams(0, dp(64), 1f),
            )
        }
        root.addView(presetsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Active controls row (visible when FOCUS or BREAK)
        activeRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        pauseBtn.apply {
            setupActionButton(this, context.getString(R.string.focus_pause), primary = true) {
                onTogglePause?.invoke()
            }
        }
        breakBtn.apply {
            setupActionButton(this, context.getString(R.string.focus_take_break), primary = false) {
                onStartBreak?.invoke(5)
            }
        }
        stopBtn.apply {
            setupActionButton(this, context.getString(R.string.focus_stop), primary = false, danger = true) {
                onStop?.invoke()
            }
        }
        activeRow.addView(pauseBtn, LinearLayout.LayoutParams(0, dp(64), 1.2f).apply { marginEnd = dp(12) })
        activeRow.addView(breakBtn, LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(12) })
        activeRow.addView(stopBtn, LinearLayout.LayoutParams(0, dp(64), 1f))
        root.addView(activeRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun applyPalette(palette: ThemePalette) {
        accentColor = palette.accent
        primaryTextColor = palette.primaryText
        secondaryTextColor = palette.secondaryText
        secondaryBtnFill = palette.cardBg
        secondaryBtnStroke = palette.divider

        val r = (accentColor ushr 16) and 0xFF
        val g = (accentColor ushr 8) and 0xFF
        val b = accentColor and 0xFF
        val isBrightAccent = (r * 299 + g * 587 + b * 114) > 135000
        accentTextColor = if (isBrightAccent) 0xFF071318.toInt() else 0xFFFFFFFF.toInt()

        setBackgroundColor(ClockThemeEngine.withAlpha(palette.bgTop, 0xF5))
        timerView.setTextColor(primaryTextColor)
        dndView.setTextColor(secondaryTextColor)
        subtitleView.setTextColor(secondaryTextColor)

        progressBar.progressTintList = ColorStateList.valueOf(accentColor)
        progressBar.progressBackgroundTintList = ColorStateList.valueOf(palette.divider)

        if (lastPhase == FocusPhase.IDLE || lastPhase == FocusPhase.FOCUS) {
            badgeView.setTextColor(accentTextColor)
            badgeView.background = rounded(accentColor, 14f, accentColor)
        }

        styleButton(preset25Btn, primary = true)
        styleButton(pauseBtn, primary = true)
        styleButton(minBtn, primary = false)
        styleButton(preset50Btn, primary = false)
        styleButton(presetBreakBtn, primary = false)
        styleButton(breakBtn, primary = false)
    }

    fun render(state: FocusState) {
        lastPhase = state.phase
        val displaySec = if (state.phase == FocusPhase.IDLE) state.focusDurationMin * 60 else state.remainingSec
        val mins = displaySec / 60
        val secs = displaySec % 60
        timerView.text = String.format(Locale.ROOT, "%02d:%02d", mins, secs)
        progressBar.progress = (state.progress * 1000f).toInt()

        when (state.phase) {
            FocusPhase.IDLE -> {
                badgeView.text = context.getString(R.string.focus_badge_ready)
                badgeView.setTextColor(accentTextColor)
                badgeView.background = rounded(accentColor, 14f, accentColor)
                dndView.visibility = View.INVISIBLE
                subtitleView.text = context.getString(R.string.focus_subtitle_ready, state.completedBlocks)
                presetsRow.visibility = View.VISIBLE
                activeRow.visibility = View.GONE
            }
            FocusPhase.FOCUS -> {
                badgeView.text = if (state.paused) {
                    context.getString(R.string.focus_badge_paused)
                } else {
                    context.getString(R.string.focus_badge_focus)
                }
                badgeView.setTextColor(accentTextColor)
                badgeView.background = rounded(accentColor, 14f, accentColor)
                dndView.visibility = if (state.isDndActive) View.VISIBLE else View.INVISIBLE
                subtitleView.text = state.label.ifBlank {
                    context.getString(R.string.focus_subtitle_blocks, state.completedBlocks)
                }
                pauseBtn.text = context.getString(if (state.paused) R.string.focus_resume else R.string.focus_pause)
                breakBtn.visibility = View.VISIBLE
                presetsRow.visibility = View.GONE
                activeRow.visibility = View.VISIBLE
            }
            FocusPhase.BREAK -> {
                badgeView.text = context.getString(R.string.focus_badge_break)
                badgeView.setTextColor(0xFF071318.toInt())
                badgeView.background = rounded(0xFFF5A623.toInt(), 14f, 0xFFF5A623.toInt())
                dndView.visibility = View.INVISIBLE
                subtitleView.text = state.label.ifBlank { context.getString(R.string.focus_subtitle_break) }
                pauseBtn.text = context.getString(if (state.paused) R.string.focus_resume else R.string.focus_pause)
                breakBtn.visibility = View.GONE
                presetsRow.visibility = View.GONE
                activeRow.visibility = View.VISIBLE
            }
            FocusPhase.COMPLETED -> {
                badgeView.text = context.getString(R.string.focus_badge_done)
                badgeView.setTextColor(0xFF071318.toInt())
                badgeView.background = rounded(0xFF22C55E.toInt(), 14f, 0xFF22C55E.toInt())
                dndView.visibility = View.INVISIBLE
                subtitleView.text = context.getString(R.string.focus_subtitle_done, state.completedBlocks)
                presetsRow.visibility = View.VISIBLE
                activeRow.visibility = View.GONE
            }
        }
    }

    private fun setupActionButton(view: TextView, label: String, primary: Boolean, danger: Boolean = false, onClick: () -> Unit) {
        view.text = label
        view.textSize = 16f
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        view.gravity = Gravity.CENTER
        view.minHeight = dp(48)
        view.setPadding(dp(16), dp(10), dp(16), dp(10))
        view.isClickable = true
        view.isFocusable = true
        styleButton(view, primary, danger)
        view.setOnClickListener { onClick() }
    }

    private fun styleButton(view: TextView, primary: Boolean, danger: Boolean = false) {
        val (fill, stroke, textCol) = when {
            primary -> Triple(accentColor, accentColor, accentTextColor)
            danger -> Triple(0xFF3A1A1A.toInt(), 0xFF7D2E2A.toInt(), 0xFFFFB4AB.toInt())
            else -> Triple(secondaryBtnFill, secondaryBtnStroke, primaryTextColor)
        }
        view.setTextColor(textCol)
        view.background = rippleRounded(fill, 16f, stroke)
    }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fill)
            setStroke(dp(1), stroke)
        }
}
