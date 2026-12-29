package io.echomuse.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager

/**
 * Selects the optimal AudioAttributes usage for Muse's voice:
 * - On an Echo Show (no earpiece): [AudioAttributes.USAGE_VOICE_COMMUNICATION] so voice has its own
 *   stream while music ducks smoothly underneath.
 * - On a phone (has built-in earpiece): [AudioAttributes.USAGE_ASSISTANT] so Muse plays from the
 *   loudspeaker instead of the earpiece.
 */
internal object VoiceOutput {
    @Volatile
    var usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION
        private set

    val apart: Boolean
        get() = usage == AudioAttributes.USAGE_VOICE_COMMUNICATION

    fun choose(context: Context) {
        val outputs = context.getSystemService(AudioManager::class.java)
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .orEmpty()
        usage = usageFor(outputs.map { it.type })
    }

    fun usageFor(outputTypes: List<Int>): Int =
        if (AudioDeviceInfo.TYPE_BUILTIN_EARPIECE in outputTypes) {
            AudioAttributes.USAGE_ASSISTANT
        } else {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        }
}
