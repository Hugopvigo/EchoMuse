package io.echomuse.app.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

/**
 * Scales a fixed 960x480 Echo Show 5 design surface proportionally to fill any landscape display
 * (1.0x on Echo Show 5 960x480, 1.33x on Echo Show 8 1280x800, 2.25x on POCO F5 2400x1080),
 * centered cleanly with automatic touch-coordinate mapping via ViewGroup scale transform.
 */
internal class Scaled960x480Container(
    context: Context,
    private val content: View,
    backgroundColor: Int = 0xFF0B1123.toInt(),
) : FrameLayout(context) {

    companion object {
        private const val DESIGN_W = 960
        private const val DESIGN_H = 480
    }

    init {
        setBackgroundColor(backgroundColor)
        addView(content, LayoutParams(DESIGN_W, DESIGN_H, Gravity.CENTER))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return
        val scale = minOf(w.toFloat() / DESIGN_W.toFloat(), h.toFloat() / DESIGN_H.toFloat())
        content.pivotX = DESIGN_W / 2f
        content.pivotY = DESIGN_H / 2f
        content.scaleX = scale
        content.scaleY = scale
    }
}
