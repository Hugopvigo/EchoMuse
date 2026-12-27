package io.echomuse.app.calls

import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IncomingCallControllerTest {
    private val context = ContextWrapper(null)
    private var nowMs = 1_000_000L
    private val events = mutableListOf<Pair<String, String>>()
    private val ringChanges = mutableListOf<Boolean>()
    private var answeredCalls = mutableListOf<Boolean>()

    @Before fun setUp() {
        IncomingCallController.resetForTest()
        nowMs = 1_000_000L
        events.clear()
        ringChanges.clear()
        answeredCalls.clear()

        IncomingCallController.clockMs = { nowMs }
        IncomingCallController.isDndActive = { false }
        IncomingCallController.isAllowedBySettings = { true }
        IncomingCallController.isCallActive = { false }
        IncomingCallController.isAlarmRinging = { false }
        IncomingCallController.onEvent = { type, payload ->
            events.add(type to payload.getString("id"))
        }
        IncomingCallController.onAnswerStartCall = { video ->
            answeredCalls.add(video)
        }
        IncomingCallController.onRingStateChanged = { ringing ->
            ringChanges.add(ringing)
        }
    }

    @After fun tearDown() {
        IncomingCallController.resetForTest()
    }

    @Test fun requestNeverOpensMicUntilAnswered() {
        val result = IncomingCallController.request(context, "Dinner is ready", video = true)
        assertEquals("ringing", result.getString("state"))
        assertEquals(IncomingCallController.RING_TIMEOUT_MS / 1000L, result.getLong("timeout_s"))
        val callId = result.getString("id")

        assertNotNull(IncomingCallController.ringingFlow.value)
        assertEquals(listOf(true), ringChanges)
        assertTrue("Mic/call callback must NEVER fire on request()", answeredCalls.isEmpty())
        assertTrue(events.isEmpty())

        IncomingCallController.answer()
        assertNull(IncomingCallController.ringingFlow.value)
        assertEquals(listOf(true, false), ringChanges)
        assertEquals(listOf(true), answeredCalls)
        assertEquals(listOf("call.answered" to callId), events)

        // Second answer is a no-op
        IncomingCallController.answer()
        assertEquals(1, answeredCalls.size)
        assertEquals(1, events.size)
    }

    @Test fun declineAppliesFiveMinuteCooldown() {
        val first = IncomingCallController.request(context, "Quick check-in", video = false)
        val firstId = first.getString("id")
        IncomingCallController.decline()

        assertNull(IncomingCallController.ringingFlow.value)
        assertTrue(answeredCalls.isEmpty())
        assertEquals(listOf("call.declined" to firstId), events)

        nowMs += IncomingCallController.DECLINED_COOLDOWN_MS - 1_000L
        assertThrowsIllegalState {
            IncomingCallController.request(context, "Calling again too soon", video = false)
        }

        nowMs += 1_000L
        val second = IncomingCallController.request(context, "Allowed now", video = false)
        assertEquals("ringing", second.getString("state"))
    }

    @Test fun interruptAndTimeoutApplySixtySecondMissedCooldown() {
        val first = IncomingCallController.request(context, "Reminder", video = false)
        val firstId = first.getString("id")
        IncomingCallController.interrupt()

        assertNull(IncomingCallController.ringingFlow.value)
        assertTrue(answeredCalls.isEmpty())
        assertEquals(listOf("call.missed" to firstId), events)

        nowMs += IncomingCallController.MISSED_COOLDOWN_MS - 1_000L
        assertThrowsIllegalState {
            IncomingCallController.request(context, "Too early", video = false)
        }

        nowMs += 1_000L
        val second = IncomingCallController.request(context, "Timeout test", video = false)
        val secondId = second.getString("id")
        IncomingCallController.onTimeout()

        assertEquals("call.missed" to secondId, events.last())
        nowMs += IncomingCallController.MISSED_COOLDOWN_MS - 1
        assertThrowsIllegalState {
            IncomingCallController.request(context, "Still cooling down", video = false)
        }
        nowMs += 1
        assertEquals("ringing", IncomingCallController.request(context, "Ready again", video = false).getString("state"))
    }

    @Test fun blocksWhenDndSettingsBusyOrAlarmActive() {
        IncomingCallController.isAllowedBySettings = { false }
        assertThrowsIllegalState { IncomingCallController.request(context, "Blocked by setting", false) }
        IncomingCallController.isAllowedBySettings = { true }

        IncomingCallController.isDndActive = { true }
        assertThrowsIllegalState { IncomingCallController.request(context, "Blocked by DND", false) }
        IncomingCallController.isDndActive = { false }

        IncomingCallController.isCallActive = { true }
        assertThrowsIllegalState { IncomingCallController.request(context, "Busy on call", false) }
        IncomingCallController.isCallActive = { false }

        IncomingCallController.isAlarmRinging = { true }
        assertThrowsIllegalState { IncomingCallController.request(context, "Alarm ringing", false) }
        IncomingCallController.isAlarmRinging = { false }

        assertEquals("ringing", IncomingCallController.request(context, "First call", false).getString("state"))
        assertThrowsIllegalState { IncomingCallController.request(context, "Already ringing", false) }
        assertTrue(answeredCalls.isEmpty())
    }

    @Test fun validatesReasonLength() {
        assertThrowsIllegalArgument { IncomingCallController.request(context, "", false) }
        assertThrowsIllegalArgument { IncomingCallController.request(context, "   ", false) }
        assertThrowsIllegalArgument { IncomingCallController.request(context, "a".repeat(201), false) }
        assertFalse(ringChanges.contains(true))
    }

    private fun assertThrowsIllegalState(block: () -> Unit) {
        val threw = try {
            block()
            false
        } catch (_: IllegalStateException) {
            true
        }
        assertTrue("Expected IllegalStateException", threw)
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        val threw = try {
            block()
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
