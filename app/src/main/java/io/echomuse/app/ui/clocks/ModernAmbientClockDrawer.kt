package io.echomuse.app.ui.clocks

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import io.echomuse.app.integrations.HourlyForecast
import io.echomuse.app.ui.AvatarEmotion
import io.echomuse.app.ui.drawExpressiveFace
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure JVM-testable QLOCKTWO-style 11x10 bilingual (ES / EN) word clock engine.
 */
object WordClockGrid {
    const val COLS = 11
    const val ROWS = 10
    const val CELL_COUNT = COLS * ROWS

    // Every row is strictly 11 uppercase characters.
    // Spanish words in natural top-to-bottom, left-to-right reading order:
    // Row 0: ES (0..1), SON (1..3), LA (5..6), LAS (5..7), UNA (8..10)
    // Row 1: DOS (0..2), TRES (3..6), SEIS (7..10)
    // Row 2: CUATRO (0..5), CINCO (6..10)
    // Row 3: SIETE (0..4), OCHO (5..8)
    // Row 4: NUEVE (0..4), DIEZ (5..8)
    // Row 5: ONCE (0..3), DOCE (4..7), Y (10..10)
    // Row 6: MENOS (0..4), CUARTO (5..10)
    // Row 7: VEINTICINCO (0..10), CINCO (6..10)
    // Row 8: VEINTE (0..5), MEDIA (6..10)
    // Row 9: DIEZ (0..3), EN (4..5), PUNTO (6..10)
    val SPANISH_ROWS: Array<String> = arrayOf(
        "ESONELASUNA",
        "DOSTRESSEIS",
        "CUATROCINCO",
        "SIETEOCHOXL",
        "NUEVEDIEZMA",
        "ONCEDOCEMAY",
        "MENOSCUARTO",
        "VEINTICINCO",
        "VEINTEMEDIA",
        "DIEZENPUNTO",
    )

    // English words in natural top-to-bottom, left-to-right reading order:
    // Row 0: IT (0..1), IS (3..4), HALF (6..9)
    // Row 1: TEN (0..2), QUARTER (4..10)
    // Row 2: TWENTY (0..5), FIVE (6..9)
    // Row 3: MINUTES (0..6), TO (8..9)
    // Row 4: PAST (0..3), NINE (7..10)
    // Row 5: ONE (0..2), SIX (3..5), THREE (6..10)
    // Row 6: FOUR (0..3), FIVE (4..7), TWO (8..10)
    // Row 7: EIGHT (0..4), ELEVEN (5..10)
    // Row 8: SEVEN (0..4), TWELVE (5..10)
    // Row 9: TEN (0..2), OCLOCK (5..10)
    val ENGLISH_ROWS: Array<String> = arrayOf(
        "ITLISAHALFM",
        "TENRQUARTER",
        "TWENTYFIVEX",
        "MINUTESKTOX",
        "PASTERUNINE",
        "ONESIXTHREE",
        "FOURFIVETWO",
        "EIGHTELEVEN",
        "SEVENTWELVE",
        "TENSEOCLOCK",
    )

    data class WordClockResult(
        val rows: Array<String>,
        val litMask: BooleanArray,
        val cornerDots: Int,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is WordClockResult) return false
            return cornerDots == other.cornerDots &&
                rows.contentEquals(other.rows) &&
                litMask.contentEquals(other.litMask)
        }

        override fun hashCode(): Int {
            var result = rows.contentHashCode()
            result = 31 * result + litMask.contentHashCode()
            result = 31 * result + cornerDots
            return result
        }
    }

    fun compute(hour24: Int, minute: Int, isSpanish: Boolean): WordClockResult {
        val h24 = ((hour24 % 24) + 24) % 24
        val min = ((minute % 60) + 60) % 60
        val bucket = min / 5 // 0..11
        val cornerDots = min % 5 // 0..4
        val mask = BooleanArray(CELL_COUNT)

        val displayHour24 = if (bucket >= 7) (h24 + 1) % 24 else h24
        val hour12 = when (val mod = displayHour24 % 12) {
            0 -> 12
            else -> mod
        }

        return if (isSpanish) {
            fillSpanish(mask, hour12, bucket)
            WordClockResult(SPANISH_ROWS, mask, cornerDots)
        } else {
            fillEnglish(mask, hour12, bucket)
            WordClockResult(ENGLISH_ROWS, mask, cornerDots)
        }
    }

    private fun fillSpanish(mask: BooleanArray, hour12: Int, bucket: Int) {
        // Singular "ES LA UNA" vs plural "SON LAS ..."
        if (hour12 == 1) {
            light(mask, 0, 0, 2) // ES
            light(mask, 0, 5, 2) // LA
            light(mask, 0, 8, 3) // UNA
        } else {
            light(mask, 0, 1, 3) // SON
            light(mask, 0, 5, 3) // LAS
            when (hour12) {
                2 -> light(mask, 1, 0, 3) // DOS
                3 -> light(mask, 1, 3, 4) // TRES
                4 -> light(mask, 2, 0, 6) // CUATRO
                5 -> light(mask, 2, 6, 5) // CINCO
                6 -> light(mask, 1, 7, 4) // SEIS
                7 -> light(mask, 3, 0, 5) // SIETE
                8 -> light(mask, 3, 5, 4) // OCHO
                9 -> light(mask, 4, 0, 5) // NUEVE
                10 -> light(mask, 4, 5, 4) // DIEZ
                11 -> light(mask, 5, 0, 4) // ONCE
                12 -> light(mask, 5, 4, 4) // DOCE
            }
        }

        when (bucket) {
            0 -> {
                light(mask, 9, 4, 2) // EN
                light(mask, 9, 6, 5) // PUNTO
            }
            1 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 7, 6, 5) // CINCO
            }
            2 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 9, 0, 4) // DIEZ
            }
            3 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 6, 5, 6) // CUARTO
            }
            4 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 8, 0, 6) // VEINTE
            }
            5 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 7, 0, 11) // VEINTICINCO
            }
            6 -> {
                light(mask, 5, 10, 1) // Y
                light(mask, 8, 6, 5) // MEDIA
            }
            7 -> {
                light(mask, 6, 0, 5) // MENOS
                light(mask, 7, 0, 11) // VEINTICINCO
            }
            8 -> {
                light(mask, 6, 0, 5) // MENOS
                light(mask, 8, 0, 6) // VEINTE
            }
            9 -> {
                light(mask, 6, 0, 5) // MENOS
                light(mask, 6, 5, 6) // CUARTO
            }
            10 -> {
                light(mask, 6, 0, 5) // MENOS
                light(mask, 9, 0, 4) // DIEZ
            }
            11 -> {
                light(mask, 6, 0, 5) // MENOS
                light(mask, 7, 6, 5) // CINCO
            }
        }
    }

    private fun fillEnglish(mask: BooleanArray, hour12: Int, bucket: Int) {
        light(mask, 0, 0, 2) // IT
        light(mask, 0, 3, 2) // IS

        when (bucket) {
            0 -> light(mask, 9, 5, 6) // OCLOCK
            1 -> {
                light(mask, 2, 6, 4) // FIVE
                light(mask, 4, 0, 4) // PAST
            }
            2 -> {
                light(mask, 1, 0, 3) // TEN
                light(mask, 4, 0, 4) // PAST
            }
            3 -> {
                light(mask, 1, 4, 7) // QUARTER
                light(mask, 4, 0, 4) // PAST
            }
            4 -> {
                light(mask, 2, 0, 6) // TWENTY
                light(mask, 4, 0, 4) // PAST
            }
            5 -> {
                light(mask, 2, 0, 6) // TWENTY
                light(mask, 2, 6, 4) // FIVE
                light(mask, 4, 0, 4) // PAST
            }
            6 -> {
                light(mask, 0, 6, 4) // HALF
                light(mask, 4, 0, 4) // PAST
            }
            7 -> {
                light(mask, 2, 0, 6) // TWENTY
                light(mask, 2, 6, 4) // FIVE
                light(mask, 3, 8, 2) // TO
            }
            8 -> {
                light(mask, 2, 0, 6) // TWENTY
                light(mask, 3, 8, 2) // TO
            }
            9 -> {
                light(mask, 1, 4, 7) // QUARTER
                light(mask, 3, 8, 2) // TO
            }
            10 -> {
                light(mask, 1, 0, 3) // TEN
                light(mask, 3, 8, 2) // TO
            }
            11 -> {
                light(mask, 2, 6, 4) // FIVE
                light(mask, 3, 8, 2) // TO
            }
        }

        when (hour12) {
            1 -> light(mask, 5, 0, 3) // ONE
            2 -> light(mask, 6, 8, 3) // TWO
            3 -> light(mask, 5, 6, 5) // THREE
            4 -> light(mask, 6, 0, 4) // FOUR
            5 -> light(mask, 6, 4, 4) // FIVE
            6 -> light(mask, 5, 3, 3) // SIX
            7 -> light(mask, 8, 0, 5) // SEVEN
            8 -> light(mask, 7, 0, 5) // EIGHT
            9 -> light(mask, 4, 7, 4) // NINE
            10 -> light(mask, 9, 0, 3) // TEN
            11 -> light(mask, 7, 5, 6) // ELEVEN
            12 -> light(mask, 8, 5, 6) // TWELVE
        }
    }

    private fun light(mask: BooleanArray, row: Int, colStart: Int, length: Int) {
        val base = row * COLS + colStart
        for (i in 0 until length) {
            mask[base + i] = true
        }
    }
}

/**
 * Zero-allocation Canvas helper drawing EchoMuse v2.0's 6 modern ambient clock faces
 * tuned for Echo Show 5 (960x480 landscape, 1 GB RAM).
 */
internal class ModernAmbientClockDrawer {

    // Preallocated paints
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val condensedBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val monoBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    // Preallocated geometry
    private val rectF = RectF()
    private val rectF2 = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val pathA = Path()
    private val pathB = Path()
    private val clipPath = Path()

    // Cached 3-stop sky gradient
    private var skyShader: LinearGradient? = null
    private var lastSkyW = -1f
    private var lastSkyH = -1f
    private var lastSkyTop = 0
    private var lastSkyMid = 0
    private var lastSkyBot = 0
    private val skyColors = IntArray(3)
    private val skyPositions = floatArrayOf(0f, 0.55f, 1f)

    // Cached 2-stop vertical background gradient
    private var bg2Shader: LinearGradient? = null
    private var lastBg2W = -1f
    private var lastBg2H = -1f
    private var lastBg2Top = 0
    private var lastBg2Bot = 0

    // Cached radial orb gradient
    private var orbShader: RadialGradient? = null
    private var lastOrbX = -1f
    private var lastOrbY = -1f
    private var lastOrbR = -1f
    private var lastOrbInner = 0
    private var lastOrbOuter = 0

    // Cached bottom readability scrim
    private var scrimShader: LinearGradient? = null
    private var lastScrimH = -1f
    private var lastScrimTopY = -1f

    // Cached WordClockResult to avoid per-frame allocations
    private var cachedWordHour = -1
    private var cachedWordMinute = -1
    private var cachedWordSpanish = true
    private var cachedWordResult: WordClockGrid.WordClockResult? = null

    // 64x32 LED framebuffer for Pixel Matrix (0 = unlit, non-zero = ARGB color)
    private val ledBuffer = IntArray(MATRIX_W * MATRIX_H)

    // Preallocated scratch for editorial sparkline
    private val sparkXs = FloatArray(12)
    private val sparkYs = FloatArray(12)

    // -------------------------------------------------------------------------
    // a) SOLAR HORIZON
    // -------------------------------------------------------------------------
    fun drawSolarHorizon(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        dateText: String,
        weatherLine: String,
        nextAlarmText: String,
        hour24: Int,
        minute: Int,
        dayOfYear: Int,
        latDeg: Double,
        sunrise: Float,
    ) {
        val elev = ClockThemeEngine.solarElevation(hour24, minute, dayOfYear, latDeg)
        val (baseTop, baseMid, baseBot) = ClockThemeEngine.solarSkyGradient(elev)
        val sProg = sunrise.coerceIn(0f, 1f)
        val topColor: Int
        val midColor: Int
        val botColor: Int
        if (sProg > 0f) {
            val (sTop, sBot) = ClockThemeEngine.sunriseBackground(sProg)
            topColor = ClockThemeEngine.lerpColor(baseTop, sTop, sProg * 0.85f)
            midColor = ClockThemeEngine.lerpColor(baseMid, sBot, sProg * 0.75f)
            botColor = ClockThemeEngine.lerpColor(baseBot, sBot, sProg * 0.9f)
        } else {
            topColor = baseTop
            midColor = baseMid
            botColor = baseBot
        }

        // 3-stop atmospheric sky
        ensureSkyShader(w, h, topColor, midColor, botColor)
        canvas.drawRect(0f, 0f, w, h, shaderPaint)

        // Subtle starfield when sun is well below horizon
        if (elev < -0.15f && sProg < 0.4f) {
            val starIntensity = ((-0.15f - elev) / 0.55f).coerceIn(0f, 1f) * (1f - sProg * 2f).coerceIn(0f, 1f)
            drawStars(canvas, w, h * 0.68f, starIntensity)
        }

        // Sun / moon orb positioned along solar arc
        val hNorm = ((hour24 % 24) + (minute % 60) / 60f) / 24f
        val isDay = elev >= -0.05f || sProg > 0.2f
        val orbX: Float
        val orbY: Float
        if (isDay) {
            val arcFrac = ((hNorm - 0.25f) / 0.5f).coerceIn(0.06f, 0.94f)
            orbX = w * (0.10f + arcFrac * 0.80f)
            val elevLift = max(elev, sProg * 0.45f).coerceIn(0f, 1f)
            orbY = h * (0.70f - elevLift * 0.50f)
            val orbR = min(w, h) * (0.16f + (1f - elevLift) * 0.05f)
            val innerCol = if (elevLift < 0.22f) 0xFFFFE09A.toInt() else 0xFFFFF8DC.toInt()
            val outerCol = if (elevLift < 0.22f) 0x00FF7B29 else 0x00FFD86B
            ensureOrbShader(orbX, orbY, orbR, innerCol, outerCol)
            canvas.drawCircle(orbX, orbY, orbR, orbPaint)
            fillPaint.color = 0xFFFFFBE8.toInt()
            canvas.drawCircle(orbX, orbY, orbR * 0.22f, fillPaint)
        } else {
            val nightFrac = ((hNorm + 0.25f) % 1f).coerceIn(0.12f, 0.88f)
            orbX = w * (0.14f + nightFrac * 0.72f)
            orbY = h * (0.24f + sin(nightFrac * PI).toFloat() * -0.08f)
            val moonR = min(w, h) * 0.085f
            ensureOrbShader(orbX, orbY, moonR * 2.2f, 0x66CFE4FF, 0x00CFE4FF)
            canvas.drawCircle(orbX, orbY, moonR * 2.2f, orbPaint)
            fillPaint.color = 0xFFE8F1FF.toInt()
            canvas.drawCircle(orbX, orbY, moonR * 0.42f, fillPaint)
            fillPaint.color = topColor
            canvas.drawCircle(orbX + moonR * 0.16f, orbY - moonR * 0.08f, moonR * 0.36f, fillPaint)
        }

        // Curved horizon hill silhouettes
        val horizonY = h * 0.74f
        pathA.reset()
        pathA.moveTo(0f, h)
        pathA.lineTo(0f, horizonY + h * 0.04f)
        pathA.quadTo(w * 0.28f, horizonY - h * 0.07f, w * 0.56f, horizonY + h * 0.02f)
        pathA.quadTo(w * 0.80f, horizonY + h * 0.09f, w, horizonY - h * 0.02f)
        pathA.lineTo(w, h)
        pathA.close()
        fillPaint.color = ClockThemeEngine.lerpColor(botColor, 0xFF0A0F1A.toInt(), 0.72f)
        canvas.drawPath(pathA, fillPaint)

        pathB.reset()
        pathB.moveTo(0f, h)
        pathB.lineTo(0f, horizonY + h * 0.10f)
        pathB.quadTo(w * 0.35f, horizonY + h * 0.02f, w * 0.68f, horizonY + h * 0.09f)
        pathB.quadTo(w * 0.86f, horizonY + h * 0.13f, w, horizonY + h * 0.06f)
        pathB.lineTo(w, h)
        pathB.close()
        fillPaint.color = ClockThemeEngine.lerpColor(botColor, 0xFF05080F.toInt(), 0.88f)
        canvas.drawPath(pathB, fillPaint)

        // iOS StandBy-style floating typography
        val timeSize = h * 0.36f
        boldPaint.textSize = timeSize
        boldPaint.textAlign = Paint.Align.CENTER
        val timeY = h * 0.54f

        // Subtle legibility shadow
        boldPaint.color = 0x55000000
        canvas.drawText(timeText, w * 0.5f, timeY + 4f, boldPaint)
        boldPaint.color = 0xFFF8FAFC.toInt()
        canvas.drawText(timeText, w * 0.5f, timeY, boldPaint)

        // Date above time
        if (dateText.isNotEmpty()) {
            textPaint.textSize = h * 0.062f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = 0x66000000
            canvas.drawText(dateText, w * 0.5f, timeY - timeSize * 0.82f + 2f, textPaint)
            textPaint.color = 0xE6F1F5F9.toInt()
            canvas.drawText(dateText, w * 0.5f, timeY - timeSize * 0.82f, textPaint)
        }

        // Bottom info row over dark hill silhouette
        val footerY = h * 0.90f
        textPaint.textSize = h * 0.056f
        if (weatherLine.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = 0xE6F8FAFC.toInt()
            canvas.drawText(weatherLine, w * 0.05f, footerY, textPaint)
        }
        if (nextAlarmText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = ClockThemeEngine.withAlpha(palette.accent, 235)
            canvas.drawText(nextAlarmText, w * 0.95f, footerY, textPaint)
        }
    }

    // -------------------------------------------------------------------------
    // b) WORD CLOCK (QLOCKTWO)
    // -------------------------------------------------------------------------
    fun drawWordClock(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        hour24: Int,
        minute: Int,
        isSpanish: Boolean,
        dateText: String,
        weatherLine: String,
        nextAlarmText: String,
        sunrise: Float,
    ) {
        drawThemedBackground(canvas, w, h, palette, sunrise)

        val result = getWordClockResult(hour24, minute, isSpanish)
        val pad = h * 0.065f
        val boardH = h - pad * 2f
        val boardW = min(w * 0.62f, boardH * 1.38f)
        val boardLeft = pad
        val boardTop = pad
        val boardRight = boardLeft + boardW
        val boardBottom = boardTop + boardH

        // Subtle bezel card
        rectF.set(boardLeft, boardTop, boardRight, boardBottom)
        fillPaint.color = ClockThemeEngine.withAlpha(palette.cardBg, 215)
        canvas.drawRoundRect(rectF, h * 0.04f, h * 0.04f, fillPaint)
        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 180)
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(rectF, h * 0.04f, h * 0.04f, strokePaint)

        // 4 corner minute dots (TL, TR, BR, BL)
        val dotInset = h * 0.042f
        val dotR = h * 0.013f
        val cornersX0 = boardLeft + dotInset
        val cornersX1 = boardRight - dotInset
        val cornersY0 = boardTop + dotInset
        val cornersY1 = boardBottom - dotInset
        drawCornerDot(canvas, cornersX0, cornersY0, dotR, result.cornerDots >= 1, palette)
        drawCornerDot(canvas, cornersX1, cornersY0, dotR, result.cornerDots >= 2, palette)
        drawCornerDot(canvas, cornersX1, cornersY1, dotR, result.cornerDots >= 3, palette)
        drawCornerDot(canvas, cornersX0, cornersY1, dotR, result.cornerDots >= 4, palette)

        // 11x10 letter grid
        val gridInsetX = boardW * 0.09f
        val gridInsetY = boardH * 0.10f
        val cellW = (boardW - gridInsetX * 2f) / WordClockGrid.COLS
        val cellH = (boardH - gridInsetY * 2f) / WordClockGrid.ROWS
        val charSize = min(cellW, cellH) * 0.68f

        monoBoldPaint.textSize = charSize
        monoBoldPaint.textAlign = Paint.Align.CENTER
        val baselineOffset = (monoBoldPaint.descent() + monoBoldPaint.ascent()) * 0.5f

        val litColor = palette.primaryText
        val glowColor = ClockThemeEngine.withAlpha(palette.accent, 95)
        val unlitColor = ClockThemeEngine.withAlpha(palette.primaryText, 28)

        for (r in 0 until WordClockGrid.ROWS) {
            val rowStr = result.rows[r]
            val cy = boardTop + gridInsetY + (r + 0.5f) * cellH - baselineOffset
            val rowBase = r * WordClockGrid.COLS
            for (c in 0 until WordClockGrid.COLS) {
                val cx = boardLeft + gridInsetX + (c + 0.5f) * cellW
                if (result.litMask[rowBase + c]) {
                    // Subtle accent glow + crisp lit glyph
                    monoBoldPaint.color = glowColor
                    canvas.drawText(rowStr, c, c + 1, cx, cy, monoBoldPaint)
                    monoBoldPaint.color = litColor
                    canvas.drawText(rowStr, c, c + 1, cx, cy, monoBoldPaint)
                } else {
                    monoBoldPaint.color = unlitColor
                    canvas.drawText(rowStr, c, c + 1, cx, cy, monoBoldPaint)
                }
            }
        }

        // Right-side metadata column
        val colLeft = boardRight + pad * 0.9f
        val colRight = w - pad
        val colW = colRight - colLeft
        if (colW > 40f) {
            // Subtle vertical accent bar
            fillPaint.color = ClockThemeEngine.withAlpha(palette.accent, 140)
            canvas.drawRect(colLeft, boardTop + boardH * 0.14f, colLeft + 3f, boardBottom - boardH * 0.14f, fillPaint)

            val textX = colLeft + 18f
            val maxTextW = (colRight - textX).coerceAtLeast(20f)
            var curY = boardTop + boardH * 0.30f

            if (dateText.isNotEmpty()) {
                boldPaint.textSize = h * 0.068f
                boldPaint.textAlign = Paint.Align.LEFT
                boldPaint.color = palette.primaryText
                drawWrappedSingleOrTwoLines(canvas, dateText, textX, curY, maxTextW, h * 0.082f, boldPaint)
                curY += h * 0.22f
            }

            if (weatherLine.isNotEmpty()) {
                textPaint.textSize = h * 0.056f
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.color = palette.secondaryText
                drawElidedText(canvas, weatherLine, textX, curY, maxTextW, textPaint)
                curY += h * 0.16f
            }

            if (nextAlarmText.isNotEmpty()) {
                val pillH = h * 0.11f
                rectF.set(textX, curY - pillH * 0.65f, colRight, curY + pillH * 0.35f)
                fillPaint.color = ClockThemeEngine.withAlpha(palette.accent, 34)
                canvas.drawRoundRect(rectF, pillH * 0.5f, pillH * 0.5f, fillPaint)
                strokePaint.color = ClockThemeEngine.withAlpha(palette.accent, 130)
                strokePaint.strokeWidth = 1.5f
                canvas.drawRoundRect(rectF, pillH * 0.5f, pillH * 0.5f, strokePaint)

                boldPaint.textSize = h * 0.048f
                boldPaint.textAlign = Paint.Align.LEFT
                boldPaint.color = palette.accent
                drawElidedText(canvas, nextAlarmText, textX + 14f, curY, (colRight - textX - 24f).coerceAtLeast(20f), boldPaint)
            }
        }
    }

    // -------------------------------------------------------------------------
    // c) PIXEL MATRIX (64x32 RGB LED, LaMetric / Tidbyt style)
    // -------------------------------------------------------------------------
    fun drawPixelMatrix(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        secondsText: String,
        dateText: String,
        weatherTemp: String,
        iconKind: String,
        nowPlayingLine: String,
        nowElapsedMs: Long,
        sunrise: Float,
    ) {
        // Dark LED matrix housing
        val sProg = sunrise.coerceIn(0f, 1f)
        if (sProg > 0f) {
            val (sTop, _) = ClockThemeEngine.sunriseBackground(sProg)
            fillPaint.color = ClockThemeEngine.lerpColor(0xFF06070A.toInt(), sTop, sProg * 0.4f)
        } else {
            fillPaint.color = 0xFF06070A.toInt()
        }
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        // Clear 64x32 LED framebuffer
        ledBuffer.fill(0)

        val timeCol = palette.primaryText
        val secCol = palette.accent
        val tempCol = palette.accentAlt
        val tickerCol = palette.secondaryText
        val sepCol = ClockThemeEngine.withAlpha(palette.divider, 180)

        // Left: 10x10 pixel-art weather icon (cols 2..11, rows 2..11)
        drawPixelWeatherIcon(2, 2, iconKind)

        // Weather temp below icon (rows 13..19)
        if (weatherTemp.isNotEmpty()) {
            drawPixelText(weatherTemp, 2, 13, tempCol, scale = 1, clipLeft = 1, clipRight = 19)
        }

        // Right-center: bold 2x timeText (rows 3..16)
        val colonVisible = ((nowElapsedMs / 500L) and 1L) == 0L
        var tx = 19
        for (i in 0 until timeText.length) {
            val ch = timeText[i]
            if (ch == ':') {
                if (colonVisible) {
                    setLed(tx + 1, 6, secCol)
                    setLed(tx + 2, 6, secCol)
                    setLed(tx + 1, 7, secCol)
                    setLed(tx + 2, 7, secCol)
                    setLed(tx + 1, 12, secCol)
                    setLed(tx + 2, 12, secCol)
                    setLed(tx + 1, 13, secCol)
                    setLed(tx + 2, 13, secCol)
                }
                tx += 4
            } else {
                drawPixelChar(ch, tx, 3, timeCol, scale = 2, clipLeft = 18, clipRight = 63)
                tx += 9 // 4 cols * 2 + 1 gap
            }
        }

        // Small seconds indicator at top-right if room
        if (secondsText.isNotEmpty() && tx <= 55) {
            drawPixelText(secondsText, 55, 10, secCol, scale = 1, clipLeft = 54, clipRight = 63)
        }

        // Subtle horizontal divider on row 21
        for (x in 1 until MATRIX_W - 1) {
            setLed(x, 21, sepCol)
        }

        // Bottom scrolling ticker strip (rows 23..29)
        val ticker = if (nowPlayingLine.isNotBlank()) nowPlayingLine else dateText
        if (ticker.isNotEmpty()) {
            val upper = ticker.uppercase(Locale.ROOT)
            val textPixelW = upper.length * 6
            val viewW = MATRIX_W - 2
            if (textPixelW <= viewW) {
                val startX = 1 + (viewW - textPixelW) / 2
                drawPixelText(upper, startX, 23, tickerCol, scale = 1, clipLeft = 1, clipRight = MATRIX_W - 1)
            } else {
                val cycle = textPixelW + 18
                val shift = ((nowElapsedMs / 95L) % cycle.toLong()).toInt()
                val startX = 1 - shift
                drawPixelText(upper, startX, 23, tickerCol, scale = 1, clipLeft = 1, clipRight = MATRIX_W - 1)
                drawPixelText(upper, startX + cycle, 23, tickerCol, scale = 1, clipLeft = 1, clipRight = MATRIX_W - 1)
            }
        }

        // Render 64x32 LED dots onto Canvas
        val cell = min(w / MATRIX_W, h / MATRIX_H)
        val gridW = cell * MATRIX_W
        val gridH = cell * MATRIX_H
        val offsetX = (w - gridW) * 0.5f
        val offsetY = (h - gridH) * 0.5f
        val dotR = cell * 0.37f
        val unlitDotColor = 0xFF151821.toInt()

        for (y in 0 until MATRIX_H) {
            val cy = offsetY + (y + 0.5f) * cell
            val rowOff = y * MATRIX_W
            for (x in 0 until MATRIX_W) {
                val cx = offsetX + (x + 0.5f) * cell
                val col = ledBuffer[rowOff + x]
                if (col == 0) {
                    fillPaint.color = unlitDotColor
                    canvas.drawCircle(cx, cy, dotR * 0.72f, fillPaint)
                } else {
                    // Subtle LED bloom + crisp core
                    fillPaint.color = ClockThemeEngine.withAlpha(col, 65)
                    canvas.drawCircle(cx, cy, dotR * 1.25f, fillPaint)
                    fillPaint.color = col
                    canvas.drawCircle(cx, cy, dotR, fillPaint)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // d) EDITORIAL (TRMNL E-Ink newspaper / dashboard style)
    // -------------------------------------------------------------------------
    fun drawEditorial(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        dateText: String,
        weatherTemp: String,
        weatherCondition: String,
        hourly: List<HourlyForecast>,
        nextAlarmText: String,
        noteText: String,
        sunrise: Float,
    ) {
        // Flat high-contrast editorial canvas
        val sProg = sunrise.coerceIn(0f, 1f)
        if (sProg > 0f) {
            val (sTop, _) = ClockThemeEngine.sunriseBackground(sProg)
            fillPaint.color = ClockThemeEngine.lerpColor(palette.bgTop, sTop, sProg * 0.5f)
        } else {
            fillPaint.color = palette.bgTop
        }
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        val pad = h * 0.055f
        val innerW = w - pad * 2f

        // Masthead bar
        val mastY = pad + h * 0.055f
        condensedBoldPaint.textSize = h * 0.052f
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.color = palette.primaryText
        val mastLeft = if (dateText.isNotEmpty()) dateText.uppercase(Locale.getDefault()) else "ECHOMUSE"
        canvas.drawText(mastLeft, pad, mastY, condensedBoldPaint)

        if (nextAlarmText.isNotEmpty()) {
            monoBoldPaint.textSize = h * 0.044f
            monoBoldPaint.textAlign = Paint.Align.RIGHT
            monoBoldPaint.color = palette.accent
            canvas.drawText(nextAlarmText, w - pad, mastY, monoBoldPaint)
        }

        // Bold top editorial rule
        val rule1Y = mastY + h * 0.025f
        fillPaint.color = palette.primaryText
        canvas.drawRect(pad, rule1Y, w - pad, rule1Y + 2.5f, fillPaint)

        // Upper hero row: big time (left) + current weather block (right)
        val heroTop = rule1Y + h * 0.03f
        val heroBottom = h * 0.49f

        boldPaint.textSize = h * 0.275f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.color = palette.primaryText
        canvas.drawText(timeText, pad, heroBottom - h * 0.035f, boldPaint)

        // Weather block on upper-right
        val weatherLeft = pad + innerW * 0.62f
        fillPaint.color = palette.divider
        canvas.drawRect(weatherLeft - 14f, heroTop + 6f, weatherLeft - 12.5f, heroBottom - 8f, fillPaint)

        if (weatherTemp.isNotEmpty()) {
            boldPaint.textSize = h * 0.14f
            boldPaint.textAlign = Paint.Align.LEFT
            boldPaint.color = palette.primaryText
            canvas.drawText(weatherTemp, weatherLeft, heroTop + h * 0.145f, boldPaint)
        }
        if (weatherCondition.isNotEmpty()) {
            textPaint.textSize = h * 0.052f
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = palette.secondaryText
            drawElidedText(canvas, weatherCondition, weatherLeft, heroBottom - h * 0.04f, w - pad - weatherLeft, textPaint)
        }

        // Horizontal hairline separating upper hero from lower modules
        fillPaint.color = palette.divider
        canvas.drawRect(pad, heroBottom + 4f, w - pad, heroBottom + 5.5f, fillPaint)

        // Lower section: 12h sparkline (left 62%) + Muse pinned note (right 34%)
        val lowerTop = heroBottom + h * 0.045f
        val lowerBottom = h - pad
        val chartRight = pad + innerW * 0.60f

        drawHourlySparkline(canvas, pad, lowerTop, chartRight, lowerBottom, palette, hourly)

        // Vertical divider between sparkline and note
        val noteLeft = chartRight + innerW * 0.035f
        fillPaint.color = palette.divider
        canvas.drawRect(noteLeft - 14f, lowerTop, noteLeft - 12.5f, lowerBottom, fillPaint)

        // Muse pinned note column
        condensedBoldPaint.textSize = h * 0.038f
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.color = palette.accent
        canvas.drawText("MUSE NOTE", noteLeft, lowerTop + h * 0.036f, condensedBoldPaint)

        val displayNote = noteText.ifBlank { "—" }
        textPaint.textSize = h * 0.048f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = palette.primaryText
        drawMultiLineText(
            canvas = canvas,
            text = displayNote,
            x = noteLeft,
            startY = lowerTop + h * 0.105f,
            maxW = (w - pad - noteLeft).coerceAtLeast(24f),
            lineH = h * 0.062f,
            maxLines = 4,
            paint = textPaint,
        )
    }

    // -------------------------------------------------------------------------
    // e) PHOTO FRAME (Nest Hub style + twilight mountain-lake generative scene)
    // -------------------------------------------------------------------------
    fun drawPhotoFrame(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        dateText: String,
        weatherTemp: String,
        weatherCondition: String,
        photoBitmap: Bitmap?,
        sunrise: Float,
    ) {
        val validPhoto = photoBitmap != null && !photoBitmap.isRecycled && photoBitmap.width > 0 && photoBitmap.height > 0
        if (validPhoto) {
            drawCenterCroppedBitmap(canvas, photoBitmap!!, 0f, 0f, w, h)
        } else {
            drawTwilightMountainLake(canvas, w, h, sunrise)
        }

        // Bottom dark readability gradient
        val scrimTop = h * 0.50f
        ensureScrimShader(scrimTop, h)
        canvas.drawRect(0f, scrimTop, w, h, overlayPaint)

        // Nest-Hub-style bottom-left corner clock + date
        val padX = w * 0.045f
        val baseBottom = h * 0.91f

        boldPaint.textSize = h * 0.23f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.color = 0x55000000
        canvas.drawText(timeText, padX, baseBottom - h * 0.082f + 3f, boldPaint)
        boldPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawText(timeText, padX, baseBottom - h * 0.082f, boldPaint)

        if (dateText.isNotEmpty()) {
            textPaint.textSize = h * 0.056f
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = 0xE6F1F5F9.toInt()
            canvas.drawText(dateText, padX + 3f, baseBottom, textPaint)
        }

        // Bottom-right corner weather
        val rightX = w - padX
        if (weatherTemp.isNotEmpty()) {
            boldPaint.textSize = h * 0.135f
            boldPaint.textAlign = Paint.Align.RIGHT
            boldPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(weatherTemp, rightX, baseBottom - h * 0.072f, boldPaint)
        }
        if (weatherCondition.isNotEmpty()) {
            textPaint.textSize = h * 0.050f
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = 0xDCF1F5F9.toInt()
            canvas.drawText(weatherCondition, rightX, baseBottom, textPaint)
        }
    }

    // -------------------------------------------------------------------------
    // f) MUSE STAGE (nyosegawa/muse-talk inspired panoramic character stage)
    // -------------------------------------------------------------------------
    fun drawMuseStage(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        dateText: String,
        weatherTemp: String,
        iconKind: String,
        emotion: AvatarEmotion,
        expressionBitmap: Bitmap?,
        voiceLevel: Float,
        speechText: String,
        hour24: Int,
        sunrise: Float,
    ) {
        val h24 = ((hour24 % 24) + 24) % 24
        val sProg = sunrise.coerceIn(0f, 1f)
        val isDay = h24 in 6..16
        val isEvening = h24 in 17..19

        // Panoramic window backdrop: Day / Evening / Night
        val baseTop: Int
        val baseMid: Int
        val baseBot: Int
        when {
            isDay -> {
                baseTop = 0xFF2874B8.toInt()
                baseMid = 0xFF6BB2DF.toInt()
                baseBot = 0xFFCFEAF8.toInt()
            }
            isEvening -> {
                baseTop = 0xFF231F4D.toInt()
                baseMid = 0xFF9C4A6E.toInt()
                baseBot = 0xFFF3A162.toInt()
            }
            else -> {
                baseTop = 0xFF070B19.toInt()
                baseMid = 0xFF121C3A.toInt()
                baseBot = 0xFF1F2D54.toInt()
            }
        }
        val skyTop: Int
        val skyMid: Int
        val skyBot: Int
        if (sProg > 0f) {
            val (sTop, sBot) = ClockThemeEngine.sunriseBackground(sProg)
            skyTop = ClockThemeEngine.lerpColor(baseTop, sTop, sProg * 0.7f)
            skyMid = ClockThemeEngine.lerpColor(baseMid, sBot, sProg * 0.7f)
            skyBot = ClockThemeEngine.lerpColor(baseBot, sBot, sProg * 0.85f)
        } else {
            skyTop = baseTop
            skyMid = baseMid
            skyBot = baseBot
        }

        ensureSkyShader(w, h, skyTop, skyMid, skyBot)
        canvas.drawRect(0f, 0f, w, h, shaderPaint)

        // Atmospheric backdrop details
        if (!isDay && !isEvening && sProg < 0.35f) {
            drawStars(canvas, w, h * 0.62f, 0.85f)
        } else if (isDay) {
            // Soft stylized clouds
            fillPaint.color = 0x44FFFFFF
            drawCloudPuff(canvas, w * 0.18f, h * 0.26f, h * 0.06f)
            drawCloudPuff(canvas, w * 0.80f, h * 0.22f, h * 0.07f)
        }

        // Distant horizon + cozy panoramic window sill
        val sillY = h * 0.78f
        pathA.reset()
        pathA.moveTo(0f, sillY)
        pathA.quadTo(w * 0.25f, sillY - h * 0.06f, w * 0.52f, sillY - h * 0.01f)
        pathA.quadTo(w * 0.78f, sillY + h * 0.04f, w, sillY - h * 0.03f)
        pathA.lineTo(w, h)
        pathA.lineTo(0f, h)
        pathA.close()
        fillPaint.color = ClockThemeEngine.lerpColor(skyBot, 0xFF101522.toInt(), 0.72f)
        canvas.drawPath(pathA, fillPaint)

        // Subtle panoramic window mullions
        fillPaint.color = 0x22000000
        canvas.drawRect(w * 0.28f, 0f, w * 0.28f + 3f, sillY, fillPaint)
        canvas.drawRect(w * 0.72f, 0f, w * 0.72f + 3f, sillY, fillPaint)
        fillPaint.color = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF11151E.toInt(), 0.55f)
        canvas.drawRect(0f, sillY, w, h, fillPaint)
        fillPaint.color = 0x33FFFFFF
        canvas.drawRect(0f, sillY, w, sillY + 2f, fillPaint)

        // Centered character with voice-reactive halo
        val voice = voiceLevel.coerceIn(0f, 1f)
        val cx = w * 0.5f
        val cy = h * 0.45f
        val avatarR = min(w, h) * 0.265f

        val haloR = avatarR * (1.22f + voice * 0.28f)
        val haloAlpha = (70 + (voice * 120f).toInt()).coerceIn(0, 220)
        ensureOrbShader(
            cx,
            cy,
            haloR,
            ClockThemeEngine.withAlpha(palette.accent, haloAlpha),
            ClockThemeEngine.withAlpha(palette.accent, 0),
        )
        canvas.drawCircle(cx, cy, haloR, orbPaint)

        val hasBmp = expressionBitmap != null && !expressionBitmap.isRecycled &&
            expressionBitmap.width > 0 && expressionBitmap.height > 0
        if (hasBmp) {
            clipPath.reset()
            clipPath.addCircle(cx, cy, avatarR, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            drawCenterCroppedBitmap(
                canvas,
                expressionBitmap!!,
                cx - avatarR,
                cy - avatarR,
                cx + avatarR,
                cy + avatarR,
            )
            canvas.restore()

            strokePaint.color = ClockThemeEngine.withAlpha(palette.accent, (160 + (voice * 95f).toInt()).coerceIn(0, 255))
            strokePaint.strokeWidth = 4f + voice * 3f
            canvas.drawCircle(cx, cy, avatarR, strokePaint)
        } else {
            drawExpressiveFace(
                canvas = canvas,
                cx = cx,
                cy = cy,
                radius = avatarR,
                emotion = emotion,
                voiceLevel = voice,
                accentColor = palette.accent,
                fgColor = palette.primaryText,
                bgColor = palette.cardBg,
            )
        }

        // Top-left compact clock pill
        val pillPad = h * 0.045f
        val topPillH = h * 0.145f
        rectF.set(pillPad, pillPad, pillPad + w * 0.21f, pillPad + topPillH)
        fillPaint.color = 0x8C0D121C.toInt()
        canvas.drawRoundRect(rectF, topPillH * 0.35f, topPillH * 0.35f, fillPaint)
        strokePaint.color = 0x33FFFFFF
        strokePaint.strokeWidth = 1.5f
        canvas.drawRoundRect(rectF, topPillH * 0.35f, topPillH * 0.35f, strokePaint)

        boldPaint.textSize = h * 0.072f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawText(timeText, rectF.left + 16f, rectF.top + topPillH * 0.56f, boldPaint)

        if (dateText.isNotEmpty()) {
            textPaint.textSize = h * 0.036f
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = 0xCCDFE8F5.toInt()
            drawElidedText(canvas, dateText, rectF.left + 16f, rectF.bottom - 10f, rectF.width() - 28f, textPaint)
        }

        // Top-right compact weather pill
        if (weatherTemp.isNotEmpty()) {
            val wPillW = w * 0.155f
            rectF.set(w - pillPad - wPillW, pillPad, w - pillPad, pillPad + topPillH * 0.82f)
            fillPaint.color = 0x8C0D121C.toInt()
            canvas.drawRoundRect(rectF, rectF.height() * 0.45f, rectF.height() * 0.45f, fillPaint)
            strokePaint.color = 0x33FFFFFF
            strokePaint.strokeWidth = 1.5f
            canvas.drawRoundRect(rectF, rectF.height() * 0.45f, rectF.height() * 0.45f, strokePaint)

            drawMiniWeatherIcon(canvas, rectF.left + rectF.height() * 0.52f, rectF.centerY(), rectF.height() * 0.28f, iconKind, palette.accent)

            boldPaint.textSize = h * 0.062f
            boldPaint.textAlign = Paint.Align.RIGHT
            boldPaint.color = 0xFFFFFFFF.toInt()
            val tBase = rectF.centerY() - (boldPaint.descent() + boldPaint.ascent()) * 0.5f
            canvas.drawText(weatherTemp, rectF.right - 16f, tBase, boldPaint)
        }

        // Bottom speech / hint pill
        val hintText = speechText.trim()
        if (hintText.isNotEmpty()) {
            val pillW = w * 0.72f
            val pillH = h * 0.13f
            val pillL = (w - pillW) * 0.5f
            val pillT = h - pillPad - pillH
            rectF.set(pillL, pillT, pillL + pillW, pillT + pillH)
            fillPaint.color = 0xB80B101A.toInt()
            canvas.drawRoundRect(rectF, pillH * 0.5f, pillH * 0.5f, fillPaint)
            strokePaint.color = if (voice > 0.08f) {
                ClockThemeEngine.withAlpha(palette.accent, 210)
            } else {
                0x38FFFFFF
            }
            strokePaint.strokeWidth = if (voice > 0.08f) 2.5f else 1.5f
            canvas.drawRoundRect(rectF, pillH * 0.5f, pillH * 0.5f, strokePaint)

            textPaint.textSize = h * 0.050f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = 0xF5F8FAFC.toInt()
            val sBase = rectF.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            drawElidedTextCentered(canvas, hintText, rectF.centerX(), sBase, pillW - 44f, textPaint)
        }
    }

    // -------------------------------------------------------------------------
    // Internal helpers (zero per-frame allocations)
    // -------------------------------------------------------------------------

    private fun getWordClockResult(hour24: Int, minute: Int, isSpanish: Boolean): WordClockGrid.WordClockResult {
        val existing = cachedWordResult
        if (existing != null &&
            cachedWordHour == hour24 &&
            cachedWordMinute == minute &&
            cachedWordSpanish == isSpanish
        ) {
            return existing
        }
        val computed = WordClockGrid.compute(hour24, minute, isSpanish)
        cachedWordHour = hour24
        cachedWordMinute = minute
        cachedWordSpanish = isSpanish
        cachedWordResult = computed
        return computed
    }

    private fun drawCornerDot(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        lit: Boolean,
        palette: ThemePalette,
    ) {
        if (lit) {
            fillPaint.color = ClockThemeEngine.withAlpha(palette.accent, 90)
            canvas.drawCircle(cx, cy, r * 1.9f, fillPaint)
            fillPaint.color = palette.accent
            canvas.drawCircle(cx, cy, r, fillPaint)
        } else {
            fillPaint.color = ClockThemeEngine.withAlpha(palette.primaryText, 36)
            canvas.drawCircle(cx, cy, r * 0.85f, fillPaint)
        }
    }

    private fun drawThemedBackground(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        sunrise: Float,
    ) {
        val sProg = sunrise.coerceIn(0f, 1f)
        val topColor: Int
        val botColor: Int
        if (sProg > 0f) {
            val (sTop, sBot) = ClockThemeEngine.sunriseBackground(sProg)
            topColor = ClockThemeEngine.lerpColor(palette.bgTop, sTop, sProg * 0.8f)
            botColor = ClockThemeEngine.lerpColor(palette.bgBottom, sBot, sProg * 0.8f)
        } else {
            topColor = palette.bgTop
            botColor = palette.bgBottom
        }
        ensureBg2Shader(w, h, topColor, botColor)
        canvas.drawRect(0f, 0f, w, h, shaderPaint)
    }

    private fun ensureSkyShader(w: Float, h: Float, top: Int, mid: Int, bot: Int) {
        if (skyShader == null || w != lastSkyW || h != lastSkyH ||
            top != lastSkyTop || mid != lastSkyMid || bot != lastSkyBot
        ) {
            skyColors[0] = top
            skyColors[1] = mid
            skyColors[2] = bot
            skyShader = LinearGradient(0f, 0f, 0f, h, skyColors, skyPositions, Shader.TileMode.CLAMP)
            lastSkyW = w
            lastSkyH = h
            lastSkyTop = top
            lastSkyMid = mid
            lastSkyBot = bot
        }
        shaderPaint.shader = skyShader
    }

    private fun ensureBg2Shader(w: Float, h: Float, top: Int, bot: Int) {
        if (bg2Shader == null || w != lastBg2W || h != lastBg2H ||
            top != lastBg2Top || bot != lastBg2Bot
        ) {
            bg2Shader = LinearGradient(0f, 0f, 0f, h, top, bot, Shader.TileMode.CLAMP)
            lastBg2W = w
            lastBg2H = h
            lastBg2Top = top
            lastBg2Bot = bot
        }
        shaderPaint.shader = bg2Shader
    }

    private fun ensureOrbShader(cx: Float, cy: Float, r: Float, inner: Int, outer: Int) {
        val safeR = r.coerceAtLeast(1f)
        if (orbShader == null || cx != lastOrbX || cy != lastOrbY ||
            safeR != lastOrbR || inner != lastOrbInner || outer != lastOrbOuter
        ) {
            orbShader = RadialGradient(cx, cy, safeR, inner, outer, Shader.TileMode.CLAMP)
            lastOrbX = cx
            lastOrbY = cy
            lastOrbR = safeR
            lastOrbInner = inner
            lastOrbOuter = outer
        }
        orbPaint.shader = orbShader
    }

    private fun ensureScrimShader(topY: Float, h: Float) {
        if (scrimShader == null || topY != lastScrimTopY || h != lastScrimH) {
            scrimShader = LinearGradient(0f, topY, 0f, h, 0x00000000, 0xCC000000.toInt(), Shader.TileMode.CLAMP)
            lastScrimTopY = topY
            lastScrimH = h
        }
        overlayPaint.shader = scrimShader
    }

    private fun drawStars(canvas: Canvas, w: Float, maxY: Float, intensity: Float) {
        val alphaBase = (intensity.coerceIn(0f, 1f) * 210f).toInt()
        if (alphaBase <= 4) return
        var i = 0
        while (i + 2 < STAR_COORDS.size) {
            val sx = STAR_COORDS[i] * w
            val sy = STAR_COORDS[i + 1] * maxY
            val sr = STAR_COORDS[i + 2]
            fillPaint.color = ClockThemeEngine.withAlpha(0xFFFFFFFF.toInt(), (alphaBase * (0.45f + sr * 0.25f)).toInt().coerceIn(0, 255))
            canvas.drawCircle(sx, sy, sr, fillPaint)
            i += 3
        }
    }

    private fun drawCloudPuff(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx - r * 0.9f, cy + r * 0.15f, r * 0.65f, fillPaint)
        canvas.drawCircle(cx, cy - r * 0.1f, r * 0.85f, fillPaint)
        canvas.drawCircle(cx + r * 0.95f, cy + r * 0.15f, r * 0.62f, fillPaint)
    }

    private fun drawCenterCroppedBitmap(canvas: Canvas, bmp: Bitmap, left: Float, top: Float, right: Float, bottom: Float) {
        val dstW = right - left
        val dstH = bottom - top
        if (dstW <= 0f || dstH <= 0f) return
        val bw = bmp.width
        val bh = bmp.height
        val srcAspect = bw.toFloat() / bh.toFloat()
        val dstAspect = dstW / dstH
        if (srcAspect > dstAspect) {
            val cropW = (bh * dstAspect).toInt().coerceIn(1, bw)
            val x0 = (bw - cropW) / 2
            srcRect.set(x0, 0, x0 + cropW, bh)
        } else {
            val cropH = (bw / dstAspect).toInt().coerceIn(1, bh)
            val y0 = (bh - cropH) / 2
            srcRect.set(0, y0, bw, y0 + cropH)
        }
        dstRect.set(left, top, right, bottom)
        canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
    }

    private fun drawTwilightMountainLake(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val sProg = sunrise.coerceIn(0f, 1f)
        val topCol = ClockThemeEngine.lerpColor(0xFF101935.toInt(), 0xFF3B1A2B.toInt(), sProg)
        val midCol = ClockThemeEngine.lerpColor(0xFF3C3B6E.toInt(), 0xFFC85A32.toInt(), sProg)
        val botCol = ClockThemeEngine.lerpColor(0xFFD97E6A.toInt(), 0xFFF6C15C.toInt(), sProg)
        ensureSkyShader(w, h * 0.72f, topCol, midCol, botCol)
        canvas.drawRect(0f, 0f, w, h * 0.72f, shaderPaint)

        // Stars + subtle moon
        if (sProg < 0.5f) {
            drawStars(canvas, w, h * 0.42f, (1f - sProg * 2f) * 0.7f)
        }
        val moonX = w * 0.78f
        val moonY = h * 0.22f
        val moonR = h * 0.055f
        ensureOrbShader(moonX, moonY, moonR * 3.0f, 0x55FFF0D4, 0x00FFF0D4)
        canvas.drawCircle(moonX, moonY, moonR * 3.0f, orbPaint)
        fillPaint.color = 0xFFFFF5E0.toInt()
        canvas.drawCircle(moonX, moonY, moonR * 0.55f, fillPaint)

        val lakeY = h * 0.68f

        // Distant mountain ridge
        pathA.reset()
        pathA.moveTo(0f, lakeY)
        pathA.lineTo(w * 0.14f, h * 0.44f)
        pathA.lineTo(w * 0.30f, h * 0.56f)
        pathA.lineTo(w * 0.48f, h * 0.38f)
        pathA.lineTo(w * 0.66f, h * 0.54f)
        pathA.lineTo(w * 0.84f, h * 0.42f)
        pathA.lineTo(w, h * 0.52f)
        pathA.lineTo(w, lakeY)
        pathA.close()
        fillPaint.color = 0xFF282B4E.toInt()
        canvas.drawPath(pathA, fillPaint)

        // Mid-ground mountain ridge
        pathB.reset()
        pathB.moveTo(0f, lakeY)
        pathB.lineTo(w * 0.08f, h * 0.54f)
        pathB.lineTo(w * 0.24f, h * 0.48f)
        pathB.lineTo(w * 0.42f, h * 0.60f)
        pathB.lineTo(w * 0.60f, h * 0.49f)
        pathB.lineTo(w * 0.79f, h * 0.59f)
        pathB.lineTo(w, h * 0.50f)
        pathB.lineTo(w, lakeY)
        pathB.close()
        fillPaint.color = 0xFF1A1E36.toInt()
        canvas.drawPath(pathB, fillPaint)

        // Calm lake surface
        fillPaint.color = 0xFF12182B.toInt()
        canvas.drawRect(0f, lakeY, w, h, fillPaint)

        // Soft reflected horizon shimmer ripples
        strokePaint.strokeWidth = 2f
        for (i in 0 until 6) {
            val ry = lakeY + (h - lakeY) * (0.12f + i * 0.14f)
            val span = w * (0.28f - i * 0.03f)
            strokePaint.color = ClockThemeEngine.withAlpha(botCol, (90 - i * 12).coerceAtLeast(18))
            canvas.drawLine(moonX - span * 0.5f, ry, moonX + span * 0.5f, ry, strokePaint)
        }
    }

    private fun drawHourlySparkline(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        palette: ThemePalette,
        hourly: List<HourlyForecast>,
    ) {
        val headerY = top + (bottom - top) * 0.14f
        condensedBoldPaint.textSize = (bottom - top) * 0.11f
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.color = palette.secondaryText
        canvas.drawText("12H FORECAST", left, headerY, condensedBoldPaint)

        val count = min(hourly.size, 12)
        if (count < 2) {
            textPaint.textSize = (bottom - top) * 0.12f
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = palette.secondaryText
            canvas.drawText("—", left, (top + bottom) * 0.55f, textPaint)
            return
        }

        var minT = hourly[0].temp
        var maxT = hourly[0].temp
        for (i in 1 until count) {
            val t = hourly[i].temp
            if (t < minT) minT = t
            if (t > maxT) maxT = t
        }
        val spanT = max(1, maxT - minT).toFloat()

        // Min/Max badge top-right of chart
        monoBoldPaint.textSize = (bottom - top) * 0.105f
        monoBoldPaint.textAlign = Paint.Align.RIGHT
        monoBoldPaint.color = palette.primaryText
        canvas.drawText("${maxT}° / ${minT}°", right, headerY, monoBoldPaint)

        val plotTop = headerY + (bottom - top) * 0.12f
        val plotBottom = bottom - (bottom - top) * 0.18f
        val plotH = (plotBottom - plotTop).coerceAtLeast(16f)
        val plotLeft = left + 8f
        val plotRight = right - 8f
        val stepX = (plotRight - plotLeft) / (count - 1).toFloat()

        // Subtle baseline & midline
        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 140)
        strokePaint.strokeWidth = 1f
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, strokePaint)
        canvas.drawLine(plotLeft, (plotTop + plotBottom) * 0.5f, plotRight, (plotTop + plotBottom) * 0.5f, strokePaint)

        // Rain probability bars + temperature polyline coordinates
        val barW = (stepX * 0.42f).coerceIn(4f, 18f)
        fillPaint.color = ClockThemeEngine.withAlpha(palette.accentAlt, 85)
        for (i in 0 until count) {
            val item = hourly[i]
            val x = plotLeft + i * stepX
            val normT = (item.temp - minT).toFloat() / spanT
            val y = plotBottom - normT * plotH * 0.85f - plotH * 0.08f
            sparkXs[i] = x
            sparkYs[i] = y

            if (item.precipProb > 0) {
                val barH = plotH * (item.precipProb.coerceIn(0, 100) / 100f) * 0.72f
                rectF2.set(x - barW * 0.5f, plotBottom - barH, x + barW * 0.5f, plotBottom)
                canvas.drawRect(rectF2, fillPaint)
            }
        }

        // Temperature polyline
        pathA.reset()
        pathA.moveTo(sparkXs[0], sparkYs[0])
        for (i in 1 until count) {
            pathA.lineTo(sparkXs[i], sparkYs[i])
        }
        strokePaint.color = palette.accent
        strokePaint.strokeWidth = 3f
        canvas.drawPath(pathA, strokePaint)

        // Data points + hour labels (every 3rd hour + last)
        textPaint.textSize = (bottom - top) * 0.095f
        textPaint.textAlign = Paint.Align.CENTER
        for (i in 0 until count) {
            fillPaint.color = palette.accent
            canvas.drawCircle(sparkXs[i], sparkYs[i], 3.5f, fillPaint)
            if (i == 0 || i == count - 1 || i % 3 == 0) {
                textPaint.color = palette.secondaryText
                canvas.drawText(hourly[i].hourLabel, sparkXs[i], bottom - 2f, textPaint)
            }
        }
    }

    private fun drawMiniWeatherIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        iconKind: String,
        accentColor: Int,
    ) {
        when (iconKind.uppercase(Locale.ROOT)) {
            "SUN" -> {
                fillPaint.color = 0xFFFFD54F.toInt()
                canvas.drawCircle(cx, cy, r * 0.65f, fillPaint)
            }
            "RAIN", "STORM" -> {
                fillPaint.color = 0xFFCFD8DC.toInt()
                canvas.drawCircle(cx - r * 0.35f, cy - r * 0.1f, r * 0.45f, fillPaint)
                canvas.drawCircle(cx + r * 0.25f, cy - r * 0.15f, r * 0.52f, fillPaint)
                strokePaint.color = if (iconKind.equals("STORM", ignoreCase = true)) 0xFFFFD54F.toInt() else 0xFF4FC3F7.toInt()
                strokePaint.strokeWidth = 2f
                canvas.drawLine(cx - r * 0.2f, cy + r * 0.45f, cx - r * 0.35f, cy + r * 0.85f, strokePaint)
                canvas.drawLine(cx + r * 0.25f, cy + r * 0.45f, cx + r * 0.10f, cy + r * 0.85f, strokePaint)
            }
            "SNOW" -> {
                fillPaint.color = 0xFFE3F2FD.toInt()
                canvas.drawCircle(cx, cy - r * 0.1f, r * 0.5f, fillPaint)
                canvas.drawCircle(cx - r * 0.3f, cy + r * 0.65f, r * 0.16f, fillPaint)
                canvas.drawCircle(cx + r * 0.25f, cy + r * 0.65f, r * 0.16f, fillPaint)
            }
            else -> {
                fillPaint.color = accentColor
                canvas.drawCircle(cx - r * 0.25f, cy - r * 0.25f, r * 0.45f, fillPaint)
                fillPaint.color = 0xFFE2E8F0.toInt()
                canvas.drawCircle(cx + r * 0.15f, cy + r * 0.1f, r * 0.55f, fillPaint)
            }
        }
    }

    private fun drawWrappedSingleOrTwoLines(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxW: Float,
        lineH: Float,
        paint: Paint,
    ) {
        val count = paint.breakText(text, 0, text.length, true, maxW, null)
        if (count >= text.length) {
            canvas.drawText(text, x, y, paint)
            return
        }
        var split = count
        val space = text.lastIndexOf(' ', count - 1)
        if (space > 0) split = space
        canvas.drawText(text, 0, split, x, y, paint)
        val restStart = if (split < text.length && text[split] == ' ') split + 1 else split
        if (restStart < text.length) {
            val secondCount = paint.breakText(text, restStart, text.length, true, maxW, null)
            canvas.drawText(text, restStart, restStart + secondCount, x, y + lineH, paint)
        }
    }

    private fun drawMultiLineText(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxW: Float,
        lineH: Float,
        maxLines: Int,
        paint: Paint,
    ) {
        var idx = 0
        val len = text.length
        var line = 0
        while (idx < len && line < maxLines) {
            while (idx < len && text[idx] == ' ') idx++
            if (idx >= len) break
            val count = paint.breakText(text, idx, len, true, maxW, null).coerceAtLeast(1)
            var end = idx + count
            if (end < len && line < maxLines - 1) {
                val space = text.lastIndexOf(' ', end - 1)
                if (space > idx) end = space
            }
            canvas.drawText(text, idx, end, x, startY + line * lineH, paint)
            idx = end
            line++
        }
    }

    private fun drawElidedText(canvas: Canvas, text: String, x: Float, y: Float, maxW: Float, paint: Paint) {
        val count = paint.breakText(text, 0, text.length, true, maxW, null)
        canvas.drawText(text, 0, count, x, y, paint)
    }

    private fun drawElidedTextCentered(canvas: Canvas, text: String, cx: Float, y: Float, maxW: Float, paint: Paint) {
        val count = paint.breakText(text, 0, text.length, true, maxW, null)
        canvas.drawText(text, 0, count, cx, y, paint)
    }

    // -------------------------------------------------------------------------
    // Pixel Matrix 64x32 framebuffer primitives & 5x7 font
    // -------------------------------------------------------------------------

    private fun setLed(x: Int, y: Int, color: Int) {
        if (x in 0 until MATRIX_W && y in 0 until MATRIX_H) {
            ledBuffer[y * MATRIX_W + x] = color
        }
    }

    private fun drawPixelText(
        text: String,
        startX: Int,
        startY: Int,
        color: Int,
        scale: Int,
        clipLeft: Int,
        clipRight: Int,
    ) {
        var x = startX
        val step = 6 * scale
        for (i in 0 until text.length) {
            drawPixelChar(text[i], x, startY, color, scale, clipLeft, clipRight)
            x += step
        }
    }

    private fun drawPixelChar(
        ch: Char,
        x0: Int,
        y0: Int,
        color: Int,
        scale: Int,
        clipLeft: Int,
        clipRight: Int,
    ) {
        val glyph = pixelGlyph(ch) ?: return
        for (row in 0 until 7) {
            val bits = glyph[row]
            if (bits == 0) continue
            for (col in 0 until 5) {
                if ((bits and (1 shl (4 - col))) != 0) {
                    val px = x0 + col * scale
                    val py = y0 + row * scale
                    for (dy in 0 until scale) {
                        for (dx in 0 until scale) {
                            val gx = px + dx
                            if (gx in clipLeft until clipRight) {
                                setLed(gx, py + dy, color)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun drawPixelWeatherIcon(x0: Int, y0: Int, iconKind: String) {
        val sun = 0xFFFFD54F.toInt()
        val cloud = 0xFFDCE6F2.toInt()
        val darkCloud = 0xFF8EA0B8.toInt()
        val rain = 0xFF38BDF8.toInt()
        val snow = 0xFFE0F2FE.toInt()
        val bolt = 0xFFFFEB3B.toInt()

        when (iconKind.uppercase(Locale.ROOT)) {
            "SUN" -> {
                // 4x4 sun core + 4 cardinal rays
                for (dy in 3..6) for (dx in 3..6) setLed(x0 + dx, y0 + dy, sun)
                setLed(x0 + 4, y0 + 1, sun); setLed(x0 + 5, y0 + 1, sun)
                setLed(x0 + 4, y0 + 8, sun); setLed(x0 + 5, y0 + 8, sun)
                setLed(x0 + 1, y0 + 4, sun); setLed(x0 + 1, y0 + 5, sun)
                setLed(x0 + 8, y0 + 4, sun); setLed(x0 + 8, y0 + 5, sun)
                setLed(x0 + 2, y0 + 2, sun); setLed(x0 + 7, y0 + 2, sun)
                setLed(x0 + 2, y0 + 7, sun); setLed(x0 + 7, y0 + 7, sun)
            }
            "RAIN" -> {
                drawPixelCloud(x0, y0, darkCloud)
                setLed(x0 + 2, y0 + 7, rain); setLed(x0 + 1, y0 + 8, rain)
                setLed(x0 + 5, y0 + 7, rain); setLed(x0 + 4, y0 + 8, rain)
                setLed(x0 + 8, y0 + 7, rain); setLed(x0 + 7, y0 + 8, rain)
            }
            "SNOW" -> {
                drawPixelCloud(x0, y0, cloud)
                setLed(x0 + 2, y0 + 7, snow); setLed(x0 + 5, y0 + 8, snow); setLed(x0 + 8, y0 + 7, snow)
                setLed(x0 + 3, y0 + 9, snow); setLed(x0 + 7, y0 + 9, snow)
            }
            "STORM" -> {
                drawPixelCloud(x0, y0, darkCloud)
                setLed(x0 + 5, y0 + 6, bolt); setLed(x0 + 4, y0 + 7, bolt)
                setLed(x0 + 5, y0 + 7, bolt); setLed(x0 + 4, y0 + 8, bolt); setLed(x0 + 3, y0 + 9, bolt)
            }
            "FOG" -> {
                for (dx in 1..8) setLed(x0 + dx, y0 + 3, cloud)
                for (dx in 2..9) setLed(x0 + dx, y0 + 5, darkCloud)
                for (dx in 1..7) setLed(x0 + dx, y0 + 7, cloud)
            }
            "CLOUDY" -> {
                drawPixelCloud(x0, y0 + 1, cloud)
            }
            else -> {
                // PARTLY_CLOUDY: sun peeking behind cloud
                for (dy in 1..4) for (dx in 1..4) setLed(x0 + dx, y0 + dy, sun)
                drawPixelCloud(x0 + 1, y0 + 2, cloud)
            }
        }
    }

    private fun drawPixelCloud(x0: Int, y0: Int, color: Int) {
        for (dx in 3..6) setLed(x0 + dx, y0 + 2, color)
        for (dx in 2..7) setLed(x0 + dx, y0 + 3, color)
        for (dx in 1..8) setLed(x0 + dx, y0 + 4, color)
        for (dx in 1..8) setLed(x0 + dx, y0 + 5, color)
    }

    companion object {
        private const val MATRIX_W = 64
        private const val MATRIX_H = 32

        // Deterministic normalized starfield (x, y, radius)
        private val STAR_COORDS = floatArrayOf(
            0.07f, 0.14f, 1.4f, 0.13f, 0.31f, 1.1f, 0.19f, 0.09f, 1.6f,
            0.26f, 0.24f, 1.2f, 0.33f, 0.12f, 1.5f, 0.41f, 0.28f, 1.0f,
            0.49f, 0.08f, 1.7f, 0.56f, 0.21f, 1.2f, 0.63f, 0.14f, 1.4f,
            0.71f, 0.29f, 1.1f, 0.78f, 0.11f, 1.6f, 0.86f, 0.22f, 1.3f,
            0.93f, 0.15f, 1.5f, 0.11f, 0.47f, 1.1f, 0.29f, 0.43f, 1.3f,
            0.68f, 0.45f, 1.2f, 0.89f, 0.39f, 1.4f, 0.44f, 0.38f, 1.0f,
        )

        // Compact 5x7 pixel font bitmaps (each IntArray has 7 rows, 5 LSBs per row)
        private val GLYPH_0 = intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110)
        private val GLYPH_1 = intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
        private val GLYPH_2 = intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111)
        private val GLYPH_3 = intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110)
        private val GLYPH_4 = intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010)
        private val GLYPH_5 = intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110)
        private val GLYPH_6 = intArrayOf(0b01110, 0b10000, 0b11110, 0b10001, 0b10001, 0b10001, 0b01110)
        private val GLYPH_7 = intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000)
        private val GLYPH_8 = intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110)
        private val GLYPH_9 = intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100)

        private val GLYPH_A = intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001)
        private val GLYPH_B = intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110)
        private val GLYPH_C = intArrayOf(0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110)
        private val GLYPH_D = intArrayOf(0b11100, 0b10010, 0b10001, 0b10001, 0b10001, 0b10010, 0b11100)
        private val GLYPH_E = intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111)
        private val GLYPH_F = intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000)
        private val GLYPH_G = intArrayOf(0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01110)
        private val GLYPH_H = intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001)
        private val GLYPH_I = intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
        private val GLYPH_J = intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100)
        private val GLYPH_K = intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001)
        private val GLYPH_L = intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111)
        private val GLYPH_M = intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001)
        private val GLYPH_N = intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001)
        private val GLYPH_O = intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110)
        private val GLYPH_P = intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000)
        private val GLYPH_Q = intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101)
        private val GLYPH_R = intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001)
        private val GLYPH_S = intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110)
        private val GLYPH_T = intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100)
        private val GLYPH_U = intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110)
        private val GLYPH_V = intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100)
        private val GLYPH_W = intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001)
        private val GLYPH_X = intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001)
        private val GLYPH_Y = intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100)
        private val GLYPH_Z = intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111)

        private val GLYPH_COLON = intArrayOf(0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000)
        private val GLYPH_DOT = intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00100, 0b00100)
        private val GLYPH_MIDDOT = intArrayOf(0b00000, 0b00000, 0b00000, 0b00100, 0b00000, 0b00000, 0b00000)
        private val GLYPH_DASH = intArrayOf(0b00000, 0b00000, 0b00000, 0b01110, 0b00000, 0b00000, 0b00000)
        private val GLYPH_DEG = intArrayOf(0b01100, 0b10010, 0b01100, 0b00000, 0b00000, 0b00000, 0b00000)
        private val GLYPH_SLASH = intArrayOf(0b00001, 0b00010, 0b00010, 0b00100, 0b01000, 0b01000, 0b10000)
        private val GLYPH_COMMA = intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00100, 0b00100, 0b01000)

        private fun pixelGlyph(ch: Char): IntArray? = when (ch.uppercaseChar()) {
            '0' -> GLYPH_0
            '1' -> GLYPH_1
            '2' -> GLYPH_2
            '3' -> GLYPH_3
            '4' -> GLYPH_4
            '5' -> GLYPH_5
            '6' -> GLYPH_6
            '7' -> GLYPH_7
            '8' -> GLYPH_8
            '9' -> GLYPH_9
            'A', 'Á', 'À', 'Ä' -> GLYPH_A
            'B' -> GLYPH_B
            'C' -> GLYPH_C
            'D' -> GLYPH_D
            'E', 'É', 'È', 'Ë' -> GLYPH_E
            'F' -> GLYPH_F
            'G' -> GLYPH_G
            'H' -> GLYPH_H
            'I', 'Í', 'Ì', 'Ï' -> GLYPH_I
            'J' -> GLYPH_J
            'K' -> GLYPH_K
            'L' -> GLYPH_L
            'M' -> GLYPH_M
            'N', 'Ñ' -> GLYPH_N
            'O', 'Ó', 'Ò', 'Ö' -> GLYPH_O
            'P' -> GLYPH_P
            'Q' -> GLYPH_Q
            'R' -> GLYPH_R
            'S' -> GLYPH_S
            'T' -> GLYPH_T
            'U', 'Ú', 'Ù', 'Ü' -> GLYPH_U
            'V' -> GLYPH_V
            'W' -> GLYPH_W
            'X' -> GLYPH_X
            'Y' -> GLYPH_Y
            'Z' -> GLYPH_Z
            ':' -> GLYPH_COLON
            '.' -> GLYPH_DOT
            '·', '•' -> GLYPH_MIDDOT
            '-', '–', '—' -> GLYPH_DASH
            '°' -> GLYPH_DEG
            '/' -> GLYPH_SLASH
            ',' -> GLYPH_COMMA
            else -> null
        }
    }
}
