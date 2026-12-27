package io.echomuse.app.ui.clocks

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import io.echomuse.app.R

data class MeterRow(
    val label: String,
    val percent: Int,
    val resetsAtEpochSec: Long? = null,
)

data class MetersBoard(
    val title: String,
    val note: String = "",
    val rows: List<MeterRow>,
    val receivedAtMs: Long,
)

/**
 * Pure Canvas usage meters screen inspired by wobsoriano/hey-muse.
 * Preallocates all Paint/RectF objects and caches formatted countdown strings outside onDraw().
 */
class UsageMetersView(context: Context) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val trackRect = RectF()
    private val fillRect = RectF()

    private var board: MetersBoard? = null
    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var bgShader: LinearGradient? = null

    private val cachedCountdowns = Array(MAX_ROWS) { "" }
    private val cachedPercentText = Array(MAX_ROWS) { "" }
    private val cachedPercents = IntArray(MAX_ROWS)
    private val cachedLabels = Array(MAX_ROWS) { "" }
    private var visibleRowCount = 0
    private var staleFooter: String = ""

    private val refreshTick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || visibility != VISIBLE) return
            rebuildDynamicStrings()
            invalidate()
            postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    fun setBoard(board: MetersBoard?, palette: ThemePalette) {
        val paletteChanged = this.palette != palette
        val boardChanged = this.board != board
        if (!paletteChanged && !boardChanged) return

        this.board = board
        this.palette = palette
        if (paletteChanged && width > 0 && height > 0) {
            rebuildShader()
        }
        rebuildDynamicStrings()
        updateTicker()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            rebuildShader()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rebuildDynamicStrings()
        updateTicker()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            removeCallbacks(refreshTick)
        } else {
            rebuildDynamicStrings()
            updateTicker()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            removeCallbacks(refreshTick)
        } else {
            rebuildDynamicStrings()
            updateTicker()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refreshTick)
        super.onDetachedFromWindow()
    }

    private fun updateTicker() {
        removeCallbacks(refreshTick)
        if (isAttachedToWindow && visibility == VISIBLE && board != null) {
            postDelayed(refreshTick, REFRESH_INTERVAL_MS)
        }
    }

    private fun rebuildShader() {
        bgShader = LinearGradient(
            0f,
            0f,
            0f,
            height.toFloat(),
            palette.bgTop,
            palette.bgBottom,
            Shader.TileMode.CLAMP,
        )
        bgPaint.shader = bgShader
    }

    private fun rebuildDynamicStrings() {
        val current = board
        if (current == null || current.rows.isEmpty()) {
            visibleRowCount = 0
            staleFooter = ""
            return
        }

        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L
        val count = minOf(current.rows.size, MAX_ROWS)
        visibleRowCount = count

        for (i in 0 until count) {
            val row = current.rows[i]
            val pct = row.percent.coerceIn(0, 100)
            cachedLabels[i] = row.label
            cachedPercents[i] = pct
            cachedPercentText[i] = "$pct%"
            cachedCountdowns[i] = formatCountdown(context, row.resetsAtEpochSec, nowSec)
        }

        val ageMs = (nowMs - current.receivedAtMs).coerceAtLeast(0L)
        staleFooter = if (ageMs >= STALE_AFTER_MS) {
            val mins = ageMs / 60_000L
            if (mins >= 60L) {
                val hrs = mins / 60L
                val remMins = mins % 60L
                context.getString(R.string.meters_updated_hm, hrs, remMins)
            } else {
                context.getString(R.string.meters_updated_m, mins)
            }
        } else {
            ""
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (bgShader == null) {
            rebuildShader()
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val padX = w * 0.055f
        val current = board

        // Header
        titlePaint.textSize = h * 0.088f
        titlePaint.color = palette.primaryText
        titlePaint.textAlign = Paint.Align.LEFT
        val header = current?.title?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.meters_default_title)
        canvas.drawText(header, padX, h * 0.145f, titlePaint)

        if (current != null && current.note.isNotEmpty()) {
            subPaint.textSize = h * 0.048f
            subPaint.color = palette.secondaryText
            subPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(current.note, w - padX, h * 0.145f, subPaint)
        }

        if (visibleRowCount == 0) {
            emptyPaint.textSize = h * 0.072f
            emptyPaint.color = palette.primaryText
            canvas.drawText(context.getString(R.string.meters_waiting_title), w * 0.5f, h * 0.48f, emptyPaint)
            emptyPaint.textSize = h * 0.042f
            emptyPaint.color = palette.secondaryText
            canvas.drawText(context.getString(R.string.meters_waiting_hint), w * 0.5f, h * 0.58f, emptyPaint)
            return
        }

        val listTop = h * 0.23f
        val listBottom = if (staleFooter.isNotEmpty()) h * 0.88f else h * 0.93f
        val rowSlot = (listBottom - listTop) / MAX_ROWS
        val barHeight = rowSlot * 0.34f
        val barRadius = barHeight * 0.5f
        val barWidth = w - padX * 2f

        labelPaint.textSize = h * 0.058f
        labelPaint.textAlign = Paint.Align.LEFT
        valuePaint.textSize = h * 0.062f
        subPaint.textSize = h * 0.044f
        subPaint.textAlign = Paint.Align.RIGHT

        for (i in 0 until visibleRowCount) {
            val top = listTop + i * rowSlot
            val labelY = top + rowSlot * 0.34f
            val pct = cachedPercents[i]

            labelPaint.color = palette.primaryText
            canvas.drawText(cachedLabels[i], padX, labelY, labelPaint)

            val countdown = cachedCountdowns[i]
            valuePaint.color = barColor(pct)
            canvas.drawText(cachedPercentText[i], w - padX, labelY, valuePaint)

            if (countdown.isNotEmpty()) {
                subPaint.color = palette.secondaryText
                canvas.drawText(countdown, w - padX - h * 0.18f, labelY, subPaint)
            }

            val barTop = top + rowSlot * 0.48f
            trackRect.set(padX, barTop, padX + barWidth, barTop + barHeight)
            trackPaint.color = palette.cardBg
            canvas.drawRoundRect(trackRect, barRadius, barRadius, trackPaint)

            if (pct > 0) {
                val filledW = (barWidth * (pct / 100f)).coerceAtLeast(barHeight)
                fillRect.set(padX, barTop, padX + filledW.coerceAtMost(barWidth), barTop + barHeight)
                fillPaint.color = barColor(pct)
                canvas.drawRoundRect(fillRect, barRadius, barRadius, fillPaint)
            }
        }

        if (staleFooter.isNotEmpty()) {
            subPaint.textSize = h * 0.044f
            subPaint.textAlign = Paint.Align.LEFT
            subPaint.color = palette.secondaryText
            canvas.drawText(staleFooter, padX, h * 0.945f, subPaint)
        }
    }

    private fun barColor(percent: Int): Int = when {
        percent >= 90 -> 0xFFE5534B.toInt()
        percent >= 75 -> 0xFFF2B652.toInt()
        else -> palette.accent
    }

    companion object {
        private const val MAX_ROWS = 4
        private const val STALE_AFTER_MS = 15L * 60L * 1000L
        private const val REFRESH_INTERVAL_MS = 30_000L

        internal fun formatCountdown(context: Context, resetsAtEpochSec: Long?, nowEpochSec: Long): String {
            if (resetsAtEpochSec == null) return ""
            val diff = resetsAtEpochSec - nowEpochSec
            if (diff <= 0L) return context.getString(R.string.meters_resets_soon)
            val hours = diff / 3600L
            val minutes = (diff % 3600L) / 60L
            return when {
                hours > 0L -> context.getString(R.string.meters_resets_hm, hours, minutes)
                minutes > 0L -> context.getString(R.string.meters_resets_m, minutes)
                else -> context.getString(R.string.meters_resets_lt1m)
            }
        }

        internal fun formatCountdown(resetsAtEpochSec: Long?, nowEpochSec: Long): String {
            if (resetsAtEpochSec == null) return ""
            val diff = resetsAtEpochSec - nowEpochSec
            if (diff <= 0L) return "Resets soon"
            val hours = diff / 3600L
            val minutes = (diff % 3600L) / 60L
            return when {
                hours > 0L -> "Resets in ${hours}h ${minutes}m"
                minutes > 0L -> "Resets in ${minutes}m"
                else -> "Resets in <1m"
            }
        }
    }
}
