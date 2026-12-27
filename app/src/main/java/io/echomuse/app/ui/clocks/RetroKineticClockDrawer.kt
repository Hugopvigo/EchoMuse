package io.echomuse.app.ui.clocks

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Zero-allocation Canvas drawer for EchoMuse v2.0 retro-kinetic clock faces:
 * - Twin Hi-Fi analog VU meters (`drawVuMeter`)
 * - 4-tube incandescent Nixie clock (`drawNixie`)
 * - Vestaboard-style mechanical split-flap display (`drawSplitFlap`)
 *
 * Tuned for Echo Show 5 (960x480 landscape, 1 GB RAM). All Paint, RectF, Path,
 * CharArray, and Shader objects are preallocated or cached across frames.
 */
internal class RetroKineticClockDrawer {

    // Reusable paints
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val nixieGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val nixieCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    // Reusable geometry
    private val rectA = RectF()
    private val rectB = RectF()
    private val rectC = RectF()
    private val clipRect = RectF()
    private val arcRect = RectF()
    private val nixieDomePath = Path()
    private val nixieMeshPath = Path()

    // Cached VU shaders
    private var vuLeftBacklightShader: RadialGradient? = null
    private var vuRightBacklightShader: RadialGradient? = null
    private var vuCacheW = -1f
    private var vuCacheH = -1f
    private var vuCacheAccent = 0
    private var vuCacheCardBg = 0
    private var vuCacheSunrise = -1f

    // Cached Nixie shaders & paths (in tube-local coordinates centered at 0,0)
    private var nixieGlowShader: RadialGradient? = null
    private var nixieHighlightShader: LinearGradient? = null
    private var nixieBaseShader: LinearGradient? = null
    private var nixieCacheW = -1f
    private var nixieCacheH = -1f
    private var nixieCacheAccent = 0

    // VU meter ballistic needle state
    private var leftNeedleLevel = 0f
    private var rightNeedleLevel = 0f
    private var stereoPhase = 0f

    // Fixed zero-alloc scale tables and scratch buffers
    private val vuDbLevels = floatArrayOf(0.00f, 0.22f, 0.36f, 0.48f, 0.62f, 0.78f, 1.00f)
    private val vuDbLabels = arrayOf("-20", "-10", "-7", "-5", "-3", "0", "+3")
    private val ghostDigits = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
    private val singleCharBuf = CharArray(1)
    private val tempCharBuf = CharArray(TEMP_FLAP_SLOTS)

    // Split-flap state (4 time + 3 temp + 18 ticker = 25 slots)
    private val splitFlapPrev = CharArray(TOTAL_FLAP_SLOTS) { ' ' }
    private val splitFlapTarget = CharArray(TOTAL_FLAP_SLOTS) { ' ' }
    private val splitFlapStartMs = LongArray(TOTAL_FLAP_SLOTS) { -1L }
    private var splitFlapInitialized = false
    private var lastFlapAnimStartMs = -1L

    /**
     * Updates twin VU meter needles with fast-attack (0.35f) / smooth-release (0.12f)
     * ballistics and a subtle L/R stereo phase offset.
     */
    fun updateNeedles(voiceLevel: Float) {
        val base = voiceLevel.coerceIn(0f, 1f)
        val targetLeft: Float
        val targetRight: Float
        if (base <= 0.002f) {
            targetLeft = 0f
            targetRight = 0f
        } else {
            stereoPhase += 0.37f
            if (stereoPhase > TWO_PI_F) stereoPhase -= TWO_PI_F
            val offsetL = 0.06f * sin(stereoPhase.toDouble()).toFloat()
            val offsetR = -0.06f * sin((stereoPhase + 0.95f).toDouble()).toFloat()
            targetLeft = (base + base * offsetL).coerceIn(0f, 1f)
            targetRight = (base + base * offsetR).coerceIn(0f, 1f)
        }
        leftNeedleLevel = smoothNeedle(leftNeedleLevel, targetLeft)
        rightNeedleLevel = smoothNeedle(rightNeedleLevel, targetRight)
    }

    /**
     * Returns true while any split-flap cell is within its 350ms kinetic drop transition,
     * allowing the host view to avoid scheduling animation frames when idle.
     */
    fun isAnimating(nowElapsedMs: Long): Boolean {
        for (i in 0 until TOTAL_FLAP_SLOTS) {
            val start = splitFlapStartMs[i]
            if (start >= 0L) {
                val elapsed = nowElapsedMs - start
                if (elapsed in 0L until FLAP_DURATION_MS) return true
            }
        }
        return false
    }

    /**
     * Returns overall progress in 0f..1f for the most recent split-flap transition.
     */
    fun flapProgress(nowElapsedMs: Long): Float {
        if (lastFlapAnimStartMs < 0L) return 1f
        val elapsed = nowElapsedMs - lastFlapAnimStartMs
        if (elapsed <= 0L) return 0f
        if (elapsed >= FLAP_DURATION_MS) return 1f
        return elapsed.toFloat() / FLAP_DURATION_MS.toFloat()
    }

    // -------------------------------------------------------------------------
    // 1. Twin Hi-Fi Analog VU Meters
    // -------------------------------------------------------------------------

    fun drawVuMeter(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        timeText: String,
        dateText: String,
        weatherLine: String,
        nowPlayingLine: String,
        voiceLevel: Float,
        sunrise: Float,
    ) {
        if (w <= 0f || h <= 0f) return
        updateNeedles(voiceLevel)

        val padX = w * 0.030f
        val topY = h * 0.052f
        val meterGap = w * 0.024f
        val meterW = (w - padX * 2f - meterGap) * 0.5f
        val meterH = h * 0.645f
        val leftX = padX
        val rightX = padX + meterW + meterGap

        ensureVuShaders(w, h, leftX, rightX, topY, meterW, meterH, palette, sunrise)

        drawSingleVuMeter(
            canvas = canvas,
            left = leftX,
            top = topY,
            width = meterW,
            height = meterH,
            palette = palette,
            backlightShader = vuLeftBacklightShader,
            level = leftNeedleLevel,
            channelLabel = "CH L",
        )
        drawSingleVuMeter(
            canvas = canvas,
            left = rightX,
            top = topY,
            width = meterW,
            height = meterH,
            palette = palette,
            backlightShader = vuRightBacklightShader,
            level = rightNeedleLevel,
            channelLabel = "CH R",
        )

        // Bottom telemetry bar
        val barTop = topY + meterH + h * 0.040f
        val barBottom = h * 0.950f
        rectA.set(padX, barTop, w - padX, barBottom)
        val barRadius = h * 0.028f

        fillPaint.shader = null
        fillPaint.color = ClockThemeEngine.withAlpha(palette.cardBg, 232)
        canvas.drawRoundRect(rectA, barRadius, barRadius, fillPaint)

        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 210)
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(rectA, barRadius, barRadius, strokePaint)

        val barH = barBottom - barTop
        val barCenterY = barTop + barH * 0.5f

        // Crisp digital HH:mm on the left
        monoBoldPaint.color = palette.primaryText
        monoBoldPaint.textSize = barH * 0.62f
        monoBoldPaint.textAlign = Paint.Align.LEFT
        val timeX = rectA.left + w * 0.024f
        val timeBaseline = barCenterY - (monoBoldPaint.descent() + monoBoldPaint.ascent()) * 0.5f
        canvas.drawText(timeText, timeX, timeBaseline, monoBoldPaint)

        // Vertical divider
        val divX = rectA.left + w * 0.255f
        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 180)
        strokePaint.strokeWidth = 2f
        canvas.drawLine(divX, barTop + barH * 0.20f, divX, barBottom - barH * 0.20f, strokePaint)

        // Right telemetry stack: top row (date + weather), bottom row (Now Playing)
        val infoLeft = divX + w * 0.024f
        val infoRight = rectA.right - w * 0.024f
        val topLineY = barTop + barH * 0.36f
        val bottomLineY = barTop + barH * 0.74f

        textPaint.color = palette.secondaryText
        textPaint.textSize = barH * 0.25f
        textPaint.textAlign = Paint.Align.LEFT
        if (dateText.isNotEmpty()) {
            canvas.drawText(dateText, infoLeft, topLineY, textPaint)
        }

        if (weatherLine.isNotEmpty()) {
            textPaint.color = palette.primaryText
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(weatherLine, infoRight, topLineY, textPaint)
        }

        // Now Playing indicator + line
        val dotR = barH * 0.065f
        val dotCx = infoLeft + dotR
        val dotCy = bottomLineY - barH * 0.08f
        fillPaint.shader = null
        if (nowPlayingLine.isNotEmpty()) {
            fillPaint.color = palette.accent
            canvas.drawCircle(dotCx, dotCy, dotR, fillPaint)
            boldPaint.color = palette.primaryText
            boldPaint.textSize = barH * 0.24f
            boldPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(nowPlayingLine, infoLeft + dotR * 3.2f, bottomLineY, boldPaint)
        } else {
            fillPaint.color = ClockThemeEngine.withAlpha(palette.accentAlt, 140)
            canvas.drawCircle(dotCx, dotCy, dotR, fillPaint)
            textPaint.color = ClockThemeEngine.withAlpha(palette.secondaryText, 180)
            textPaint.textSize = barH * 0.22f
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("STEREO OUTPUT · VU MONITOR", infoLeft + dotR * 3.2f, bottomLineY, textPaint)
        }
    }

    private fun ensureVuShaders(
        w: Float,
        h: Float,
        leftX: Float,
        rightX: Float,
        topY: Float,
        meterW: Float,
        meterH: Float,
        palette: ThemePalette,
        sunrise: Float,
    ) {
        val sunriseBucket = (sunrise.coerceIn(0f, 1f) * 20f).toInt().toFloat()
        if (vuCacheW == w &&
            vuCacheH == h &&
            vuCacheAccent == palette.accent &&
            vuCacheCardBg == palette.cardBg &&
            vuCacheSunrise == sunriseBucket
        ) {
            return
        }
        vuCacheW = w
        vuCacheH = h
        vuCacheAccent = palette.accent
        vuCacheCardBg = palette.cardBg
        vuCacheSunrise = sunriseBucket

        val inset = meterW * 0.036f
        val dialW = meterW - inset * 2f
        val dialH = meterH - inset * 2f
        val glowCenterY = topY + inset + dialH * 0.56f
        val glowRadius = dialW * 0.66f

        val baseGlow = if (sunrise > 0.05f) {
            ClockThemeEngine.lerpColor(palette.accent, WARM_AMBER_GLOW, (sunrise * 0.55f).coerceIn(0f, 0.55f))
        } else {
            palette.accent
        }
        val innerColor = ClockThemeEngine.lerpColor(palette.cardBg, baseGlow, 0.34f)
        val midColor = ClockThemeEngine.lerpColor(palette.cardBg, baseGlow, 0.14f)
        val edgeColor = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF020408.toInt(), 0.58f)

        val leftCx = leftX + meterW * 0.5f
        val rightCx = rightX + meterW * 0.5f

        vuLeftBacklightShader = RadialGradient(
            leftCx, glowCenterY, glowRadius,
            intArrayOf(innerColor, midColor, edgeColor),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        vuRightBacklightShader = RadialGradient(
            rightCx, glowCenterY, glowRadius,
            intArrayOf(innerColor, midColor, edgeColor),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun drawSingleVuMeter(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        palette: ThemePalette,
        backlightShader: RadialGradient?,
        level: Float,
        channelLabel: String,
    ) {
        val outerR = height * 0.065f
        val inset = width * 0.036f
        val innerR = height * 0.045f

        // Outer metallic bezel
        rectA.set(left, top, left + width, top + height)
        fillPaint.shader = null
        fillPaint.color = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF000000.toInt(), 0.35f)
        canvas.drawRoundRect(rectA, outerR, outerR, fillPaint)

        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 235)
        strokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(rectA, outerR, outerR, strokePaint)

        // Inner backlit dial window
        rectB.set(left + inset, top + inset, left + width - inset, top + height - inset)
        fillPaint.shader = backlightShader
        canvas.drawRoundRect(rectB, innerR, innerR, fillPaint)
        fillPaint.shader = null

        val dialW = rectB.width()
        val dialH = rectB.height()
        val pivotX = rectB.centerX()
        val pivotY = rectB.bottom + dialH * 0.19f
        val arcR = min(dialW * 0.49f, dialH * 0.89f)

        // Clip needle & glass effects to dial window
        canvas.save()
        canvas.clipRect(rectB)

        // Curved dB scale arcs: safe (-20..0 dB) and danger (0..+3 dB)
        arcRect.set(pivotX - arcR, pivotY - arcR, pivotX + arcR, pivotY + arcR)
        val safeStartDeg = -90f + VU_MIN_ANGLE_DEG
        val zeroAngleDeg = vuNeedleAngleDeg(VU_ZERO_DB_LEVEL)
        val safeSweepDeg = zeroAngleDeg - VU_MIN_ANGLE_DEG
        val dangerStartDeg = -90f + zeroAngleDeg
        val dangerSweepDeg = VU_MAX_ANGLE_DEG - zeroAngleDeg

        strokePaint.color = ClockThemeEngine.withAlpha(palette.primaryText, 190)
        strokePaint.strokeWidth = 3f
        canvas.drawArc(arcRect, safeStartDeg, safeSweepDeg, false, strokePaint)

        strokePaint.color = VU_DANGER_RED
        strokePaint.strokeWidth = 6f
        canvas.drawArc(arcRect, dangerStartDeg, dangerSweepDeg, false, strokePaint)

        // Minor ticks between scale stops
        strokePaint.strokeWidth = 1.6f
        for (i in 0 until vuDbLevels.lastIndex) {
            val midLevel = (vuDbLevels[i] + vuDbLevels[i + 1]) * 0.5f
            val deg = vuNeedleAngleDeg(midLevel)
            val rad = Math.toRadians((deg - 90f).toDouble())
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            val rIn = arcR - dialH * 0.040f
            val rOut = arcR + dialH * 0.015f
            strokePaint.color = if (midLevel >= VU_ZERO_DB_LEVEL) {
                ClockThemeEngine.withAlpha(VU_DANGER_RED, 210)
            } else {
                ClockThemeEngine.withAlpha(palette.secondaryText, 150)
            }
            canvas.drawLine(
                pivotX + cosR * rIn, pivotY + sinR * rIn,
                pivotX + cosR * rOut, pivotY + sinR * rOut,
                strokePaint,
            )
        }

        // Major ticks and dB labels (-20, -10, -7, -5, -3, 0, +3)
        condensedBoldPaint.textSize = dialH * 0.088f
        condensedBoldPaint.textAlign = Paint.Align.CENTER
        for (i in vuDbLevels.indices) {
            val lvl = vuDbLevels[i]
            val deg = vuNeedleAngleDeg(lvl)
            val rad = Math.toRadians((deg - 90f).toDouble())
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            val isDanger = lvl >= VU_ZERO_DB_LEVEL
            val rIn = arcR - dialH * 0.065f
            val rOut = arcR + dialH * 0.032f
            strokePaint.strokeWidth = if (isDanger) 3.2f else 2.4f
            strokePaint.color = if (isDanger) VU_DANGER_RED else palette.primaryText
            canvas.drawLine(
                pivotX + cosR * rIn, pivotY + sinR * rIn,
                pivotX + cosR * rOut, pivotY + sinR * rOut,
                strokePaint,
            )

            val labelR = arcR + dialH * 0.115f
            val lx = pivotX + cosR * labelR
            val ly = pivotY + sinR * labelR + condensedBoldPaint.textSize * 0.34f
            condensedBoldPaint.color = if (isDanger) VU_DANGER_RED else palette.primaryText
            canvas.drawText(vuDbLabels[i], lx, ly, condensedBoldPaint)
        }

        // "dB" unit label and "VU" emblem + channel label
        boldPaint.color = ClockThemeEngine.withAlpha(palette.secondaryText, 195)
        boldPaint.textSize = dialH * 0.068f
        boldPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("dB", pivotX, rectB.top + dialH * 0.44f, boldPaint)

        boldPaint.color = ClockThemeEngine.withAlpha(palette.primaryText, 215)
        boldPaint.textSize = dialH * 0.135f
        canvas.drawText("VU", pivotX, rectB.top + dialH * 0.65f, boldPaint)

        textPaint.color = ClockThemeEngine.withAlpha(palette.accent, 215)
        textPaint.textSize = dialH * 0.072f
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(channelLabel, rectB.left + dialW * 0.055f, rectB.bottom - dialH * 0.075f, textPaint)

        textPaint.color = ClockThemeEngine.withAlpha(VU_DANGER_RED, 220)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("+3 dB", rectB.right - dialW * 0.055f, rectB.bottom - dialH * 0.075f, textPaint)

        // Ballistic needle
        val needleDeg = vuNeedleAngleDeg(level)
        val needleRad = Math.toRadians((needleDeg - 90f).toDouble())
        val nCos = cos(needleRad).toFloat()
        val nSin = sin(needleRad).toFloat()
        val needleLen = arcR + dialH * 0.025f
        val tipX = pivotX + nCos * needleLen
        val tipY = pivotY + nSin * needleLen

        // Subtle needle drop shadow
        needlePaint.color = 0x66000000
        needlePaint.strokeWidth = 5f
        canvas.drawLine(pivotX + 3f, pivotY + 3f, tipX + 3f, tipY + 3f, needlePaint)

        // Glowing needle shaft
        val needleColor = if (level >= VU_ZERO_DB_LEVEL) VU_DANGER_RED else palette.accent
        needlePaint.color = ClockThemeEngine.withAlpha(needleColor, 95)
        needlePaint.strokeWidth = 7f
        canvas.drawLine(pivotX, pivotY, tipX, tipY, needlePaint)

        needlePaint.color = ClockThemeEngine.lerpColor(needleColor, 0xFFFFFFFF.toInt(), 0.45f)
        needlePaint.strokeWidth = 2.8f
        canvas.drawLine(pivotX, pivotY, tipX, tipY, needlePaint)

        // Metallic pivot cap at bottom edge
        fillPaint.color = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF000000.toInt(), 0.60f)
        canvas.drawCircle(pivotX, rectB.bottom + dialH * 0.02f, dialH * 0.13f, fillPaint)
        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 200)
        strokePaint.strokeWidth = 2f
        canvas.drawCircle(pivotX, rectB.bottom + dialH * 0.02f, dialH * 0.13f, strokePaint)

        // Subtle glass specular highlight across upper bezel
        fillPaint.color = 0x10FFFFFF
        rectC.set(rectB.left, rectB.top, rectB.right, rectB.top + dialH * 0.16f)
        canvas.drawRect(rectC, fillPaint)

        canvas.restore()

        // Inner dial border
        strokePaint.color = ClockThemeEngine.withAlpha(palette.accent, 65)
        strokePaint.strokeWidth = 1.5f
        canvas.drawRoundRect(rectB, innerR, innerR, strokePaint)
    }

    // -------------------------------------------------------------------------
    // 2. 4-Tube Incandescent Nixie Clock
    // -------------------------------------------------------------------------

    fun drawNixie(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        hoursText: String,
        minutesText: String,
        secondsText: String,
        dateText: String,
        weatherLine: String,
        nextAlarmText: String,
        sunrise: Float,
    ) {
        if (w <= 0f || h <= 0f) return

        val tubeW = w * 0.175f
        val tubeH = h * 0.625f
        val tubeGap = w * 0.020f
        val colonGap = w * 0.068f
        val totalW = tubeW * 4f + tubeGap * 2f + colonGap
        val startX = (w - totalW) * 0.5f
        val tubeCenterY = h * 0.495f

        val glowColor = if (sunrise > 0.05f) {
            ClockThemeEngine.lerpColor(palette.accent, NIXIE_DEFAULT_ORANGE, (sunrise * 0.45f).coerceIn(0f, 0.45f))
        } else {
            palette.accent
        }

        ensureNixieResources(w, h, tubeW, tubeH, glowColor)

        // Top metadata bar
        val padX = w * 0.042f
        val topTextY = h * 0.095f
        textPaint.textSize = h * 0.052f
        textPaint.color = palette.secondaryText
        if (dateText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(dateText, padX, topTextY, textPaint)
        }
        if (weatherLine.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = palette.primaryText
            canvas.drawText(weatherLine, w - padX, topTextY, textPaint)
        }

        // Extract 4 digits cleanly without allocations
        val h0 = charAtOrZero(hoursText, 0, padLeft = hoursText.length == 1)
        val h1 = charAtOrZero(hoursText, if (hoursText.length == 1) 0 else 1, padLeft = false)
        val m0 = charAtOrZero(minutesText, 0, padLeft = minutesText.length == 1)
        val m1 = charAtOrZero(minutesText, if (minutesText.length == 1) 0 else 1, padLeft = false)

        val cx0 = startX + tubeW * 0.5f
        val cx1 = startX + tubeW * 1.5f + tubeGap
        val colonX = startX + tubeW * 2f + tubeGap + colonGap * 0.5f
        val cx2 = startX + tubeW * 2.5f + tubeGap + colonGap
        val cx3 = startX + tubeW * 3.5f + tubeGap * 2f + colonGap

        drawSingleNixieTube(canvas, cx0, tubeCenterY, tubeW, tubeH, h0, glowColor, palette)
        drawSingleNixieTube(canvas, cx1, tubeCenterY, tubeW, tubeH, h1, glowColor, palette)
        drawSingleNixieTube(canvas, cx2, tubeCenterY, tubeW, tubeH, m0, glowColor, palette)
        drawSingleNixieTube(canvas, cx3, tubeCenterY, tubeW, tubeH, m1, glowColor, palette)

        // Small neon colon dots pulsing gently with seconds
        val secOdd = isOddDigitString(secondsText)
        val colonAlpha = if (secOdd) 245 else 150
        val dotOffsetY = tubeH * 0.14f
        val dotR = w * 0.0085f
        drawNeonDot(canvas, colonX, tubeCenterY - dotOffsetY, dotR, glowColor, colonAlpha)
        drawNeonDot(canvas, colonX, tubeCenterY + dotOffsetY, dotR, glowColor, colonAlpha)

        // Bottom metadata bar
        val bottomTextY = h * 0.925f
        textPaint.textSize = h * 0.048f
        if (nextAlarmText.isNotEmpty()) {
            fillPaint.shader = null
            fillPaint.color = glowColor
            val alarmDotR = h * 0.011f
            canvas.drawCircle(padX + alarmDotR, bottomTextY - h * 0.016f, alarmDotR, fillPaint)
            textPaint.color = palette.secondaryText
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(nextAlarmText, padX + alarmDotR * 3.4f, bottomTextY, textPaint)
        }
        if (secondsText.isNotEmpty()) {
            monoBoldPaint.textSize = h * 0.052f
            monoBoldPaint.textAlign = Paint.Align.RIGHT
            monoBoldPaint.color = ClockThemeEngine.withAlpha(glowColor, 200)
            canvas.drawText(secondsText, w - padX, bottomTextY, monoBoldPaint)
        }
    }

    private fun ensureNixieResources(w: Float, h: Float, tubeW: Float, tubeH: Float, glowColor: Int) {
        if (nixieCacheW == w && nixieCacheH == h && nixieCacheAccent == glowColor) return
        nixieCacheW = w
        nixieCacheH = h
        nixieCacheAccent = glowColor

        val halfW = tubeW * 0.5f
        val halfH = tubeH * 0.5f
        val baseH = tubeH * 0.16f
        val glassBottom = halfH - baseH
        val domeR = halfW * 0.92f

        // Glass dome path centered at (0, 0)
        nixieDomePath.reset()
        rectA.set(-halfW, -halfH, halfW, -halfH + domeR * 2f)
        nixieDomePath.moveTo(-halfW, glassBottom)
        nixieDomePath.lineTo(-halfW, -halfH + domeR)
        nixieDomePath.arcTo(rectA, 180f, 180f, false)
        nixieDomePath.lineTo(halfW, glassBottom)
        nixieDomePath.close()

        // Faint crosshatch / hexagonal anode mesh path inside glass envelope
        nixieMeshPath.reset()
        val step = tubeW * 0.135f
        val left = -halfW - tubeH * 0.4f
        val right = halfW + tubeH * 0.4f
        var x = left
        while (x < right) {
            nixieMeshPath.moveTo(x, -halfH)
            nixieMeshPath.lineTo(x + tubeH * 0.45f, glassBottom)
            nixieMeshPath.moveTo(x + tubeH * 0.45f, -halfH)
            nixieMeshPath.lineTo(x, glassBottom)
            x += step
        }

        // Ambient tube radial glow centered around active digit
        nixieGlowShader = RadialGradient(
            0f, -baseH * 0.35f, tubeW * 0.72f,
            intArrayOf(
                ClockThemeEngine.withAlpha(glowColor, 115),
                ClockThemeEngine.withAlpha(glowColor, 36),
                ClockThemeEngine.withAlpha(glowColor, 0),
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )

        // Subtle left-side glass specular highlight
        nixieHighlightShader = LinearGradient(
            -halfW * 0.82f, 0f, -halfW * 0.48f, 0f,
            intArrayOf(0x00FFFFFF, 0x2AFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )

        // Metallic socket base gradient
        nixieBaseShader = LinearGradient(
            -halfW, 0f, halfW, 0f,
            intArrayOf(0xFF1A191B.toInt(), 0xFF3E3B39.toInt(), 0xFF232120.toInt(), 0xFF474340.toInt(), 0xFF161517.toInt()),
            floatArrayOf(0f, 0.22f, 0.50f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun drawSingleNixieTube(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        tubeW: Float,
        tubeH: Float,
        digit: Char,
        glowColor: Int,
        palette: ThemePalette,
    ) {
        val halfW = tubeW * 0.5f
        val halfH = tubeH * 0.5f
        val baseH = tubeH * 0.16f
        val glassBottom = halfH - baseH

        canvas.save()
        canvas.translate(cx, cy)

        // 1. Dark smoked glass dome interior
        fillPaint.shader = null
        fillPaint.color = 0xE60B0705.toInt()
        canvas.drawPath(nixieDomePath, fillPaint)

        // 2. Clipped interior: ambient glow, anode mesh, ghost digits, active incandescent digit, specular highlight
        canvas.save()
        canvas.clipPath(nixieDomePath)

        // Ambient radial glow behind active digit
        glowPaint.shader = nixieGlowShader
        canvas.drawRect(-halfW, -halfH, halfW, glassBottom, glowPaint)
        glowPaint.shader = null

        // Faint crosshatch anode mesh
        strokePaint.color = 0x1EFFFFFF
        strokePaint.strokeWidth = 1.1f
        canvas.drawPath(nixieMeshPath, strokePaint)

        // Digit metrics
        val digitTextSize = tubeH * 0.62f
        val digitCenterY = -baseH * 0.28f
        nixieCorePaint.textSize = digitTextSize
        val baselineY = digitCenterY - (nixieCorePaint.descent() + nixieCorePaint.ascent()) * 0.5f

        // Dimmed ghost digits stacked behind (alpha = 18)
        nixieCorePaint.style = Paint.Style.FILL
        nixieCorePaint.color = ClockThemeEngine.withAlpha(palette.primaryText, 18)
        for (i in ghostDigits.indices) {
            if (ghostDigits[i] != digit) {
                canvas.drawText(ghostDigits, i, 1, 0f, baselineY, nixieCorePaint)
            }
        }

        // Active digit: multi-layer incandescent glow
        singleCharBuf[0] = digit
        nixieGlowPaint.textSize = digitTextSize

        // Outer wide bloom
        nixieGlowPaint.style = Paint.Style.STROKE
        nixieGlowPaint.strokeWidth = tubeW * 0.095f
        nixieGlowPaint.color = ClockThemeEngine.withAlpha(glowColor, 46)
        canvas.drawText(singleCharBuf, 0, 1, 0f, baselineY, nixieGlowPaint)

        // Mid incandescent halo
        nixieGlowPaint.strokeWidth = tubeW * 0.042f
        nixieGlowPaint.color = ClockThemeEngine.withAlpha(glowColor, 138)
        canvas.drawText(singleCharBuf, 0, 1, 0f, baselineY, nixieGlowPaint)

        // Inner bright filament fill
        nixieGlowPaint.style = Paint.Style.FILL
        nixieGlowPaint.color = ClockThemeEngine.withAlpha(glowColor, 220)
        canvas.drawText(singleCharBuf, 0, 1, 0f, baselineY, nixieGlowPaint)

        // Hot incandescent core
        nixieCorePaint.style = Paint.Style.FILL
        nixieCorePaint.color = ClockThemeEngine.lerpColor(glowColor, 0xFFFFF4E0.toInt(), 0.68f)
        canvas.drawText(singleCharBuf, 0, 1, 0f, baselineY, nixieCorePaint)

        // Subtle glass specular highlight strip on left side
        fillPaint.shader = nixieHighlightShader
        canvas.drawRect(-halfW * 0.84f, -halfH + tubeW * 0.18f, -halfW * 0.44f, glassBottom - 4f, fillPaint)
        fillPaint.shader = null

        canvas.restore()

        // 3. Glass dome outline
        strokePaint.color = ClockThemeEngine.withAlpha(palette.primaryText, 55)
        strokePaint.strokeWidth = 2f
        canvas.drawPath(nixieDomePath, strokePaint)

        // 4. Metallic base socket
        val collarH = baseH * 0.30f
        rectB.set(-halfW * 1.03f, glassBottom - 2f, halfW * 1.03f, glassBottom + collarH)
        fillPaint.shader = nixieBaseShader
        canvas.drawRoundRect(rectB, 5f, 5f, fillPaint)

        rectC.set(-halfW * 0.94f, glassBottom + collarH - 2f, halfW * 0.94f, halfH)
        canvas.drawRoundRect(rectC, 6f, 6f, fillPaint)
        fillPaint.shader = null

        // Subtle socket pins / rim highlight
        strokePaint.color = ClockThemeEngine.withAlpha(glowColor, 85)
        strokePaint.strokeWidth = 1.6f
        canvas.drawLine(-halfW * 0.85f, glassBottom, halfW * 0.85f, glassBottom, strokePaint)

        strokePaint.color = 0x33FFFFFF
        strokePaint.strokeWidth = 1.4f
        canvas.drawRoundRect(rectB, 5f, 5f, strokePaint)

        canvas.restore()
    }

    private fun drawNeonDot(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        glowColor: Int,
        alpha: Int,
    ) {
        fillPaint.shader = null
        fillPaint.color = ClockThemeEngine.withAlpha(glowColor, (alpha * 0.22f).toInt())
        canvas.drawCircle(cx, cy, radius * 2.6f, fillPaint)
        fillPaint.color = ClockThemeEngine.withAlpha(glowColor, (alpha * 0.55f).toInt())
        canvas.drawCircle(cx, cy, radius * 1.5f, fillPaint)
        fillPaint.color = ClockThemeEngine.withAlpha(
            ClockThemeEngine.lerpColor(glowColor, 0xFFFFF4E0.toInt(), 0.65f),
            alpha,
        )
        canvas.drawCircle(cx, cy, radius * 0.85f, fillPaint)
    }

    // -------------------------------------------------------------------------
    // 3. Vestaboard-Style Mechanical Split-Flap Display
    // -------------------------------------------------------------------------

    fun drawSplitFlap(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: ThemePalette,
        hoursText: String,
        minutesText: String,
        dateText: String,
        weatherLine: String,
        nextAlarmText: String,
        headline: String,
        nowElapsedMs: Long,
        sunrise: Float,
    ) {
        if (w <= 0f || h <= 0f) return

        updateSplitFlapTargets(hoursText, minutesText, weatherLine, dateText, headline, nowElapsedMs)

        val padX = w * 0.032f

        // Subtle top header bar (date on left, next alarm on right)
        val topHeaderY = h * 0.082f
        textPaint.textSize = h * 0.044f
        if (dateText.isNotEmpty()) {
            textPaint.color = palette.secondaryText
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(dateText, padX, topHeaderY, textPaint)
        }
        if (nextAlarmText.isNotEmpty()) {
            textPaint.color = palette.accent
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(nextAlarmText, w - padX, topHeaderY, textPaint)
        }

        // Upper hero mechanical flap row: H H : M M  +  3 temp cells (e.g. "21°")
        val heroTop = h * 0.135f
        val heroH = h * 0.445f
        val tileGap = w * 0.012f
        val colonW = w * 0.036f
        val sectionGap = w * 0.032f
        val tempTileW = w * 0.072f
        val tempSectionW = tempTileW * TEMP_FLAP_SLOTS + tileGap * (TEMP_FLAP_SLOTS - 1)
        val timeSectionW = (w - padX * 2f) - tempSectionW - sectionGap
        val timeTileW = (timeSectionW - tileGap * 2f - colonW) * 0.25f

        val h0X = padX
        val h1X = h0X + timeTileW + tileGap
        val colonCx = h1X + timeTileW + colonW * 0.5f
        val m0X = h1X + timeTileW + colonW
        val m1X = m0X + timeTileW + tileGap

        drawFlapCell(canvas, 0, h0X, heroTop, timeTileW, heroH, palette, nowElapsedMs, isAccent = false)
        drawFlapCell(canvas, 1, h1X, heroTop, timeTileW, heroH, palette, nowElapsedMs, isAccent = false)
        drawFlapCell(canvas, 2, m0X, heroTop, timeTileW, heroH, palette, nowElapsedMs, isAccent = false)
        drawFlapCell(canvas, 3, m1X, heroTop, timeTileW, heroH, palette, nowElapsedMs, isAccent = false)

        // Mechanical colon dots between HH and MM
        fillPaint.shader = null
        fillPaint.color = if (sunrise > 0.05f) {
            ClockThemeEngine.lerpColor(palette.accent, WARM_AMBER_GLOW, (sunrise * 0.4f).coerceIn(0f, 0.4f))
        } else {
            palette.accent
        }
        val colonDotR = w * 0.008f
        canvas.drawCircle(colonCx, heroTop + heroH * 0.36f, colonDotR, fillPaint)
        canvas.drawCircle(colonCx, heroTop + heroH * 0.64f, colonDotR, fillPaint)

        // Temperature flap tiles on the right (aligned to lower 72% of hero row)
        val tempTop = heroTop + heroH * 0.24f
        val tempH = heroH * 0.76f
        val tempStartX = w - padX - tempSectionW
        for (i in 0 until TEMP_FLAP_SLOTS) {
            val tx = tempStartX + i * (tempTileW + tileGap)
            drawFlapCell(
                canvas = canvas,
                slotIndex = TIME_FLAP_SLOTS + i,
                left = tx,
                top = tempTop,
                width = tempTileW,
                height = tempH,
                palette = palette,
                nowElapsedMs = nowElapsedMs,
                isAccent = true,
            )
        }

        // Small "TEMP" mechanical label above temp cells
        condensedBoldPaint.color = ClockThemeEngine.withAlpha(palette.secondaryText, 190)
        condensedBoldPaint.textSize = h * 0.036f
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("TEMP", tempStartX, tempTop - h * 0.022f, condensedBoldPaint)

        // Lower mechanical character tile row (18 chars: headline / weather / date)
        val tickerTop = h * 0.655f
        val tickerH = h * 0.215f
        val tickerGap = w * 0.006f
        val tickerW = (w - padX * 2f - tickerGap * (TICKER_FLAP_SLOTS - 1)) / TICKER_FLAP_SLOTS.toFloat()

        for (i in 0 until TICKER_FLAP_SLOTS) {
            val cx = padX + i * (tickerW + tickerGap)
            drawFlapCell(
                canvas = canvas,
                slotIndex = TIME_FLAP_SLOTS + TEMP_FLAP_SLOTS + i,
                left = cx,
                top = tickerTop,
                width = tickerW,
                height = tickerH,
                palette = palette,
                nowElapsedMs = nowElapsedMs,
                isAccent = false,
            )
        }

        // Bottom subtle weather line when headline occupies the ticker
        if (headline.isNotEmpty() && weatherLine.isNotEmpty()) {
            textPaint.color = ClockThemeEngine.withAlpha(palette.secondaryText, 200)
            textPaint.textSize = h * 0.040f
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(weatherLine, w * 0.5f, h * 0.945f, textPaint)
        }
    }

    private fun updateSplitFlapTargets(
        hoursText: String,
        minutesText: String,
        weatherLine: String,
        dateText: String,
        headline: String,
        nowElapsedMs: Long,
    ) {
        // 0..3: HH MM
        setFlapSlotTarget(0, charAtOrZero(hoursText, 0, padLeft = hoursText.length == 1), nowElapsedMs)
        setFlapSlotTarget(1, charAtOrZero(hoursText, if (hoursText.length == 1) 0 else 1, padLeft = false), nowElapsedMs)
        setFlapSlotTarget(2, charAtOrZero(minutesText, 0, padLeft = minutesText.length == 1), nowElapsedMs)
        setFlapSlotTarget(3, charAtOrZero(minutesText, if (minutesText.length == 1) 0 else 1, padLeft = false), nowElapsedMs)

        // 4..6: temperature extracted from weatherLine without allocations
        extractTempChars(weatherLine, tempCharBuf)
        for (i in 0 until TEMP_FLAP_SLOTS) {
            setFlapSlotTarget(TIME_FLAP_SLOTS + i, tempCharBuf[i], nowElapsedMs)
        }

        // 7..24: 18-char ticker row (headline -> weatherLine -> dateText)
        val source = when {
            headline.isNotEmpty() -> headline
            weatherLine.isNotEmpty() -> weatherLine
            dateText.isNotEmpty() -> dateText
            else -> ""
        }
        val visibleLen = min(source.length, TICKER_FLAP_SLOTS)
        val leftPad = (TICKER_FLAP_SLOTS - visibleLen) / 2
        for (i in 0 until TICKER_FLAP_SLOTS) {
            val srcIdx = i - leftPad
            val ch = if (srcIdx in 0 until visibleLen) source[srcIdx].uppercaseChar() else ' '
            setFlapSlotTarget(TIME_FLAP_SLOTS + TEMP_FLAP_SLOTS + i, ch, nowElapsedMs)
        }

        splitFlapInitialized = true
    }

    private fun setFlapSlotTarget(slot: Int, newChar: Char, nowElapsedMs: Long) {
        if (!splitFlapInitialized) {
            splitFlapPrev[slot] = newChar
            splitFlapTarget[slot] = newChar
            splitFlapStartMs[slot] = -1L
            return
        }
        if (splitFlapTarget[slot] == newChar) return

        val currentVisible = splitFlapChar(splitFlapPrev[slot], splitFlapTarget[slot], slotProgress(slot, nowElapsedMs))
        splitFlapPrev[slot] = currentVisible
        splitFlapTarget[slot] = newChar
        splitFlapStartMs[slot] = nowElapsedMs
        lastFlapAnimStartMs = nowElapsedMs
    }

    private fun slotProgress(slot: Int, nowElapsedMs: Long): Float {
        val start = splitFlapStartMs[slot]
        if (start < 0L) return 1f
        val elapsed = nowElapsedMs - start
        if (elapsed <= 0L) return 0f
        if (elapsed >= FLAP_DURATION_MS) return 1f
        return elapsed.toFloat() / FLAP_DURATION_MS.toFloat()
    }

    private fun drawFlapCell(
        canvas: Canvas,
        slotIndex: Int,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        palette: ThemePalette,
        nowElapsedMs: Long,
        isAccent: Boolean,
    ) {
        val radius = min(width, height) * 0.11f
        val midY = top + height * 0.5f
        val progress = slotProgress(slotIndex, nowElapsedMs)
        val fromChar = splitFlapPrev[slotIndex]
        val toChar = splitFlapTarget[slotIndex]
        val displayChar = splitFlapChar(fromChar, toChar, progress)

        val topCardColor = ClockThemeEngine.lerpColor(palette.cardBg, 0xFFFFFFFF.toInt(), 0.06f)
        val bottomCardColor = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF000000.toInt(), 0.14f)
        val charColor = if (isAccent) palette.accent else palette.primaryText

        // Outer mechanical housing shadow
        rectA.set(left, top, left + width, top + height)
        fillPaint.shader = null
        fillPaint.color = ClockThemeEngine.lerpColor(palette.cardBg, 0xFF000000.toInt(), 0.45f)
        canvas.drawRoundRect(rectA, radius, radius, fillPaint)

        // Top static half
        canvas.save()
        clipRect.set(left, top, left + width, midY - 1f)
        canvas.clipRect(clipRect)
        fillPaint.color = topCardColor
        canvas.drawRoundRect(rectA, radius, radius, fillPaint)
        drawFlapChar(canvas, displayChar, left + width * 0.5f, midY, width, height, charColor)
        canvas.restore()

        // Bottom static half
        canvas.save()
        clipRect.set(left, midY + 1f, left + width, top + height)
        canvas.clipRect(clipRect)
        fillPaint.color = bottomCardColor
        canvas.drawRoundRect(rectA, radius, radius, fillPaint)
        val bottomChar = if (progress < 0.5f && fromChar != toChar) fromChar else displayChar
        drawFlapChar(canvas, bottomChar, left + width * 0.5f, midY, width, height, charColor)
        canvas.restore()

        // Kinetic dropping flap leaf during transition (0f < progress < 1f)
        if (progress > 0f && progress < 1f && fromChar != toChar) {
            val foldCos = cos((progress * PI).toDouble()).toFloat()
            val scaleY = abs(foldCos).coerceAtLeast(0.04f)
            val shadeAlpha = ((1f - scaleY) * 115f).toInt().coerceIn(0, 140)

            canvas.save()
            if (foldCos >= 0f) {
                // Upper half folding downward toward hinge
                clipRect.set(left, top, left + width, midY)
                canvas.clipRect(clipRect)
                canvas.scale(1f, scaleY, left + width * 0.5f, midY)
                fillPaint.color = topCardColor
                canvas.drawRoundRect(rectA, radius, radius, fillPaint)
                drawFlapChar(canvas, fromChar, left + width * 0.5f, midY, width, height, charColor)
                fillPaint.color = ClockThemeEngine.withAlpha(0xFF000000.toInt(), shadeAlpha)
                canvas.drawRoundRect(rectA, radius, radius, fillPaint)
            } else {
                // Lower half swinging down into place
                clipRect.set(left, midY, left + width, top + height)
                canvas.clipRect(clipRect)
                canvas.scale(1f, scaleY, left + width * 0.5f, midY)
                fillPaint.color = bottomCardColor
                canvas.drawRoundRect(rectA, radius, radius, fillPaint)
                drawFlapChar(canvas, displayChar, left + width * 0.5f, midY, width, height, charColor)
                fillPaint.color = ClockThemeEngine.withAlpha(0xFF000000.toInt(), shadeAlpha)
                canvas.drawRoundRect(rectA, radius, radius, fillPaint)
            }
            canvas.restore()
        }

        // Crisp center hinge gap + side mechanical hinge pins
        fillPaint.color = 0xCC000000.toInt()
        canvas.drawRect(left, midY - 1.2f, left + width, midY + 1.2f, fillPaint)

        val pinW = (width * 0.055f).coerceIn(2f, 6f)
        val pinH = (height * 0.085f).coerceIn(4f, 12f)
        fillPaint.color = ClockThemeEngine.withAlpha(palette.divider, 230)
        canvas.drawRect(left, midY - pinH * 0.5f, left + pinW, midY + pinH * 0.5f, fillPaint)
        canvas.drawRect(left + width - pinW, midY - pinH * 0.5f, left + width, midY + pinH * 0.5f, fillPaint)

        // Subtle outer border
        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 165)
        strokePaint.strokeWidth = 1.4f
        canvas.drawRoundRect(rectA, radius, radius, strokePaint)
    }

    private fun drawFlapChar(
        canvas: Canvas,
        ch: Char,
        cx: Float,
        midY: Float,
        tileW: Float,
        tileH: Float,
        color: Int,
    ) {
        if (ch == ' ') return
        singleCharBuf[0] = ch
        condensedBoldPaint.color = color
        condensedBoldPaint.textAlign = Paint.Align.CENTER
        condensedBoldPaint.textSize = min(tileH * 0.76f, tileW * 0.92f)
        val baseline = midY - (condensedBoldPaint.descent() + condensedBoldPaint.ascent()) * 0.5f
        canvas.drawText(singleCharBuf, 0, 1, cx, baseline, condensedBoldPaint)
    }

    private fun charAtOrZero(text: String, index: Int, padLeft: Boolean): Char {
        if (padLeft) return '0'
        return if (index in text.indices) text[index] else '0'
    }

    private fun isOddDigitString(text: String): Boolean {
        if (text.isEmpty()) return false
        val last = text[text.lastIndex]
        return last in '0'..'9' && ((last - '0') and 1) == 1
    }

    private fun extractTempChars(weatherLine: String, out: CharArray) {
        out[0] = ' '
        out[1] = '-'
        out[2] = '-'
        if (weatherLine.isEmpty()) return

        var start = -1
        var end = -1
        for (i in weatherLine.indices) {
            val c = weatherLine[i]
            if (start < 0) {
                if (c == '-' || c in '0'..'9') {
                    start = i
                    end = i + 1
                }
            } else {
                if (c in '0'..'9') {
                    end = i + 1
                } else {
                    break
                }
            }
        }
        if (start < 0) return

        val len = end - start
        when {
            len == 1 -> {
                out[0] = ' '
                out[1] = weatherLine[start]
                out[2] = '°'
            }
            len == 2 -> {
                out[0] = weatherLine[start]
                out[1] = weatherLine[start + 1]
                out[2] = '°'
            }
            else -> {
                out[0] = weatherLine[start]
                out[1] = weatherLine[start + 1]
                out[2] = weatherLine[start + 2]
            }
        }
    }

    companion object {
        const val FLAP_DURATION_MS: Long = 350L

        private const val VU_MIN_ANGLE_DEG = -45f
        private const val VU_MAX_ANGLE_DEG = 45f
        private const val VU_ZERO_DB_LEVEL = 0.78f
        private const val VU_ATTACK_FACTOR = 0.35f
        private const val VU_RELEASE_FACTOR = 0.12f

        private const val VU_DANGER_RED = 0xFFE53935.toInt()
        private const val WARM_AMBER_GLOW = 0xFFFFB74D.toInt()
        private const val NIXIE_DEFAULT_ORANGE = 0xFFFF6A00.toInt()
        private const val TWO_PI_F = (2.0 * PI).toFloat()

        private const val TIME_FLAP_SLOTS = 4
        private const val TEMP_FLAP_SLOTS = 3
        private const val TICKER_FLAP_SLOTS = 18
        private const val TOTAL_FLAP_SLOTS = TIME_FLAP_SLOTS + TEMP_FLAP_SLOTS + TICKER_FLAP_SLOTS

        private const val FLAP_DRUM = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ:.-°/+"

        /**
         * Maps normalized audio level (0f..1f) to analog VU needle angle in degrees (-45°..+45°).
         */
        fun vuNeedleAngleDeg(level: Float): Float {
            val clamped = level.coerceIn(0f, 1f)
            return VU_MIN_ANGLE_DEG + clamped * (VU_MAX_ANGLE_DEG - VU_MIN_ANGLE_DEG)
        }

        /**
         * Ballistic needle smoothing: fast attack (0.35f) when rising, smooth release (0.12f) when falling.
         */
        fun smoothNeedle(current: Float, target: Float): Float {
            val c = current.coerceIn(0f, 1f)
            val t = target.coerceIn(0f, 1f)
            val factor = if (t > c) VU_ATTACK_FACTOR else VU_RELEASE_FACTOR
            return (c + (t - c) * factor).coerceIn(0f, 1f)
        }

        /**
         * Cycles cleanly along the mechanical split-flap drum from [from] to [to] as [progress]
         * advances from 0f to 1f.
         */
        fun splitFlapChar(from: Char, to: Char, progress: Float): Char {
            val p = progress.coerceIn(0f, 1f)
            if (p <= 0f || from == to) return from
            if (p >= 1f) return to

            val fromIdx = FLAP_DRUM.indexOf(from.uppercaseChar())
            val toIdx = FLAP_DRUM.indexOf(to.uppercaseChar())
            if (fromIdx < 0 || toIdx < 0) {
                return if (p < 0.5f) from else to
            }

            val drumLen = FLAP_DRUM.length
            val rawSteps = (toIdx - fromIdx + drumLen) % drumLen
            if (rawSteps == 0) return to
            val step = (rawSteps * p).toInt().coerceIn(0, rawSteps)
            return FLAP_DRUM[(fromIdx + step) % drumLen]
        }
    }
}
