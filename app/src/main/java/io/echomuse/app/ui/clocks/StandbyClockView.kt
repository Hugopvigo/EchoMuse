package io.echomuse.app.ui.clocks

import android.content.Context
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
import android.os.SystemClock
import android.view.View
import io.echomuse.app.R
import io.echomuse.app.integrations.HourlyForecast
import io.echomuse.app.integrations.OpenMeteoClient
import io.echomuse.app.ui.AvatarEmotion
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class StandbyTouchZone {
    MUSE_ORB,
    WEATHER,
    NOW_PLAYING,
    ALARM,
    NEUTRAL,
}

data class ForecastDayUi(
    val label: String,
    val iconKind: String,
    val maxTemp: Int,
    val minTemp: Int,
    val precipProb: Int,
)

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
    val currentTempInt: Int? = null,
    val currentIconKind: String = "PARTLY_CLOUDY",
    val todayMaxMin: String = "",
    val forecastDays: List<ForecastDayUi> = emptyList(),
    val avatarBitmap: Bitmap? = null,
    val nowPlayingLine: String = "",
    val nowPlayingActive: Boolean = false,
    val mirrored: Boolean = false,
    val hourlyForecast: List<HourlyForecast> = emptyList(),
    val photoBitmap: Bitmap? = null,
    val voiceLevel: Float = 0f,
    val emotion: AvatarEmotion = AvatarEmotion.NEUTRAL,
    val expressionBitmap: Bitmap? = null,
    val weatherLat: Double = OpenMeteoClient.DEFAULT_LAT,
    val analogSweepSeconds: Boolean = true,
    val activeTimerBadge: String = "",
    val hour24: Int = 0,
    val dayOfYear: Int = 1,
    val dynamicBackground: Boolean = false,
    val topInsetDp: Float = 0f,
    val bottomInsetDp: Float = 0f,
)

/**
 * Zero-allocation Canvas clock supporting all 17 EchoMuse v2.0 clock faces
 * tuned for Echo Show 5 (960x480 landscape, 1 GB RAM).
 */
class StandbyClockView(context: Context) : View(context) {
    private val retroDrawer = RetroKineticClockDrawer()
    private val modernDrawer = ModernAmbientClockDrawer()
    private val standbyHintMuse: String = context.getString(R.string.standby_hint_muse)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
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
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val avatarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val avatarOrbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val tileRect = RectF()
    private val tileInnerRect = RectF()
    private val pillRect = RectF()
    private val cardRect = RectF()
    private val weatherCardRect = RectF()
    private val forecastCardRect = RectF()
    private val avatarDstRect = RectF()
    private val avatarSrcRect = Rect()
    private val tmpRect = RectF()
    private val nightAlarmHitRect = RectF()
    private val avatarClipPath = Path()
    private val weatherPath = Path()
    private val lcarsPath = Path()

    private var style: ClockStyle = ClockStyle.OVERLAP
    private var skin: ClockSkin = ClockSkin.OBSIDIAN
    private var palette: ThemePalette = ClockThemeEngine.palette(skin)
    private var data: StandbyClockData = StandbyClockData("00:00", "00", "")
    var musicLevelProvider: (() -> Float?)? = null

    private var hoursText: String = "00"
    private var minutesText: String = "00"
    private var prevHoursText: String = "00"
    private var prevMinutesText: String = "00"
    private var flipInitialized: Boolean = false
    private var flipHoursChanged: Boolean = false
    private var flipMinutesChanged: Boolean = false
    private var flipAnimStartMs: Long = -1L
    private var hoursInt: Int = 0
    private var minutesInt: Int = 0
    private var secondsInt: Int = 0
    private var weatherLine: String = ""
    private var nightAlarmLine: String = ""
    private var statusLabel: String = "READY"
    private var statusLabelUpper: String = "READY"
    private var dateTextUpper: String = ""
    private var museCurrentTempText: String = "--°"
    private var activeTimerBadgeText: String = ""
    private var isSpanishLocale: Boolean = Locale.getDefault().language.equals("es", ignoreCase = true)
    private var isLightBg: Boolean = false

    private var forecastCount: Int = 0
    private val forecastLabels = Array(MAX_FORECAST_DAYS) { "" }
    private val forecastIconKinds = Array(MAX_FORECAST_DAYS) { "PARTLY_CLOUDY" }
    private val forecastTempTexts = Array(MAX_FORECAST_DAYS) { "" }
    private val forecastPrecipTexts = Array(MAX_FORECAST_DAYS) { "" }
    private val forecastPrecipProbs = IntArray(MAX_FORECAST_DAYS)

    private var bgShader: LinearGradient? = null
    private var sunShader: RadialGradient? = null
    private var avatarRingShader: RadialGradient? = null
    private var avatarOrbShader: RadialGradient? = null
    private var lastShaderW = 0
    private var lastShaderH = 0
    private var lastSunrise = -1f
    private var lastTopColor = 0
    private var lastBottomColor = 0
    private var lastSunX = -1f
    private var lastSunY = -1f
    private var lastSunRadius = -1f
    private var lastAvatarRingColor = 0
    private var lastAvatarRingAlpha = -1
    private var lastAvatarOrbAccent = 0
    private var lastAvatarOrbCard = 0
    private var lastMirrored = false
    private var lastShaderStyle: ClockStyle? = null
    private var lastInsetH = -1f

    fun update(style: ClockStyle, skin: ClockSkin, data: StandbyClockData) {
        if (this.style == style && this.skin == skin && this.data == data) return
        val effectiveSkin = if (style == ClockStyle.NIGHT_RED) ClockSkin.NIGHT_RED else skin
        this.style = style
        this.skin = skin
        this.data = data
        val basePalette = ClockThemeEngine.palette(effectiveSkin)
        val baseBgLum = (((basePalette.bgTop ushr 16) and 0xFF) * 299 +
            ((basePalette.bgTop ushr 8) and 0xFF) * 587 +
            (basePalette.bgTop and 0xFF) * 114)
        this.palette = if (data.dynamicBackground && style != ClockStyle.NIGHT_RED && baseBgLum > 150000) {
            basePalette.copy(
                primaryText = 0xFFF8FAFC.toInt(),
                secondaryText = 0xFFB8C7DC.toInt(),
                cardBg = 0xFF111827.toInt(),
                divider = 0xFF334155.toInt(),
            )
        } else {
            basePalette
        }

        val oldHours = hoursText
        val oldMinutes = minutesText
        val colonIdx = data.timeText.indexOf(':')
        if (colonIdx > 0 && colonIdx < data.timeText.lastIndex) {
            hoursText = data.timeText.substring(0, colonIdx)
            minutesText = data.timeText.substring(colonIdx + 1)
        } else {
            hoursText = data.timeText
            minutesText = ""
        }
        if (!flipInitialized) {
            prevHoursText = hoursText
            prevMinutesText = minutesText
            flipHoursChanged = false
            flipMinutesChanged = false
            flipAnimStartMs = -1L
            flipInitialized = true
        } else if (hoursText != oldHours || minutesText != oldMinutes) {
            prevHoursText = oldHours
            prevMinutesText = oldMinutes
            flipHoursChanged = hoursText != oldHours
            flipMinutesChanged = minutesText != oldMinutes
            flipAnimStartMs = SystemClock.elapsedRealtime()
        }
        hoursInt = hoursText.toIntOrNull() ?: 0
        minutesInt = minutesText.toIntOrNull() ?: 0
        secondsInt = data.secondsText.toIntOrNull() ?: 0
        activeTimerBadgeText = if (data.activeTimerBadge.isNotEmpty()) "⏱ ${data.activeTimerBadge}" else ""
        isSpanishLocale = Locale.getDefault().language.equals("es", ignoreCase = true)

        weatherLine = when {
            data.weatherTemp.isNotEmpty() && data.weatherCondition.isNotEmpty() ->
                "${data.weatherTemp} · ${data.weatherCondition}"
            data.weatherTemp.isNotEmpty() -> data.weatherTemp
            else -> data.weatherCondition
        }

        museCurrentTempText = when {
            data.currentTempInt != null -> "${data.currentTempInt}°"
            data.weatherTemp.isNotEmpty() -> data.weatherTemp
            else -> "--°"
        }

        nightAlarmLine = if (data.nextAlarmText.isNotEmpty()) data.nextAlarmText else ""
        statusLabel = when {
            data.micMuted -> context.getString(R.string.standby_pill_mic_off)
            data.wakeListening -> context.getString(R.string.standby_pill_listening)
            data.connectionText.isNotEmpty() -> data.connectionText
            else -> context.getString(R.string.standby_pill_ready)
        }
        statusLabelUpper = statusLabel.uppercase(Locale.getDefault())
        dateTextUpper = if (data.dateText.isNotEmpty()) data.dateText.uppercase(Locale.getDefault()) else ""

        val fSize = min(data.forecastDays.size, MAX_FORECAST_DAYS)
        forecastCount = fSize
        for (i in 0 until fSize) {
            val day = data.forecastDays[i]
            forecastLabels[i] = day.label
            forecastIconKinds[i] = day.iconKind
            forecastTempTexts[i] = "${day.maxTemp}°/${day.minTemp}°"
            forecastPrecipProbs[i] = day.precipProb
            forecastPrecipTexts[i] = if (day.precipProb > 0) "${day.precipProb}%" else ""
        }

        val effectiveBgTop = if (data.dynamicBackground && style != ClockStyle.NIGHT_RED) {
            val effectiveHour = if (data.hour24 != 0 || hoursInt == 0) data.hour24 else hoursInt
            ClockThemeEngine.dynamicBackground(effectiveHour, data.currentIconKind).first
        } else {
            palette.bgTop
        }
        val bgR = (effectiveBgTop ushr 16) and 0xFF
        val bgG = (effectiveBgTop ushr 8) and 0xFF
        val bgB = effectiveBgTop and 0xFF
        isLightBg = (bgR * 299 + bgG * 587 + bgB * 114) > 150000

        rebuildShadersIfNeeded()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShadersIfNeeded(force = true)
    }

    private fun rebuildShadersIfNeeded(force: Boolean = false) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val progress = data.sunriseProgress.coerceIn(0f, 1f)
        val topColor: Int
        val bottomColor: Int
        if (progress > 0f) {
            val (sTop, sBottom) = ClockThemeEngine.sunriseBackground(progress)
            topColor = sTop
            bottomColor = sBottom
        } else if (data.dynamicBackground && style != ClockStyle.NIGHT_RED) {
            val effectiveHour = if (data.hour24 != 0 || hoursInt == 0) data.hour24 else hoursInt
            val (dTop, dBottom) = ClockThemeEngine.dynamicBackground(effectiveHour, data.currentIconKind)
            topColor = dTop
            bottomColor = dBottom
        } else {
            topColor = palette.bgTop
            bottomColor = palette.bgBottom
        }

        if (force || w != lastShaderW || h != lastShaderH || topColor != lastTopColor || bottomColor != lastBottomColor) {
            bgShader = LinearGradient(0f, 0f, 0f, hf, topColor, bottomColor, Shader.TileMode.CLAMP)
            bgPaint.shader = bgShader
            lastTopColor = topColor
            lastBottomColor = bottomColor
        }

        if (progress > 0f) {
            val sunX = wf * 0.5f
            val sunY = hf * (0.98f - 0.58f * progress)
            val sunRadius = hf * (0.28f + 0.34f * progress)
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

        val dockMode = style == ClockStyle.MUSE_DOCK
        val mirroredLayout = data.mirrored && !dockMode
        val rightLeft = if (mirroredLayout) wf * 0.03f else wf * 0.56f
        val rightRight = if (mirroredLayout) wf * 0.44f else wf * 0.97f
        val colW = rightRight - rightLeft
        val density = resources.displayMetrics.density
        val insetH = (hf - (data.topInsetDp + data.bottomInsetDp) * density).coerceAtLeast(160f)
        val avatarCx = (rightLeft + rightRight) * 0.5f
        val avatarCy = if (dockMode) insetH * 0.44f else insetH * 0.425f
        val avatarR = if (dockMode) {
            min(colW * 0.43f, insetH * 0.375f).coerceAtLeast(24f)
        } else {
            min(colW * 0.36f, insetH * 0.325f).coerceAtLeast(24f)
        }

        val ringColor = when {
            data.micMuted -> COLOR_MIC_MUTED
            data.wakeListening -> palette.accent
            else -> palette.accentAlt
        }
        val ringAlpha = if (data.wakeListening) 120 else 72
        val geomChanged = mirroredLayout != lastMirrored ||
            style != lastShaderStyle ||
            insetH != lastInsetH
        if (force || geomChanged || w != lastShaderW || h != lastShaderH || ringColor != lastAvatarRingColor || ringAlpha != lastAvatarRingAlpha) {
            avatarRingShader = RadialGradient(
                avatarCx,
                avatarCy,
                avatarR * 1.24f,
                intArrayOf(
                    ClockThemeEngine.withAlpha(ringColor, ringAlpha),
                    ClockThemeEngine.withAlpha(ringColor, ringAlpha / 3),
                    0x00000000,
                ),
                floatArrayOf(0.68f, 0.85f, 1f),
                Shader.TileMode.CLAMP,
            )
            avatarRingPaint.shader = avatarRingShader
            lastAvatarRingColor = ringColor
            lastAvatarRingAlpha = ringAlpha
        }

        val orbAccent = if (data.micMuted) COLOR_MIC_MUTED else palette.accent
        val orbCard = palette.cardBg
        if (force || geomChanged || w != lastShaderW || h != lastShaderH || orbAccent != lastAvatarOrbAccent || orbCard != lastAvatarOrbCard) {
            avatarOrbShader = RadialGradient(
                avatarCx,
                avatarCy - avatarR * 0.25f,
                avatarR * 1.15f,
                intArrayOf(
                    ClockThemeEngine.withAlpha(orbAccent, 72),
                    ClockThemeEngine.lerpColor(orbCard, palette.bgTop, 0.35f),
                    palette.bgTop,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            avatarOrbPaint.shader = avatarOrbShader
            lastAvatarOrbAccent = orbAccent
            lastAvatarOrbCard = orbCard
        }
        lastMirrored = mirroredLayout
        lastShaderStyle = style
        lastInsetH = insetH

        lastShaderW = w
        lastShaderH = h
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val progress = data.sunriseProgress.coerceIn(0f, 1f)
        val nowMs = SystemClock.elapsedRealtime()
        val canAnimate = visibility == VISIBLE && isAttachedToWindow
        val selfDrawsBackground = when (style) {
            ClockStyle.SOLAR_HORIZON,
            ClockStyle.WORD_CLOCK,
            ClockStyle.PIXEL_MATRIX,
            ClockStyle.EDITORIAL,
            ClockStyle.PHOTO_FRAME,
            ClockStyle.MUSE_STAGE,
            -> true
            else -> false
        }

        val density = resources.displayMetrics.density
        val topInset = (data.topInsetDp * density).coerceIn(0f, h * 0.25f)
        val bottomInset = (data.bottomInsetDp * density).coerceIn(0f, h * 0.28f)
        val hasInsets = topInset > 0.5f || bottomInset > 0.5f
        val drawH = (h - topInset - bottomInset).coerceAtLeast(160f)

        if (!selfDrawsBackground || hasInsets) {
            if (bgShader == null) {
                rebuildShadersIfNeeded(force = true)
            }
            if ((style == ClockStyle.NIGHT_RED || style == ClockStyle.PIXEL_MATRIX) && progress <= 0f) {
                canvas.drawColor(0xFF000000.toInt())
            } else {
                canvas.drawRect(0f, 0f, w, h, bgPaint)
            }
            if (!selfDrawsBackground && progress > 0f && sunShader != null) {
                val sunX = w * 0.5f
                val sunY = h * (0.98f - 0.58f * progress)
                val sunRadius = h * (0.28f + 0.34f * progress)
                canvas.drawCircle(sunX, sunY, sunRadius, sunPaint)
            }
        }

        val effectiveHour24 = if (data.hour24 != 0 || hoursInt == 0) data.hour24 else hoursInt
        val activeNowPlaying = if (data.nowPlayingActive) data.nowPlayingLine else ""
        val effectiveWeatherTemp = if (data.weatherTemp.isNotEmpty()) data.weatherTemp else museCurrentTempText

        if (hasInsets) {
            canvas.save()
            canvas.translate(0f, topInset)
            canvas.clipRect(0f, 0f, w, drawH)
        }
        val ch = drawH

        when (style) {
            ClockStyle.MUSE_HUB -> drawMuseHub(canvas, w, ch, progress, dockMode = false)
            ClockStyle.MUSE_DOCK -> drawMuseHub(canvas, w, ch, progress, dockMode = true)
            ClockStyle.DASHBOARD -> drawDashboard(canvas, w, ch, progress)
            ClockStyle.OVERLAP -> drawOverlap(canvas, w, ch, progress)
            ClockStyle.FLIP -> drawFlip(canvas, w, ch, progress, nowMs, canAnimate)
            ClockStyle.ANALOG -> drawAnalog(canvas, w, ch, progress, canAnimate)
            ClockStyle.LCARS_PRO -> drawLcarsPro(canvas, w, ch, progress)
            ClockStyle.NIGHT_RED -> drawNightRed(canvas, w, ch, progress, nowMs, canAnimate)
            ClockStyle.USAGE_METERS -> drawOverlap(canvas, w, ch, progress)
            ClockStyle.VU_METER -> {
                val liveMusic = if (data.nowPlayingActive) musicLevelProvider?.invoke() else null
                val vuLevel = when {
                    data.voiceLevel > 0.02f -> data.voiceLevel
                    liveMusic != null -> liveMusic
                    data.nowPlayingActive -> (0.34f + 0.18f * sin(nowMs * 0.0045) + 0.10f * sin(nowMs * 0.011)).toFloat().coerceIn(0f, 1f)
                    else -> data.voiceLevel
                }
                retroDrawer.drawVuMeter(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    dateText = data.dateText,
                    weatherLine = weatherLine,
                    nowPlayingLine = activeNowPlaying,
                    voiceLevel = vuLevel,
                    sunrise = progress,
                )
                if (canAnimate && (data.nowPlayingActive || data.voiceLevel > 0.02f)) {
                    postInvalidateDelayed(VU_ANIM_DELAY_MS)
                }
            }
            ClockStyle.NIXIE -> {
                retroDrawer.drawNixie(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    hoursText = hoursText,
                    minutesText = minutesText,
                    secondsText = data.secondsText,
                    dateText = data.dateText,
                    weatherLine = weatherLine,
                    nextAlarmText = data.nextAlarmText,
                    sunrise = progress,
                )
            }
            ClockStyle.SPLIT_FLAP -> {
                val headline = if (activeNowPlaying.isNotEmpty()) activeNowPlaying else data.cardTitle
                retroDrawer.drawSplitFlap(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    hoursText = hoursText,
                    minutesText = minutesText,
                    dateText = data.dateText,
                    weatherLine = weatherLine,
                    nextAlarmText = data.nextAlarmText,
                    headline = headline,
                    nowElapsedMs = nowMs,
                    sunrise = progress,
                )
                if (canAnimate && retroDrawer.isAnimating(nowMs)) {
                    postInvalidateDelayed(SPLIT_FLAP_ANIM_DELAY_MS)
                }
            }
            ClockStyle.SOLAR_HORIZON -> {
                modernDrawer.drawSolarHorizon(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    dateText = data.dateText,
                    weatherLine = weatherLine,
                    nextAlarmText = data.nextAlarmText,
                    hour24 = effectiveHour24,
                    minute = minutesInt,
                    dayOfYear = data.dayOfYear,
                    latDeg = data.weatherLat,
                    sunrise = progress,
                )
            }
            ClockStyle.WORD_CLOCK -> {
                modernDrawer.drawWordClock(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    hour24 = effectiveHour24,
                    minute = minutesInt,
                    isSpanish = isSpanishLocale,
                    dateText = data.dateText,
                    weatherLine = weatherLine,
                    nextAlarmText = data.nextAlarmText,
                    sunrise = progress,
                )
            }
            ClockStyle.PIXEL_MATRIX -> {
                modernDrawer.drawPixelMatrix(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    secondsText = data.secondsText,
                    dateText = data.dateText,
                    weatherTemp = effectiveWeatherTemp,
                    iconKind = data.currentIconKind,
                    nowPlayingLine = activeNowPlaying,
                    nowElapsedMs = nowMs,
                    sunrise = progress,
                )
                if (canAnimate && data.nowPlayingActive) {
                    postInvalidateDelayed(PIXEL_MATRIX_ANIM_DELAY_MS)
                }
            }
            ClockStyle.EDITORIAL -> {
                val note = if (data.cardBody.isNotEmpty()) data.cardBody else data.cardTitle
                modernDrawer.drawEditorial(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    dateText = data.dateText,
                    weatherTemp = effectiveWeatherTemp,
                    weatherCondition = data.weatherCondition,
                    hourly = data.hourlyForecast,
                    nextAlarmText = data.nextAlarmText,
                    noteText = note,
                    sunrise = progress,
                )
            }
            ClockStyle.PHOTO_FRAME -> {
                modernDrawer.drawPhotoFrame(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    dateText = data.dateText,
                    weatherTemp = effectiveWeatherTemp,
                    weatherCondition = data.weatherCondition,
                    photoBitmap = data.photoBitmap,
                    sunrise = progress,
                )
            }
            ClockStyle.MUSE_STAGE -> {
                val stageSpeech = when {
                    data.cardBody.isNotEmpty() -> data.cardBody
                    activeNowPlaying.isNotEmpty() -> activeNowPlaying
                    else -> standbyHintMuse
                }
                modernDrawer.drawMuseStage(
                    canvas = canvas,
                    w = w,
                    h = ch,
                    palette = palette,
                    timeText = data.timeText,
                    dateText = data.dateText,
                    weatherTemp = effectiveWeatherTemp,
                    iconKind = data.currentIconKind,
                    emotion = data.emotion,
                    expressionBitmap = data.expressionBitmap ?: data.avatarBitmap,
                    voiceLevel = data.voiceLevel,
                    speechText = stageSpeech,
                    hour24 = effectiveHour24,
                    sunrise = progress,
                )
            }
        }

        if (hasInsets) {
            canvas.restore()
        }

        if (activeTimerBadgeText.isNotEmpty()) {
            drawActiveTimerBadge(canvas, w, h)
        }
    }

    fun hitTestZone(x: Float, rawY: Float): StandbyTouchZone {
        val w = width.toFloat()
        val fullH = height.toFloat()
        if (w <= 0f || fullH <= 0f) return StandbyTouchZone.NEUTRAL
        val density = resources.displayMetrics.density
        val topInset = (data.topInsetDp * density).coerceIn(0f, fullH * 0.25f)
        val bottomInset = (data.bottomInsetDp * density).coerceIn(0f, fullH * 0.28f)
        val h = (fullH - topInset - bottomInset).coerceAtLeast(160f)
        val y = rawY - topInset
        if (y < 0f || y > h) return StandbyTouchZone.NEUTRAL
        val hasNowPlaying = data.nowPlayingActive && data.nowPlayingLine.isNotEmpty()
        val hasAlarm = data.nextAlarmText.isNotEmpty()

        return when (style) {
            ClockStyle.MUSE_HUB, ClockStyle.MUSE_DOCK -> {
                val dockMode = style == ClockStyle.MUSE_DOCK
                val mirroredLayout = data.mirrored && !dockMode
                val avatarLeft = if (mirroredLayout) w * 0.03f else w * 0.56f
                val avatarRight = if (mirroredLayout) w * 0.44f else w * 0.97f
                if (x in avatarLeft..avatarRight) {
                    if (!dockMode && hasNowPlaying && y >= h * 0.74f) {
                        StandbyTouchZone.NOW_PLAYING
                    } else if (y in h * 0.06f..h * (if (dockMode) 0.84f else 0.78f)) {
                        StandbyTouchZone.MUSE_ORB
                    } else {
                        StandbyTouchZone.NEUTRAL
                    }
                } else {
                    val leftPad = if (mirroredLayout) w * 0.46f else w * 0.032f
                    val leftRight = if (mirroredLayout) w * 0.968f else w * 0.54f
                    val leftW = (leftRight - leftPad).coerceAtLeast(120f)
                    val clockZoneFrac = if (dockMode) 0.625f else 0.555f
                    val wxLeft = leftPad + leftW * clockZoneFrac + w * 0.015f
                    when {
                        x in wxLeft..leftRight && y in h * 0.168f..h * 0.538f -> StandbyTouchZone.WEATHER
                        !dockMode && x in leftPad..leftRight && y in h * 0.578f..h * 0.855f -> StandbyTouchZone.WEATHER
                        hasAlarm && x in leftPad..wxLeft && y in h * 0.46f..h * 0.56f -> StandbyTouchZone.ALARM
                        else -> StandbyTouchZone.NEUTRAL
                    }
                }
            }
            ClockStyle.MUSE_STAGE -> {
                val cx = w * 0.5f
                val cy = h * 0.45f
                val hitR = min(w, h) * 0.30f
                val dx = x - cx
                val dy = y - cy
                when {
                    dx * dx + dy * dy <= hitR * hitR -> StandbyTouchZone.MUSE_ORB
                    x >= w * 0.78f && y <= h * 0.22f -> StandbyTouchZone.WEATHER
                    hasNowPlaying && y >= h * 0.80f -> StandbyTouchZone.NOW_PLAYING
                    else -> StandbyTouchZone.NEUTRAL
                }
            }
            ClockStyle.DASHBOARD -> when {
                x >= w * 0.54f && y in h * 0.08f..h * 0.92f -> StandbyTouchZone.MUSE_ORB
                x < w * 0.54f && y in h * 0.62f..h * 0.78f -> StandbyTouchZone.WEATHER
                hasAlarm && x < w * 0.54f && y in h * 0.78f..h * 0.92f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.ANALOG -> when {
                x >= w * 0.60f && y in h * 0.44f..h * 0.72f -> StandbyTouchZone.WEATHER
                hasAlarm && x >= w * 0.60f && y in h * 0.72f..h * 0.84f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.LCARS_PRO -> {
                if (x >= w * 0.18f && y in h * 0.60f..h * 0.89f) {
                    val rel = (x - w * 0.18f) / (w * 0.80f)
                    when {
                        rel < 0.33f -> StandbyTouchZone.WEATHER
                        rel < 0.66f -> if (hasAlarm) StandbyTouchZone.ALARM else StandbyTouchZone.NEUTRAL
                        else -> if (hasNowPlaying) StandbyTouchZone.NOW_PLAYING else StandbyTouchZone.MUSE_ORB
                    }
                } else {
                    StandbyTouchZone.NEUTRAL
                }
            }
            ClockStyle.VU_METER -> when {
                y >= h * 0.70f && x >= w * 0.30f && y < h * 0.83f && weatherLine.isNotEmpty() -> StandbyTouchZone.WEATHER
                y >= h * 0.83f && x >= w * 0.30f && hasNowPlaying -> StandbyTouchZone.NOW_PLAYING
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.NIXIE -> when {
                y <= h * 0.16f && x >= w * 0.55f -> StandbyTouchZone.WEATHER
                hasAlarm && y >= h * 0.84f && x <= w * 0.55f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.SPLIT_FLAP -> when {
                hasAlarm && y <= h * 0.14f && x >= w * 0.55f -> StandbyTouchZone.ALARM
                x >= w * 0.70f && y in h * 0.14f..h * 0.60f -> StandbyTouchZone.WEATHER
                hasNowPlaying && y >= h * 0.64f -> StandbyTouchZone.NOW_PLAYING
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.SOLAR_HORIZON,
            ClockStyle.OVERLAP,
            ClockStyle.FLIP,
            ClockStyle.USAGE_METERS,
            -> when {
                y >= h * 0.80f && x <= w * 0.48f -> StandbyTouchZone.WEATHER
                hasAlarm && y >= h * 0.80f && x >= w * 0.52f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.WORD_CLOCK -> when {
                x >= w * 0.64f && y in h * 0.46f..h * 0.66f -> StandbyTouchZone.WEATHER
                hasAlarm && x >= w * 0.64f && y in h * 0.66f..h * 0.88f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.PIXEL_MATRIX -> when {
                x <= w * 0.32f && y <= h * 0.68f -> StandbyTouchZone.WEATHER
                hasNowPlaying && y >= h * 0.70f -> StandbyTouchZone.NOW_PLAYING
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.EDITORIAL -> when {
                hasAlarm && y <= h * 0.16f && x >= w * 0.55f -> StandbyTouchZone.ALARM
                x >= w * 0.60f && y in h * 0.16f..h * 0.52f -> StandbyTouchZone.WEATHER
                x <= w * 0.62f && y >= h * 0.52f -> StandbyTouchZone.WEATHER
                x >= w * 0.64f && y >= h * 0.52f -> StandbyTouchZone.MUSE_ORB
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.PHOTO_FRAME -> when {
                x >= w * 0.62f && y >= h * 0.70f -> StandbyTouchZone.WEATHER
                else -> StandbyTouchZone.NEUTRAL
            }
            ClockStyle.NIGHT_RED -> when {
                hasAlarm && !nightAlarmHitRect.isEmpty && nightAlarmHitRect.contains(x, y) -> StandbyTouchZone.ALARM
                hasAlarm && nightAlarmHitRect.isEmpty && y >= h * 0.76f -> StandbyTouchZone.ALARM
                else -> StandbyTouchZone.NEUTRAL
            }
        }
    }

    private fun drawActiveTimerBadge(canvas: Canvas, w: Float, h: Float) {
        val padX = w * 0.024f
        val padY = h * 0.028f
        val pillH = h * 0.084f
        val innerPad = pillH * 0.38f

        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = h * 0.042f
        val textW = boldPaint.measureText(activeTimerBadgeText)
        val pillW = (textW + innerPad * 2f).coerceAtMost(w * 0.36f)
        val left = w - padX - pillW
        val top = padY
        pillRect.set(left, top, left + pillW, top + pillH)

        val isNightRed = style == ClockStyle.NIGHT_RED
        cardPaint.color = if (isNightRed) COLOR_TIMER_NIGHT_BG else COLOR_TIMER_AMBER_BG
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, cardPaint)
        strokePaint.color = if (isNightRed) COLOR_TIMER_NIGHT_BORDER else COLOR_TIMER_AMBER_BORDER
        strokePaint.strokeWidth = 1.8f
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, strokePaint)

        boldPaint.color = if (isNightRed) COLOR_TIMER_NIGHT_TEXT else COLOR_TIMER_AMBER_TEXT
        val baseline = (top + pillH * 0.5f) - (boldPaint.ascent() + boldPaint.descent()) * 0.5f
        drawSingleLineClipped(canvas, activeTimerBadgeText, left + innerPad, baseline, (pillW - innerPad * 2f).coerceAtLeast(12f), boldPaint)
    }

    private fun drawMuseHub(canvas: Canvas, w: Float, h: Float, sunrise: Float, dockMode: Boolean = false) {
        val mirroredLayout = data.mirrored && !dockMode
        val leftPad = if (mirroredLayout) w * 0.46f else w * 0.032f
        val leftRight = if (mirroredLayout) w * 0.968f else if (dockMode) w * 0.555f else w * 0.54f
        val leftW = (leftRight - leftPad).coerceAtLeast(120f)

        val brightSunrise = sunrise > 0.55f
        val fgColor = if (brightSunrise) 0xFF21150B.toInt() else palette.primaryText
        val subColor = if (brightSunrise) 0xFF4A2B11.toInt() else palette.secondaryText
        val cardFill = if (brightSunrise) 0xAAFFFFFF.toInt() else palette.cardBg
        val dividerColor = if (brightSunrise) 0x554A2B11.toInt() else palette.divider
        val lightIcons = isLightBg || brightSunrise

        // 1. Top bar: "Echo Muse" title + status dot/pill
        val brandDotR = h * 0.013f
        val headerY = h * 0.088f
        dotPaint.color = if (data.micMuted) COLOR_MIC_MUTED else palette.accent
        canvas.drawCircle(leftPad + brandDotR, headerY - h * 0.018f, brandDotR, dotPaint)

        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = h * 0.054f
        boldPaint.color = fgColor
        canvas.drawText(MUSE_BRAND_TITLE, leftPad + brandDotR * 3.4f, headerY, boldPaint)

        if (!dockMode) {
            val pillH = h * 0.068f
            val pillTop = headerY - pillH * 0.72f
            textPaint.textSize = h * 0.036f
            textPaint.textAlign = Paint.Align.LEFT
            val dotR = pillH * 0.17f
            val statusTextW = textPaint.measureText(statusLabel)
            val pillW = (pillH * 0.42f + dotR * 2f + pillH * 0.28f + statusTextW + pillH * 0.42f)
                .coerceAtMost(leftW * 0.52f)
            val pillLeft = leftRight - pillW
            pillRect.set(pillLeft, pillTop, leftRight, pillTop + pillH)
            val dotColor = when {
                data.micMuted -> COLOR_MIC_MUTED
                data.wakeListening -> palette.accent
                else -> palette.accentAlt
            }
            cardPaint.color = ClockThemeEngine.withAlpha(dotColor, if (brightSunrise) 68 else 46)
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, cardPaint)
            dotPaint.color = dotColor
            val pillCenterY = pillTop + pillH * 0.5f
            val statusDotX = pillLeft + pillH * 0.42f + dotR
            canvas.drawCircle(statusDotX, pillCenterY, dotR, dotPaint)
            textPaint.color = fgColor
            val statusBaselineY = pillCenterY - (textPaint.ascent() + textPaint.descent()) * 0.5f
            drawSingleLineClipped(
                canvas,
                statusLabel,
                statusDotX + dotR + pillH * 0.26f,
                statusBaselineY,
                (leftRight - (statusDotX + dotR + pillH * 0.26f) - pillH * 0.30f).coerceAtLeast(10f),
                textPaint,
            )
        }

        // Subtle divider below header
        strokePaint.color = ClockThemeEngine.withAlpha(dividerColor, 170)
        strokePaint.strokeWidth = 1.5f
        val divY = h * 0.138f
        canvas.drawLine(leftPad, divY, leftRight, divY, strokePaint)

        // 2. Middle row: Clock (left) + Weather (right) inside left half
        val midTop = if (dockMode) h * 0.165f else h * 0.160f
        val midBottom = if (dockMode) h * 0.595f else h * 0.555f
        val midH = midBottom - midTop
        val midGap = if (dockMode) w * 0.012f else w * 0.010f
        val clockZoneW = if (dockMode) leftW * 0.625f else leftW * 0.505f
        val wxLeft = leftPad + clockZoneW + midGap
        val wxW = (leftRight - wxLeft).coerceAtLeast(100f)

        // Middle-left: modern HH:mm + small seconds + date + optional alarm
        val hasSeconds = data.secondsText.isNotEmpty()
        val secGap = (w * 0.008f).coerceAtLeast(5f)
        monoBoldPaint.textAlign = Paint.Align.LEFT
        monoBoldPaint.textSize = if (dockMode) h * 0.060f else h * 0.058f
        val secW = if (hasSeconds) monoBoldPaint.measureText(data.secondsText) else 0f

        var timeSize = if (dockMode) h * 0.285f else h * 0.21f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = timeSize
        val targetTimeW = if (hasSeconds) (clockZoneW - secW - secGap).coerceAtLeast(40f) else clockZoneW
        val measuredTimeW = boldPaint.measureText(data.timeText)
        if (measuredTimeW > targetTimeW && measuredTimeW > 0f) {
            timeSize *= (targetTimeW / measuredTimeW)
            boldPaint.textSize = timeSize
        }
        val finalTimeW = boldPaint.measureText(data.timeText)
        if (finalTimeW > targetTimeW && finalTimeW > 0f) {
            timeSize *= (targetTimeW / finalTimeW)
            boldPaint.textSize = timeSize
        }
        val timeY = midTop + midH * 0.52f
        boldPaint.color = fgColor
        canvas.drawText(data.timeText, leftPad, timeY, boldPaint)

        if (hasSeconds) {
            monoBoldPaint.color = palette.accent
            canvas.drawText(data.secondsText, leftPad + finalTimeW + secGap, timeY - timeSize * 0.36f, monoBoldPaint)
        }

        if (data.dateText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.054f
            textPaint.color = subColor
            drawSingleLineClipped(canvas, data.dateText, leftPad, midTop + midH * 0.78f, clockZoneW, textPaint)
        }

        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.042f
            textPaint.color = palette.accentAlt
            drawSingleLineClipped(canvas, data.nextAlarmText, leftPad, midTop + midH * 0.96f, clockZoneW, textPaint)
        }

        // Middle-right: Current Weather (Option B: borderless floating beside clock in Muse Dock; card in Muse Hub)
        val wxTop = if (dockMode) midTop + midH * 0.08f else midTop
        val wxBottom = if (dockMode) midBottom - midH * 0.08f else midBottom
        val wxH = wxBottom - wxTop
        val wxRadius = h * 0.036f
        weatherCardRect.set(wxLeft, wxTop, leftRight, wxBottom)
        if (!dockMode) {
            cardPaint.color = cardFill
            canvas.drawRoundRect(weatherCardRect, wxRadius, wxRadius, cardPaint)
            strokePaint.color = dividerColor
            strokePaint.strokeWidth = 1.6f
            canvas.drawRoundRect(weatherCardRect, wxRadius, wxRadius, strokePaint)
        }

        val wxPad = if (dockMode) wxW * 0.03f else wxW * 0.09f
        val wxInnerW = (wxW - wxPad * 2f).coerceAtLeast(30f)
        val iconR = min(wxW * 0.17f, wxH * 0.19f)
        val iconCx = wxLeft + wxPad + iconR
        val iconCy = wxTop + wxH * 0.34f
        drawWeatherIcon(canvas, data.currentIconKind, iconCx, iconCy, iconR, lightIcons)

        val tempStartX = iconCx + iconR + wxW * 0.06f
        val tempMaxW = (leftRight - wxPad - tempStartX).coerceAtLeast(24f)
        var tempSize = if (dockMode) h * 0.112f else h * 0.115f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = tempSize
        val measuredTempW = boldPaint.measureText(museCurrentTempText)
        if (measuredTempW > tempMaxW && measuredTempW > 0f) {
            tempSize *= (tempMaxW / measuredTempW)
            boldPaint.textSize = tempSize
        }
        boldPaint.color = fgColor
        val tempBaselineY = iconCy - (boldPaint.ascent() + boldPaint.descent()) * 0.5f
        drawSingleLineClipped(canvas, museCurrentTempText, tempStartX, tempBaselineY, tempMaxW, boldPaint)

        if (data.weatherCondition.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = if (dockMode) h * 0.038f else h * 0.044f
            textPaint.color = fgColor
            drawSingleLineClipped(
                canvas,
                data.weatherCondition,
                wxLeft + wxPad,
                wxTop + wxH * 0.70f,
                wxInnerW,
                textPaint,
            )
        }
        if (data.todayMaxMin.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = if (dockMode) h * 0.032f else h * 0.036f
            textPaint.color = subColor
            drawSingleLineClipped(
                canvas,
                data.todayMaxMin,
                wxLeft + wxPad,
                wxTop + wxH * 0.89f,
                wxInnerW,
                textPaint,
            )
        }

        // 3. Bottom-left: 7-day Forecast Strip (skipped in MUSE_DOCK so the circular dock + mini-player have dedicated space)
        val stripTop = h * 0.578f
        val stripBottom = h * 0.855f
        val stripH = stripBottom - stripTop
        if (dockMode) {
            // Dedicated open space for StandbyQuickDockOverlay (dock buttons + inline mini-player)
        } else if (forecastCount > 0) {
            val fGap = w * 0.006f
            val fCardW = (leftW - fGap * (forecastCount - 1)) / forecastCount
            val fRadius = h * 0.028f
            val daySize = min(h * 0.035f, fCardW * 0.27f)
            val tempRangeSize = min(h * 0.030f, fCardW * 0.22f)
            val precipSize = min(h * 0.026f, fCardW * 0.21f)
            val fIconR = min(fCardW * 0.26f, stripH * 0.145f)

            for (i in 0 until forecastCount) {
                val cLeft = leftPad + i * (fCardW + fGap)
                val cRight = cLeft + fCardW
                val cCx = (cLeft + cRight) * 0.5f
                forecastCardRect.set(cLeft, stripTop, cRight, stripBottom)
                cardPaint.color = cardFill
                canvas.drawRoundRect(forecastCardRect, fRadius, fRadius, cardPaint)
                strokePaint.color = ClockThemeEngine.withAlpha(dividerColor, 185)
                strokePaint.strokeWidth = 1.2f
                canvas.drawRoundRect(forecastCardRect, fRadius, fRadius, strokePaint)

                // Day label
                boldPaint.textAlign = Paint.Align.CENTER
                boldPaint.textSize = daySize
                boldPaint.color = if (i == 0) palette.accent else fgColor
                canvas.drawText(forecastLabels[i], cCx, stripTop + stripH * 0.20f, boldPaint)

                // Weather vector icon
                drawWeatherIcon(canvas, forecastIconKinds[i], cCx, stripTop + stripH * 0.46f, fIconR, lightIcons)

                // High/Low temp
                val tText = forecastTempTexts[i]
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = tempRangeSize
                val tW = textPaint.measureText(tText)
                val maxTW = (fCardW - 6f).coerceAtLeast(16f)
                if (tW > maxTW && tW > 0f) {
                    textPaint.textSize = tempRangeSize * (maxTW / tW)
                }
                textPaint.color = fgColor
                canvas.drawText(tText, cCx, stripTop + stripH * 0.74f, textPaint)

                // Precipitation probability when available
                val pText = forecastPrecipTexts[i]
                if (pText.isNotEmpty()) {
                    textPaint.textAlign = Paint.Align.CENTER
                    textPaint.textSize = precipSize
                    textPaint.color = if (forecastPrecipProbs[i] >= 50) COLOR_RAIN_BLUE else palette.accentAlt
                    canvas.drawText(pText, cCx, stripTop + stripH * 0.90f, textPaint)
                }
            }
        } else {
            val bannerH = stripH * 0.56f
            val bannerTop = stripTop + (stripH - bannerH) * 0.5f
            forecastCardRect.set(leftPad, bannerTop, leftRight, bannerTop + bannerH)
            cardPaint.color = cardFill
            canvas.drawRoundRect(forecastCardRect, h * 0.030f, h * 0.030f, cardPaint)
            strokePaint.color = dividerColor
            strokePaint.strokeWidth = 1.4f
            canvas.drawRoundRect(forecastCardRect, h * 0.030f, h * 0.030f, strokePaint)

            val fallbackMsg = if (data.nextAlarmText.isNotEmpty()) {
                data.nextAlarmText
            } else {
                context.getString(R.string.standby_loading_forecast)
            }
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = h * 0.044f
            textPaint.color = subColor
            val bannerBaselineY = (bannerTop + bannerH * 0.5f) - (textPaint.ascent() + textPaint.descent()) * 0.5f
            drawSingleLineClipped(canvas, fallbackMsg, leftPad + leftW * 0.5f, bannerBaselineY, leftW - 32f, textPaint)
        }

        // 4. Avatar column (swaps Left/Right every 2 min when mirrored to prevent burn-in)
        val rightLeft = if (mirroredLayout) w * 0.03f else w * 0.56f
        val rightRight = if (mirroredLayout) w * 0.44f else w * 0.97f
        val colW = (rightRight - rightLeft).coerceAtLeast(100f)
        val cx = (rightLeft + rightRight) * 0.5f
        val cy = if (dockMode) h * 0.44f else h * 0.425f
        val avatarR = if (dockMode) {
            min(colW * 0.43f, h * 0.375f).coerceAtLeast(28f)
        } else {
            min(colW * 0.36f, h * 0.325f).coerceAtLeast(24f)
        }

        // Subtle glowing accent ring
        if (avatarRingShader != null) {
            canvas.drawCircle(cx, cy, avatarR * 1.24f, avatarRingPaint)
        }

        val ringStrokeColor = when {
            data.micMuted -> COLOR_MIC_MUTED
            data.wakeListening -> palette.accent
            else -> palette.accentAlt
        }
        if (data.wakeListening) {
            strokePaint.color = ClockThemeEngine.withAlpha(palette.accent, 92)
            strokePaint.strokeWidth = h * 0.012f
            canvas.drawCircle(cx, cy, avatarR + h * 0.024f, strokePaint)
        }

        val bmp = data.avatarBitmap
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val bw = bmp.width
            val bh = bmp.height
            val crop = min(bw, bh)
            val sx = (bw - crop) / 2
            val sy = (bh - crop) / 2
            avatarSrcRect.set(sx, sy, sx + crop, sy + crop)
            avatarDstRect.set(cx - avatarR, cy - avatarR, cx + avatarR, cy + avatarR)
            avatarClipPath.rewind()
            avatarClipPath.addCircle(cx, cy, avatarR, Path.Direction.CW)

            val saved = canvas.save()
            canvas.clipPath(avatarClipPath)
            canvas.drawBitmap(bmp, avatarSrcRect, avatarDstRect, bitmapPaint)
            canvas.restoreToCount(saved)
        } else {
            // Stylized glowing Muse waveform/orb placeholder
            if (avatarOrbShader != null) {
                canvas.drawCircle(cx, cy, avatarR, avatarOrbPaint)
            } else {
                cardPaint.color = cardFill
                canvas.drawCircle(cx, cy, avatarR, cardPaint)
            }
            strokePaint.color = ClockThemeEngine.withAlpha(ringStrokeColor, 64)
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(cx, cy, avatarR * 0.72f, strokePaint)

            // Centered 7-bar Muse waveform
            val barCount = WAVE_BAR_FACTORS.size
            val barSpacing = avatarR * 0.165f
            val totalSpan = barSpacing * (barCount - 1)
            val startBarX = cx - totalSpan * 0.5f
            val maxHalfH = avatarR * 0.38f
            handPaint.strokeWidth = (avatarR * 0.075f).coerceAtLeast(4f)
            for (i in 0 until barCount) {
                val factor = if (data.micMuted) 0.16f else WAVE_BAR_FACTORS[i]
                val halfH = maxHalfH * factor
                val bx = startBarX + i * barSpacing
                handPaint.color = when {
                    data.micMuted -> ClockThemeEngine.withAlpha(COLOR_MIC_MUTED, 190)
                    i % 2 == 0 -> palette.accent
                    else -> palette.accentAlt
                }
                canvas.drawLine(bx, cy - halfH, bx, cy + halfH, handPaint)
            }
        }

        // Crisp ring border around avatar circle
        strokePaint.color = ClockThemeEngine.withAlpha(ringStrokeColor, if (data.wakeListening) 235 else 185)
        strokePaint.strokeWidth = (h * 0.008f).coerceAtLeast(2.5f)
        canvas.drawCircle(cx, cy, avatarR + 1.5f, strokePaint)

        // Pill beneath avatar: in Muse Dock skip duplicate song pill since the inline mini-player is on the left
        val hasNowPlaying = !dockMode && data.nowPlayingActive && data.nowPlayingLine.isNotEmpty()
        val hintText = if (hasNowPlaying) data.nowPlayingLine else context.getString(R.string.standby_hint_muse)
        val bPillH = h * 0.095f
        val maxBPillW = colW * 0.96f
        textPaint.textSize = h * 0.041f
        textPaint.textAlign = Paint.Align.LEFT
        val bPadX = bPillH * 0.48f
        val leadDotR = if (hasNowPlaying) bPillH * 0.12f else 0f
        val leadExtra = if (hasNowPlaying) leadDotR * 2f + bPillH * 0.24f else 0f
        val measuredHintW = textPaint.measureText(hintText)
        val bPillW = (bPadX * 2f + leadExtra + measuredHintW).coerceAtMost(maxBPillW)
        val bPillCenterY = (cy + avatarR + h * 0.115f).coerceAtMost(h * 0.93f - bPillH * 0.5f)
        val bPillLeft = cx - bPillW * 0.5f
        val bPillTop = bPillCenterY - bPillH * 0.5f

        pillRect.set(bPillLeft, bPillTop, bPillLeft + bPillW, bPillTop + bPillH)
        cardPaint.color = if (hasNowPlaying) {
            ClockThemeEngine.withAlpha(if (brightSunrise) 0xFF1F140A.toInt() else palette.cardBg, 228)
        } else {
            ClockThemeEngine.withAlpha(if (brightSunrise) 0xFF1F140A.toInt() else palette.cardBg, 175)
        }
        canvas.drawRoundRect(pillRect, bPillH * 0.5f, bPillH * 0.5f, cardPaint)
        strokePaint.color = if (hasNowPlaying) ClockThemeEngine.withAlpha(palette.accent, 150) else dividerColor
        strokePaint.strokeWidth = 1.4f
        canvas.drawRoundRect(pillRect, bPillH * 0.5f, bPillH * 0.5f, strokePaint)

        var tx = bPillLeft + bPadX
        if (hasNowPlaying) {
            dotPaint.color = palette.accent
            canvas.drawCircle(tx + leadDotR, bPillCenterY, leadDotR, dotPaint)
            tx += leadExtra
        }
        val maxHintTextW = (bPillLeft + bPillW - bPadX - tx).coerceAtLeast(20f)
        textPaint.color = if (brightSunrise) 0xFFFFF4DE.toInt() else if (hasNowPlaying) palette.primaryText else subColor
        val hintBaselineY = bPillCenterY - (textPaint.ascent() + textPaint.descent()) * 0.5f
        drawSingleLineClipped(canvas, hintText, tx, hintBaselineY, maxHintTextW, textPaint)
    }

    private fun drawOverlap(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val padX = w * 0.055f
        val digitSize = h * 0.58f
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
        val baseY = h * 0.66f

        if (sunrise > 0f && sunrise <= 0.55f) {
            boldPaint.color = 0x55000000
            canvas.drawText(hoursText, startX, baseY + 4f, boldPaint)
            if (minutesText.isNotEmpty()) {
                canvas.drawText(minutesText, startX + hWidth - overlap, baseY + 4f, boldPaint)
            }
        }

        boldPaint.color = ClockThemeEngine.withAlpha(primaryColor, 228)
        canvas.drawText(hoursText, startX, baseY, boldPaint)

        if (minutesText.isNotEmpty()) {
            boldPaint.color = ClockThemeEngine.withAlpha(secondaryColor, 214)
            canvas.drawText(minutesText, startX + hWidth - overlap, baseY + h * 0.04f, boldPaint)
        }

        if (data.secondsText.isNotEmpty()) {
            monoBoldPaint.textSize = h * 0.11f
            monoBoldPaint.textAlign = Paint.Align.RIGHT
            monoBoldPaint.color = subColor
            canvas.drawText(data.secondsText, w - padX, h * 0.20f, monoBoldPaint)
        }

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = h * 0.075f
        textPaint.color = subColor
        if (data.dateText.isNotEmpty()) {
            canvas.drawText(data.dateText, padX, h * 0.13f, textPaint)
        }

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

    private fun drawFlip(canvas: Canvas, w: Float, h: Float, sunrise: Float, nowMs: Long, canAnimate: Boolean) {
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

        val elapsed = if (flipAnimStartMs > 0L) nowMs - flipAnimStartMs else FLIP_ANIM_DURATION_MS
        val animating = flipAnimStartMs > 0L && elapsed in 0L until FLIP_ANIM_DURATION_MS && (flipHoursChanged || flipMinutesChanged)
        val flipProgress = if (animating) elapsed.toFloat() / FLIP_ANIM_DURATION_MS.toFloat() else 1f
        if (!animating && (flipHoursChanged || flipMinutesChanged)) {
            flipHoursChanged = false
            flipMinutesChanged = false
            prevHoursText = hoursText
            prevMinutesText = minutesText
        }

        boldPaint.textSize = tileH * 0.76f
        boldPaint.textAlign = Paint.Align.CENTER
        val textOffsetY = -(boldPaint.ascent() + boldPaint.descent()) * 0.5f

        drawFlipTile(
            canvas,
            padX,
            tileTop,
            padX + tileW,
            tileBottom,
            radius,
            tileFill,
            borderColor,
            hingeColor,
            prevHoursText,
            hoursText,
            if (animating && flipHoursChanged) flipProgress else 1f,
            digitColor,
            textOffsetY,
        )

        val rightLeft = padX + tileW + gap
        drawFlipTile(
            canvas,
            rightLeft,
            tileTop,
            rightLeft + tileW,
            tileBottom,
            radius,
            tileFill,
            borderColor,
            hingeColor,
            prevMinutesText,
            minutesText,
            if (animating && flipMinutesChanged) flipProgress else 1f,
            digitColor,
            textOffsetY,
        )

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

        if (animating && canAnimate) {
            postInvalidateOnAnimation()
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
        prevLabel: String,
        label: String,
        flipProgress: Float,
        digitColor: Int,
        textOffsetY: Float,
    ) {
        val midY = (top + bottom) * 0.5f
        val cx = (left + right) * 0.5f
        val textY = midY + textOffsetY
        tileRect.set(left, top, right, bottom)
        tileInnerRect.set(left + 2f, top + 2f, right - 2f, midY)

        if (flipProgress >= 1f || prevLabel == label) {
            cardPaint.color = fillColor
            canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
            cardPaint.color = 0x10FFFFFF
            canvas.drawRoundRect(tileInnerRect, radius * 0.85f, radius * 0.85f, cardPaint)
            boldPaint.color = digitColor
            canvas.drawText(label, cx, textY, boldPaint)
        } else {
            // Static top half showing upcoming digit
            val sTop = canvas.save()
            canvas.clipRect(left, top, right, midY)
            cardPaint.color = fillColor
            canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
            cardPaint.color = 0x10FFFFFF
            canvas.drawRoundRect(tileInnerRect, radius * 0.85f, radius * 0.85f, cardPaint)
            boldPaint.color = digitColor
            canvas.drawText(label, cx, textY, boldPaint)
            canvas.restoreToCount(sTop)

            // Static bottom half showing previous digit until midpoint, then new digit
            val sBot = canvas.save()
            canvas.clipRect(left, midY, right, bottom)
            cardPaint.color = fillColor
            canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
            boldPaint.color = digitColor
            canvas.drawText(if (flipProgress < 0.5f) prevLabel else label, cx, textY, boldPaint)
            canvas.restoreToCount(sBot)

            // 3D vertical folding leaf + dynamic hinge shadow
            val foldCos = cos((flipProgress * PI).toDouble()).toFloat()
            val scaleY = abs(foldCos).coerceAtLeast(0.04f)
            val shadowAlpha = ((1f - scaleY) * 145f).toInt().coerceIn(0, 160)

            val sLeaf = canvas.save()
            if (foldCos >= 0f) {
                canvas.clipRect(left, top, right, midY)
                canvas.scale(1f, scaleY, cx, midY)
                cardPaint.color = fillColor
                canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
                cardPaint.color = 0x10FFFFFF
                canvas.drawRoundRect(tileInnerRect, radius * 0.85f, radius * 0.85f, cardPaint)
                boldPaint.color = digitColor
                canvas.drawText(prevLabel, cx, textY, boldPaint)
                cardPaint.color = ClockThemeEngine.withAlpha(0xFF000000.toInt(), shadowAlpha)
                canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
            } else {
                canvas.clipRect(left, midY, right, bottom)
                canvas.scale(1f, scaleY, cx, midY)
                cardPaint.color = fillColor
                canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
                boldPaint.color = digitColor
                canvas.drawText(label, cx, textY, boldPaint)
                cardPaint.color = ClockThemeEngine.withAlpha(0xFF000000.toInt(), shadowAlpha)
                canvas.drawRoundRect(tileRect, radius, radius, cardPaint)
            }
            canvas.restoreToCount(sLeaf)
        }

        strokePaint.color = hingeColor
        strokePaint.strokeWidth = 5f
        canvas.drawLine(left + 2f, midY, right - 2f, midY, strokePaint)

        cardPaint.color = borderColor
        canvas.drawCircle(left + 12f, midY, 5f, cardPaint)
        canvas.drawCircle(right - 12f, midY, 5f, cardPaint)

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

        // Left column: dynamically shrink timeText so timeText + gap + secondsText ALWAYS fits
        val maxClockRowW = (splitX - padX * 1.4f).coerceAtLeast(80f)
        val hasSeconds = data.secondsText.isNotEmpty()
        val secGap = (w * 0.012f).coerceAtLeast(8f)
        monoBoldPaint.textAlign = Paint.Align.LEFT
        monoBoldPaint.textSize = h * 0.11f
        val secWidth = if (hasSeconds) monoBoldPaint.measureText(data.secondsText) else 0f

        var timeSize = h * 0.34f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = timeSize
        val targetTimeW = if (hasSeconds) (maxClockRowW - secWidth - secGap).coerceAtLeast(40f) else maxClockRowW
        val measuredTimeW = boldPaint.measureText(data.timeText)
        if (measuredTimeW > targetTimeW && measuredTimeW > 0f) {
            timeSize *= (targetTimeW / measuredTimeW)
            boldPaint.textSize = timeSize
        }
        var finalTimeW = boldPaint.measureText(data.timeText)
        if (finalTimeW > targetTimeW && finalTimeW > 0f) {
            timeSize *= (targetTimeW / finalTimeW)
            boldPaint.textSize = timeSize
            finalTimeW = boldPaint.measureText(data.timeText)
        }

        boldPaint.color = fgColor
        val timeY = h * 0.43f
        canvas.drawText(data.timeText, padX, timeY, boldPaint)

        if (hasSeconds) {
            monoBoldPaint.color = palette.accent
            canvas.drawText(data.secondsText, padX + finalTimeW + secGap, timeY - timeSize * 0.40f, monoBoldPaint)
        }

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = h * 0.072f
        textPaint.color = subColor
        if (data.dateText.isNotEmpty()) {
            drawSingleLineClipped(canvas, data.dateText, padX, h * 0.55f, maxClockRowW, textPaint)
        }

        if (weatherLine.isNotEmpty()) {
            boldPaint.textSize = h * 0.095f
            boldPaint.color = palette.accentAlt
            drawSingleLineClipped(canvas, weatherLine, padX, h * 0.72f, maxClockRowW, boldPaint)
        }

        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textSize = h * 0.064f
            textPaint.color = subColor
            drawSingleLineClipped(canvas, data.nextAlarmText, padX, h * 0.85f, maxClockRowW, textPaint)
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
            data.micMuted -> COLOR_MIC_MUTED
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

        val title = if (data.cardTitle.isNotEmpty()) data.cardTitle else "Muse"
        boldPaint.textSize = h * 0.084f
        boldPaint.color = fgColor
        boldPaint.textAlign = Paint.Align.LEFT
        drawSingleLineClipped(canvas, title, innerX, padY + h * 0.28f, maxTextWidth, boldPaint)

        val body = if (data.cardBody.isNotEmpty()) data.cardBody else context.getString(R.string.standby_hint_muse)
        textPaint.textSize = h * 0.062f
        textPaint.color = subColor
        drawWrappedLines(canvas, body, innerX, padY + h * 0.41f, maxTextWidth, h * 0.088f, 3, textPaint)

        cardPaint.color = palette.accent
        canvas.drawRect(innerX, h - padY - 22f, innerX + 64f, h - padY - 17f, cardPaint)
    }

    private fun drawAnalog(canvas: Canvas, w: Float, h: Float, sunrise: Float, canAnimate: Boolean) {
        val brightSunrise = sunrise > 0.55f
        val fgColor = if (brightSunrise) 0xFF21150B.toInt() else palette.primaryText
        val subColor = if (brightSunrise) 0xFF4A2B11.toInt() else palette.secondaryText
        val dialFill = if (brightSunrise) 0x66FFFFFF.toInt() else palette.cardBg
        val dividerColor = if (brightSunrise) 0x664A2B11.toInt() else palette.divider
        val lightIcons = isLightBg || brightSunrise

        val cx = w * 0.36f
        val cy = h * 0.48f
        val r = h * 0.39f

        // Crisp Braun/Swiss dial face
        cardPaint.color = dialFill
        canvas.drawCircle(cx, cy, r, cardPaint)
        strokePaint.color = dividerColor
        strokePaint.strokeWidth = (r * 0.014f).coerceAtLeast(2f)
        canvas.drawCircle(cx, cy, r, strokePaint)

        // 60 minute ticks + 12 bold hour ticks
        val outerTickR = r * 0.94f
        val minInnerR = r * 0.88f
        val hourInnerR = r * 0.82f
        val cardinalInnerR = r * 0.78f
        val minTickW = (r * 0.008f).coerceAtLeast(1.4f)
        val hourTickW = (r * 0.022f).coerceAtLeast(3.2f)
        val cardinalTickW = (r * 0.030f).coerceAtLeast(4.5f)
        handPaint.strokeCap = Paint.Cap.BUTT

        for (i in 0 until 60) {
            val angle = (i * 6.0 - 90.0) * DEG_TO_RAD
            val ca = cos(angle).toFloat()
            val sa = sin(angle).toFloat()
            val isHour = i % 5 == 0
            val isCardinal = i % 15 == 0
            val innerR = when {
                isCardinal -> cardinalInnerR
                isHour -> hourInnerR
                else -> minInnerR
            }
            handPaint.strokeWidth = when {
                isCardinal -> cardinalTickW
                isHour -> hourTickW
                else -> minTickW
            }
            handPaint.color = if (isHour) fgColor else ClockThemeEngine.withAlpha(subColor, 125)
            canvas.drawLine(cx + ca * innerR, cy + sa * innerR, cx + ca * outerTickR, cy + sa * outerTickR, handPaint)
        }

        // Smooth hour hand
        handPaint.strokeCap = Paint.Cap.ROUND
        val hourAngle = (((hoursInt % 12) + minutesInt / 60.0) * 30.0 - 90.0) * DEG_TO_RAD
        val hCos = cos(hourAngle).toFloat()
        val hSin = sin(hourAngle).toFloat()
        handPaint.color = fgColor
        handPaint.strokeWidth = (r * 0.048f).coerceAtLeast(5f)
        canvas.drawLine(cx - hCos * r * 0.12f, cy - hSin * r * 0.12f, cx + hCos * r * 0.50f, cy + hSin * r * 0.50f, handPaint)

        // Smooth minute hand
        val effectiveSeconds = if (data.analogSweepSeconds) {
            val wallMs = System.currentTimeMillis()
            ((wallMs / 1000L) % 60L) + (wallMs % 1000L) / 1000.0
        } else {
            secondsInt.toDouble()
        }
        val minuteAngle = ((minutesInt + effectiveSeconds / 60.0) * 6.0 - 90.0) * DEG_TO_RAD
        val mCos = cos(minuteAngle).toFloat()
        val mSin = sin(minuteAngle).toFloat()
        handPaint.color = fgColor
        handPaint.strokeWidth = (r * 0.032f).coerceAtLeast(3.5f)
        canvas.drawLine(cx - mCos * r * 0.14f, cy - mSin * r * 0.14f, cx + mCos * r * 0.74f, cy + mSin * r * 0.74f, handPaint)

        // Vibrant accent second hand with counterweight
        val secAngle = (effectiveSeconds * 6.0 - 90.0) * DEG_TO_RAD
        val sCos = cos(secAngle).toFloat()
        val sSin = sin(secAngle).toFloat()
        val secColor = if (data.micMuted) COLOR_MIC_MUTED else palette.accent
        handPaint.color = secColor
        handPaint.strokeWidth = (r * 0.015f).coerceAtLeast(2f)
        canvas.drawLine(cx - sCos * r * 0.22f, cy - sSin * r * 0.22f, cx + sCos * r * 0.80f, cy + sSin * r * 0.80f, handPaint)

        // Counterweight circle
        dotPaint.color = secColor
        canvas.drawCircle(cx - sCos * r * 0.15f, cy - sSin * r * 0.15f, r * 0.028f, dotPaint)

        // Center pivot cap
        dotPaint.color = secColor
        canvas.drawCircle(cx, cy, r * 0.046f, dotPaint)
        dotPaint.color = if (brightSunrise) 0xFF21150B.toInt() else palette.bgTop
        canvas.drawCircle(cx, cy, r * 0.019f, dotPaint)

        // Right column: status pill, date, weather, next alarm
        val rx = w * 0.625f
        val rMaxW = (w * 0.945f - rx).coerceAtLeast(80f)

        // Status pill
        val pillH = h * 0.082f
        val pillTop = h * 0.14f
        textPaint.textSize = h * 0.042f
        textPaint.textAlign = Paint.Align.LEFT
        val dotR = pillH * 0.17f
        val statusDotX = rx + pillH * 0.42f
        val statusTextX = statusDotX + dotR + pillH * 0.30f
        val pillW = (statusTextX - rx + textPaint.measureText(statusLabel) + pillH * 0.42f).coerceAtMost(rMaxW)
        pillRect.set(rx, pillTop, rx + pillW, pillTop + pillH)
        val dotColor = when {
            data.micMuted -> COLOR_MIC_MUTED
            data.wakeListening -> palette.accent
            else -> palette.accentAlt
        }
        cardPaint.color = ClockThemeEngine.withAlpha(dotColor, 48)
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, cardPaint)
        dotPaint.color = dotColor
        val pillCy = pillTop + pillH * 0.5f
        canvas.drawCircle(statusDotX, pillCy, dotR, dotPaint)
        textPaint.color = fgColor
        val pillBaseY = pillCy - (textPaint.ascent() + textPaint.descent()) * 0.5f
        drawSingleLineClipped(canvas, statusLabel, statusTextX, pillBaseY, (rx + pillW - statusTextX - pillH * 0.25f).coerceAtLeast(10f), textPaint)

        // Date
        if (data.dateText.isNotEmpty()) {
            boldPaint.textAlign = Paint.Align.LEFT
            boldPaint.textSize = h * 0.078f
            boldPaint.color = fgColor
            drawSingleLineClipped(canvas, data.dateText, rx, h * 0.36f, rMaxW, boldPaint)
        }

        // Accent rule
        cardPaint.color = palette.accent
        canvas.drawRect(rx, h * 0.41f, rx + w * 0.065f, h * 0.418f, cardPaint)

        // Weather icon + temp + condition
        val iconR = h * 0.056f
        drawWeatherIcon(canvas, data.currentIconKind, rx + iconR, h * 0.545f, iconR, lightIcons)
        val tempX = rx + iconR * 2.55f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = h * 0.11f
        boldPaint.color = fgColor
        val tempBaseline = h * 0.545f - (boldPaint.ascent() + boldPaint.descent()) * 0.5f
        drawSingleLineClipped(canvas, museCurrentTempText, tempX, tempBaseline, (rMaxW - iconR * 2.55f).coerceAtLeast(24f), boldPaint)

        if (data.weatherCondition.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.052f
            textPaint.color = subColor
            drawSingleLineClipped(canvas, data.weatherCondition, rx, h * 0.675f, rMaxW, textPaint)
        }

        if (data.nextAlarmText.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.054f
            textPaint.color = palette.accentAlt
            drawSingleLineClipped(canvas, data.nextAlarmText, rx, h * 0.78f, rMaxW, textPaint)
        }

        // Subtle digital time reference
        monoBoldPaint.textAlign = Paint.Align.LEFT
        monoBoldPaint.textSize = h * 0.044f
        monoBoldPaint.color = ClockThemeEngine.withAlpha(subColor, 170)
        canvas.drawText(data.timeText, rx, h * 0.875f, monoBoldPaint)

        if (data.analogSweepSeconds && canAnimate) {
            postInvalidateDelayed(ANALOG_SWEEP_DELAY_MS)
        }
    }

    private fun drawLcarsPro(canvas: Canvas, w: Float, h: Float, sunrise: Float) {
        val brightSunrise = sunrise > 0.55f
        val barPrimary = if (brightSunrise) 0xFF3E220C.toInt() else palette.accent
        val barSecondary = if (brightSunrise) 0xFF7A3B12.toInt() else palette.accentAlt
        val barTertiary = if (brightSunrise) 0xFF5A2A0E.toInt() else palette.secondaryText
        val fgColor = if (brightSunrise) 0xFF21150B.toInt() else palette.primaryText
        val subColor = if (brightSunrise) 0xFF4A2B11.toInt() else palette.secondaryText
        val barLabelColor = if (brightSunrise) 0xFFFFF4DE.toInt() else 0xFF000000.toInt()
        val lightIcons = isLightBg || brightSunrise

        val m = h * 0.042f
        val barW = w * 0.145f
        val topBarH = h * 0.105f
        val botBarH = h * 0.068f
        val gap = h * 0.016f
        val outerR = min(barW * 0.78f, h * 0.115f)
        val innerR = min(h * 0.052f, w * 0.04f)
        val elLeft = m
        val elRight = w - m
        val sideRight = elLeft + barW

        // Top LCARS elbow curving right into header bar
        val topElTop = m
        val topElBottom = h * 0.34f
        val hdrBottom = topElTop + topBarH
        val hdrBarEnd = w * 0.675f

        lcarsPath.rewind()
        lcarsPath.moveTo(elLeft, topElTop + outerR)
        tmpRect.set(elLeft, topElTop, elLeft + outerR * 2f, topElTop + outerR * 2f)
        lcarsPath.arcTo(tmpRect, 180f, 90f, false)
        lcarsPath.lineTo(hdrBarEnd, topElTop)
        lcarsPath.lineTo(hdrBarEnd, hdrBottom)
        lcarsPath.lineTo(sideRight + innerR, hdrBottom)
        tmpRect.set(sideRight, hdrBottom, sideRight + innerR * 2f, hdrBottom + innerR * 2f)
        lcarsPath.arcTo(tmpRect, 270f, -90f, false)
        lcarsPath.lineTo(sideRight, topElBottom)
        lcarsPath.lineTo(elLeft, topElBottom)
        lcarsPath.close()
        cardPaint.color = barPrimary
        canvas.drawPath(lcarsPath, cardPaint)

        // Header label & decorative rounded end cap
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.textSize = topBarH * 0.72f
        condensedBoldPaint.color = barPrimary
        val hdrBaseY = topElTop + topBarH * 0.5f - (condensedBoldPaint.ascent() + condensedBoldPaint.descent()) * 0.5f
        canvas.drawText(LCARS_HEADER_TITLE, hdrBarEnd + w * 0.016f, hdrBaseY, condensedBoldPaint)

        val capW = w * 0.036f
        val capLeft = elRight - capW
        pillRect.set(capLeft, topElTop, elRight, hdrBottom)
        cardPaint.color = barSecondary
        canvas.drawRoundRect(pillRect, topBarH * 0.5f, topBarH * 0.5f, cardPaint)

        // Bottom LCARS elbow
        val botElBottom = h - m
        val botElTop = h * 0.74f
        val ftrTop = botElBottom - botBarH
        val ftrBarEnd = elRight - capW - w * 0.012f

        lcarsPath.rewind()
        lcarsPath.moveTo(elLeft, botElTop)
        lcarsPath.lineTo(sideRight, botElTop)
        lcarsPath.lineTo(sideRight, ftrTop - innerR)
        tmpRect.set(sideRight, ftrTop - innerR * 2f, sideRight + innerR * 2f, ftrTop)
        lcarsPath.arcTo(tmpRect, 180f, -90f, false)
        lcarsPath.lineTo(ftrBarEnd, ftrTop)
        lcarsPath.lineTo(ftrBarEnd, botElBottom)
        lcarsPath.lineTo(elLeft + outerR, botElBottom)
        tmpRect.set(elLeft, botElBottom - outerR * 2f, elLeft + outerR * 2f, botElBottom)
        lcarsPath.arcTo(tmpRect, 90f, 90f, false)
        lcarsPath.close()
        cardPaint.color = barSecondary
        canvas.drawPath(lcarsPath, cardPaint)

        // Bottom-right end cap
        pillRect.set(elRight - capW, ftrTop, elRight, botElBottom)
        cardPaint.color = barPrimary
        canvas.drawRoundRect(pillRect, botBarH * 0.5f, botBarH * 0.5f, cardPaint)

        // Left sidebar stacked segmented bars
        val segStart = topElBottom + gap
        val segEnd = botElTop - gap
        val totalSegH = (segEnd - segStart - gap * 2f).coerceAtLeast(30f)
        val seg1H = totalSegH * 0.36f
        val seg2H = totalSegH * 0.34f
        val seg3H = totalSegH * 0.30f

        condensedBoldPaint.textAlign = Paint.Align.RIGHT
        condensedBoldPaint.textSize = (h * 0.040f).coerceAtMost(seg3H * 0.65f)
        val segLabelX = sideRight - w * 0.012f

        // Segment 1
        cardPaint.color = barSecondary
        canvas.drawRect(elLeft, segStart, sideRight, segStart + seg1H, cardPaint)
        condensedBoldPaint.color = barLabelColor
        canvas.drawText(LCARS_SEG_1, segLabelX, segStart + seg1H - h * 0.016f, condensedBoldPaint)

        // Segment 2 (status color tint when muted)
        val s2Top = segStart + seg1H + gap
        cardPaint.color = if (data.micMuted) COLOR_MIC_MUTED else barTertiary
        canvas.drawRect(elLeft, s2Top, sideRight, s2Top + seg2H, cardPaint)
        condensedBoldPaint.color = barLabelColor
        canvas.drawText(LCARS_SEG_2, segLabelX, s2Top + seg2H - h * 0.016f, condensedBoldPaint)

        // Segment 3
        val s3Top = s2Top + seg2H + gap
        cardPaint.color = barPrimary
        canvas.drawRect(elLeft, s3Top, sideRight, s3Top + seg3H, cardPaint)
        condensedBoldPaint.color = barLabelColor
        canvas.drawText(LCARS_SEG_3, segLabelX, s3Top + seg3H - h * 0.016f, condensedBoldPaint)

        // Main telemetry viewport
        val vx = sideRight + w * 0.036f
        val vw = (elRight - vx).coerceAtLeast(120f)
        val hasSeconds = data.secondsText.isNotEmpty()
        val secGap = w * 0.016f

        monoBoldPaint.textAlign = Paint.Align.LEFT
        monoBoldPaint.textSize = h * 0.145f
        val secW = if (hasSeconds) monoBoldPaint.measureText(data.secondsText) else 0f

        var timeSize = h * 0.36f
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.textSize = timeSize
        val targetTimeW = if (hasSeconds) (vw - secW - secGap - w * 0.01f).coerceAtLeast(40f) else vw
        val measuredTimeW = condensedBoldPaint.measureText(data.timeText)
        if (measuredTimeW > targetTimeW && measuredTimeW > 0f) {
            timeSize *= (targetTimeW / measuredTimeW)
            condensedBoldPaint.textSize = timeSize
        }
        val finalTimeW = condensedBoldPaint.measureText(data.timeText)

        val timeY = hdrBottom + h * 0.34f
        condensedBoldPaint.color = fgColor
        canvas.drawText(data.timeText, vx, timeY, condensedBoldPaint)

        if (hasSeconds) {
            monoBoldPaint.color = barSecondary
            canvas.drawText(data.secondsText, vx + finalTimeW + secGap, timeY - timeSize * 0.35f, monoBoldPaint)
        }

        // Date readout under clock
        if (dateTextUpper.isNotEmpty()) {
            condensedBoldPaint.textAlign = Paint.Align.LEFT
            condensedBoldPaint.textSize = h * 0.056f
            condensedBoldPaint.color = subColor
            drawSingleLineClipped(canvas, dateTextUpper, vx, timeY + h * 0.075f, vw, condensedBoldPaint)
        }

        // Telemetry row: weather | alarm | muse status
        val rowTop = h * 0.625f
        val rowBottom = ftrTop - h * 0.042f
        val rowH = (rowBottom - rowTop).coerceAtLeast(36f)
        val colGap = w * 0.018f
        val cellW = (vw - colGap * 2f) / 3f

        // Cell 1: Weather telemetry
        val wxIconR = min(rowH * 0.28f, cellW * 0.14f)
        drawWeatherIcon(canvas, data.currentIconKind, vx + wxIconR, rowTop + rowH * 0.56f, wxIconR, lightIcons)
        val wxTextX = vx + wxIconR * 2.5f
        val wxTextW = (cellW - wxIconR * 2.5f).coerceAtLeast(24f)
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.textSize = h * 0.032f
        condensedBoldPaint.color = barPrimary
        canvas.drawText(context.getString(R.string.standby_lcars_weather), wxTextX, rowTop + rowH * 0.24f, condensedBoldPaint)
        condensedBoldPaint.textSize = h * 0.068f
        condensedBoldPaint.color = fgColor
        drawSingleLineClipped(canvas, museCurrentTempText, wxTextX, rowTop + rowH * 0.68f, wxTextW, condensedBoldPaint)
        if (data.weatherCondition.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.032f
            textPaint.color = subColor
            drawSingleLineClipped(canvas, data.weatherCondition, wxTextX, rowTop + rowH * 0.94f, wxTextW, textPaint)
        }

        // Divider bar 1
        cardPaint.color = ClockThemeEngine.withAlpha(barSecondary, 140)
        canvas.drawRect(vx + cellW + colGap * 0.45f, rowTop, vx + cellW + colGap * 0.55f, rowBottom, cardPaint)

        // Cell 2: Alarm telemetry
        val c2X = vx + cellW + colGap
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.textSize = h * 0.032f
        condensedBoldPaint.color = barSecondary
        canvas.drawText(context.getString(R.string.standby_lcars_alarm), c2X, rowTop + rowH * 0.24f, condensedBoldPaint)
        condensedBoldPaint.textSize = h * 0.056f
        condensedBoldPaint.color = fgColor
        val alarmVal = if (data.nextAlarmText.isNotEmpty()) {
            data.nextAlarmText
        } else {
            context.getString(R.string.standby_lcars_no_alarm)
        }
        drawSingleLineClipped(canvas, alarmVal, c2X, rowTop + rowH * 0.68f, cellW, condensedBoldPaint)

        // Divider bar 2
        cardPaint.color = ClockThemeEngine.withAlpha(barPrimary, 140)
        canvas.drawRect(c2X + cellW + colGap * 0.45f, rowTop, c2X + cellW + colGap * 0.55f, rowBottom, cardPaint)

        // Cell 3: Muse status readout
        val c3X = c2X + cellW + colGap
        val statusColor = when {
            data.micMuted -> COLOR_MIC_MUTED
            data.wakeListening -> palette.accent
            else -> barTertiary
        }
        condensedBoldPaint.textAlign = Paint.Align.LEFT
        condensedBoldPaint.textSize = h * 0.032f
        condensedBoldPaint.color = barPrimary
        canvas.drawText(LCARS_LBL_STATUS, c3X, rowTop + rowH * 0.24f, condensedBoldPaint)
        condensedBoldPaint.textSize = h * 0.056f
        condensedBoldPaint.color = statusColor
        drawSingleLineClipped(canvas, statusLabelUpper, c3X, rowTop + rowH * 0.68f, cellW, condensedBoldPaint)
        if (data.nowPlayingActive && data.nowPlayingLine.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = h * 0.032f
            textPaint.color = subColor
            drawSingleLineClipped(canvas, data.nowPlayingLine, c3X, rowTop + rowH * 0.94f, cellW, textPaint)
        }
    }

    private fun drawNightRed(
        canvas: Canvas,
        w: Float,
        h: Float,
        sunrise: Float,
        nowMs: Long,
        canAnimate: Boolean,
    ) {
        val digitColor = if (sunrise > 0f) {
            ClockThemeEngine.lerpColor(0xFFFF2414.toInt(), 0xFFFFE6C2.toInt(), sunrise)
        } else {
            0xFFFF2414.toInt()
        }
        val dimColor = if (sunrise > 0f) {
            ClockThemeEngine.lerpColor(0xFFBB2214.toInt(), 0xFFDDA15E.toInt(), sunrise)
        } else {
            0xFFBB2214.toInt()
        }

        boldPaint.textAlign = Paint.Align.CENTER
        boldPaint.textSize = h * 0.44f
        boldPaint.color = digitColor
        val timeW = boldPaint.measureText(data.timeText)
        val digitAscent = boldPaint.ascent()
        val digitHeight = boldPaint.descent() - digitAscent

        val hasAlarm = nightAlarmLine.isNotEmpty()
        var alarmW = 0f
        var alarmGap = 0f
        var alarmHeight = 0f
        var alarmAscent = 0f
        if (hasAlarm) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = h * 0.072f
            textPaint.color = dimColor
            alarmW = textPaint.measureText(nightAlarmLine)
            alarmGap = h * 0.035f
            alarmAscent = textPaint.ascent()
            alarmHeight = textPaint.descent() - alarmAscent
        }

        val blockW = maxOf(timeW, alarmW)
        val blockH = digitHeight + alarmGap + alarmHeight
        val padX = w * 0.06f
        val padY = h * 0.09f

        val halfW = blockW * 0.5f
        val minCx = (padX + halfW).coerceAtMost(w * 0.5f)
        val maxCx = (w - padX - halfW).coerceAtLeast(w * 0.5f)
        val ampX = ((maxCx - minCx) * 0.5f).coerceAtLeast(0f)

        val minTop = padY
        val maxTop = (h - padY - blockH).coerceAtLeast(minTop)
        val centerTop = (minTop + maxTop) * 0.5f
        val ampY = ((maxTop - minTop) * 0.5f).coerceAtLeast(0f)

        val (nx, ny) = ClockThemeEngine.nightRedWanderPosition(nowMs)
        val cx = w * 0.5f + nx * ampX
        val blockTop = centerTop + ny * ampY

        canvas.drawText(data.timeText, cx, blockTop - digitAscent, boldPaint)

        if (hasAlarm) {
            val alarmTop = blockTop + digitHeight + alarmGap
            canvas.drawText(nightAlarmLine, cx, alarmTop - alarmAscent, textPaint)
            nightAlarmHitRect.set(
                cx - alarmW * 0.5f - 24f,
                alarmTop - 16f,
                cx + alarmW * 0.5f + 24f,
                alarmTop + alarmHeight + 20f,
            )
        } else {
            nightAlarmHitRect.setEmpty()
        }

        if (data.micMuted) {
            dotPaint.color = 0xFFCC2214.toInt()
            canvas.drawCircle(w * 0.94f, h * 0.11f, 8f, dotPaint)
        }

        if (canAnimate) {
            postInvalidateDelayed(NIGHT_RED_ANIM_DELAY_MS)
        }
    }

    private fun drawWeatherIcon(
        canvas: Canvas,
        kind: String,
        cx: Float,
        cy: Float,
        r: Float,
        lightBackground: Boolean,
    ) {
        val cloudLight = if (lightBackground) 0xFF6D7E94.toInt() else 0xFFEAF1FA.toInt()
        val cloudDark = if (lightBackground) 0xFF4D5D73.toInt() else 0xFF9EB0C7.toInt()
        val stormCloud = if (lightBackground) 0xFF3E4C61.toInt() else 0xFF7D8FA6.toInt()
        val snowColor = if (lightBackground) 0xFF3F76A8.toInt() else 0xFFD9F3FF.toInt()
        val strokeW = (r * 0.14f).coerceAtLeast(1.8f)

        when (kind) {
            "SUN" -> drawSun(canvas, cx, cy, r * 0.50f, r * 0.92f, strokeW)
            "CLOUDY" -> {
                drawCloud(canvas, cx + r * 0.18f, cy - r * 0.14f, r * 0.62f, cloudDark)
                drawCloud(canvas, cx - r * 0.10f, cy + r * 0.12f, r * 0.72f, cloudLight)
            }
            "FOG" -> {
                drawCloud(canvas, cx, cy - r * 0.18f, r * 0.66f, cloudLight)
                iconStrokePaint.color = ClockThemeEngine.withAlpha(cloudDark, 195)
                iconStrokePaint.strokeWidth = strokeW * 0.95f
                canvas.drawLine(cx - r * 0.62f, cy + r * 0.30f, cx + r * 0.55f, cy + r * 0.30f, iconStrokePaint)
                canvas.drawLine(cx - r * 0.45f, cy + r * 0.56f, cx + r * 0.65f, cy + r * 0.56f, iconStrokePaint)
                canvas.drawLine(cx - r * 0.55f, cy + r * 0.80f, cx + r * 0.35f, cy + r * 0.80f, iconStrokePaint)
            }
            "RAIN" -> {
                drawCloud(canvas, cx, cy - r * 0.18f, r * 0.74f, cloudLight)
                iconStrokePaint.color = COLOR_RAIN_BLUE
                iconStrokePaint.strokeWidth = strokeW * 0.95f
                canvas.drawLine(cx - r * 0.38f, cy + r * 0.34f, cx - r * 0.52f, cy + r * 0.76f, iconStrokePaint)
                canvas.drawLine(cx + r * 0.04f, cy + r * 0.34f, cx - r * 0.10f, cy + r * 0.76f, iconStrokePaint)
                canvas.drawLine(cx + r * 0.46f, cy + r * 0.34f, cx + r * 0.32f, cy + r * 0.76f, iconStrokePaint)
            }
            "SNOW" -> {
                drawCloud(canvas, cx, cy - r * 0.18f, r * 0.74f, cloudLight)
                iconFillPaint.color = snowColor
                val flakeR = (r * 0.11f).coerceAtLeast(1.8f)
                canvas.drawCircle(cx - r * 0.40f, cy + r * 0.46f, flakeR, iconFillPaint)
                canvas.drawCircle(cx, cy + r * 0.68f, flakeR, iconFillPaint)
                canvas.drawCircle(cx + r * 0.42f, cy + r * 0.46f, flakeR, iconFillPaint)
                canvas.drawCircle(cx - r * 0.22f, cy + r * 0.82f, flakeR * 0.8f, iconFillPaint)
                canvas.drawCircle(cx + r * 0.28f, cy + r * 0.82f, flakeR * 0.8f, iconFillPaint)
            }
            "STORM" -> {
                drawCloud(canvas, cx, cy - r * 0.22f, r * 0.76f, stormCloud)
                weatherPath.rewind()
                weatherPath.moveTo(cx + r * 0.08f, cy + r * 0.08f)
                weatherPath.lineTo(cx - r * 0.24f, cy + r * 0.48f)
                weatherPath.lineTo(cx + r * 0.02f, cy + r * 0.48f)
                weatherPath.lineTo(cx - r * 0.14f, cy + r * 0.90f)
                weatherPath.lineTo(cx + r * 0.28f, cy + r * 0.38f)
                weatherPath.lineTo(cx + r * 0.02f, cy + r * 0.38f)
                weatherPath.close()
                iconFillPaint.color = COLOR_SUN_GOLD
                canvas.drawPath(weatherPath, iconFillPaint)

                iconStrokePaint.color = COLOR_RAIN_BLUE
                iconStrokePaint.strokeWidth = strokeW * 0.85f
                canvas.drawLine(cx - r * 0.50f, cy + r * 0.34f, cx - r * 0.60f, cy + r * 0.68f, iconStrokePaint)
                canvas.drawLine(cx + r * 0.50f, cy + r * 0.34f, cx + r * 0.40f, cy + r * 0.68f, iconStrokePaint)
            }
            else -> {
                // "PARTLY_CLOUDY" and fallback
                drawSun(canvas, cx + r * 0.24f, cy - r * 0.24f, r * 0.34f, r * 0.60f, strokeW * 0.85f)
                drawCloud(canvas, cx - r * 0.12f, cy + r * 0.14f, r * 0.70f, cloudLight)
            }
        }
    }

    private fun drawSun(canvas: Canvas, cx: Float, cy: Float, coreR: Float, rayOuterR: Float, strokeW: Float) {
        val rayInnerR = coreR * 1.32f
        iconStrokePaint.color = COLOR_SUN_GOLD
        iconStrokePaint.strokeWidth = strokeW
        for (i in 0 until 8) {
            val angle = i * 45.0 * DEG_TO_RAD
            val ca = cos(angle).toFloat()
            val sa = sin(angle).toFloat()
            canvas.drawLine(
                cx + ca * rayInnerR,
                cy + sa * rayInnerR,
                cx + ca * rayOuterR,
                cy + sa * rayOuterR,
                iconStrokePaint,
            )
        }
        iconFillPaint.color = COLOR_SUN_GOLD
        canvas.drawCircle(cx, cy, coreR, iconFillPaint)
    }

    private fun drawCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, color: Int) {
        iconFillPaint.color = color
        tmpRect.set(cx - scale * 0.82f, cy - scale * 0.12f, cx + scale * 0.82f, cy + scale * 0.52f)
        canvas.drawRoundRect(tmpRect, scale * 0.34f, scale * 0.34f, iconFillPaint)
        canvas.drawCircle(cx - scale * 0.26f, cy - scale * 0.08f, scale * 0.38f, iconFillPaint)
        canvas.drawCircle(cx + scale * 0.18f, cy - scale * 0.18f, scale * 0.44f, iconFillPaint)
    }

    private fun drawStatusDot(canvas: Canvas, cx: Float, cy: Float, r: Float, labelColor: Int) {
        if (!data.micMuted && !data.wakeListening && data.connectionText.isEmpty()) return
        dotPaint.color = when {
            data.micMuted -> COLOR_MIC_MUTED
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

    private companion object {
        const val MAX_FORECAST_DAYS = 7
        const val DEG_TO_RAD = Math.PI / 180.0
        const val FLIP_ANIM_DURATION_MS = 340L
        const val ANALOG_SWEEP_DELAY_MS = 62L
        const val SPLIT_FLAP_ANIM_DELAY_MS = 33L
        const val VU_ANIM_DELAY_MS = 50L
        const val PIXEL_MATRIX_ANIM_DELAY_MS = 120L
        const val NIGHT_RED_ANIM_DELAY_MS = 1000L

        const val COLOR_MIC_MUTED = 0xFFE5534B.toInt()
        const val COLOR_SUN_GOLD = 0xFFFFC947.toInt()
        const val COLOR_RAIN_BLUE = 0xFF5FB8FF.toInt()
        const val COLOR_TIMER_AMBER_BG = 0xE8F59E0B.toInt()
        const val COLOR_TIMER_AMBER_BORDER = 0xFFFFD56B.toInt()
        const val COLOR_TIMER_AMBER_TEXT = 0xFF1A1003.toInt()
        const val COLOR_TIMER_NIGHT_BG = 0xCC440903.toInt()
        const val COLOR_TIMER_NIGHT_BORDER = 0xFF991A0C.toInt()
        const val COLOR_TIMER_NIGHT_TEXT = 0xFFFF5533.toInt()

        const val MUSE_BRAND_TITLE = "Echo Muse"

        const val LCARS_HEADER_TITLE = "ECHO MUSE"
        const val LCARS_SEG_1 = "04-71"
        const val LCARS_SEG_2 = "WX-09"
        const val LCARS_SEG_3 = "M-01"
        const val LCARS_LBL_STATUS = "MUSE"

        val WAVE_BAR_FACTORS = floatArrayOf(0.24f, 0.46f, 0.72f, 0.96f, 0.68f, 0.42f, 0.22f)
    }
}
