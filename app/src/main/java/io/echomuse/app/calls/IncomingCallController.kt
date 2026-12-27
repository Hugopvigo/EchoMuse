package io.echomuse.app.calls

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.UUID

/**
 * Handles incoming Muse call requests with strict microphone privacy:
 * [request] only rings and surfaces the reason; [onAnswerStartCall] (and the mic)
 * is invoked exclusively when the user explicitly calls [answer].
 */
object IncomingCallController {
    data class IncomingCallRequest(
        val id: String,
        val reason: String,
        val video: Boolean,
        val receivedAtElapsedMs: Long,
    )

    const val RING_TIMEOUT_MS = 45_000L
    const val MISSED_COOLDOWN_MS = 60_000L
    const val DECLINED_COOLDOWN_MS = 5 * 60_000L

    private const val TAG = "IncomingCallController"
    private const val MAX_REASON_LEN = 200
    private const val WAKELOCK_TAG = "echomuse:incoming_call"

    private val lock = Any()
    private val _ringingFlow = MutableStateFlow<IncomingCallRequest?>(null)
    val ringingFlow: StateFlow<IncomingCallRequest?> = _ringingFlow.asStateFlow()

    @Volatile var clockMs: () -> Long = { SystemClock.elapsedRealtime() }
    @Volatile var isDndActive: (Context) -> Boolean = { ctx ->
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }
    @Volatile var isCallActive: () -> Boolean = { false }
    @Volatile var isAlarmRinging: () -> Boolean = { false }
    @Volatile var isAllowedBySettings: (Context) -> Boolean = { true }
    @Volatile var onEvent: (String, JSONObject) -> Unit = { _, _ -> }
    @Volatile var onAnswerStartCall: (Boolean) -> Unit = {}
    @Volatile var onRingStateChanged: (Boolean) -> Unit = {}

    private var cooldownUntilElapsedMs = 0L
    private var ringPlayer: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val mainHandler: Handler? by lazy {
        Looper.getMainLooper()?.let { Handler(it) }
    }

    private val timeoutRunnable = Runnable {
        end("missed", MISSED_COOLDOWN_MS)
    }

    fun request(context: Context, reason: String, video: Boolean): JSONObject {
        val app = context.applicationContext ?: context
        val trimmed = reason.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= MAX_REASON_LEN) {
            "reason must be 1..$MAX_REASON_LEN characters"
        }
        check(isAllowedBySettings(app)) { "Incoming calls from Muse are turned off" }
        check(!isDndActive(app)) { "Do Not Disturb is on" }
        check(!isAlarmRinging()) { "An alarm is ringing" }

        val req = synchronized(lock) {
            check(_ringingFlow.value == null && !isCallActive()) {
                "Already ringing or on a call"
            }
            val now = clockMs()
            val waitMs = cooldownUntilElapsedMs - now
            check(waitMs <= 0L) {
                "Please wait ${(waitMs + 999L) / 1000L} seconds before calling again"
            }
            val created = IncomingCallRequest(
                id = UUID.randomUUID().toString(),
                reason = trimmed,
                video = video,
                receivedAtElapsedMs = now,
            )
            _ringingFlow.value = created
            acquireWakeLockLocked(app)
            requestRingFocusLocked(app)
            startRingtoneIfLoudLocked(app)
            scheduleTimeoutLocked()
            created
        }

        onRingStateChanged(true)
        return JSONObject()
            .put("state", "ringing")
            .put("id", req.id)
            .put("timeout_s", RING_TIMEOUT_MS / 1000L)
    }

    fun answer() {
        val req = synchronized(lock) {
            val active = silenceLocked() ?: return
            cooldownUntilElapsedMs = 0L
            active
        }
        onRingStateChanged(false)
        onEvent("call.answered", JSONObject().put("id", req.id))
        onAnswerStartCall(req.video)
    }

    fun decline() = end("declined", DECLINED_COOLDOWN_MS)

    fun interrupt() = end("missed", MISSED_COOLDOWN_MS)

    internal fun onTimeout() = end("missed", MISSED_COOLDOWN_MS)

    internal fun resetForTest() {
        synchronized(lock) {
            silenceLocked()
            cooldownUntilElapsedMs = 0L
        }
        clockMs = { SystemClock.elapsedRealtime() }
        isDndActive = { ctx ->
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
        isCallActive = { false }
        isAlarmRinging = { false }
        isAllowedBySettings = { true }
        onEvent = { _, _ -> }
        onAnswerStartCall = {}
        onRingStateChanged = {}
    }

    private fun end(outcome: String, cooldownMs: Long) {
        val req = synchronized(lock) {
            val active = silenceLocked() ?: return
            cooldownUntilElapsedMs = clockMs() + cooldownMs
            active
        }
        onRingStateChanged(false)
        onEvent("call.$outcome", JSONObject().put("id", req.id))
    }

    private fun silenceLocked(): IncomingCallRequest? {
        val active = _ringingFlow.value ?: return null
        _ringingFlow.value = null
        mainHandler?.removeCallbacks(timeoutRunnable)
        ringPlayer?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
        ringPlayer = null
        abandonRingFocusLocked()
        releaseWakeLockLocked()
        return active
    }

    private fun scheduleTimeoutLocked() {
        mainHandler?.apply {
            removeCallbacks(timeoutRunnable)
            postDelayed(timeoutRunnable, RING_TIMEOUT_MS)
        }
    }

    private fun startRingtoneIfLoudLocked(app: Context) {
        val loud = try {
            val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL
        } catch (_: Exception) {
            false
        }
        if (!loud) return

        val candidates = listOfNotNull(
            Settings.System.DEFAULT_RINGTONE_URI,
            Settings.System.DEFAULT_NOTIFICATION_URI,
        )
        for (uri in candidates) {
            val mp = createPreparedRingtone(app, uri) ?: continue
            ringPlayer = mp
            try {
                mp.start()
                return
            } catch (e: Exception) {
                Log.w(TAG, "Failed starting ringtone: ${e.javaClass.simpleName}")
                try {
                    mp.release()
                } catch (_: Exception) {
                }
                ringPlayer = null
            }
        }
    }

    private fun createPreparedRingtone(app: Context, uri: Uri): MediaPlayer? {
        var mp: MediaPlayer? = null
        return try {
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(app, uri)
                isLooping = true
                prepare()
            }
            mp
        } catch (e: Exception) {
            try {
                mp?.release()
            } catch (_: Exception) {
            }
            Log.w(TAG, "Failed preparing ringtone URI $uri: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun requestRingFocusLocked(app: Context) {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()
            am.requestAudioFocus(req)
            audioManager = am
            focusRequest = req
        } catch (_: Exception) {
        }
    }

    private fun abandonRingFocusLocked() {
        val am = audioManager
        val req = focusRequest
        audioManager = null
        focusRequest = null
        if (am != null && req != null) {
            try {
                am.abandonAudioFocusRequest(req)
            } catch (_: Exception) {
            }
        }
    }

    private fun acquireWakeLockLocked(app: Context) {
        releaseWakeLockLocked()
        try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(RING_TIMEOUT_MS + 5_000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire wake lock: ${e.javaClass.simpleName}")
            wakeLock = null
        }
    }

    private fun releaseWakeLockLocked() {
        wakeLock?.let { wl ->
            try {
                if (wl.isHeld) wl.release()
            } catch (_: Exception) {
            }
        }
        wakeLock = null
    }
}
