package io.echomuse.app.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun focusStartPauseResumeAndCompleteIncrementsBlocksAndTriggersDnd() {
        var nowMs = 1_000L
        var completedPhase: FocusPhase? = null
        var completedBlocks = 0
        val controller = FocusSessionController(
            scope = scope,
            clockMs = { nowMs },
            onBlockCompleted = { phase, _, blocks ->
                completedPhase = phase
                completedBlocks = blocks
            },
        )

        val started = controller.startFocus(minutes = 1, breakMinutes = 5, label = "Deep Work")
        assertEquals(FocusPhase.FOCUS, started.phase)
        assertEquals(60, started.remainingSec)
        assertTrue(started.isDndActive)

        nowMs += 20_000L
        val ticked = controller.tickOnce()
        assertEquals(40, ticked.remainingSec)

        val paused = controller.togglePause()
        assertTrue(paused.paused)
        assertFalse(paused.isDndActive)
        assertEquals(40, paused.remainingSec)

        nowMs += 100_000L
        assertEquals(40, controller.tickOnce().remainingSec)

        val resumed = controller.togglePause()
        assertFalse(resumed.paused)
        assertTrue(resumed.isDndActive)

        nowMs += 40_000L
        val done = controller.tickOnce()
        assertEquals(FocusPhase.COMPLETED, done.phase)
        assertEquals(0, done.remainingSec)
        assertEquals(1, done.completedBlocks)
        assertEquals(FocusPhase.FOCUS, completedPhase)
        assertEquals(1, completedBlocks)
    }

    @Test
    fun stopResetsToIdleWhilePreservingCompletedBlockCount() {
        var nowMs = 0L
        val controller = FocusSessionController(scope = scope, clockMs = { nowMs })
        controller.startFocus(minutes = 1)
        nowMs += 60_000L
        controller.tickOnce()

        controller.startBreak(minutes = 5)
        val stopped = controller.stop()
        assertEquals(FocusPhase.IDLE, stopped.phase)
        assertFalse(stopped.isDndActive)
        assertEquals(1, stopped.completedBlocks)
    }
}
