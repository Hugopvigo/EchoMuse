package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.integrations.DailyForecast
import io.echomuse.app.integrations.ForecastSnapshot
import io.echomuse.app.integrations.HourlyForecast
import io.echomuse.app.integrations.WeatherIconKind
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen dimmed backdrop + centered rounded modal card displaying detailed weather:
 * city, current temperature, condition, high/low, a zero-allocation Canvas 12h temperature &
 * precipitation sparkline, and a compact 7-day forecast row. Tuned for Echo Show 5 (960x480).
 */
class WeatherDetailSheetView(context: Context) : FrameLayout(context) {
    var onDismiss: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * density

    private val cardRoot = LinearLayout(context)
    private val cardBackground = GradientDrawable()

    private val cityTitleView = TextView(context)
    private val conditionMetaView = TextView(context)
    private val currentIconView = TextView(context)
    private val currentTempView = TextView(context)
    private val closeBtn = TextView(context)

    private val hourlyLabelView = TextView(context)
    private val sparklineView = HourlySparklineView(context)

    private val dividerView = View(context)
    private val dailyLabelView = TextView(context)
    private val dailyRow = LinearLayout(context)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)

    init {
        visibility = View.GONE
        alpha = 0f
        setBackgroundColor(0xB8000000.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }

        val isEs = Locale.getDefault().language.equals("es", ignoreCase = true)

        cardRoot.apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground
            setPadding(dp(20), dp(14), dp(20), dp(14))
            isClickable = true
            isFocusable = true
        }

        // Header row: city + condition/hi-lo on left, big icon + current temp + close on right
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftMeta = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        cityTitleView.apply {
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        conditionMetaView.apply {
            textSize = 13.5f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        leftMeta.addView(cityTitleView)
        leftMeta.addView(
            conditionMetaView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            },
        )
        headerRow.addView(leftMeta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        currentIconView.apply {
            textSize = 26f
            gravity = Gravity.CENTER
        }
        headerRow.addView(
            currentIconView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            },
        )

        currentTempView.apply {
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            currentTempView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            },
        )

        closeBtn.apply {
            text = "✕"
            contentDescription = context.getString(R.string.cd_close)
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { dismiss() }
        }
        headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(42), dp(42)))

        cardRoot.addView(
            headerRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            },
        )

        // 12-hour sparkline section
        hourlyLabelView.apply {
            text = if (isEs) "Próximas 12 horas  •  Temperatura y lluvia" else "Next 12 hours  •  Temperature & rain"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        cardRoot.addView(
            hourlyLabelView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            },
        )

        cardRoot.addView(
            sparklineView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(142)).apply {
                bottomMargin = dp(10)
            },
        )

        cardRoot.addView(
            dividerView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(8)
            },
        )

        // 7-day compact forecast section
        dailyLabelView.apply {
            text = if (isEs) "Previsión 7 días" else "7-day forecast"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        cardRoot.addView(
            dailyLabelView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        dailyRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cardRoot.addView(
            dailyRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )

        val modalWidth = min(dp(860), (context.resources.displayMetrics.widthPixels * 0.92f).toInt())
        addView(
            cardRoot,
            LayoutParams(modalWidth, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                topMargin = dp(12)
                bottomMargin = dp(12)
            },
        )

        applyPalette(palette)
    }

    fun show(cityName: String, snapshot: ForecastSnapshot, palette: ThemePalette) {
        applyPalette(palette)
        val isEs = Locale.getDefault().language.equals("es", ignoreCase = true)

        cityTitleView.text = cityName.ifBlank { if (isEs) "Tiempo local" else "Local weather" }
        currentIconView.text = iconGlyph(snapshot.currentIcon)
        currentTempView.text = snapshot.currentTemp?.let { "$it°" } ?: "--°"

        val metaParts = ArrayList<String>(3)
        if (snapshot.currentCondition.isNotBlank()) {
            metaParts.add(snapshot.currentCondition)
        }
        if (snapshot.todayMax != null && snapshot.todayMin != null) {
            metaParts.add("↑ ${snapshot.todayMax}°  ↓ ${snapshot.todayMin}°")
        }
        conditionMetaView.text = if (metaParts.isEmpty()) {
            if (isEs) "Sin datos actuales" else "No current data"
        } else {
            metaParts.joinToString("  •  ")
        }

        sparklineView.setForecast(snapshot.hourly, palette)
        renderDailyRow(snapshot.days, palette, isEs)

        animate().cancel()
        if (visibility != View.VISIBLE) {
            visibility = View.VISIBLE
            alpha = 0f
            cardRoot.scaleX = 0.96f
            cardRoot.scaleY = 0.96f
            animate().alpha(1f).setDuration(ANIM_MS).start()
            cardRoot.animate().scaleX(1f).scaleY(1f).setDuration(ANIM_MS).start()
        } else {
            alpha = 1f
            cardRoot.scaleX = 1f
            cardRoot.scaleY = 1f
        }
    }

    fun dismiss() {
        animate().cancel()
        cardRoot.animate().cancel()
        if (visibility == View.VISIBLE) {
            visibility = View.GONE
            alpha = 0f
            onDismiss?.invoke()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            animate().cancel()
            cardRoot.animate().cancel()
        }
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        cardRoot.animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun applyPalette(palette: ThemePalette) {
        this.palette = palette
        cardBackground.apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(20f)
            setColor(ClockThemeEngine.withAlpha(palette.cardBg, 0xF5))
            setStroke(dp(1), palette.divider)
        }
        cityTitleView.setTextColor(palette.primaryText)
        conditionMetaView.setTextColor(palette.secondaryText)
        currentIconView.setTextColor(palette.accent)
        currentTempView.setTextColor(palette.primaryText)
        hourlyLabelView.setTextColor(palette.secondaryText)
        dailyLabelView.setTextColor(palette.secondaryText)
        dividerView.setBackgroundColor(ClockThemeEngine.withAlpha(palette.divider, 0xBB))

        closeBtn.setTextColor(palette.primaryText)
        closeBtn.background = rippleRounded(
            fillColor = ClockThemeEngine.withAlpha(palette.bgBottom, 0xDD),
            strokeColor = palette.divider,
            rippleColor = ClockThemeEngine.withAlpha(palette.accent, 0x44),
        )
    }

    private fun renderDailyRow(days: List<DailyForecast>, palette: ThemePalette, isEs: Boolean) {
        dailyRow.removeAllViews()
        if (days.isEmpty()) {
            val empty = TextView(context).apply {
                text = if (isEs) "Sin previsión diaria disponible" else "No daily forecast available"
                textSize = 13f
                setTextColor(palette.secondaryText)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
            }
            dailyRow.addView(empty, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            return
        }

        val count = min(days.size, 7)
        for (i in 0 until count) {
            val day = days[i]
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(8), dp(6), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpf(12f)
                    setColor(
                        if (i == 0) {
                            ClockThemeEngine.withAlpha(palette.accent, 0x22)
                        } else {
                            ClockThemeEngine.withAlpha(palette.bgBottom, 0xAA)
                        },
                    )
                    setStroke(
                        dp(1),
                        if (i == 0) {
                            ClockThemeEngine.withAlpha(palette.accent, 0x88)
                        } else {
                            ClockThemeEngine.withAlpha(palette.divider, 0x77)
                        },
                    )
                }
            }

            val dayTv = TextView(context).apply {
                text = day.dayLabel
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, if (i == 0) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (i == 0) palette.accent else palette.secondaryText)
                gravity = Gravity.CENTER
                isSingleLine = true
            }
            val iconTv = TextView(context).apply {
                text = iconGlyph(day.icon)
                textSize = 18f
                gravity = Gravity.CENTER
            }
            val tempTv = TextView(context).apply {
                text = "${day.maxTemp}° / ${day.minTemp}°"
                textSize = 12.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(palette.primaryText)
                gravity = Gravity.CENTER
                isSingleLine = true
            }
            val precipTv = TextView(context).apply {
                text = if (day.precipProb > 0) "💧${day.precipProb}%" else "—"
                textSize = 11f
                setTextColor(if (day.precipProb >= 30) palette.accentAlt else ClockThemeEngine.withAlpha(palette.secondaryText, 0x99))
                gravity = Gravity.CENTER
                isSingleLine = true
            }

            col.addView(dayTv)
            col.addView(
                iconTv,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(2)
                },
            )
            col.addView(tempTv)
            col.addView(
                precipTv,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                },
            )

            dailyRow.addView(
                col,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < count - 1) marginEnd = dp(6)
                },
            )
        }
    }

    private fun rippleRounded(fillColor: Int, strokeColor: Int, rippleColor: Int): Drawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(12f)
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
    }

    private fun iconGlyph(kind: WeatherIconKind): String = when (kind) {
        WeatherIconKind.SUN -> "☀"
        WeatherIconKind.PARTLY_CLOUDY -> "⛅"
        WeatherIconKind.CLOUDY -> "☁"
        WeatherIconKind.FOG -> "🌫"
        WeatherIconKind.RAIN -> "🌧"
        WeatherIconKind.SNOW -> "❄"
        WeatherIconKind.STORM -> "⛈"
    }

    /**
     * Zero-allocation Canvas sparkline rendering up to 12 hourly temperature points and
     * precipitation probability bars.
     */
    private class HourlySparklineView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private fun dpf(v: Float): Float = v * density

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val precipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val tempTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val hourTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val precipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }

        private val bgRect = RectF()
        private val barRect = RectF()
        private val linePath = Path()
        private val fillPath = Path()

        private var count = 0
        private val temps = IntArray(MAX_POINTS)
        private val precips = IntArray(MAX_POINTS)
        private val hourLabels = Array(MAX_POINTS) { "" }
        private val tempLabels = Array(MAX_POINTS) { "" }
        private val precipLabels = Array(MAX_POINTS) { "" }
        private val ptX = FloatArray(MAX_POINTS)
        private val ptY = FloatArray(MAX_POINTS)
        private var minTemp = 0
        private var maxTemp = 1

        private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
        private val emptyMessage: String = if (Locale.getDefault().language.equals("es", ignoreCase = true)) {
            "Sin previsión horaria disponible"
        } else {
            "No hourly forecast available"
        }

        init {
            borderPaint.strokeWidth = dpf(1f)
            gridPaint.strokeWidth = dpf(1f)
            linePaint.strokeWidth = dpf(2.5f)
            tempTextPaint.textSize = dpf(11.5f)
            hourTextPaint.textSize = dpf(10.5f)
            precipTextPaint.textSize = dpf(9.5f)
            emptyTextPaint.textSize = dpf(13f)
        }

        fun setForecast(items: List<HourlyForecast>, palette: ThemePalette) {
            this.palette = palette
            count = min(items.size, MAX_POINTS)
            if (count > 0) {
                var lo = Int.MAX_VALUE
                var hi = Int.MIN_VALUE
                for (i in 0 until count) {
                    val item = items[i]
                    temps[i] = item.temp
                    precips[i] = item.precipProb.coerceIn(0, 100)
                    hourLabels[i] = item.hourLabel.take(5)
                    tempLabels[i] = "${item.temp}°"
                    precipLabels[i] = "${precips[i]}%"
                    if (item.temp < lo) lo = item.temp
                    if (item.temp > hi) hi = item.temp
                }
                minTemp = lo
                maxTemp = if (hi == lo) lo + 1 else hi
            }
            applyColors()
            rebuildGeometry(width, height)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            applyColors()
            rebuildGeometry(w, h)
        }

        private fun applyColors() {
            bgPaint.color = ClockThemeEngine.withAlpha(palette.bgBottom, 0xB8)
            borderPaint.color = ClockThemeEngine.withAlpha(palette.divider, 0x88)
            gridPaint.color = ClockThemeEngine.withAlpha(palette.divider, 0x55)
            precipPaint.color = ClockThemeEngine.withAlpha(palette.accentAlt, 0x55)
            linePaint.color = palette.accent
            dotPaint.color = palette.accent
            tempTextPaint.color = palette.primaryText
            hourTextPaint.color = palette.secondaryText
            precipTextPaint.color = palette.accentAlt
            emptyTextPaint.color = palette.secondaryText

            if (height > 0) {
                fillPaint.shader = LinearGradient(
                    0f,
                    dpf(18f),
                    0f,
                    height - dpf(24f),
                    ClockThemeEngine.withAlpha(palette.accent, 0x48),
                    ClockThemeEngine.withAlpha(palette.accent, 0x05),
                    Shader.TileMode.CLAMP,
                )
            }
        }

        private fun rebuildGeometry(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            bgRect.set(dpf(0.5f), dpf(0.5f), w - dpf(0.5f), h - dpf(0.5f))
            linePath.reset()
            fillPath.reset()
            if (count <= 0) return

            val padLeft = dpf(24f)
            val padRight = dpf(24f)
            val plotTop = dpf(26f)
            val plotBottom = h - dpf(26f)
            val plotW = max(1f, w - padLeft - padRight)
            val plotH = max(1f, plotBottom - plotTop)
            val tempSpan = max(1, maxTemp - minTemp).toFloat()

            for (i in 0 until count) {
                val fracX = if (count == 1) 0.5f else i.toFloat() / (count - 1).toFloat()
                val fracY = (temps[i] - minTemp).toFloat() / tempSpan
                ptX[i] = padLeft + fracX * plotW
                ptY[i] = plotBottom - fracY * (plotH * 0.78f) - plotH * 0.12f
            }

            linePath.moveTo(ptX[0], ptY[0])
            fillPath.moveTo(ptX[0], plotBottom)
            fillPath.lineTo(ptX[0], ptY[0])
            for (i in 1 until count) {
                val midX = (ptX[i - 1] + ptX[i]) * 0.5f
                linePath.quadTo(ptX[i - 1], ptY[i - 1], midX, (ptY[i - 1] + ptY[i]) * 0.5f)
                fillPath.quadTo(ptX[i - 1], ptY[i - 1], midX, (ptY[i - 1] + ptY[i]) * 0.5f)
            }
            if (count > 1) {
                val last = count - 1
                linePath.lineTo(ptX[last], ptY[last])
                fillPath.lineTo(ptX[last], ptY[last])
            }
            fillPath.lineTo(ptX[count - 1], plotBottom)
            fillPath.close()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val radius = dpf(14f)
            canvas.drawRoundRect(bgRect, radius, radius, bgPaint)
            canvas.drawRoundRect(bgRect, radius, radius, borderPaint)

            if (count <= 0) {
                canvas.drawText(emptyMessage, w * 0.5f, h * 0.5f + dpf(5f), emptyTextPaint)
                return
            }

            val plotTop = dpf(26f)
            val plotBottom = h - dpf(26f)
            val plotH = max(1f, plotBottom - plotTop)
            val midY = plotTop + plotH * 0.5f
            canvas.drawLine(dpf(14f), midY, w - dpf(14f), midY, gridPaint)
            canvas.drawLine(dpf(14f), plotBottom, w - dpf(14f), plotBottom, gridPaint)

            // Precipitation bars
            val barHalfW = dpf(8f)
            val maxBarH = plotH * 0.42f
            for (i in 0 until count) {
                val p = precips[i]
                if (p > 0) {
                    val barH = max(dpf(3f), (p / 100f) * maxBarH)
                    barRect.set(ptX[i] - barHalfW, plotBottom - barH, ptX[i] + barHalfW, plotBottom)
                    canvas.drawRoundRect(barRect, dpf(3f), dpf(3f), precipPaint)
                    if (p >= 20 && (count <= 8 || i % 2 == 0)) {
                        canvas.drawText(precipLabels[i], ptX[i], plotBottom - barH - dpf(3f), precipTextPaint)
                    }
                }
            }

            // Sparkline fill & stroke
            if (count > 1) {
                canvas.drawPath(fillPath, fillPaint)
                canvas.drawPath(linePath, linePaint)
            }

            // Data points + temp + hour labels
            val dotR = dpf(3.2f)
            val hourY = h - dpf(9f)
            for (i in 0 until count) {
                canvas.drawCircle(ptX[i], ptY[i], dotR, dotPaint)
                if (count <= 8 || i % 2 == 0 || i == count - 1) {
                    canvas.drawText(tempLabels[i], ptX[i], ptY[i] - dpf(7f), tempTextPaint)
                    canvas.drawText(hourLabels[i], ptX[i], hourY, hourTextPaint)
                }
            }
        }

        companion object {
            private const val MAX_POINTS = 12
        }
    }

    companion object {
        private const val ANIM_MS = 160L
    }
}
