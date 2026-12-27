package io.echomuse.app.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock

class AmbientLightController(
    private val darkThresholdLux: Float = 3f,
    private val brightThresholdLux: Float = 8f,
    private val hysteresisMs: Long = 15_000L,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private var isNightMode = false
    private var pendingNightMode: Boolean? = null
    private var pendingSinceMs = 0L

    private var sensorManager: SensorManager? = null
    private var sensorListener: SensorEventListener? = null

    /**
     * Feeds a single ambient light reading (in lux) into the hysteresis state machine.
     *
     * @return `true` when transitioning to night mode, `false` when transitioning to day mode,
     *         or `null` when the current mode remains unchanged.
     */
    fun onLuxSample(lux: Float): Boolean? {
        if (lux.isNaN() || lux < 0f) return null
        val now = clockMs()

        if (!isNightMode) {
            if (lux < darkThresholdLux) {
                if (pendingNightMode != true) {
                    pendingNightMode = true
                    pendingSinceMs = now
                }
                if (now - pendingSinceMs >= hysteresisMs) {
                    isNightMode = true
                    pendingNightMode = null
                    return true
                }
            } else {
                pendingNightMode = null
            }
        } else {
            if (lux > brightThresholdLux) {
                if (pendingNightMode != false) {
                    pendingNightMode = false
                    pendingSinceMs = now
                }
                if (now - pendingSinceMs >= hysteresisMs) {
                    isNightMode = false
                    pendingNightMode = null
                    return false
                }
            } else {
                pendingNightMode = null
            }
        }
        return null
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
            sensorManager = manager
            sensorListener = listener
        }
    }

    fun stop() {
        val manager = sensorManager
        val listener = sensorListener
        sensorManager = null
        sensorListener = null
        if (manager != null && listener != null) {
            try {
                manager.unregisterListener(listener)
            } catch (_: RuntimeException) {
            }
        }
    }
}
