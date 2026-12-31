package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.echomuse.app.BuildConfig
import io.echomuse.app.R
import io.echomuse.app.alarms.Alarm
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.audio.MicPreampProcessor
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.IntegrationSettings
import io.echomuse.app.integrations.OpenMeteoClient
import io.echomuse.app.service.AppLocale
import io.echomuse.app.service.AppUpdater
import io.echomuse.app.service.ChatTargets
import io.echomuse.app.service.EchoMuseRuntime
import io.echomuse.app.service.EchoMuseUiState
import io.echomuse.app.service.OwnerPin
import io.echomuse.app.service.WakeTest
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.StandbyClockData
import io.echomuse.app.ui.clocks.StandbyClockView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class SettingsCategory(val titleRes: Int, val iconRes: Int) {
    MUSE_VOICE(R.string.settings_cat_muse_voice, R.drawable.ic_mic),
    CLOCKS(R.string.settings_cat_clocks, R.drawable.ic_display),
    DISPLAY(R.string.settings_cat_display, R.drawable.ic_sun),
    HOME_ASSISTANT(R.string.settings_cat_ha, R.drawable.ic_home),
    ALARMS(R.string.settings_cat_alarms, R.drawable.ic_alarm),
    METERS(R.string.settings_cat_meters, R.drawable.ic_wave),
    SYSTEM(R.string.settings_cat_system, R.drawable.ic_gear),
}

/**
 * Full-screen responsive Settings panel using density-independent dp/sp units
 * so it scales cleanly from Echo Show 5 (960x480, 160dpi) to phones/tablets.
 */
class SettingsSheetView(
    context: Context,
    private val uiScope: CoroutineScope,
    private val onClose: () -> Unit,
    private val onOpenChatPicker: () -> Unit,
    private val onOpenWakeTuning: () -> Unit,
    private val onOpenRepair: () -> Unit,
    private val onOpenTokenDialog: () -> Unit,
    private val onConfigUpdated: (EchoMuseConfig) -> Unit,
    private val onLanguageChanged: () -> Unit = {},
    private val onOpenWebCompanion: () -> String? = { null },
    private val onCloseWebCompanion: () -> Unit = {},
    private val onActiveCompanionPin: () -> String? = { null },
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private class TabHolder(
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView,
    )

    private val sidebar = LinearLayout(context)
    private val contentScroll = ScrollView(context)
    private val contentBox = LinearLayout(context)
    private val tabHolders = LinkedHashMap<SettingsCategory, TabHolder>()

    private var activeCategory = SettingsCategory.MUSE_VOICE
    private var displayPickerShowingPalettes = false
    private var latestState = EchoMuseUiState()
    private var latestAlarms: List<Alarm> = emptyList()

    // Cached dynamic views for Muse & Voice tab so live state updates don't rebuild EditTexts
    private var chatValueView: TextView? = null
    private var wakeSwitchView: PillSwitchView? = null
    private var sensitivityValueView: TextView? = null
    private var pairStatusView: TextView? = null
    private var tokenStatusView: TextView? = null
    private var callModeSegmentView: SegmentedPillView? = null
    private var micGainLabelView: TextView? = null

    init {
        setBackgroundColor(COLOR_BG)
        isClickable = true
        isFocusable = true

        // Main split: frameless left sidebar + right scrollable flat-row content
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        sidebar.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(8), dp(12))
        }
        val title = TextView(context).apply {
            text = context.getString(R.string.settings_title)
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            setPadding(dp(12), 0, dp(12), dp(10))
        }
        sidebar.addView(title, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        for (cat in SettingsCategory.values()) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(40)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { selectCategory(cat) }
            }
            val icon = ImageView(context).apply {
                setImageResource(cat.iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(context).apply {
                text = context.getString(cat.titleRes)
                textSize = 14f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            item.addView(
                icon,
                LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(10) },
            )
            item.addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tabHolders[cat] = TabHolder(item, icon, label)
            sidebar.addView(
                item,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(2)
                },
            )
        }
        val sidebarScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(sidebar)
        }
        body.addView(sidebarScroll, LinearLayout.LayoutParams(dp(208), LayoutParams.MATCH_PARENT))

        contentBox.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(54), dp(22), dp(28))
        }
        contentScroll.apply {
            isVerticalScrollBarEnabled = false
            addView(contentBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        body.addView(contentScroll, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Floating circular close button (top-right)
        val closeBtn = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.cd_close)
            isClickable = true
            isFocusable = true
            background = rippleCircle(COLOR_SURFACE_PILL, COLOR_BORDER_SUBTLE)
            setOnClickListener { onClose() }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_close)
                    imageTintList = ColorStateList.valueOf(COLOR_TEXT_SECONDARY_LIGHT)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                LayoutParams(dp(18), dp(18), Gravity.CENTER),
            )
        }
        addView(
            closeBtn,
            LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(12)
                marginEnd = dp(18)
            },
        )

        selectCategory(SettingsCategory.MUSE_VOICE)
    }

    fun updateState(state: EchoMuseUiState, alarms: List<Alarm>) {
        val alarmsChanged = latestAlarms != alarms
        latestState = state
        latestAlarms = alarms
        if (visibility != View.VISIBLE) return
        if (activeCategory == SettingsCategory.MUSE_VOICE) {
            refreshMuseVoiceDynamicViews()
        } else if (activeCategory == SettingsCategory.ALARMS && alarmsChanged) {
            rebuildContent()
        }
    }

    fun open(category: SettingsCategory = activeCategory) {
        visibility = View.VISIBLE
        selectCategory(category)
    }

    fun selectCategory(category: SettingsCategory) {
        activeCategory = category
        for ((cat, holder) in tabHolders) {
            val selected = cat == category
            holder.label.setTextColor(if (selected) COLOR_TEXT_PRIMARY else COLOR_TEXT_MUTED)
            holder.label.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (selected) Typeface.BOLD else Typeface.NORMAL,
            )
            holder.icon.imageTintList = ColorStateList.valueOf(
                if (selected) COLOR_ACCENT else COLOR_TEXT_MUTED,
            )
            holder.container.background = if (selected) {
                rippleRounded(COLOR_TAB_ACTIVE, 12f, 0x00000000)
            } else {
                rippleRounded(0x00000000, 12f, 0x00000000)
            }
        }
        rebuildContent()
    }

    private fun rebuildContent() {
        contentBox.removeAllViews()
        chatValueView = null
        wakeSwitchView = null
        sensitivityValueView = null
        pairStatusView = null
        tokenStatusView = null
        callModeSegmentView = null
        micGainLabelView = null

        when (activeCategory) {
            SettingsCategory.MUSE_VOICE -> buildMuseVoiceTab()
            SettingsCategory.CLOCKS -> buildClocksTab()
            SettingsCategory.DISPLAY -> buildDisplayTab()
            SettingsCategory.HOME_ASSISTANT -> buildHomeAssistantTab()
            SettingsCategory.ALARMS -> buildAlarmsTab()
            SettingsCategory.METERS -> buildMetersTab()
            SettingsCategory.SYSTEM -> buildSystemTab()
        }
        contentScroll.scrollTo(0, 0)
    }

    private fun buildMuseVoiceTab() {
        val cfg = IntegrationSettings.load(context)

        // Wake word toggle
        val wakeRow = addSettingRow(context.getString(R.string.settings_row_wake_voice))
        val sw = PillSwitchView(context).apply {
            isChecked = latestState.wakeWordEnabled
            onCheckedChange = { checked ->
                if (checked != latestState.wakeWordEnabled) {
                    EchoMuseRuntime.setWakeWordEnabled(checked)
                }
            }
        }
        wakeSwitchView = sw
        wakeRow.addView(sw)

        // Chat target picker
        val chatRow = addSettingRow(context.getString(R.string.settings_row_chat))
        val chatBtn = pillButton("${context.getString(R.string.chat_main)} ▾", primary = false) { onOpenChatPicker() }
        chatValueView = chatBtn
        chatRow.addView(chatBtn)

        // Call mode unified segmented pill
        val modeRow = addSettingRow(context.getString(R.string.settings_row_call_mode))
        val modeSeg = SegmentedPillView(
            context = context,
            labels = listOf(
                context.getString(R.string.settings_mode_voice),
                context.getString(R.string.settings_mode_video),
            ),
            initialIndex = if (latestState.videoCallEnabled) 1 else 0,
        ) { idx ->
            val wantVideo = idx == 1
            if (wantVideo != latestState.videoCallEnabled) {
                EchoMuseRuntime.toggleVideoCallMode()
            }
        }
        callModeSegmentView = modeSeg
        modeRow.addView(modeSeg)

        // Auto-hangup on silence unified segmented pill
        val silenceRow = addSettingRow(context.getString(R.string.settings_row_silence_hangup))
        val silenceSeg = SegmentedPillView(
            context = context,
            labels = listOf(
                context.getString(R.string.settings_silence_fast),
                context.getString(R.string.settings_silence_normal),
                context.getString(R.string.settings_silence_relaxed),
            ),
            initialIndex = cfg.callSilencePreset.coerceIn(0, 2),
        ) { presetIdx ->
            saveAndNotify(IntegrationSettings.load(context).copy(callSilencePreset = presetIdx))
        }
        silenceRow.addView(silenceSeg)

        // Call time limit presets (5 / 10 / 15 / 30 / 60 min)
        val limitPresets = listOf(5, 10, 15, 30, 60)
        val currentLimitIdx = limitPresets.indexOf(cfg.callLimitMinutes).let { if (it >= 0) it else 0 }
        val limitRow = addSettingRow(context.getString(R.string.settings_row_call_limit))
        limitRow.addView(
            SegmentedPillView(
                context = context,
                labels = limitPresets.map { "${it}m" },
                initialIndex = currentLimitIdx,
            ) { idx ->
                saveAndNotify(IntegrationSettings.load(context).copy(callLimitMinutes = limitPresets[idx]))
            },
        )

        // Call layout: Classic (with captions) vs Large Avatar (no text, centered)
        val callViewRow = addSettingRow(context.getString(R.string.settings_row_call_view))
        callViewRow.addView(
            SegmentedPillView(
                context = context,
                labels = listOf(
                    context.getString(R.string.settings_call_view_classic),
                    context.getString(R.string.settings_call_view_full_avatar),
                ),
                initialIndex = if (cfg.callFullAvatarMode) 1 else 0,
            ) { idx ->
                saveAndNotify(IntegrationSettings.load(context).copy(callFullAvatarMode = idx == 1))
            },
        )

        // Wake sensitivity calibration
        val sensRow = addSettingRow(context.getString(R.string.settings_row_calibrate_3s))
        val sensBtn = pillButton("${context.getString(R.string.settings_sensitivity_default)} ›", primary = false) { onOpenWakeTuning() }
        sensitivityValueView = sensBtn
        sensRow.addView(sensBtn)

        // Mic preamp inline pill stepper
        val currentGain = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        val gainRow = addSettingRow(context.getString(R.string.settings_row_mic_preamp))
        val stepper = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(COLOR_SURFACE_PILL, 999f, COLOR_BORDER_SUBTLE)
        }
        val minusBtn = stepperBtn("−") {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) - 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        val gainLbl = TextView(context).apply {
            text = "+$currentGain dB"
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_ACCENT)
            gravity = Gravity.CENTER
            minWidth = dp(58)
            setPadding(dp(8), 0, dp(8), 0)
        }
        micGainLabelView = gainLbl
        val plusBtn = stepperBtn("+") {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) + 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        stepper.addView(minusBtn)
        stepper.addView(gainLbl)
        stepper.addView(plusBtn)
        gainRow.addView(stepper)

        // Quick actions & Phone gate toggles
        addToggleRow(context.getString(R.string.settings_toggle_quick_actions), cfg.quickActionsEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(quickActionsEnabled = checked))
        }
        val phoneGateLabel = if (cfg.phoneGateName.isNotBlank()) {
            context.getString(R.string.settings_toggle_phone_gate_named, cfg.phoneGateName)
        } else {
            context.getString(R.string.settings_toggle_phone_gate)
        }
        addToggleRow(phoneGateLabel, cfg.phoneGateEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(phoneGateEnabled = checked))
        }

        // Connection section
        addSectionKicker(context.getString(R.string.settings_card_muse_link))
        val pairRow = addSettingRow(context.getString(R.string.settings_row_pairing))
        val pairTxt = subtitleText("")
        pairStatusView = pairTxt
        pairRow.addView(pairTxt)
        pairRow.addView(spacer(10))
        pairRow.addView(pillButton(context.getString(R.string.settings_action_repair), primary = false) { onOpenRepair() })

        val tokRow = addSettingRow(context.getString(R.string.settings_row_token))
        val tokTxt = subtitleText("")
        tokenStatusView = tokTxt
        tokRow.addView(tokTxt)
        tokRow.addView(spacer(10))
        tokRow.addView(pillButton(context.getString(R.string.settings_action_change), primary = false) { onOpenTokenDialog() })

        refreshMuseVoiceDynamicViews()
    }

    private fun refreshMuseVoiceDynamicViews() {
        val st = latestState
        val selectedChat = st.chats?.selected
        val chatDisplay = if (selectedChat == null || selectedChat == ChatTargets.MAIN) {
            context.getString(R.string.chat_main)
        } else {
            selectedChat
        }
        chatValueView?.text = "$chatDisplay ▾"
        wakeSwitchView?.let { sw ->
            if (sw.isChecked != st.wakeWordEnabled) sw.setChecked(st.wakeWordEnabled, animate = false)
        }
        val sensLabel = when (st.wakeThreshold) {
            WakeTest.LOW -> context.getString(R.string.settings_sensitivity_low)
            WakeTest.DEFAULT -> context.getString(R.string.settings_sensitivity_default)
            WakeTest.HIGH -> context.getString(R.string.settings_sensitivity_high)
            else -> context.getString(
                R.string.settings_sensitivity_custom,
                String.format(Locale.ROOT, "%.2f", st.wakeThreshold / 100f),
            )
        }
        sensitivityValueView?.text = "$sensLabel ›"
        sensitivityValueView?.isEnabled = st.wakeWordEnabled
        sensitivityValueView?.alpha = if (st.wakeWordEnabled) 1f else 0.45f
        callModeSegmentView?.setSelectedIndex(if (st.videoCallEnabled) 1 else 0)
        pairStatusView?.text = if (st.isPaired) {
            val connText = if (st.linkConnected) {
                context.getString(R.string.settings_status_connected)
            } else {
                context.getString(R.string.settings_pair_disconnected)
            }
            "${st.bleName} · $connText"
        } else {
            context.getString(R.string.status_unpaired)
        }
        tokenStatusView?.text = if (st.hasSdkToken) {
            context.getString(R.string.settings_token_registered)
        } else {
            context.getString(R.string.settings_token_unregistered)
        }
    }

    private fun buildClocksTab() {
        val cfg = IntegrationSettings.load(context)
        var selectedStyle = runCatching { ClockStyle.valueOf(cfg.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        var selectedSkin = runCatching { ClockSkin.valueOf(cfg.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)

        // Live 2:1 clock mini-preview on top + Style/Palette segmented switcher
        contentBox.addView(hairlineDivider())
        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }

        val previewFrame = FrameLayout(context).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 12f * density)
                }
            }
        }
        val previewClock = StandbyClockView(context)
        val previewBorder = View(context).apply {
            background = rounded(0x00000000, 12f, COLOR_BORDER_SUBTLE)
        }
        previewFrame.addView(previewClock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        previewFrame.addView(previewBorder, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val previewSummary = TextView(context).apply {
            textSize = 16.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }

        fun updateLivePreview() {
            val latestCfg = IntegrationSettings.load(context)
            previewClock.update(selectedStyle, selectedSkin, buildPreviewClockData(latestCfg))
            previewSummary.text = "${clockStyleLabel(selectedStyle)} · ${clockSkinLabel(selectedSkin)}"
        }

        val pickerGridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(8))
        }

        fun renderPickerGrid() {
            pickerGridContainer.removeAllViews()
            if (!displayPickerShowingPalettes) {
                val styles = ClockStyle.values().toList()
                addPillGrid(
                    container = pickerGridContainer,
                    items = styles.map { clockStyleLabel(it) to (it == selectedStyle) },
                    columns = 4,
                ) { index ->
                    val next = styles[index]
                    if (next != selectedStyle) {
                        selectedStyle = next
                        saveAndNotify(IntegrationSettings.load(context).copy(clockStyle = next.name))
                        updateLivePreview()
                        renderPickerGrid()
                    }
                }
            } else {
                val skins = ClockSkin.values().toList()
                addPalettePillGrid(
                    container = pickerGridContainer,
                    skins = skins,
                    selected = selectedSkin,
                    columns = 4,
                ) { next ->
                    if (next != selectedSkin) {
                        selectedSkin = next
                        saveAndNotify(IntegrationSettings.load(context).copy(clockSkin = next.name))
                        updateLivePreview()
                        renderPickerGrid()
                    }
                }
            }
        }

        val previewMetaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        previewMetaCol.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_preview_live).uppercase(Locale.getDefault())
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.1f
                setTextColor(COLOR_ACCENT_MUTED)
            },
        )
        previewMetaCol.addView(
            previewSummary,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(10)
            },
        )
        previewMetaCol.addView(
            SegmentedPillView(
                context = context,
                labels = listOf(
                    context.getString(R.string.settings_picker_style),
                    context.getString(R.string.settings_picker_palette),
                ),
                initialIndex = if (displayPickerShowingPalettes) 1 else 0,
            ) { idx ->
                displayPickerShowingPalettes = idx == 1
                renderPickerGrid()
            },
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
        )

        previewRow.addView(previewFrame, LinearLayout.LayoutParams(dp(228), dp(114)))
        previewRow.addView(
            previewMetaCol,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) },
        )
        contentBox.addView(previewRow)
        contentBox.addView(hairlineDivider())
        contentBox.addView(pickerGridContainer)

        updateLivePreview()
        renderPickerGrid()

        // Clock background: Normal vs Dynamic (time of day + weather)
        val bgRow = addSettingRow(context.getString(R.string.settings_row_clock_bg))
        bgRow.addView(
            SegmentedPillView(
                context = context,
                labels = listOf(
                    context.getString(R.string.settings_clock_bg_normal),
                    context.getString(R.string.settings_clock_bg_dynamic),
                ),
                initialIndex = if (cfg.dynamicBackgroundEnabled) 1 else 0,
            ) { idx ->
                saveAndNotify(IntegrationSettings.load(context).copy(dynamicBackgroundEnabled = idx == 1))
                updateLivePreview()
            },
        )

        // Inline mini-player (on Muse Dock) and analog sweep
        addToggleRow(context.getString(R.string.settings_toggle_standby_mini_player), cfg.standbyMiniPlayerEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(standbyMiniPlayerEnabled = checked))
        }
        addToggleRow(context.getString(R.string.settings_toggle_analog_sweep), cfg.analogSweepSeconds) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(analogSweepSeconds = checked))
        }

        // Standby swipe rotation selector (all new clocks auto-included unless disabled)
        addSectionKicker(context.getString(R.string.settings_card_clock_rotation))
        val allStyles = ClockStyle.values().toList()
        var disabledSet = cfg.disabledClockStyles.toMutableSet()
        val rotSummary = subtitleText("")
        val rotHeaderRow = addSettingRow(context.getString(R.string.settings_card_clock_rotation))
        rotHeaderRow.addView(rotSummary)
        rotHeaderRow.addView(spacer(10))
        val rotGridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }

        fun renderRotationGrid() {
            val activeCount = allStyles.count { it.name !in disabledSet }
            rotSummary.text = context.getString(R.string.settings_rotation_summary, activeCount, allStyles.size)
            rotGridContainer.removeAllViews()
            addPillGrid(
                container = rotGridContainer,
                items = allStyles.map { clockStyleLabel(it) to (it.name !in disabledSet) },
                columns = 4,
            ) { index ->
                val target = allStyles[index]
                val wasEnabled = target.name !in disabledSet
                if (wasEnabled) {
                    if (allStyles.count { it.name !in disabledSet } > 1) {
                        disabledSet.add(target.name)
                    }
                } else {
                    disabledSet.remove(target.name)
                }
                saveAndNotify(
                    IntegrationSettings.load(context).copy(
                        enabledClockStyles = emptyList(),
                        disabledClockStyles = disabledSet.toList(),
                    ),
                )
                renderRotationGrid()
            }
        }

        rotHeaderRow.addView(
            pillButton(context.getString(R.string.settings_rotation_enable_all), primary = false) {
                disabledSet.clear()
                saveAndNotify(
                    IntegrationSettings.load(context).copy(
                        enabledClockStyles = emptyList(),
                        disabledClockStyles = emptyList(),
                    ),
                )
                renderRotationGrid()
            },
        )
        contentBox.addView(rotGridContainer)
        renderRotationGrid()
    }

    private fun buildDisplayTab() {
        val cfg = IntegrationSettings.load(context)
        val currentLang = AppLocale.normalize(cfg.appLanguage)

        // Language row
        val langOptions = listOf(
            AppLocale.SYSTEM to context.getString(R.string.settings_lang_system),
            AppLocale.SPANISH to context.getString(R.string.settings_lang_es),
            AppLocale.ENGLISH to context.getString(R.string.settings_lang_en),
        )
        val langRow = addSettingRow(context.getString(R.string.settings_card_language))
        val langIdx = langOptions.indexOfFirst { it.first == currentLang }.coerceAtLeast(0)
        langRow.addView(
            SegmentedPillView(
                context = context,
                labels = langOptions.map { it.second },
                initialIndex = langIdx,
            ) { idx ->
                val code = langOptions[idx].first
                if (currentLang != code) {
                    saveAndNotify(IntegrationSettings.load(context).copy(appLanguage = code))
                    onLanguageChanged()
                }
            },
        )

        addSectionKicker(context.getString(R.string.settings_card_screen_behavior))
        addToggleRow(context.getString(R.string.settings_toggle_tap_anywhere), cfg.tapAnywhereToTalk) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(tapAnywhereToTalk = checked))
        }
        addToggleRow(context.getString(R.string.settings_toggle_manual_night), latestState.nightDimEnabled) { checked ->
            if (checked != EchoMuseRuntime.state.value.nightDimEnabled) {
                EchoMuseRuntime.toggleNightDim()
            }
        }
        addToggleRow(context.getString(R.string.settings_toggle_auto_night), cfg.autoNightLight) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(autoNightLight = checked))
        }
        addToggleRow(context.getString(R.string.settings_toggle_kiosk), cfg.kioskLauncherEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(kioskLauncherEnabled = checked))
        }

        addSectionKicker(context.getString(R.string.settings_card_weather_location))
        addToggleRow(context.getString(R.string.settings_toggle_weather_ha_loc), cfg.weatherUseHaLocation) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(weatherUseHaLocation = checked))
        }
        val currentCityView = subtitleText(
            context.getString(
                R.string.settings_weather_current_city,
                cfg.weatherCityName,
                cfg.weatherLat,
                cfg.weatherLon,
            ),
        ).apply { setPadding(0, dp(8), 0, dp(10)) }
        contentBox.addView(hairlineDivider())
        contentBox.addView(currentCityView)

        val searchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val cityInput = inputField(context.getString(R.string.settings_weather_search_hint), "").apply {
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        val resultsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val searchBtn = pillButton(context.getString(R.string.settings_weather_search_btn), primary = true) {
            val query = cityInput.text.toString().trim()
            if (query.length < 2) return@pillButton
            resultsBox.removeAllViews()
            resultsBox.addView(subtitleText(context.getString(R.string.settings_weather_searching)))
            val searchLang = AppLocale.normalize(IntegrationSettings.load(context).appLanguage)
                .ifBlank { Locale.getDefault().language.ifBlank { "en" } }
            uiScope.launch {
                val results = withContext(Dispatchers.IO) {
                    OpenMeteoClient.searchCities(query, searchLang)
                }
                resultsBox.removeAllViews()
                if (results.isEmpty()) {
                    resultsBox.addView(subtitleText(context.getString(R.string.settings_weather_no_results)))
                } else {
                    for (city in results) {
                        val parts = listOf(city.name, city.admin1, city.country).filter { it.isNotBlank() }
                        val label = parts.joinToString(", ")
                        resultsBox.addView(
                            pillButton(label, primary = false) {
                                val updated = IntegrationSettings.load(context).copy(
                                    weatherLat = city.latitude,
                                    weatherLon = city.longitude,
                                    weatherCityName = city.name,
                                )
                                saveAndNotify(updated)
                                currentCityView.text = context.getString(
                                    R.string.settings_weather_current_city,
                                    updated.weatherCityName,
                                    updated.weatherLat,
                                    updated.weatherLon,
                                )
                                resultsBox.removeAllViews()
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.settings_weather_city_saved, updated.weatherCityName),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }.apply {
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LayoutParams.MATCH_PARENT,
                                    LayoutParams.WRAP_CONTENT,
                                ).apply { bottomMargin = dp(8) }
                            },
                        )
                    }
                }
            }
        }
        searchRow.addView(cityInput)
        searchRow.addView(searchBtn)
        contentBox.addView(searchRow)
        contentBox.addView(resultsBox)
    }

    private fun buildHomeAssistantTab() {
        val cfg = IntegrationSettings.load(context)
        addSectionKicker(context.getString(R.string.settings_card_ha_native), topPaddingDp = 0)

        val urlInput = inputField(context.getString(R.string.settings_ha_hint_url), cfg.haUrl)
        val tokenInput = inputField(context.getString(R.string.settings_ha_hint_token), cfg.haToken, secret = true)
        val weatherInput = inputField(context.getString(R.string.settings_ha_hint_weather), cfg.haWeatherEntity)
        val mediaInput = inputField(context.getString(R.string.settings_ha_hint_media), cfg.haMediaEntity)
        val quickInput = inputField(context.getString(R.string.settings_ha_hint_quick), cfg.haQuickEntities.joinToString(","))
        val watchedInput = inputField(context.getString(R.string.settings_ha_hint_watched), cfg.haWatchedEntities.joinToString(","))

        contentBox.addView(urlInput)
        contentBox.addView(tokenInput)
        contentBox.addView(weatherInput)
        contentBox.addView(mediaInput)
        contentBox.addView(quickInput)
        contentBox.addView(watchedInput)

        var actionsEnabled = cfg.haActionsEnabled
        var eventsEnabled = cfg.haEventsEnabled
        addToggleRow(context.getString(R.string.settings_ha_toggle_actions), actionsEnabled) { actionsEnabled = it }
        addToggleRow(context.getString(R.string.settings_ha_toggle_events), eventsEnabled) { eventsEnabled = it }

        contentBox.addView(hairlineDivider())
        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
        }
        val statusOut = subtitleText(
            if (EchoMuseRuntime.haClient?.connectedFlow?.value == true) {
                context.getString(R.string.settings_ha_ws_connected)
            } else {
                context.getString(R.string.settings_ha_not_tested)
            },
        ).apply {
            if (EchoMuseRuntime.haClient?.connectedFlow?.value == true) {
                setTextColor(COLOR_ACCENT)
            }
        }
        footerRow.addView(statusOut, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })

        footerRow.addView(
            pillButton(context.getString(R.string.settings_ha_test), primary = false) {
                val updated = IntegrationSettings.load(context).copy(
                    haUrl = urlInput.text.toString().trim(),
                    haToken = tokenInput.text.toString().trim(),
                    haWeatherEntity = weatherInput.text.toString().trim().ifEmpty { "weather.forecast_home" },
                    haMediaEntity = mediaInput.text.toString().trim(),
                    haQuickEntities = parseCsv(quickInput.text.toString()),
                    haWatchedEntities = parseCsv(watchedInput.text.toString()),
                    haActionsEnabled = actionsEnabled,
                    haEventsEnabled = eventsEnabled,
                )
                saveAndNotify(updated)
                statusOut.setTextColor(COLOR_TEXT_MUTED)
                statusOut.text = context.getString(R.string.settings_ha_testing)
                uiScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { EchoMuseRuntime.haClient?.status() }
                    }
                    statusOut.text = result.fold(
                        onSuccess = { json ->
                            statusOut.setTextColor(COLOR_ACCENT)
                            context.getString(
                                R.string.settings_ha_test_ok,
                                json?.optString("message").orEmpty().ifEmpty { "API OK" },
                            )
                        },
                        onFailure = { err ->
                            statusOut.setTextColor(COLOR_DANGER)
                            context.getString(
                                R.string.settings_ha_test_err,
                                err.message ?: err.javaClass.simpleName,
                            )
                        },
                    )
                }
            },
        )
        footerRow.addView(spacer(10))
        footerRow.addView(
            pillButton(context.getString(R.string.settings_ha_save), primary = true) {
                val updated = IntegrationSettings.load(context).copy(
                    haUrl = urlInput.text.toString().trim(),
                    haToken = tokenInput.text.toString().trim(),
                    haWeatherEntity = weatherInput.text.toString().trim().ifEmpty { "weather.forecast_home" },
                    haMediaEntity = mediaInput.text.toString().trim(),
                    haQuickEntities = parseCsv(quickInput.text.toString()),
                    haWatchedEntities = parseCsv(watchedInput.text.toString()),
                    haActionsEnabled = actionsEnabled,
                    haEventsEnabled = eventsEnabled,
                )
                saveAndNotify(updated)
                statusOut.setTextColor(COLOR_ACCENT)
                statusOut.text = context.getString(R.string.settings_ha_saved_reconnecting)
                Toast.makeText(context, R.string.settings_ha_saved_toast, Toast.LENGTH_SHORT).show()
            },
        )
        contentBox.addView(footerRow)
    }

    private fun buildAlarmsTab() {
        val cfg = IntegrationSettings.load(context)
        addToggleRow(context.getString(R.string.settings_toggle_allow_calls), cfg.allowMuseCalls) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(allowMuseCalls = checked))
        }
        addToggleRow(context.getString(R.string.settings_toggle_morning_briefing), cfg.morningBriefingEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(morningBriefingEnabled = checked))
        }

        // Uniform 2-row action grid (touch-first, no horizontal scrolling)
        contentBox.addView(hairlineDivider())
        val actions = listOf(
            Triple(context.getString(R.string.drawer_alarms_add), true) { showAddAlarmDialog() },
            Triple(context.getString(R.string.settings_btn_timer_5m), false) {
                AlarmScheduler.setTimer(context, 300, context.getString(R.string.settings_timer_5m_label))
                Toast.makeText(context, R.string.settings_timer_5m_toast, Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
            Triple(context.getString(R.string.settings_btn_timer_10s), false) {
                AlarmScheduler.setTimer(context, 10, context.getString(R.string.settings_timer_10s_label))
                Toast.makeText(context, R.string.settings_timer_10s_toast, Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
            Triple(context.getString(R.string.settings_btn_test_ring), false) {
                onClose()
                runCatching {
                    io.echomuse.app.calls.IncomingCallController.request(
                        context,
                        context.getString(R.string.settings_test_ring_reason),
                        false,
                    )
                }
            },
            Triple(context.getString(R.string.settings_btn_test_briefing), false) {
                onClose()
                EchoMuseRuntime.showMorningBriefingCard()
            },
        )
        val gridWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(6))
        }
        addPillGrid(
            container = gridWrap,
            items = actions.map { it.first to it.second },
            columns = 3,
        ) { idx -> actions[idx].third() }
        contentBox.addView(gridWrap)

        addSectionKicker(context.getString(R.string.settings_card_scheduled_alarms, latestAlarms.size))
        if (latestAlarms.isEmpty()) {
            contentBox.addView(hairlineDivider())
            contentBox.addView(
                subtitleText(context.getString(R.string.settings_alarms_empty_hint)).apply {
                    setPadding(0, dp(10), 0, dp(6))
                },
            )
        } else {
            for (alarm in latestAlarms) {
                val timeStr = if (alarm.hour != null) {
                    String.format(Locale.ROOT, "%02d:%02d%s", alarm.hour, alarm.minute, if (alarm.sunrise) " ☀" else "")
                } else {
                    context.getString(
                        R.string.settings_alarm_timer_prefix,
                        DateUtils.formatDateTime(context, alarm.at, DateUtils.FORMAT_SHOW_TIME),
                    )
                }
                val r = addSettingRow("$timeStr  ${alarm.label}")
                val enableSwitch = PillSwitchView(context).apply {
                    isChecked = alarm.enabled
                    onCheckedChange = { checked ->
                        AlarmScheduler.setEnabled(context, alarm.id, checked)
                    }
                }
                r.addView(enableSwitch)
                r.addView(spacer(10))
                r.addView(
                    pillButton(context.getString(R.string.drawer_alarms_delete), primary = false) {
                        AlarmScheduler.delete(context, alarm.id)
                        rebuildContent()
                    }.apply { setTextColor(COLOR_DANGER) },
                )
            }
        }
    }

    private fun buildMetersTab() {
        val cfg = IntegrationSettings.load(context)
        val ip = localIpv4Address() ?: context.getString(R.string.settings_meters_ip_placeholder)

        addSectionKicker(context.getString(R.string.settings_card_meters))
        contentBox.addView(hairlineDivider())
        contentBox.addView(
            subtitleText(context.getString(R.string.settings_meters_endpoint, ip)).apply {
                setPadding(0, dp(8), 0, dp(8))
            },
        )
        val keyInput = inputField(context.getString(R.string.settings_meters_key_hint), cfg.metersKey, secret = true)
        contentBox.addView(keyInput)
        val metersBtns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        metersBtns.addView(
            pillButton(context.getString(R.string.settings_meters_save), primary = true) {
                saveAndNotify(IntegrationSettings.load(context).copy(metersKey = keyInput.text.toString().trim()))
                Toast.makeText(context, R.string.settings_meters_saved_toast, Toast.LENGTH_SHORT).show()
            },
        )
        metersBtns.addView(spacer(10))
        metersBtns.addView(
            pillButton(context.getString(R.string.settings_meters_load_demo), primary = false) {
                val nowSec = System.currentTimeMillis() / 1000L
                val demo = org.json.JSONObject()
                    .put("title", "Usage · Demo")
                    .put("note", context.getString(R.string.settings_meters_demo_note))
                    .put("updated_at", nowSec)
                    .put(
                        "rows",
                        org.json.JSONArray()
                            .put(org.json.JSONObject().put("label", "Claude 5h").put("percent", 34).put("resets_at", nowSec + 7200))
                            .put(
                                org.json.JSONObject()
                                    .put("label", context.getString(R.string.settings_meters_demo_weekly))
                                    .put("percent", 18)
                                    .put("resets_at", nowSec + 259200),
                            )
                            .put(org.json.JSONObject().put("label", "RAM Echo").put("percent", 42)),
                    )
                EchoMuseRuntime.metersServer.pushLocalBoard(demo)
                saveAndNotify(IntegrationSettings.load(context).copy(clockStyle = ClockStyle.USAGE_METERS.name))
                onClose()
            },
        )
        contentBox.addView(metersBtns)
    }

    private fun buildSystemTab() {
        val ip = localIpv4Address() ?: context.getString(R.string.settings_meters_ip_placeholder)

        // Web Companion (:8181)
        val activePin = onActiveCompanionPin()?.takeIf { it.isNotBlank() }
        val compRow = addSettingRow(
            context.getString(R.string.settings_card_web_companion),
            subtitle = if (activePin != null) {
                context.getString(R.string.settings_web_companion_url, ip)
            } else {
                context.getString(R.string.settings_web_companion_desc)
            },
        )
        if (activePin != null) {
            compRow.addView(
                TextView(context).apply {
                    text = activePin
                    textSize = 20f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    letterSpacing = 0.16f
                    setTextColor(COLOR_ACCENT)
                    setPadding(0, 0, dp(12), 0)
                },
            )
            compRow.addView(
                pillButton(context.getString(R.string.settings_web_companion_close), primary = false) {
                    onCloseWebCompanion()
                    rebuildContent()
                },
            )
        } else {
            compRow.addView(
                pillButton(context.getString(R.string.settings_web_companion_open), primary = true) {
                    val pin = onOpenWebCompanion()
                    if (pin.isNullOrBlank()) {
                        Toast.makeText(context, R.string.settings_web_companion_unavailable, Toast.LENGTH_SHORT).show()
                    } else {
                        rebuildContent()
                    }
                },
            )
        }

        // Owner PIN
        val pinSet = OwnerPin.isSet(context)
        val pinRow = addSettingRow(
            context.getString(R.string.settings_card_owner_pin),
            subtitle = context.getString(
                if (pinSet) R.string.settings_owner_pin_status_set else R.string.settings_owner_pin_status_unset,
            ),
        )
        pinRow.addView(
            pillButton(
                context.getString(
                    if (pinSet) R.string.settings_owner_pin_change_btn else R.string.settings_owner_pin_set_btn,
                ),
                primary = !pinSet,
            ) {
                showOwnerPinDialog()
            },
        )
        if (pinSet) {
            pinRow.addView(spacer(8))
            pinRow.addView(
                pillButton(context.getString(R.string.settings_owner_pin_clear_btn), primary = false) {
                    OwnerPin.clearPin(context)
                    Toast.makeText(context, R.string.settings_owner_pin_cleared, Toast.LENGTH_SHORT).show()
                    rebuildContent()
                }.apply { setTextColor(COLOR_DANGER) },
            )
        }

        // OTA Updates section
        addSectionKicker(context.getString(R.string.settings_card_updates))
        contentBox.addView(hairlineDivider())
        val initialFound = AppUpdater.available.value
        val updateStatusView = subtitleText(
            if (initialFound != null) {
                context.getString(R.string.settings_updates_status_available, initialFound.version)
            } else {
                context.getString(R.string.settings_updates_status_current, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            },
        ).apply {
            setPadding(0, dp(8), 0, dp(6))
            if (initialFound != null) setTextColor(COLOR_ACCENT)
        }
        contentBox.addView(updateStatusView)

        if (!AppUpdater.canUpdate()) {
            contentBox.addView(
                subtitleText(context.getString(R.string.settings_updates_requires_owner)).apply {
                    setPadding(0, 0, 0, dp(6))
                },
            )
        }

        val updateBtns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        updateBtns.addView(
            pillButton(context.getString(R.string.settings_updates_check), primary = false) {
                if (AppUpdater.working.value) return@pillButton
                updateStatusView.setTextColor(COLOR_TEXT_MUTED)
                updateStatusView.text = context.getString(R.string.settings_updates_status_checking)
                uiScope.launch {
                    val result = runCatching { withContext(Dispatchers.IO) { AppUpdater.check() } }
                    result.onSuccess { found ->
                        if (found != null) {
                            updateStatusView.setTextColor(COLOR_ACCENT)
                            updateStatusView.text = context.getString(R.string.settings_updates_status_available, found.version)
                        } else {
                            updateStatusView.setTextColor(COLOR_TEXT_MUTED)
                            updateStatusView.text = context.getString(R.string.settings_updates_status_uptodate, BuildConfig.VERSION_NAME)
                        }
                    }.onFailure { err ->
                        updateStatusView.setTextColor(COLOR_DANGER)
                        updateStatusView.text = context.getString(R.string.settings_updates_status_error, err.message ?: "network")
                    }
                }
            },
        )
        updateBtns.addView(spacer(10))
        updateBtns.addView(
            pillButton(context.getString(R.string.settings_updates_install), primary = true) {
                if (!AppUpdater.canUpdate()) {
                    Toast.makeText(context, R.string.settings_updates_requires_owner, Toast.LENGTH_SHORT).show()
                    return@pillButton
                }
                if (AppUpdater.working.value) return@pillButton
                updateStatusView.setTextColor(COLOR_ACCENT)
                updateStatusView.text = context.getString(R.string.settings_updates_status_working)
                uiScope.launch {
                    val outcome = runCatching {
                        withContext(Dispatchers.IO) {
                            AppUpdater.update { EchoMuseRuntime.isVoiceCallActive }
                        }
                    }.getOrElse { err -> err.message ?: "error" }
                    updateStatusView.setTextColor(
                        if (outcome.startsWith("installing") || outcome.startsWith("up to date")) COLOR_ACCENT else COLOR_DANGER,
                    )
                    updateStatusView.text = outcome
                }
            },
        )
        contentBox.addView(updateBtns)

        addToggleRow(
            labelText = context.getString(R.string.settings_updates_auto),
            initial = AppUpdater.autoOn.value,
            subtitle = context.getString(R.string.settings_updates_auto_sub),
        ) { enabled ->
            AppUpdater.setAutoOn(enabled)
        }

        val hourRow = addSettingRow(context.getString(R.string.settings_updates_hour))
        var selectedHour = AppUpdater.autoHour.value
        val hourLabel = TextView(context).apply {
            text = String.format(java.util.Locale.US, "%02d:00", selectedHour)
            textSize = 14f
            setTextColor(COLOR_TEXT_PRIMARY)
            setPadding(dp(12), 0, dp(12), 0)
        }
        val hourControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                pillButton("−", primary = false) {
                    selectedHour = (selectedHour + 23) % 24
                    AppUpdater.setAutoHour(selectedHour)
                    hourLabel.text = String.format(java.util.Locale.US, "%02d:00", selectedHour)
                },
            )
            addView(hourLabel)
            addView(
                pillButton("+", primary = false) {
                    selectedHour = (selectedHour + 1) % 24
                    AppUpdater.setAutoHour(selectedHour)
                    hourLabel.text = String.format(java.util.Locale.US, "%02d:00", selectedHour)
                },
            )
        }
        hourRow.addView(hourControls)

        // Diagnostics section
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        addSectionKicker(context.getString(R.string.settings_card_diagnostics))
        contentBox.addView(hairlineDivider())
        contentBox.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_app,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                ),
            ).apply { setPadding(0, dp(8), 0, dp(3)) },
        )
        contentBox.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_model,
                    android.os.Build.MANUFACTURER,
                    android.os.Build.MODEL,
                    android.os.Build.DEVICE,
                ),
            ),
        )
        contentBox.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_android,
                    android.os.Build.VERSION.RELEASE,
                    android.os.Build.VERSION.SDK_INT,
                ),
            ),
        )
        contentBox.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_sdk,
                    BuildConfig.MUSE_GADGET_SDK_VERSION,
                    usedMb,
                ),
            ),
        )
        contentBox.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_node,
                    latestState.nodeId,
                    latestState.bleName,
                ),
            ),
        )
    }

    fun showAddAlarmDialog() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val picker = android.widget.TimePicker(context).apply {
            setIs24HourView(true)
        }
        val labelEdit = EditText(context).apply {
            hint = context.getString(R.string.settings_dialog_alarm_label_hint)
            isSingleLine = true
        }
        val sunriseCheck = android.widget.CheckBox(context).apply {
            text = context.getString(R.string.settings_dialog_alarm_sunrise)
            isChecked = true
        }
        box.addView(picker)
        box.addView(labelEdit)
        box.addView(sunriseCheck)
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.settings_dialog_new_alarm)
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton(R.string.dialog_save) { _, _ ->
                val timeStr = String.format(Locale.ROOT, "%02d:%02d", picker.hour, picker.minute)
                val lbl = labelEdit.text.toString().trim().ifEmpty { context.getString(R.string.alarm_default_label) }
                AlarmScheduler.setAlarm(context, timeStr, emptyList(), lbl, sunriseCheck.isChecked)
                Toast.makeText(
                    context,
                    context.getString(R.string.settings_alarm_scheduled_toast, timeStr),
                    Toast.LENGTH_SHORT,
                ).show()
                if (activeCategory == SettingsCategory.ALARMS) rebuildContent()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showOwnerPinDialog() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val pinEdit = EditText(context).apply {
            hint = context.getString(R.string.settings_owner_pin_hint)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        box.addView(pinEdit)
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.settings_owner_pin_dialog_title)
            .setView(box)
            .setPositiveButton(R.string.dialog_save) { _, _ ->
                val pin = pinEdit.text.toString().trim()
                val ok = runCatching { OwnerPin.setPin(context, pin) }.isSuccess
                if (ok) {
                    Toast.makeText(context, R.string.settings_owner_pin_saved, Toast.LENGTH_SHORT).show()
                    if (activeCategory == SettingsCategory.SYSTEM) rebuildContent()
                } else {
                    Toast.makeText(context, R.string.settings_owner_pin_invalid, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun clockStyleLabel(style: ClockStyle): String = when (style) {
        ClockStyle.VU_METER -> context.getString(R.string.clock_style_vu_meter)
        ClockStyle.NIXIE -> context.getString(R.string.clock_style_nixie)
        ClockStyle.SPLIT_FLAP -> context.getString(R.string.clock_style_split_flap)
        ClockStyle.SOLAR_HORIZON -> context.getString(R.string.clock_style_solar_horizon)
        ClockStyle.WORD_CLOCK -> context.getString(R.string.clock_style_word_clock)
        ClockStyle.PIXEL_MATRIX -> context.getString(R.string.clock_style_pixel_matrix)
        ClockStyle.EDITORIAL -> context.getString(R.string.clock_style_editorial)
        ClockStyle.PHOTO_FRAME -> context.getString(R.string.clock_style_photo_frame)
        ClockStyle.MUSE_STAGE -> context.getString(R.string.clock_style_muse_stage)
        else -> formatEnumDisplayName(style.name)
    }

    private fun clockSkinLabel(skin: ClockSkin): String = when (skin) {
        ClockSkin.BRAUN_DARK -> context.getString(R.string.clock_skin_braun_dark)
        ClockSkin.BRAUN_LIGHT -> context.getString(R.string.clock_skin_braun_light)
        ClockSkin.MCINTOSH -> context.getString(R.string.clock_skin_mcintosh)
        ClockSkin.NIXIE_AMBER -> context.getString(R.string.clock_skin_nixie_amber)
        ClockSkin.VFD_TEAL -> context.getString(R.string.clock_skin_vfd_teal)
        ClockSkin.TERMINAL_CRT -> context.getString(R.string.clock_skin_terminal_crt)
        ClockSkin.NORDIC -> context.getString(R.string.clock_skin_nordic)
        ClockSkin.TOKYO_NIGHT -> context.getString(R.string.clock_skin_tokyo_night)
        else -> formatEnumDisplayName(skin.name)
    }

    private fun buildPreviewClockData(cfg: EchoMuseConfig): StandbyClockData {
        val cal = Calendar.getInstance()
        val timeText = String.format(
            Locale.ROOT,
            "%02d:%02d",
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
        )
        val secText = String.format(Locale.ROOT, "%02d", cal.get(Calendar.SECOND))
        val dateText = runCatching {
            SimpleDateFormat(context.getString(R.string.standby_date_pattern), Locale.getDefault()).format(cal.time)
        }.getOrDefault("")
        val city = cfg.weatherCityName.ifBlank { "EchoMuse" }
        return StandbyClockData(
            timeText = timeText,
            secondsText = secText,
            dateText = dateText,
            weatherTemp = "14°",
            weatherCondition = city,
            currentTempInt = 14,
            currentIconKind = "PARTLY_CLOUDY",
            todayMaxMin = context.getString(R.string.standby_high_low, 18, 10),
            micMuted = latestState.hardwareMicMuted,
            wakeListening = latestState.wakeWordEnabled,
            weatherLat = cfg.weatherLat,
            analogSweepSeconds = cfg.analogSweepSeconds,
            hour24 = cal.get(Calendar.HOUR_OF_DAY),
            dayOfYear = cal.get(Calendar.DAY_OF_YEAR),
            dynamicBackground = cfg.dynamicBackgroundEnabled,
        )
    }

    private fun addPalettePillGrid(
        container: LinearLayout,
        skins: List<ClockSkin>,
        selected: ClockSkin,
        columns: Int = 4,
        onTap: (ClockSkin) -> Unit,
    ) {
        val total = skins.size
        var rowStart = 0
        while (rowStart < total) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowStart + columns < total) bottomMargin = dp(8)
                }
            }
            for (col in 0 until columns) {
                val idx = rowStart + col
                if (idx < total) {
                    val skin = skins[idx]
                    val active = skin == selected
                    val pal = ClockThemeEngine.palette(skin)
                    val pill = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        minimumHeight = dp(46)
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                        isClickable = true
                        isFocusable = true
                        background = rippleRounded(
                            if (active) COLOR_ACCENT else COLOR_SURFACE_PILL,
                            999f,
                            if (active) COLOR_ACCENT else COLOR_BORDER_SUBTLE,
                        )
                        setOnClickListener { onTap(skin) }
                    }
                    pill.addView(
                        ColorSwatchDotView(context, pal.bgTop, pal.accent),
                        LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(7) },
                    )
                    pill.addView(
                        TextView(context).apply {
                            text = clockSkinLabel(skin)
                            textSize = 13f
                            typeface = Typeface.create(
                                Typeface.DEFAULT,
                                if (active) Typeface.BOLD else Typeface.NORMAL,
                            )
                            setTextColor(if (active) COLOR_ON_ACCENT else COLOR_TEXT_SECONDARY_LIGHT)
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                    rowLayout.addView(
                        pill,
                        LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col < columns - 1) marginEnd = dp(8)
                        },
                    )
                } else {
                    rowLayout.addView(
                        View(context),
                        LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (col < columns - 1) marginEnd = dp(8)
                        },
                    )
                }
            }
            container.addView(rowLayout)
            rowStart += columns
        }
    }

    private fun addPillGrid(
        container: LinearLayout,
        items: List<Pair<String, Boolean>>,
        columns: Int = 4,
        onTap: (Int) -> Unit,
    ) {
        val total = items.size
        var rowStart = 0
        while (rowStart < total) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowStart + columns < total) bottomMargin = dp(8)
                }
            }
            for (col in 0 until columns) {
                val idx = rowStart + col
                if (idx < total) {
                    val (label, active) = items[idx]
                    val chip = pillButton(label, primary = active) { onTap(idx) }.apply {
                        textSize = 13f
                        minHeight = dp(46)
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                    }
                    rowLayout.addView(
                        chip,
                        LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col < columns - 1) marginEnd = dp(8)
                        },
                    )
                } else {
                    rowLayout.addView(
                        View(context),
                        LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (col < columns - 1) marginEnd = dp(8)
                        },
                    )
                }
            }
            container.addView(rowLayout)
            rowStart += columns
        }
    }

    private fun formatEnumDisplayName(raw: String): String =
        raw.split('_').joinToString(" ") { word ->
            if (word.equals("LCARS", ignoreCase = true)) {
                "LCARS"
            } else {
                word.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
            }
        }

    private fun saveAndNotify(updated: EchoMuseConfig) {
        EchoMuseRuntime.applyConfigChanges(context, updated)
        onConfigUpdated(updated)
    }

    private fun parseCsv(raw: String): List<String> =
        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun hairlineDivider(): View = View(context).apply {
        setBackgroundColor(COLOR_DIVIDER)
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
    }

    private fun addSectionKicker(heading: String, topPaddingDp: Int = 18) {
        contentBox.addView(
            TextView(context).apply {
                text = heading.uppercase(Locale.getDefault())
                textSize = 11.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.1f
                setTextColor(COLOR_ACCENT_MUTED)
                setPadding(0, dp(topPaddingDp), 0, dp(6))
            },
        )
    }

    private fun addSettingRow(labelText: String, subtitle: String? = null): LinearLayout {
        contentBox.addView(hairlineDivider())
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(10), 0, dp(10))
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(
            TextView(context).apply {
                text = labelText
                textSize = 15f
                setTextColor(COLOR_TEXT_PRIMARY)
            },
        )
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(
                TextView(context).apply {
                    text = subtitle
                    textSize = 12.5f
                    setTextColor(COLOR_TEXT_MUTED)
                    setPadding(0, dp(2), 0, 0)
                },
            )
        }
        row.addView(
            textCol,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) },
        )
        contentBox.addView(row)
        return row
    }

    private fun addToggleRow(
        labelText: String,
        initial: Boolean,
        subtitle: String? = null,
        onChange: (Boolean) -> Unit,
    ): PillSwitchView {
        val row = addSettingRow(labelText, subtitle)
        val sw = PillSwitchView(context).apply {
            isChecked = initial
            onCheckedChange = onChange
        }
        row.addView(sw)
        return sw
    }

    private fun inputField(hintText: String, initial: String, secret: Boolean = false): EditText =
        EditText(context).apply {
            hint = hintText
            setText(initial)
            textSize = 14f
            setTextColor(COLOR_TEXT_PRIMARY)
            setHintTextColor(0xFF6B7D9E.toInt())
            background = rounded(0xFF10182B.toInt(), 10f, COLOR_BORDER_SUBTLE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }

    private fun subtitleText(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13.5f
        setTextColor(COLOR_TEXT_MUTED)
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun stepperBtn(symbol: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = symbol
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY_LIGHT)
            gravity = Gravity.CENTER
            minWidth = dp(40)
            minHeight = dp(36)
            isClickable = true
            isFocusable = true
            background = rippleRounded(0x00000000, 999f, 0x00000000)
            setOnClickListener { onClick() }
        }

    private fun pillButton(text: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 13.5f
            typeface = Typeface.create(
                Typeface.DEFAULT,
                if (primary) Typeface.BOLD else Typeface.NORMAL,
            )
            gravity = Gravity.CENTER
            minHeight = dp(42)
            minWidth = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true
            isFocusable = true
            stylePill(this, primary)
            setOnClickListener { onClick() }
        }

    private fun stylePill(view: TextView?, primary: Boolean) {
        if (view == null) return
        view.setTextColor(if (primary) COLOR_ON_ACCENT else COLOR_TEXT_SECONDARY_LIGHT)
        view.background = rippleRounded(
            if (primary) COLOR_ACCENT else COLOR_SURFACE_PILL,
            999f,
            if (primary) COLOR_ACCENT else COLOR_BORDER_SUBTLE,
        )
    }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun rippleCircle(fill: Int, stroke: Int): Drawable =
        RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(dp(1), stroke)
            },
            null,
        )

    private fun spacer(dpWidth: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fill)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun localIpv4Address(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val COLOR_BG = 0xFF0B1120.toInt()
        private const val COLOR_TAB_ACTIVE = 0xFF1A253D.toInt()
        private const val COLOR_SURFACE_PILL = 0xFF141E33.toInt()
        private const val COLOR_BORDER_SUBTLE = 0xFF283652.toInt()
        private const val COLOR_DIVIDER = 0x2294A3B8.toInt()
        private const val COLOR_ACCENT = 0xFF58E4D3.toInt()
        private const val COLOR_ACCENT_MUTED = 0xD958E4D3.toInt()
        private const val COLOR_ON_ACCENT = 0xFF071318.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF1F5F9.toInt()
        private const val COLOR_TEXT_SECONDARY_LIGHT = 0xFFE2E8F0.toInt()
        private const val COLOR_TEXT_MUTED = 0xFF8B9BB8.toInt()
        private const val COLOR_DANGER = 0xFFF87171.toInt()
    }
}
