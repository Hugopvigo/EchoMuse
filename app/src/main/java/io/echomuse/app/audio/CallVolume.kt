package io.echomuse.app.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Android 11 music ducking and voice-call volume sync helper.
 *
 * Android 11 AAudio Bluetooth ignores standard audio focus ducking, so we explicitly lower
 * [AudioManager.STREAM_MUSIC] to [DUCK_PERCENT] during Muse calls and persist the saved
 * and ducked indices in `SharedPreferences("call_volume")` so [recover] can restore volume
 * after a crash or process restart.
 */
object CallVolume {
    const val DUCK_PERCENT = 35
    private const val PREFS_NAME = "call_volume"
    private const val KEY_SAVED = "saved_music_index"
    private const val KEY_DUCKED = "ducked_music_index"
    private const val UNSET = -1

    /** Fine software trim in dB applied to Muse's voice to bridge coarse voice-stream steps. */
    @Volatile
    internal var voiceTrimDb: Float = 0f
        private set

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

    fun duck(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        duck(prefs(ctx), AndroidVolumeBackend(audio))
    }

    fun restore(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        restore(prefs(ctx), AndroidVolumeBackend(audio))
    }

    fun recover(ctx: Context) {
        restore(ctx)
    }

    fun syncVoice(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        syncVoice(AndroidVolumeBackend(audio))
    }

    fun step(ctx: Context, up: Boolean): Int = step(ctx, up, amount = 1)

    fun step(ctx: Context, up: Boolean, amount: Int): Int {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return 0
        return step(prefs(ctx), AndroidVolumeBackend(audio), up, amount)
    }

    fun setMusicIndex(ctx: Context, index: Int): Int {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return 0
        return setMusicIndex(prefs(ctx), AndroidVolumeBackend(audio), index)
    }

    internal fun duckTarget(saved: Int): Int {
        if (saved <= 0) return 0
        return (saved * DUCK_PERCENT / 100.0).roundToInt().coerceIn(0, saved)
    }

    internal fun duck(prefs: SharedPreferences, backend: VolumeBackend) {
        if (backend.isVolumeFixed) return
        if (prefs.getInt(KEY_SAVED, UNSET) != UNSET) return
        val max = backend.maxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        val saved = backend.getVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        val target = duckTarget(saved)
        if (target >= saved) return
        prefs.edit()
            .putInt(KEY_SAVED, saved)
            .putInt(KEY_DUCKED, target)
            .apply()
        backend.setVolume(AudioManager.STREAM_MUSIC, target)
    }

    internal fun restore(prefs: SharedPreferences, backend: VolumeBackend) {
        val saved = prefs.getInt(KEY_SAVED, UNSET)
        val ducked = prefs.getInt(KEY_DUCKED, UNSET)
        if (saved == UNSET && ducked == UNSET) return
        prefs.edit()
            .remove(KEY_SAVED)
            .remove(KEY_DUCKED)
            .apply()
        if (saved == UNSET || backend.isVolumeFixed) return
        val min = backend.minVolume(AudioManager.STREAM_MUSIC)
        val max = backend.maxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        val current = backend.getVolume(AudioManager.STREAM_MUSIC)
        if (ducked == UNSET || current == ducked) {
            backend.setVolume(AudioManager.STREAM_MUSIC, saved.coerceIn(min, max))
        }
    }

    internal fun step(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        up: Boolean,
        amount: Int = 1,
    ): Int {
        val delta = amount.coerceAtLeast(1)
        val current = backend.getVolume(AudioManager.STREAM_MUSIC)
        val target = if (up) current + delta else current - delta
        return setMusicIndex(prefs, backend, target)
    }

    internal fun setMusicIndex(
        prefs: SharedPreferences,
        backend: VolumeBackend,
        index: Int,
    ): Int {
        val min = backend.minVolume(AudioManager.STREAM_MUSIC)
        val max = backend.maxVolume(AudioManager.STREAM_MUSIC)
        if (backend.isVolumeFixed || max <= 0) {
            return backend.getVolume(AudioManager.STREAM_MUSIC)
        }
        val clamped = index.coerceIn(min, max)
        if (prefs.getInt(KEY_SAVED, UNSET) != UNSET) {
            prefs.edit()
                .remove(KEY_SAVED)
                .remove(KEY_DUCKED)
                .apply()
        }
        backend.setVolume(AudioManager.STREAM_MUSIC, clamped)
        runCatching { syncVoice(backend) }
        return backend.getVolume(AudioManager.STREAM_MUSIC)
    }

    internal fun syncVoice(backend: VolumeBackend) {
        if (backend.isVolumeFixed) return
        val musicMax = backend.maxVolume(AudioManager.STREAM_MUSIC)
        val voiceMin = backend.minVolume(AudioManager.STREAM_VOICE_CALL)
        val voiceMax = backend.maxVolume(AudioManager.STREAM_VOICE_CALL)
        if (musicMax <= 0 || voiceMax < voiceMin) return
        val musicIdx = backend.getVolume(AudioManager.STREAM_MUSIC).coerceIn(0, musicMax)

        val targetVoice = matchVoiceIndexForDb(
            musicIdx = musicIdx,
            musicMax = musicMax,
            voiceMin = voiceMin,
            voiceMax = voiceMax,
            musicDb = runCatching {
                backend.getVolumeDb(AudioManager.STREAM_MUSIC, musicIdx, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            }.getOrDefault(Float.NaN),
            voiceDbAt = { idx ->
                runCatching {
                    backend.getVolumeDb(AudioManager.STREAM_VOICE_CALL, idx, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                }.getOrDefault(Float.NaN)
            },
        )
        backend.setVolume(AudioManager.STREAM_VOICE_CALL, targetVoice)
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
