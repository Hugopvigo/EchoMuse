package io.echomuse.app.service

import io.github.muserooms.muse.protocol.CommandFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

class RoomControlsTest {
    @Test
    fun nightWindowMatches18To06() {
        assertTrue(RoomControls.isNight(LocalTime.of(18, 0)))
        assertTrue(RoomControls.isNight(LocalTime.of(23, 30)))
        assertTrue(RoomControls.isNight(LocalTime.of(5, 59)))
        assertFalse(RoomControls.isNight(LocalTime.of(6, 0)))
        assertFalse(RoomControls.isNight(LocalTime.of(14, 0)))
        assertFalse(RoomControls.isNight(LocalTime.of(17, 59)))
    }

    @Test
    fun checkPathRejectsTraversal() {
        assertEquals("workspace/room.mp4", RoomControls.checkPath("/workspace/room.mp4"))
        var failed = false
        try {
            RoomControls.checkPath("../secret.mp4")
        } catch (_: CommandFailure) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun renamesLegacyStateLoopNames() {
        val map = RoomControls.renames(listOf("listening", "speaking-night", "wave"))
        assertEquals("listen", map["listening"])
        assertEquals("speak-night", map["speaking-night"])
        assertFalse("wave" in map)
    }

    @Test
    fun pickActionPrefersNightClipAtNight() {
        val day = File("listen.mp4")
        val night = File("listen-night.mp4")
        assertEquals(night, RoomControls.pickAction(listOf(day, night), "listen", night = true))
        assertEquals(day, RoomControls.pickAction(listOf(day, night), "listen", night = false))
    }
}
