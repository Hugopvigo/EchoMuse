package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.audio.RadioBrowserClient
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class QuickHaEntity(
    val entityId: String,
    val label: String,
    val state: String,
    val isOn: Boolean,
    val brightness: Int? = null,
    val colorTempKelvin: Int? = null,
    val supportsBrightness: Boolean = false,
    val supportsColorTemp: Boolean = false,
    val currentTemperature: Double? = null,
    val targetTemperature: Double? = null,
    val coverPosition: Int? = null,
    val unitOfMeasurement: String = "",
)

data class QuickRadioStation(
    val name: String,
    val url: String,
)

data class QuickAlarmItem(
    val id: String,
    val timeText: String,
    val label: String,
    val enabled: Boolean = true,
    val isTimer: Boolean = false,
)

enum class QuickDrawerTab {
    HOME,
    MEDIA,
    ALARMS,
}

/**
 * Right-edge TECHO5-style quick slide-in drawer with Casa (HA), Música / Radio, and Alarmas tabs.
 */
class QuickDrawerView(context: Context) : FrameLayout(context) {
    var onToggleHaEntity: ((String) -> Unit)? = null
    var onSetLightBrightness: ((entityId: String, pct: Int) -> Unit)? = null
    var onSetLightColorTemp: ((entityId: String, kelvin: Int) -> Unit)? = null
    var onSetClimateTemperature: ((entityId: String, temp: Double) -> Unit)? = null
    var onControlCover: ((entityId: String, action: String) -> Unit)? = null

    var onPlayRadio: ((name: String, url: String) -> Unit)? = null
    var onStopRadio: (() -> Unit)? = null
    var onSearchRadio: ((query: String) -> Unit)? = null
    var onSaveRadioStation: ((RadioBrowserClient.RadioStation) -> Unit)? = null
    var onRemoveRadioStation: ((url: String) -> Unit)? = null

    var onDeleteAlarm: ((String) -> Unit)? = null
    var onAddAlarmClick: (() -> Unit)? = null
    var onToggleAlarmEnabled: ((id: String, enabled: Boolean) -> Unit)? = null
    var onQuickTimerClick: ((minutes: Int) -> Unit)? = null

    var onOpenHaSettings: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val drawerPanel = LinearLayout(context)
    private val headerTitle = TextView(context)
    private val closeBtn = TextView(context)
    private val contentContainer = LinearLayout(context)
    private val tabHome = TextView(context)
    private val tabMedia = TextView(context)
    private val tabAlarms = TextView(context)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var activeTab: QuickDrawerTab = QuickDrawerTab.HOME
    private var haEntities: List<QuickHaEntity> = emptyList()
    private var radioStations: List<QuickRadioStation> = emptyList()
    private var radioSearchResults: List<RadioBrowserClient.RadioStation> = emptyList()
    private var radioSearchQuery: String = ""
    private var alarms: List<QuickAlarmItem> = emptyList()

    private val pendingBrightnessRunnables = HashMap<String, Runnable>()

    init {
        setBackgroundColor(0x88000000.toInt())
        setOnClickListener { onClose?.invoke() }

        drawerPanel.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
            isFocusable = true
        }

        // Top header with close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle.apply {
            text = context.getString(R.string.drawer_title)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        header.addView(headerTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        closeBtn.apply {
            text = "✕"
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onClose?.invoke() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        drawerPanel.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Tab pills row
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        setupTab(tabHome, context.getString(R.string.drawer_tab_home)) { selectTab(QuickDrawerTab.HOME) }
        setupTab(tabMedia, context.getString(R.string.drawer_tab_media)) { selectTab(QuickDrawerTab.MEDIA) }
        setupTab(tabAlarms, context.getString(R.string.drawer_tab_alarms)) { selectTab(QuickDrawerTab.ALARMS) }

        tabsRow.addView(tabHome, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        tabsRow.addView(tabMedia, LinearLayout.LayoutParams(0, dp(48), 1.2f).apply { marginEnd = dp(8) })
        tabsRow.addView(tabAlarms, LinearLayout.LayoutParams(0, dp(48), 0.9f))
        drawerPanel.addView(tabsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })

        // Scrollable tab content
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        contentContainer.orientation = LinearLayout.VERTICAL
        scroll.addView(contentContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        drawerPanel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Right-edge width ~440dp fits cleanly over 960x480 landscape
        addView(drawerPanel, LayoutParams(dp(440), LayoutParams.MATCH_PARENT, Gravity.END))
        applyChromePalette()
        updateTabStyles()
        renderContent()
    }

    fun applyPalette(palette: ThemePalette) {
        if (this.palette == palette) return
        this.palette = palette
        applyChromePalette()
        updateTabStyles()
        renderContent()
    }

    fun setHaEntities(items: List<QuickHaEntity>) {
        haEntities = items
        if (activeTab == QuickDrawerTab.HOME) renderContent()
    }

    fun setRadioStations(items: List<QuickRadioStation>) {
        radioStations = items
        if (activeTab == QuickDrawerTab.MEDIA) renderContent()
    }

    fun setRadioSearchResults(results: List<RadioBrowserClient.RadioStation>) {
        radioSearchResults = results
        if (activeTab == QuickDrawerTab.MEDIA) renderContent()
    }

    fun setAlarms(items: List<QuickAlarmItem>) {
        alarms = items
        if (activeTab == QuickDrawerTab.ALARMS) renderContent()
    }

    fun selectTab(tab: QuickDrawerTab) {
        if (activeTab == tab) return
        activeTab = tab
        updateTabStyles()
        renderContent()
    }

    fun open() {
        visibility = View.VISIBLE
        drawerPanel.animate().cancel()
        drawerPanel.translationX = dp(460).toFloat()
        drawerPanel.animate()
            .translationX(0f)
            .setDuration(220L)
            .start()
    }

    fun close() {
        drawerPanel.animate().cancel()
        drawerPanel.animate()
            .translationX(dp(460).toFloat())
            .setDuration(180L)
            .withEndAction { visibility = View.GONE }
            .start()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            drawerPanel.animate().cancel()
            clearPendingBrightnessCallbacks()
        }
    }

    override fun onDetachedFromWindow() {
        drawerPanel.animate().cancel()
        clearPendingBrightnessCallbacks()
        super.onDetachedFromWindow()
    }

    private fun applyChromePalette() {
        val p = palette
        drawerPanel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ClockThemeEngine.withAlpha(p.bgTop, 246))
            setStroke(dp(1), p.divider)
        }
        headerTitle.setTextColor(p.primaryText)
        closeBtn.setTextColor(p.primaryText)
        closeBtn.background = rippleRounded(p.cardBg, 12f, p.divider)
    }

    private fun setupTab(view: TextView, label: String, onClick: () -> Unit) {
        view.text = label
        view.textSize = 13f
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        view.gravity = Gravity.CENTER
        view.maxLines = 1
        view.ellipsize = TextUtils.TruncateAt.END
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener { onClick() }
    }

    private fun updateTabStyles() {
        styleTab(tabHome, activeTab == QuickDrawerTab.HOME)
        styleTab(tabMedia, activeTab == QuickDrawerTab.MEDIA)
        styleTab(tabAlarms, activeTab == QuickDrawerTab.ALARMS)
    }

    private fun styleTab(view: TextView, selected: Boolean) {
        val p = palette
        if (selected) {
            view.background = rounded(p.accent, 20f, p.accent)
            view.setTextColor(contrastingText(p.accent))
        } else {
            view.background = rounded(p.cardBg, 20f, p.divider)
            view.setTextColor(p.secondaryText)
        }
    }

    private fun renderContent() {
        clearPendingBrightnessCallbacks()
        contentContainer.removeAllViews()
        when (activeTab) {
            QuickDrawerTab.HOME -> renderHomeTab()
            QuickDrawerTab.MEDIA -> renderMediaTab()
            QuickDrawerTab.ALARMS -> renderAlarmsTab()
        }
    }

    private fun renderHomeTab() {
        val p = palette
        if (haEntities.isEmpty()) {
            addEmptyMessage(context.getString(R.string.drawer_ha_empty))
            val cfgBtn = TextView(context).apply {
                text = context.getString(R.string.drawer_ha_configure)
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(contrastingText(p.accent))
                gravity = Gravity.CENTER
                background = rippleRounded(p.accent, 14f, p.accent)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener { onOpenHaSettings?.invoke() }
            }
            contentContainer.addView(cfgBtn, rowParams())
            return
        }

        val (sensors, controls) = haEntities.partition { isSensorDomain(it.entityId) }

        if (sensors.isNotEmpty()) {
            sensors.chunked(2).forEach { pair ->
                val sensorRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                pair.forEachIndexed { index, sensor ->
                    val chip = buildSensorChip(sensor)
                    val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index == 0) marginEnd = dp(8)
                    }
                    sensorRow.addView(chip, lp)
                }
                if (pair.size == 1) {
                    sensorRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                }
                contentContainer.addView(sensorRow, rowParams())
            }
        }

        controls.forEach { entity ->
            val card = when (domainOf(entity.entityId)) {
                "light" -> buildLightCard(entity)
                "climate" -> buildClimateCard(entity)
                "cover" -> buildCoverCard(entity)
                else -> buildGenericToggleCard(entity)
            }
            contentContainer.addView(card, rowParams())
        }
    }

    private fun buildSensorChip(entity: QuickHaEntity): View {
        val p = palette
        val activeFill = ClockThemeEngine.lerpColor(p.cardBg, p.accent, 0.14f)
        val isBinary = domainOf(entity.entityId) == "binary_sensor"
        val valueText = if (isBinary) {
            localizedHaState(entity.state)
        } else {
            val unit = entity.unitOfMeasurement.trim()
            if (unit.isNotEmpty()) "${entity.state} $unit" else entity.state
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                if (isBinary && entity.isOn) activeFill else p.cardBg,
                12f,
                if (isBinary && entity.isOn) p.accent else p.divider,
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))

            addView(TextView(context).apply {
                text = entity.label
                textSize = 12f
                setTextColor(p.secondaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(context).apply {
                text = valueText
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (isBinary && entity.isOn) p.accent else p.primaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }
    }

    private fun buildLightCard(entity: QuickHaEntity): View {
        val p = palette
        val activeFill = ClockThemeEngine.lerpColor(p.cardBg, p.accent, 0.16f)
        val fill = if (entity.isOn) activeFill else p.cardBg
        val stroke = if (entity.isOn) p.accent else p.divider

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, 14f, stroke)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { onToggleHaEntity?.invoke(entity.entityId) }
        }
        header.addView(buildEntityLabelColumn(entity), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(12)
        })
        val statusLabel = TextView(context).apply {
            text = if (entity.isOn && entity.brightness != null) {
                "${localizedHaState(entity.state)} · ${entity.brightness.coerceIn(0, 100)}%"
            } else {
                localizedHaState(entity.state)
            }
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (entity.isOn) p.accent else p.secondaryText)
        }
        header.addView(statusLabel)
        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (entity.isOn && entity.supportsBrightness) {
            val initialPct = (entity.brightness ?: 100).coerceIn(0, 100)
            val pctReadout = TextView(context).apply {
                text = "☀ $initialPct%"
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.secondaryText)
                minWidth = dp(52)
            }
            val slider = SeekBar(context).apply {
                max = 100
                progress = initialPct
                thumbTintList = ColorStateList.valueOf(p.accent)
                progressTintList = ColorStateList.valueOf(p.accent)
                progressBackgroundTintList = ColorStateList.valueOf(p.divider)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        pctReadout.text = "☀ $progress%"
                        statusLabel.text = "${localizedHaState(entity.state)} · $progress%"
                        if (fromUser) {
                            scheduleBrightnessDispatch(entity.entityId, progress)
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        val value = seekBar?.progress ?: return
                        cancelBrightnessDispatch(entity.entityId)
                        onSetLightBrightness?.invoke(entity.entityId, value)
                    }
                })
            }
            val sliderRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            sliderRow.addView(pctReadout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            })
            sliderRow.addView(slider, LinearLayout.LayoutParams(0, dp(44), 1f))
            card.addView(sliderRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }

        if (entity.isOn && entity.supportsColorTemp) {
            val kelvinRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val currentK = entity.colorTempKelvin
            val nearestK = currentK?.let { k -> KELVIN_PRESETS.minByOrNull { abs(it - k) } }
            KELVIN_PRESETS.forEachIndexed { idx, kelvin ->
                val selected = nearestK == kelvin
                val chip = TextView(context).apply {
                    text = "${kelvin}K"
                    textSize = 12f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = rippleRounded(
                        if (selected) p.accent else p.cardBg,
                        10f,
                        if (selected) p.accent else p.divider,
                    )
                    setTextColor(if (selected) contrastingText(p.accent) else p.primaryText)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onSetLightColorTemp?.invoke(entity.entityId, kelvin) }
                }
                kelvinRow.addView(chip, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (idx < KELVIN_PRESETS.lastIndex) marginEnd = dp(8)
                })
            }
            card.addView(kelvinRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }

        return card
    }

    private fun buildClimateCard(entity: QuickHaEntity): View {
        val p = palette
        val activeFill = ClockThemeEngine.lerpColor(p.cardBg, p.accent, 0.14f)
        val unit = entity.unitOfMeasurement.trim().ifEmpty { "°C" }
        var targetTemp = entity.targetTemperature ?: entity.currentTemperature ?: 21.0

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(if (entity.isOn) activeFill else p.cardBg, 14f, if (entity.isOn) p.accent else p.divider)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(buildEntityLabelColumn(entity), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(12)
        })
        header.addView(TextView(context).apply {
            text = localizedHaState(entity.state)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (entity.isOn) p.accent else p.secondaryText)
        })
        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val controlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tempsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val targetView = TextView(context).apply {
            text = formatTemp(targetTemp, unit)
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(p.primaryText)
        }
        tempsCol.addView(targetView)
        if (entity.currentTemperature != null) {
            tempsCol.addView(TextView(context).apply {
                text = "Current: ${formatTemp(entity.currentTemperature, unit)}"
                textSize = 12f
                setTextColor(p.secondaryText)
            })
        }
        controlRow.addView(tempsCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })

        fun stepTemp(delta: Double) {
            val next = (((targetTemp + delta) * 2.0).roundToInt() / 2.0).coerceIn(5.0, 35.0)
            targetTemp = next
            targetView.text = formatTemp(next, unit)
            onSetClimateTemperature?.invoke(entity.entityId, next)
        }

        val minusBtn = buildActionButton("−", p.cardBg, p.divider, p.primaryText) { stepTemp(-0.5) }
        val plusBtn = buildActionButton("+", p.accent, p.accent, contrastingText(p.accent)) { stepTemp(0.5) }

        controlRow.addView(minusBtn, LinearLayout.LayoutParams(dp(56), dp(48)).apply { marginEnd = dp(8) })
        controlRow.addView(plusBtn, LinearLayout.LayoutParams(dp(56), dp(48)))

        card.addView(controlRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        return card
    }

    private fun buildCoverCard(entity: QuickHaEntity): View {
        val p = palette
        val activeFill = ClockThemeEngine.lerpColor(p.cardBg, p.accent, 0.14f)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(if (entity.isOn) activeFill else p.cardBg, 14f, if (entity.isOn) p.accent else p.divider)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(buildEntityLabelColumn(entity), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(12)
        })
        val posLabel = entity.coverPosition?.let { "${it.coerceIn(0, 100)}%" } ?: localizedHaState(entity.state)
        header.addView(TextView(context).apply {
            text = posLabel
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (entity.isOn) p.accent else p.secondaryText)
        })
        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val openBtn = buildActionButton("▲", p.cardBg, p.divider, p.primaryText) {
            onControlCover?.invoke(entity.entityId, "open")
        }
        val stopBtn = buildActionButton("■", p.cardBg, p.divider, p.accent) {
            onControlCover?.invoke(entity.entityId, "stop")
        }
        val closeBtn = buildActionButton("▼", p.cardBg, p.divider, p.primaryText) {
            onControlCover?.invoke(entity.entityId, "close")
        }
        btnRow.addView(openBtn, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(stopBtn, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(closeBtn, LinearLayout.LayoutParams(0, dp(46), 1f))

        card.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        return card
    }

    private fun buildGenericToggleCard(entity: QuickHaEntity): View {
        val p = palette
        val activeFill = ClockThemeEngine.lerpColor(p.cardBg, p.accent, 0.18f)
        val fill = if (entity.isOn) activeFill else p.cardBg
        val stroke = if (entity.isOn) p.accent else p.divider

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleRounded(fill, 14f, stroke)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onToggleHaEntity?.invoke(entity.entityId) }

            addView(buildEntityLabelColumn(entity), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            })
            addView(TextView(context).apply {
                text = localizedHaState(entity.state)
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (entity.isOn) p.accent else p.secondaryText)
            })
        }
    }

    private fun buildEntityLabelColumn(entity: QuickHaEntity): LinearLayout {
        val p = palette
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = entity.label
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.primaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(context).apply {
                text = entity.entityId
                textSize = 12f
                setTextColor(p.secondaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    private fun renderMediaTab() {
        val p = palette
        val stopBtn = TextView(context).apply {
            text = context.getString(R.string.drawer_media_stop)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFB4AB.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFF331819.toInt(), 14f, 0xFF7D2E2A.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onStopRadio?.invoke() }
        }
        contentContainer.addView(stopBtn, rowParams())

        // Compact Radio Browser search bar
        val searchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val searchInput = EditText(context).apply {
            setText(radioSearchQuery)
            setSelection(radioSearchQuery.length)
            hint = "Radio Browser…"
            setHintTextColor(ClockThemeEngine.withAlpha(p.secondaryText, 160))
            setTextColor(p.primaryText)
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = rounded(p.cardBg, 12f, p.divider)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    radioSearchQuery = s?.toString().orEmpty()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    val q = radioSearchQuery.trim()
                    if (q.isNotEmpty()) onSearchRadio?.invoke(q)
                    true
                } else {
                    false
                }
            }
        }
        val searchBtn = TextView(context).apply {
            text = "🔍"
            textSize = 17f
            gravity = Gravity.CENTER
            background = rippleRounded(p.accent, 12f, p.accent)
            setTextColor(contrastingText(p.accent))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val q = radioSearchQuery.trim()
                if (q.isNotEmpty()) onSearchRadio?.invoke(q)
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        searchRow.addView(searchBtn, LinearLayout.LayoutParams(dp(48), dp(46)))
        contentContainer.addView(searchRow, rowParams())

        // Radio Browser search results
        if (radioSearchResults.isNotEmpty()) {
            val savedUrls = radioStations.map { it.url }.toHashSet()
            val resultsHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            resultsHeader.addView(TextView(context).apply {
                text = "Radio Browser (${radioSearchResults.size})"
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.accent)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            resultsHeader.addView(TextView(context).apply {
                text = "✕"
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.secondaryText)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    radioSearchResults = emptyList()
                    renderContent()
                }
            })
            contentContainer.addView(resultsHeader, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })

            radioSearchResults.forEach { station ->
                val isSaved = savedUrls.contains(station.url)
                val meta = buildString {
                    if (station.country.isNotBlank()) append(station.country)
                    if (station.bitrate > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${station.bitrate} kbps")
                    }
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(p.cardBg, 14f, p.divider)
                    setPadding(dp(14), dp(10), dp(10), dp(10))
                }
                val infoCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                infoCol.addView(TextView(context).apply {
                    text = station.name
                    textSize = 15f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(p.primaryText)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (meta.isNotEmpty()) {
                    infoCol.addView(TextView(context).apply {
                        text = meta
                        textSize = 11f
                        setTextColor(p.secondaryText)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                })

                val playBtn = buildActionButton("▶", p.accent, p.accent, contrastingText(p.accent)) {
                    onPlayRadio?.invoke(station.name, station.url)
                }
                val saveBtn = buildActionButton(
                    "★",
                    if (isSaved) ClockThemeEngine.withAlpha(p.accent, 64) else p.cardBg,
                    if (isSaved) p.accent else p.divider,
                    if (isSaved) p.accent else p.primaryText,
                ) {
                    onSaveRadioStation?.invoke(station)
                }
                row.addView(playBtn, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) })
                row.addView(saveBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
                contentContainer.addView(row, rowParams())
            }
        }

        if (radioStations.isEmpty()) {
            addEmptyMessage(context.getString(R.string.drawer_media_empty))
            return
        }

        radioStations.forEach { station ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(p.cardBg, 14f, p.divider)
                setPadding(dp(14), dp(8), dp(8), dp(8))
            }
            val playArea = TextView(context).apply {
                text = "▶  ${station.name}"
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.primaryText)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(2), dp(8), dp(8), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { onPlayRadio?.invoke(station.name, station.url) }
            }
            row.addView(playArea, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })

            val removeBtn = TextView(context).apply {
                text = "✕"
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFB4AB.toInt())
                gravity = Gravity.CENTER
                background = rippleRounded(0xFF3A1A1A.toInt(), 10f, 0xFF7D2E2A.toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener { onRemoveRadioStation?.invoke(station.url) }
            }
            row.addView(removeBtn, LinearLayout.LayoutParams(dp(42), dp(42)))

            contentContainer.addView(row, rowParams())
        }
    }

    private fun renderAlarmsTab() {
        val p = palette
        val addBtn = TextView(context).apply {
            text = context.getString(R.string.drawer_alarms_add)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(contrastingText(p.accent))
            gravity = Gravity.CENTER
            background = rippleRounded(p.accent, 14f, p.accent)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onAddAlarmClick?.invoke() }
        }
        contentContainer.addView(addBtn, rowParams())

        // Quick Timers pill row (+1m, +3m, +5m, +10m, +15m, +30m)
        val timersRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        QUICK_TIMER_MINUTES.forEachIndexed { idx, minutes ->
            val pill = TextView(context).apply {
                text = "+${minutes}m"
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.primaryText)
                gravity = Gravity.CENTER
                background = rippleRounded(p.cardBg, 18f, p.divider)
                isClickable = true
                isFocusable = true
                setOnClickListener { onQuickTimerClick?.invoke(minutes) }
            }
            timersRow.addView(pill, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                if (idx < QUICK_TIMER_MINUTES.lastIndex) marginEnd = dp(6)
            })
        }
        contentContainer.addView(timersRow, rowParams())

        if (alarms.isEmpty()) {
            addEmptyMessage(context.getString(R.string.drawer_alarms_empty))
            return
        }
        alarms.forEach { alarm ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(p.cardBg, 14f, p.divider)
                setPadding(dp(14), dp(12), dp(10), dp(12))
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                alpha = if (alarm.enabled || alarm.isTimer) 1f else 0.5f
            }
            textCol.addView(TextView(context).apply {
                text = alarm.timeText
                textSize = 21f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(p.primaryText)
            })
            if (alarm.label.isNotBlank()) {
                textCol.addView(TextView(context).apply {
                    text = alarm.label
                    textSize = 13f
                    setTextColor(p.secondaryText)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })

            if (!alarm.isTimer) {
                val toggle = Switch(context).apply {
                    isChecked = alarm.enabled
                    thumbTintList = ColorStateList.valueOf(if (alarm.enabled) p.accent else p.secondaryText)
                    trackTintList = ColorStateList.valueOf(
                        if (alarm.enabled) ClockThemeEngine.withAlpha(p.accent, 110) else p.divider,
                    )
                    setOnCheckedChangeListener { _, isChecked ->
                        textCol.alpha = if (isChecked) 1f else 0.5f
                        thumbTintList = ColorStateList.valueOf(if (isChecked) p.accent else p.secondaryText)
                        trackTintList = ColorStateList.valueOf(
                            if (isChecked) ClockThemeEngine.withAlpha(p.accent, 110) else p.divider,
                        )
                        onToggleAlarmEnabled?.invoke(alarm.id, isChecked)
                    }
                }
                row.addView(toggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                    marginEnd = dp(8)
                })
            }

            val deleteBtn = TextView(context).apply {
                text = context.getString(R.string.drawer_alarms_delete)
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFB4AB.toInt())
                gravity = Gravity.CENTER
                background = rippleRounded(0xFF3A1A1A.toInt(), 12f, 0xFF7D2E2A.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { onDeleteAlarm?.invoke(alarm.id) }
            }
            row.addView(deleteBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))

            contentContainer.addView(row, rowParams())
        }
    }

    private fun scheduleBrightnessDispatch(entityId: String, pct: Int) {
        cancelBrightnessDispatch(entityId)
        val r = Runnable {
            pendingBrightnessRunnables.remove(entityId)
            onSetLightBrightness?.invoke(entityId, pct)
        }
        pendingBrightnessRunnables[entityId] = r
        postDelayed(r, BRIGHTNESS_DEBOUNCE_MS)
    }

    private fun cancelBrightnessDispatch(entityId: String) {
        pendingBrightnessRunnables.remove(entityId)?.let { removeCallbacks(it) }
    }

    private fun clearPendingBrightnessCallbacks() {
        if (pendingBrightnessRunnables.isEmpty()) return
        pendingBrightnessRunnables.values.forEach { removeCallbacks(it) }
        pendingBrightnessRunnables.clear()
    }

    private fun buildActionButton(
        label: String,
        fill: Int,
        stroke: Int,
        textColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        textSize = 17f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        background = rippleRounded(fill, 12f, stroke)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun addEmptyMessage(text: String) {
        contentContainer.addView(TextView(context).apply {
            this.text = text
            textSize = 15f
            setTextColor(palette.secondaryText)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(28), dp(12), dp(28))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun rowParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun domainOf(entityId: String): String =
        entityId.substringBefore('.', "").trim().lowercase(Locale.ROOT)

    private fun isSensorDomain(entityId: String): Boolean {
        val domain = domainOf(entityId)
        return domain == "sensor" || domain == "binary_sensor"
    }

    private fun formatTemp(temp: Double, unit: String): String =
        String.format(Locale.US, "%.1f%s", temp, unit)

    private fun contrastingText(bg: Int): Int {
        val r = (bg ushr 16) and 0xFF
        val g = (bg ushr 8) and 0xFF
        val b = bg and 0xFF
        val luminance = r * 0.299 + g * 0.587 + b * 0.114
        return if (luminance > 150) 0xFF101318.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun localizedHaState(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "on" -> context.getString(R.string.ha_state_on)
        "off" -> context.getString(R.string.ha_state_off)
        "playing" -> context.getString(R.string.ha_state_playing)
        "paused" -> context.getString(R.string.ha_state_paused)
        "idle" -> context.getString(R.string.ha_state_idle)
        "unavailable", "unknown" -> context.getString(R.string.ha_state_unavailable)
        else -> raw.uppercase(Locale.ROOT)
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private companion object {
        const val BRIGHTNESS_DEBOUNCE_MS = 180L
        val KELVIN_PRESETS = intArrayOf(2700, 4000, 6000)
        val QUICK_TIMER_MINUTES = intArrayOf(1, 3, 5, 10, 15, 30)
    }
}
