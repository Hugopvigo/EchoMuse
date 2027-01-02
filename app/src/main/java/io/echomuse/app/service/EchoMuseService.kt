package io.echomuse.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import io.echomuse.app.alarms.AlarmRinger
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.audio.CallVolume
import io.echomuse.app.audio.LoudVoice
import io.echomuse.app.audio.LowLatencyEarcons
import io.echomuse.app.audio.MicPreampProcessor
import io.echomuse.app.audio.PlaybackEchoGuard
import io.echomuse.app.audio.RadioBrowserClient
import io.echomuse.app.audio.RadioStreamPlayer
import io.echomuse.app.audio.VoiceLevel
import io.echomuse.app.calls.IncomingCallController
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.EventStore
import io.echomuse.app.integrations.HaMediaController
import io.echomuse.app.integrations.HomeAssistantClient
import io.echomuse.app.integrations.IntegrationSettings
import io.echomuse.app.integrations.MetersHttpServer
import io.echomuse.app.integrations.OpenMeteoClient
import io.echomuse.app.integrations.SceneRunner
import io.echomuse.app.media.BluetoothMusic
import io.echomuse.app.media.MediaSessionTracker
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import io.github.muserooms.muse.protocol.sendChat
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.echomuse.app.R
import io.echomuse.app.audio.EarconPlayer
import io.echomuse.app.audio.MicSharing
import io.echomuse.app.audio.VoiceOutput
import io.echomuse.app.ui.MainActivity
import io.github.muserooms.muse.audio.AndroidPcm24kTrack
import io.github.muserooms.muse.audio.AndroidSoundPlayer
import io.github.muserooms.muse.audio.SoundPlayer
import io.github.muserooms.muse.audio.soundPlayCommand
import io.github.muserooms.muse.ble.AndroidBlePairingServer
import io.github.muserooms.muse.protocol.AuthRejectionGate
import io.github.muserooms.muse.protocol.AvatarAssets
import io.github.muserooms.muse.protocol.AvatarSync
import io.github.muserooms.muse.protocol.CallSilenceTimer
import io.github.muserooms.muse.protocol.Command
import io.github.muserooms.muse.protocol.CommandFailure
import io.github.muserooms.muse.protocol.CommandSlots
import io.github.muserooms.muse.protocol.DeviceDescription
import io.github.muserooms.muse.protocol.GadgetIdentity
import io.github.muserooms.muse.protocol.GadgetStateStore
import io.github.muserooms.muse.protocol.JsonType
import io.github.muserooms.muse.protocol.LinkOutcome
import io.github.muserooms.muse.protocol.LinkSession
import io.github.muserooms.muse.protocol.MuseApi
import io.github.muserooms.muse.protocol.MuseVmEntry
import io.github.muserooms.muse.protocol.EndCallResult
import io.github.muserooms.muse.protocol.RealtimeCall
import io.github.muserooms.muse.protocol.Parameter
import io.github.muserooms.muse.protocol.VoiceCall
import io.github.muserooms.muse.protocol.SavedPairing
import io.github.muserooms.muse.protocol.ServerHosts
import io.github.muserooms.muse.protocol.sendEndCall
import io.github.muserooms.muse.rtc.VideoCall
import io.github.muserooms.muse.video.AndroidH264SurfaceDecoder
import io.github.muserooms.muse.wakeword.PreRollFrameBuffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("StaticFieldLeak")
object EchoMuseRuntime {
    private const val TAG = "EchoMuse"
    private val runtimeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled background coroutine exception", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + runtimeExceptionHandler)
    private val _state = MutableStateFlow(EchoMuseUiState())
    val state: StateFlow<EchoMuseUiState> = _state.asStateFlow()
    internal val commandPermissions = CommandPermissions()

    private var appContext: Context? = null

    private fun s(resId: Int, fallback: String): String = AppStrings.get(appContext, resId, fallback)

    private fun sf(resId: Int, fallback: String, vararg args: Any): String =
        AppStrings.format(appContext, resId, fallback, *args)

    private fun mainChatNames(): Set<String> =
        setOfNotNull(appContext?.getString(R.string.chat_main), appContext?.getString(R.string.chat_main_full))

    private var store: GadgetStateStore? = null
    private var storeDir: File? = null
    private val soundPlayerLock = Any()
    private val soundInterruptions = AtomicLong()
    private val commandSlots = CommandSlots()
    internal val playbackEchoGuard = PlaybackEchoGuard().also { guard ->
        LowLatencyEarcons.onPlaybackStarted = { durationMs -> guard.markPlaybackFor(durationMs) }
    }
    private var soundPlayer: SoundPlayer? = null
    internal var soundPlayerFactory: () -> SoundPlayer = ::AndroidSoundPlayer
    private var bleServer: AndroidBlePairingServer? = null
    private var pairingCountdownJob: Job? = null
    private val nextControlSessionSeq = AtomicLong(0L)
    private data class OwnedControlSession(
        val ownerKey: String,
        val session: LinkSession,
        val seq: Long,
    )

    private fun GadgetStateStore.matchesPairing(pairingId: String): Boolean =
        loadPairing()?.pairingId == pairingId

    private fun obtainSoundPlayer(): SoundPlayer = synchronized(soundPlayerLock) {
        val current = soundPlayer
        if (current != null && current.state != SoundPlayer.State.CLOSED) {
            current
        } else {
            soundPlayerFactory().also { soundPlayer = it }
        }
    }

    internal val runtimeSoundPlayer: SoundPlayer = object : SoundPlayer {
        override val interruptions get() = soundInterruptions.get()
        override val state: SoundPlayer.State
            get() {
                if (isCallActive) return SoundPlayer.State.BUSY
                if (isMediaMuted()) return SoundPlayer.State.MUTED
                return synchronized(soundPlayerLock) {
                    soundPlayer?.state?.takeIf { it != SoundPlayer.State.CLOSED } ?: SoundPlayer.State.IDLE
                }
            }

        override suspend fun play(mp3: ByteArray, limitMs: Int, beforeStart: () -> Unit): Int {
            var started = false
            return try {
                obtainSoundPlayer().play(mp3, limitMs) {
                    if (isCallActive) throw CommandFailure("interrupted", "Call started")
                    if (isMediaMuted()) throw CommandFailure("muted", "Sound is muted")
                    beforeStart()
                    playbackEchoGuard.beginPlayback()
                    started = true
                }
            } finally {
                if (started) playbackEchoGuard.endPlayback()
            }
        }
    }

    private fun isMediaMuted(): Boolean {
        val audio = appContext?.getSystemService(AudioManager::class.java) ?: return false
        return audio.isStreamMute(AudioManager.STREAM_MUSIC) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }

    internal fun closeSoundPlayer() {
        val current = synchronized(soundPlayerLock) {
            soundInterruptions.incrementAndGet()
            soundPlayer.also { soundPlayer = null }
        }
        try {
            (current as? Closeable)?.close()
        } catch (_: Exception) {
        }
    }

    private var linkLoopJob: Job? = null
    private var linkStopDeferred: CompletableDeferred<Unit>? = null
    private val activeControlLink = AtomicReference<OwnedControlSession?>(null)
    @Volatile
    private var activeLinkOwnerKey: String = ""
    @Volatile
    private var avatarSyncOwnerKey: String = ""
    private var tokenRotateJob: Job? = null

    private val callLock = Any()
    private var nextCallGen: Long = 0L
    @Volatile
    private var activeCallGen: Long = 0L
    @Volatile
    private var activeCallOwnerKey: String = ""
    private var activeCallJob: Job? = null
    @Volatile
    private var closingCallJob: Job? = null
    @Volatile
    private var closingSinceElapsedMs: Long = 0L
    @Volatile
    private var micSharing: MicSharing? = null

    private fun isCallClosingBlocking(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val job = closingCallJob ?: return false
        if (job.isCompleted) {
            closingCallJob = null
            return false
        }
        // Never let a stuck close (e.g. hanging DNS) block wake-word listening or new calls past 8s,
        // and actively cancel the stuck job so it cannot overlap with a new call.
        if (nowElapsedMs - closingSinceElapsedMs >= 8_000L) {
            job.cancel()
            closingCallJob = null
            return false
        }
        return true
    }

    private val pendingEndCalls = PendingEndCalls(
        currentOwner = { store?.let { it.loadPairing()?.pairingId.orEmpty() } },
    )
    // Text as shown, so the warning is still recognized after a device locale change.
    @Volatile
    private var endWarningText: String = ""
    private val endCallFlushMutex = Mutex()
    private val tokenRotationMutex = Mutex()
    @Volatile private var pendingEndCallRetryJob: Job? = null

    private val links = LinkCoordinator(
        scope, { store }, { _state.value.linkConnected }, { isCallActive },
        ::isNetworkOnline, ::buildDeviceDescription,
    )
    private const val POST_HANGUP_GUARD_MS = 800L
    private const val WAKE_CHIME_MUTE_MS = LowLatencyEarcons.WAKE_MUTE_WINDOW_MS
    private const val READY_CHIME_MUTE_MS = LowLatencyEarcons.READY_MUTE_WINDOW_MS
    private const val AVATAR_SYNC_INTERVAL_MS = 60_000L
    private const val CALL_LIMIT_SEC = 300.0
    internal val SILENCE_WAITS = listOf(
        // (initialWaitMs, afterStatementMs, afterQuestionMs)
        Triple(7_000L, 10_000L, 18_000L), // 0: Fast (10s)
        Triple(7_000L, 15_000L, 25_000L), // 1: Normal (15s)
        Triple(8_000L, 25_000L, 40_000L), // 2: Relaxed (25s)
    )
    private const val CALL_AVATAR_SYNC_INTERVAL_MS = 10_000L

    val eventStore = EventStore().apply {
        onForwardRequested = { forwardPendingEvents() }
    }
    val metersServer = MetersHttpServer()
    val mediaTracker = MediaSessionTracker()
    val bluetoothMusic = BluetoothMusic()
    val openMeteo = OpenMeteoClient(scope)
    @Volatile var quickActions: QuickActions? = null
        private set
    val focus = FocusSessionController(scope) { phase, label, completedBlocks ->
        LowLatencyEarcons.playReady()
        wakeDisplayAndBringToFront()
        eventStore.emit(
            "focus.completed",
            JSONObject()
                .put("phase", phase.name.lowercase())
                .put("label", label)
                .put("completed_blocks", completedBlocks),
            requestForward = true,
        )
    }
    private val ambientLight = AmbientLightController()
    @Volatile var haClient: HomeAssistantClient? = null
        private set
    @Volatile var haMedia: HaMediaController? = null
        private set
    @Volatile private var sceneRunner: SceneRunner? = null
    internal val extendedCommands = ExtendedCommandRouter(
        appContext = { appContext },
        haClient = { haClient },
        haMedia = { haMedia },
        eventStore = eventStore,
        sceneRunner = { sceneRunner },
        configProvider = { appContext?.let { IntegrationSettings.load(it) } ?: EchoMuseConfig() },
        focusController = focus,
        ownerGuard = { store?.loadPairing() != null },
    )

    @Volatile
    private var currentCall: RealtimeCall? = null
    private var avatarSyncJob: Job? = null
    private var avatarSyncLoopJob: Job? = null
    private val h264Decoder = AndroidH264SurfaceDecoder(
        onFirstFrameRendered = { w, h ->
            Log.i(TAG, "First live H.264 character frame rendered (${w}x${h})")
            _state.update { s ->
                if (isCallActive && s.callPhase != CallPhase.IDLE) {
                    s.copy(liveVideoActive = true, liveVideoWidth = w, liveVideoHeight = h)
                } else s
            }
        },
        onVideoSizeChanged = { w, h ->
            _state.update { s ->
                if (isCallActive && s.callPhase != CallPhase.IDLE) {
                    s.copy(liveVideoWidth = w, liveVideoHeight = h)
                } else s
            }
        },
    )
    private val preRollBuffer = PreRollFrameBuffer()
    private val wakeCalls = WakeCallGuard()

    @Volatile private var cachedMicGainDb: Int = MicPreampProcessor.defaultGainDbForDevice()

    private val capture = AudioCaptureLoop(
        scope, _state, preRollBuffer, wakeCalls, { isCallActive },
        { !isCallClosingBlocking() && !pendingEndCalls.paused && !AlarmRinger.isRinging && IncomingCallController.ringingFlow.value == null },
        { micSharing?.taken() == true },
        { cachedMicGainDb },
        { playbackEchoGuard.isPlayingOrInEchoTail() },
        { generation -> startVoiceCall(wakeGeneration = generation) },
    ) {
        hangupCall("input_overflow")
        _state.update {
            it.copy(
                errorSeverity = ErrorSeverity.NETWORK_WARNING,
                errorMessage = s(R.string.error_input_overflow, "Recording buffer limit exceeded while waiting for call connection"),
            )
        }
    }

    private val isCallActive: Boolean
        get() = activeCallGen != 0L

    internal val isVoiceCallActive: Boolean
        get() = isCallActive

    private fun isCallGenActive(gen: Long): Boolean =
        gen != 0L && activeCallGen == gen

    private fun deviceGuide(firstMsg: String): String = """# Amazon Echo Show 5 (2nd Gen)

A bedside and desk smart display running Echo Muse on LineageOS 18.1 with a 960x480 touchscreen, dual-microphone array, speaker, and local Hey Muse wake-word detection.

- Supports hands-free realtime voice conversations and live captions on screen.
- Echo Muse can start realtime voice and video calls in side chats. The first text message creates the chat. Echo Muse then targets it by thread ID when starting a call. Users do not need to supply IDs. Never speak IDs.
- When asked to use a side chat for calls, check `chat.list` for local names. For an existing name use `chat.switch`. To return to main, switch to Main. Use `chat.current` to distinguish the active call from the next one.
- For a new side chat, ask for any missing local name and whether to use it for future calls. Explain that creation sends "$firstMsg" to the new chat and ask permission. If declined, stop. Only after explicit consent call `chat.create` with confirmed=true and select=true for a requested switch (select=false for creation only).
- Example request "Use a side chat called Living Room from next time" means select Living Room for future calls. If missing, follow the creation steps above. Report success only from the result. Never retry a failed creation automatically.
- Changing the destination keeps the live call in its original chat. Tell the user to end the call and say "Hey Muse" or tap to start the next one. The selection persists. History is not copied.
- Supports `echomuse.health` to inspect `sdk_version`, uptime, memory, and wake-word status.
- Supports `display.card` to pin or clear a short reminder or status note on the ambient clock screen.
- Supports `sound.play` to play an MP3 file stored on this VM (up to 512 KiB and 30 seconds).
- Use `audio.set_volume` for media volume and `display.set_brightness` for system brightness. Both take an integer percent (0-100).
- Use `media.play`, `media.pause`, `media.next`, `media.previous`, and `media.now_playing` for the active Android media player. Use pause for stop requests. These commands cannot launch a player.
- Supports offline alarms and timers (`alarm.set`, `timer.set`, `alarm.list`, `alarm.delete`, `alarm.stop`) with optional 20-minute progressive sunrise (`sunrise=true`).
- Supports `call.request` (`reason`, optional `video`) to ring the device and let the user choose Answer or Decline (microphone stays off until answered).
- Supports interactive display cards (`screen.show` with `title`, `text`, optional `image`, `buttons`, `ttl_s`; `screen.clear`; `screen.status`).
- Supports Home Assistant (`home.status`, `home.states`, `home.call` with explicit entity IDs), Spotify/Music Assistant via Home Assistant (`ha.media_play`), and local internet radio (`radio.play`, `radio.stop`).
- Supports `chat.reset` to clear stale side chats if the connected Muse VM changed.
- Supports `events.list`, local automations (`automation.list`, `automation.run`), Focus/Pomodoro (`focus.start`, `focus.stop`, `focus.status`), custom local voice phrases (`quick.add`, `quick.list`, `quick.remove`), and room scenes (`display.set_scene`, `display.clear_scene`, `scene.add_action`, `scene.action`, `scene.list`, `scene.remove_action`, `scene.brief`).
- On permission_required, explain the requested access and ask the user to allow it and return to Echo Muse. On permission_pending, wait for the user. Do not repeat the command or claim success. The device retries once on return and displays the result locally."""

    fun initialize(context: Context) {
        val ctx = AppLocale.localizedContext(context)
        var firstInit = false
        synchronized(this) {
            if (appContext == null) {
                appContext = ctx
                firstInit = true
                val threshold = ctx.getSharedPreferences("wake", Context.MODE_PRIVATE)
                    .getInt("threshold", WakeTest.DEFAULT)
                _state.update { it.copy(wakeThreshold = threshold) }
                val dir = File(ctx.filesDir, "musegadget")
                storeDir = dir
                store = GadgetStateStore(dir)
            } else {
                appContext = ctx
            }
        }
        if (firstInit) {
            initializeIntegrations(ctx)
        }
        refreshStateFromDisk()
        ensureBackgroundLoops()
    }

    fun showMorningBriefingCard(alarmLabel: String = "") {
        val ctx = appContext ?: return
        val meteo = openMeteo.forecastFlow.value
        val haWeather = haClient?.weatherFlow?.value
        val tempStr = haWeather?.temperature?.takeIf { it.isNotBlank() }?.let { "$it${haWeather.unit}" }
            ?: meteo.currentTemp?.let { "${it}°C" }
            ?: ""
        val condStr = meteo.currentCondition.ifBlank { haWeather?.state.orEmpty() }
        val lines = mutableListOf<String>()
        if (tempStr.isNotBlank()) {
            lines.add(
                if (condStr.isNotBlank()) {
                    ctx.getString(R.string.briefing_weather_line, tempStr, condStr)
                } else {
                    tempStr
                },
            )
        }
        if (meteo.todayMax != null && meteo.todayMin != null) {
            lines.add(ctx.getString(R.string.standby_high_low, meteo.todayMax, meteo.todayMin))
        }
        lines.add(ctx.getString(R.string.briefing_prompt))

        val baseTitle = ctx.getString(R.string.briefing_title)
        val title = if (alarmLabel.isNotBlank() && !alarmLabel.equals(ctx.getString(R.string.alarm_default_label), true)) {
            "$baseTitle · $alarmLabel"
        } else {
            baseTitle
        }
        val card = io.echomuse.app.ui.panels.DisplayCard(
            id = "morning-briefing-${System.currentTimeMillis()}",
            title = title,
            text = lines.joinToString("\n\n"),
            buttons = listOf(
                io.echomuse.app.ui.panels.CardButton("briefing_muse", ctx.getString(R.string.briefing_btn_muse)),
                io.echomuse.app.ui.panels.CardButton("briefing_radio", ctx.getString(R.string.briefing_btn_radio)),
            ),
            expiresAtElapsedMs = SystemClock.elapsedRealtime() + 10 * 60_000L,
        )
        extendedCommands.showLocalCard(card)
        wakeDisplayAndBringToFront()
    }

    fun refreshLocale(context: Context) {
        synchronized(this) {
            appContext = AppLocale.localizedContext(context)
        }
        refreshStateFromDisk()
    }

    private fun initializeIntegrations(ctx: Context) {
        val cfg = IntegrationSettings.load(ctx)
        cachedMicGainDb = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        VoiceOutput.choose(ctx)
        micSharing = MicSharing(ctx)
        RoomControls.load(ctx)
        AppUpdater.load(ctx)
        AppUpdater.start(scope) { isCallActive }
        CallVolume.recover(ctx)
        CallVolume.makeRoom(ctx)
        CallVolume.syncVoice(ctx)
        LowLatencyEarcons.prepare()
        quickActions = QuickActions(ctx)
        AlarmScheduler.onAlarmMissed = { alarm ->
            eventStore.emit("alarm.missed", alarm.describe(System.currentTimeMillis()), requestForward = true)
        }
        AlarmScheduler.onAlarmTriggered = { c, alarm ->
            if (isCallActive) hangupCall("alarm_triggered")
            IncomingCallController.interrupt()
            RadioStreamPlayer.pauseForVoice()
            AlarmRinger.ring(c, alarm)
            wakeDisplayAndBringToFront()
        }
        AlarmRinger.onStopped = {
            if (!isCallActive && IncomingCallController.ringingFlow.value == null) {
                RadioStreamPlayer.resumeAfterVoice()
            }
        }
        AlarmRinger.onDismissed = { dismissed ->
            val nowMs = System.currentTimeMillis()
            dismissed.forEach { alarm ->
                eventStore.emit("alarm.dismissed", alarm.describe(nowMs), requestForward = true)
            }
            val morningAlarm = dismissed.firstOrNull { !it.isTimer }
            if (morningAlarm != null && IntegrationSettings.load(ctx).morningBriefingEnabled) {
                showMorningBriefingCard(morningAlarm.label)
            }
        }
        AlarmScheduler.init(ctx)

        IncomingCallController.isCallActive = { isCallActive }
        IncomingCallController.isAlarmRinging = { AlarmRinger.isRinging }
        IncomingCallController.isAllowedBySettings = { IntegrationSettings.load(it).allowMuseCalls }
        IncomingCallController.isDndActive = { c ->
            if (focus.state.value.isDndActive) {
                true
            } else {
                val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                val filter = nm?.currentInterruptionFilter ?: android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
                    filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            }
        }
        IncomingCallController.onEvent = { type, data ->
            eventStore.emit(type, data, requestForward = true)
        }
        IncomingCallController.onRingStateChanged = { ringing ->
            if (ringing) {
                RadioStreamPlayer.pauseForVoice()
                wakeDisplayAndBringToFront()
            } else if (!isCallActive && !AlarmRinger.isRinging) {
                RadioStreamPlayer.resumeAfterVoice()
            }
        }
        IncomingCallController.onAnswerStartCall = { video ->
            if (video && !_state.value.videoCallEnabled) {
                _state.update { it.copy(videoCallEnabled = true) }
            }
            startVoiceCall()
        }

        if (cfg.videoCallEnabled) {
            _state.update { it.copy(videoCallEnabled = true) }
        }
        val ha = HomeAssistantClient(
            scope = scope,
            configProvider = { IntegrationSettings.load(ctx) },
            onEvent = { type, data ->
                eventStore.emit(type, data, requestForward = true)
                scope.launch { runCatching { sceneRunner?.onEvent(type, data) } }
            },
        )
        haClient = ha
        haMedia = HaMediaController(ha) { IntegrationSettings.load(ctx) }
        sceneRunner = SceneRunner { cmd, params ->
            extendedCommands.execute(cmd, params)
        }
        if (cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
            ha.start()
        }
        metersServer.setCompanionBridge(buildCompanionBridge(ctx))
        runCatching { metersServer.start { IntegrationSettings.load(ctx).metersKey } }
        mediaTracker.start(ctx)
        bluetoothMusic.start(ctx)
        openMeteo.start(cfg.weatherLat, cfg.weatherLon)
        if (cfg.weatherUseHaLocation && cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
            scope.launch {
                val coords = ha.fetchHomeCoordinates()
                if (coords != null) {
                    openMeteo.updateCoordinates(coords.first, coords.second)
                }
            }
        }
        if (cfg.autoNightLight) {
            ambientLight.start(ctx) { dark ->
                _state.update { it.copy(nightDimEnabled = dark) }
            }
        }
    }

    fun openWebCompanion(): String? = runCatching {
        metersServer.openCompanionWindow()
    }.getOrNull()

    fun closeWebCompanion() {
        metersServer.closeCompanionWindow()
    }

    fun activeWebCompanionPin(): String? = metersServer.activeCompanionPin()

    private fun buildCompanionBridge(ctx: Context): MetersHttpServer.CompanionBridge =
        object : MetersHttpServer.CompanionBridge {
            override fun loadAssetHtml(): String? = runCatching {
                ctx.assets.open("web/companion.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()

            override fun getConfigJson(): JSONObject =
                configToSafeJson(IntegrationSettings.load(ctx))

            override fun updateConfigJson(body: JSONObject): JSONObject {
                val cur = IntegrationSettings.load(ctx)
                val updated = mergeConfigJson(cur, body, allowSecrets = true, ctx = ctx)
                applyConfigChanges(ctx, updated)
                return configToSafeJson(IntegrationSettings.load(ctx))
            }

            override fun discoverHaEntities(): JSONArray {
                val entities = runBlocking { haClient?.discoverEntities().orEmpty() }
                val arr = JSONArray()
                for (e in entities) {
                    arr.put(
                        JSONObject()
                            .put("entity_id", e.entityId)
                            .put("entityId", e.entityId)
                            .put("friendly_name", e.friendlyName)
                            .put("friendlyName", e.friendlyName)
                            .put("state", e.state)
                            .put("unit_of_measurement", e.unitOfMeasurement),
                    )
                }
                return arr
            }

            override fun searchWeatherCities(query: String): JSONArray {
                val cities = OpenMeteoClient.searchCities(query)
                val arr = JSONArray()
                for (c in cities) {
                    arr.put(
                        JSONObject()
                            .put("name", c.name)
                            .put("admin1", c.admin1)
                            .put("country", c.country)
                            .put("latitude", c.latitude)
                            .put("longitude", c.longitude),
                    )
                }
                return arr
            }

            override fun searchRadioStations(query: String): JSONArray {
                val stations = RadioBrowserClient.search(query)
                val arr = JSONArray()
                for (st in stations) {
                    arr.put(
                        JSONObject()
                            .put("name", st.name)
                            .put("url", st.url)
                            .put("country", st.country)
                            .put("tags", st.tags)
                            .put("bitrate", st.bitrate),
                    )
                }
                return arr
            }

            override fun getPhotosDir(): File =
                File(ctx.filesDir, "photos").apply { mkdirs() }

            override fun exportBackupJson(): JSONObject =
                JSONObject()
                    .put("version", 1)
                    .put("config", configToSafeJson(IntegrationSettings.load(ctx)))

            override fun importBackupJson(body: JSONObject): JSONObject {
                val cfgObj = body.optJSONObject("config") ?: body
                val cur = IntegrationSettings.load(ctx)
                val updated = mergeConfigJson(cur, cfgObj, allowSecrets = false)
                applyConfigChanges(ctx, updated)
                return JSONObject()
                    .put("ok", true)
                    .put("config", configToSafeJson(IntegrationSettings.load(ctx)))
            }
        }

    private fun configToSafeJson(cfg: EchoMuseConfig): JSONObject = JSONObject()
        .put("haUrl", cfg.haUrl)
        .put("hasHaToken", cfg.haToken.isNotBlank())
        .put("haActionsEnabled", cfg.haActionsEnabled)
        .put("haEventsEnabled", cfg.haEventsEnabled)
        .put("haWeatherEntity", cfg.haWeatherEntity)
        .put("haMediaEntity", cfg.haMediaEntity)
        .put("haWatchedEntities", JSONArray(cfg.haWatchedEntities))
        .put("haQuickEntities", JSONArray(cfg.haQuickEntities))
        .put("forwardEventsToMuse", cfg.forwardEventsToMuse)
        .put("allowMuseCalls", cfg.allowMuseCalls)
        .put("hasMetersKey", cfg.metersKey.isNotBlank())
        .put("micGainDb", cfg.micGainDb)
        .put("autoNightLight", cfg.autoNightLight)
        .put("clockStyle", cfg.clockStyle)
        .put("clockSkin", cfg.clockSkin)
        .put("kioskLauncherEnabled", cfg.kioskLauncherEnabled)
        .put("appLanguage", cfg.appLanguage)
        .put("morningBriefingEnabled", cfg.morningBriefingEnabled)
        .put("weatherLat", cfg.weatherLat)
        .put("weatherLon", cfg.weatherLon)
        .put("weatherCityName", cfg.weatherCityName)
        .put("weatherUseHaLocation", cfg.weatherUseHaLocation)
        .put("enabledClockStyles", JSONArray(cfg.enabledClockStyles))
        .put("tapAnywhereToTalk", cfg.tapAnywhereToTalk)
        .put("analogSweepSeconds", cfg.analogSweepSeconds)
        .put("quickActionsEnabled", cfg.quickActionsEnabled)
        .put("customRadioStationsJson", cfg.customRadioStationsJson)
        .put("phoneGateEnabled", cfg.phoneGateEnabled)
        .put("phoneGateAddress", cfg.phoneGateAddress)
        .put("phoneGateName", cfg.phoneGateName)
        .put("callSilencePreset", cfg.callSilencePreset)
        .put("callLimitMinutes", cfg.callLimitMinutes)
        .put("callFullAvatarMode", cfg.callFullAvatarMode)
        .put("disabledClockStyles", JSONArray(cfg.disabledClockStyles))
        .put("standbyDockEnabled", cfg.standbyDockEnabled)
        .put("standbyMiniPlayerEnabled", cfg.standbyMiniPlayerEnabled)
        .put("dynamicBackgroundEnabled", cfg.dynamicBackgroundEnabled)

    private fun normalizedOrigin(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val uri = java.net.URI(trimmed)
            val scheme = (uri.scheme ?: "").lowercase(java.util.Locale.US)
            val host = (uri.host ?: "").lowercase(java.util.Locale.US)
            val port = when {
                uri.port > 0 -> uri.port
                scheme == "https" -> 443
                scheme == "http" -> 80
                else -> -1
            }
            if (scheme.isEmpty() || host.isEmpty()) trimmed.lowercase(java.util.Locale.US)
            else "$scheme://$host:$port"
        }.getOrElse { trimmed.lowercase(java.util.Locale.US) }
    }

    private fun mergeConfigJson(
        cur: EchoMuseConfig,
        body: JSONObject,
        allowSecrets: Boolean,
        ctx: Context? = null,
    ): EchoMuseConfig {
        fun optStr(key: String, fallback: String, maxLen: Int = 256): String =
            if (body.has(key) && !body.isNull(key)) body.optString(key, fallback).trim().take(maxLen) else fallback

        fun optBool(key: String, fallback: Boolean): Boolean =
            if (body.has(key) && !body.isNull(key)) body.optBoolean(key, fallback) else fallback

        fun optIntVal(key: String, fallback: Int): Int =
            if (body.has(key) && !body.isNull(key)) body.optInt(key, fallback) else fallback

        fun optDoubleVal(key: String, fallback: Double): Double {
            if (!body.has(key) || body.isNull(key)) return fallback
            val v = body.optDouble(key, Double.NaN)
            return if (v.isFinite()) v else fallback
        }

        fun optStrList(key: String, fallback: List<String>, maxItems: Int = 64, maxItemLen: Int = 128): List<String> {
            if (!body.has(key) || body.isNull(key)) return fallback
            val raw = body.opt(key)
            return when (raw) {
                is JSONArray -> buildList {
                    for (i in 0 until raw.length()) {
                        val s = raw.optString(i, "").trim().take(maxItemLen)
                        if (s.isNotEmpty()) add(s)
                    }
                }.distinct().take(maxItems)
                is String -> raw.split(',', '\n', ';')
                    .map { it.trim().take(maxItemLen) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(maxItems)
                else -> fallback
            }
        }

        val newHaUrl = optStr("haUrl", cur.haUrl, maxLen = 512)
        val haOriginChanged = normalizedOrigin(newHaUrl) != normalizedOrigin(cur.haUrl)
        val suppliedHaToken = if (allowSecrets && body.has("haToken") && !body.isNull("haToken")) {
            body.optString("haToken", "").trim().take(1024)
        } else {
            ""
        }
        val suppliedMetersKey = if (allowSecrets && body.has("metersKey") && !body.isNull("metersKey")) {
            body.optString("metersKey", "").trim().take(256)
        } else {
            ""
        }

        // If OwnerPin is configured, require it before changing sensitive credentials or endpoints.
        val touchesCredentials = haOriginChanged || suppliedHaToken.isNotEmpty() || suppliedMetersKey.isNotEmpty()
        if (touchesCredentials && ctx != null && OwnerPin.isSet(ctx)) {
            val suppliedPin = body.optString("ownerPin", "").trim()
            if (suppliedPin.isEmpty() || OwnerPin.verify(ctx, suppliedPin) !is OwnerPin.VerifyResult.OK) {
                throw SecurityException("owner_pin_required")
            }
        }

        // Never carry over an existing HA token to a different HA origin (prevents token exfiltration).
        val newHaToken = when {
            suppliedHaToken.isNotEmpty() -> suppliedHaToken
            haOriginChanged -> ""
            else -> cur.haToken
        }
        val newMetersKey = if (suppliedMetersKey.isNotEmpty()) suppliedMetersKey else cur.metersKey

        return cur.copy(
            haUrl = newHaUrl,
            haToken = newHaToken,
            haActionsEnabled = optBool("haActionsEnabled", cur.haActionsEnabled),
            haEventsEnabled = optBool("haEventsEnabled", cur.haEventsEnabled),
            haWeatherEntity = optStr("haWeatherEntity", cur.haWeatherEntity),
            haMediaEntity = optStr("haMediaEntity", cur.haMediaEntity),
            haWatchedEntities = optStrList("haWatchedEntities", cur.haWatchedEntities),
            haQuickEntities = optStrList("haQuickEntities", cur.haQuickEntities),
            forwardEventsToMuse = optBool("forwardEventsToMuse", cur.forwardEventsToMuse),
            allowMuseCalls = optBool("allowMuseCalls", cur.allowMuseCalls),
            metersKey = newMetersKey,
            micGainDb = optIntVal("micGainDb", cur.micGainDb).coerceIn(-1, 24),
            autoNightLight = optBool("autoNightLight", cur.autoNightLight),
            clockStyle = optStr("clockStyle", cur.clockStyle, maxLen = 64),
            clockSkin = optStr("clockSkin", cur.clockSkin, maxLen = 64),
            kioskLauncherEnabled = optBool("kioskLauncherEnabled", cur.kioskLauncherEnabled),
            appLanguage = optStr("appLanguage", cur.appLanguage, maxLen = 16),
            morningBriefingEnabled = optBool("morningBriefingEnabled", cur.morningBriefingEnabled),
            weatherLat = optDoubleVal("weatherLat", cur.weatherLat).coerceIn(-90.0, 90.0),
            weatherLon = optDoubleVal("weatherLon", cur.weatherLon).coerceIn(-180.0, 180.0),
            weatherCityName = optStr("weatherCityName", cur.weatherCityName, maxLen = 120),
            weatherUseHaLocation = optBool("weatherUseHaLocation", cur.weatherUseHaLocation),
            enabledClockStyles = optStrList("enabledClockStyles", cur.enabledClockStyles),
            tapAnywhereToTalk = optBool("tapAnywhereToTalk", cur.tapAnywhereToTalk),
            analogSweepSeconds = optBool("analogSweepSeconds", cur.analogSweepSeconds),
            quickActionsEnabled = optBool("quickActionsEnabled", cur.quickActionsEnabled),
            customRadioStationsJson = optStr("customRadioStationsJson", cur.customRadioStationsJson, maxLen = 16_384),
            phoneGateEnabled = optBool("phoneGateEnabled", cur.phoneGateEnabled),
            phoneGateAddress = optStr("phoneGateAddress", cur.phoneGateAddress, maxLen = 64),
            phoneGateName = optStr("phoneGateName", cur.phoneGateName, maxLen = 120),
            callSilencePreset = optIntVal("callSilencePreset", cur.callSilencePreset).coerceIn(0, 2),
            callLimitMinutes = optIntVal("callLimitMinutes", cur.callLimitMinutes).coerceIn(1, 60),
            callFullAvatarMode = optBool("callFullAvatarMode", cur.callFullAvatarMode),
            disabledClockStyles = optStrList("disabledClockStyles", cur.disabledClockStyles),
            standbyDockEnabled = optBool("standbyDockEnabled", cur.standbyDockEnabled),
            standbyMiniPlayerEnabled = optBool("standbyMiniPlayerEnabled", cur.standbyMiniPlayerEnabled),
            dynamicBackgroundEnabled = optBool("dynamicBackgroundEnabled", cur.dynamicBackgroundEnabled),
        )
    }

    fun applyConfigChanges(context: Context, updated: EchoMuseConfig) {
        val ctx = context.applicationContext
        IntegrationSettings.save(ctx, updated)
        cachedMicGainDb = if (updated.micGainDb >= 0) updated.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        haClient?.let { ha ->
            ha.stop()
            if (updated.haUrl.isNotBlank() && updated.haToken.isNotBlank()) {
                ha.start()
                scope.launch { runCatching { ha.refreshDashboardEntities() } }
            }
        }
        openMeteo.updateCoordinates(updated.weatherLat, updated.weatherLon)
        if (updated.weatherUseHaLocation && updated.haUrl.isNotBlank() && updated.haToken.isNotBlank()) {
            scope.launch {
                val coords = haClient?.fetchHomeCoordinates()
                if (coords != null) {
                    openMeteo.updateCoordinates(coords.first, coords.second)
                }
            }
        }
        if (updated.metersKey.isNotBlank()) {
            if (metersServer.boundPort == -1) {
                runCatching { metersServer.start { IntegrationSettings.load(ctx).metersKey } }
            }
        } else if (metersServer.activeCompanionPin() == null) {
            metersServer.stop()
        }
        ambientLight.stop()
        if (updated.autoNightLight) {
            ambientLight.start(ctx) { dark ->
                _state.update { it.copy(nightDimEnabled = dark) }
            }
        }
    }

    internal fun handleVoiceUtterance(userText: String, firstUtterance: Boolean = false): Boolean {
        if (userText.isBlank()) return false
        if (EndWords.matches(userText, firstUtterance)) {
            hangupCall("end_word")
            return true
        }
        val ctx = appContext ?: return false
        val cfg = IntegrationSettings.load(ctx)
        if (!cfg.quickActionsEnabled) return false
        val musicActive = bluetoothMusic.state.value.playing || RadioStreamPlayer.state.value.playing
        val match = quickActions?.match(userText, musicActive) ?: return false
        scope.launch {
            runCatching { executeQuickActionMatch(ctx, match) }
        }
        return true
    }

    private suspend fun executeQuickActionMatch(ctx: Context, match: QuickActionMatch) {
        when (match) {
            is QuickActionMatch.Media -> {
                when (match.action) {
                    QuickMediaAction.PLAY -> if (!bluetoothMusic.play()) {
                        runCatching { executeDeviceCommand("media.play", JSONObject(), allowLocal = true) }
                    }
                    QuickMediaAction.PAUSE -> if (!bluetoothMusic.pause()) {
                        runCatching { executeDeviceCommand("media.pause", JSONObject(), allowLocal = true) }
                    }
                    QuickMediaAction.NEXT -> if (!bluetoothMusic.next()) {
                        runCatching { executeDeviceCommand("media.next", JSONObject(), allowLocal = true) }
                    }
                    QuickMediaAction.PREVIOUS -> if (!bluetoothMusic.previous()) {
                        runCatching { executeDeviceCommand("media.previous", JSONObject(), allowLocal = true) }
                    }
                    QuickMediaAction.RESTART -> {
                        bluetoothMusic.restart()
                    }
                }
            }
            is QuickActionMatch.Volume -> {
                CallVolume.step(ctx, up = match.up, amount = if (match.small) 1 else 2)
            }
            is QuickActionMatch.Brightness -> {
                val cr = ctx.contentResolver
                val cur = runCatching {
                    android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS)
                }.getOrDefault(128)
                val delta = if (match.small) 25 else 64
                val nextPct = (((if (match.up) cur + delta else cur - delta).coerceIn(5, 255)) * 100) / 255
                runCatching {
                    executeDeviceCommand("display.set_brightness", JSONObject().put("percent", nextPct), allowLocal = true)
                }
            }
            QuickActionMatch.NightMode -> toggleNightDim()
            QuickActionMatch.RadioStop -> RadioStreamPlayer.stop()
            is QuickActionMatch.Custom -> {
                val ownerKey = store?.loadPairing()?.pairingId ?: return
                for (step in match.steps) {
                    if (!QuickActions.isAllowedStepCommand(step.command)) continue
                    if (store?.matchesPairing(ownerKey) != true) break
                    runCatching { extendedCommands.execute(step.command, step.params) }
                        .recoverCatching { executeDeviceCommand(step.command, step.params, ownerKey = ownerKey) }
                }
            }
        }
    }

    private fun clearOwnerScopedLocalState() {
        quickActions?.clear()
        eventStore.clear()
        sceneRunner?.clear()
    }

    internal fun onConfigurationChanged() = refreshStateFromDisk()

    fun refreshPermissions() {
        val ctx = appContext ?: return
        val hasMic = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        _state.update { it.copy(hasMicPermission = hasMic) }
        if (hasMic) {
            capture.ensureAudioLoop()
        }
    }

    fun attachVideoSurface(surface: Surface?) {
        h264Decoder.attachSurface(surface)
        if (surface != null) {
            (currentCall as? VideoCall)?.requestKeyframe()
        }
    }

    fun toggleVideoCallMode() {
        var next = false
        _state.update {
            next = !it.videoCallEnabled
            it.copy(videoCallEnabled = next)
        }
        appContext?.let { ctx ->
            val cur = IntegrationSettings.load(ctx)
            if (cur.videoCallEnabled != next) {
                IntegrationSettings.save(ctx, cur.copy(videoCallEnabled = next))
            }
        }
    }

    internal fun attachStoreForTest(
        testStore: GadgetStateStore?,
        testStoreDir: File? = null,
        initialState: EchoMuseUiState? = null,
    ) {
        closeSoundPlayer()
        linkStopDeferred?.complete(Unit)
        linkLoopJob?.cancel()
        linkLoopJob = null
        avatarSyncJob?.cancel()
        avatarSyncJob = null
        links.clearPrewarmedVoiceLink(clearVmCache = true)
        pendingEndCalls.clear()
        activeControlLink.set(null)
        activeLinkOwnerKey = ""
        avatarSyncOwnerKey = ""
        activeCallOwnerKey = ""
        store = testStore
        storeDir = testStoreDir
        if (initialState != null) {
            _state.value = initialState
        }
    }

    fun refreshStateFromDisk() = refreshStateFromDiskInternal(null)

    internal fun refreshStateFromDiskInternal(
        onDuringDiskLoadForTest: (() -> Unit)? = null,
        onBeforeAvatarReconcileForTest: (() -> Unit)? = null,
    ) {
        val st = store ?: return
        val baseDir = storeDir
        val ident = st.loadOrCreateIdentity()
        val token = try { st.loadSdkToken() } catch (_: Exception) { null }
        val initialPairing = st.loadPairing()
        onBeforeAvatarReconcileForTest?.invoke()
        val (reconciledOwner, cachedAvatar) = if (baseDir != null) {
            AvatarSync.reconcileAndLoadCache(baseDir) {
                st.loadPairing()?.pairingId ?: ""
            }
        } else {
            (st.loadPairing()?.pairingId ?: "") to AvatarAssets()
        }
        val pairing = if ((initialPairing?.pairingId ?: "") == reconciledOwner) {
            initialPairing
        } else {
            st.loadPairing()
        }
        val ownerKey = pairing?.pairingId ?: ""
        val effectiveCachedAvatar = if (cachedAvatar.ownerKey == ownerKey) cachedAvatar else AvatarAssets()
        val hasMic = appContext?.let {
            it.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        } ?: _state.value.hasMicPermission
        val masked = if (!token.isNullOrBlank() && token.length >= 16) {
            "••••${token.takeLast(4)}"
        } else {
            ""
        }
        onDuringDiskLoadForTest?.invoke()

        var ownerChanged = false
        _state.update { prev ->
            if ((st.loadPairing()?.pairingId ?: "") != ownerKey) {
                return@update prev
            }
            val sameOwner = ownerKey.isNotEmpty() && prev.pairedOwnerKey == ownerKey
            if (prev.pairedOwnerKey.isNotEmpty() && prev.pairedOwnerKey != ownerKey) {
                ownerChanged = true
            }
            val hasLiveSession = ownerKey.isNotEmpty() && hasLiveControlSession(ownerKey)
            val effectiveConnected = sameOwner && hasLiveSession && prev.linkConnected
            val effectiveName = if (sameOwner) prev.museName else "Muse"
            prev.copy(
                initialized = true,
                hasMicPermission = hasMic,
                bleName = ident.bleName,
                nodeId = ident.nodeId,
                hasSdkToken = !token.isNullOrBlank(),
                sdkTokenFingerprint = if (token.isNullOrBlank()) {
                    s(R.string.token_not_set, "Not set")
                } else {
                    GadgetStateStore.sdkTokenFingerprint(token)
                },
                sdkTokenMasked = masked,
                isPaired = pairing != null,
                needsPairingRepair = pairing == null && st.hasUnreadablePairing(),
                pairedOwnerKey = ownerKey,
                chats = if (sameOwner) prev.chats else ChatTargets.load(baseDir, ownerKey, mainChatNames()),
                pairedUsername = pairing?.username ?: "",
                museName = effectiveName,
                linkConnected = effectiveConnected,
                suspendedVmId = if (sameOwner) prev.suspendedVmId else null,
                avatarAssets = if (!sameOwner) {
                    effectiveCachedAvatar
                } else if (prev.avatarAssets.ownerKey == ownerKey && prev.avatarAssets.hasAnyMedia) {
                    prev.avatarAssets
                } else if (effectiveCachedAvatar.hasAnyMedia) {
                    effectiveCachedAvatar
                } else {
                    prev.avatarAssets
                },
                pinnedNotice = if (sameOwner) prev.pinnedNotice else "",
                transcriptText = if (sameOwner) prev.transcriptText else "",
                linkStatusText = if (pairing == null) {
                    s(R.string.status_unpaired, "Unpaired")
                } else if (effectiveConnected) {
                    sf(R.string.status_connected, "%1\$s connected", effectiveName)
                } else {
                    sf(R.string.status_waiting_connection, "%1\$s waiting to connect", effectiveName)
                },
                errorSeverity = if (pairing != null && prev.errorSeverity == ErrorSeverity.AUTH_REQUIRED) ErrorSeverity.NONE else prev.errorSeverity,
                errorMessage = if (pairing != null && prev.errorSeverity == ErrorSeverity.AUTH_REQUIRED) "" else prev.errorMessage,
            )
        }
        if (ownerChanged) {
            clearOwnerScopedLocalState()
        }
    }

    fun setSdkToken(rawToken: String): Result<Unit> {
        val st = store ?: return Result.failure(IllegalStateException("Not initialized"))
        return try {
            st.saveSdkToken(rawToken)
            refreshStateFromDisk()
            _state.update {
                it.copy(
                    setupOverrideStep = if (!it.isPaired) 2 else it.setupOverrideStep,
                    errorSeverity = ErrorSeverity.NONE,
                    errorMessage = "",
                )
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun openSetupStep(step: Int?) {
        _state.update { it.copy(setupOverrideStep = step) }
        if (step == null && _state.value.pairingWindowOpen) {
            stopBlePairing()
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        if (enabled) pendingEndCalls.resumeListening()
        val stop = synchronized(callLock) {
            _state.update {
                it.copy(wakeWordEnabled = enabled, wakeTuning = false, wakeTest = null).clearEndWarning()
            }
            if (enabled) {
                wakeCalls.reset()
                null
            } else wakeCalls.disable(activeCallGen)
        }
        if (stop != null) hangupCall(expectedCall = stop)
    }

    fun beginWakeTuning(): Boolean = synchronized(callLock) {
        val state = _state.value
        if (isCallActive || !state.wakeWordEnabled || state.effectiveStage != ScreenStage.STANDBY) {
            return false
        }
        _state.update { it.copy(wakeTuning = true, wakeTest = null, wakeListeningActive = false) }
        wakeCalls.reset()
        true
    }

    fun startWakeTest(threshold: Int) {
        val request = WakeTest(threshold)
        synchronized(callLock) {
            if (!_state.value.wakeTuning || _state.value.wakeTest?.running == true) return
            _state.update { it.copy(wakeTest = request) }
        }
        // A stalled or unavailable microphone must not leave the screen waiting forever.
        scope.launch {
            delay(5000L)
            _state.update { it.finishWakeTest(request, request.copy(running = false, failed = true)) }
        }
    }

    fun endWakeTuning(threshold: Int? = null) {
        synchronized(callLock) {
            if (!_state.value.wakeTuning) return
            if (threshold != null) {
                appContext?.getSharedPreferences("wake", Context.MODE_PRIVATE)
                    ?.edit()?.putInt("threshold", threshold)?.apply()
            }
            _state.update {
                it.copy(wakeTuning = false, wakeTest = null, wakeThreshold = threshold ?: it.wakeThreshold)
            }
            wakeCalls.reset()
        }
    }

    fun toggleNightDim() {
        _state.update { it.copy(nightDimEnabled = !it.nightDimEnabled) }
    }

    fun setResting(rest: Boolean) {
        if (rest && isCallActive) {
            hangupCall("sleep_button")
        }
        _state.update { it.copy(resting = rest) }
    }

    fun toggleResting() {
        setResting(!_state.value.resting)
    }

    fun startBlePairing(timeoutSec: Int = 600, force: Boolean = false) {
        val ctx = appContext ?: return
        val st = store ?: return
        stopBlePairing()

        val server = AndroidBlePairingServer(
            context = ctx,
            store = st,
            onStatusUpdate = { msg ->
                _state.update { it.copy(pairingStatusText = msg) }
            },
            onProvisionCommitted = {
                handleProvisionCommitted()
            },
            onPairedSuccess = { saved ->
                handlePairingCompleted(expectedOwnerKey = saved.pairingId)
            },
            onClosed = ::handleBleServerClosed,
        )
        try {
            val ident: GadgetIdentity = server.start(timeoutSec, force = force)
            bleServer = server
            _state.update {
                it.copy(
                    bleName = ident.bleName,
                    pairingWindowOpen = true,
                    pairingRemainingSec = timeoutSec,
                    pairingStatusText = s(R.string.ble_starting, "Starting BLE advertising…"),
                )
            }
            pairingCountdownJob?.cancel()
            pairingCountdownJob = scope.launch {
                var rem = timeoutSec
                while (rem > 0 && isActive && _state.value.pairingWindowOpen) {
                    delay(1000L)
                    rem -= 1
                    _state.update { s -> if (s.pairingWindowOpen) s.copy(pairingRemainingSec = rem) else s }
                }
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    pairingWindowOpen = false,
                    pairingStatusText = sf(R.string.ble_start_error, "BLE start error: %1\$s", e.message ?: e.javaClass.simpleName),
                )
            }
        }
    }

    internal fun handleBleServerClosed(reason: String) {
        pairingCountdownJob?.cancel()
        _state.update {
            it.copy(
                pairingWindowOpen = false,
                pairingRemainingSec = 0,
                pairingStatusText = if (reason.isNotEmpty()) reason else it.pairingStatusText,
            )
        }
    }

    fun stopBlePairing() {
        pairingCountdownJob?.cancel()
        bleServer?.stop()
        bleServer = null
        _state.update { it.copy(pairingWindowOpen = false, pairingRemainingSec = 0) }
    }

    internal fun pendingEndCallsFor(ownerKey: String, vmId: String) = pendingEndCalls.snapshot(ownerKey, vmId)

    private fun evictStaleOwnerResources(newOwnerKey: String) {
        pendingEndCalls.retainOwner(newOwnerKey)
        if (newOwnerKey.isEmpty() || (activeLinkOwnerKey.isNotEmpty() && activeLinkOwnerKey != newOwnerKey)) {
            closeSoundPlayer()
        }
        if (newOwnerKey.isEmpty() || (avatarSyncOwnerKey.isNotEmpty() && avatarSyncOwnerKey != newOwnerKey)) {
            avatarSyncJob?.cancel()
            avatarSyncJob = null
            avatarSyncOwnerKey = ""
        }
        if (isCallActive && activeCallOwnerKey != newOwnerKey) {
            hangupCall("owner_switched")
        }
        val liveOwner = store?.loadPairing()?.pairingId ?: newOwnerKey
        val cachedOwner = links.cachedVmTarget?.ownerKey
        val prewarmOwner = links.owner
        if (liveOwner.isEmpty() ||
            (cachedOwner != null && cachedOwner != liveOwner) ||
            (prewarmOwner != null && prewarmOwner != liveOwner)
        ) {
            links.clearPrewarmedVoiceLink(clearVmCache = true)
        }
    }

    private fun hasLiveControlSession(ownerKey: String? = null): Boolean {
        val cur = activeControlLink.get() ?: return false
        if (!cur.session.isReadyAndOpen) {
            activeControlLink.compareAndSet(cur, null)
            return false
        }
        return ownerKey == null || cur.ownerKey == ownerKey
    }

    internal fun handleProvisionCommitted() {
        val ownerKey = store?.loadPairing()?.pairingId ?: return
        evictStaleOwnerResources(ownerKey)
        activeControlLink.updateAndGet { cur ->
            val liveOwner = store?.loadPairing()?.pairingId ?: ""
            if (liveOwner.isNotEmpty() && cur?.ownerKey == liveOwner && cur.session.isReadyAndOpen) cur else null
        }
        refreshStateFromDisk()
        if (store?.matchesPairing(ownerKey) != true) return
        val alreadyConnected = hasLiveControlSession(ownerKey)
        if (!alreadyConnected && (activeLinkOwnerKey != ownerKey || linkLoopJob?.isActive != true)) {
            restartLinkLoop(forOwnerKey = ownerKey, clearVmCache = links.cachedVmTarget?.ownerKey != ownerKey)
        }
    }

    internal fun handlePairingCompleted(
        expectedOwnerKey: String? = null,
        onDuringDiskLoadForTest: (() -> Unit)? = null,
    ) {
        val st = store
        val current = st?.loadPairing() ?: return
        val ownerKey = current.pairingId
        if (ownerKey.isEmpty() || (expectedOwnerKey != null && expectedOwnerKey != ownerKey)) return
        evictStaleOwnerResources(ownerKey)
        activeControlLink.updateAndGet { cur ->
            val liveOwner = st.loadPairing()?.pairingId ?: ""
            if (liveOwner.isNotEmpty() && cur?.ownerKey == liveOwner && cur.session.isReadyAndOpen) cur else null
        }
        refreshStateFromDiskInternal(onDuringDiskLoadForTest)
        if (!st.matchesPairing(ownerKey)) return
        _state.update { prev ->
            if (!prev.isPaired || prev.pairedOwnerKey != ownerKey || !st.matchesPairing(ownerKey)) {
                prev
            } else {
                prev.copy(
                    pairingWindowOpen = false,
                    pairingRemainingSec = 0,
                    setupOverrideStep = 3,
                    errorSeverity = ErrorSeverity.NONE,
                    errorMessage = "",
                )
            }
        }
        if (!st.matchesPairing(ownerKey)) return
        val alreadyConnected = hasLiveControlSession(ownerKey)
        if (!alreadyConnected && (activeLinkOwnerKey != ownerKey || linkLoopJob?.isActive != true)) {
            restartLinkLoop(forOwnerKey = ownerKey, clearVmCache = links.cachedVmTarget?.ownerKey != ownerKey)
        }
    }

    fun reconnectNow() {
        _state.update { it.copy(errorSeverity = ErrorSeverity.NONE, errorMessage = "") }
        restartLinkLoop()
    }

    fun applyUiPreview(mode: String) {
        when (mode) {
            "standby" -> {
                hangupCall("ui_preview")
                _state.update {
                    it.copy(
                        hasSdkToken = true,
                        isPaired = true,
                        linkConnected = true,
                        linkStatusText = sf(R.string.status_connected, "%1\$s connected", "Muse"),
                        wakeWordEnabled = true,
                        callPhase = CallPhase.IDLE,
                        hangupSeconds = 0,
                        setupOverrideStep = null,
                        errorSeverity = ErrorSeverity.NONE,
                    )
                }
            }
            "speaking" -> _state.update {
                it.copy(
                    callPhase = CallPhase.SPEAKING,
                    transcriptText = s(R.string.preview_transcript, "Good morning. It's sunny today with a high of 14°C. You have a design review scheduled at 10:00 AM. Are there any notes or items you'd like to prepare?"),
                )
            }
            "listening" -> _state.update {
                it.copy(
                    callPhase = CallPhase.LISTENING,
                    transcriptText = "",
                    micRms = 1100,
                )
            }
            "reset" -> {
                hangupCall("ui_preview")
                _state.update {
                    it.copy(
                        callPhase = CallPhase.IDLE,
                        hangupSeconds = 0,
                        transcriptText = "",
                        setupOverrideStep = null,
                        errorSeverity = ErrorSeverity.NONE,
                        errorMessage = "",
                    )
                }
                refreshStateFromDisk()
            }
        }
    }

    fun startVoiceCall(threadId: String? = null, wakeGeneration: Long? = null): Boolean {
        if (threadId != null && threadId.isBlank()) return false
        if (_state.value.suspendedVmId != null) return false
        if (wakeGeneration != null) {
            val ctx = appContext
            if (ctx != null) {
                val cfg = IntegrationSettings.load(ctx)
                if (!PhoneGate.isAllowed(ctx, cfg.phoneGateEnabled, cfg.phoneGateAddress)) {
                    Log.i(TAG, "Wake-word call blocked by PhoneGate")
                    return false
                }
            }
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed < _state.value.postHangupGuardUntilElapsedMs) {
            return false
        }
        val st = store ?: return false
        val pairing = st.loadPairing()
        if (pairing == null) {
            _state.update { it.copy(setupOverrideStep = if (it.hasSdkToken) 2 else 1) }
            return false
        }
        if (!_state.value.hasMicPermission) {
            _state.update {
                it.copy(
                    errorSeverity = ErrorSeverity.NETWORK_WARNING,
                    errorMessage = s(R.string.error_mic_permission, "Microphone permission is not granted"),
                )
            }
            return false
        }

        // Capture once, before any connection work. Changes while dialing apply to the next call.
        val state = _state.value
        if (state.pairedOwnerKey != pairing.pairingId) return false
        val chats = state.chats
        if (threadId == null && chats == null) {
            _state.update { it.copy(errorMessage = s(R.string.error_cannot_load_chats, "Cannot start call because chat destinations could not be loaded")) }
            return false
        }
        val destination = threadId ?: chats?.threadId
        val callGen: Long
        synchronized(callLock) {
            if (_state.value.wakeTuning || activeCallGen != 0L || isCallClosingBlocking()) {
                return false
            }
            if (SystemClock.elapsedRealtime() < _state.value.postHangupGuardUntilElapsedMs) {
                return false
            }
            callGen = ++nextCallGen
            if (!wakeCalls.register(callGen, wakeGeneration, _state.value.wakeWordEnabled)) return false
            // Arm capture before exposing the call so a concurrent disable cannot be undone.
            preRollBuffer.startCapture(
                includePreRoll = false,
                muteUntilElapsedMs = SystemClock.elapsedRealtime() + WAKE_CHIME_MUTE_MS,
            )
            wakeCalls.reset()
            activeCallGen = callGen
            activeCallOwnerKey = pairing.pairingId
        }

        closeSoundPlayer()
        RadioStreamPlayer.pauseForVoice()

        if (!isCallGenActive(callGen)) return false
        CallDiagnostics.record("call", if (wakeGeneration != null) "wake" else "manual")
        wakeDisplayAndBringToFront()
        LowLatencyEarcons.playWake()

        _state.update { s ->
            if (isCallGenActive(callGen)) {
                s.copy(
                    callPhase = CallPhase.CONNECTING,
                    activeChatName = if (threadId != null) s(R.string.chat_temporary, "Temporary") else requireNotNull(chats).selected,
                    hangupSeconds = 0,
                    transcriptText = "",
                    liveVideoActive = false,
                    videoTransport = "",
                    errorSeverity = ErrorSeverity.NONE,
                    errorMessage = "",
                )
            } else s
        }

        val launchedJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val pm = appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "echomuse:voicecall")?.apply {
                acquire(310_000L)
            }
            @Suppress("DEPRECATION")
            val screenWl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "echomuse:callscreen",
            )?.apply {
                acquire(310_000L)
            }
            var track: AndroidPcm24kTrack? = null
            var loudVoice: LoudVoice? = null
            var voiceLinkStop: CompletableDeferred<Unit>? = null
            val callStartMs = SystemClock.elapsedRealtime()
            appContext?.let {
                CallVolume.syncVoice(it)
                CallVolume.duck(it)
            }
            try {
                val ownerKey = pairing.pairingId
                val apiRoot = ServerHosts.apiRoot(pairing.apiUrlV2)
                flushPendingEndCalls(ownerKey)

                fun connectedVmId() = activeControlLink.get()?.takeIf { it.ownerKey == ownerKey }?.session?.vmId

                suspend fun openFreshVoiceSession(allowCache: Boolean): Pair<LinkSession, CompletableDeferred<Unit>>? {
                    if (!isCallGenActive(callGen)) return null
                    val connectedVm = connectedVmId()
                    val cached = if (allowCache) links.cachedTarget(ownerKey, connectedVm) else null
                    var target = cached ?: run {
                        var (vms, status) = MuseApi.fetchVmsWithStatus(pairing.accessToken, apiRoot)
                        if (!isCallGenActive(callGen)) return null
                        if (status == 401) {
                            val (updated, _) = rotateDeviceTokenWithStatus(pairing)
                            if (!isCallGenActive(callGen) || !st.matchesPairing(ownerKey)) return null
                            if (!updated) {
                                _state.update { s ->
                                    if (isCallGenActive(callGen)) s.copy(
                                        errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                        errorMessage = s(R.string.error_token_refresh_failed, "Could not refresh token. Please try again shortly."),
                                    ) else s
                                }
                                return null
                            }
                            val refreshed = st.loadPairing()?.takeIf { it.pairingId == ownerKey } ?: return null
                            val retry = MuseApi.fetchVmsWithStatus(refreshed.accessToken, apiRoot)
                            vms = retry.first
                            status = retry.second
                        }
                        if (!isCallGenActive(callGen)) return null
                        if (vms.isEmpty()) {
                            _state.update { s ->
                                if (isCallGenActive(callGen)) {
                                    s.copy(
                                        errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                        errorMessage = if (isNetworkOnline()) {
                                            sf(
                                                R.string.error_fetch_vms_failed,
                                                "Could not fetch Muse VMs (HTTP %1\$s)",
                                                status ?: s(R.string.error_connection_failed_short, "connection failed"),
                                            )
                                        } else {
                                            s(R.string.error_wifi_disconnected, "Wi-Fi is disconnected")
                                        },
                                    )
                                } else s
                            }
                            return null
                        }
                        val targetVm: MuseVmEntry = if (connectedVm != null) MuseApi.requireVm(vms, connectedVm)
                            else requireNotNull(MuseApi.selectVm(vms, pairing.preferredVmId))
                        val targetVmId = MuseApi.vmSessionId(targetVm)
                        if (targetVmId.isEmpty()) {
                            _state.update { s ->
                                if (isCallGenActive(callGen)) {
                                    s.copy(
                                        errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                        errorMessage = s(R.string.error_vm_id_unresolved, "Could not resolve target Muse VM ID"),
                                    )
                                } else s
                            }
                            return null
                        }
                        links.cacheVmTarget(ownerKey, targetVmId, targetVm.vmAuthToken, ServerHosts.noiseHost(pairing.noiseHost))
                    }

                    val targetVmId = target.vmId
                    for (attempt in 1..2) {
                        if (!isCallGenActive(callGen)) return null
                        val stopDef = CompletableDeferred<Unit>()
                        val candidate = links.callSession(target, pairing.nodeId, st)
                        val sessJob = launch {
                            val outcome = candidate.run(stopDef)
                            if (outcome == LinkOutcome.UNREACHABLE && attempt == 1 && isCallGenActive(callGen)) {
                                _state.update { s ->
                                    if (isCallGenActive(callGen) && s.callPhase != CallPhase.IDLE) {
                                        s.copy(callPhase = CallPhase.WAKING_VM)
                                    } else s
                                }
                                st.wake(pairing, targetVmId)
                            }
                        }
                        try {
                            candidate.waitTransportReady(20_000L)
                            if (!isCallGenActive(callGen)) {
                                stopDef.complete(Unit)
                                sessJob.cancel()
                                return null
                            }
                            return candidate to stopDef
                        } catch (e: CancellationException) {
                            stopDef.complete(Unit)
                            sessJob.cancel()
                            throw e
                        } catch (_: Exception) {
                            stopDef.complete(Unit)
                            sessJob.join()
                            if (!isCallGenActive(callGen)) return null
                            if (attempt == 1) {
                                _state.update { s ->
                                    if (isCallGenActive(callGen) && s.callPhase != CallPhase.IDLE) {
                                        s.copy(callPhase = CallPhase.WAKING_VM)
                                    } else s
                                }
                                delay(4000L)
                                if (!isCallGenActive(callGen)) return null
                                val latestAccess = st.loadPairing()?.takeIf { it.pairingId == ownerKey }?.accessToken ?: return null
                                val refreshedVms = MuseApi.fetchVmsWithStatus(latestAccess, apiRoot).first
                                val updated = MuseApi.requireVm(refreshedVms, targetVmId)
                                target = links.cacheVmTarget(ownerKey, targetVmId, updated.vmAuthToken, target.noiseHost)
                            }
                        }
                    }
                    _state.update { s ->
                        if (isCallGenActive(callGen)) {
                            s.copy(
                                errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                errorMessage = s(R.string.error_vm_connect_timeout, "Timed out connecting to Muse VM. Please try again shortly."),
                            )
                        } else s
                    }
                    return null
                }

                if (!isCallGenActive(callGen)) return@launch
                val createdTrack = AndroidPcm24kTrack(usage = VoiceOutput.usage)
                val liftedTrack = LoudVoice(createdTrack)
                loudVoice = liftedTrack
                val meteredSink = object : io.github.muserooms.muse.protocol.VoicePcmSink by liftedTrack {
                    override fun write(pcm: ByteArray): Int {
                        val ahead = createdTrack.queuedBytes
                        val written = liftedTrack.write(pcm)
                        if (written > 0) {
                            VoiceLevel.recordPcmChunk(pcm, ahead)
                        }
                        return written
                    }

                    override fun flush(): Int {
                        VoiceLevel.clear()
                        return liftedTrack.flush()
                    }
                }
                synchronized(callLock) {
                    if (!isCallGenActive(callGen)) {
                        createdTrack.close()
                        return@launch
                    }
                    track = createdTrack
                }

                val pcmSource = CallInput(preRollBuffer) { isCallGenActive(callGen) }

                val callCfg = appContext?.let { IntegrationSettings.load(it) }
                val silencePreset = callCfg?.callSilencePreset ?: 0
                val callLimitSec = (callCfg?.callLimitMinutes?.coerceIn(1, 60) ?: 5) * 60.0
                val (baseFirstMs, talkMs, questionMs) = SILENCE_WAITS[silencePreset.coerceIn(0, SILENCE_WAITS.lastIndex)]
                // Shorter initial silence window (5s) for wake-word calls to drop false wakes faster,
                // while keeping the full 7-8s window for manual tap-to-talk calls.
                val firstMs = if (wakeGeneration != null) minOf(baseFirstMs, 5_000L) else baseFirstMs
                val silenceTimer = CallSilenceTimer(firstMs, talkMs, questionMs) { seconds ->
                    if (isCallGenActive(callGen)) {
                        _state.update { if (isCallGenActive(callGen)) it.copy(hangupSeconds = seconds) else it }
                        Log.i(TAG, "Silence countdown: $seconds")
                    }
                }
                var userTurnCount = 0
                val events = CallCoordinator(
                    _state = _state,
                    active = { isCallGenActive(callGen) },
                    silenceTimer = silenceTimer,
                    onEndWord = { hangupCall("end_word", expectedCall = callGen) },
                    onQuickAction = { said ->
                        val isFirstTurn = userTurnCount == 0
                        userTurnCount++
                        if (EndWords.matches(said, isFirstTurn)) {
                            hangupCall("end_word", expectedCall = callGen)
                            true
                        } else {
                            val handled = handleVoiceUtterance(said, firstUtterance = false)
                            if (handled) hangupCall("quick_action", expectedCall = callGen)
                            handled
                        }
                    },
                ) {
                    preRollBuffer.muteUntil(SystemClock.elapsedRealtime() + READY_CHIME_MUTE_MS)
                    LowLatencyEarcons.playReady()
                }
                fun cleanupFailure(session: LinkSession): (String, ByteArray) -> Unit = { id, body ->
                    enqueuePendingEndCall(ownerKey, session.vmId, id, body)
                }
                var admissionSent = false

                val useVideoCall = _state.value.videoCallEnabled
                h264Decoder.resetSession()

                suspend fun runOnSession(session: LinkSession) {
                    if (!isCallGenActive(callGen)) return
                    val control = activeControlLink.get()
                    check(control == null || control.ownerKey == ownerKey && control.session.vmId == session.vmId) {
                        "Call aborted because connection target changed"
                    }
                    if (threadId == null && destination != null) {
                        check(chats?.vmId == session.vmId) { "Call aborted because chat destination Muse changed" }
                    }
                    val call: RealtimeCall = if (useVideoCall) {
                        VideoCall(
                            session = session,
                            deviceId = pairing.nodeId,
                            videoSink = h264Decoder,
                            threadId = destination,
                            halfDuplex = true,
                            silenceTimer = silenceTimer,
                            overallTimeoutSec = callLimitSec,
                            onRemoteCleanupFailed = cleanupFailure(session),
                            onEvent = events::onVideo,
                        )
                    } else {
                        VoiceCall(
                            session = session,
                            deviceId = pairing.nodeId,
                            threadId = destination,
                            screen = true,
                            halfDuplex = true,
                            holdMicDuringReply = true,
                            silenceTimer = silenceTimer,
                            overallTimeoutSec = callLimitSec,
                            onRemoteCleanupFailed = cleanupFailure(session),
                            onEvent = events::onVoice,
                        )
                    }
                    synchronized(callLock) {
                        if (!isCallGenActive(callGen)) return
                        currentCall = call
                    }
                    val reason = try {
                        call.run(pcmSource, meteredSink)
                    } finally {
                        admissionSent = call.admissionSent
                        if (useVideoCall) {
                            Log.i(TAG, "Video call ended: decoded=${h264Decoder.decodedFrames.get()}, dropped=${h264Decoder.dropped}")
                        }
                    }
                    CallDiagnostics.record("call", reason)
                }

                val prewarmed = links.takePrewarmedVoiceLink(ownerKey, connectedVmId())
                if (prewarmed != null) {
                    voiceLinkStop = prewarmed.stopSignal
                    Log.i(TAG, "startVoiceCall: fast-path prewarmed Noise session (${SystemClock.elapsedRealtime() - callStartMs}ms, video=$useVideoCall)")
                    try {
                        runOnSession(prewarmed.session)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (admissionSent || !isCallGenActive(callGen)) throw e
                        Log.w(TAG, "Prewarmed transport failed before admission, reopening")
                        synchronized(callLock) {
                            if (isCallGenActive(callGen)) {
                                currentCall = null
                            }
                        }
                        voiceLinkStop?.complete(Unit)
                        voiceLinkStop = null
                        links.cachedVmTarget = null
                        val fresh = openFreshVoiceSession(allowCache = false) ?: return@launch
                        voiceLinkStop = fresh.second
                        runOnSession(fresh.first)
                    }
                } else {
                    val fresh = openFreshVoiceSession(allowCache = true) ?: return@launch
                    voiceLinkStop = fresh.second
                    Log.i(TAG, "startVoiceCall: fresh Noise transport ready in ${SystemClock.elapsedRealtime() - callStartMs}ms (video=$useVideoCall)")
                    runOnSession(fresh.first)
                }
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                CallDiagnostics.record("call", "timeout")
                if (isCallGenActive(callGen)) _state.update {
                    if (it.showsEndWarning()) it else it.copy(
                        errorSeverity = ErrorSeverity.NETWORK_WARNING,
                        errorMessage = s(R.string.error_call_timeout, "Call processing timed out"),
                    )
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                CallDiagnostics.record("call", "failed")
                if (isCallGenActive(callGen)) {
                    _state.update {
                        if (it.showsEndWarning()) it else it.copy(
                            errorSeverity = ErrorSeverity.NETWORK_WARNING,
                            errorMessage = sf(R.string.error_call_failed, "Call error: %1\$s", e.message ?: s(R.string.error_disconnected_short, "disconnected")),
                        )
                    }
                }
            } finally {
                var endedAsActiveCall = false
                synchronized(callLock) {
                    if (activeCallGen == callGen) {
                        endedAsActiveCall = true
                        activeCallGen = 0L
                        activeCallOwnerKey = ""
                        closingSinceElapsedMs = SystemClock.elapsedRealtime()
                        closingCallJob = activeCallJob
                        activeCallJob = null
                        currentCall = null
                    }
                }
                voiceLinkStop?.complete(Unit)
                VoiceLevel.clear()
                loudVoice?.ended()
                try {
                    track?.close()
                } catch (_: Exception) {
                }
                appContext?.let { CallVolume.restore(it) }
                if (endedAsActiveCall) {
                    resetCallState(SystemClock.elapsedRealtime() + POST_HANGUP_GUARD_MS)
                    LowLatencyEarcons.playEnd()
                    resumeAfterCall(500L)
                    if (!AlarmRinger.isRinging) {
                        RadioStreamPlayer.resumeAfterVoice()
                    }
                }
                try {
                    if (screenWl?.isHeld == true) screenWl.release()
                } catch (_: Exception) {
                }
                try {
                    if (wl?.isHeld == true) wl.release()
                } catch (_: Exception) {
                }
            }
        }
        val shouldStart = synchronized(callLock) {
            if (activeCallGen == callGen) {
                activeCallJob = launchedJob
                true
            } else {
                launchedJob.cancel()
                false
            }
        }
        if (shouldStart) {
            launchedJob.start()
        }
        return true
    }

    private fun wakeDisplayAndBringToFront() {
        val ctx = appContext ?: return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            @Suppress("DEPRECATION")
            val pulse = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "echomuse:wakeword_wakeup",
            )
            pulse?.acquire(10_000L)
        } catch (_: Exception) {
        }
        try {
            val launch = Intent(ctx, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            ctx.startActivity(launch)
        } catch (_: Exception) {
        }
    }

    fun bargeInCall() {
        val call = currentCall ?: return
        scope.launch {
            try {
                call.bargeIn()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun hangupCall(reason: String = "user_hangup", expectedCall: Long? = null) {
        var jobToCancel: Job? = null
        var callToStop: RealtimeCall? = null
        var wasActive = false
        val guardUntil = SystemClock.elapsedRealtime() + POST_HANGUP_GUARD_MS

        synchronized(callLock) {
            if (expectedCall != null && activeCallGen != expectedCall) return
            if (activeCallGen != 0L || _state.value.callPhase != CallPhase.IDLE) {
                wasActive = true
                activeCallGen = 0L
                activeCallOwnerKey = ""
                jobToCancel = activeCallJob
                activeCallJob = null
                callToStop = currentCall
                currentCall = null
                closingSinceElapsedMs = SystemClock.elapsedRealtime()
                closingCallJob = jobToCancel
            }
        }

        resetCallState(guardUntil)
        if (wasActive) {
            appContext?.let { CallVolume.restore(it) }
            LowLatencyEarcons.playEnd()
            RadioStreamPlayer.resumeAfterVoice()
        }

        // Leave the transport and playback owner alive until end-call completes.
        callToStop?.requestHangup(reason) ?: jobToCancel?.cancel()
        if (wasActive) resumeAfterCall(300L)
    }

    private fun resetCallState(guardUntil: Long) {
        preRollBuffer.reset()
        wakeCalls.reset()
        h264Decoder.resetSession()
        _state.update {
            it.copy(
                callPhase = CallPhase.IDLE,
                hangupSeconds = 0,
                micRms = 0,
                liveVideoActive = false,
                videoTransport = "",
                postHangupGuardUntilElapsedMs = guardUntil,
            )
        }
    }

    private fun resumeAfterCall(delayMs: Long) {
        if (_state.value.isPaired && _state.value.linkConnected) {
            links.ensurePrewarmedVoiceLink(delayMs = delayMs)
            triggerAvatarSync(delayMs = 1_500L)
        }
    }

    private fun EchoMuseUiState.showsEndWarning() =
        errorMessage.isNotEmpty() && errorMessage == endWarningText

    private fun EchoMuseUiState.clearEndWarning() =
        if (showsEndWarning()) copy(errorSeverity = ErrorSeverity.NONE, errorMessage = "") else this

    internal fun enqueuePendingEndCall(
        ownerKey: String,
        vmId: String,
        callId: String,
        bodyBytes: ByteArray,
        autoFlush: Boolean = true,
    ) {
        if (!pendingEndCalls.enqueue(ownerKey, vmId, callId, bodyBytes)) return
        Log.w(TAG, "Waiting for end-call acknowledgement")
        val warning = s(R.string.error_end_call_pending, "Could not confirm call end; wake-word listening is paused")
        endWarningText = warning
        _state.update { s ->
            if (s.pairedOwnerKey != ownerKey) s else s.copy(
                wakeListeningActive = false, errorSeverity = ErrorSeverity.NETWORK_WARNING,
                errorMessage = warning,
            )
        }
        if (autoFlush) {
            pendingEndCallRetryJob?.cancel()
            pendingEndCallRetryJob = scope.launch {
                val retryDelays = longArrayOf(0L, 5_000L, 15_000L, 45_000L)
                for (waitMs in retryDelays) {
                    if (waitMs > 0L) delay(waitMs)
                    if (!pendingEndCalls.hasPending(ownerKey)) break
                    flushPendingEndCalls(ownerKey)
                }
                if (!pendingEndCalls.paused) {
                    _state.update { if (it.pairedOwnerKey == ownerKey) it.clearEndWarning() else it }
                }
            }
        }
    }

    private suspend fun flushPendingEndCalls(ownerKey: String) = endCallFlushMutex.withLock {
        if (ownerKey.isEmpty()) return@withLock
        val link = activeControlLink.get() ?: return@withLock
        if (link.ownerKey != ownerKey) return@withLock
        val session = link.session
        for (item in pendingEndCalls.snapshot(ownerKey, session.vmId)) {
            if (store?.matchesPairing(ownerKey) == false) break
            if (activeControlLink.get() !== link || !session.isReadyAndOpen) break
            val result = try {
                session.sendEndCall(item.bodyBytes, timeoutMs = 5_000L)
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "End-call retry timed out")
                EndCallResult.UNCONFIRMED
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Log.w(TAG, "End-call retry failed")
                EndCallResult.UNCONFIRMED
            }
            if (pendingEndCalls.complete(item, result)) {
                wakeCalls.reset()
                _state.update {
                    if (it.pairedOwnerKey == ownerKey && !pendingEndCalls.paused) it.clearEndWarning() else it
                }
            }
        }
    }

    private fun ensureBackgroundLoops() {
        ensureLinkLoop()
        ensureTokenRotationLoop()
        ensureAvatarSyncLoop()
        if (_state.value.hasMicPermission) {
            capture.ensureAudioLoop()
        }
    }

    private fun ensureAvatarSyncLoop() {
        if (avatarSyncLoopJob?.isActive == true) return
        avatarSyncLoopJob = scope.launch {
            // Interrupt the standby delay on call entry, not on every mic level or phase change.
            state.map { it.callPhase != CallPhase.IDLE }.distinctUntilChanged().collectLatest { inCall ->
                val interval = if (inCall) CALL_AVATAR_SYNC_INTERVAL_MS else AVATAR_SYNC_INTERVAL_MS
                while (isActive) {
                    delay(interval)
                    val current = state.value
                    if (current.isPaired && current.linkConnected) triggerAvatarSync()
                }
            }
        }
    }

    @Synchronized
    private fun triggerAvatarSync(delayMs: Long = 0L) {
        val st = store ?: return
        val baseDir = storeDir ?: return
        if (appContext == null) return
        if (avatarSyncJob?.isActive == true) return
        avatarSyncJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            val pairing = st.loadPairing() ?: return@launch
            val link = activeControlLink.get() ?: return@launch
            val ownerKey = pairing.pairingId
            val session = link.session
            if (link.ownerKey != ownerKey || !session.isReadyAndOpen) return@launch
            avatarSyncOwnerKey = ownerKey
            // The standby portrait and the call avatar both use a white background.
            val synced = AvatarSync.sync(session, baseDir, ownerKey, preferLight = true) { updated ->
                if (st.matchesPairing(ownerKey)) {
                    _state.update { s ->
                        if (s.pairedOwnerKey == ownerKey || s.pairedOwnerKey.isEmpty()) s.copy(avatarAssets = updated) else s
                    }
                }
            }
            if (st.matchesPairing(ownerKey) && _state.value.avatarAssets != synced) {
                _state.update { s ->
                    if (s.pairedOwnerKey == ownerKey || s.pairedOwnerKey.isEmpty()) s.copy(avatarAssets = synced) else s
                }
            }
        }
    }

    private fun restartLinkLoop(forOwnerKey: String = store?.loadPairing()?.pairingId ?: "", clearVmCache: Boolean = false) {
        links.clearPrewarmedVoiceLink(clearVmCache = clearVmCache)
        val oldStop = linkStopDeferred
        linkStopDeferred = null
        oldStop?.complete(Unit)
        val oldJob = linkLoopJob
        linkLoopJob = null
        oldJob?.cancel()
        activeControlLink.set(null)
        _state.update { s ->
            if (s.isPaired && s.linkConnected) {
                s.copy(
                    linkConnected = false,
                    linkStatusText = sf(R.string.status_reconnecting, "%1\$s reconnecting…", s.museName),
                )
            } else {
                s
            }
        }
        activeLinkOwnerKey = forOwnerKey
        ensureLinkLoop(previousJob = oldJob)
    }

    internal fun handleControlRegistered(
        ownerKey: String,
        pairingUsername: String,
        vmId: String,
        vmAuthToken: String,
        noiseHost: String,
        session: LinkSession,
        resolvedMuseName: String?,
        sessionSeq: Long = nextControlSessionSeq.incrementAndGet(),
    ) {
        val st = store
        if (ownerKey.isEmpty() || !session.isReadyAndOpen) return
        if (st != null && !st.matchesPairing(ownerKey)) return
        val link = activeControlLink.updateAndGet { cur ->
            when {
                cur == null -> OwnedControlSession(ownerKey, session, sessionSeq)
                cur.ownerKey == ownerKey && cur.session === session -> cur
                cur.ownerKey == ownerKey && cur.session.isReadyAndOpen && cur.seq > sessionSeq -> cur
                else -> OwnedControlSession(ownerKey, session, sessionSeq)
            }
        }
        if (link == null || link.session !== session || !session.isReadyAndOpen) {
            if (link?.session === session && !session.isReadyAndOpen) {
                activeControlLink.compareAndSet(link, null)
            }
            return
        }
        if (st != null && !st.matchesPairing(ownerKey)) {
            activeControlLink.compareAndSet(link, null)
            return
        }
        links.cacheVmTarget(ownerKey, vmId, vmAuthToken, noiseHost)
        val baseDir = storeDir
        val diskAvatar = if (st != null && baseDir != null) {
            val (liveOwner, loaded) = AvatarSync.reconcileAndLoadCache(baseDir) {
                st.loadPairing()?.pairingId ?: ""
            }
            if (liveOwner == ownerKey) loaded else return
        } else {
            AvatarAssets()
        }
        val name = resolvedMuseName?.takeIf { it.isNotBlank() } ?: "Muse"
        _state.update { prev ->
            if (activeControlLink.get() !== link || !session.isReadyAndOpen || (st != null && !st.matchesPairing(ownerKey))) {
                prev
            } else {
                val sameOwner = prev.pairedOwnerKey == ownerKey
                prev.copy(
                    isPaired = true,
                    pairedOwnerKey = ownerKey,
                    chats = if (sameOwner) prev.chats else ChatTargets.load(baseDir, ownerKey, mainChatNames()),
                    pairedUsername = pairingUsername,
                    museName = name,
                    linkConnected = true,
                    linkStatusText = sf(R.string.status_connected, "%1\$s connected", name),
                    suspendedVmId = null,
                    avatarAssets = if (!sameOwner) {
                        diskAvatar
                    } else if (prev.avatarAssets.ownerKey == ownerKey && prev.avatarAssets.hasAnyMedia) {
                        prev.avatarAssets
                    } else {
                        diskAvatar
                    },
                    pinnedNotice = if (sameOwner) prev.pinnedNotice else "",
                    transcriptText = if (sameOwner) prev.transcriptText else "",
                    errorSeverity = ErrorSeverity.NONE,
                    errorMessage = "",
                )
            }
        }
        if (pendingEndCalls.hasPending(ownerKey)) {
            scope.launch {
                flushPendingEndCalls(ownerKey)
            }
        }
        forwardPendingEvents()
        if (!isCallActive) links.ensurePrewarmedVoiceLink()
        triggerAvatarSync()
    }

    private val eventForwardMutex = Mutex()

    private fun forwardPendingEvents() {
        val ctx = appContext ?: return
        if (!IntegrationSettings.load(ctx).forwardEventsToMuse) return
        val link = activeControlLink.get() ?: return
        val session = link.session
        if (!session.isReadyAndOpen || store?.matchesPairing(link.ownerKey) != true) return
        scope.launch(Dispatchers.IO) {
            eventForwardMutex.withLock {
                while (isActive) {
                    val ev = eventStore.nextToForward() ?: break
                    val liveLink = activeControlLink.get() ?: break
                    if (!liveLink.session.isReadyAndOpen || store?.matchesPairing(liveLink.ownerKey) != true) break
                    val msg = "[EchoMuse event: ${ev.type}] ${ev.payload}"
                    val sent = runCatching {
                        withTimeout(10_000L) {
                            liveLink.session.sendChat(msg, sessionId = null)
                        }
                    }.isSuccess
                    if (!sent) break
                    eventStore.markForwarded(ev.id)
                }
            }
        }
    }

    private fun ensureLinkLoop(previousJob: Job? = null) {
        if (appContext == null) return
        if (linkLoopJob?.isActive == true) return
        linkLoopJob = scope.launch {
            if (previousJob != null && previousJob.isActive) {
                runCatching { previousJob.join() }
            }
            var backoffMs = 2000L
            var idleBackoffMs = 3000L
            var unreachableBackoffMs = 5000L
            val authGate = AuthRejectionGate()
            while (isActive) {
                val st = store
                val pairing = st?.loadPairing()
                if (st == null || pairing == null) {
                    activeLinkOwnerKey = ""
                    _state.update { it.copy(linkConnected = false, linkStatusText = s(R.string.status_unpaired, "Unpaired")) }
                    delay(idleBackoffMs)
                    idleBackoffMs = (idleBackoffMs * 2).coerceAtMost(30_000L)
                    continue
                }
                val ownerKey = pairing.pairingId
                activeLinkOwnerKey = ownerKey
                if (!isNetworkOnline()) {
                    if (st.matchesPairing(ownerKey)) {
                        _state.update {
                            it.copy(
                                linkConnected = false,
                                linkStatusText = s(R.string.status_wifi_disconnected, "Wi-Fi disconnected"),
                                errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                errorMessage = s(R.string.error_wifi_disconnected, "Wi-Fi is disconnected"),
                            )
                        }
                    }
                    delay(idleBackoffMs)
                    idleBackoffMs = (idleBackoffMs * 2).coerceAtMost(30_000L)
                    continue
                }
                idleBackoffMs = 3000L

                val apiRoot = ServerHosts.apiRoot(pairing.apiUrlV2)
                val (vms, status) = MuseApi.fetchVmsWithStatus(pairing.accessToken, apiRoot)
                if (!isActive || !st.matchesPairing(ownerKey)) continue
                if (authGate.onFetchStatus(ownerKey, status)) {
                    val rotResult = rotateDeviceTokenWithStatus(pairing)
                    val waitMs = authGate.delayAfterRefreshMs(ownerKey, rotResult.first, rotResult.second)
                    if (isActive && waitMs > 0L && st.matchesPairing(ownerKey)) {
                        _state.update {
                            it.copy(
                                linkConnected = false,
                                linkStatusText = s(R.string.status_waiting_auth_refresh, "Waiting to refresh auth"),
                                errorSeverity = ErrorSeverity.NETWORK_WARNING,
                                errorMessage = if (rotResult.first) {
                                    s(R.string.error_token_rejected_retry, "Token rejected by server. Retrying shortly.")
                                } else {
                                    s(R.string.error_token_refresh_temp, "Temporary token refresh failure. Retrying.")
                                },
                            )
                        }
                        delay(waitMs)
                    }
                    continue
                }
                val chosen = MuseApi.selectVm(vms, pairing.preferredVmId)
                val vmId = chosen?.let { MuseApi.vmSessionId(it) } ?: ""
                if (chosen == null || vmId.isEmpty()) {
                    if (st.matchesPairing(ownerKey)) {
                        _state.update { it.copy(linkConnected = false, linkStatusText = s(R.string.status_waiting_vm, "Waiting for VM")) }
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
                    continue
                }

                _state.update { it.observeVm(ownerKey, vmId, chosen.suspended) }
                val stopDef = CompletableDeferred<Unit>()
                linkStopDeferred = stopDef
                val noiseHost = ServerHosts.noiseHost(pairing.noiseHost)
                val sessionStartMs = SystemClock.elapsedRealtime()
                val sessionSeq = nextControlSessionSeq.incrementAndGet()
                lateinit var session: LinkSession
                session = LinkSession(
                    noiseHost = noiseHost,
                    vmId = vmId,
                    vmAuthToken = chosen.vmAuthToken,
                    device = buildDeviceDescription(pairing.nodeId),
                    registerDevice = true,
                    commandSlots = commandSlots,
                    onCommandEvent = CallDiagnostics::record,
                    ownerGuard = { st.matchesPairing(ownerKey) },
                    onRegistered = { resolvedMuseName ->
                        CallDiagnostics.record("control", "registered")
                        handleControlRegistered(
                            ownerKey = ownerKey,
                            pairingUsername = pairing.username,
                            vmId = vmId,
                            vmAuthToken = chosen.vmAuthToken,
                            noiseHost = noiseHost,
                            session = session,
                            resolvedMuseName = resolvedMuseName,
                            sessionSeq = sessionSeq,
                        )
                    },
                    commands = { buildDeviceCommands(this, ownerKey, runtimeSoundPlayer) },
                    crashReports = st.crashReports,
                )

                val outcome = runControlSession(ownerKey, session, stopDef)
                if (!isActive) break
                if (!st.matchesPairing(ownerKey)) continue

                when (outcome) {
                    LinkOutcome.UNPAIRED -> {
                        if (st.unpairIfOwner(ownerKey)) {
                            handleAuthUnpaired("remote_unpair", s(R.string.error_remote_unpaired, "Unpaired from Muse"))
                        }
                    }
                    LinkOutcome.UNREACHABLE -> {
                        st.wake(pairing, vmId)
                        val jitter = java.util.concurrent.ThreadLocalRandom.current().nextLong(0L, 1_500L)
                        delay(unreachableBackoffMs + jitter)
                        unreachableBackoffMs = (unreachableBackoffMs * 2).coerceAtMost(60_000L)
                    }
                    LinkOutcome.FORBIDDEN -> {
                        unreachableBackoffMs = 5000L
                        backoffMs = (backoffMs * 2).coerceIn(15_000L, 60_000L)
                        delay(backoffMs)
                    }
                    LinkOutcome.STOPPED -> {
                        unreachableBackoffMs = 5000L
                        delay(500L)
                    }
                    else -> {
                        unreachableBackoffMs = 5000L
                        val livedMs = SystemClock.elapsedRealtime() - sessionStartMs
                        backoffMs = if (livedMs >= 30_000L) 1500L else (backoffMs * 2).coerceAtMost(60_000L)
                        delay(backoffMs)
                    }
                }
            }
        }
    }

    private fun ensureTokenRotationLoop() {
        if (tokenRotateJob?.isActive == true) return
        tokenRotateJob = scope.launch {
            var failBackoffMs = 60_000L
            while (isActive) {
                delay(failBackoffMs)
                val pairing = store?.loadPairing() ?: run {
                    failBackoffMs = 120_000L
                    continue
                }
                val ageSec = (System.currentTimeMillis() / 1000L) - pairing.accessTokenSavedAt
                if (ageSec >= 3 * 3600L && isNetworkOnline()) {
                    val (ok, code) = rotateDeviceTokenWithStatus(pairing)
                    failBackoffMs = if (ok || code == 401) {
                        60_000L
                    } else {
                        (failBackoffMs * 2).coerceAtMost(15 * 60_000L)
                    }
                } else {
                    failBackoffMs = 60_000L
                }
            }
        }
    }

    internal suspend fun runControlSession(
        ownerKey: String,
        session: LinkSession,
        stopDef: CompletableDeferred<Unit>,
    ): LinkOutcome {
        val st = store
        val outcome = try {
            session.run(stopDef)
        } finally {
            closeSoundPlayer()
            activeControlLink.updateAndGet { cur ->
                if (cur != null && (cur.session === session || !cur.session.isReadyAndOpen)) null else cur
            }
        }
        if (!currentCoroutineContext().isActive) return outcome
        if (st != null && !st.matchesPairing(ownerKey)) return outcome
        _state.update { s ->
            if (hasLiveControlSession(ownerKey)) s
            else s.copy(
                linkConnected = false,
                linkStatusText = if (s.isPaired) {
                    sf(R.string.status_reconnecting, "%1\$s reconnecting…", s.museName)
                } else {
                    s(R.string.status_unpaired, "Unpaired")
                },
            )
        }
        return outcome
    }

    internal fun handleAuthUnpaired(hangupReason: String, message: String) {
        val st = store
        val stillPaired = st?.loadPairing() != null
        if (!stillPaired) {
            stopBlePairing()
            closeSoundPlayer()
            linkStopDeferred?.complete(Unit)
            activeControlLink.set(null)
            val baseDir = storeDir ?: appContext?.let { File(it.filesDir, "musegadget") }
            if (st != null) {
                pendingEndCalls.retainOwner("")
                if (baseDir != null) {
                    AvatarSync.reconcileAndLoadCache(baseDir) { st.loadPairing()?.pairingId ?: "" }
                }
            } else {
                pendingEndCalls.clear()
                if (baseDir != null) AvatarSync.clearCache(baseDir)
            }
            links.clearPrewarmedVoiceLink(clearVmCache = true)
            avatarSyncJob?.cancel()
            avatarSyncJob = null
            avatarSyncOwnerKey = ""
            clearOwnerScopedLocalState()
            hangupCall(hangupReason)
        }
        refreshStateFromDisk()
        _state.update { s ->
            if (s.isPaired || st?.loadPairing() != null) s else s.copy(
                pairedOwnerKey = "",
                chats = ChatTargets(),
                activeChatName = "",
                pairedUsername = "",
                linkConnected = false,
                linkStatusText = s(R.string.status_unpaired, "Unpaired"),
                avatarAssets = AvatarAssets(),
                museName = "Muse",
                pinnedNotice = "",
                transcriptText = "",
                setupOverrideStep = if (s.hasSdkToken) 2 else 1,
                errorSeverity = ErrorSeverity.AUTH_REQUIRED,
                pairingStatusText = message,
                errorMessage = message,
            )
        }
    }

    private suspend fun rotateDeviceTokenWithStatus(pairing: SavedPairing): Pair<Boolean, Int?> =
        tokenRotationMutex.withLock {
            val st = store ?: return@withLock false to null
            val latest = st.loadPairing() ?: return@withLock false to null
            if (latest.pairingId != pairing.pairingId) return@withLock false to null
            val result = st.refresh(latest)
            if (result.first || result.second == 401) links.clearPrewarmedVoiceLink(clearVmCache = true)
            if (result.second == 401 && st.loadPairing() == null) {
                handleAuthUnpaired("refresh_rejected", s(R.string.error_device_token_rejected, "Device token rejected. Please pair again."))
            }
            result
        }

    internal fun levelForPercent(percent: Int, max: Int): Int = (percent * max / 100.0).roundToInt()

    internal fun buildDeviceDescription(nodeId: String): DeviceDescription =
        DeviceDescription(
            nodeId = nodeId,
            displayName = "Echo Show 5",
            version = MuseApi.APP_VERSION,
            modelId = "echo-show-5-cronos",
            modelName = "Amazon Echo Show 5 2nd Gen",
            guide = deviceGuide(s(R.string.chat_first_message, ChatTargets.FIRST_MESSAGE)),
        )

    private val chat = ChatController(
        _state, { store?.matchesPairing(it) == true }, { activeControlLink.get()?.session },
        { storeDir }, ::mainChatNames, ::s,
    )

    internal suspend fun changeChat(
        owner: String,
        name: String,
        action: ChatAction,
        session: LinkSession? = activeControlLink.get()?.session,
    ): ChatTargets = chat.changeChat(owner, name, action, session)

    private fun chatCommands(session: LinkSession, owner: String): List<Command> {
        val firstMsg = s(R.string.chat_first_message, ChatTargets.FIRST_MESSAGE)
        val name = Parameter(JsonType.STRING, "Exact local chat name, up to 32 characters.")
        fun status(chats: ChatTargets): JSONObject {
            val state = _state.value
            return JSONObject().put("next", chats.selected)
                .put("active", if (state.callPhase == CallPhase.IDLE) JSONObject.NULL else state.activeChatName)
        }
        return listOf(
            Command(
                "chat.current",
                "Get the active and next voice and video call destinations on Echo Muse, including side chats.",
            ) {
                status(chat.chatsFor(owner, session))
            },
            Command(
                "chat.list",
                "List main and side chats available for voice and video calls on this Echo Muse. Check before creating or switching.",
            ) {
                val chats = chat.chatsFor(owner, session)
                status(chats).put("names", JSONArray(listOf(ChatTargets.MAIN) + chats.threads.keys))
            },
            Command(
                "chat.switch",
                "Select a listed side chat or Main for future voice and video calls on Echo Muse. The current call stays in place.",
                required = mapOf("name" to name),
            ) {
                status(changeChat(owner, it.getString("name"), ChatAction.SELECT, session))
            },
            Command(
                "chat.create",
                "Create a side chat for voice and video calls on Echo Muse. " +
                    "Set select=true to use it from the next call. " +
                    "Ask permission before sending \"$firstMsg\" to a new chat. Never retry automatically.",
                required = mapOf(
                    "name" to name,
                    "select" to Parameter(JsonType.BOOLEAN, "Use for future calls if true."),
                    "confirmed" to Parameter(JsonType.BOOLEAN, "User confirmed sending the initial message."),
                ),
            ) {
                if (!it.getBoolean("confirmed")) throw CommandFailure("confirmation_required", s(R.string.chat_error_confirmation_required, "Confirmation is required before creating a chat."))
                val action = if (it.getBoolean("select")) ChatAction.CREATE_AND_SELECT else ChatAction.CREATE
                status(changeChat(owner, it.getString("name"), action, session))
            },
            Command(
                "chat.reset",
                "Clear saved side chat destinations on this Echo Muse and return to Main (useful after changing Muse VM).",
            ) {
                status(changeChat(owner, ChatTargets.MAIN, ChatAction.RESET, session))
            },
        )
    }

    internal fun buildDeviceCommands(
        session: LinkSession,
        ownerKey: String,
        player: SoundPlayer,
    ): List<Command> {
        suspend fun invokeGuarded(cmdName: String, params: JSONObject): JSONObject {
            if (store?.matchesPairing(ownerKey) != true) {
                throw CommandFailure("unpaired", "unpaired")
            }
            return dispatchDeviceCommand(cmdName, params, ownerKey)
        }
        val guardedPlayer = object : SoundPlayer {
            override val state get() = player.state
            override val interruptions get() = player.interruptions
            override suspend fun play(mp3: ByteArray, limitMs: Int, beforeStart: () -> Unit): Int {
                if (store?.matchesPairing(ownerKey) != true) {
                    throw CommandFailure("unpaired", "unpaired")
                }
                return player.play(mp3, limitMs, beforeStart)
            }
        }
        val percentParam = mapOf(
            "percent" to Parameter(JsonType.INTEGER, "Absolute percentage from 0 to 100 inclusive."),
        )
        return listOf(
            session.soundPlayCommand(guardedPlayer),
            Command(
                name = "echomuse.health",
                description = "Report muse-gadget-android sdk_version, uptime, JVM memory usage, and Hey Muse wake-word status on Echo Show 5.",
            ) { params -> invokeGuarded("echomuse.health", params) },
            Command(
                name = "display.card",
                description = "Show or clear a short text note on the Echo Show 5 ambient standby display.",
                required = mapOf(
                    "text" to Parameter(JsonType.STRING, "Note text to pin on screen, or empty string to clear."),
                ),
            ) { params -> invokeGuarded("display.card", params) },
            Command(
                name = "audio.set_volume",
                description = "Set media volume to the nearest supported step. Zero mutes playback.",
                required = percentParam,
            ) { params -> invokeGuarded("audio.set_volume", params) },
            Command(
                name = "display.set_brightness",
                description = "Set manual system brightness. Zero means minimum, not screen off. Night dim still overrides brightness outside calls.",
                required = percentParam,
            ) { params -> invokeGuarded("display.set_brightness", params) },
        ) + chatCommands(session, ownerKey) + MediaControls.descriptions.map { (name, description) ->
            Command(name = name, description = description) { params -> invokeGuarded(name, params) }
        } + extendedCommands.buildMuseCommands { cmdName, params ->
            if (store?.matchesPairing(ownerKey) != true) {
                throw CommandFailure("unpaired", "unpaired")
            }
            extendedCommands.execute(cmdName, params)
        } + RoomControls.commands(session) {
            if (store?.matchesPairing(ownerKey) != true) throw CommandFailure("unpaired", "unpaired")
        } + (quickActions?.buildMuseCommands { cmdName, params ->
            if (store?.matchesPairing(ownerKey) != true) {
                throw CommandFailure("unpaired", "unpaired")
            }
            quickActions?.executeCommand(cmdName, params)
                ?: throw CommandFailure("unavailable", "quick actions unavailable")
        } ?: emptyList())
    }

    internal suspend fun dispatchDeviceCommand(name: String, params: JSONObject, ownerKey: String): JSONObject {
        if (commandPermissions.isPending(name, ownerKey, SystemClock.elapsedRealtime())) {
            throw CommandPermissions.pendingError()
        }
        return try {
            executeDeviceCommand(name, params, ownerKey)
        } catch (e: CommandFailure) {
            if (e.code != CommandPermissions.REQUIRED) throw e
            val requested = withContext(Dispatchers.Main.immediate) {
                if (store?.matchesPairing(ownerKey) != true) {
                    CommandFailure("unpaired", "unpaired")
                } else {
                    commandPermissions.request(name, params, ownerKey, SystemClock.elapsedRealtime())
                }
            }
            throw requested
        }
    }

    private val deviceCommands = DeviceCommandHandler(_state, { store }, { appContext }, ::closeSoundPlayer)

    internal fun executeDeviceCommand(
        name: String,
        params: JSONObject,
        ownerKey: String? = null,
        onBeforeStateUpdateForTest: (() -> Unit)? = null,
        allowLocal: Boolean = false,
    ): JSONObject = deviceCommands.executeDeviceCommand(name, params, ownerKey, onBeforeStateUpdateForTest, allowLocal)

    private fun isNetworkOnline(): Boolean {
        val ctx = appContext ?: return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    internal fun shutdownForServiceDestroy() {
        capture.stop()
        stopBlePairing()
        hangupCall("service_destroy")
        linkStopDeferred?.complete(Unit)
        linkStopDeferred = null
        linkLoopJob?.cancel()
        linkLoopJob = null
        tokenRotateJob?.cancel()
        tokenRotateJob = null
        avatarSyncLoopJob?.cancel()
        avatarSyncLoopJob = null
        avatarSyncJob?.cancel()
        avatarSyncJob = null
        pendingEndCallRetryJob?.cancel()
        pendingEndCallRetryJob = null
        links.clearPrewarmedVoiceLink(clearVmCache = true)
        activeControlLink.set(null)
        activeLinkOwnerKey = ""
        avatarSyncOwnerKey = ""
        closeSoundPlayer()
        runCatching { RadioStreamPlayer.stop() }
        runCatching { haClient?.stop() }
        runCatching { openMeteo.stop() }
        runCatching { ambientLight.stop() }
        runCatching { metersServer.stop() }
        runCatching { mediaTracker.stop() }
        runCatching { bluetoothMusic.stop() }
        runCatching { LowLatencyEarcons.release() }
        synchronized(this) {
            appContext = null
        }
    }
}

class EchoMuseService : Service() {
    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>) {
        CallDiagnostics.snapshot().forEach { writer.println(it) }
    }

    companion object {
        const val CHANNEL_ID = "echomuse_resident"
        const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, EchoMuseService::class.java)
            context.startForegroundService(intent)
        }
    }

    private var wifiLowLatencyLock: WifiManager.WifiLock? = null
    private var wifiLockObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        EchoMuseRuntime.initialize(this)
        observeCallWifiLock()
    }

    private fun observeCallWifiLock() {
        wifiLockObserverJob?.cancel()
        wifiLockObserverJob = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            EchoMuseRuntime.state
                .map { it.callPhase != CallPhase.IDLE }
                .distinctUntilChanged()
                .collect { inCall ->
                    if (inCall) acquireLowLatencyWifiLock() else releaseLowLatencyWifiLock()
                }
        }
    }

    private fun acquireLowLatencyWifiLock() {
        try {
            if (wifiLowLatencyLock?.isHeld == true) return
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            wifiLowLatencyLock = (wifiLowLatencyLock ?: wm.createWifiLock(
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                "echomuse:wifi_low_latency",
            ).apply { setReferenceCounted(false) }).apply {
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLowLatencyWifiLock() {
        try {
            if (wifiLowLatencyLock?.isHeld == true) wifiLowLatencyLock?.release()
        } catch (_: Exception) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        EchoMuseRuntime.initialize(this)
        EchoMuseRuntime.refreshPermissions()
        return START_STICKY
    }

    override fun onDestroy() {
        wifiLockObserverJob?.cancel()
        wifiLockObserverJob = null
        EchoMuseRuntime.shutdownForServiceDestroy()
        releaseLowLatencyWifiLock()
        wifiLowLatencyLock = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannel()
        if (android.os.Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
        }
        EchoMuseRuntime.onConfigurationChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_content_text))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}

class AdminCommandReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SET_TOKEN = "io.echomuse.app.ACTION_SET_TOKEN"
        const val ACTION_START_PAIRING = "io.echomuse.app.ACTION_START_PAIRING"
        const val ACTION_STOP_PAIRING = "io.echomuse.app.ACTION_STOP_PAIRING"
        const val ACTION_START_CALL = "io.echomuse.app.ACTION_START_CALL"
        const val ACTION_HANGUP = "io.echomuse.app.ACTION_HANGUP"
        const val ACTION_TOGGLE_WAKEWORD = "io.echomuse.app.ACTION_TOGGLE_WAKEWORD"
        const val ACTION_CONFIG_INTEGRATIONS = "io.echomuse.app.ACTION_CONFIG_INTEGRATIONS"

        internal fun startCall(intent: Intent, start: (String?) -> Boolean): Boolean {
            if (!intent.hasExtra("thread_id")) return start(null)
            val threadId = intent.getStringExtra("thread_id")?.takeIf { it.isNotBlank() } ?: return false
            return start(threadId)
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val act = intent?.action ?: return
        EchoMuseRuntime.initialize(context)
        when (act) {
            ACTION_SET_TOKEN -> {
                val tok = intent.getStringExtra("token") ?: ""
                val res = EchoMuseRuntime.setSdkToken(tok)
                resultCode = if (res.isSuccess) 0 else 1
                resultData = if (res.isSuccess) {
                    "OK: ${EchoMuseRuntime.state.value.sdkTokenFingerprint}"
                } else {
                    "ERROR: ${res.exceptionOrNull()?.message}"
                }
            }
            ACTION_START_PAIRING -> {
                EchoMuseRuntime.openSetupStep(2)
                EchoMuseRuntime.startBlePairing(force = intent.getBooleanExtra("force", false))
                val state = EchoMuseRuntime.state.value
                resultCode = if (state.pairingWindowOpen) 0 else 1
                resultData = if (state.pairingWindowOpen) "OK: BLE advertising as ${state.bleName}" else state.pairingStatusText
            }
            ACTION_STOP_PAIRING -> {
                EchoMuseRuntime.stopBlePairing()
                resultCode = 0
                resultData = "OK: stopped"
            }
            ACTION_START_CALL -> {
                val started = startCall(intent) { EchoMuseRuntime.startVoiceCall(threadId = it) }
                resultCode = if (started) 0 else 1
                resultData = if (started) "OK: starting call" else "ERROR: invalid thread_id or call unavailable"
            }
            ACTION_HANGUP -> {
                EchoMuseRuntime.hangupCall()
                resultCode = 0
                resultData = "OK: hangup"
            }
            ACTION_TOGGLE_WAKEWORD -> {
                val next = !EchoMuseRuntime.state.value.wakeWordEnabled
                EchoMuseRuntime.setWakeWordEnabled(next)
                resultCode = 0
                resultData = "OK: wakeWordEnabled=$next"
            }
            ACTION_CONFIG_INTEGRATIONS -> {
                val cur = IntegrationSettings.load(context)
                val updated = cur.copy(
                    haUrl = intent.getStringExtra("ha_url")?.trim() ?: cur.haUrl,
                    haToken = intent.getStringExtra("ha_token")?.trim() ?: cur.haToken,
                    haWeatherEntity = intent.getStringExtra("ha_weather")?.trim() ?: cur.haWeatherEntity,
                    haMediaEntity = intent.getStringExtra("ha_media")?.trim() ?: cur.haMediaEntity,
                    haQuickEntities = intent.getStringExtra("ha_quick")?.let { raw ->
                        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    } ?: cur.haQuickEntities,
                    haActionsEnabled = if (intent.hasExtra("ha_actions")) intent.getBooleanExtra("ha_actions", cur.haActionsEnabled) else cur.haActionsEnabled,
                    haEventsEnabled = if (intent.hasExtra("ha_events")) intent.getBooleanExtra("ha_events", cur.haEventsEnabled) else cur.haEventsEnabled,
                    metersKey = intent.getStringExtra("meters_key")?.trim() ?: cur.metersKey,
                    micGainDb = if (intent.hasExtra("mic_gain_db")) {
                        val raw = intent.getIntExtra("mic_gain_db", cur.micGainDb)
                        if (raw < 0) -1 else raw.coerceIn(0, 15)
                    } else {
                        cur.micGainDb
                    },
                )
                EchoMuseRuntime.applyConfigChanges(context, updated)
                resultCode = 0
                resultData = "OK: ha=${updated.haUrl.isNotBlank()} actions=${updated.haActionsEnabled} meters=${updated.metersKey.isNotBlank()}"
            }
            "io.echomuse.app.ACTION_PREVIEW_UI" -> {
                val mode = intent.getStringExtra("mode") ?: "reset"
                EchoMuseRuntime.applyUiPreview(mode)
                resultCode = 0
                resultData = "OK: preview=$mode"
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            EchoMuseService.start(context)
            try {
                context.startActivity(
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }
    }
}
