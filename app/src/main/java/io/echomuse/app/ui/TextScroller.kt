package io.echomuse.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.ceil

/**
 * Smooth horizontal marquee helper for a pure Android [TextView].
 *
 * Uses 24px horizontal fading edges, 3s start rest, 45px/s [ObjectAnimator] scroll,
 * 1.5s end rest, and a 280ms fade reset. Stops strictly when detached or not shown
 * so hidden views consume 0% CPU.
 */
class TextScroller(private val textView: TextView) {
    companion object {
        const val FADING_EDGE_PX = 24
        const val START_REST_MS = 3_000L
        const val SCROLL_SPEED_PX_PER_SEC = 45f
        const val END_REST_MS = 1_500L
        const val FADE_RESET_MS = 280L

        fun attach(textView: TextView): TextScroller = TextScroller(textView)
    }

    private var scrollAnimator: ObjectAnimator? = null
    private var fadeAnimator: ObjectAnimator? = null
    private var running = false
    private var lastMeasuredWidth = -1
    private var lastTextSnapshot: String = ""

    private val startScrollRunnable = Runnable { beginScrollPhase() }
    private val endRestRunnable = Runnable { beginFadeResetPhase() }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            restart()
        }

        override fun onViewDetachedFromWindow(v: View) {
            stop()
        }
    }

    private val layoutChangeListener =
        View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newWidth = right - left
            val oldWidth = oldRight - oldLeft
            val currentText = textView.text?.toString().orEmpty()
            if (newWidth != oldWidth || newWidth != lastMeasuredWidth || currentText != lastTextSnapshot) {
                lastMeasuredWidth = newWidth
                lastTextSnapshot = currentText
                if (isActiveAndVisible()) {
                    restart()
                } else {
                    stop()
                }
            }
        }

    init {
        configureTextView()
        textView.addOnAttachStateChangeListener(attachListener)
        textView.addOnLayoutChangeListener(layoutChangeListener)
        if (isActiveAndVisible()) {
            restart()
        }
    }

    fun setText(text: CharSequence) {
        val next = text.toString()
        if (textView.text?.toString() != next) {
            textView.text = text
        }
        lastTextSnapshot = next
        if (isActiveAndVisible()) {
            restart()
        } else {
            stop()
        }
    }

    fun start() {
        if (!isActiveAndVisible()) {
            stop()
            return
        }
        if (running) return
        restart()
    }

    fun restart() {
        stop()
        if (!isActiveAndVisible()) return
        if (computeOverflowPx() <= 0) return
        running = true
        textView.postDelayed(startScrollRunnable, START_REST_MS)
    }

    fun stop() {
        running = false
        textView.removeCallbacks(startScrollRunnable)
        textView.removeCallbacks(endRestRunnable)
        scrollAnimator?.let { anim ->
            anim.removeAllListeners()
            anim.cancel()
        }
        scrollAnimator = null
        fadeAnimator?.let { anim ->
            anim.removeAllListeners()
            anim.cancel()
        }
        fadeAnimator = null
        textView.scrollX = 0
        textView.alpha = 1f
    }

    fun detach() {
        stop()
        textView.removeOnAttachStateChangeListener(attachListener)
        textView.removeOnLayoutChangeListener(layoutChangeListener)
    }

    private fun configureTextView() {
        textView.maxLines = 1
        textView.isSingleLine = true
        textView.ellipsize = null
        textView.setHorizontallyScrolling(true)
        textView.isHorizontalFadingEdgeEnabled = true
        textView.setFadingEdgeLength(FADING_EDGE_PX)
    }

    private fun isActiveAndVisible(): Boolean =
        textView.isAttachedToWindow && textView.isShown

    private fun computeOverflowPx(): Int {
        val visibleWidth = textView.width - textView.paddingLeft - textView.paddingRight
        if (visibleWidth <= 0) return 0
        val content = textView.text?.toString().orEmpty()
        if (content.isEmpty()) return 0
        val textWidth = textView.paint.measureText(content)
        return ceil(textWidth - visibleWidth).toInt().coerceAtLeast(0)
    }

    private fun beginScrollPhase() {
        if (!running || !isActiveAndVisible()) {
            stop()
            return
        }
        val overflow = computeOverflowPx()
        if (overflow <= 0) {
            stop()
            return
        }
        val durationMs = ((overflow / SCROLL_SPEED_PX_PER_SEC) * 1_000f).toLong().coerceAtLeast(200L)
        val animator = ObjectAnimator.ofInt(textView, "scrollX", 0, overflow).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || !running || !isActiveAndVisible()) {
                        if (!cancelled) stop()
                        return
                    }
                    textView.postDelayed(endRestRunnable, END_REST_MS)
                }
            })
        }
        scrollAnimator = animator
        animator.start()
    }

    private fun beginFadeResetPhase() {
        if (!running || !isActiveAndVisible()) {
            stop()
            return
        }
        val halfFadeMs = FADE_RESET_MS / 2L
        val fadeOut = ObjectAnimator.ofFloat(textView, View.ALPHA, textView.alpha, 0f).apply {
            duration = halfFadeMs
            interpolator = LinearInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || !running || !isActiveAndVisible()) {
                        if (!cancelled) stop()
                        return
                    }
                    textView.scrollX = 0
                    val fadeIn = ObjectAnimator.ofFloat(textView, View.ALPHA, 0f, 1f).apply {
                        duration = halfFadeMs
                        interpolator = LinearInterpolator()
                        addListener(object : AnimatorListenerAdapter() {
                            private var fadeInCancelled = false

                            override fun onAnimationCancel(animation: Animator) {
                                fadeInCancelled = true
                            }

                            override fun onAnimationEnd(animation: Animator) {
                                if (fadeInCancelled || !running || !isActiveAndVisible()) {
                                    if (!fadeInCancelled) stop()
                                    return
                                }
                                textView.postDelayed(startScrollRunnable, START_REST_MS)
                            }
                        })
                    }
                    fadeAnimator = fadeIn
                    fadeIn.start()
                }
            })
        }
        fadeAnimator = fadeOut
        fadeOut.start()
    }
}
