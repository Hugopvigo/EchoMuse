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
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R

/**
 * Full-screen high-contrast ringing alarm overlay for 960x480 Echo Show 5.
 */
class AlarmRingView(context: Context) : LinearLayout(context) {
    var onStop: (() -> Unit)? = null
    var onSnooze: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val kickerView = TextView(context)
    private val timeView = TextView(context)
    private val labelView = TextView(context)
    private val stopButton = TextView(context)
    private val snoozeButton = TextView(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xF5070709.toInt())
        setPadding(dp(36), dp(24), dp(36), dp(28))
        isClickable = true
        isFocusable = true

        kickerView.apply {
            text = context.getString(R.string.alarm_kicker)
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFF6B57.toInt())
            letterSpacing = 0.2f
            gravity = Gravity.CENTER
        }
        addView(kickerView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        timeView.apply {
            text = "07:00"
            textSize = 84f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        addView(timeView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        labelView.apply {
            text = ""
            textSize = 24f
            setTextColor(0xFFD9DEE7.toInt())
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        addView(labelView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(28)
        })

        val actionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }

        stopButton.apply {
            text = context.getString(R.string.alarm_stop)
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFFD92D20.toInt(), 20f, 0xFFFF6B57.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onStop?.invoke() }
        }
        actionsRow.addView(stopButton, LayoutParams(0, dp(88), 1f).apply {
            marginEnd = dp(18)
        })

        snoozeButton.apply {
            text = context.getString(R.string.alarm_snooze_9m)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF1A1200.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFFF5A623.toInt(), 20f, 0xFFFFCC66.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onSnooze?.invoke() }
        }
        actionsRow.addView(snoozeButton, LayoutParams(0, dp(88), 1f))

        addView(actionsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun show(timeText: String, label: String = "") {
        timeView.text = timeText
        if (label.isNotBlank()) {
            labelView.text = label
            labelView.visibility = View.VISIBLE
        } else {
            labelView.text = ""
            labelView.visibility = View.GONE
        }
    }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fill)
            setStroke(dp(2), stroke)
        }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
