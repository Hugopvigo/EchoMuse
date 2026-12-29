package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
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
import io.echomuse.app.service.ChatTargets
import io.echomuse.app.service.EchoMuseRuntime
import io.echomuse.app.service.EchoMuseUiState
import io.echomuse.app.service.OwnerPin
import io.echomuse.app.service.WakeTest
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

enum class SettingsCategory(val titleRes: Int) {
    MUSE_VOICE(R.string.settings_cat_muse_voice),
    DISPLAY(R.string.settings_cat_display),
    HOME_ASSISTANT(R.string.settings_cat_ha),
    ALARMS(R.string.settings_cat_alarms),
    SYSTEM(R.string.settings_cat_system),
}

/**
 * Full-screen responsive TECHO5-style Settings panel using density-independent dp/sp units
 * so it scales cleanly from Echo Show 5 (960x480, 160dpi) to phones/tablets (2400x1080, 440dpi).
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

    private val sidebar = LinearLayout(context)
    private val contentScroll = ScrollView(context)
    private val contentBox = LinearLayout(context)
    private val tabButtons = LinkedHashMap<SettingsCategory, TextView>()

    private var activeCategory = SettingsCategory.MUSE_VOICE
    private var latestState = EchoMuseUiState()
    private var latestAlarms: List<Alarm> = emptyList()

    // Cached dynamic labels for Muse & Voice tab so live state updates don't rebuild EditTexts
    private var chatValueView: TextView? = null
    private var wakeSwitchView: Switch? = null
    private var sensitivityValueView: TextView? = null
    private var pairStatusView: TextView? = null
    private var tokenStatusView: TextView? = null
    private var voiceBtnView: TextView? = null
    private var videoBtnView: TextView? = null
    private var micGainLabelView: TextView? = null

    init {
        setBackgroundColor(0xFF0B1120.toInt())
        isClickable = true
        isFocusable = true

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Top header bar
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setBackgroundColor(0xFF11192C.toInt())
        }
        val title = TextView(context).apply {
            text = context.getString(R.string.settings_sheet_title)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF4F7FC.toInt())
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = chipButton(context.getString(R.string.settings_sheet_close), active = false) { onClose() }
        header.addView(closeBtn)
        outer.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Main split: left sidebar + right scrollable content
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        sidebar.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F1627.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        for (cat in SettingsCategory.values()) {
            val btn = TextView(context).apply {
                text = context.getString(cat.titleRes)
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener { selectCategory(cat) }
            }
            tabButtons[cat] = btn
            sidebar.addView(
                btn,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                },
            )
        }
        val sidebarScroll = ScrollView(context).apply { addView(sidebar) }
        body.addView(sidebarScroll, LinearLayout.LayoutParams(dp(188), LayoutParams.MATCH_PARENT))

        contentBox.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        contentScroll.addView(contentBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        body.addView(contentScroll, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        outer.addView(body, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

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
        for ((cat, btn) in tabButtons) {
            val selected = cat == category
            btn.setTextColor(if (selected) 0xFF081217.toInt() else 0xFFCBD5E1.toInt())
            btn.background = rounded(
                if (selected) 0xFF58E4D3.toInt() else 0xFF182238.toInt(),
                12f,
                if (selected) 0xFF58E4D3.toInt() else 0xFF283552.toInt(),
            )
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
        voiceBtnView = null
        videoBtnView = null
        micGainLabelView = null

        when (activeCategory) {
            SettingsCategory.MUSE_VOICE -> buildMuseVoiceTab()
            SettingsCategory.DISPLAY -> buildDisplayTab()
            SettingsCategory.HOME_ASSISTANT -> buildHomeAssistantTab()
            SettingsCategory.ALARMS -> buildAlarmsTab()
            SettingsCategory.SYSTEM -> buildSystemTab()
        }
        contentScroll.scrollTo(0, 0)
    }

    private fun buildMuseVoiceTab() {
        val cfg = IntegrationSettings.load(context)

        // Conversation card
        val convCard = card(context.getString(R.string.settings_group_chat))
        val chatRow = row(context.getString(R.string.settings_row_chat))
        val chatBtn = chipButton("${context.getString(R.string.chat_main)} ▾", active = false) { onOpenChatPicker() }
        chatValueView = chatBtn
        chatRow.addView(chatBtn)
        convCard.addView(chatRow)

        val modeRow = row(context.getString(R.string.settings_row_call_mode))
        val voiceBtn = chipButton(context.getString(R.string.settings_mode_voice), active = !latestState.videoCallEnabled) {
            if (latestState.videoCallEnabled) EchoMuseRuntime.toggleVideoCallMode()
        }
        val videoBtn = chipButton(context.getString(R.string.settings_mode_video), active = latestState.videoCallEnabled) {
            if (!latestState.videoCallEnabled) EchoMuseRuntime.toggleVideoCallMode()
        }
        voiceBtnView = voiceBtn
        videoBtnView = videoBtn
        modeRow.addView(voiceBtn)
        modeRow.addView(spacer(8))
        modeRow.addView(videoBtn)
        convCard.addView(modeRow)
        contentBox.addView(convCard)

        // Hey Muse & Mic Preamp card
        val wakeCard = card(context.getString(R.string.settings_card_wake_mic))
        val wakeRow = row(context.getString(R.string.settings_row_wake_voice))
        val sw = Switch(context).apply {
            isChecked = latestState.wakeWordEnabled
            setOnCheckedChangeListener { _, checked ->
                if (checked != latestState.wakeWordEnabled) {
                    EchoMuseRuntime.setWakeWordEnabled(checked)
                }
            }
        }
        wakeSwitchView = sw
        wakeRow.addView(sw)
        wakeCard.addView(wakeRow)

        val sensRow = row(context.getString(R.string.settings_row_calibrate_3s))
        val sensBtn = chipButton("${context.getString(R.string.settings_sensitivity_default)} ›", active = true) { onOpenWakeTuning() }
        sensitivityValueView = sensBtn
        sensRow.addView(sensBtn)
        wakeCard.addView(sensRow)

        val currentGain = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        val gainRow = row(context.getString(R.string.settings_row_mic_preamp))
        val minusBtn = chipButton("−", active = false) {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) - 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        val gainLbl = TextView(context).apply {
            text = "+$currentGain dB"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF58E4D3.toInt())
            setPadding(dp(12), 0, dp(12), 0)
        }
        micGainLabelView = gainLbl
        val plusBtn = chipButton("+", active = false) {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) + 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        gainRow.addView(minusBtn)
        gainRow.addView(gainLbl)
        gainRow.addView(plusBtn)
        wakeCard.addView(gainRow)

        wakeCard.addView(toggleRow(context.getString(R.string.settings_toggle_quick_actions), cfg.quickActionsEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(quickActionsEnabled = checked))
        })

        val silenceRow = row(context.getString(R.string.settings_row_silence_hangup))
        val silenceOptions = listOf(
            0 to context.getString(R.string.settings_silence_fast),
            1 to context.getString(R.string.settings_silence_normal),
            2 to context.getString(R.string.settings_silence_relaxed),
        )
        for ((presetIdx, label) in silenceOptions) {
            silenceRow.addView(
                chipButton(label, active = cfg.callSilencePreset == presetIdx) {
                    saveAndNotify(IntegrationSettings.load(context).copy(callSilencePreset = presetIdx))
                    rebuildContent()
                },
            )
            if (presetIdx < silenceOptions.lastIndex) silenceRow.addView(spacer(6))
        }
        wakeCard.addView(silenceRow)
        val phoneGateLabel = if (cfg.phoneGateName.isNotBlank()) {
            context.getString(R.string.settings_toggle_phone_gate_named, cfg.phoneGateName)
        } else {
            context.getString(R.string.settings_toggle_phone_gate)
        }
        wakeCard.addView(toggleRow(phoneGateLabel, cfg.phoneGateEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(phoneGateEnabled = checked))
        })
        contentBox.addView(wakeCard)

        // Connection card
        val connCard = card(context.getString(R.string.settings_card_muse_link))
        val pairRow = row(context.getString(R.string.settings_row_pairing))
        val pairTxt = subtitleText("")
        pairStatusView = pairTxt
        pairRow.addView(pairTxt)
        pairRow.addView(spacer(10))
        pairRow.addView(chipButton(context.getString(R.string.settings_action_repair), active = false) { onOpenRepair() })
        connCard.addView(pairRow)

        val tokRow = row(context.getString(R.string.settings_row_token))
        val tokTxt = subtitleText("")
        tokenStatusView = tokTxt
        tokRow.addView(tokTxt)
        tokRow.addView(spacer(10))
        tokRow.addView(chipButton(context.getString(R.string.settings_action_change), active = false) { onOpenTokenDialog() })
        connCard.addView(tokRow)
        contentBox.addView(connCard)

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
            if (sw.isChecked != st.wakeWordEnabled) sw.isChecked = st.wakeWordEnabled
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
        styleChip(voiceBtnView, !st.videoCallEnabled)
        styleChip(videoBtnView, st.videoCallEnabled)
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

    private fun buildDisplayTab() {
        val cfg = IntegrationSettings.load(context)
        val currentStyle = runCatching { ClockStyle.valueOf(cfg.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        val currentSkin = runCatching { ClockSkin.valueOf(cfg.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)
        val currentLang = AppLocale.normalize(cfg.appLanguage)

        val langCard = card(context.getString(R.string.settings_card_language))
        val langRow = flowRow()
        val langOptions = listOf(
            AppLocale.SYSTEM to context.getString(R.string.settings_lang_system),
            AppLocale.SPANISH to context.getString(R.string.settings_lang_es),
            AppLocale.ENGLISH to context.getString(R.string.settings_lang_en),
        )
        for ((code, label) in langOptions) {
            langRow.addView(
                chipButton(label, active = currentLang == code) {
                    if (currentLang != code) {
                        saveAndNotify(IntegrationSettings.load(context).copy(appLanguage = code))
                        onLanguageChanged()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = dp(10) }
                },
            )
        }
        langCard.addView(langRow)
        contentBox.addView(langCard)

        val styleCard = card(context.getString(R.string.settings_card_clock_style))
        val styles = ClockStyle.values().toList()
        addChipGrid(
            container = styleCard,
            items = styles.map { clockStyleLabel(it) to (it == currentStyle) },
            columns = 4,
        ) { index ->
            saveAndNotify(IntegrationSettings.load(context).copy(clockStyle = styles[index].name))
            rebuildContent()
        }
        contentBox.addView(styleCard)

        val skinCard = card(context.getString(R.string.settings_card_clock_skin))
        val skins = ClockSkin.values().toList()
        addChipGrid(
            container = skinCard,
            items = skins.map { clockSkinLabel(it) to (it == currentSkin) },
            columns = 4,
        ) { index ->
            saveAndNotify(IntegrationSettings.load(context).copy(clockSkin = skins[index].name))
            rebuildContent()
        }
        contentBox.addView(skinCard)

        val optCard = card(context.getString(R.string.settings_card_screen_behavior))
        optCard.addView(toggleRow(context.getString(R.string.settings_toggle_tap_anywhere), cfg.tapAnywhereToTalk) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(tapAnywhereToTalk = checked))
        })
        optCard.addView(toggleRow(context.getString(R.string.settings_toggle_analog_sweep), cfg.analogSweepSeconds) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(analogSweepSeconds = checked))
        })
        optCard.addView(toggleRow(context.getString(R.string.settings_toggle_manual_night), latestState.nightDimEnabled) { checked ->
            if (checked != EchoMuseRuntime.state.value.nightDimEnabled) {
                EchoMuseRuntime.toggleNightDim()
            }
        })
        optCard.addView(toggleRow(context.getString(R.string.settings_toggle_auto_night), cfg.autoNightLight) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(autoNightLight = checked))
        })
        optCard.addView(toggleRow(context.getString(R.string.settings_toggle_kiosk), cfg.kioskLauncherEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(kioskLauncherEnabled = checked))
        })
        contentBox.addView(optCard)

        val weatherCard = card(context.getString(R.string.settings_card_weather_location))
        weatherCard.addView(toggleRow(context.getString(R.string.settings_toggle_weather_ha_loc), cfg.weatherUseHaLocation) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(weatherUseHaLocation = checked))
        })
        val currentCityView = subtitleText(
            context.getString(
                R.string.settings_weather_current_city,
                cfg.weatherCityName,
                cfg.weatherLat,
                cfg.weatherLon,
            ),
        ).apply { setPadding(0, dp(4), 0, dp(8)) }
        weatherCard.addView(currentCityView)

        val searchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cityInput = inputField(context.getString(R.string.settings_weather_search_hint), "").apply {
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        val resultsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val searchBtn = chipButton(context.getString(R.string.settings_weather_search_btn), active = true) {
            val query = cityInput.text.toString().trim()
            if (query.length < 2) return@chipButton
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
                            chipButton(label, active = false) {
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
                                ).apply { bottomMargin = dp(6) }
                            },
                        )
                    }
                }
            }
        }
        searchRow.addView(cityInput)
        searchRow.addView(searchBtn)
        weatherCard.addView(searchRow)
        weatherCard.addView(resultsBox)
        contentBox.addView(weatherCard)
    }

    private fun buildHomeAssistantTab() {
        val cfg = IntegrationSettings.load(context)
        val haCard = card(context.getString(R.string.settings_card_ha_native))

        val urlInput = inputField(context.getString(R.string.settings_ha_hint_url), cfg.haUrl)
        val tokenInput = inputField(context.getString(R.string.settings_ha_hint_token), cfg.haToken, secret = true)
        val weatherInput = inputField(context.getString(R.string.settings_ha_hint_weather), cfg.haWeatherEntity)
        val mediaInput = inputField(context.getString(R.string.settings_ha_hint_media), cfg.haMediaEntity)
        val quickInput = inputField(context.getString(R.string.settings_ha_hint_quick), cfg.haQuickEntities.joinToString(","))
        val watchedInput = inputField(context.getString(R.string.settings_ha_hint_watched), cfg.haWatchedEntities.joinToString(","))

        haCard.addView(urlInput)
        haCard.addView(tokenInput)
        haCard.addView(weatherInput)
        haCard.addView(mediaInput)
        haCard.addView(quickInput)
        haCard.addView(watchedInput)

        var actionsEnabled = cfg.haActionsEnabled
        var eventsEnabled = cfg.haEventsEnabled
        haCard.addView(toggleRow(context.getString(R.string.settings_ha_toggle_actions), actionsEnabled) { actionsEnabled = it })
        haCard.addView(toggleRow(context.getString(R.string.settings_ha_toggle_events), eventsEnabled) { eventsEnabled = it })

        val statusOut = subtitleText(
            if (EchoMuseRuntime.haClient?.connectedFlow?.value == true) {
                context.getString(R.string.settings_ha_ws_connected)
            } else {
                context.getString(R.string.settings_ha_not_tested)
            },
        ).apply { setPadding(0, dp(6), 0, dp(10)) }
        haCard.addView(statusOut)

        val actionsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actionsRow.addView(
            chipButton(context.getString(R.string.settings_ha_save), active = true) {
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
                statusOut.text = context.getString(R.string.settings_ha_saved_reconnecting)
                Toast.makeText(context, R.string.settings_ha_saved_toast, Toast.LENGTH_SHORT).show()
            },
        )
        actionsRow.addView(spacer(12))
        actionsRow.addView(
            chipButton(context.getString(R.string.settings_ha_test), active = false) {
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
                statusOut.text = context.getString(R.string.settings_ha_testing)
                uiScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { EchoMuseRuntime.haClient?.status() }
                    }
                    statusOut.text = result.fold(
                        onSuccess = { json ->
                            context.getString(
                                R.string.settings_ha_test_ok,
                                json?.optString("message").orEmpty().ifEmpty { "API OK" },
                            )
                        },
                        onFailure = { err ->
                            context.getString(
                                R.string.settings_ha_test_err,
                                err.message ?: err.javaClass.simpleName,
                            )
                        },
                    )
                }
            },
        )
        haCard.addView(actionsRow)
        contentBox.addView(haCard)
    }

    private fun buildAlarmsTab() {
        val cfg = IntegrationSettings.load(context)
        val callCard = card(context.getString(R.string.settings_card_calls_tests))
        callCard.addView(toggleRow(context.getString(R.string.settings_toggle_allow_calls), cfg.allowMuseCalls) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(allowMuseCalls = checked))
        })
        callCard.addView(toggleRow(context.getString(R.string.settings_toggle_morning_briefing), cfg.morningBriefingEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(morningBriefingEnabled = checked))
        })

        val testRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        testRow.addView(
            chipButton(context.getString(R.string.drawer_alarms_add), active = true) {
                showAddAlarmDialog()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton(context.getString(R.string.settings_btn_timer_5m), active = false) {
                AlarmScheduler.setTimer(context, 300, context.getString(R.string.settings_timer_5m_label))
                Toast.makeText(context, R.string.settings_timer_5m_toast, Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton(context.getString(R.string.settings_btn_timer_10s), active = false) {
                AlarmScheduler.setTimer(context, 10, context.getString(R.string.settings_timer_10s_label))
                Toast.makeText(context, R.string.settings_timer_10s_toast, Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton(context.getString(R.string.settings_btn_test_ring), active = false) {
                onClose()
                runCatching {
                    io.echomuse.app.calls.IncomingCallController.request(
                        context,
                        context.getString(R.string.settings_test_ring_reason),
                        false,
                    )
                }
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton(context.getString(R.string.settings_btn_test_briefing), active = false) {
                onClose()
                EchoMuseRuntime.showMorningBriefingCard()
            },
        )
        callCard.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(testRow)
        })
        contentBox.addView(callCard)

        val listCard = card(context.getString(R.string.settings_card_scheduled_alarms, latestAlarms.size))
        if (latestAlarms.isEmpty()) {
            listCard.addView(subtitleText(context.getString(R.string.settings_alarms_empty_hint)))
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
                val r = row("$timeStr  ${alarm.label}")
                val enableSwitch = Switch(context).apply {
                    isChecked = alarm.enabled
                    setOnCheckedChangeListener { _, checked ->
                        AlarmScheduler.setEnabled(context, alarm.id, checked)
                    }
                }
                r.addView(enableSwitch)
                r.addView(spacer(10))
                r.addView(chipButton(context.getString(R.string.drawer_alarms_delete), active = false) {
                    AlarmScheduler.delete(context, alarm.id)
                    rebuildContent()
                })
                listCard.addView(r)
            }
        }
        contentBox.addView(listCard)
    }

    private fun buildSystemTab() {
        val cfg = IntegrationSettings.load(context)
        val ip = localIpv4Address() ?: context.getString(R.string.settings_meters_ip_placeholder)

        // Web Companion (:8181) card
        val companionCard = card(context.getString(R.string.settings_card_web_companion))
        val activePin = onActiveCompanionPin()?.takeIf { it.isNotBlank() }
        if (activePin != null) {
            companionCard.addView(subtitleText(context.getString(R.string.settings_web_companion_url, ip)))
            companionCard.addView(
                TextView(context).apply {
                    text = context.getString(R.string.settings_web_companion_pin_label)
                    textSize = 13f
                    setTextColor(0xFFA7B7D6.toInt())
                    setPadding(0, dp(6), 0, dp(2))
                },
            )
            companionCard.addView(
                TextView(context).apply {
                    text = activePin
                    textSize = 28f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    letterSpacing = 0.2f
                    setTextColor(0xFF58E4D3.toInt())
                    setPadding(0, dp(2), 0, dp(10))
                },
            )
            companionCard.addView(
                chipButton(context.getString(R.string.settings_web_companion_close), active = false) {
                    onCloseWebCompanion()
                    rebuildContent()
                },
            )
        } else {
            companionCard.addView(
                subtitleText(context.getString(R.string.settings_web_companion_desc)).apply {
                    setPadding(0, 0, 0, dp(10))
                },
            )
            companionCard.addView(
                chipButton(context.getString(R.string.settings_web_companion_open), active = true) {
                    val pin = onOpenWebCompanion()
                    if (pin.isNullOrBlank()) {
                        Toast.makeText(context, R.string.settings_web_companion_unavailable, Toast.LENGTH_SHORT).show()
                    } else {
                        rebuildContent()
                    }
                },
            )
        }
        contentBox.addView(companionCard)

        // Owner PIN card
        val pinCard = card(context.getString(R.string.settings_card_owner_pin))
        val pinSet = OwnerPin.isSet(context)
        val pinRow = row(
            context.getString(
                if (pinSet) R.string.settings_owner_pin_status_set else R.string.settings_owner_pin_status_unset,
            ),
        )
        pinRow.addView(
            chipButton(
                context.getString(
                    if (pinSet) R.string.settings_owner_pin_change_btn else R.string.settings_owner_pin_set_btn,
                ),
                active = !pinSet,
            ) {
                showOwnerPinDialog()
            },
        )
        if (pinSet) {
            pinRow.addView(spacer(10))
            pinRow.addView(
                chipButton(context.getString(R.string.settings_owner_pin_clear_btn), active = false) {
                    OwnerPin.clearPin(context)
                    Toast.makeText(context, R.string.settings_owner_pin_cleared, Toast.LENGTH_SHORT).show()
                    rebuildContent()
                },
            )
        }
        pinCard.addView(pinRow)
        contentBox.addView(pinCard)

        val metersCard = card(context.getString(R.string.settings_card_meters))
        metersCard.addView(subtitleText(context.getString(R.string.settings_meters_endpoint, ip)))
        val keyInput = inputField(context.getString(R.string.settings_meters_key_hint), cfg.metersKey, secret = true)
        metersCard.addView(keyInput)
        val metersBtns = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        metersBtns.addView(
            chipButton(context.getString(R.string.settings_meters_save), active = true) {
                saveAndNotify(IntegrationSettings.load(context).copy(metersKey = keyInput.text.toString().trim()))
                Toast.makeText(context, R.string.settings_meters_saved_toast, Toast.LENGTH_SHORT).show()
            },
        )
        metersBtns.addView(spacer(12))
        metersBtns.addView(
            chipButton(context.getString(R.string.settings_meters_load_demo), active = false) {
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
        metersCard.addView(metersBtns)
        contentBox.addView(metersCard)

        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val infoCard = card(context.getString(R.string.settings_card_diagnostics))
        infoCard.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_model,
                    android.os.Build.MANUFACTURER,
                    android.os.Build.MODEL,
                    android.os.Build.DEVICE,
                ),
            ),
        )
        infoCard.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_android,
                    android.os.Build.VERSION.RELEASE,
                    android.os.Build.VERSION.SDK_INT,
                ),
            ),
        )
        infoCard.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_sdk,
                    BuildConfig.MUSE_GADGET_SDK_VERSION,
                    usedMb,
                ),
            ),
        )
        infoCard.addView(
            subtitleText(
                context.getString(
                    R.string.settings_diag_node,
                    latestState.nodeId,
                    latestState.bleName,
                ),
            ),
        )
        contentBox.addView(infoCard)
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

    private fun addChipGrid(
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
                    val chip = chipButton(label, active = active) { onTap(idx) }.apply {
                        textSize = 13f
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(8), dp(10), dp(8), dp(10))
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

    private fun card(heading: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0xFF141D31.toInt(), 16f, 0xFF263452.toInt())
        setPadding(dp(18), dp(14), dp(18), dp(14))
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        }
        addView(
            TextView(context).apply {
                text = heading
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFF58E4D3.toInt())
                setPadding(0, 0, 0, dp(10))
            },
        )
    }

    private fun row(labelText: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        addView(
            TextView(context).apply {
                text = labelText
                textSize = 15f
                setTextColor(0xFFF1F5F9.toInt())
            },
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) },
        )
    }

    private fun toggleRow(labelText: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
        row(labelText).apply {
            addView(
                Switch(context).apply {
                    isChecked = initial
                    setOnCheckedChangeListener { _, checked -> onChange(checked) }
                },
            )
        }

    private fun inputField(hintText: String, initial: String, secret: Boolean = false): EditText =
        EditText(context).apply {
            hint = hintText
            setText(initial)
            textSize = 14f
            setTextColor(0xFFF8FAFC.toInt())
            setHintTextColor(0xFF7B8AA8.toInt())
            background = rounded(0xFF0C1222.toInt(), 10f, 0xFF2D3C5C.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

    private fun subtitleText(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(0xFFA7B7D6.toInt())
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun flowRow(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    private fun chipButton(text: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            isFocusable = true
            styleChip(this, active)
            setOnClickListener { onClick() }
        }

    private fun styleChip(view: TextView?, active: Boolean) {
        if (view == null) return
        view.setTextColor(if (active) 0xFF071318.toInt() else 0xFFE2E8F0.toInt())
        view.background = rippleRounded(
            if (active) 0xFF58E4D3.toInt() else 0xFF1F2B44.toInt(),
            12f,
            if (active) 0xFF58E4D3.toInt() else 0xFF3A4B6E.toInt(),
        )
    }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun spacer(dpWidth: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fill)
        setStroke(dp(1), stroke)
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
}
