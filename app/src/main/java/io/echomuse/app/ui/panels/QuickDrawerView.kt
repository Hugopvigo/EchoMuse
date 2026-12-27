package io.echomuse.app.ui.panels

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

data class QuickHaEntity(
    val entityId: String,
    val label: String,
    val state: String,
    val isOn: Boolean,
)

data class QuickRadioStation(
    val name: String,
    val url: String,
)

data class QuickAlarmItem(
    val id: String,
    val timeText: String,
    val label: String,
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
    var onPlayRadio: ((name: String, url: String) -> Unit)? = null
    var onStopRadio: (() -> Unit)? = null
    var onDeleteAlarm: ((String) -> Unit)? = null
    var onAddAlarmClick: (() -> Unit)? = null
    var onOpenHaSettings: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val drawerPanel = LinearLayout(context)
    private val contentContainer = LinearLayout(context)
    private val tabHome = TextView(context)
    private val tabMedia = TextView(context)
    private val tabAlarms = TextView(context)

    private var activeTab: QuickDrawerTab = QuickDrawerTab.HOME
    private var haEntities: List<QuickHaEntity> = emptyList()
    private var radioStations: List<QuickRadioStation> = emptyList()
    private var alarms: List<QuickAlarmItem> = emptyList()

    init {
        setBackgroundColor(0x88000000.toInt())
        setOnClickListener { onClose?.invoke() }

        drawerPanel.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xF5111722.toInt())
                setStroke(dp(1), 0xFF2B3648.toInt())
            }
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
            isFocusable = true
        }

        // Top header with close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "Panel rápido"
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF3F6FA.toInt())
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = TextView(context).apply {
            text = "✕"
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
            background = rounded(0xFF202A3B.toInt(), 12f, 0xFF36455E.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onClose?.invoke() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        drawerPanel.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Tab pills row
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        setupTab(tabHome, "Casa (HA)") { selectTab(QuickDrawerTab.HOME) }
        setupTab(tabMedia, "Música / Radio") { selectTab(QuickDrawerTab.MEDIA) }
        setupTab(tabAlarms, "Alarmas") { selectTab(QuickDrawerTab.ALARMS) }

        tabsRow.addView(tabHome, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        tabsRow.addView(tabMedia, LinearLayout.LayoutParams(0, dp(42), 1.2f).apply { marginEnd = dp(8) })
        tabsRow.addView(tabAlarms, LinearLayout.LayoutParams(0, dp(42), 0.9f))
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
        }
    }

    override fun onDetachedFromWindow() {
        drawerPanel.animate().cancel()
        super.onDetachedFromWindow()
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
        if (selected) {
            view.background = rounded(0xFF58E4D3.toInt(), 20f, 0xFF58E4D3.toInt())
            view.setTextColor(0xFF0C1418.toInt())
        } else {
            view.background = rounded(0xFF1D2636.toInt(), 20f, 0xFF324056.toInt())
            view.setTextColor(0xFFCBD5E1.toInt())
        }
    }

    private fun renderContent() {
        contentContainer.removeAllViews()
        when (activeTab) {
            QuickDrawerTab.HOME -> renderHomeTab()
            QuickDrawerTab.MEDIA -> renderMediaTab()
            QuickDrawerTab.ALARMS -> renderAlarmsTab()
        }
    }

    private fun renderHomeTab() {
        if (haEntities.isEmpty()) {
            addEmptyMessage("Vincula Home Assistant y añade entidades rápidas (ej. light.salon) para ver aquí tus botones de control.")
            val cfgBtn = TextView(context).apply {
                text = "⚙ Configurar Home Assistant"
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFF081217.toInt())
                gravity = Gravity.CENTER
                background = rounded(0xFF58E4D3.toInt(), 14f, 0xFF58E4D3.toInt())
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener { onOpenHaSettings?.invoke() }
            }
            contentContainer.addView(cfgBtn, rowParams())
            return
        }
        haEntities.forEach { entity ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val fill = if (entity.isOn) 0xFF193533.toInt() else 0xFF1B2330.toInt()
                val stroke = if (entity.isOn) 0xFF58E4D3.toInt() else 0xFF2D394D.toInt()
                background = rounded(fill, 14f, stroke)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener { onToggleHaEntity?.invoke(entity.entityId) }
            }

            val labelCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            labelCol.addView(TextView(context).apply {
                text = entity.label
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFF3F6FA.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            labelCol.addView(TextView(context).apply {
                text = entity.entityId
                textSize = 12f
                setTextColor(0xFF8B9AB0.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(labelCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            })

            card.addView(TextView(context).apply {
                text = entity.state.uppercase()
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (entity.isOn) 0xFF58E4D3.toInt() else 0xFF9AA8BC.toInt())
            })

            contentContainer.addView(card, rowParams())
        }
    }

    private fun renderMediaTab() {
        val stopBtn = TextView(context).apply {
            text = "Detener radio / música"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFB4AB.toInt())
            gravity = Gravity.CENTER
            background = rounded(0xFF331819.toInt(), 14f, 0xFF7D2E2A.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onStopRadio?.invoke() }
        }
        contentContainer.addView(stopBtn, rowParams())

        if (radioStations.isEmpty()) {
            addEmptyMessage("No hay emisoras de radio guardadas.")
            return
        }

        radioStations.forEach { station ->
            val btn = TextView(context).apply {
                text = "▶  ${station.name}"
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFF3F6FA.toInt())
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(0xFF1B2330.toInt(), 14f, 0xFF2E3C52.toInt())
                setPadding(dp(16), dp(15), dp(16), dp(15))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isClickable = true
                isFocusable = true
                setOnClickListener { onPlayRadio?.invoke(station.name, station.url) }
            }
            contentContainer.addView(btn, rowParams())
        }
    }

    private fun renderAlarmsTab() {
        val addBtn = TextView(context).apply {
            text = "+ Nueva alarma"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF081217.toInt())
            gravity = Gravity.CENTER
            background = rounded(0xFF58E4D3.toInt(), 14f, 0xFF58E4D3.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onAddAlarmClick?.invoke() }
        }
        contentContainer.addView(addBtn, rowParams())

        if (alarms.isEmpty()) {
            addEmptyMessage("No hay alarmas activas.")
            return
        }
        alarms.forEach { alarm ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(0xFF1B2330.toInt(), 14f, 0xFF2E3C52.toInt())
                setPadding(dp(16), dp(12), dp(12), dp(12))
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            textCol.addView(TextView(context).apply {
                text = alarm.timeText
                textSize = 22f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFF3F6FA.toInt())
            })
            if (alarm.label.isNotBlank()) {
                textCol.addView(TextView(context).apply {
                    text = alarm.label
                    textSize = 14f
                    setTextColor(0xFF9AA8BC.toInt())
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            })

            val deleteBtn = TextView(context).apply {
                text = "Borrar"
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFB4AB.toInt())
                gravity = Gravity.CENTER
                background = rounded(0xFF3A1A1A.toInt(), 12f, 0xFF7D2E2A.toInt())
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { onDeleteAlarm?.invoke(alarm.id) }
            }
            row.addView(deleteBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)))

            contentContainer.addView(row, rowParams())
        }
    }

    private fun addEmptyMessage(text: String) {
        contentContainer.addView(TextView(context).apply {
            this.text = text
            textSize = 15f
            setTextColor(0xFF9AA8BC.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(28), dp(12), dp(28))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun rowParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
