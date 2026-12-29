package io.echomuse.app.audio

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock

/**
 * Detects when Android silences our AudioRecord because another app holds the microphone,
 * so we do not misclassify that silence as the Echo Show physical mute button.
 */
internal class MicSharing(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var checkedAt = -CHECK_MS
    private var last = false

    fun taken(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt < CHECK_MS) return last
        checkedAt = now
        last = runCatching {
            audio?.activeRecordingConfigurations?.any { it.isClientSilenced } == true
        }.getOrDefault(false)
        return last
    }

    private companion object {
        const val CHECK_MS = 300L
    }
}
