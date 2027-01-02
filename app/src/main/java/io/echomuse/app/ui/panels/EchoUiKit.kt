package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R

/**
 * Shared Obsidian Mint design tokens for all EchoMuse menus, drawers, and overlays.
 * Clock faces continue to use their own ThemePalette from ClockThemeEngine.
 */
object EchoUiTokens {
    const val BG = 0xFF0B1120.toInt()
    const val BG_OVERLAY = 0xF00B1120.toInt()
    const val BG_SCRIM = 0xB8050810.toInt()

    const val CARD = 0xFF131C30.toInt()
    const val CARD_ACTIVE = 0xFF17273D.toInt()
    const val TAB_ACTIVE = 0xFF1D2B46.toInt()
    const val SURFACE_PILL = 0xFF19243B.toInt()
    const val INPUT_BG = 0xFF0E1628.toInt()

    const val BORDER = 0xFF283754.toInt()
    const val BORDER_SOFT = 0xFF1F2D47.toInt()
    const val DIVIDER = 0x2694A3B8.toInt()

    const val ACCENT = 0xFF58E4D3.toInt()
    const val ACCENT_MUTED = 0xD958E4D3.toInt()
    const val ACCENT_SOFT = 0x2658E4D3.toInt()
    const val ACCENT_BORDER = 0x8058E4D3.toInt()
    const val ON_ACCENT = 0xFF071318.toInt()

    const val TEXT_PRIMARY = 0xFFF1F5F9.toInt()
    const val TEXT_SECONDARY = 0xFFE2E8F0.toInt()
    const val TEXT_MUTED = 0xFF8B9BB8.toInt()
    const val TEXT_HINT = 0xFF6B7D9E.toInt()

    const val DANGER_BG = 0x38EF4444.toInt()
    const val DANGER_BORDER = 0x8CF87171.toInt()
    const val DANGER_TEXT = 0xFFFCA5A5.toInt()

    const val RIPPLE_LIGHT = 0x33FFFFFF
    const val RIPPLE_DARK = 0x26071318

    const val RADIUS_CARD = 20f
    const val RADIUS_TILE = 18f
    const val RADIUS_TAB = 14f
    const val RADIUS_INPUT = 14f
    const val RADIUS_PILL = 999f

    const val TOUCH_MIN_HEIGHT_DP = 46
    const val CLOSE_BTN_SIZE_DP = 44
    const val STEPPER_BTN_SIZE_DP = 44
}

enum class EchoPillStyle {
    PRIMARY,
    SECONDARY,
    DANGER,
    DASHED,
}

/**
 * Shared touch-first UI primitives for EchoMuse menus and overlays.
 * Tuned for Echo Show 5 (960x480) and mobile touchscreens with generous tap targets (>= 44-48dp).
 */
object EchoUiKit {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpf(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun rounded(
        context: Context,
        fill: Int,
        radiusDp: Float,
        stroke: Int = 0,
        strokeWidthDp: Int = 1,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpf(context, radiusDp)
        setColor(fill)
        if (stroke != 0) setStroke(dp(context, strokeWidthDp), stroke)
    }

    fun dashedRounded(
        context: Context,
        radiusDp: Float = EchoUiTokens.RADIUS_PILL,
        stroke: Int = EchoUiTokens.BORDER,
        fill: Int = 0x00000000,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpf(context, radiusDp)
        setColor(fill)
        setStroke(dp(context, 1).coerceAtLeast(2), stroke, dpf(context, 6f), dpf(context, 5f))
    }

    fun rippleRounded(
        context: Context,
        fill: Int,
        radiusDp: Float,
        stroke: Int = 0,
        strokeWidthDp: Int = 1,
        ripple: Int = EchoUiTokens.RIPPLE_LIGHT,
    ): Drawable = RippleDrawable(
        ColorStateList.valueOf(ripple),
        rounded(context, fill, radiusDp, stroke, strokeWidthDp),
        null,
    )

    fun rippleCircle(
        context: Context,
        fill: Int = EchoUiTokens.SURFACE_PILL,
        stroke: Int = EchoUiTokens.BORDER,
        strokeWidthDp: Int = 1,
        ripple: Int = EchoUiTokens.RIPPLE_LIGHT,
    ): Drawable = RippleDrawable(
        ColorStateList.valueOf(ripple),
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (stroke != 0) setStroke(dp(context, strokeWidthDp), stroke)
        },
        null,
    )

    /**
     * Unified 44dp circular close button with vector ic_close icon.
     */
    fun closeButton(
        context: Context,
        contentDesc: String = context.getString(R.string.cd_close),
        onClick: () -> Unit,
    ): FrameLayout = FrameLayout(context).apply {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = true
        background = rippleCircle(context, EchoUiTokens.SURFACE_PILL, EchoUiTokens.BORDER)
        setOnClickListener { onClick() }
        addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_close)
                imageTintList = ColorStateList.valueOf(EchoUiTokens.TEXT_SECONDARY)
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            FrameLayout.LayoutParams(dp(context, 18), dp(context, 18), Gravity.CENTER),
        )
    }

    /**
     * Unified circular action / stepper button (e.g. "−", "+", "▶", "★").
     */
    fun circleButton(
        context: Context,
        symbol: String,
        primary: Boolean = false,
        danger: Boolean = false,
        textSizeSp: Float = 18f,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = symbol
        textSize = textSizeSp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        styleCircleButton(context, this, primary, danger)
        setOnClickListener { onClick() }
    }

    fun styleCircleButton(
        context: Context,
        view: TextView,
        primary: Boolean = false,
        danger: Boolean = false,
    ) {
        when {
            primary -> {
                view.setTextColor(EchoUiTokens.ON_ACCENT)
                view.background = rippleCircle(
                    context,
                    EchoUiTokens.ACCENT,
                    EchoUiTokens.ACCENT,
                    ripple = EchoUiTokens.RIPPLE_DARK,
                )
            }
            danger -> {
                view.setTextColor(EchoUiTokens.DANGER_TEXT)
                view.background = rippleCircle(context, EchoUiTokens.DANGER_BG, EchoUiTokens.DANGER_BORDER)
            }
            else -> {
                view.setTextColor(EchoUiTokens.TEXT_PRIMARY)
                view.background = rippleCircle(context, EchoUiTokens.SURFACE_PILL, EchoUiTokens.BORDER)
            }
        }
    }

    /**
     * Unified full-pill tactile button (minHeight 46dp by default).
     */
    fun pillButton(
        context: Context,
        label: String,
        style: EchoPillStyle = EchoPillStyle.SECONDARY,
        minHeightDp: Int = EchoUiTokens.TOUCH_MIN_HEIGHT_DP,
        textSizeSp: Float = 14f,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        textSize = textSizeSp
        gravity = Gravity.CENTER
        minHeight = dp(context, minHeightDp)
        minWidth = dp(context, 52)
        setPadding(dp(context, 18), dp(context, 10), dp(context, 18), dp(context, 10))
        isClickable = true
        isFocusable = true
        stylePillButton(context, this, style)
        setOnClickListener { onClick() }
    }

    fun stylePillButton(context: Context, view: TextView, style: EchoPillStyle) {
        when (style) {
            EchoPillStyle.PRIMARY -> {
                view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                view.setTextColor(EchoUiTokens.ON_ACCENT)
                view.background = rippleRounded(
                    context,
                    EchoUiTokens.ACCENT,
                    EchoUiTokens.RADIUS_PILL,
                    EchoUiTokens.ACCENT,
                    ripple = EchoUiTokens.RIPPLE_DARK,
                )
            }
            EchoPillStyle.SECONDARY -> {
                view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                view.setTextColor(EchoUiTokens.TEXT_SECONDARY)
                view.background = rippleRounded(
                    context,
                    EchoUiTokens.SURFACE_PILL,
                    EchoUiTokens.RADIUS_PILL,
                    EchoUiTokens.BORDER,
                )
            }
            EchoPillStyle.DANGER -> {
                view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                view.setTextColor(EchoUiTokens.DANGER_TEXT)
                view.background = rippleRounded(
                    context,
                    EchoUiTokens.DANGER_BG,
                    EchoUiTokens.RADIUS_PILL,
                    EchoUiTokens.DANGER_BORDER,
                )
            }
            EchoPillStyle.DASHED -> {
                view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                view.setTextColor(EchoUiTokens.TEXT_PRIMARY)
                view.background = RippleDrawable(
                    ColorStateList.valueOf(EchoUiTokens.RIPPLE_LIGHT),
                    dashedRounded(context, EchoUiTokens.RADIUS_PILL, EchoUiTokens.BORDER),
                    null,
                )
            }
        }
    }

    /**
     * Large squircle mode tile (icon + bold label) for 2-up binary choices (e.g. Voice / Video).
     */
    class ModeTileView(
        context: Context,
        iconRes: Int,
        label: String,
        initialSelected: Boolean,
        onClick: () -> Unit,
    ) : LinearLayout(context) {
        private val iconView = ImageView(context)
        private val labelView = TextView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 78)
            setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
            isClickable = true
            isFocusable = true

            iconView.apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            labelView.apply {
                text = label
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }

            addView(
                iconView,
                LayoutParams(dp(context, 24), dp(context, 24)).apply {
                    bottomMargin = dp(context, 6)
                },
            )
            addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

            setSelectedState(initialSelected)
            setOnClickListener { onClick() }
        }

        fun setSelectedState(selected: Boolean) {
            if (selected) {
                iconView.imageTintList = ColorStateList.valueOf(EchoUiTokens.ON_ACCENT)
                labelView.setTextColor(EchoUiTokens.ON_ACCENT)
                background = rippleRounded(
                    context,
                    EchoUiTokens.ACCENT,
                    EchoUiTokens.RADIUS_TILE,
                    EchoUiTokens.ACCENT,
                    ripple = EchoUiTokens.RIPPLE_DARK,
                )
            } else {
                iconView.imageTintList = ColorStateList.valueOf(EchoUiTokens.TEXT_SECONDARY)
                labelView.setTextColor(EchoUiTokens.TEXT_SECONDARY)
                background = rippleRounded(
                    context,
                    EchoUiTokens.SURFACE_PILL,
                    EchoUiTokens.RADIUS_TILE,
                    EchoUiTokens.BORDER,
                )
            }
        }
    }

    /**
     * Rounded translucent glass-style card container (20dp radius, 1dp border).
     */
    fun glassCard(
        context: Context,
        paddingHDp: Int = 16,
        paddingVDp: Int = 14,
        active: Boolean = false,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(
            context,
            if (active) EchoUiTokens.CARD_ACTIVE else EchoUiTokens.CARD,
            EchoUiTokens.RADIUS_CARD,
            if (active) EchoUiTokens.ACCENT_BORDER else EchoUiTokens.BORDER,
        )
        setPadding(
            dp(context, paddingHDp),
            dp(context, paddingVDp),
            dp(context, paddingHDp),
            dp(context, paddingVDp),
        )
    }

    /**
     * Styled single-line input field matching Obsidian Mint cards.
     */
    fun inputField(
        context: Context,
        hintText: String,
        initial: String,
        secret: Boolean = false,
    ): EditText = EditText(context).apply {
        hint = hintText
        setText(initial)
        textSize = 14f
        minHeight = dp(context, EchoUiTokens.TOUCH_MIN_HEIGHT_DP)
        setTextColor(EchoUiTokens.TEXT_PRIMARY)
        setHintTextColor(EchoUiTokens.TEXT_HINT)
        background = rounded(
            context,
            EchoUiTokens.INPUT_BG,
            EchoUiTokens.RADIUS_INPUT,
            EchoUiTokens.BORDER,
        )
        setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
        isSingleLine = true
        if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    fun hairlineDivider(context: Context): View = View(context).apply {
        setBackgroundColor(EchoUiTokens.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 1).coerceAtLeast(1),
        )
    }
}
