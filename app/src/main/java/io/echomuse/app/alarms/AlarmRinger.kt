package io.echomuse.app.alarms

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

/**
 * Plays ringing alarms on [AudioAttributes.USAGE_ALARM] with a gentle 30-second volume ramp
 * (`0.15f -> 1.0f`), a partial wake lock, and a 10-minute auto-stop safety limit.
 */
object AlarmRinger {
    private const val TAG = "AlarmRinger"
    private const val RAMP_START_VOLUME = 0.15f
    private const val RAMP_END_VOLUME = 1.0f
    private const val RAMP_DURATION_MS = 30_000L
    private const val RAMP_STEP_MS = 500L
    private const val AUTO_STOP_MS = 10 * 60_000L
    private const val WAKELOCK_TAG = "echomuse:alarm_ringer"

    private val lock = Any()
    private val _ringingFlow = MutableStateFlow<List<Alarm>>(emptyList())
    val ringingFlow: StateFlow<List<Alarm>> = _ringingFlow.asStateFlow()
    val isRinging: Boolean get() = _ringingFlow.value.isNotEmpty()

    @Volatile var onStopped: (() -> Unit)? = null
    @Volatile var onDismissed: ((List<Alarm>) -> Unit)? = null

    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var ringStartElapsedMs = 0L

    private val mainHandler: Handler? by lazy {
        Looper.getMainLooper()?.let { Handler(it) }
    }

    private val rampRunnable = object : Runnable {
        override fun run() {
            val nextDelay: Long
            synchronized(lock) {
                val mp = player ?: return
                val elapsed = (SystemClock.elapsedRealtime() - ringStartElapsedMs).coerceAtLeast(0L)
                val fraction = (elapsed.toFloat() / RAMP_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                val volume = RAMP_START_VOLUME + (RAMP_END_VOLUME - RAMP_START_VOLUME) * fraction
                try {
                    mp.setVolume(volume, volume)
                } catch (_: IllegalStateException) {
                    return
                }
                nextDelay = if (fraction < 1f) RAMP_STEP_MS else 0L
            }
            if (nextDelay > 0L) {
                mainHandler?.postDelayed(this, nextDelay)
            }
        }
    }

    private val autoStopRunnable = Runnable {
        val stopped = synchronized(lock) { stopLocked() }
        if (stopped) onStopped?.invoke()
    }

    fun ring(context: Context, alarm: Alarm) {
        val app = context.applicationContext ?: context
        val shouldStartPlayback = synchronized(lock) {
            val current = _ringingFlow.value
            if (current.none { it.id == alarm.id }) {
                _ringingFlow.value = current + alarm
            }
            player == null
        }

        if (shouldStartPlayback) {
            synchronized(lock) {
                if (player == null && _ringingFlow.value.isNotEmpty()) {
                    acquireWakeLockLocked(app)
                    requestAlarmFocusLocked(app)
                    startPlayerLocked(app)
                }
            }
        }
        mainHandler?.apply {
            removeCallbacks(autoStopRunnable)
            postDelayed(autoStopRunnable, AUTO_STOP_MS)
        }
    }

    fun stop(context: Context): Boolean {
        val dismissed: List<Alarm>
        val stopped = synchronized(lock) {
            dismissed = _ringingFlow.value
            stopLocked()
        }
        if (stopped) {
            onStopped?.invoke()
            if (dismissed.isNotEmpty()) {
                onDismissed?.invoke(dismissed)
            }
        }
        return stopped
    }

    fun snooze(context: Context): Boolean {
        val app = context.applicationContext ?: context
        val toSnooze = synchronized(lock) {
            val snapshot = _ringingFlow.value
            if (snapshot.isEmpty()) return false
            stopLocked()
            snapshot
        }
        AlarmScheduler.snooze(app, toSnooze)
        onStopped?.invoke()
        return true
    }

    private fun stopLocked(): Boolean {
        val wasRinging = _ringingFlow.value.isNotEmpty() || player != null
        _ringingFlow.value = emptyList()
        mainHandler?.apply {
            removeCallbacks(rampRunnable)
            removeCallbacks(autoStopRunnable)
        }
        player?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
        player = null
        abandonAlarmFocusLocked()
        releaseWakeLockLocked()
        return wasRinging
    }

    private fun startPlayerLocked(app: Context) {
        val candidates = listOfNotNull(
            Settings.System.DEFAULT_ALARM_ALERT_URI,
            Settings.System.DEFAULT_NOTIFICATION_URI,
        )
        for (uri in candidates) {
            val mp = createPreparedPlayer(app, uri) ?: continue
            player = mp
            ringStartElapsedMs = SystemClock.elapsedRealtime()
            try {
                mp.setVolume(RAMP_START_VOLUME, RAMP_START_VOLUME)
                mp.start()
                mainHandler?.apply {
                    removeCallbacks(rampRunnable)
                    postDelayed(rampRunnable, RAMP_STEP_MS)
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "Failed starting alarm audio: ${e.javaClass.simpleName}")
                try {
                    mp.release()
                } catch (_: Exception) {
                }
                player = null
            }
        }
    }

    private fun createPreparedPlayer(app: Context, uri: Uri): MediaPlayer? {
        var mp: MediaPlayer? = null
        return try {
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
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
            Log.w(TAG, "Failed preparing alarm URI $uri: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun requestAlarmFocusLocked(app: Context) {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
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

    private fun abandonAlarmFocusLocked() {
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
                acquire(AUTO_STOP_MS + 5_000L)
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
