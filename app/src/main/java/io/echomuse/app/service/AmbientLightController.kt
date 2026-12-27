package io.echomuse.app.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

class AmbientLightController(
    private val darkThresholdLux: Float = 3f,
    private val brightThresholdLux: Float = 8f,
    private val hysteresisMs: Long = 15_000L,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val lock = Any()
    private var isNightMode = false
    private var pendingNightMode: Boolean? = null
    private var pendingSinceMs = 0L

    private var sensorManager: SensorManager? = null
    private var sensorListener: SensorEventListener? = null
    private var onChangeCallback: ((Boolean) -> Unit)? = null
    private val mainHandler: Handler? by lazy {
        Looper.getMainLooper()?.let { Handler(it) }
    }
    private val hysteresisTimer = Runnable {
        val cb: ((Boolean) -> Unit)?
        val target: Boolean?
        synchronized(lock) {
            val pending = pendingNightMode
            if (pending != null && pending != isNightMode && clockMs() - pendingSinceMs >= hysteresisMs) {
                isNightMode = pending
                pendingNightMode = null
                target = pending
                cb = onChangeCallback
            } else {
                target = null
                cb = null
            }
        }
        if (target != null && cb != null) {
            cb(target)
        }
    }

    /**
     * Feeds a single ambient light reading (in lux) into the hysteresis state machine.
     *
     * @return `true` when transitioning to night mode, `false` when transitioning to day mode,
     *         or `null` when the current mode remains unchanged.
     */
    fun onLuxSample(lux: Float): Boolean? = synchronized(lock) {
        if (lux.isNaN() || lux < 0f) return null
        val now = clockMs()

        if (!isNightMode) {
            if (lux < darkThresholdLux) {
                if (pendingNightMode != true) {
                    pendingNightMode = true
                    pendingSinceMs = now
                    scheduleTimerLocked()
                }
                if (now - pendingSinceMs >= hysteresisMs) {
                    isNightMode = true
                    pendingNightMode = null
                    mainHandler?.removeCallbacks(hysteresisTimer)
                    return true
                }
            } else {
                pendingNightMode = null
                mainHandler?.removeCallbacks(hysteresisTimer)
            }
        } else {
            if (lux > brightThresholdLux) {
                if (pendingNightMode != false) {
                    pendingNightMode = false
                    pendingSinceMs = now
                    scheduleTimerLocked()
                }
                if (now - pendingSinceMs >= hysteresisMs) {
                    isNightMode = false
                    pendingNightMode = null
                    mainHandler?.removeCallbacks(hysteresisTimer)
                    return false
                }
            } else {
                pendingNightMode = null
                mainHandler?.removeCallbacks(hysteresisTimer)
            }
        }
        return null
    }

    private fun scheduleTimerLocked() {
        val h = mainHandler ?: return
        h.removeCallbacks(hysteresisTimer)
        if (onChangeCallback != null) {
            h.postDelayed(hysteresisTimer, hysteresisMs)
        }
    }

    fun start(context: Context, onNightModeChange: (Boolean) -> Unit) {
        stop()
        val manager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return
        val lightSensor = manager.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val values = event?.values ?: return
                if (values.isEmpty()) return
                val transition = onLuxSample(values[0])
                if (transition != null) {
                    onNightModeChange(transition)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            }
        }

        val registered = manager.registerListener(listener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
        if (registered) {
            synchronized(lock) {
                sensorManager = manager
                sensorListener = listener
                onChangeCallback = onNightModeChange
            }
        }
    }

    fun stop() {
        val manager: SensorManager?
        val listener: SensorEventListener?
        synchronized(lock) {
            manager = sensorManager
            listener = sensorListener
            sensorManager = null
            sensorListener = null
            onChangeCallback = null
            pendingNightMode = null
            mainHandler?.removeCallbacks(hysteresisTimer)
        }
        if (manager != null && listener != null) {
            try {
                manager.unregisterListener(listener)
            } catch (_: RuntimeException) {
            }
        }
    }
}
