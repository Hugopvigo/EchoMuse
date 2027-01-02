package io.echomuse.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.echomuse.app.R
import io.echomuse.app.alarms.Alarm
import io.echomuse.app.alarms.AlarmRinger
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.alarms.AlarmTimes
import io.echomuse.app.audio.MicPreampProcessor
import io.echomuse.app.audio.RadioBrowserClient
import io.echomuse.app.audio.RadioStationArtwork
import io.echomuse.app.audio.RadioStreamPlayer
import io.echomuse.app.audio.VoiceLevel
import io.echomuse.app.calls.IncomingCallController
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.ForecastSnapshot
import io.echomuse.app.integrations.HourlyForecast
import io.echomuse.app.integrations.IntegrationSettings
import io.echomuse.app.media.MusicLevel
import io.echomuse.app.service.CallPhase
import io.echomuse.app.service.EchoMuseRuntime
import io.echomuse.app.service.EchoMuseUiState
import io.echomuse.app.service.ErrorSeverity
import io.echomuse.app.service.FocusPhase
import io.echomuse.app.service.ScreenStage
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.FaceStudioOverlayView
import io.echomuse.app.ui.clocks.ForecastDayUi
import io.echomuse.app.ui.clocks.MeterRow
import io.echomuse.app.ui.clocks.MetersBoard
import io.echomuse.app.ui.clocks.StandbyClockData
import io.echomuse.app.ui.clocks.StandbyClockView
import io.echomuse.app.ui.clocks.StandbyTouchZone
import io.echomuse.app.ui.clocks.ThemePalette
import io.echomuse.app.ui.clocks.UsageMetersView
import io.echomuse.app.ui.panels.AlarmRingView
import io.echomuse.app.ui.panels.FocusPanelView
import io.echomuse.app.ui.panels.IncomingCallView
import io.echomuse.app.ui.panels.InteractiveCardView
import io.echomuse.app.ui.panels.LastCardStore
import io.echomuse.app.ui.panels.NowPlayingUi
import io.echomuse.app.ui.panels.NowPlayingView
import io.echomuse.app.ui.panels.QuickAlarmItem
import io.echomuse.app.ui.panels.QuickDrawerTab
import io.echomuse.app.ui.panels.QuickDrawerView
import io.echomuse.app.ui.panels.QuickHaEntity
import io.echomuse.app.ui.panels.QuickRadioStation
import io.echomuse.app.ui.panels.SettingsCategory
import io.echomuse.app.ui.panels.StandbyHudBarView
import io.echomuse.app.ui.panels.StandbyQuickDockOverlay
import io.echomuse.app.ui.panels.WeatherDetailSheetView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hosts the EchoMuse v2.0 Standby clock faces, Auto-Hiding HUD, Face Studio, Weather Detail Sheet,
 * Usage Meters, Now Playing panel (Radio / Bluetooth AVRCP / Home Assistant / Local),
 * Quick Drawer (Home Assistant / Radio Browser / Alarms & Timers), Focus/Pomodoro,
 * Interactive Cards, and full-screen Alarm Ring & Incoming Muse Call overlays.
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
    private val musicLevel = MusicLevel()
    private val clockView = StandbyClockView(context).apply {
        musicLevelProvider = musicLevel::now
    }
    private val metersView = UsageMetersView(context).apply { visibility = View.GONE }
    private val nowPlayingView = NowPlayingView(context).apply { visibility = View.GONE }
    private val quickDockOverlay = StandbyQuickDockOverlay(context).apply { visibility = View.GONE }
    private val hudBar = StandbyHudBarView(context).apply { visibility = View.GONE }
    private val faceStudio = FaceStudioOverlayView(context).apply { visibility = View.GONE }
    private val weatherDetailSheet = WeatherDetailSheetView(context).apply { visibility = View.GONE }
    private val cardView = InteractiveCardView(context).apply { visibility = View.GONE }
    private val focusPanelView = FocusPanelView(context).apply { visibility = View.GONE }
    private val quickDrawer = QuickDrawerView(context).apply { visibility = View.GONE }
    private val alarmRingView = AlarmRingView(context).apply { visibility = View.GONE }
    private val incomingCallView = IncomingCallView(context).apply { visibility = View.GONE }

    private val bluetoothMusic get() = EchoMuseRuntime.bluetoothMusic
    private val expressionCache = AvatarExpressionCache(context)
    private val photosDir = File(context.filesDir, "photos")

    private var currentStyle: ClockStyle = ClockStyle.DASHBOARD
    private var currentSkin: ClockSkin = ClockSkin.OBSIDIAN
    private var showingNowPlaying = false
    private var radioSessionActive = false
    private var lastState: EchoMuseUiState = EchoMuseUiState()
    private var lastInteractionElapsedMs: Long = SystemClock.elapsedRealtime()
    private var lastBurnInMinute: Long = -1L
    private var burnInScreensaverActive: Boolean = false
    private var burnInOffsetX: Float = 0f
    private var burnInOffsetY: Float = 0f
    private var activityResumed: Boolean = true
    private var currentRadioIndex: Int = 0
    private var focusPanelMinimized: Boolean = false
    private var tickJob: Job? = null
    private var lastTimerActive: Boolean = false

    private val safeScreensaverStyles = listOf(
        ClockStyle.OVERLAP,
        ClockStyle.ANALOG,
        ClockStyle.FLIP,
        ClockStyle.NIGHT_RED,
    )

    private var cachedAvatarPath: String? = null
    private var cachedAvatarBitmap: Bitmap? = null
    private var cachedPhotoPath: String? = null
    private var cachedPhotoBitmap: Bitmap? = null
    private var cachedForecastUi: List<ForecastDayUi> = emptyList()
    private var cachedHourlyUi: List<HourlyForecast> = emptyList()

    private val defaultRadios = listOf(
        QuickRadioStation("RNE Radio Nacional", "https://rtvelivestream.rtve.es/rtvesec/rne/rne_r1_main.m3u8"),
        QuickRadioStation("RNE Radio 3", "https://rtvelivestream.rtve.es/rtvesec/rne/rne_r3_main.m3u8"),
        QuickRadioStation("RNE Radio Clásica", "https://rtvelivestream.rtve.es/rtvesec/rne/rne_r2_main.m3u8"),
        QuickRadioStation("Cadena SER", "https://playerservices.streamtheworld.com/api/livestream-redirect/CADENASER.mp3"),
        QuickRadioStation("COPE", "https://net1-cope-rrcast.flumotion.com/cope/net1-low.mp3"),
        QuickRadioStation("Onda Cero", "https://atres-live.ondacero.es/live/ondacero/master.m3u8"),
        QuickRadioStation("RAC1", "https://playerservices.streamtheworld.com/api/livestream-redirect/RAC_1.mp3"),
        QuickRadioStation("Radio Marca", "http://radioweb.radiomarcabarcelona.com:9000/stream"),
        QuickRadioStation("LOS40", "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40.mp3"),
        QuickRadioStation("LOS40 Classic", "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40_CLASSIC.mp3"),
        QuickRadioStation("LOS40 Urban", "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40_URBAN.mp3"),
        QuickRadioStation("LOS40 Dance", "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40_DANCE.mp3"),
        QuickRadioStation("Cadena 100", "https://cadena100-cope-rrcast.flumotion.com/cope/cadena100.mp3"),
        QuickRadioStation("Cadena Dial", "https://playerservices.streamtheworld.com/api/livestream-redirect/CADENADIAL.mp3"),
        QuickRadioStation("Europa FM", "https://one.cloudstreaming.eu/proxy/europa/stream"),
        QuickRadioStation("Rock FM", "https://rockfm-cope-rrcast.flumotion.com/cope/rockfm.mp3"),
        QuickRadioStation("Kiss FM", "https://kissfm.kissfmradio.cires21.com/kissfm.mp3"),
        QuickRadioStation("MegaStar FM", "https://megastar-cope-rrcast.flumotion.com/cope/megastar.mp3"),
        QuickRadioStation("SomaFM Groove Salad", "https://ice2.somafm.com/groovesalad-128-mp3"),
        QuickRadioStation("SomaFM Drone Zone", "https://ice2.somafm.com/dronezone-128-mp3"),
        QuickRadioStation("SomaFM Lush", "https://ice2.somafm.com/lush-128-mp3"),
        QuickRadioStation("SomaFM Deep Space One", "https://ice2.somafm.com/deepspaceone-128-mp3"),
        QuickRadioStation("Lofi Girl Radio", "https://play.streamafrica.net/lofiradio"),
        QuickRadioStation("Jazz24", "https://knkx-live-a.edge.audiocdn.com/6285_256k"),
        QuickRadioStation("Radio Swiss Jazz", "https://stream.srg-ssr.ch/m/rsj/mp3_128"),
        QuickRadioStation("FIP (Radio France)", "https://icecast.radiofrance.fr/fip-midfi.mp3"),
        QuickRadioStation("Classic FM", "https://media-ice.musicradio.com/ClassicFMMP3"),
    )
    private var radioStations: List<QuickRadioStation> = defaultRadios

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
                if (hudBar.isHudVisible()) {
                    hudBar.hideNow()
                    return true
                }
                if (isStandbyInteractive()) {
                    val cfg = IntegrationSettings.load(context)
                    if (cfg.tapAnywhereToTalk) {
                        startVoiceCallWithChecks()
                        return true
                    }
                    when (clockView.hitTestZone(e.x, e.y)) {
                        StandbyTouchZone.MUSE_ORB -> startVoiceCallWithChecks()
                        StandbyTouchZone.WEATHER -> {
                            weatherDetailSheet.show(
                                cfg.weatherCityName,
                                EchoMuseRuntime.openMeteo.forecastFlow.value,
                                ClockThemeEngine.palette(currentSkin),
                            )
                        }
                        StandbyTouchZone.NOW_PLAYING -> {
                            if (isAnyMediaActive()) {
                                showingNowPlaying = true
                                renderStandby()
                            }
                        }
                        StandbyTouchZone.ALARM -> {
                            quickDrawer.selectTab(QuickDrawerTab.ALARMS)
                            quickDrawer.open()
                        }
                        StandbyTouchZone.NEUTRAL -> hudBar.showTransient(HUD_TIMEOUT_MS)
                    }
                    return true
                }
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                if (!showingNowPlaying && isStandbyInteractive()) {
                    noteUserInteraction()
                    hudBar.hideNow()
                    openFaceStudio()
                }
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
                    if (dx < 0 && start.x > standbyLayer.width * 0.80f) {
                        hudBar.hideNow()
                        openQuickDrawer()
                        return true
                    }
                    cycleStandbyPage(if (dx < 0) 1 else -1)
                    return true
                }
                if (abs(dy) > abs(dx)) {
                    if (dy < -90f && start.y > standbyLayer.height * 0.72f) {
                        hudBar.hideNow()
                        openFaceStudio()
                        return true
                    }
                    if (dy > 90f && start.y < standbyLayer.height * 0.25f) {
                        hudBar.hideNow()
                        onOpenSettings(SettingsCategory.MUSE_VOICE)
                        return true
                    }
                }
                return false
            }
        },
    )

    init {
        val cfg = IntegrationSettings.load(context)
        currentStyle = runCatching { ClockStyle.valueOf(cfg.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        currentSkin = runCatching { ClockSkin.valueOf(cfg.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)
        radioStations = loadRadioStations(cfg)
        updateForecastCache(EchoMuseRuntime.openMeteo.forecastFlow.value)

        standbyLayer.addView(clockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(metersView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(quickDockOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(nowPlayingView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        standbyLayer.addView(
            hudBar,
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM),
        )

        standbyLayer.setOnTouchListener { _, ev ->
            noteUserInteraction()
            gestureDetector.onTouchEvent(ev)
            true
        }

        standbyLayer.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                expressionCache.clear()
                recycleCachedPhoto()
                cachedAvatarBitmap?.takeIf { !it.isRecycled }?.recycle()
                cachedAvatarBitmap = null
                cachedAvatarPath = null
            }
        })

        // Wire Standby Quick Dock + Glass Mute + Inline Mini-Player
        quickDockOverlay.onMuteToggle = {
            noteUserInteraction()
            EchoMuseRuntime.setWakeWordEnabled(!lastState.wakeWordEnabled)
        }
        quickDockOverlay.onNightToggle = {
            noteUserInteraction()
            EchoMuseRuntime.toggleNightDim()
        }
        quickDockOverlay.onSettingsClick = {
            noteUserInteraction()
            onOpenSettings(SettingsCategory.CLOCKS)
        }
        quickDockOverlay.onWeatherClick = {
            noteUserInteraction()
            val cfgNow = IntegrationSettings.load(context)
            weatherDetailSheet.show(
                cfgNow.weatherCityName,
                EchoMuseRuntime.openMeteo.forecastFlow.value,
                ClockThemeEngine.palette(currentSkin),
            )
        }
        quickDockOverlay.onHomeClick = {
            noteUserInteraction()
            quickDrawer.selectTab(QuickDrawerTab.HOME)
            openQuickDrawer()
        }
        quickDockOverlay.onSpotifyClick = {
            noteUserInteraction()
            playSpotifyInBackgroundOrFallback()
        }
        quickDockOverlay.onSpotifyLongClick = {
            noteUserInteraction()
            openSpotifyApp()
        }
        quickDockOverlay.onRadioClick = {
            noteUserInteraction()
            quickDrawer.selectTab(QuickDrawerTab.MEDIA)
            openQuickDrawer()
        }
        quickDockOverlay.onStudioClick = {
            noteUserInteraction()
            openFaceStudio()
        }
        quickDockOverlay.onOpenNowPlaying = {
            noteUserInteraction()
            showingNowPlaying = true
            renderStandby()
        }
        quickDockOverlay.onMediaAction = { action ->
            noteUserInteraction()
            nowPlayingView.onAction?.invoke(action)
        }

        // Wire Standby HUD Bar callbacks
        hudBar.onTalkClick = {
            hudBar.hideNow()
            noteUserInteraction()
            startVoiceCallWithChecks()
        }
        hudBar.onBrightnessStep = { delta ->
            noteUserInteraction()
            adjustBrightness(delta)
        }
        hudBar.onVolumeStep = { up ->
            noteUserInteraction()
            adjustSystemVolume(up)
        }
        hudBar.onStudioClick = {
            hudBar.hideNow()
            noteUserInteraction()
            openFaceStudio()
        }
        hudBar.onFocusClick = {
            hudBar.hideNow()
            noteUserInteraction()
            focusPanelMinimized = false
            focusPanelView.render(EchoMuseRuntime.focus.state.value)
            focusPanelView.visibility = View.VISIBLE
        }
        hudBar.onDrawerClick = {
            hudBar.hideNow()
            noteUserInteraction()
            openQuickDrawer()
        }
        hudBar.onNightToggle = {
            noteUserInteraction()
            EchoMuseRuntime.toggleNightDim()
        }
        hudBar.onSettingsClick = {
            hudBar.hideNow()
            noteUserInteraction()
            onOpenSettings(SettingsCategory.MUSE_VOICE)
        }

        // Wire Face Studio overlay
        faceStudio.onSelectStyle = { style ->
            noteUserInteraction()
            currentStyle = style
            showingNowPlaying = false
            val cfgNow = IntegrationSettings.load(context)
            IntegrationSettings.save(context, cfgNow.copy(clockStyle = style.name))
            renderStandby()
            restartTickLoop()
        }
        faceStudio.onSelectSkin = { skin ->
            noteUserInteraction()
            currentSkin = skin
            val cfgNow = IntegrationSettings.load(context)
            IntegrationSettings.save(context, cfgNow.copy(clockSkin = skin.name))
            applyPaletteToAllPanels(ClockThemeEngine.palette(skin))
            renderStandby()
        }
        faceStudio.onToggleStyleEnabled = { style, enabled ->
            noteUserInteraction()
            val cfgNow = IntegrationSettings.load(context)
            val disabled = cfgNow.disabledClockStyles.toMutableSet()
            if (enabled) {
                disabled.remove(style.name)
            } else {
                val activeCount = ClockStyle.values().count { it.name !in disabled }
                if (activeCount > 1) {
                    disabled.add(style.name)
                }
            }
            IntegrationSettings.save(
                context,
                cfgNow.copy(
                    enabledClockStyles = emptyList(),
                    disabledClockStyles = disabled.toList(),
                ),
            )
        }
        faceStudio.onClose = {
            noteUserInteraction()
            renderStandby()
        }

        weatherDetailSheet.onDismiss = {
            noteUserInteraction()
        }

        // Wire NowPlayingView callbacks
        nowPlayingView.onBackClick = {
            noteUserInteraction()
            showingNowPlaying = false
            renderStandby()
        }
        nowPlayingView.onVolumeStep = { up ->
            noteUserInteraction()
            val radio = RadioStreamPlayer.state.value
            val bt = bluetoothMusic.state.value
            val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
            val haMedia = EchoMuseRuntime.haMedia
            val cfgNow = IntegrationSettings.load(context)
            val radioActive = radioSessionActive || radio.playing || radio.buffering
            val btActive = bt.connected && (bt.playing || bt.title.isNotBlank())
            val haActive = !radioActive && !btActive &&
                ha != null && ha.state == "playing" &&
                cfgNow.haMediaEntity.isNotBlank() && haMedia != null
            if (haActive) {
                uiScope.launch(Dispatchers.IO) {
                    runCatching { haMedia!!.volumeStep(if (up) 0.08 else -0.08) }
                }
            } else {
                adjustSystemVolume(up)
                if (showingNowPlaying) renderNowPlaying()
            }
        }
        nowPlayingView.onAction = { action ->
            val radio = RadioStreamPlayer.state.value
            val bt = bluetoothMusic.state.value
            if (radioSessionActive || radio.playing || radio.buffering) {
                when (action) {
                    "toggle", "pause", "stop" -> {
                        radioSessionActive = false
                        RadioStreamPlayer.stop()
                        if (showingNowPlaying) renderNowPlaying() else renderStandby()
                    }
                    "next", "previous" -> {
                        val stations = radioStations
                        if (stations.isNotEmpty()) {
                            radioSessionActive = true
                            val idx = stations.indexOfFirst { it.name == radio.stationName }
                                .takeIf { it >= 0 } ?: currentRadioIndex
                            val step = if (action == "next") 1 else -1
                            currentRadioIndex = (idx + step + stations.size) % stations.size
                            val station = stations[currentRadioIndex]
                            RadioStreamPlayer.play(context, station.url, station.name)
                            if (showingNowPlaying) renderNowPlaying() else renderStandby()
                        }
                    }
                }
            } else if (bt.connected && (bt.playing || bt.title.isNotBlank())) {
                when (action) {
                    "toggle" -> bluetoothMusic.toggle()
                    "play" -> bluetoothMusic.play()
                    "pause", "stop" -> bluetoothMusic.pause()
                    "next" -> bluetoothMusic.next()
                    "previous" -> bluetoothMusic.previous()
                }
            } else {
                val local = EchoMuseRuntime.mediaTracker.stateFlow.value
                val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
                val haMedia = EchoMuseRuntime.haMedia
                val cfgNow = IntegrationSettings.load(context)
                val haPlaying = ha != null && ha.state == "playing" && cfgNow.haMediaEntity.isNotBlank() && haMedia != null
                if (haPlaying) {
                    uiScope.launch(Dispatchers.IO) {
                        runCatching { haMedia!!.control(action) }
                    }
                } else if (local.active) {
                    EchoMuseRuntime.mediaTracker.sendAction(action)
                } else if (cfgNow.haMediaEntity.isNotBlank() && haMedia != null) {
                    uiScope.launch(Dispatchers.IO) {
                        runCatching { haMedia.control(action) }
                    }
                } else {
                    EchoMuseRuntime.mediaTracker.sendAction(action)
                }
            }
        }

        cardView.onButtonClick = { cardId, buttonId ->
            EchoMuseRuntime.extendedCommands.dismissActiveCard()
            when (buttonId) {
                "briefing_muse" -> EchoMuseRuntime.startVoiceCall()
                "briefing_radio" -> {
                    radioStations.firstOrNull()?.let { st ->
                        radioSessionActive = true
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

        // Wire QuickDrawer 2.0
        quickDrawer.setRadioStations(radioStations)
        quickDrawer.onToggleHaEntity = { entityId ->
            uiScope.launch(Dispatchers.IO) {
                runCatching { EchoMuseRuntime.haClient?.toggleLocalEntity(entityId) }
            }
        }
        quickDrawer.onSetLightBrightness = { entityId, pct ->
            uiScope.launch(Dispatchers.IO) {
                runCatching { EchoMuseRuntime.haClient?.setLightBrightness(entityId, pct) }
            }
        }
        quickDrawer.onSetLightColorTemp = { entityId, kelvin ->
            uiScope.launch(Dispatchers.IO) {
                runCatching { EchoMuseRuntime.haClient?.setLightColorTemp(entityId, kelvin) }
            }
        }
        quickDrawer.onSetClimateTemperature = { entityId, temp ->
            uiScope.launch(Dispatchers.IO) {
                runCatching { EchoMuseRuntime.haClient?.setClimateTemperature(entityId, temp) }
            }
        }
        quickDrawer.onControlCover = { entityId, action ->
            val mapped = when (action.trim().lowercase(Locale.ROOT)) {
                "open" -> "open_cover"
                "stop" -> "stop_cover"
                "close" -> "close_cover"
                else -> action
            }
            uiScope.launch(Dispatchers.IO) {
                runCatching { EchoMuseRuntime.haClient?.controlCover(entityId, mapped) }
            }
        }
        quickDrawer.onPlayRadio = { name, url ->
            radioSessionActive = true
            quickDrawer.setPlayingRadio(url, true)
            RadioStreamPlayer.play(context, url, name)
        }
        quickDrawer.onStopRadio = {
            radioSessionActive = false
            quickDrawer.setPlayingRadio("", false)
            RadioStreamPlayer.stop()
        }
        quickDrawer.onSearchRadio = { query ->
            uiScope.launch {
                val results = withContext(Dispatchers.IO) {
                    runCatching { RadioBrowserClient.search(query) }.getOrDefault(emptyList())
                }
                quickDrawer.setRadioSearchResults(results)
            }
        }
        quickDrawer.onSaveRadioStation = { station ->
            val cleanUrl = station.url.trim()
            if (cleanUrl.isNotEmpty() && radioStations.none { it.url == cleanUrl }) {
                val updated = radioStations + QuickRadioStation(station.name.trim(), cleanUrl)
                saveRadioStations(updated)
            }
        }
        quickDrawer.onRemoveRadioStation = { url ->
            val updated = radioStations.filterNot { it.url == url }
            saveRadioStations(updated)
        }
        quickDrawer.onDeleteAlarm = { id -> AlarmScheduler.delete(context, id) }
        quickDrawer.onToggleAlarmEnabled = { id, enabled -> AlarmScheduler.setEnabled(context, id, enabled) }
        quickDrawer.onQuickTimerClick = { mins -> AlarmScheduler.setTimer(context, mins * 60, "${mins}m") }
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
        root.addView(weatherDetailSheet, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(faceStudio, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        applyPaletteToAllPanels(ClockThemeEngine.palette(currentSkin))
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
            restartTickLoop()
        } else if (!resumed) {
            musicLevel.listen(false)
        }
    }

    fun destroy() {
        musicLevel.end()
    }

    fun handleBack(): Boolean {
        if (faceStudio.visibility == View.VISIBLE) {
            faceStudio.close()
            return true
        }
        if (weatherDetailSheet.visibility == View.VISIBLE) {
            weatherDetailSheet.dismiss()
            return true
        }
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
        if (hudBar.isHudVisible()) {
            hudBar.hideNow()
            return true
        }
        if (showingNowPlaying) {
            showingNowPlaying = false
            renderStandby()
            return true
        }
        return false
    }

    fun onUiState(state: EchoMuseUiState) {
        lastState = state
        hudBar.setNightActive(state.nightDimEnabled)
        val showEnhancedStandby = state.effectiveStage == ScreenStage.STANDBY &&
            !state.wakeTuning &&
            state.suspendedVmId == null &&
            state.callPhase == CallPhase.IDLE
        val wasVisible = standbyLayer.visibility == View.VISIBLE
        standbyLayer.visibility = if (showEnhancedStandby) View.VISIBLE else View.GONE
        if (!showEnhancedStandby) {
            musicLevel.listen(false)
            hudBar.hideNow()
            if (state.effectiveStage == ScreenStage.CALL) {
                if (faceStudio.visibility == View.VISIBLE) faceStudio.close()
                if (weatherDetailSheet.visibility == View.VISIBLE) weatherDetailSheet.dismiss()
                if (quickDrawer.visibility == View.VISIBLE) quickDrawer.close()
                if (cardView.visibility == View.VISIBLE) EchoMuseRuntime.extendedCommands.dismissActiveCard()
                if (focusPanelView.visibility == View.VISIBLE) {
                    focusPanelMinimized = true
                    focusPanelView.visibility = View.GONE
                }
                showingNowPlaying = false
            }
        } else {
            renderStandby()
            if (!wasVisible) restartTickLoop()
        }
    }

    fun refreshVisibility() {
        onUiState(lastState)
    }

    private fun isStandbyInteractive(): Boolean =
        lastState.effectiveStage == ScreenStage.STANDBY &&
            quickDrawer.visibility != View.VISIBLE &&
            faceStudio.visibility != View.VISIBLE &&
            weatherDetailSheet.visibility != View.VISIBLE

    private fun startVoiceCallWithChecks() {
        when {
            lastState.errorSeverity == ErrorSeverity.AUTH_REQUIRED -> {
                EchoMuseRuntime.openSetupStep(2)
            }
            lastState.errorSeverity == ErrorSeverity.NETWORK_WARNING -> {
                EchoMuseRuntime.reconnectNow()
            }
            lastState.hardwareMicMuted -> {
                Toast.makeText(context, R.string.standby_action_unmute_top, Toast.LENGTH_SHORT).show()
            }
            else -> {
                EchoMuseRuntime.startVoiceCall()
            }
        }
    }

    private fun openQuickDrawer() {
        quickDrawer.open()
        uiScope.launch(Dispatchers.IO) {
            runCatching { EchoMuseRuntime.haClient?.refreshDashboardEntities() }
        }
    }

    private fun openFaceStudio() {
        val cfg = IntegrationSettings.load(context)
        faceStudio.open(currentStyle, currentSkin, resolveEnabledStyles(cfg).toSet())
    }

    private fun resolveEnabledStyles(cfg: EchoMuseConfig): List<ClockStyle> {
        val disabled = cfg.disabledClockStyles.toSet()
        val enabled = ClockStyle.values().filter { it.name !in disabled }
        return if (enabled.isNotEmpty()) enabled else ClockStyle.values().toList()
    }

    private fun applyPaletteToAllPanels(palette: ThemePalette) {
        quickDrawer.applyPalette(palette)
        focusPanelView.applyPalette(palette)
        hudBar.applyPalette(palette)
        quickDockOverlay.applyPalette(palette)
        if (metersView.visibility == View.VISIBLE) {
            metersView.setBoard(
                EchoMuseRuntime.metersServer.boardFlow.value?.let(::parseMetersBoard),
                palette,
            )
        }
        if (nowPlayingView.visibility == View.VISIBLE) {
            renderNowPlaying()
        }
        if (weatherDetailSheet.visibility == View.VISIBLE) {
            weatherDetailSheet.show(
                IntegrationSettings.load(context).weatherCityName,
                EchoMuseRuntime.openMeteo.forecastFlow.value,
                palette,
            )
        }
    }

    private fun adjustBrightness(delta: Float) {
        val activity = context as? Activity
        val window = activity?.window
        val currentFraction = window?.attributes?.screenBrightness?.takeIf { it >= 0f }
            ?: runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            }.getOrDefault(0.5f)
        val next = (currentFraction + delta).coerceIn(0.05f, 1.0f)
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = next
            window.attributes = lp
        }
        runCatching {
            if (Settings.System.canWrite(context)) {
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    (next * 255f).roundToInt().coerceIn(12, 255),
                )
            }
        }
    }

    private fun adjustSystemVolume(up: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (EchoMuseRuntime.state.value.callPhase != CallPhase.IDLE &&
                io.echomuse.app.audio.VoiceOutput.apart
            ) {
                io.echomuse.app.audio.CallVolume.step(context, up)
            } else {
                val dir = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                io.echomuse.app.audio.CallVolume.syncVoice(context)
            }
        }
    }

    private fun currentSystemVolumePercent(): Int? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val max = io.echomuse.app.audio.CallVolume.top(am)
        if (max <= 0) return null
        val cur = io.echomuse.app.audio.CallVolume.currentLevel(context)
        return ((cur.toFloat() / max.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun cycleStandbyPage(delta: Int) {
        val cfg = IntegrationSettings.load(context)
        val enabledList = resolveEnabledStyles(cfg)
        val mediaActive = isAnyMediaActive()
        if (!showingNowPlaying && mediaActive && delta > 0 && currentStyle == ClockStyle.USAGE_METERS) {
            showingNowPlaying = true
            renderStandby()
            return
        }
        if (showingNowPlaying) {
            showingNowPlaying = false
            currentStyle = ClockThemeEngine.nextStyle(currentStyle, delta, enabledList)
        } else {
            currentStyle = ClockThemeEngine.nextStyle(currentStyle, delta, enabledList)
        }
        IntegrationSettings.save(context, cfg.copy(clockStyle = currentStyle.name))

        val slidePx = (if (delta > 0) -24f else 24f) * context.resources.displayMetrics.density
        clockView.animate().cancel()
        clockView.alpha = 0.35f
        clockView.translationX = burnInOffsetX + slidePx
        renderStandby()
        clockView.animate()
            .alpha(targetStandbyAlpha())
            .translationX(burnInOffsetX)
            .setDuration(180L)
            .start()
        restartTickLoop()
    }

    private fun isAnyMediaActive(): Boolean {
        val radio = RadioStreamPlayer.state.value
        val bt = bluetoothMusic.state.value
        val local = EchoMuseRuntime.mediaTracker.stateFlow.value
        val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
        return radioSessionActive ||
            radio.playing ||
            radio.buffering ||
            (bt.connected && (bt.playing || bt.title.isNotBlank())) ||
            local.active ||
            (ha != null && ha.state == "playing")
    }

    private fun restartTickLoop() {
        tickJob?.cancel()
        tickJob = uiScope.launch {
            while (isActive) {
                if (activityResumed && standbyLayer.visibility == View.VISIBLE) {
                    renderStandby()
                    applyAntiBurnInMotion()
                }
                val nowMs = System.currentTimeMillis()
                val alarms = AlarmScheduler.alarmsFlow.value
                val effectiveStyle = resolveEffectiveStyle(alarms, nowMs)
                val activeTimerPresent = hasActiveTimer(alarms, nowMs)
                val waitMs = if (ClockThemeEngine.needsSecondTicks(effectiveStyle) || activeTimerPresent) {
                    (1_000L - (nowMs % 1_000L)).coerceIn(250L, 1_000L)
                } else {
                    (60_000L - (nowMs % 60_000L)).coerceIn(1_000L, 60_000L)
                }
                delay(waitMs)
            }
        }
    }

    private fun startObservers() {
        restartTickLoop()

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
            var lastPhase = FocusPhase.IDLE
            EchoMuseRuntime.focus.state.collect { fState ->
                focusPanelView.render(fState)
                if (fState.phase != lastPhase) {
                    if (fState.isActive || fState.phase == FocusPhase.COMPLETED) {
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
        // Scheduled alarms & timers list for QuickDrawer + adaptive tick check
        uiScope.launch {
            AlarmScheduler.alarmsFlow.collect { alarms ->
                val items = alarms.map { alarm ->
                    val timeLabel = if (alarm.hour != null) {
                        String.format(Locale.ROOT, "%02d:%02d", alarm.hour, alarm.minute)
                    } else {
                        DateUtils.formatDateTime(context, alarm.at, DateUtils.FORMAT_SHOW_TIME)
                    }
                    QuickAlarmItem(
                        id = alarm.id,
                        timeText = timeLabel,
                        label = alarm.label,
                        enabled = alarm.enabled,
                        isTimer = alarm.isTimer,
                    )
                }
                quickDrawer.setAlarms(items)
                val timerActive = hasActiveTimer(alarms, System.currentTimeMillis())
                if (timerActive != lastTimerActive) {
                    lastTimerActive = timerActive
                    restartTickLoop()
                }
                if (standbyLayer.visibility == View.VISIBLE) {
                    renderStandby()
                }
            }
        }
        // Home Assistant quick entities + weather + media
        EchoMuseRuntime.haClient?.let { ha ->
            uiScope.launch {
                ha.quickEntitiesFlow.collect { list ->
                    quickDrawer.setHaEntities(
                        list.map { e ->
                            val isOn = e.state.equals("on", true) || e.state.equals("playing", true)
                            QuickHaEntity(
                                entityId = e.entityId,
                                label = e.friendlyName,
                                state = e.state,
                                isOn = isOn,
                                brightness = e.brightness,
                                colorTempKelvin = e.colorTempKelvin,
                                supportsBrightness = e.supportsBrightness,
                                supportsColorTemp = e.supportsColorTemp,
                                currentTemperature = e.currentTemperature,
                                targetTemperature = e.targetTemperature,
                                coverPosition = e.coverPosition,
                                unitOfMeasurement = e.unitOfMeasurement,
                            )
                        },
                    )
                }
            }
            uiScope.launch {
                ha.weatherFlow.collect { if (standbyLayer.visibility == View.VISIBLE) renderStandby() }
            }
            uiScope.launch {
                ha.mediaFlow.collect {
                    if (standbyLayer.visibility == View.VISIBLE) {
                        if (showingNowPlaying) renderNowPlaying() else renderStandby()
                    }
                }
            }
        }
        uiScope.launch {
            EchoMuseRuntime.mediaTracker.stateFlow.collect {
                if (standbyLayer.visibility == View.VISIBLE) {
                    if (showingNowPlaying) renderNowPlaying() else renderStandby()
                }
            }
        }
        uiScope.launch {
            RadioStreamPlayer.state.collect { rs ->
                val active = rs.playing || rs.buffering
                if (!active) {
                    radioSessionActive = false
                }
                quickDrawer.setPlayingRadio(rs.streamUrl, active)
                if (standbyLayer.visibility == View.VISIBLE) {
                    if (showingNowPlaying) renderNowPlaying() else renderStandby()
                }
            }
        }
        uiScope.launch {
            bluetoothMusic.state.collect {
                if (standbyLayer.visibility == View.VISIBLE) {
                    if (showingNowPlaying) renderNowPlaying() else renderStandby()
                }
            }
        }
        uiScope.launch {
            bluetoothMusic.artwork.collect {
                if (standbyLayer.visibility == View.VISIBLE) {
                    if (showingNowPlaying) renderNowPlaying() else if (currentStyle == ClockStyle.MUSE_DOCK) renderStandby()
                }
            }
        }
        uiScope.launch {
            EchoMuseRuntime.openMeteo.forecastFlow.collect { snapshot ->
                updateForecastCache(snapshot)
                if (weatherDetailSheet.visibility == View.VISIBLE) {
                    weatherDetailSheet.show(
                        IntegrationSettings.load(context).weatherCityName,
                        snapshot,
                        ClockThemeEngine.palette(currentSkin),
                    )
                }
                if (standbyLayer.visibility == View.VISIBLE) renderStandby()
            }
        }
    }

    private fun updateForecastCache(meteo: ForecastSnapshot) {
        cachedForecastUi = meteo.days.map { d ->
            ForecastDayUi(d.dayLabel, d.icon.name, d.maxTemp, d.minTemp, d.precipProb)
        }
        cachedHourlyUi = meteo.hourly
    }

    private fun hasActiveTimer(alarms: List<Alarm>, nowMs: Long): Boolean =
        alarms.any { it.enabled && it.isTimer && it.at > nowMs }

    private fun formatActiveTimerBadge(alarms: List<Alarm>, nowMs: Long): String {
        val nearest = alarms
            .filter { it.enabled && it.isTimer && it.at > nowMs }
            .minByOrNull { it.at } ?: return ""
        val remainingSec = ((nearest.at - nowMs + 999L) / 1_000L).coerceAtLeast(0L)
        val mins = remainingSec / 60L
        val secs = remainingSec % 60L
        return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }

    private fun resolveEffectiveStyle(alarms: List<Alarm>, nowMs: Long): ClockStyle {
        val sunrise = AlarmTimes.sunriseProgress(alarms, nowMs)
        val idleMs = SystemClock.elapsedRealtime() - lastInteractionElapsedMs
        val enterScreensaver = idleMs >= 180_000L && sunrise == 0f && !showingNowPlaying
        return when {
            lastState.nightDimEnabled && sunrise == 0f -> ClockStyle.NIGHT_RED
            enterScreensaver -> {
                val slot = ((nowMs / 120_000L) % safeScreensaverStyles.size).toInt()
                safeScreensaverStyles[slot]
            }
            else -> currentStyle
        }
    }

    private fun renderStandby() {
        val now = LocalDateTime.now()
        val nowMs = System.currentTimeMillis()
        val cfg = IntegrationSettings.load(context)
        val alarms = AlarmScheduler.alarmsFlow.value
        val sunrise = AlarmTimes.sunriseProgress(alarms, nowMs)
        val nextAlarm = alarms.firstOrNull { it.enabled }?.let {
            val t = DateUtils.formatDateTime(
                context,
                it.at,
                DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY,
            )
            if (it.label.isNotEmpty()) "$t · ${it.label}" else t
        }.orEmpty()
        val activeTimerBadge = formatActiveTimerBadge(alarms, nowMs)
        val weather = EchoMuseRuntime.haClient?.weatherFlow?.value
        val meteo = EchoMuseRuntime.openMeteo.forecastFlow.value
        val lastCard = LastCardStore.current()
        val idleMs = SystemClock.elapsedRealtime() - lastInteractionElapsedMs
        val enterScreensaver = idleMs >= 180_000L && sunrise == 0f && !showingNowPlaying
        burnInScreensaverActive = enterScreensaver

        val effectiveStyle = resolveEffectiveStyle(alarms, nowMs)
        val effectiveSkin = when {
            effectiveStyle == ClockStyle.NIGHT_RED -> ClockSkin.NIGHT_RED
            enterScreensaver -> ClockSkin.OBSIDIAN
            else -> currentSkin
        }
        // Swap MUSE_HUB left/right columns every 2 minutes while active so the circular avatar never dwells on one side
        val mirrored = ((nowMs / 120_000L) % 2L) == 1L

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
        val avatarBmp = loadAvatarBitmapIfChanged()
        val photoBmp = loadPhotoBitmapIfNeeded(effectiveStyle, nowMs)
        val emotion = inferEmotionFromContext(
            isNightOrAsleep = lastState.nightDimEnabled || enterScreensaver,
            callPhaseName = lastState.callPhase.name,
            transcriptSnippet = lastState.transcriptText,
        )
        val expressionBmp = if (effectiveStyle == ClockStyle.MUSE_STAGE) {
            expressionCache.setEmotion(emotion)
        } else {
            null
        }
        val nowPlayingSummary = buildNowPlayingSummary()

        if (showingNowPlaying && !isAnyMediaActive()) {
            showingNowPlaying = false
        }
        if (showingNowPlaying && isAnyMediaActive()) {
            clockView.visibility = View.GONE
            metersView.visibility = View.GONE
            quickDockOverlay.updateState(
                showDock = false,
                showMiniPlayer = false,
                isMuted = lastState.hardwareMicMuted || !lastState.wakeWordEnabled,
                isNight = lastState.nightDimEnabled,
                nowPlaying = NowPlayingUi(),
                suppressAll = true,
            )
            nowPlayingView.visibility = View.VISIBLE
            renderNowPlaying()
            return
        }

        nowPlayingView.visibility = View.GONE
        if (effectiveStyle == ClockStyle.USAGE_METERS) {
            quickDockOverlay.updateState(
                showDock = false,
                showMiniPlayer = false,
                isMuted = lastState.hardwareMicMuted || !lastState.wakeWordEnabled,
                isNight = lastState.nightDimEnabled,
                nowPlaying = NowPlayingUi(),
                suppressAll = true,
            )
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
        hudBar.setNightActive(lastState.nightDimEnabled)

        val surfacedBody = when {
            lastState.errorSeverity != ErrorSeverity.NONE && lastState.errorMessage.isNotBlank() ->
                lastState.errorMessage
            lastCard?.text?.isNotEmpty() == true -> lastCard.text
            else -> lastState.pinnedNotice
        }
        val activeLocale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val dateFmt = DateTimeFormatter.ofPattern(
            context.getString(R.string.standby_date_pattern),
            activeLocale,
        )
        val isMuseDock = effectiveStyle == ClockStyle.MUSE_DOCK
        val suppressDock = enterScreensaver || showingNowPlaying || !isMuseDock
        val nowPlayingUi = buildNowPlayingUi()
        val effectiveMirrored = mirrored && !isMuseDock

        val localAudioPlaying = RadioStreamPlayer.state.value.playing ||
            (bluetoothMusic.state.value.connected && bluetoothMusic.state.value.playing) ||
            EchoMuseRuntime.mediaTracker.stateFlow.value.playing
        musicLevel.listen(
            activityResumed &&
                standbyLayer.visibility == View.VISIBLE &&
                !showingNowPlaying &&
                effectiveStyle == ClockStyle.VU_METER &&
                localAudioPlaying,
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
                forecastDays = cachedForecastUi,
                avatarBitmap = avatarBmp,
                nowPlayingLine = nowPlayingSummary,
                nowPlayingActive = nowPlayingSummary.isNotEmpty(),
                mirrored = effectiveMirrored,
                hourlyForecast = cachedHourlyUi,
                photoBitmap = photoBmp,
                voiceLevel = VoiceLevel.current(),
                emotion = emotion,
                expressionBitmap = expressionBmp,
                weatherLat = cfg.weatherLat,
                analogSweepSeconds = cfg.analogSweepSeconds,
                activeTimerBadge = activeTimerBadge,
                hour24 = now.hour,
                dayOfYear = now.dayOfYear,
                dynamicBackground = cfg.dynamicBackgroundEnabled,
            ),
        )
        quickDockOverlay.updateState(
            showDock = isMuseDock && cfg.standbyDockEnabled,
            showMiniPlayer = cfg.standbyMiniPlayerEnabled && isMuseDock,
            isMuted = lastState.hardwareMicMuted || !lastState.wakeWordEnabled,
            isNight = lastState.nightDimEnabled,
            nowPlaying = nowPlayingUi,
            suppressAll = suppressDock,
        )
    }

    private fun playSpotifyInBackgroundOrFallback() {
        val radio = RadioStreamPlayer.state.value
        if (radioSessionActive || radio.playing || radio.buffering) {
            radioSessionActive = false
            RadioStreamPlayer.stop()
        }
        val spotifyPackages = setOf("com.spotify.music", "com.spotify.lite")
        if (EchoMuseRuntime.mediaTracker.togglePackage(spotifyPackages)) {
            renderStandby()
            return
        }
        val pm = context.packageManager
        val installedPkg = spotifyPackages.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
        if (installedPkg != null) {
            if (dispatchMediaPlayToPackage(installedPkg)) {
                renderStandby()
                return
            }
            val audioManager = context.getSystemService(android.media.AudioManager::class.java)
            if (audioManager != null) {
                val now = android.os.SystemClock.uptimeMillis()
                audioManager.dispatchMediaKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0),
                )
                audioManager.dispatchMediaKeyEvent(
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0),
                )
                renderStandby()
                return
            }
            openSpotifyApp()
            return
        }
        val cfg = IntegrationSettings.load(context)
        val haMedia = EchoMuseRuntime.haMedia
        if (haMedia != null && cfg.haMediaEntity.isNotBlank()) {
            uiScope.launch(Dispatchers.IO) {
                val res = runCatching { haMedia.control("toggle") }
                withContext(Dispatchers.Main) {
                    if (res.isFailure) {
                        android.widget.Toast.makeText(
                            context,
                            R.string.standby_spotify_unavailable,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    renderStandby()
                }
            }
            return
        }
        if (isAnyMediaActive()) {
            showingNowPlaying = true
            renderStandby()
        } else {
            android.widget.Toast.makeText(
                context,
                R.string.standby_spotify_unavailable,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun dispatchMediaPlayToPackage(pkg: String): Boolean {
        val pm = context.packageManager
        val queryIntent = android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
        val receivers = runCatching { pm.queryBroadcastReceivers(queryIntent, 0) }.getOrNull().orEmpty()
        val info = receivers.firstOrNull()?.activityInfo ?: return false
        val component = android.content.ComponentName(info.packageName, info.name)
        val now = android.os.SystemClock.uptimeMillis()
        return runCatching {
            val down = android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).apply {
                this.component = component
                putExtra(
                    android.content.Intent.EXTRA_KEY_EVENT,
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0),
                )
            }
            val up = android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).apply {
                this.component = component
                putExtra(
                    android.content.Intent.EXTRA_KEY_EVENT,
                    android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0),
                )
            }
            context.sendBroadcast(down)
            context.sendBroadcast(up)
            true
        }.getOrDefault(false)
    }

    private fun openSpotifyApp() {
        radioSessionActive = false
        val pm = context.packageManager
        val spotifyIntent = pm.getLaunchIntentForPackage("com.spotify.music")
            ?: pm.getLaunchIntentForPackage("com.spotify.lite")
        if (spotifyIntent != null) {
            spotifyIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(spotifyIntent) }
        } else {
            android.widget.Toast.makeText(
                context,
                R.string.standby_spotify_unavailable,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun loadAvatarBitmapIfChanged(): Bitmap? {
        val file = lastState.avatarAssets.stillFile?.takeIf { it.isFile }
        val key = file?.let { "${it.absolutePath}:${it.lastModified()}" }
        if (key == cachedAvatarPath) return cachedAvatarBitmap
        cachedAvatarPath = key
        if (file == null) {
            cachedAvatarBitmap = null
            return null
        }
        val targetPath = file.absolutePath
        uiScope.launch(Dispatchers.IO) {
            val decoded = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(targetPath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 360) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(
                    targetPath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    },
                )
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (cachedAvatarPath == key) {
                    cachedAvatarBitmap = decoded
                    if (standbyLayer.visibility == View.VISIBLE) renderStandby()
                }
            }
        }
        return cachedAvatarBitmap
    }

    private fun loadPhotoBitmapIfNeeded(style: ClockStyle, nowMs: Long): Bitmap? {
        if (style != ClockStyle.PHOTO_FRAME) {
            cachedPhotoPath = null
            cachedPhotoBitmap = null
            return null
        }
        val slot = (nowMs / PHOTO_ROTATE_MS).coerceAtLeast(0L)
        val slotKey = "slot:$slot"
        if (slotKey == cachedPhotoPath) return cachedPhotoBitmap
        cachedPhotoPath = slotKey
        uiScope.launch(Dispatchers.IO) {
            val files = photosDir.listFiles()?.filter { f ->
                f.isFile && isSupportedPhotoExtension(f.name)
            }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
            val decoded = if (files.isNotEmpty()) {
                decodePhotoBitmap(files[(slot % files.size).toInt()])
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                if (cachedPhotoPath == slotKey) {
                    cachedPhotoBitmap = decoded
                    if (standbyLayer.visibility == View.VISIBLE) renderStandby()
                }
            }
        }
        return cachedPhotoBitmap
    }

    private fun decodePhotoBitmap(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        while ((srcW / (sample * 2)) >= PHOTO_MAX_W && (srcH / (sample * 2)) >= PHOTO_MAX_H) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        ) ?: return null

        if (decoded.width <= PHOTO_MAX_W &&
            decoded.height <= PHOTO_MAX_H &&
            decoded.config == Bitmap.Config.RGB_565
        ) {
            return decoded
        }

        val scale = minOf(
            PHOTO_MAX_W.toFloat() / decoded.width.toFloat(),
            PHOTO_MAX_H.toFloat() / decoded.height.toFloat(),
            1f,
        )
        val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.RGB_565)
        Canvas(scaled).drawBitmap(decoded, null, Rect(0, 0, dstW, dstH), null)
        if (!decoded.isRecycled) decoded.recycle()
        scaled
    }.getOrNull()

    private fun recycleCachedPhoto() {
        val old = cachedPhotoBitmap
        cachedPhotoPath = null
        cachedPhotoBitmap = null
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
    }

    private fun isSupportedPhotoExtension(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp")
    }

    private fun loadRadioStations(cfg: EchoMuseConfig): List<QuickRadioStation> {
        val custom = RadioBrowserClient.decodeStationList(cfg.customRadioStationsJson)
        return if (custom.isNotEmpty()) {
            custom.map { QuickRadioStation(it.name, it.url) }
        } else {
            defaultRadios
        }
    }

    private fun saveRadioStations(stations: List<QuickRadioStation>) {
        radioStations = stations
        quickDrawer.setRadioStations(stations)
        val encoded = RadioBrowserClient.encodeStationList(
            stations.map { RadioBrowserClient.RadioStation(it.name, it.url) },
        )
        val cfgNow = IntegrationSettings.load(context)
        IntegrationSettings.save(context, cfgNow.copy(customRadioStationsJson = encoded))
    }

    private fun buildNowPlayingSummary(): String {
        val radio = RadioStreamPlayer.state.value
        if (radio.playing) return "♫ ${radio.stationName.ifEmpty { "Radio" }}"
        val bt = bluetoothMusic.state.value
        if (bt.connected && bt.playing) {
            val parts = listOf(bt.title, bt.artist).filter { it.isNotBlank() }
            val label = if (parts.isNotEmpty()) parts.joinToString(" · ") else bt.deviceName.ifEmpty { "Bluetooth" }
            return "♫ $label"
        }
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
        nowPlayingView.render(buildNowPlayingUi(), ClockThemeEngine.palette(currentSkin))
    }

    private fun buildNowPlayingUi(): NowPlayingUi {
        val radio = RadioStreamPlayer.state.value
        val bt = bluetoothMusic.state.value
        val local = EchoMuseRuntime.mediaTracker.stateFlow.value
        val ha = EchoMuseRuntime.haClient?.mediaFlow?.value
        val sysVol = currentSystemVolumePercent()
        return when {
            radioSessionActive || radio.playing || radio.buffering -> NowPlayingUi(
                active = true,
                playing = radio.playing,
                title = radio.stationName.ifEmpty { context.getString(R.string.standby_internet_radio) },
                artist = when {
                    radio.buffering -> context.getString(R.string.standby_connecting)
                    radio.error.isNotBlank() -> radio.error
                    else -> context.getString(R.string.standby_live_radio)
                },
                source = "Radio",
                artwork = RadioStationArtwork.forStation(radio.stationName),
                volumePercent = sysVol,
            )
            bt.connected && (bt.playing || bt.title.isNotBlank()) -> NowPlayingUi(
                active = true,
                playing = bt.playing,
                title = bt.title.ifEmpty { bt.deviceName.ifEmpty { "Bluetooth" } },
                artist = bt.artist,
                album = bt.album,
                source = if (bt.deviceName.isNotBlank()) "Bluetooth · ${bt.deviceName}" else "Bluetooth",
                artwork = bluetoothMusic.artwork.value,
                durationMs = bt.durationMs,
                positionMs = bt.positionMs,
                positionUpdatedAtElapsedMs = bt.positionUpdatedAtElapsedMs,
                playbackSpeed = bt.playbackSpeed,
                volumePercent = sysVol,
            )
            ha != null && ha.state == "playing" -> {
                val updatedAtElapsed = if (ha.positionUpdatedAtMs > 0L) {
                    val ageMs = (System.currentTimeMillis() - ha.positionUpdatedAtMs).coerceAtLeast(0L)
                    (SystemClock.elapsedRealtime() - ageMs).coerceAtLeast(1L)
                } else {
                    0L
                }
                NowPlayingUi(
                    active = true,
                    playing = true,
                    title = ha.title.ifEmpty { ha.entityId },
                    artist = ha.artist,
                    album = ha.album,
                    source = "Home Assistant · Spotify",
                    artwork = ha.artwork,
                    durationMs = ((ha.durationSec ?: 0.0) * 1_000.0).toLong().coerceAtLeast(0L),
                    positionMs = ((ha.positionSec ?: 0.0) * 1_000.0).toLong().coerceAtLeast(0L),
                    positionUpdatedAtElapsedMs = updatedAtElapsed,
                    volumePercent = ha.volumeLevel?.let { (it * 100.0).roundToInt().coerceIn(0, 100) },
                )
            }
            local.active -> NowPlayingUi(
                active = true,
                playing = local.playing,
                title = local.title,
                artist = local.artist,
                album = local.album,
                source = when {
                    local.packageName.contains("spotify", ignoreCase = true) -> "Spotify"
                    else -> local.packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                },
                artwork = local.artwork,
                volumePercent = sysVol,
            )
            else -> NowPlayingUi(active = false)
        }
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
                applyPaletteToAllPanels(ClockThemeEngine.palette(currentSkin))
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
        radioStations = loadRadioStations(updated)
        quickDrawer.setRadioStations(radioStations)
        setKioskLauncherEnabled(updated.kioskLauncherEnabled)
        applyPaletteToAllPanels(ClockThemeEngine.palette(currentSkin))
        renderStandby()
        restartTickLoop()
    }

    private fun noteUserInteraction() {
        lastInteractionElapsedMs = SystemClock.elapsedRealtime()
        if (burnInScreensaverActive) {
            burnInScreensaverActive = false
            renderStandby()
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
     * 1) Auto-hides Standby HUD pill when entering screensaver mode.
     * 2) After 3 min idle, automatically enters Burn-In Standby Screensaver: cycles safe minimalist clock faces
     *    (OVERLAP -> ANALOG -> FLIP -> NIGHT_RED) every 2 min with NO bright static avatar, at 68% luminance (85% night).
     * 3) Smoothly shifts clock/meters every 60s along a non-repeating coprime path (11m X / 7m Y, ±14dp X, ±10dp Y).
     */
    private fun targetStandbyAlpha(): Float = when {
        !burnInScreensaverActive -> 1f
        lastState.nightDimEnabled -> 0.85f
        else -> 0.68f
    }

    private fun applyAntiBurnInMotion() {
        if (burnInScreensaverActive && hudBar.isHudVisible()) {
            hudBar.hideNow()
        }

        val targetClockAlpha = targetStandbyAlpha()
        if (abs(clockView.alpha - targetClockAlpha) > 0.05f) {
            clockView.animate().alpha(targetClockAlpha).setDuration(1_200L).start()
        }
        if (abs(metersView.alpha - targetClockAlpha) > 0.05f) {
            metersView.animate().alpha(targetClockAlpha).setDuration(1_200L).start()
        }

        if (!burnInScreensaverActive) {
            if (clockView.translationX != 0f || clockView.translationY != 0f) {
                clockView.animate().translationX(0f).translationY(0f).setDuration(300L).start()
                metersView.animate().translationX(0f).translationY(0f).setDuration(300L).start()
                burnInOffsetX = 0f
                burnInOffsetY = 0f
            }
            return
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
        burnInOffsetX = dx
        burnInOffsetY = dy

        clockView.animate().translationX(dx).translationY(dy).setDuration(1_400L).start()
        metersView.animate().translationX(dx * 0.7f).translationY(dy * 0.7f).setDuration(1_400L).start()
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

    private companion object {
        const val HUD_TIMEOUT_MS = 6_000L
        const val PHOTO_ROTATE_MS = 5 * 60_000L
        const val PHOTO_MAX_W = 960
        const val PHOTO_MAX_H = 480
    }
}
