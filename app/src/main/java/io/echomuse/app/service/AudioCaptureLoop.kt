package io.echomuse.app.service

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.echomuse.app.audio.MicHighPassFilter
import io.echomuse.app.audio.MicPreampProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import io.github.muserooms.muse.audio.AndroidMic24kCapture
import io.github.muserooms.muse.protocol.VoiceCall
import io.github.muserooms.muse.wakeword.PreRollFrameBuffer
import io.github.muserooms.muse.wakeword.WakeSensitivity
import io.github.muserooms.muse.wakeword.WakeWordBacklogException
import io.github.muserooms.muse.wakeword.WakeWordDetector
import java.util.concurrent.atomic.AtomicLong

/** Each detector reset also invalidates any detection still waiting to start a call. */
internal class WakeCallGuard {
    private val revision = AtomicLong()
    val generation get() = revision.get()
    fun reset() { revision.incrementAndGet() }

    // Both registration and the decision to hang up run under the service's call lock.
    private var wakeCall: Long? = null

    fun register(call: Long, detection: Long?, enabled: Boolean): Boolean {
        if (detection != null && (!enabled || detection != generation)) return false
        wakeCall = if (detection != null) call else null
        return true
    }

    fun disable(activeCall: Long): Long? {
        reset()
        return wakeCall?.takeIf { it == activeCall }
    }
}

internal class AudioCaptureLoop(
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<EchoMuseUiState>,
    private val preRollBuffer: PreRollFrameBuffer,
    private val wakeCalls: WakeCallGuard,
    private val isCallActive: () -> Boolean,
    private val canListen: () -> Boolean,
    private val micTaken: () -> Boolean = { false },
    private val micGainDbProvider: () -> Int = { MicPreampProcessor.defaultGainDbForDevice() },
    private val isSpeakerEchoGuarded: () -> Boolean = { false },
    private val onWake: (Long) -> Unit,
    private val onOverflow: () -> Unit,
) {
    private val audioDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "echomuse-audio-capture").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    @Volatile private var audioLoopJob: Job? = null
    @Volatile private var captureRate: Int? = null

    @Synchronized
    fun stop() {
        audioLoopJob?.cancel()
        audioLoopJob = null
        _state.update { it.copy(wakeListeningActive = false) }
    }

    @Synchronized
    fun ensureAudioLoop() {
        if (audioLoopJob?.isActive == true) return
        audioLoopJob = scope.launch(audioDispatcher) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: Throwable) {
            }
            var errorBackoffMs = 1500L
            while (isActive) {
                val initState = _state.value
                val shouldKeepMicOpen = initState.hasMicPermission && (
                    isCallActive() ||
                        initState.wakeTest?.running == true ||
                        (initState.wakeWordEnabled && initState.isPaired && !initState.resting)
                    )
                if (!shouldKeepMicOpen) {
                    if (initState.wakeListeningActive) {
                        _state.update { it.copy(wakeListeningActive = false) }
                    }
                    delay(if (!initState.hasMicPermission) 2000L else 500L)
                    continue
                }
                var record: AndroidMic24kCapture? = null
                var detector: WakeWordDetector? = null
                try {
                    var activeSensitivity = sensitivityForThreshold(_state.value.wakeThreshold)
                    var activeDetector = WakeWordDetector(activeSensitivity)
                    detector = activeDetector
                    // Open at native hardware input rate (16 kHz on Echo Show 5) so the SDK handles
                    // resampling to 24 kHz cleanly instead of Android's linear interpolation.
                    val rate = captureRate ?: AndroidMic24kCapture.captureRateFor(
                        AndroidMic24kCapture.nativeInputRate(),
                    ).also {
                        captureRate = it
                        Log.i("EchoMuse", "Microphone opened at $it Hz")
                    }
                    record = AndroidMic24kCapture(deviceRate = rate)

                    val frameShorts = ShortArray(VoiceCall.FRAME_SAMPLES)
                    val highPassFilter = MicHighPassFilter()
                    var silentSamples = 0
                    val muteSamples = VoiceCall.SAMPLE_RATE * 600 / 1000
                    var detectorGeneration = -1L
                    var measurement: WakeMeasurement? = null
                    var measurementWarmupFrames = 0
                    var wasTuning = false
                    var wasEchoGuarded = false

                    while (isActive && _state.value.hasMicPermission) {
                        val preState = _state.value
                        val callActivePre = isCallActive()
                        val testRunningPre = preState.wakeTest?.running == true
                        if (!callActivePre && !testRunningPre &&
                            (!preState.wakeWordEnabled || !preState.isPaired || preState.resting)
                        ) {
                            // Release AudioRecord & detector while idle/disabled to save CPU.
                            break
                        }

                        val frameStartMs = SystemClock.elapsedRealtime()
                        val generation = wakeCalls.generation
                        val pcmBytes = record.nextFrame()
                        val nowElapsed = SystemClock.elapsedRealtime()
                        errorBackoffMs = 1500L

                        // Defensive pacing: if SDK nextFrame() ever returns immediately, avoid busy-looping on URGENT_AUDIO.
                        val frameElapsed = nowElapsed - frameStartMs
                        if (frameElapsed in 0 until MIN_FRAME_PACING_MS) {
                            delay(MIN_FRAME_PACING_MS - frameElapsed)
                        }

                        val callActive = isCallActive()
                        val curState = _state.value
                        val request = curState.wakeTest?.takeIf { it.running }
                        val inCooldown = nowElapsed < curState.postHangupGuardUntilElapsedMs
                        val speakerEchoGuarded = isSpeakerEchoGuarded()
                        if (speakerEchoGuarded && !wasEchoGuarded) {
                            activeDetector.reset()
                        }
                        wasEchoGuarded = speakerEchoGuarded

                        val detectCandidate = !curState.wakeTuning && !callActive && canListen() &&
                            !inCooldown &&
                            !speakerEchoGuarded &&
                            curState.wakeWordEnabled &&
                            !curState.resting &&
                            curState.suspendedVmId == null &&
                            curState.isPaired &&
                            curState.effectiveStage == ScreenStage.STANDBY

                        if (!callActive && !detectCandidate && request == null) {
                            // Skip preamp DSP, sysfs MicGate, Binder MicSharing, and wake detector when detection is impossible.
                            if (curState.wakeListeningActive) {
                                _state.update { it.copy(wakeListeningActive = false) }
                            }
                            continue
                        }

                        val gainDb = micGainDbProvider()
                        val allZero = MicPreampProcessor.processFrame24k(
                            pcmBytes = pcmBytes,
                            outShorts = frameShorts,
                            gainDb = gainDb,
                            mutatePcmInPlace = true,
                            highPassFilter = highPassFilter,
                        )
                        val takenByOtherApp = micTaken()
                        silentSamples = if (allZero && !takenByOtherApp) {
                            (silentSamples + (pcmBytes.size ushr 1)).coerceAtMost(muteSamples)
                        } else 0
                        val silent = silentSamples >= muteSamples
                        if (silent) {
                            highPassFilter.reset()
                        }
                        val gate = MicGate.muted(nowElapsed)
                        val hwMuted = gate == true || silent

                        if (callActive) {
                            try {
                                preRollBuffer.pushFrame(pcmBytes, nowElapsed)
                            } catch (_: WakeWordBacklogException) {
                                scope.launch { onOverflow() }
                                continue
                            }
                        }

                        if (generation != wakeCalls.generation) continue
                        val targetThreshold = request?.threshold ?: curState.wakeThreshold
                        val targetSensitivity = sensitivityForThreshold(targetThreshold)
                        if (targetSensitivity != activeSensitivity) {
                            runCatching { activeDetector.close() }
                            activeDetector = WakeWordDetector(targetSensitivity)
                            detector = activeDetector
                            activeSensitivity = targetSensitivity
                            detectorGeneration = generation
                            measurement = request?.let { WakeMeasurement(it) }
                            measurementWarmupFrames = if (request != null) WAKE_TEST_WARMUP_FRAMES else 0
                        } else if (detectorGeneration != generation || measurement?.request !== request) {
                            activeDetector.reset()
                            detectorGeneration = generation
                            measurement = request?.let { WakeMeasurement(it) }
                            measurementWarmupFrames = if (request != null) WAKE_TEST_WARMUP_FRAMES else 0
                        }
                        if (wasTuning && !curState.wakeTuning) {
                            // Clear detector state when leaving calibration so the test phrase cannot trigger a call.
                            activeDetector.reset()
                        }
                        wasTuning = curState.wakeTuning

                        val shouldDetect = detectCandidate && !hwMuted && !takenByOtherApp

                        var woke = false
                        if (shouldDetect || measurement != null) {
                            val readTotal = pcmBytes.size ushr 1
                            val hit = activeDetector.feed(frameShorts, readTotal)
                            val test = measurement
                            if (test != null) {
                                if (measurementWarmupFrames > 0) {
                                    // Skip initial ~0.6s after tap so screen tap noise doesn't pollute the test.
                                    measurementWarmupFrames--
                                    if (measurementWarmupFrames == 0) activeDetector.reset()
                                } else {
                                    val peak = activeDetector.takePeakScore()
                                    val result = when {
                                        hwMuted || callActive -> test.request.copy(running = false, failed = true)
                                        test.append(peak, hit) -> test.result(peak)
                                        else -> null
                                    }
                                    if (result != null) {
                                        _state.update { it.finishWakeTest(test.request, result) }
                                    }
                                }
                            } else {
                                woke = hit
                            }
                        }

                        val cur = _state.value
                        if (woke || cur.wakeListeningActive != shouldDetect || cur.hardwareMicMuted != hwMuted) {
                            val score = if (woke) activeDetector.takePeakScore() else 0f
                            _state.update { s ->
                                s.copy(
                                    wakeListeningActive = shouldDetect,
                                    hardwareMicMuted = hwMuted,
                                    lastWakeScore = if (score > 0f) score else s.lastWakeScore,
                                )
                            }
                        }

                        if (woke && !isCallActive()) {
                            activeDetector.reset()
                            scope.launch { onWake(generation) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("EchoMuse", "Audio capture loop restarting after error: ${e.message}")
                    _state.update { state ->
                        val test = state.wakeTest
                        state.copy(
                            wakeListeningActive = false,
                            wakeTest = if (test?.running == true) test.copy(running = false, failed = true) else test,
                        )
                    }
                    delay(errorBackoffMs)
                    errorBackoffMs = (errorBackoffMs * 2).coerceAtMost(30_000L)
                } finally {
                    try {
                        record?.close()
                    } catch (_: Exception) {
                    }
                    try {
                        detector?.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private companion object {
        // 15 frames * 40ms = 600ms tap-noise warmup before recording wake-word calibration.
        const val WAKE_TEST_WARMUP_FRAMES = 15
        const val MIN_FRAME_PACING_MS = 20L
    }

    private fun sensitivityForThreshold(threshold: Int): WakeSensitivity = when {
        threshold >= WakeTest.LOW -> WakeSensitivity.LOW
        threshold <= WakeTest.HIGH -> WakeSensitivity.HIGH
        else -> WakeSensitivity.DEFAULT
    }
}
