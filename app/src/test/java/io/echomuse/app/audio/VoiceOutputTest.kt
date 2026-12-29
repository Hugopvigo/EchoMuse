package io.echomuse.app.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceOutputTest {
    @Test
    fun echoShowWithoutEarpieceUsesVoiceCommunication() {
        val usage = VoiceOutput.usageFor(
            listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP),
        )
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, usage)
    }

    @Test
    fun phoneWithEarpieceUsesAssistantForLoudspeaker() {
        val usage = VoiceOutput.usageFor(
            listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
        )
        assertEquals(AudioAttributes.USAGE_ASSISTANT, usage)
    }
}
