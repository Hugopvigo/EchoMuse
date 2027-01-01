package io.echomuse.app.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEchoGuardTest {
    @Test fun guardsDuringActivePlaybackAndEchoTail() {
        var now = 1_000L
        val guard = PlaybackEchoGuard(echoTailMs = 220L, clock = { now })

        assertFalse(guard.isPlayingOrInEchoTail())

        guard.beginPlayback()
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 2_500L
        assertTrue(guard.isPlayingOrInEchoTail())

        guard.endPlayback()
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 2_719L
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 2_720L
        assertFalse(guard.isPlayingOrInEchoTail())
    }

    @Test fun guardsFixedDurationPlaybackPlusEchoTail() {
        var now = 5_000L
        val guard = PlaybackEchoGuard(echoTailMs = 220L, clock = { now })

        guard.markPlaybackFor(durationMs = 110L)
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 5_329L
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 5_330L
        assertFalse(guard.isPlayingOrInEchoTail())
    }

    @Test fun overlappingPlaybacksKeepLongestWindow() {
        var now = 10_000L
        val guard = PlaybackEchoGuard(echoTailMs = 220L, clock = { now })

        guard.markPlaybackFor(durationMs = 180L) // until 10_400
        now = 10_050L
        guard.markPlaybackFor(durationMs = 90L) // until 10_360 (shorter, must not shrink)

        now = 10_399L
        assertTrue(guard.isPlayingOrInEchoTail())
        now = 10_400L
        assertFalse(guard.isPlayingOrInEchoTail())
    }

    @Test fun nestedBeginEndOnlyReleasesAfterLastEnds() {
        var now = 20_000L
        val guard = PlaybackEchoGuard(echoTailMs = 220L, clock = { now })

        guard.beginPlayback()
        guard.beginPlayback()
        guard.endPlayback()

        now = 25_000L
        assertTrue(guard.isPlayingOrInEchoTail())

        guard.endPlayback()
        now = 25_219L
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 25_220L
        assertFalse(guard.isPlayingOrInEchoTail())
    }

    @Test fun leakedBeginPlaybackExpiresAfterMaxTimeout() {
        var now = 1_000L
        val guard = PlaybackEchoGuard(echoTailMs = 220L, maxPlaybackMs = 5_000L, clock = { now })

        guard.beginPlayback()
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 5_999L
        assertTrue(guard.isPlayingOrInEchoTail())

        now = 6_000L
        assertFalse(guard.isPlayingOrInEchoTail())
    }
}
