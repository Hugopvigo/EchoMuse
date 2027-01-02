package io.echomuse.app.ui.panels

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Lightweight, zero-allocation modern pill toggle switch tuned for Echo Show 5 & mobile touch.
 * Visual track is 48x28dp centered inside a comfortable 56x44dp touch target.
 */
class PillSwitchView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()

    private var checked: Boolean = false
    private var progress: Float = 0f
    private var animator: ValueAnimator? = null

    var onCheckedChange: ((Boolean) -> Unit)? = null

    var isChecked: Boolean
        get() = checked
        set(value) = setChecked(value, animate = false)

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            setChecked(!checked, animate = true)
            onCheckedChange?.invoke(checked)
        }
    }

    fun setChecked(value: Boolean, animate: Boolean = false) {
        if (checked == value && (!animate || (progress == (if (value) 1f else 0f)))) return
        checked = value
        val target = if (value) 1f else 0f
        animator?.cancel()
        if (animate && isAttachedToWindow) {
            animator = ValueAnimator.ofFloat(progress, target).apply {
                duration = 160L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            progress = target
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(56), dp(44))
    }

    override fun onDraw(canvas: Canvas) {
        val tw = dpf(48f)
        val th = dpf(28f)
        val left = (width - tw) * 0.5f
        val top = (height - th) * 0.5f
        trackRect.set(left, top, left + tw, top + th)
        val radius = th * 0.5f

        trackPaint.color = blendColor(COLOR_TRACK_OFF, COLOR_TRACK_ON, progress)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        borderPaint.strokeWidth = dpf(1f)
        borderPaint.color = blendColor(COLOR_BORDER_OFF, COLOR_TRACK_ON, progress)
        canvas.drawRoundRect(trackRect, radius, radius, borderPaint)

        val thumbR = dpf(10f)
        val pad = dpf(4f)
        val cx = left + pad + thumbR + (tw - 2f * (pad + thumbR)) * progress
        val cy = top + th * 0.5f
        thumbPaint.color = blendColor(COLOR_THUMB_OFF, COLOR_THUMB_ON, progress)
        canvas.drawCircle(cx, cy, thumbR, thumbPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun blendColor(from: Int, to: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = ((from ushr 24) + (((to ushr 24) - (from ushr 24)) * f)).toInt()
        val r = (((from ushr 16) and 0xFF) + ((((to ushr 16) and 0xFF) - ((from ushr 16) and 0xFF)) * f)).toInt()
        val g = (((from ushr 8) and 0xFF) + ((((to ushr 8) and 0xFF) - ((from ushr 8) and 0xFF)) * f)).toInt()
        val b = ((from and 0xFF) + (((to and 0xFF) - (from and 0xFF)) * f)).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        private const val COLOR_TRACK_OFF = EchoUiTokens.SURFACE_PILL
        private const val COLOR_BORDER_OFF = EchoUiTokens.BORDER
        private const val COLOR_TRACK_ON = EchoUiTokens.ACCENT
        private const val COLOR_THUMB_OFF = EchoUiTokens.TEXT_PRIMARY
        private const val COLOR_THUMB_ON = EchoUiTokens.ON_ACCENT
    }
}

/**
 * Unified pill segmented control (e.g. "Voice | Video", "10 s | 15 s | 25 s", "Style | Palette").
 */
class SegmentedPillView(
    context: Context,
    labels: List<String>,
    initialIndex: Int = 0,
    private val onSelected: (Int) -> Unit,
) : LinearLayout(context) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val buttons = ArrayList<TextView>(labels.size)
    private var selectedIndex: Int = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(EchoUiTokens.SURFACE_PILL)
            setStroke(dp(1), EchoUiTokens.BORDER)
        }

        labels.forEachIndexed { idx, label ->
            val btn = TextView(context).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(40)
                minWidth = dp(56)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (selectedIndex != idx) {
                        setSelectedIndex(idx)
                        onSelected(idx)
                    }
                }
            }
            buttons.add(btn)
            addView(
                btn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    if (idx < labels.lastIndex) marginEnd = dp(2)
                },
            )
        }
        applyStyles()
    }

    fun setSelectedIndex(index: Int) {
        val clamped = index.coerceIn(0, (buttons.size - 1).coerceAtLeast(0))
        if (selectedIndex == clamped) return
        selectedIndex = clamped
        applyStyles()
    }

    private fun applyStyles() {
        buttons.forEachIndexed { idx, btn ->
            val active = idx == selectedIndex
            btn.setTextColor(if (active) EchoUiTokens.ON_ACCENT else EchoUiTokens.TEXT_MUTED)
            val fill = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * density
                setColor(if (active) EchoUiTokens.ACCENT else 0x00000000)
            }
            btn.background = RippleDrawable(
                ColorStateList.valueOf(if (active) EchoUiTokens.RIPPLE_DARK else EchoUiTokens.RIPPLE_LIGHT),
                fill,
                null,
            )
        }
    }
}

/**
 * Tiny split-color circular swatch showing a clock palette's background and accent colors.
 */
class ColorSwatchDotView(
    context: Context,
    private val primaryColor: Int,
    private val accentColor: Int,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x55FFFFFF
    }
    private val oval = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sz = dp(12)
        setMeasuredDimension(sz, sz)
    }

    override fun onDraw(canvas: Canvas) {
        val pad = dpf(1f)
        oval.set(pad, pad, width - pad, height - pad)
        paint.color = primaryColor
        canvas.drawArc(oval, 135f, 180f, true, paint)
        paint.color = accentColor
        canvas.drawArc(oval, 315f, 180f, true, paint)
        strokePaint.strokeWidth = dpf(1f)
        canvas.drawOval(oval, strokePaint)
    }
}
