package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette
import java.util.Locale

/**
 * Compact, dp-scaled translucent auto-hiding bottom HUD pill bar for Standby mode.
 * Tuned for Echo Show 5 (960x480, 1 GB RAM) and strictly cancels all timers/animations
 * when hidden or detached so it consumes 0% CPU while idle.
 */
class StandbyHudBarView(context: Context) : FrameLayout(context) {
    var onTalkClick: (() -> Unit)? = null
    var onBrightnessStep: ((delta: Float) -> Unit)? = null
    var onVolumeStep: ((up: Boolean) -> Unit)? = null
    var onFocusClick: (() -> Unit)? = null
    var onDrawerClick: (() -> Unit)? = null
    var onNightToggle: (() -> Unit)? = null
    var onSettingsClick: (() -> Unit)? = null
    var onStudioClick: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * density

    private val pillContainer = LinearLayout(context)
    private val pillBackground = GradientDrawable()

    private val talkBtn: TextView
    private val brightDownBtn: TextView
    private val brightUpBtn: TextView
    private val volDownBtn: TextView
    private val volUpBtn: TextView
    private val studioBtn: TextView
    private val focusBtn: TextView
    private val drawerBtn: TextView
    private val nightBtn: TextView
    private val settingsBtn: TextView

    private val allButtons = ArrayList<TextView>(10)
    private val dividers = ArrayList<View>(3)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var nightActive: Boolean = false
    private var lastTimeoutMs: Long = DEFAULT_TIMEOUT_MS
    private var isHiding: Boolean = false

    private val hideRunnable = Runnable { hideAnimated() }

    init {
        visibility = View.GONE
        alpha = 0f
        clipToPadding = false
        clipChildren = false

        pillContainer.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillBackground
            isClickable = true
            isFocusable = true
            // Tapping a gap inside the pill refreshes the timer instead of falling through
            // to the standby layer and dismissing the bar accidentally.
            setOnClickListener { showTransient(lastTimeoutMs) }
        }

        val isEs = Locale.getDefault().language.equals("es", ignoreCase = true)

        talkBtn = createButton(
            label = "🎙 Muse",
            contentDesc = context.getString(R.string.cd_talk_with_muse),
            minWidthDp = 92,
            isPrimary = true,
        ) {
            onTalkClick?.invoke()
        }

        brightDownBtn = createButton(
            label = "☀−",
            contentDesc = if (isEs) "Bajar brillo" else "Decrease brightness",
            minWidthDp = 54,
        ) {
            onBrightnessStep?.invoke(-BRIGHTNESS_STEP)
            showTransient(lastTimeoutMs)
        }

        brightUpBtn = createButton(
            label = "☀+",
            contentDesc = if (isEs) "Subir brillo" else "Increase brightness",
            minWidthDp = 54,
        ) {
            onBrightnessStep?.invoke(BRIGHTNESS_STEP)
            showTransient(lastTimeoutMs)
        }

        volDownBtn = createButton(
            label = "🔊−",
            contentDesc = if (isEs) "Bajar volumen" else "Volume down",
            minWidthDp = 54,
        ) {
            onVolumeStep?.invoke(false)
            showTransient(lastTimeoutMs)
        }

        volUpBtn = createButton(
            label = "🔊+",
            contentDesc = if (isEs) "Subir volumen" else "Volume up",
            minWidthDp = 54,
        ) {
            onVolumeStep?.invoke(true)
            showTransient(lastTimeoutMs)
        }

        studioBtn = createButton(
            label = "✦ Skins",
            contentDesc = if (isEs) "Esferas y skins" else "Faces and skins",
            minWidthDp = 82,
        ) {
            onStudioClick?.invoke()
        }

        focusBtn = createButton(
            label = "⏱",
            contentDesc = if (isEs) "Modo enfoque" else "Focus mode",
            minWidthDp = 52,
        ) {
            onFocusClick?.invoke()
        }

        drawerBtn = createButton(
            label = "☰",
            contentDesc = if (isEs) "Panel rápido" else "Quick panel",
            minWidthDp = 52,
        ) {
            onDrawerClick?.invoke()
        }

        nightBtn = createButton(
            label = "🌙",
            contentDesc = context.getString(R.string.cd_night_mode),
            minWidthDp = 52,
        ) {
            onNightToggle?.invoke()
            showTransient(lastTimeoutMs)
        }

        settingsBtn = createButton(
            label = "⚙",
            contentDesc = context.getString(R.string.cd_settings),
            minWidthDp = 52,
        ) {
            onSettingsClick?.invoke()
        }

        addHudButton(talkBtn, gapEndDp = 6)
        addDivider()
        addHudButton(brightDownBtn, gapEndDp = 6)
        addHudButton(brightUpBtn, gapEndDp = 6)
        addDivider()
        addHudButton(volDownBtn, gapEndDp = 6)
        addHudButton(volUpBtn, gapEndDp = 6)
        addDivider()
        addHudButton(studioBtn, gapEndDp = 6)
        addHudButton(focusBtn, gapEndDp = 6)
        addHudButton(drawerBtn, gapEndDp = 6)
        addHudButton(nightBtn, gapEndDp = 6)
        addHudButton(settingsBtn, gapEndDp = 0)

        addView(
            pillContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(22)
                marginStart = dp(10)
                marginEnd = dp(10)
            },
        )

        applyPalette(palette)
        setNightActive(false)
    }

    fun applyPalette(palette: ThemePalette) {
        this.palette = palette
        pillBackground.apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(32f)
            setColor(ClockThemeEngine.withAlpha(palette.cardBg, 0xE6))
            setStroke(dp(1), ClockThemeEngine.withAlpha(palette.divider, 0xCC))
        }

        val dividerColor = ClockThemeEngine.withAlpha(palette.divider, 0xAA)
        for (div in dividers) {
            div.setBackgroundColor(dividerColor)
        }

        updateButtonStyles()
    }

    fun setNightActive(active: Boolean) {
        nightActive = active
        nightBtn.text = if (active) "☀" else "🌙"
        nightBtn.contentDescription = context.getString(
            if (active) R.string.cd_normal_brightness else R.string.cd_night_mode,
        )
        updateButtonStyles()
    }

    fun showTransient(timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
        val clampedTimeout = timeoutMs.coerceAtLeast(500L)
        lastTimeoutMs = clampedTimeout
        removeCallbacks(hideRunnable)
        animate().cancel()
        isHiding = false

        if (visibility != View.VISIBLE) {
            visibility = View.VISIBLE
            alpha = 0f
            translationY = dpf(14f)
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(ANIM_IN_MS)
                .start()
        } else if (alpha < 0.99f || translationY != 0f) {
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(ANIM_IN_MS)
                .start()
        }

        postDelayed(hideRunnable, clampedTimeout)
    }

    fun hideNow() {
        cancelTimersAndAnimations()
        isHiding = false
        alpha = 0f
        translationY = 0f
        visibility = View.GONE
    }

    fun isHudVisible(): Boolean = visibility == View.VISIBLE && !isHiding

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            cancelTimersAndAnimations()
        }
    }

    override fun onDetachedFromWindow() {
        cancelTimersAndAnimations()
        super.onDetachedFromWindow()
    }

    private fun hideAnimated() {
        if (visibility != View.VISIBLE) {
            isHiding = false
            return
        }
        isHiding = true
        animate().cancel()
        animate()
            .alpha(0f)
            .translationY(dpf(12f))
            .setDuration(ANIM_OUT_MS)
            .withEndAction {
                isHiding = false
                visibility = View.GONE
                translationY = 0f
            }
            .start()
    }

    private fun cancelTimersAndAnimations() {
        removeCallbacks(hideRunnable)
        animate().cancel()
        isHiding = false
    }

    private fun createButton(
        label: String,
        contentDesc: String,
        minWidthDp: Int,
        isPrimary: Boolean = false,
        onClick: () -> Unit,
    ): TextView {
        val btn = TextView(context).apply {
            text = label
            contentDescription = contentDesc
            textSize = if (isPrimary) 15f else 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            minWidth = dp(minWidthDp)
            setPadding(dp(12), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (isHiding) showTransient(lastTimeoutMs)
                        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(60L).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                    }
                }
                false
            }
            setOnClickListener { onClick() }
        }
        allButtons.add(btn)
        return btn
    }

    private fun addHudButton(btn: TextView, gapEndDp: Int) {
        pillContainer.addView(
            btn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(52)).apply {
                marginEnd = dp(gapEndDp)
            },
        )
    }

    private fun addDivider() {
        val div = View(context)
        dividers.add(div)
        pillContainer.addView(
            div,
            LinearLayout.LayoutParams(dp(1), dp(26)).apply {
                marginEnd = dp(6)
            },
        )
    }

    private fun updateButtonStyles() {
        val normalBg = ClockThemeEngine.withAlpha(palette.bgBottom, 0xCC)
        val normalStroke = ClockThemeEngine.withAlpha(palette.divider, 0x99)
        val rippleColor = ClockThemeEngine.withAlpha(palette.accent, 0x4D)

        val primaryBg = ClockThemeEngine.withAlpha(palette.accent, 0x2E)
        val primaryStroke = ClockThemeEngine.withAlpha(palette.accent, 0xBB)

        val nightActiveBg = ClockThemeEngine.withAlpha(palette.accentAlt, 0x38)
        val nightActiveStroke = ClockThemeEngine.withAlpha(palette.accentAlt, 0xCC)

        for (btn in allButtons) {
            when (btn) {
                talkBtn -> {
                    btn.setTextColor(palette.accent)
                    btn.background = ripplePill(primaryBg, primaryStroke, rippleColor)
                }
                nightBtn -> {
                    if (nightActive) {
                        btn.setTextColor(palette.accentAlt)
                        btn.background = ripplePill(nightActiveBg, nightActiveStroke, rippleColor)
                    } else {
                        btn.setTextColor(palette.primaryText)
                        btn.background = ripplePill(normalBg, normalStroke, rippleColor)
                    }
                }
                studioBtn -> {
                    btn.setTextColor(palette.accentAlt)
                    btn.background = ripplePill(normalBg, normalStroke, rippleColor)
                }
                else -> {
                    btn.setTextColor(palette.primaryText)
                    btn.background = ripplePill(normalBg, normalStroke, rippleColor)
                }
            }
        }
    }

    private fun ripplePill(fillColor: Int, strokeColor: Int, rippleColor: Int): Drawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(26f)
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 9_000L
        private const val BRIGHTNESS_STEP = 0.15f
        private const val ANIM_IN_MS = 160L
        private const val ANIM_OUT_MS = 180L
    }
}
