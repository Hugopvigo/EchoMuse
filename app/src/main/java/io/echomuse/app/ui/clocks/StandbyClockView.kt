package io.echomuse.app.ui.clocks

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

data class StandbyClockData(
    val timeText: String,
    val secondsText: String,
    val dateText: String,
    val weatherTemp: String = "",
    val weatherCondition: String = "",
    val nextAlarmText: String = "",
    val cardTitle: String = "",
    val cardBody: String = "",
    val connectionText: String = "",
    val micMuted: Boolean = false,
    val wakeListening: Boolean = false,
    val sunriseProgress: Float = 0f,
)

/**
 * Zero-allocation Canvas clock supporting OVERLAP, FLIP, DASHBOARD, and NIGHT_RED faces
 * tuned for Echo Show 5 (960x480 landscape, 1 GB RAM).
 */
class StandbyClockView(context: Context) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val monoBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tileRect = RectF()
    private val tileInnerRect = RectF()
    private val pillRect = RectF()
    private val cardRect = RectF()

    private var style: ClockStyle = ClockStyle.OVERLAP
    private var skin: ClockSkin = ClockSkin.OBSIDIAN
    private var palette: ThemePalette = ClockThemeEngine.palette(skin)
    private var data: StandbyClockData = StandbyClockData("00:00", "00", "")

    private var hoursText: String = "00"
    private var minutesText: String = "00"
    private var weatherLine: String = ""
    private var nightAlarmLine: String = ""
    private var statusLabel: String = ""
    private var bgShader: LinearGradient? = null
    private var sunShader: RadialGradient? = null
    private var lastShaderW = 0
    private var lastShaderH = 0
    private var lastSunrise = -1f
    private var lastTopColor = 0
    private var lastBottomColor = 0
    private var lastSunX = -1f
    private var lastSunY = -1f
    private var lastSunRadius = -1f

    fun update(style: ClockStyle, skin: ClockSkin, data: StandbyClockData) {
        if (this.style == style && this.skin == skin && this.data == data) return
        val effectiveSkin = if (style == ClockStyle.NIGHT_RED) ClockSkin.NIGHT_RED else skin
        this.style = style
        this.skin = skin
        this.data = data
        this.palette = ClockThemeEngine.palette(effectiveSkin)

        val colonIdx = data.timeText.indexOf(':')
        if (colonIdx > 0 && colonIdx < data.timeText.lastIndex) {
            hoursText = data.timeText.substring(0, colonIdx)
            minutesText = data.timeText.substring(colonIdx + 1)
        } else {
            hoursText = data.timeText
            minutesText = ""
        }

        weatherLine = when {
            data.weatherTemp.isNotEmpty() && data.weatherCondition.isNotEmpty() ->
                "${data.weatherTemp} · ${data.weatherCondition}"
            data.weatherTemp.isNotEmpty() -> data.weatherTemp
            else -> data.weatherCondition
        }

        nightAlarmLine = if (data.nextAlarmText.isNotEmpty()) data.nextAlarmText else ""
        statusLabel = when {
            data.micMuted -> "MIC OFF"
            data.wakeListening -> "LISTENING"
            data.connectionText.isNotEmpty() -> data.connectionText
            else -> "READY"
        }

        rebuildShadersIfNeeded()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShadersIfNeeded(force = true)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            handler?.removeCallbacksAndMessages(null)
        }
    }

    override fun onDetachedFromWindow() {
        handler?.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun rebuildShadersIfNeeded(force: Boolean = false) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val progress = data.sunriseProgress.coerceIn(0f, 1f)
        val topColor: Int
        val bottomColor: Int
        if (progress > 0f) {
            val (sTop, sBottom) = ClockThemeEngine.sunriseBackground(progress)
            topColor = sTop
            bottomColor = sBottom
        } else {
            topColor = palette.bgTop
            bottomColor = palette.bgBottom
        }

        if (force || w != lastShaderW || h != lastShaderH || topColor != lastTopColor || bottomColor != lastBottomColor) {
            bgShader = LinearGradient(0f, 0f, 0f, h.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
            bgPaint.shader = bgShader
            lastShaderW = w
            lastShaderH = h
            lastTopColor = topColor
            lastBottomColor = bottomColor
        }

        if (progress > 0f) {
            val sunX = w * 0.5f
            val sunY = h * (0.98f - 0.58f * progress)
            val sunRadius = h * (0.28f + 0.34f * progress)
            if (force || progress != lastSunrise || sunX != lastSunX || sunY != lastSunY || sunRadius != lastSunRadius) {
                sunShader = RadialGradient(
                    sunX,
                    sunY,
                    sunRadius,
                    intArrayOf(
                        ClockThemeEngine.withAlpha(0xFFFFF3C4.toInt(), (110 + 135 * progress).toInt()),
                        ClockThemeEngine.withAlpha(0xFFF6C15C.toInt(), (75 + 115 * progress).toInt()),
                        ClockThemeEngine.withAlpha(0xFFC84B11.toInt(), (25 + 65 * progress).toInt()),
                        0x00000000,
                    ),
                    floatArrayOf(0f, 0.28f, 0.62f, 1f),
                    Shader.TileMode.CLAMP,
                )
                sunPaint.shader = sunShader
                lastSunrise = progress
                lastSunX = sunX
                lastSunY = sunY
                lastSunRadius = sunRadius
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val progress = data.sunriseProgress.coerceIn(0f, 1f)
        if (bgShader == null) {
            rebuildShadersIfNeeded(force = true)
        }

        // Background
        if (style == ClockStyle.NIGHT_RED && progress <= 0f) {
            canvas.drawColor(0xFF000000.toInt())
        } else {
            canvas.drawRect(0f, 0f, w, h, bgPaint)
        }

        // Rising sun orb behind digits during sunrise wake
        if (progress > 0f && sunShader != null) {
            val sunX = w * 0.5f
            val sunY = h * (0.98f - 0.58f * progress)
            val sunRadius = h * (0.28f + 0.34f * progress)
            canvas.drawCircle(sunX, sunY, sunRadius, sunPaint)
        }

        when (style) {
            ClockStyle.OVERLAP -> drawOverlap(canvas, w, h, progress)
            ClockStyle.FLIP -> drawFlip(canvas, w, h, progress)
            ClockStyle.DASHBOARD -> drawDashboard(canvas, w, h, progress)
            ClockStyle.NIGHT_RED -> drawNightRed(canvas, w, h, progress)
            ClockStyle.USAGE_METERS -> drawOverlap(canvas, w, h, progress)
        }
    }

    private fun drawOverlap(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val padX = w * 0.055f
        val digitSize = h * 0.66f
        boldPaint.textSize = digitSize
        boldPaint.textAlign = Paint.Align.LEFT

        val primaryColor = if (sunrise > 0.55f) 0xFF1F140A.toInt() else palette.accent
        val secondaryColor = if (sunrise > 0.55f) 0xFF3E220C.toInt() else palette.accentAlt
        val fgColor = if (sunrise > 0.55f) 0xFF21150B.toInt() else palette.primaryText
        val subColor = if (sunrise > 0.55f) 0xFF4A2B11.toInt() else palette.secondaryText

        val hWidth = boldPaint.measureText(hoursText)
        val mWidth = boldPaint.measureText(minutesText)
        val overlap = digitSize * 0.14f
        val totalW = if (minutesText.isNotEmpty()) hWidth + mWidth - overlap else hWidth
        val startX = (w - totalW) * 0.5f - digitSize * 0.04f
        val baseY = h * 0.62f

        // Subtle shadow lift over sunrise sky
        if (sunrise > 0f && sunrise <= 0.55f) {
            boldPaint.color = 0x55000000
            canvas.drawText(hoursText, startX, baseY + 4f, boldPaint)
            if (minutesText.isNotEmpty()) {
                canvas.drawText(minutesText, startX + hWidth - overlap, baseY + 4f, boldPaint)
            }
        }

        // Overlapping bold hour/minute layers
        boldPaint.color = ClockThemeEngine.withAlpha(primaryColor, 228)
        canvas.drawText(hoursText, startX, baseY, boldPaint)

        if (minutesText.isNotEmpty()) {
            boldPaint.color = ClockThemeEngine.withAlpha(secondaryColor, 214)
            canvas.drawText(minutesText, startX + hWidth - overlap, baseY + h * 0.04f, boldPaint)
        }

        // Seconds chip on far right
        if (data.secondsText.isNotEmpty()) {
            monoBoldPaint.textSize = h * 0.11f
            monoBoldPaint.textAlign = Paint.Align.RIGHT
            monoBoldPaint.color = subColor
            canvas.drawText(data.secondsText, w - padX, h * 0.20f, monoBoldPaint)
        }

        // Top-left date & weather
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = h * 0.075f
        textPaint.color = subColor
        if (data.dateText.isNotEmpty()) {
            canvas.drawText(data.dateText, padX, h * 0.15f, textPaint)
        }

        // Bottom metadata bar
        val bottomY = h * 0.89f
        textPaint.textSize = h * 0.068f
        textPaint.color = fgColor
        if (weatherLine.isNotEmpty()) {
            canvas.drawText(weatherLine, padX, bottomY, textPaint)
        }

        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = subColor
            canvas.drawText(data.nextAlarmText, w - padX, bottomY, textPaint)
        }

        drawStatusDot(canvas, padX, h * 0.945f, h * 0.015f, subColor)
    }

    private fun drawFlip(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val padX = w * 0.055f
        val gap = w * 0.032f
        val tileTop = h * 0.19f
        val tileBottom = h * 0.78f
        val tileH = tileBottom - tileTop
        val tileW = (w - padX * 2f - gap) * 0.5f
        val radius = h * 0.05f

        val tileFill = if (sunrise > 0.5f) 0xCC24150A.toInt() else palette.cardBg
        val hingeColor = if (sunrise > 0.5f) 0xFF0E0804.toInt() else palette.bgTop
        val borderColor = if (sunrise > 0.5f) 0x66F6C15C.toInt() else palette.divider
        val digitColor = if (sunrise > 0.5f) 0xFFFFF4DE.toInt() else palette.primaryText
        val metaColor = if (sunrise > 0.5f) 0xFF3E220C.toInt() else palette.secondaryText

        boldPaint.textSize = tileH * 0.76f
        boldPaint.textAlign = Paint.Align.CENTER
        val textOffsetY = -(boldPaint.ascent() + boldPaint.descent()) * 0.5f

        // Left tile (Hours)
        drawFlipTile(canvas, padX, tileTop, padX + tileW, tileBottom, radius, tileFill, borderColor, hingeColor, hoursText, digitColor, textOffsetY)

        // Right tile (Minutes)
        val rightLeft = padX + tileW + gap
        drawFlipTile(canvas, rightLeft, tileTop, rightLeft + tileW, tileBottom, radius, tileFill, borderColor, hingeColor, minutesText, digitColor, textOffsetY)

        // Header date & seconds
        textPaint.textSize = h * 0.068f
        textPaint.color = metaColor
        textPaint.textAlign = Paint.Align.LEFT
        if (data.dateText.isNotEmpty()) {
            canvas.drawText(data.dateText, padX, h * 0.125f, textPaint)
        }
        if (data.secondsText.isNotEmpty()) {
            monoBoldPaint.textSize = h * 0.072f
            monoBoldPaint.textAlign = Paint.Align.RIGHT
            monoBoldPaint.color = palette.accent
            canvas.drawText(data.secondsText, w - padX, h * 0.125f, monoBoldPaint)
        }

        // Footer weather & alarm
        textPaint.textSize = h * 0.064f
        textPaint.color = metaColor
        textPaint.textAlign = Paint.Align.LEFT
        if (weatherLine.isNotEmpty()) {
            canvas.drawText(weatherLine, padX, h * 0.905f, textPaint)
        }
        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(data.nextAlarmText, w - padX, h * 0.905f, textPaint)
        }
    }

    private fun drawFlipTile(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        fillColor: Int,
        borderColor: Int,
        hingeColor: Int,
        label: String,
        digitColor: Int,
        textOffsetY: Float,
    ) {
        tileRect.set(left, top, right, bottom)
        cardPaint.color = fillColor
        canvas.drawRoundRect(tileRect, radius, radius, cardPaint)

        // Upper half subtle highlight
        tileInnerRect.set(left + 2f, top + 2f, right - 2f, (top + bottom) * 0.5f)
        cardPaint.color = 0x10FFFFFF
        canvas.drawRoundRect(tileInnerRect, radius * 0.85f, radius * 0.85f, cardPaint)

        // Digit centered
        boldPaint.color = digitColor
        canvas.drawText(label, (left + right) * 0.5f, (top + bottom) * 0.5f + textOffsetY, boldPaint)

        // Mechanical split-flap center hinge line
        val midY = (top + bottom) * 0.5f
        strokePaint.color = hingeColor
        strokePaint.strokeWidth = 5f
        canvas.drawLine(left + 2f, midY, right - 2f, midY, strokePaint)

        // Hinge side notches
        cardPaint.color = borderColor
        canvas.drawCircle(left + 12f, midY, 5f, cardPaint)
        canvas.drawCircle(right - 12f, midY, 5f, cardPaint)

        // Tile border
        strokePaint.color = borderColor
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(tileRect, radius, radius, strokePaint)
    }

    private fun drawDashboard(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val padX = w * 0.045f
        val padY = h * 0.08f
        val splitX = w * 0.54f

        val fgColor = if (sunrise > 0.55f) 0xFF21150B.toInt() else palette.primaryText
        val subColor = if (sunrise > 0.55f) 0xFF4A2B11.toInt() else palette.secondaryText
        val cardFill = if (sunrise > 0.55f) 0x99FFFFFF.toInt() else palette.cardBg
        val dividerColor = if (sunrise > 0.55f) 0x554A2B11.toInt() else palette.divider

        // Left column: large clock, seconds, date, weather, next alarm
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = h * 0.34f
        boldPaint.color = fgColor
        val timeY = h * 0.43f
        canvas.drawText(data.timeText, padX, timeY, boldPaint)

        if (data.secondsText.isNotEmpty()) {
            val timeWidth = boldPaint.measureText(data.timeText)
            monoBoldPaint.textAlign = Paint.Align.LEFT
            monoBoldPaint.textSize = h * 0.11f
            monoBoldPaint.color = palette.accent
            canvas.drawText(data.secondsText, padX + timeWidth + 12f, timeY - h * 0.14f, monoBoldPaint)
        }

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = h * 0.072f
        textPaint.color = subColor
        if (data.dateText.isNotEmpty()) {
            canvas.drawText(data.dateText, padX, h * 0.55f, textPaint)
        }

        if (weatherLine.isNotEmpty()) {
            boldPaint.textSize = h * 0.095f
            boldPaint.color = palette.accentAlt
            canvas.drawText(weatherLine, padX, h * 0.72f, boldPaint)
        }

        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textSize = h * 0.064f
            textPaint.color = subColor
            canvas.drawText(data.nextAlarmText, padX, h * 0.85f, textPaint)
        }

        // Right column: Muse card + status pill
        cardRect.set(splitX, padY, w - padX, h - padY)
        cardPaint.color = cardFill
        canvas.drawRoundRect(cardRect, 24f, 24f, cardPaint)
        strokePaint.color = dividerColor
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(cardRect, 24f, 24f, strokePaint)

        val innerX = splitX + 26f
        val innerRight = w - padX - 26f
        val maxTextWidth = (innerRight - innerX).coerceAtLeast(40f)

        // Status pill (sized proportionally to display height & label text width)
        textPaint.textSize = h * 0.048f
        textPaint.color = fgColor
        textPaint.textAlign = Paint.Align.LEFT
        val pillH = h * 0.088f
        val pillTop = padY + h * 0.04f
        val dotR = pillH * 0.17f
        val dotX = innerX + pillH * 0.45f
        val textX = dotX + dotR + pillH * 0.32f
        val pillW = (textX - innerX + textPaint.measureText(statusLabel) + pillH * 0.45f)
            .coerceAtMost(maxTextWidth)
        pillRect.set(innerX, pillTop, innerX + pillW, pillTop + pillH)
        val dotColor = when {
            data.micMuted -> 0xFFE5534B.toInt()
            data.wakeListening -> palette.accent
            else -> palette.accentAlt
        }
        cardPaint.color = ClockThemeEngine.withAlpha(dotColor, 48)
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, cardPaint)
        dotPaint.color = dotColor
        val pillCenterY = pillTop + pillH * 0.5f
        canvas.drawCircle(dotX, pillCenterY, dotR, dotPaint)
        val textBaselineY = pillCenterY - (textPaint.ascent() + textPaint.descent()) * 0.5f
        canvas.drawText(statusLabel, textX, textBaselineY, textPaint)

        // Card title
        val title = if (data.cardTitle.isNotEmpty()) data.cardTitle else "Muse"
        boldPaint.textSize = h * 0.084f
        boldPaint.color = fgColor
        boldPaint.textAlign = Paint.Align.LEFT
        drawSingleLineClipped(canvas, title, innerX, padY + h * 0.28f, maxTextWidth, boldPaint)

        // Card body (up to 3 clean lines without allocations)
        val body = if (data.cardBody.isNotEmpty()) data.cardBody else "Di \"Hey Muse\" o toca para hablar."
        textPaint.textSize = h * 0.062f
        textPaint.color = subColor
        drawWrappedLines(canvas, body, innerX, padY + h * 0.41f, maxTextWidth, h * 0.088f, 3, textPaint)

        // Bottom accent rule
        cardPaint.color = palette.accent
        canvas.drawRect(innerX, h - padY - 22f, innerX + 64f, h - padY - 17f, cardPaint)
    }

    private fun drawNightRed(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val digitColor = if (sunrise > 0f) {
            ClockThemeEngine.lerpColor(0xFFCC1100.toInt(), 0xFFFFE6C2.toInt(), sunrise)
        } else {
            0xFFCC1100.toInt()
        }
        val dimColor = if (sunrise > 0f) {
            ClockThemeEngine.lerpColor(0xFF6E0A04.toInt(), 0xFFDDA15E.toInt(), sunrise)
        } else {
            0xFF6E0A04.toInt()
        }

        boldPaint.textAlign = Paint.Align.CENTER
        boldPaint.textSize = h * 0.60f
        boldPaint.color = digitColor
        val offsetY = -(boldPaint.ascent() + boldPaint.descent()) * 0.5f
        canvas.drawText(data.timeText, w * 0.5f, h * 0.49f + offsetY, boldPaint)

        if (nightAlarmLine.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = h * 0.075f
            textPaint.color = dimColor
            canvas.drawText(nightAlarmLine, w * 0.5f, h * 0.86f, textPaint)
        }

        if (data.micMuted) {
            dotPaint.color = 0xFF881100.toInt()
            canvas.drawCircle(w * 0.94f, h * 0.11f, 8f, dotPaint)
        }
    }

    private fun drawStatusDot(canvas: Canvas, cx: Float, cy: Float, r: Float, labelColor: Int) {
        if (!data.micMuted && !data.wakeListening && data.connectionText.isEmpty()) return
        dotPaint.color = when {
            data.micMuted -> 0xFFE5534B.toInt()
            data.wakeListening -> palette.accent
            else -> labelColor
        }
        canvas.drawCircle(cx + r, cy, r, dotPaint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = height * 0.042f
        textPaint.color = labelColor
        canvas.drawText(statusLabel, cx + r * 3.5f, cy + height * 0.015f, textPaint)
    }

    private fun drawSingleLineClipped(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        paint: Paint,
    ) {
        val count = paint.breakText(text, true, maxWidth, null)
        canvas.drawText(text, 0, count, x, y, paint)
    }

    private fun drawWrappedLines(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineStep: Float,
        maxLines: Int,
        paint: Paint,
    ) {
        var offset = 0
        var line = 0
        val len = text.length
        while (offset < len && line < maxLines) {
            while (offset < len && text[offset] == ' ') offset++
            if (offset >= len) break
            val newline = text.indexOf('\n', offset)
            val limit = if (newline >= 0) newline else len
            val measured = paint.breakText(text, offset, limit, true, maxWidth, null)
            if (measured <= 0) break
            var end = offset + measured
            if (end < limit && text[end] != ' ') {
                var space = end - 1
                while (space > offset && text[space] != ' ') space--
                if (space > offset) end = space
            }
            canvas.drawText(text, offset, end, x, startY + line * lineStep, paint)
            offset = if (newline >= 0 && end == newline) newline + 1 else end
            line++
        }
    }
}
