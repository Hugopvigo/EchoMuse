package io.echomuse.app.service

import io.github.muserooms.muse.protocol.VoicePcmSource
import io.github.muserooms.muse.wakeword.PreRollFrameBuffer
import kotlinx.coroutines.delay

internal class CallInput(
    private val buffer: PreRollFrameBuffer,
    private val active: () -> Boolean,
) : VoicePcmSource {
    override val realtime = true
    // Both entry points rely on CallSilenceTimer. The independent wake guard can reject quiet speech.
    override val wakePreRollBytes: Int? get() = null
    override fun backlogBytes() = buffer.backlogBytes()

    override suspend fun nextFrame(): ByteArray? {
        while (active()) {
            buffer.pollTriggeredFrame()?.let { return it }
            delay(10L)
        }
        return null
    }
}
