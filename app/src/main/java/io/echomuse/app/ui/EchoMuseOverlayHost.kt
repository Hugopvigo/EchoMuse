package io.echomuse.app.ui

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.text.InputType
import android.text.format.DateUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.echomuse.app.R
import io.echomuse.app.alarms.AlarmRinger
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.alarms.AlarmTimes
import io.echomuse.app.audio.MicPreampProcessor
import io.echomuse.app.audio.RadioStreamPlayer
import io.echomuse.app.calls.IncomingCallController
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.IntegrationSettings
import io.echomuse.app.service.CallPhase
import io.echomuse.app.service.EchoMuseRuntime
import io.echomuse.app.service.EchoMuseUiState
import io.echomuse.app.service.ScreenStage
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ForecastDayUi
import io.echomuse.app.ui.clocks.MeterRow
import io.echomuse.app.ui.clocks.MetersBoard
import io.echomuse.app.ui.clocks.StandbyClockData
import io.echomuse.app.ui.clocks.StandbyClockView
import io.echomuse.app.ui.clocks.UsageMetersView
import io.echomuse.app.ui.panels.AlarmRingView
import io.echomuse.app.ui.panels.IncomingCallView
import io.echomuse.app.ui.panels.InteractiveCardView
import io.echomuse.app.ui.panels.LastCardStore
import io.echomuse.app.ui.panels.NowPlayingUi
import io.echomuse.app.ui.panels.NowPlayingView
import io.echomuse.app.ui.panels.QuickAlarmItem
import io.echomuse.app.ui.panels.QuickDrawerView
import io.echomuse.app.ui.panels.QuickHaEntity
import io.echomuse.app.ui.panels.QuickRadioStation
import io.echomuse.app.ui.panels.SettingsCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Hosts the TECHO5 / Hey-Muse Standby clock faces, Usage Meters, Now Playing panel,
 * Quick Drawer (Home Assistant / Radio / Alarms), Interactive Cards, and full-screen
 * Alarm Ring & Incoming Muse Call overlays cleanly layered on top of MainActivity.
 */
internal class EchoMuseOverlayHost(
    private val context: Context,
    private val uiScope: CoroutineScope,
    root: FrameLayout,
    private val onOpenSettings: (SettingsCategory) -> Unit,
) {
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val secFormatter = DateTimeFormatter.ofPattern("ss", Locale.ROOT)

    private val standbyLayer = FrameLayout(context).apply {
        setBackgroundColor(0xFF000000.toInt())
        visibility = View.GONE
    }
    private val clockView = StandbyClockView(context)
    private val metersView = UsageMetersView(context).apply { visibility = View.GONE }
    private val nowPlayingView = NowPlayingView(context).apply { visibility = View.GONE }
    private val cardView = InteractiveCardView(context).apply { visibility = View.GONE }
    private val focusPanelView = io.echomuse.app.ui.panels.FocusPanelView(context).apply { visibility = View.GONE }
    private val quickDrawer = QuickDrawerView(context).apply { visibility = View.GONE }
    private val alarmRingView = AlarmRingView(context).apply { visibility = View.GONE }
    private val incomingCallView = IncomingCallView(context).apply { visibility = View.GONE }

    private var currentStyle: ClockStyle = ClockStyle.DASHBOARD
    private var currentSkin: ClockSkin = ClockSkin.OBSIDIAN
    private var showingNowPlaying = false
    private var lastState: EchoMuseUiState = EchoMuseUiState()
    private var lastInteractionElapsedMs: Long = android.os.SystemClock.elapsedRealtime()
    private var lastBurnInMinute: Long = -1L
    private var burnInScreensaverActive: Boolean = false
    private var activityResumed: Boolean = true
    private var currentRadioIndex: Int = 0
    private var focusPanelMinimized: Boolean = false
    private lateinit var toolbarView: LinearLayout
    private lateinit var nightBtnView: TextView
    private val safeScreensaverStyles = listOf(
        ClockStyle.OVERLAP,
        ClockStyle.ANALOG,
        ClockStyle.FLIP,
        ClockStyle.NIGHT_RED,
    )
    private var cachedAvatarPath: String? = null
    private var cachedAvatarBitmap: android.graphics.Bitmap? = null

    private val defaultRadios = listOf(
        QuickRadioStation("RNE Radio Nacional", "https://rtvelivestream.akamaized.net/rtvesec/rne/rne_r1_main.m3u8"),
        QuickRadioStation("RNE Radio 3", "https://rtvelivestream.akamaized.net/rtvesec/rne/rne_r3_main.m3u8"),
        QuickRadioStation("RNE Radio Clásica", "https://rtvelivestream.akamaized.net/rtvesec/rne/rne_r2_main.m3u8"),
        QuickRadioStation("LOS40", "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40.mp3"),
        QuickRadioStation("Cadena SER", "https://playerservices.streamtheworld.com/api/livestream-redirect/CADENASER.mp3"),
        QuickRadioStation("Europa FM", "https://atres-live.ondacero.es/live/europafm/master.m3u8"),
        QuickRadioStation("Rock FM", "https://rockfm-cope-rrcast.flumotion.com/cope/rockfm.mp3"),
        QuickRadioStation("Kiss FM", "https://kissfm.kissfmradio.cires21.com/kissfm.mp3"),
        QuickRadioStation("SomaFM Groove Salad", "https://ice2.somafm.com/groovesalad-128-mp3"),
        QuickRadioStation("SomaFM Drone Zone", "https://ice2.somafm.com/dronezone-128-mp3"),
        QuickRadioStation("Lofi Girl Radio", "https://play.streamafrica.net/lofiradio"),
        QuickRadioStation("Jazz24", "https://live.wostreaming.net/direct/ppm-jazz24aac-ibc1"),
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (burnInScreensaverActive) {
                    noteUserInteraction()
                    renderStandby()
                    return true
                }
                if (showingNowPlaying) return false
                if (lastState.effectiveStage == ScreenStage.STANDBY && quickDrawer.visibility != View.VISIBLE) {
                    when {
                        lastState.errorSeverity == io.echomuse.app.service.ErrorSeverity.AUTH_REQUIRED -> {
                            EchoMuseRuntime.openSetupStep(2)
                            return true
                        }
                        lastState.errorSeverity == io.echomuse.app.service.ErrorSeverity.NETWORK_WARNING -> {
                            EchoMuseRuntime.reconnectNow()
                            return true
                        }
                        lastState.hardwareMicMuted -> {
                            Toast.makeText(context, R.string.standby_action_unmute_top, Toast.LENGTH_SHORT).show()
                            return true
                        }
                        else -> {
                            EchoMuseRuntime.startVoiceCall()
                            return true
                        }
                    }
                }
                return false
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                val dy = e2.y - start.y
                if (abs(dx) > abs(dy) && abs(dx) > 80f) {
                    // Right-edge swipe left opens TECHO5 Quick Drawer
                    if (dx < 0 && start.x > standbyLayer.width * 0.80f) {
                        quickDrawer.open()
                        return true
                    }
                    cycleStandbyPage(if (dx < 0) 1 else -1)
                    return true
                }
                if (dy > 90f && start.y < standbyLayer.height * 0.25f) {
                    onOpenSettings(SettingsCategory.MUSE_VOICE)
                    return true
                }
                return false
            }
        },
    )

    init {
        val cfg = IntegrationSettings.load(context)
        currentStyle = runCatching { ClockStyle.valueOf(cfg.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        currentSkin = runCatching { ClockSkin.valueOf(cfg.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)

        standbyLayer.addView(clockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(metersView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(nowPlayingView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Crisp dp-scaled floating toolbar in bottom-left of Standby (auto-dims after 10s for AMOLED burn-in safety)
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(12), dp(16), dp(12))
            addView(pillButton(context.getString(R.string.toolbar_drawer)) {
                noteUserInteraction()
                quickDrawer.open()
                uiScope.launch(Dispatchers.IO) {
                    runCatching { EchoMuseRuntime.haClient?.refreshDashboardEntities() }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) }
            })
            addView(pillButton(context.getString(R.string.toolbar_focus)) {
                noteUserInteraction()
                focusPanelMinimized = false
                focusPanelView.render(EchoMuseRuntime.focus.state.value)
                focusPanelView.visibility = View.VISIBLE
            }.apply {
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) }
            })
            addView(pillButton(context.getString(R.string.toolbar_settings)) {
                noteUserInteraction()
                onOpenSettings(SettingsCategory.MUSE_VOICE)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) }
            })
            val nightBtn = pillButton("🌙") {
                noteUserInteraction()
                EchoMuseRuntime.toggleNightDim()
            }
            nightBtnView = nightBtn
            addView(nightBtn)
        }
        toolbarView = bar
        standbyLayer.addView(
            bar,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START),
        )

        standbyLayer.setOnTouchListener { _, ev ->
            noteUserInteraction()
            gestureDetector.onTouchEvent(ev)
            true
        }

        // Wire callbacks
        nowPlayingView.onAction = { action ->
            val radio = RadioStreamPlayer.state.value
            if (radio.playing || radio.buffering) {
                when (action) {
                    "toggle", "pause", "stop" -> RadioStreamPlayer.stop()
                    "next", "previous" -> {
                        if (defaultRadios.isNotEmpty()) {
                            val idx = defaultRadios.indexOfFirst { it.name == radio.stationName }
                                .takeIf { it >= 0 } ?: currentRadioIndex
                            val step = if (action == "next") 1 else -1
                            currentRadioIndex = (idx + step + defaultRadios.size) % defaultRadios.size
                            val station = defaultRadios[currentRadioIndex]
                            RadioStreamPlayer.play(context, station.url, station.name)
                        }
                    }
                }
            } else {
                uiScope.launch(Dispatchers.IO) {
                    val haMedia = EchoMuseRuntime.haMedia
                    val cfgNow = IntegrationSettings.load(context)
                    if (cfgNow.haMediaEntity.isNotBlank() && haMedia != null) {
                        runCatching { haMedia.control(action) }
                    } else {
                        EchoMuseRuntime.mediaTracker.sendAction(action)
                    }
                }
            }
        }
        cardView.onButtonClick = { cardId, buttonId ->
            EchoMuseRuntime.extendedCommands.dismissActiveCard()
            when (buttonId) {
                "briefing_muse" -> EchoMuseRuntime.startVoiceCall()
                "briefing_radio" -> {
                    defaultRadios.firstOrNull()?.let { st ->
                        RadioStreamPlayer.play(context, st.url, st.name)
                    }
                }
                else -> EchoMuseRuntime.extendedCommands.onCardButtonClicked(cardId, buttonId)
            }
        }
        cardView.onDismiss = { EchoMuseRuntime.extendedCommands.dismissActiveCard() }
        focusPanelView.onStartFocus = { mins, breakMins ->
            focusPanelMinimized = false
            EchoMuseRuntime.focus.startFocus(mins, breakMins)
        }
        focusPanelView.onStartBreak = { mins ->
            focusPanelMinimized = false
            EchoMuseRuntime.focus.startBreak(mins)
        }
        focusPanelView.onTogglePause = { EchoMuseRuntime.focus.togglePause() }
        focusPanelView.onStop = {
            EchoMuseRuntime.focus.stop()
            focusPanelView.visibility = View.GONE
        }
        focusPanelView.onMinimize = {
            focusPanelMinimized = true
            focusPanelView.visibility = View.GONE
        }
        alarmRingView.onStop = { AlarmRinger.stop(context) }
        alarmRingView.onSnooze = { AlarmRinger.snooze(context) }
        incomingCallView.onAnswer = { IncomingCallController.answer() }
        incomingCallView.onDecline = { IncomingCallController.decline() }

        quickDrawer.setRadioStations(defaultRadios)
        quickDrawer.onToggleHaEntity = { entityId ->
            uiScope.launch(Dispatchers.IO) {
                runCatching {
                    EchoMuseRuntime.haClient?.toggleLocalEntity(entityId)
                }
            }
        }
        quickDrawer.onPlayRadio = { name, url ->
            RadioStreamPlayer.play(context, url, name)
            quickDrawer.close()
        }
        quickDrawer.onStopRadio = { RadioStreamPlayer.stop() }
        quickDrawer.onDeleteAlarm = { id -> AlarmScheduler.delete(context, id) }
        quickDrawer.onAddAlarmClick = {
            quickDrawer.close()
            onOpenSettings(SettingsCategory.ALARMS)
        }
        quickDrawer.onOpenHaSettings = {
            quickDrawer.close()
            onOpenSettings(SettingsCategory.HOME_ASSISTANT)
        }
        quickDrawer.onClose = { quickDrawer.close() }

        root.addView(standbyLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(focusPanelView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(cardView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(quickDrawer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        startObservers()
    }

    /**
     * Must be called AFTER settingsOverlay and dimScrimView are added to rootFrame so
     * ringing alarms and incoming Muse calls always appear above Settings and Night Dim.
     */
    fun attachUrgentOverlays(root: FrameLayout) {
        root.addView(incomingCallView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(alarmRingView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun setResumed(resumed: Boolean) {
        activityResumed = resumed
        if (resumed && standbyLayer.visibility == View.VISIBLE) {
            renderStandby()
        }
    }

    fun handleBack(): Boolean {
        if (quickDrawer.visibility == View.VISIBLE) {
            quickDrawer.close()
            return true
        }
        if (cardView.visibility == View.VISIBLE) {
            EchoMuseRuntime.extendedCommands.dismissActiveCard()
            return true
        }
        if (focusPanelView.visibility == View.VISIBLE) {
            focusPanelMinimized = true
            focusPanelView.visibility = View.GONE
            return true
        }
        return false
    }

    fun onUiState(state: EchoMuseUiState) {
        lastState = state
        val showEnhancedStandby = state.effectiveStage == ScreenStage.STANDBY &&
            !state.wakeTuning &&
            state.suspendedVmId == null &&
            state.callPhase == CallPhase.IDLE
        standbyLayer.visibility = if (showEnhancedStandby) View.VISIBLE else View.GONE
        if (showEnhancedStandby) {
            renderStandby()
        }
    }

    fun refreshVisibility() {
        onUiState(lastState)
    }

    private fun cycleStandbyPage(delta: Int) {
        val mediaActive = isAnyMediaActive()
        if (!showingNowPlaying && mediaActive && delta > 0 && currentStyle == ClockStyle.USAGE_METERS) {
            showingNowPlaying = true
        } else if (showingNowPlaying) {
            showingNowPlaying = false
            currentStyle = ClockThemeEngine.nextStyle(currentStyle, delta)
        } else {
            currentStyle = ClockThemeEngine.nextStyle(currentStyle, delta)
        }
        val cfg = IntegrationSettings.load(context)
        IntegrationSettings.save(context, cfg.copy(clockStyle = currentStyle.name))
        renderStandby()
    }

    private fun isAnyMediaActive(): Boolean {
        val radio = RadioStreamPlayer.state.value
        val local = EchoMuseRuntime.mediaTracker.stateFlow.value
        val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
        return radio.playing || local.active || (ha != null && ha.state == "playing")
    }

    private fun startObservers() {
        // Clock, Sunrise & AMOLED Anti Burn-In tick every second only while Standby is visible and resumed
        uiScope.launch {
            while (isActive) {
                if (activityResumed && standbyLayer.visibility == View.VISIBLE) {
                    renderStandby()
                    applyAntiBurnInMotion()
                }
                delay(1_000L)
            }
        }
        // Ringing alarms overlay
        uiScope.launch {
            AlarmRinger.ringingFlow.collect { ringing ->
                val first = ringing.firstOrNull()
                if (first != null) {
                    val time = if (first.hour != null) {
                        String.format(Locale.ROOT, "%02d:%02d", first.hour, first.minute)
                    } else {
                        context.getString(R.string.alarm_timer_kicker)
                    }
                    alarmRingView.show(time, first.label.ifEmpty { context.getString(R.string.alarm_default_label) })
                    alarmRingView.visibility = View.VISIBLE
                } else {
                    alarmRingView.visibility = View.GONE
                }
            }
        }
        // Incoming Muse call overlay
        uiScope.launch {
            IncomingCallController.ringingFlow.collect { req ->
                if (req != null) {
                    incomingCallView.show(context.getString(R.string.incoming_call_title), req.reason)
                    incomingCallView.visibility = View.VISIBLE
                } else {
                    incomingCallView.visibility = View.GONE
                }
            }
        }
        // Interactive card overlay (screen.show)
        uiScope.launch {
            EchoMuseRuntime.extendedCommands.activeCardFlow.collect { card ->
                if (card != null) {
                    cardView.show(card)
                    cardView.visibility = View.VISIBLE
                } else {
                    cardView.visibility = View.GONE
                }
            }
        }
        // Focus / Pomodoro overlay
        uiScope.launch {
            var lastPhase = io.echomuse.app.service.FocusPhase.IDLE
            EchoMuseRuntime.focus.state.collect { fState ->
                focusPanelView.render(fState)
                if (fState.phase != lastPhase) {
                    if (fState.isActive || fState.phase == io.echomuse.app.service.FocusPhase.COMPLETED) {
                        focusPanelMinimized = false
                        focusPanelView.visibility = View.VISIBLE
                    }
                    lastPhase = fState.phase
                } else if (!focusPanelMinimized && fState.isActive) {
                    focusPanelView.visibility = View.VISIBLE
                }
            }
        }
        // Meters board updates (POST :8181/meters)
        uiScope.launch {
            EchoMuseRuntime.metersServer.boardFlow.collect { json ->
                val board = json?.let(::parseMetersBoard)
                metersView.setBoard(board, ClockThemeEngine.palette(currentSkin))
            }
        }
        // Scheduled alarms list for QuickDrawer
        uiScope.launch {
            AlarmScheduler.alarmsFlow.collect { alarms ->
                val items = alarms.map { alarm ->
                    val timeLabel = if (alarm.hour != null) {
                        String.format(Locale.ROOT, "%02d:%02d", alarm.hour, alarm.minute)
                    } else {
                        DateUtils.formatDateTime(context, alarm.at, DateUtils.FORMAT_SHOW_TIME)
                    }
                    QuickAlarmItem(alarm.id, timeLabel, alarm.label)
                }
                quickDrawer.setAlarms(items)
            }
        }
        // Home Assistant quick entities + weather + media
        EchoMuseRuntime.haClient?.let { ha ->
            uiScope.launch {
                ha.quickEntitiesFlow.collect { list ->
                    quickDrawer.setHaEntities(
                        list.map { e ->
                            val isOn = e.state.equals("on", true) || e.state.equals("playing", true)
                            QuickHaEntity(e.entityId, e.friendlyName, e.state, isOn)
                        }
                    )
                }
            }
            uiScope.launch {
                ha.weatherFlow.collect { if (standbyLayer.visibility == View.VISIBLE) renderStandby() }
            }
            uiScope.launch {
                ha.mediaFlow.collect { if (standbyLayer.visibility == View.VISIBLE) renderNowPlaying() }
            }
        }
        uiScope.launch {
            EchoMuseRuntime.mediaTracker.stateFlow.collect {
                if (standbyLayer.visibility == View.VISIBLE) renderNowPlaying()
            }
        }
        uiScope.launch {
            RadioStreamPlayer.state.collect {
                if (standbyLayer.visibility == View.VISIBLE) renderNowPlaying()
            }
        }
        uiScope.launch {
            EchoMuseRuntime.openMeteo.forecastFlow.collect {
                if (standbyLayer.visibility == View.VISIBLE) renderStandby()
            }
        }
    }

    private fun renderStandby() {
        val now = LocalDateTime.now()
        val nowMs = System.currentTimeMillis()
        val alarms = AlarmScheduler.alarmsFlow.value
        val sunrise = AlarmTimes.sunriseProgress(alarms, nowMs)
        val nextAlarm = alarms.firstOrNull()?.let {
            val t = DateUtils.formatDateTime(context, it.at, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
            if (it.label.isNotEmpty()) "$t · ${it.label}" else t
        }.orEmpty()
        val weather = EchoMuseRuntime.haClient?.weatherFlow?.value
        val meteo = EchoMuseRuntime.openMeteo.forecastFlow.value
        val lastCard = LastCardStore.current()
        val idleMs = android.os.SystemClock.elapsedRealtime() - lastInteractionElapsedMs
        val enterScreensaver = idleMs >= 180_000L && sunrise == 0f && !showingNowPlaying
        burnInScreensaverActive = enterScreensaver

        val effectiveStyle = when {
            lastState.nightDimEnabled && sunrise == 0f -> ClockStyle.NIGHT_RED
            enterScreensaver -> {
                val slot = ((System.currentTimeMillis() / 120_000L) % safeScreensaverStyles.size).toInt()
                safeScreensaverStyles[slot]
            }
            else -> currentStyle
        }
        val effectiveSkin = when {
            effectiveStyle == ClockStyle.NIGHT_RED -> ClockSkin.NIGHT_RED
            enterScreensaver -> ClockSkin.OBSIDIAN
            else -> currentSkin
        }
        // Swap MUSE_HUB left/right columns every 2 minutes while active so the circular avatar never dwells on one side
        val mirrored = ((System.currentTimeMillis() / 120_000L) % 2L) == 1L

        val haTemp = weather?.temperature?.takeIf { it.isNotBlank() }?.let { "$it${weather.unit}" }
        val resolvedTempText = haTemp ?: meteo.currentTemp?.let { "${it}°C" }.orEmpty()
        val resolvedTempInt = weather?.temperature?.toDoubleOrNull()?.toInt() ?: meteo.currentTemp
        val resolvedCondition = weather?.state?.takeIf { it.isNotBlank() }?.let(::localizeHaWeather)
            ?: meteo.currentCondition
        val todayMaxMin = if (meteo.todayMax != null && meteo.todayMin != null) {
            context.getString(R.string.standby_high_low, meteo.todayMax, meteo.todayMin)
        } else {
            ""
        }
        val forecastUi = meteo.days.map { d ->
            ForecastDayUi(d.dayLabel, d.icon.name, d.maxTemp, d.minTemp, d.precipProb)
        }
        val avatarBmp = loadAvatarBitmapIfChanged()
        val nowPlayingSummary = buildNowPlayingSummary()

        if (showingNowPlaying && isAnyMediaActive()) {
            clockView.visibility = View.GONE
            metersView.visibility = View.GONE
            nowPlayingView.visibility = View.VISIBLE
            renderNowPlaying()
            return
        }

        nowPlayingView.visibility = View.GONE
        if (effectiveStyle == ClockStyle.USAGE_METERS) {
            clockView.visibility = View.GONE
            metersView.visibility = View.VISIBLE
            metersView.setBoard(
                EchoMuseRuntime.metersServer.boardFlow.value?.let(::parseMetersBoard),
                ClockThemeEngine.palette(effectiveSkin),
            )
            return
        }

        metersView.visibility = View.GONE
        clockView.visibility = View.VISIBLE
        if (::nightBtnView.isInitialized) {
            nightBtnView.text = if (lastState.nightDimEnabled) "☀" else "🌙"
        }
        val surfacedBody = when {
            lastState.errorSeverity != io.echomuse.app.service.ErrorSeverity.NONE && lastState.errorMessage.isNotBlank() ->
                lastState.errorMessage
            lastCard?.text?.isNotEmpty() == true -> lastCard.text
            else -> lastState.pinnedNotice
        }
        val activeLocale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val dateFmt = DateTimeFormatter.ofPattern(
            context.getString(R.string.standby_date_pattern),
            activeLocale,
        )
        clockView.update(
            style = effectiveStyle,
            skin = effectiveSkin,
            data = StandbyClockData(
                timeText = now.format(timeFormatter),
                secondsText = now.format(secFormatter),
                dateText = now.format(dateFmt),
                weatherTemp = resolvedTempText,
                weatherCondition = resolvedCondition,
                nextAlarmText = nextAlarm,
                cardTitle = lastCard?.title.orEmpty(),
                cardBody = surfacedBody,
                connectionText = lastState.linkStatusText,
                micMuted = lastState.hardwareMicMuted,
                wakeListening = lastState.wakeListeningActive,
                sunriseProgress = sunrise,
                currentTempInt = resolvedTempInt,
                currentIconKind = meteo.currentIcon.name,
                todayMaxMin = todayMaxMin,
                forecastDays = forecastUi,
                avatarBitmap = avatarBmp,
                nowPlayingLine = nowPlayingSummary,
                nowPlayingActive = nowPlayingSummary.isNotEmpty(),
                mirrored = mirrored,
            ),
        )
    }

    private fun loadAvatarBitmapIfChanged(): android.graphics.Bitmap? {
        val file = lastState.avatarAssets.stillFile?.takeIf { it.isFile }
        val key = file?.let { "${it.absolutePath}:${it.lastModified()}" }
        if (key == cachedAvatarPath) return cachedAvatarBitmap
        cachedAvatarPath = key
        val old = cachedAvatarBitmap
        cachedAvatarBitmap = if (file != null) {
            try {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 360) {
                    sample *= 2
                }
                android.graphics.BitmapFactory.decodeFile(
                    file.absolutePath,
                    android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    },
                )
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        if (old != null && old !== cachedAvatarBitmap && !old.isRecycled) {
            old.recycle()
        }
        return cachedAvatarBitmap
    }

    private fun buildNowPlayingSummary(): String {
        val radio = RadioStreamPlayer.state.value
        if (radio.playing) return "♫ ${radio.stationName.ifEmpty { "Radio" }}"
        val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
        if (ha != null && ha.state == "playing") {
            val parts = listOf(ha.title, ha.artist).filter { it.isNotBlank() }
            if (parts.isNotEmpty()) return "♫ ${parts.joinToString(" · ")}"
        }
        val local = EchoMuseRuntime.mediaTracker.stateFlow.value
        if (local.active && local.playing) {
            val parts = listOf(local.title, local.artist).filter { it.isNotBlank() }
            if (parts.isNotEmpty()) return "♫ ${parts.joinToString(" · ")}"
        }
        return ""
    }

    private fun renderNowPlaying() {
        val radio = RadioStreamPlayer.state.value
        val local = EchoMuseRuntime.mediaTracker.stateFlow.value
        val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
        val ui = when {
            radio.playing || radio.buffering -> NowPlayingUi(
                active = true,
                playing = radio.playing,
                title = radio.stationName.ifEmpty { context.getString(R.string.standby_internet_radio) },
                artist = if (radio.buffering) {
                    context.getString(R.string.standby_connecting)
                } else {
                    context.getString(R.string.standby_live_radio)
                },
                source = "Radio",
            )
            ha != null && ha.state == "playing" -> NowPlayingUi(
                active = true,
                playing = true,
                title = ha.title.ifEmpty { ha.entityId },
                artist = ha.artist,
                album = ha.album,
                source = "Home Assistant · Spotify",
            )
            local.active -> NowPlayingUi(
                active = true,
                playing = local.playing,
                title = local.title,
                artist = local.artist,
                album = local.album,
                source = local.packageName.substringAfterLast('.'),
                artwork = local.artwork,
            )
            else -> NowPlayingUi(active = false)
        }
        nowPlayingView.render(ui, ClockThemeEngine.palette(currentSkin))
    }

    private fun localizeHaWeather(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "sunny" -> context.getString(R.string.weather_sunny)
        "clear-night" -> context.getString(R.string.weather_clear_night)
        "partlycloudy", "partly-cloudy" -> context.getString(R.string.weather_partly_cloudy)
        "cloudy" -> context.getString(R.string.weather_cloudy)
        "fog" -> context.getString(R.string.weather_fog)
        "rainy" -> context.getString(R.string.weather_rainy)
        "pouring" -> context.getString(R.string.weather_pouring)
        "snowy", "snowy-rainy", "hail" -> context.getString(R.string.weather_snowy)
        "lightning", "lightning-rainy" -> context.getString(R.string.weather_storm)
        "windy", "windy-variant" -> context.getString(R.string.weather_windy)
        else -> raw
    }

    private fun parseMetersBoard(json: JSONObject): MetersBoard {
        val rows = mutableListOf<MeterRow>()
        val arr = json.optJSONArray("rows")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val resets = if (r.has("resets_at") && !r.isNull("resets_at")) r.optLong("resets_at") else null
                rows.add(MeterRow(r.optString("label"), r.optInt("percent"), resets))
            }
        }
        val updatedSec = json.optLong("updated_at", System.currentTimeMillis() / 1000L)
        return MetersBoard(
            title = json.optString("title", "Usage"),
            note = json.optString("note", ""),
            rows = rows,
            receivedAtMs = updatedSec * 1000L,
        )
    }

    fun showIntegrationsDialog() {
        val cfg = IntegrationSettings.load(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
        }
        fun field(hint: String, value: String, secret: Boolean = false): EditText = EditText(context).apply {
            this.hint = hint
            setText(value)
            isSingleLine = true
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            container.addView(this)
        }
        val haUrlEdit = field("Home Assistant URL (http://192.168.x.x:8123)", cfg.haUrl)
        val haTokenEdit = field("Home Assistant Long-Lived Token", cfg.haToken, secret = true)
        val haWeatherEdit = field("Entidad Clima (ej. weather.forecast_home)", cfg.haWeatherEntity)
        val haMediaEdit = field("Entidad Media/Spotify (ej. media_player.spotify)", cfg.haMediaEntity)
        val haQuickEdit = field("Entidades rápidas (coma: light.salon,switch.mesa)", cfg.haQuickEntities.joinToString(","))
        val metersKeyEdit = field("Clave Bearer para Usage :8181/meters (opcional)", cfg.metersKey, secret = true)
        val defaultGain = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        val micGainEdit = field("Ganancia Preamp Micro dB (0-15, checkers=6)", defaultGain.toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val haActionsCheck = CheckBox(context).apply {
            text = "Permitir que Muse ejecute acciones en Home Assistant"
            isChecked = cfg.haActionsEnabled
            container.addView(this)
        }
        val haEventsCheck = CheckBox(context).apply {
            text = "Escuchar eventos de Home Assistant"
            isChecked = cfg.haEventsEnabled
            container.addView(this)
        }
        val autoNightCheck = CheckBox(context).apply {
            text = "Modo noche rojo automático (sensor de luz)"
            isChecked = cfg.autoNightLight
            container.addView(this)
        }
        val kioskCheck = CheckBox(context).apply {
            text = "Activar modo Kiosk Launcher (Home)"
            isChecked = cfg.kioskLauncherEnabled
            container.addView(this)
        }
        val skinBtn = pillButton("Skin: ${currentSkin.name} (tocar para cambiar)") {
            val all = ClockSkin.values()
            currentSkin = all[(currentSkin.ordinal + 1) % all.size]
            it.text = "Skin: ${currentSkin.name} (tocar para cambiar)"
        }
        container.addView(skinBtn)

        val scroll = ScrollView(context).apply { addView(container) }
        AlertDialog.Builder(context)
            .setTitle("EchoMuse · Home Assistant y Pantalla")
            .setView(scroll)
            .setPositiveButton("Guardar") { _, _ ->
                val gainParsed = micGainEdit.text.toString().toIntOrNull()?.coerceIn(0, 15) ?: defaultGain
                val updated = cfg.copy(
                    haUrl = haUrlEdit.text.toString().trim(),
                    haToken = haTokenEdit.text.toString().trim(),
                    haWeatherEntity = haWeatherEdit.text.toString().trim(),
                    haMediaEntity = haMediaEdit.text.toString().trim(),
                    haQuickEntities = haQuickEdit.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() },
                    metersKey = metersKeyEdit.text.toString().trim(),
                    micGainDb = gainParsed,
                    haActionsEnabled = haActionsCheck.isChecked,
                    haEventsEnabled = haEventsCheck.isChecked,
                    autoNightLight = autoNightCheck.isChecked,
                    clockSkin = currentSkin.name,
                    clockStyle = currentStyle.name,
                    kioskLauncherEnabled = kioskCheck.isChecked,
                )
                EchoMuseRuntime.applyConfigChanges(context, updated)
                setKioskLauncherEnabled(updated.kioskLauncherEnabled)
                renderStandby()
                Toast.makeText(context, "Configuración guardada", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun setKioskLauncherEnabled(enabled: Boolean) {
        try {
            val comp = ComponentName(context.packageName, "${context.packageName}.KioskLauncherAlias")
            val state = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            context.packageManager.setComponentEnabledSetting(comp, state, PackageManager.DONT_KILL_APP)
        } catch (_: Exception) {
        }
    }

    fun onConfigUpdated(updated: EchoMuseConfig) {
        currentStyle = runCatching { ClockStyle.valueOf(updated.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        currentSkin = runCatching { ClockSkin.valueOf(updated.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)
        setKioskLauncherEnabled(updated.kioskLauncherEnabled)
        renderStandby()
    }

    private fun noteUserInteraction() {
        lastInteractionElapsedMs = android.os.SystemClock.elapsedRealtime()
        if (burnInScreensaverActive) {
            burnInScreensaverActive = false
            renderStandby()
        }
        if (::toolbarView.isInitialized) {
            if (toolbarView.visibility != View.VISIBLE) toolbarView.visibility = View.VISIBLE
            if (toolbarView.alpha < 0.99f) {
                toolbarView.animate().cancel()
                toolbarView.animate().alpha(1f).setDuration(200L).start()
            }
        }
        if (clockView.alpha < 0.99f) {
            clockView.animate().alpha(1f).setDuration(250L).start()
        }
        if (metersView.alpha < 0.99f) {
            metersView.animate().alpha(1f).setDuration(250L).start()
        }
    }

    /**
     * AMOLED & IPS anti burn-in protection:
     * 1) Auto-dims bottom toolbar after 10s without touch (hides completely in screensaver mode).
     * 2) After 3 min idle, automatically enters Burn-In Standby Screensaver: cycles safe minimalist clock faces
     *    (OVERLAP -> ANALOG -> FLIP -> NIGHT_RED) every 2 min with NO bright static avatar, at 52% luminance (35% night).
     * 3) Smoothly shifts clock/meters every 60s along a non-repeating coprime path (11m X / 7m Y, ±26dp X, ±16dp Y).
     */
    private fun applyAntiBurnInMotion() {
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val idleMs = elapsed - lastInteractionElapsedMs
        val targetToolbarAlpha = when {
            burnInScreensaverActive -> 0f
            idleMs < 10_000L -> 1f
            lastState.nightDimEnabled -> 0.12f
            else -> 0.25f
        }
        if (::toolbarView.isInitialized) {
            if (burnInScreensaverActive) {
                if (toolbarView.visibility == View.VISIBLE) {
                    toolbarView.animate().cancel()
                    toolbarView.animate().alpha(0f).setDuration(400L).withEndAction {
                        if (burnInScreensaverActive) toolbarView.visibility = View.INVISIBLE
                    }.start()
                }
            } else {
                if (toolbarView.visibility != View.VISIBLE) toolbarView.visibility = View.VISIBLE
                if (kotlin.math.abs(toolbarView.alpha - targetToolbarAlpha) > 0.05f) {
                    toolbarView.animate().alpha(targetToolbarAlpha).setDuration(600L).start()
                }
            }
        }

        val targetClockAlpha = when {
            !burnInScreensaverActive -> 1f
            lastState.nightDimEnabled -> 0.35f
            else -> 0.52f
        }
        if (kotlin.math.abs(clockView.alpha - targetClockAlpha) > 0.05f) {
            clockView.animate().alpha(targetClockAlpha).setDuration(1_200L).start()
        }
        if (kotlin.math.abs(metersView.alpha - targetClockAlpha) > 0.05f) {
            metersView.animate().alpha(targetClockAlpha).setDuration(1_200L).start()
        }

        val minute = System.currentTimeMillis() / 60_000L
        if (minute == lastBurnInMinute) return
        lastBurnInMinute = minute

        val d = context.resources.displayMetrics.density
        // Coprime periods (11 min X, 7 min Y) so pixels don't dwell on the same coordinates
        val phaseX = triangleWave(minute, 11) // -1f..1f
        val phaseY = triangleWave(minute, 7)  // -1f..1f
        val dx = phaseX * 14f * d
        val dy = phaseY * 10f * d

        clockView.animate().translationX(dx).translationY(dy).setDuration(1_400L).start()
        metersView.animate().translationX(dx * 0.7f).translationY(dy * 0.7f).setDuration(1_400L).start()
        if (::toolbarView.isInitialized) {
            toolbarView.animate().translationX(dx * 0.4f).translationY(dy * 0.3f).setDuration(1_400L).start()
        }
    }

    private fun triangleWave(step: Long, period: Int): Float {
        val cycle = period * 2
        val pos = ((step % cycle) + cycle).toInt() % cycle
        val norm = if (pos <= period) pos.toFloat() / period else (cycle - pos).toFloat() / period
        return norm * 2f - 1f
    }

    private fun pillButton(label: String, onClick: (TextView) -> Unit): TextView {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()
        val shape = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 12f * d
            setColor(0xAA1E293B.toInt())
            setStroke(dp(1), 0x8858E4D3.toInt())
        }
        return TextView(context).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setTextColor(0xFFF1F5F9.toInt())
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44FFFFFF),
                shape,
                null,
            )
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick(this) }
        }
    }
}
