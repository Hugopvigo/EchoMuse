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
 * Full-screen incoming call overlay triggered when Muse initiates call.request.
 */
class IncomingCallView(context: Context) : LinearLayout(context) {
    var onAnswer: (() -> Unit)? = null
    var onDecline: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val kickerView = TextView(context)
    private val callerView = TextView(context)
    private val reasonView = TextView(context)
    private val answerButton = TextView(context)
    private val declineButton = TextView(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xF5070B10.toInt())
        setPadding(dp(40), dp(24), dp(40), dp(28))
        isClickable = true
        isFocusable = true

        kickerView.apply {
            text = context.getString(R.string.incoming_call_kicker)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF58E4D3.toInt())
            letterSpacing = 0.22f
            gravity = Gravity.CENTER
        }
        addView(kickerView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        callerView.apply {
            text = context.getString(R.string.incoming_call_title)
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF6F8FC.toInt())
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        addView(callerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        reasonView.apply {
            text = ""
            textSize = 21f
            setTextColor(0xFFB9C6D8.toInt())
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        addView(reasonView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(32)
        })

        val actionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }

        answerButton.apply {
            text = context.getString(R.string.incoming_call_answer)
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF062112.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFF22C55E.toInt(), 24f, 0xFF6EE7B7.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onAnswer?.invoke() }
        }
        actionsRow.addView(answerButton, LayoutParams(0, dp(82), 1f).apply {
            marginEnd = dp(20)
        })

        declineButton.apply {
            text = context.getString(R.string.incoming_call_decline)
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFFDC2626.toInt(), 24f, 0xFFFCA5A5.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onDecline?.invoke() }
        }
        actionsRow.addView(declineButton, LayoutParams(0, dp(82), 1f))

        addView(actionsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun show(callerTitle: String = context.getString(R.string.incoming_call_title), reason: String = "") {
        callerView.text = callerTitle.ifBlank { context.getString(R.string.incoming_call_title) }
        if (reason.isNotBlank()) {
            reasonView.text = reason
            reasonView.visibility = View.VISIBLE
        } else {
            reasonView.text = ""
            reasonView.visibility = View.GONE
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
