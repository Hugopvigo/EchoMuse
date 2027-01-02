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
    private var voiceTileView: EchoUiKit.ModeTileView? = null
    private var videoTileView: EchoUiKit.ModeTileView? = null
    private var micGainLabelView: TextView? = null
    private var callLimitLabelView: TextView? = null

    init {
        setBackgroundColor(EchoUiTokens.BG)
        isClickable = true
        isFocusable = true

        // Main split: left sidebar (with circular close button + title) + right scrollable card content
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        sidebar.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(10), dp(14))
        }
        val sidebarHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(4), dp(12))
        }
        val closeBtn = EchoUiKit.closeButton(context) { onClose() }
        sidebarHeader.addView(
            closeBtn,
            LinearLayout.LayoutParams(
                dp(EchoUiTokens.CLOSE_BTN_SIZE_DP),
                dp(EchoUiTokens.CLOSE_BTN_SIZE_DP),
            ).apply { marginEnd = dp(12) },
        )
        val title = TextView(context).apply {
            text = context.getString(R.string.settings_title)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(EchoUiTokens.TEXT_PRIMARY)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        sidebarHeader.addView(title, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        sidebar.addView(sidebarHeader, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        for (cat in SettingsCategory.values()) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(46)
                setPadding(dp(12), dp(10), dp(12), dp(10))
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
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) },
            )
            item.addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tabHolders[cat] = TabHolder(item, icon, label)
            sidebar.addView(
                item,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                },
            )
        }
        val sidebarScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(sidebar)
        }
        body.addView(sidebarScroll, LinearLayout.LayoutParams(dp(220), LayoutParams.MATCH_PARENT))

        contentBox.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(14), dp(18), dp(24))
        }
        contentScroll.apply {
            isVerticalScrollBarEnabled = false
            addView(contentBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        body.addView(contentScroll, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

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
                EchoUiKit.rippleRounded(context, EchoUiTokens.TAB_ACTIVE, EchoUiTokens.RADIUS_TAB, EchoUiTokens.BORDER)
            } else {
                EchoUiKit.rippleRounded(context, 0x00000000, EchoUiTokens.RADIUS_TAB, 0x00000000)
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
        voiceTileView = null
        videoTileView = null
        micGainLabelView = null
        callLimitLabelView = null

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

        // Card 1: Conversation & Wake word
        addCard(context.getString(R.string.settings_cat_muse_voice)) { card ->
            val wakeRow = addCardRow(card, context.getString(R.string.settings_row_wake_voice), showDivider = false)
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

            val chatRow = addCardRow(card, context.getString(R.string.settings_row_chat))
            val chatBtn = pillButton("${context.getString(R.string.chat_main)} ▾", primary = false) { onOpenChatPicker() }
            chatValueView = chatBtn
            chatRow.addView(chatBtn)

            val sensRow = addCardRow(card, context.getString(R.string.settings_row_calibrate_3s))
            val sensBtn = pillButton("${context.getString(R.string.settings_sensitivity_default)} ›", primary = false) { onOpenWakeTuning() }
            sensitivityValueView = sensBtn
            sensRow.addView(sensBtn)
        }

        // Card 2: Call mode (large squircle tiles) + Call layout + Call limit circular stepper + Silence
        addCard(context.getString(R.string.settings_row_call_mode)) { card ->
            val modeTilesRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val vTile = EchoUiKit.ModeTileView(
                context = context,
                iconRes = R.drawable.ic_mic,
                label = context.getString(R.string.settings_mode_voice),
                initialSelected = !latestState.videoCallEnabled,
            ) {
                if (latestState.videoCallEnabled) {
                    EchoMuseRuntime.toggleVideoCallMode()
                }
            }
            val vidTile = EchoUiKit.ModeTileView(
                context = context,
                iconRes = R.drawable.ic_display,
                label = context.getString(R.string.settings_mode_video),
                initialSelected = latestState.videoCallEnabled,
            ) {
                if (!latestState.videoCallEnabled) {
                    EchoMuseRuntime.toggleVideoCallMode()
                }
            }
            voiceTileView = vTile
            videoTileView = vidTile
            modeTilesRow.addView(
                vTile,
                LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) },
            )
            modeTilesRow.addView(
                vidTile,
                LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
            )
            card.addView(
                modeTilesRow,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                },
            )

            // Call layout: Classic vs Large Avatar
            val callViewRow = addCardRow(card, context.getString(R.string.settings_row_call_view))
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

            // Call time limit circular stepper (5 / 10 / 15 / 30 / 60 min; preserves custom values)
            val limitPresets = listOf(5, 10, 15, 30, 60)
            var currentLimitMin = cfg.callLimitMinutes.coerceIn(1, 60)
            val limitRow = addCardRow(card, context.getString(R.string.settings_row_call_limit))
            val limitLbl = TextView(context).apply {
                text = "$currentLimitMin min"
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(EchoUiTokens.ACCENT)
                gravity = Gravity.CENTER
                minWidth = dp(76)
            }
            callLimitLabelView = limitLbl
            val limitStepper = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    EchoUiKit.circleButton(context, "−") {
                        val next = limitPresets.lastOrNull { it < currentLimitMin } ?: limitPresets.first()
                        currentLimitMin = next
                        saveAndNotify(IntegrationSettings.load(context).copy(callLimitMinutes = next))
                        limitLbl.text = "$next min"
                    },
                    LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
                )
                addView(limitLbl, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                addView(
                    EchoUiKit.circleButton(context, "+") {
                        val next = limitPresets.firstOrNull { it > currentLimitMin } ?: limitPresets.last()
                        currentLimitMin = next
                        saveAndNotify(IntegrationSettings.load(context).copy(callLimitMinutes = next))
                        limitLbl.text = "$next min"
                    },
                    LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
                )
            }
            limitRow.addView(limitStepper)

            // Auto-hangup on silence unified segmented pill
            val silenceRow = addCardRow(card, context.getString(R.string.settings_row_silence_hangup))
            silenceRow.addView(
                SegmentedPillView(
                    context = context,
                    labels = listOf(
                        context.getString(R.string.settings_silence_fast),
                        context.getString(R.string.settings_silence_normal),
                        context.getString(R.string.settings_silence_relaxed),
                    ),
                    initialIndex = cfg.callSilencePreset.coerceIn(0, 2),
                ) { presetIdx ->
                    saveAndNotify(IntegrationSettings.load(context).copy(callSilencePreset = presetIdx))
                },
            )
        }

        // Card 3: Audio & Quick actions
        addCard { card ->
            val currentGain = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
            val gainRow = addCardRow(card, context.getString(R.string.settings_row_mic_preamp), showDivider = false)
            val gainLbl = TextView(context).apply {
                text = "+$currentGain dB"
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(EchoUiTokens.ACCENT)
                gravity = Gravity.CENTER
                minWidth = dp(70)
            }
            micGainLabelView = gainLbl
            val gainStepper = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    EchoUiKit.circleButton(context, "−") {
                        val c = IntegrationSettings.load(context)
                        val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) - 1).coerceIn(0, 15)
                        saveAndNotify(c.copy(micGainDb = g))
                        micGainLabelView?.text = "+$g dB"
                    },
                    LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
                )
                addView(gainLbl)
                addView(
                    EchoUiKit.circleButton(context, "+") {
                        val c = IntegrationSettings.load(context)
                        val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) + 1).coerceIn(0, 15)
                        saveAndNotify(c.copy(micGainDb = g))
                        micGainLabelView?.text = "+$g dB"
                    },
                    LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
                )
            }
            gainRow.addView(gainStepper)

            addCardToggleRow(card, context.getString(R.string.settings_toggle_quick_actions), cfg.quickActionsEnabled) { checked ->
                saveAndNotify(IntegrationSettings.load(context).copy(quickActionsEnabled = checked))
            }
            val phoneGateLabel = if (cfg.phoneGateName.isNotBlank()) {
                context.getString(R.string.settings_toggle_phone_gate_named, cfg.phoneGateName)
            } else {
                context.getString(R.string.settings_toggle_phone_gate)
            }
            addCardToggleRow(card, phoneGateLabel, cfg.phoneGateEnabled) { checked ->
                saveAndNotify(IntegrationSettings.load(context).copy(phoneGateEnabled = checked))
            }
        }

        // Card 4: Connection
        addCard(context.getString(R.string.settings_card_muse_link)) { card ->
            val pairRow = addCardRow(card, context.getString(R.string.settings_row_pairing), showDivider = false)
            val pairTxt = subtitleText("")
            pairStatusView = pairTxt
            pairRow.addView(pairTxt)
            pairRow.addView(spacer(10))
            pairRow.addView(pillButton(context.getString(R.string.settings_action_repair), primary = false) { onOpenRepair() })

            val tokRow = addCardRow(card, context.getString(R.string.settings_row_token))
            val tokTxt = subtitleText("")
            tokenStatusView = tokTxt
            tokRow.addView(tokTxt)
            tokRow.addView(spacer(10))
            tokRow.addView(pillButton(context.getString(R.string.settings_action_change), primary = false) { onOpenTokenDialog() })
        }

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
        voiceTileView?.setSelectedState(!st.videoCallEnabled)
        videoTileView?.setSelectedState(st.videoCallEnabled)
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

        // Live 2:1 clock mini-preview on top + Style/Palette segmented switcher inside a unified glass card
        addCard { card ->
            val previewRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(10))
            }

            val previewFrame = FrameLayout(context).apply {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, 14f * density)
                    }
                }
            }
            val previewClock = StandbyClockView(context)
            val previewBorder = View(context).apply {
                background = EchoUiKit.rounded(context, 0x00000000, 14f, EchoUiTokens.BORDER)
            }
            previewFrame.addView(previewClock, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            previewFrame.addView(previewBorder, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            val previewSummary = TextView(context).apply {
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(EchoUiTokens.TEXT_PRIMARY)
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
                setPadding(0, dp(10), 0, dp(2))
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
                    setTextColor(EchoUiTokens.ACCENT_MUTED)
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
            card.addView(previewRow)
            card.addView(hairlineDivider())
            card.addView(pickerGridContainer)

            updateLivePreview()
            renderPickerGrid()

            // Clock background: Normal vs Dynamic (time of day + weather)
            val bgRow = addCardRow(card, context.getString(R.string.settings_row_clock_bg))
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
            addCardToggleRow(card, context.getString(R.string.settings_toggle_standby_mini_player), cfg.standbyMiniPlayerEnabled) { checked ->
                saveAndNotify(IntegrationSettings.load(context).copy(standbyMiniPlayerEnabled = checked))
            }
            addCardToggleRow(card, context.getString(R.string.settings_toggle_analog_sweep), cfg.analogSweepSeconds) { checked ->
                saveAndNotify(IntegrationSettings.load(context).copy(analogSweepSeconds = checked))
            }
        }

        // Standby swipe rotation selector (all new clocks auto-included unless disabled)
        addCard(context.getString(R.string.settings_card_clock_rotation)) { card ->
            val allStyles = ClockStyle.values().toList()
            val disabledSet = cfg.disabledClockStyles.toMutableSet()
            val rotSummary = subtitleText("")
            val rotHeaderRow = addCardRow(card, context.getString(R.string.settings_card_clock_rotation), showDivider = false)
            rotHeaderRow.addView(rotSummary)
            rotHeaderRow.addView(spacer(10))
            val rotGridContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(2))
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
            card.addView(rotGridContainer)
            renderRotationGrid()
        }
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
                    EchoUiKit.pillButton(
                        context,
                        context.getString(R.string.drawer_alarms_delete),
                        style = EchoPillStyle.DANGER,
                    ) {
                        AlarmScheduler.delete(context, alarm.id)
                        rebuildContent()
                    },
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
                EchoUiKit.pillButton(
                    context,
                    context.getString(R.string.settings_owner_pin_clear_btn),
                    style = EchoPillStyle.DANGER,
                ) {
                    OwnerPin.clearPin(context)
                    Toast.makeText(context, R.string.settings_owner_pin_cleared, Toast.LENGTH_SHORT).show()
                    rebuildContent()
                },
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
                EchoUiKit.circleButton(context, "−") {
                    selectedHour = (selectedHour + 23) % 24
                    AppUpdater.setAutoHour(selectedHour)
                    hourLabel.text = String.format(java.util.Locale.US, "%02d:00", selectedHour)
                },
                LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
            )
            addView(hourLabel)
            addView(
                EchoUiKit.circleButton(context, "+") {
                    selectedHour = (selectedHour + 1) % 24
                    AppUpdater.setAutoHour(selectedHour)
                    hourLabel.text = String.format(java.util.Locale.US, "%02d:00", selectedHour)
                },
                LinearLayout.LayoutParams(dp(EchoUiTokens.STEPPER_BTN_SIZE_DP), dp(EchoUiTokens.STEPPER_BTN_SIZE_DP)),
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

    private fun hairlineDivider(): View = EchoUiKit.hairlineDivider(context)

    private fun addCard(title: String? = null, block: (LinearLayout) -> Unit) {
        val card = EchoUiKit.glassCard(context, paddingHDp = 16, paddingVDp = 14)
        if (!title.isNullOrBlank()) {
            card.addView(
                TextView(context).apply {
                    text = title.uppercase(Locale.getDefault())
                    textSize = 11.5f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    letterSpacing = 0.1f
                    setTextColor(EchoUiTokens.ACCENT_MUTED)
                    setPadding(0, 0, 0, dp(8))
                },
            )
        }
        block(card)
        contentBox.addView(
            card,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            },
        )
    }

    private fun addCardRow(
        card: LinearLayout,
        labelText: String,
        subtitle: String? = null,
        showDivider: Boolean = true,
    ): LinearLayout {
        if (showDivider) card.addView(hairlineDivider())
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
                setTextColor(EchoUiTokens.TEXT_PRIMARY)
            },
        )
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(
                TextView(context).apply {
                    text = subtitle
                    textSize = 12.5f
                    setTextColor(EchoUiTokens.TEXT_MUTED)
                    setPadding(0, dp(2), 0, 0)
                },
            )
        }
        row.addView(
            textCol,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) },
        )
        card.addView(row)
        return row
    }

    private fun addCardToggleRow(
        card: LinearLayout,
        labelText: String,
        initial: Boolean,
        subtitle: String? = null,
        showDivider: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): PillSwitchView {
        val row = addCardRow(card, labelText, subtitle, showDivider)
        val sw = PillSwitchView(context).apply {
            isChecked = initial
            onCheckedChange = onChange
        }
        row.addView(sw)
        return sw
    }

    private fun addSectionKicker(heading: String, topPaddingDp: Int = 18) {
        contentBox.addView(
            TextView(context).apply {
                text = heading.uppercase(Locale.getDefault())
                textSize = 11.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.1f
                setTextColor(EchoUiTokens.ACCENT_MUTED)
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
                setTextColor(EchoUiTokens.TEXT_PRIMARY)
            },
        )
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(
                TextView(context).apply {
                    text = subtitle
                    textSize = 12.5f
                    setTextColor(EchoUiTokens.TEXT_MUTED)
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
        EchoUiKit.inputField(context, hintText, initial, secret).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }

    private fun subtitleText(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13.5f
        setTextColor(EchoUiTokens.TEXT_MUTED)
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun pillButton(text: String, primary: Boolean, onClick: () -> Unit): TextView =
        EchoUiKit.pillButton(
            context = context,
            label = text,
            style = if (primary) EchoPillStyle.PRIMARY else EchoPillStyle.SECONDARY,
            minHeightDp = EchoUiTokens.TOUCH_MIN_HEIGHT_DP,
            textSizeSp = 13.5f,
            onClick = onClick,
        )

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        EchoUiKit.rippleRounded(context, fill, radiusDp, stroke)

    private fun spacer(dpWidth: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        EchoUiKit.rounded(context, fill, radiusDp, stroke)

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
        private const val COLOR_BG = EchoUiTokens.BG
        private const val COLOR_TAB_ACTIVE = EchoUiTokens.TAB_ACTIVE
        private const val COLOR_SURFACE_PILL = EchoUiTokens.SURFACE_PILL
        private const val COLOR_BORDER_SUBTLE = EchoUiTokens.BORDER
        private const val COLOR_DIVIDER = EchoUiTokens.DIVIDER
        private const val COLOR_ACCENT = EchoUiTokens.ACCENT
        private const val COLOR_ACCENT_MUTED = EchoUiTokens.ACCENT_MUTED
        private const val COLOR_ON_ACCENT = EchoUiTokens.ON_ACCENT
        private const val COLOR_TEXT_PRIMARY = EchoUiTokens.TEXT_PRIMARY
        private const val COLOR_TEXT_SECONDARY_LIGHT = EchoUiTokens.TEXT_SECONDARY
        private const val COLOR_TEXT_MUTED = EchoUiTokens.TEXT_MUTED
        private const val COLOR_DANGER = EchoUiTokens.DANGER_TEXT
    }
}
