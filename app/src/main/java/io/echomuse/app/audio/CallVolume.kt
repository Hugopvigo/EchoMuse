package io.echomuse.app.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Android 11 music ducking and fine-grained voice-call volume sync helper.
 *
 * Android 11 AAudio Bluetooth ignores standard audio focus ducking, so we explicitly lower
 * [AudioManager.STREAM_MUSIC] during Muse calls (ensuring at least [UNDER_VOICE_DB] separation
 * under Muse's voice and at most [DUCK_PERCENT] of its index) and persist the saved and ducked
 * indices in `SharedPreferences("call_volume")` so [recover] can restore volume after a crash.
 *
 * Because `STREAM_VOICE_CALL` has far fewer hardware steps (e.g. 5 on Echo Show 5) than
 * `STREAM_MUSIC` (15), [syncVoice] uses [VoiceSteps] to pick a voice step with headroom and
 * updates [voiceTrimDb] so [LoudVoice] smoothly tracks every single music volume step.
 */
object CallVolume {
    const val DUCK_PERCENT = 35
    const val UNDER_VOICE_DB = 18f
    private const val PLAYED_MS = 300L
    private const val PREFS_NAME = "call_volume"
    private const val KEY_SAVED = "saved_music_index"
    private const val KEY_DUCKED = "ducked_music_index"
    private const val KEY_ROOM = "voice_above_music"
    private const val UNSET = -1

    /** Fine software trim in dB applied to Muse's voice to bridge coarse voice-stream steps. */
    @Volatile
    internal var voiceTrimDb: Float = 0f
        private set

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingRaise: Runnable? = null

    /**
     * Cached once from the real [AudioManager] at startup: while audio plays on the voice stream,
     * Android's `getStreamVolumeDb(STREAM_MUSIC, ...)` can mirror the voice stream's curve.
     */
    @Volatile
    private var cachedSteps: VoiceSteps? = null

    internal interface VolumeBackend {
        val isVolumeFixed: Boolean
        fun minVolume(stream: Int): Int
        fun maxVolume(stream: Int): Int
        fun getVolume(stream: Int): Int
        fun setVolume(stream: Int, index: Int)
        fun getVolumeDb(stream: Int, index: Int, deviceType: Int): Float
    }

    private class AndroidVolumeBackend(private val audio: AudioManager) : VolumeBackend {
        override val isVolumeFixed: Boolean get() = audio.isVolumeFixed
        override fun minVolume(stream: Int): Int = audio.getStreamMinVolume(stream)
        override fun maxVolume(stream: Int): Int = audio.getStreamMaxVolume(stream)
        override fun getVolume(stream: Int): Int = audio.getStreamVolume(stream)
        override fun setVolume(stream: Int, index: Int) {
            audio.setStreamVolume(stream, index, 0)
        }
        override fun getVolumeDb(stream: Int, index: Int, deviceType: Int): Float =
            audio.getStreamVolumeDb(stream, index, deviceType)
    }

    fun musicIndex(audio: AudioManager): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    /**
     * Current logical volume level: returns the saved pre-duck level while a call is ducking
     * music, or the current `STREAM_MUSIC` index otherwise.
     */
    fun currentLevel(ctx: Context): Int {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return 0
        return currentLevel(prefs(ctx), AndroidVolumeBackend(audio))
    }

    /**
     * Highest usable music volume level: reserves [VoiceSteps.ABOVE_MUSIC] step above music
     * for Muse's voice whenever voice plays on its own stream ([VoiceOutput.apart]).
     */
    fun top(audio: AudioManager): Int =
        top(AndroidVolumeBackend(audio), VoiceOutput.apart)

    /**
     * One-time migration when upgrading to voice-above-music headroom: lowers music by
     * [VoiceSteps.ABOVE_MUSIC] once so music stays balanced while Muse's voice remains unchanged.
     */
    fun makeRoom(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        makeRoom(prefs(ctx), AndroidVolumeBackend(audio), VoiceOutput.apart)
    }

    fun duck(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        val backend = AndroidVolumeBackend(audio)
        val steps = stepsFor(backend, cache = true)
        duck(prefs(ctx), backend, VoiceOutput.apart, steps) { r ->
            scheduleMainRaise(r)
        }
    }

    fun restore(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        val backend = AndroidVolumeBackend(audio)
        val steps = stepsFor(backend, cache = true)
        restore(prefs(ctx), backend, VoiceOutput.apart, steps) { r ->
            scheduleMainRaise(r)
        }
    }

    fun recover(ctx: Context) {
        restore(ctx)
    }

    fun syncVoice(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        val backend = AndroidVolumeBackend(audio)
        val steps = stepsFor(backend, cache = true)
        syncVoice(prefs(ctx), backend, VoiceOutput.apart, steps) { r ->
            scheduleMainRaise(r)
        }
    }

    fun step(ctx: Context, up: Boolean): Int = step(ctx, up, amount = 1)

    fun step(ctx: Context, up: Boolean, amount: Int): Int {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return 0
        val backend = AndroidVolumeBackend(audio)
        val steps = stepsFor(backend, cache = true)
        return step(prefs(ctx), backend, up, amount, VoiceOutput.apart, steps) { r ->
            scheduleMainRaise(r)
        }
    }

    fun setMusicIndex(ctx: Context, index: Int): Int {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return 0
        val backend = AndroidVolumeBackend(audio)
        val steps = stepsFor(backend, cache = true)
        return setMusicIndex(prefs(ctx), backend, index, VoiceOutput.apart, steps) { r ->
            scheduleMainRaise(r)
        }
    }

    @Synchronized
    private fun scheduleMainRaise(action: Runnable) {
        pendingRaise?.let(mainHandler::removeCallbacks)
        pendingRaise = action
        mainHandler.postDelayed(action, PLAYED_MS)
    }

    @Synchronized
    private fun cancelMainRaise() {
        pendingRaise?.let(mainHandler::removeCallbacks)
        pendingRaise = null
    }

    internal fun top(backend: VolumeBackend, voiceApart: Boolean = true): Int {
        val max = backend.maxVolume(AudioManager.STREAM_MUSIC)
        return if (voiceApart) maxOf(1, max - VoiceSteps.ABOVE_MUSIC) else max
    }

    internal fun makeRoom(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        voiceApart: Boolean = true,
    ) {
        if (!voiceApart || backend.isVolumeFixed || prefs.getBoolean(KEY_ROOM, false)) return
        prefs.edit().putBoolean(KEY_ROOM, true).apply()
        val level = backend.getVolume(AudioManager.STREAM_MUSIC)
        if (level <= VoiceSteps.ABOVE_MUSIC) return
        backend.setVolume(AudioManager.STREAM_MUSIC, level - VoiceSteps.ABOVE_MUSIC)
    }

    internal fun duckTarget(
        saved: Int,
        voiceDb: Float? = null,
        musicDb: List<Float?> = emptyList(),
    ): Int {
        if (saved <= 0) return 0
        if (saved == 1) return 1
        val share = (saved * DUCK_PERCENT / 100.0).roundToInt().coerceIn(1, saved)
        if (voiceDb == null || musicDb.size <= share) return share
        return (share downTo 1).firstOrNull { i ->
            val db = musicDb[i]
            db == null || db <= voiceDb - UNDER_VOICE_DB
        } ?: 1
    }

    internal fun duck(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        voiceApart: Boolean = true,
        steps: VoiceSteps = buildSteps(backend),
        scheduleRaise: ((Runnable) -> Unit)? = null,
    ) {
        if (!voiceApart || backend.isVolumeFixed) return
        if (prefs.getInt(KEY_SAVED, UNSET) != UNSET) return
        val max = backend.maxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        syncVoice(prefs, backend, voiceApart, steps, scheduleRaise)
        val saved = backend.getVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        val target = duckTarget(saved, steps.voiceLoudness(saved), steps.musicDb).coerceAtMost(saved)
        prefs.edit()
            .putInt(KEY_SAVED, saved)
            .putInt(KEY_DUCKED, target)
            .apply()
        if (target < saved) {
            backend.setVolume(AudioManager.STREAM_MUSIC, target)
        }
    }

    internal fun restore(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        voiceApart: Boolean = true,
        steps: VoiceSteps = buildSteps(backend),
        scheduleRaise: ((Runnable) -> Unit)? = null,
    ) {
        val saved = prefs.getInt(KEY_SAVED, UNSET)
        val ducked = prefs.getInt(KEY_DUCKED, UNSET)
        if (saved == UNSET && ducked == UNSET) return
        prefs.edit()
            .remove(KEY_SAVED)
            .remove(KEY_DUCKED)
            .apply()
        if (saved == UNSET || backend.isVolumeFixed) return
        val min = backend.minVolume(AudioManager.STREAM_MUSIC)
        val max = top(backend, voiceApart)
        if (max <= 0) return
        val current = backend.getVolume(AudioManager.STREAM_MUSIC)
        if (ducked == UNSET || current == ducked) {
            backend.setVolume(AudioManager.STREAM_MUSIC, saved.coerceIn(min, max))
        }
        runCatching { syncVoice(prefs, backend, voiceApart, steps, scheduleRaise) }
    }

    internal fun currentLevel(prefs: SharedPreferences, backend: VolumeBackend): Int {
        val saved = prefs.getInt(KEY_SAVED, UNSET)
        return if (saved != UNSET) saved else backend.getVolume(AudioManager.STREAM_MUSIC)
    }

    internal fun step(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        up: Boolean,
        amount: Int = 1,
        voiceApart: Boolean = true,
        steps: VoiceSteps = buildSteps(backend),
        scheduleRaise: ((Runnable) -> Unit)? = null,
    ): Int {
        val delta = amount.coerceAtLeast(1)
        val current = currentLevel(prefs, backend)
        val target = if (up) current + delta else current - delta
        return setMusicIndex(prefs, backend, target, voiceApart, steps, scheduleRaise)
    }

    internal fun setMusicIndex(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        index: Int,
        voiceApart: Boolean = true,
        steps: VoiceSteps = buildSteps(backend),
        scheduleRaise: ((Runnable) -> Unit)? = null,
    ): Int {
        val min = backend.minVolume(AudioManager.STREAM_MUSIC)
        val max = top(backend, voiceApart)
        if (backend.isVolumeFixed || max <= 0) {
            return currentLevel(prefs, backend)
        }
        val clamped = index.coerceIn(min, max)
        if (voiceApart && prefs.getInt(KEY_SAVED, UNSET) != UNSET) {
            val ducked = duckTarget(clamped, steps.voiceLoudness(clamped), steps.musicDb)
            prefs.edit()
                .putInt(KEY_SAVED, clamped)
                .putInt(KEY_DUCKED, ducked)
                .apply()
            backend.setVolume(AudioManager.STREAM_MUSIC, ducked)
            runCatching { syncVoice(prefs, backend, voiceApart, steps, scheduleRaise) }
            return clamped
        }
        if (prefs.getInt(KEY_SAVED, UNSET) != UNSET) {
            prefs.edit()
                .remove(KEY_SAVED)
                .remove(KEY_DUCKED)
                .apply()
        }
        backend.setVolume(AudioManager.STREAM_MUSIC, clamped)
        runCatching { syncVoice(prefs, backend, voiceApart, steps, scheduleRaise) }
        return backend.getVolume(AudioManager.STREAM_MUSIC)
    }

    internal fun syncVoice(
        prefs: SharedPreferences? = null,
        backend: VolumeBackend,
        voiceApart: Boolean = true,
        steps: VoiceSteps = buildSteps(backend),
        scheduleRaise: ((Runnable) -> Unit)? = null,
    ) {
        if (!voiceApart || backend.isVolumeFixed) {
            voiceTrimDb = 0f
            return
        }
        val musicMax = backend.maxVolume(AudioManager.STREAM_MUSIC)
        val voiceMin = backend.minVolume(AudioManager.STREAM_VOICE_CALL)
        val voiceMax = backend.maxVolume(AudioManager.STREAM_VOICE_CALL)
        if (musicMax <= 0 || voiceMax < voiceMin) return

        val savedMusic = prefs?.getInt(KEY_SAVED, UNSET)?.takeIf { it != UNSET }
        val musicTop = top(backend, voiceApart = true)
        if (savedMusic == null && backend.getVolume(AudioManager.STREAM_MUSIC) > musicTop) {
            backend.setVolume(AudioManager.STREAM_MUSIC, musicTop)
        }
        val musicIdx = (savedMusic ?: backend.getVolume(AudioManager.STREAM_MUSIC)).coerceIn(0, musicMax)

        val step = steps.of(musicIdx)
        val currentVoice = backend.getVolume(AudioManager.STREAM_VOICE_CALL)
        voiceTrimDb = step.trimDb

        if (step.index > currentVoice && scheduleRaise != null) {
            // Delay raising the hardware voice step until audio already trimmed for the lower step has played.
            scheduleRaise(Runnable {
                runCatching { backend.setVolume(AudioManager.STREAM_VOICE_CALL, step.index) }
            })
        } else {
            if (scheduleRaise != null) cancelMainRaise()
            if (step.index != currentVoice) {
                backend.setVolume(AudioManager.STREAM_VOICE_CALL, step.index)
            }
        }
    }

    private fun stepsFor(backend: VolumeBackend, cache: Boolean): VoiceSteps {
        if (cache) cachedSteps?.let { return it }
        return buildSteps(backend).also { if (cache) cachedSteps = it }
    }

    internal fun buildSteps(backend: VolumeBackend): VoiceSteps {
        fun db(stream: Int, index: Int): Float? = runCatching {
            backend.getVolumeDb(stream, index, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }.getOrNull()?.takeIf { it.isFinite() }

        val musicMax = backend.maxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(0)
        val voiceMin = backend.minVolume(AudioManager.STREAM_VOICE_CALL)
        val voiceMax = backend.maxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(voiceMin)
        val musicDb = (0..musicMax).map { db(AudioManager.STREAM_MUSIC, it) }
        val voiceDb = (voiceMin..voiceMax).map { db(AudioManager.STREAM_VOICE_CALL, it) }
        return VoiceSteps(musicDb, voiceDb, voiceMin)
    }

    internal fun matchVoiceIndexForDb(
        musicIdx: Int,
        musicMax: Int,
        voiceMin: Int,
        voiceMax: Int,
        musicDb: Float,
        voiceDbAt: (Int) -> Float,
    ): Int {
        if (musicIdx <= 0) return voiceMin
        if (musicDb.isFinite()) {
            var bestIdx = voiceMin
            var bestDiff = Float.POSITIVE_INFINITY
            var firstValidDb = Float.NaN
            var hasVariation = false
            for (idx in voiceMin..voiceMax) {
                val db = voiceDbAt(idx)
                if (!db.isFinite()) continue
                if (firstValidDb.isNaN()) {
                    firstValidDb = db
                } else if (abs(db - firstValidDb) > 1e-3f) {
                    hasVariation = true
                }
                val diff = abs(db - musicDb)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = idx
                }
            }
            if (hasVariation) return bestIdx
        }
        val ratio = musicIdx.toDouble() / musicMax.toDouble()
        return (voiceMin + ratio * (voiceMax - voiceMin)).roundToInt().coerceIn(voiceMin, voiceMax)
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
