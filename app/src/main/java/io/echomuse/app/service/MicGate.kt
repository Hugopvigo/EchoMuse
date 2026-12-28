package io.echomuse.app.service

import android.os.SystemClock
import java.io.File
import java.io.FileInputStream

/**
 * Reads the hardware microphone mute gate on Echo Show 5 Gen 1 (`checkers`).
 * Cached for [CACHE_MS] to avoid hitting sysfs on every 20 ms audio frame.
 */
internal object MicGate {
    private const val DEFAULT_PATH = "/sys/devices/platform/amazon-gating/state"
    internal const val CACHE_MS = 300L

    @Volatile
    internal var stateFile: File = File(DEFAULT_PATH)

    private val readBuf = ByteArray(16)
    private var hasCached = false
    private var cachedAtMs = Long.MIN_VALUE
    private var cachedValue: Boolean? = null

    /**
     * Returns `true` when hardware mic gate is muted (`"1"`), `false` when unmuted (`"0"`),
     * or `null` if the sysfs node is unreadable or holds an unexpected value.
     */
    @Synchronized
    fun muted(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean? {
        if (hasCached && nowElapsedMs >= cachedAtMs && (nowElapsedMs - cachedAtMs) < CACHE_MS) {
            return cachedValue
        }
        val result = readState()
        cachedAtMs = nowElapsedMs
        cachedValue = result
        hasCached = true
        return result
    }

    @Synchronized
    internal fun resetForTest(file: File = File(DEFAULT_PATH)) {
        stateFile = file
        hasCached = false
        cachedAtMs = Long.MIN_VALUE
        cachedValue = null
    }

    private fun readState(): Boolean? {
        return try {
            FileInputStream(stateFile).use { fis ->
                val n = fis.read(readBuf)
                if (n <= 0) return null
                var start = 0
                var end = n
                while (start < end && readBuf[start].toInt() <= ' '.code) start++
                while (end > start && readBuf[end - 1].toInt() <= ' '.code) end--
                if (end - start != 1) return null
                when (readBuf[start].toInt().toChar()) {
                    '1' -> true
                    '0' -> false
                    else -> null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
