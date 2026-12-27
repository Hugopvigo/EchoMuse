package io.echomuse.app.service

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class FocusPhase {
    IDLE,
    FOCUS,
    BREAK,
    COMPLETED,
}

data class FocusState(
    val phase: FocusPhase = FocusPhase.IDLE,
    val label: String = "",
    val totalSec: Int = 0,
    val remainingSec: Int = 0,
    val paused: Boolean = false,
    val completedBlocks: Int = 0,
    val focusDurationMin: Int = 25,
    val breakDurationMin: Int = 5,
) {
    val isActive: Boolean get() = phase == FocusPhase.FOCUS || phase == FocusPhase.BREAK
    val isDndActive: Boolean get() = phase == FocusPhase.FOCUS && !paused
    val progress: Float
        get() = if (totalSec <= 0) 0f else ((totalSec - remainingSec).toFloat() / totalSec.toFloat()).coerceIn(0f, 1f)
}

/**
 * Lightweight Focus / Pomodoro timer with automatic DND during focus blocks
 * and completion callbacks for Muse / earcons.
 */
class FocusSessionController(
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val onBlockCompleted: (FocusPhase, String, Int) -> Unit = { _, _, _ -> },
) {
    private val lock = Any()
    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    private var tickJob: Job? = null
    private var endElapsedMs: Long = 0L

    fun startFocus(minutes: Int = 25, breakMinutes: Int = 5, label: String = ""): FocusState {
        val safeFocus = minutes.coerceIn(1, 180)
        val safeBreak = breakMinutes.coerceIn(1, 60)
        val totalSec = safeFocus * 60
        val next = synchronized(lock) {
            val current = _state.value
            val updated = current.copy(
                phase = FocusPhase.FOCUS,
                label = label.trim().take(60),
                totalSec = totalSec,
                remainingSec = totalSec,
                paused = false,
                focusDurationMin = safeFocus,
                breakDurationMin = safeBreak,
            )
            endElapsedMs = clockMs() + totalSec * 1000L
            _state.value = updated
            startTickerLocked()
            updated
        }
        return next
    }

    fun startBreak(minutes: Int = _state.value.breakDurationMin, label: String = ""): FocusState {
        val safeBreak = minutes.coerceIn(1, 60)
        val totalSec = safeBreak * 60
        return synchronized(lock) {
            val current = _state.value
            val updated = current.copy(
                phase = FocusPhase.BREAK,
                label = label.trim().take(60),
                totalSec = totalSec,
                remainingSec = totalSec,
                paused = false,
                breakDurationMin = safeBreak,
            )
            endElapsedMs = clockMs() + totalSec * 1000L
            _state.value = updated
            startTickerLocked()
            updated
        }
    }

    fun togglePause(): FocusState = synchronized(lock) {
        val current = _state.value
        if (!current.isActive) return current
        if (!current.paused) {
            tickJob?.cancel()
            tickJob = null
            val rem = remainingFromClockLocked()
            val updated = current.copy(paused = true, remainingSec = rem)
            _state.value = updated
            updated
        } else {
            endElapsedMs = clockMs() + current.remainingSec * 1000L
            val updated = current.copy(paused = false)
            _state.value = updated
            startTickerLocked()
            updated
        }
    }

    fun stop(): FocusState = synchronized(lock) {
        tickJob?.cancel()
        tickJob = null
        endElapsedMs = 0L
        val updated = FocusState(
            completedBlocks = _state.value.completedBlocks,
            focusDurationMin = _state.value.focusDurationMin,
            breakDurationMin = _state.value.breakDurationMin,
        )
        _state.value = updated
        updated
    }

    internal fun tickOnce(): FocusState {
        var completedPhase: FocusPhase? = null
        var completedLabel = ""
        var completedBlocks = 0

        val updated = synchronized(lock) {
            val current = _state.value
            if (!current.isActive || current.paused) return current
            val rem = remainingFromClockLocked()
            if (rem <= 0) {
                tickJob?.cancel()
                tickJob = null
                val blocks = if (current.phase == FocusPhase.FOCUS) current.completedBlocks + 1 else current.completedBlocks
                completedPhase = current.phase
                completedLabel = current.label
                completedBlocks = blocks
                val done = current.copy(
                    phase = FocusPhase.COMPLETED,
                    remainingSec = 0,
                    paused = false,
                    completedBlocks = blocks,
                )
                _state.value = done
                done
            } else if (rem != current.remainingSec) {
                val next = current.copy(remainingSec = rem)
                _state.value = next
                next
            } else {
                current
            }
        }

        val phase = completedPhase
        if (phase != null) {
            onBlockCompleted(phase, completedLabel, completedBlocks)
        }
        return updated
    }

    fun toStatusJson(): JSONObject {
        val st = _state.value
        return JSONObject()
            .put("phase", st.phase.name.lowercase())
            .put("label", st.label)
            .put("remaining_s", st.remainingSec)
            .put("total_s", st.totalSec)
            .put("paused", st.paused)
            .put("completed_blocks", st.completedBlocks)
            .put("dnd_active", st.isDndActive)
    }

    private fun remainingFromClockLocked(): Int {
        val diffMs = endElapsedMs - clockMs()
        return if (diffMs <= 0L) 0 else ((diffMs + 999L) / 1000L).toInt()
    }

    private fun startTickerLocked() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(500L)
                val st = tickOnce()
                if (!st.isActive || st.paused) break
            }
        }
    }
}
