package io.echomuse.app.audio

import android.content.SharedPreferences
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallVolumeAndVoiceLevelTest {
    @Before
    fun setUp() {
        VoiceLevel.clear()
    }

    @Test
    fun voiceLevelRespectsDueAtAnd160MsExpiry() {
        VoiceLevel.push(dueAt = 1000L, value = 0.72f)
        assertEquals(0f, VoiceLevel.current(999L), 1e-5f)
        assertEquals(0.72f, VoiceLevel.current(1000L), 1e-5f)
        assertEquals(0.72f, VoiceLevel.current(1160L), 1e-5f)
        assertEquals(0f, VoiceLevel.current(1161L), 1e-5f)
    }

    @Test
    fun voiceLevelPicksLatestDueSlotAndWrapsPast128Slots() {
        for (i in 0 until 200) {
            VoiceLevel.push(dueAt = 1000L + i * 20L, value = (i % 10) / 10f)
        }
        // Entry 199 is at dueAt = 1000 + 3980 = 4980 with value 0.9f.
        assertEquals(0.9f, VoiceLevel.current(4980L), 1e-5f)
        // Entry 198 is at dueAt = 4960 with value 0.8f.
        assertEquals(0.8f, VoiceLevel.current(4970L), 1e-5f)
        VoiceLevel.clear()
        assertEquals(0f, VoiceLevel.current(4980L), 1e-5f)
    }

    @Test
    fun voiceLevelClampsOutOfRangeAndNaN() {
        VoiceLevel.push(dueAt = 100L, value = 2.5f)
        assertEquals(1f, VoiceLevel.current(100L), 1e-5f)

        VoiceLevel.push(dueAt = 120L, value = -0.4f)
        assertEquals(0f, VoiceLevel.current(120L), 1e-5f)

        VoiceLevel.push(dueAt = 140L, value = Float.NaN)
        assertEquals(0f, VoiceLevel.current(140L), 1e-5f)
    }

    @Test
    fun voiceLevelRecordPcmChunkComputesRmsAndSchedulesByQueuedBytes() {
        val silence = ByteArray(960)
        VoiceLevel.recordPcmChunk(silence, queuedAheadBytes = 0, now = 500L)
        assertEquals(0f, VoiceLevel.current(500L), 1e-5f)

        val quiet = encodeConstPcm(samples = 480, amplitude = 1500)
        val loud = encodeConstPcm(samples = 480, amplitude = 8000)

        // 4800 bytes queued ahead at 48 bytes/ms = +100 ms.
        VoiceLevel.recordPcmChunk(quiet, queuedAheadBytes = 4800, now = 1000L)
        assertEquals(0f, VoiceLevel.current(1099L), 1e-5f)
        val quietLevel = VoiceLevel.current(1100L)
        assertTrue("Expected quiet PCM level > 0, got $quietLevel", quietLevel > 0.05f && quietLevel < 0.5f)

        VoiceLevel.recordPcmChunk(loud, queuedAheadBytes = 0, now = 2000L)
        val loudLevel = VoiceLevel.current(2000L)
        assertTrue("Expected loudLevel ($loudLevel) > quietLevel ($quietLevel)", loudLevel > quietLevel)
        assertTrue("Expected loudLevel <= 1f, got $loudLevel", loudLevel <= 1f)
    }

    @Test
    fun callVolumeDuckAndRestoreRoundTrip() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(musicVolume = 10, musicMax = 15)

        assertEquals(35, CallVolume.DUCK_PERCENT)
        assertEquals(4, CallVolume.duckTarget(10))
        assertEquals(5, CallVolume.duckTarget(15))
        assertEquals(0, CallVolume.duckTarget(0))

        CallVolume.duck(prefs, backend)
        assertEquals(4, backend.getVolume(AudioManager.STREAM_MUSIC))

        // Idempotent second duck must not overwrite original saved level.
        CallVolume.duck(prefs, backend)
        assertEquals(4, backend.getVolume(AudioManager.STREAM_MUSIC))

        CallVolume.restore(prefs, backend)
        assertEquals(10, backend.getVolume(AudioManager.STREAM_MUSIC))

        // Subsequent restore is a no-op once cleared.
        backend.setVolume(AudioManager.STREAM_MUSIC, 7)
        CallVolume.restore(prefs, backend)
        assertEquals(7, backend.getVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun callVolumeRespectsManualVolumeChangeWhileDucked() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(musicVolume = 12, musicMax = 15)

        CallVolume.duck(prefs, backend)
        assertEquals(4, backend.getVolume(AudioManager.STREAM_MUSIC))

        // User manually raises volume during call.
        backend.setVolume(AudioManager.STREAM_MUSIC, 9)

        // Restore must not clobber user's manual change.
        CallVolume.restore(prefs, backend)
        assertEquals(9, backend.getVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun callVolumeStepAndSetMusicIndexWhileDuckedAdjustVoiceAndKeepMusicDucked() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(
            musicVolume = 10,
            musicMax = 15,
            voiceVolume = 3,
            voiceMin = 1,
            voiceMax = 5,
        )

        CallVolume.duck(prefs, backend)
        val duckedMusic = backend.getVolume(AudioManager.STREAM_MUSIC)
        assertEquals(4, duckedMusic)
        assertEquals(10, CallVolume.currentLevel(prefs, backend))

        // Stepping up during a call must step from the saved level (10 -> 11), NOT from ducked (4 -> 5).
        assertEquals(11, CallVolume.step(prefs, backend, up = true))
        assertEquals(11, CallVolume.currentLevel(prefs, backend))
        assertTrue(
            "Background music must remain ducked during call",
            backend.getVolume(AudioManager.STREAM_MUSIC) <= 4,
        )

        // Stepping down lowers logical volume and updates voice immediately.
        val voiceBeforeDrop = backend.getVolume(AudioManager.STREAM_VOICE_CALL)
        val trimBeforeDrop = CallVolume.voiceTrimDb
        assertEquals(3, CallVolume.setMusicIndex(prefs, backend, 3))
        assertEquals(3, CallVolume.currentLevel(prefs, backend))
        assertTrue(
            "Background music must remain ducked for the lower target",
            backend.getVolume(AudioManager.STREAM_MUSIC) <= 2,
        )
        assertTrue(
            "Voice stream or trim must decrease when volume drops from 11 to 3",
            backend.getVolume(AudioManager.STREAM_VOICE_CALL) < voiceBeforeDrop ||
                CallVolume.voiceTrimDb < trimBeforeDrop,
        )

        // Ending the call restores music to the user's new logical volume (3), not the old pre-call 10.
        CallVolume.restore(prefs, backend)
        assertEquals(3, backend.getVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun callVolumeStepAndSetMusicIndexSyncVoiceAndClamp() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(
            musicVolume = 10,
            musicMax = 15,
            voiceVolume = 3,
            voiceMin = 1,
            voiceMax = 7,
        )

        assertEquals(11, CallVolume.step(prefs, backend, up = true))
        assertEquals(9, CallVolume.step(prefs, backend, up = false, amount = 2))
        // Top music index reserves VoiceSteps.ABOVE_MUSIC (1) step for voice when voiceApart=true.
        assertEquals(14, CallVolume.setMusicIndex(prefs, backend, 99))
        assertEquals(7, backend.getVolume(AudioManager.STREAM_VOICE_CALL))
        assertEquals(0, CallVolume.setMusicIndex(prefs, backend, -5))
        assertEquals(3, backend.getVolume(AudioManager.STREAM_VOICE_CALL))
        assertTrue("Expected negative voiceTrimDb at low music volume", CallVolume.voiceTrimDb < 0f)
    }

    @Test
    fun callVolumeMakeRoomRunsOnceAndTopRespectsVoiceApart() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(musicVolume = 10, musicMax = 15)

        assertEquals(14, CallVolume.top(backend, voiceApart = true))
        assertEquals(15, CallVolume.top(backend, voiceApart = false))

        CallVolume.makeRoom(prefs, backend, voiceApart = true)
        assertEquals(9, backend.getVolume(AudioManager.STREAM_MUSIC))

        // Second call is a no-op once persisted.
        CallVolume.makeRoom(prefs, backend, voiceApart = true)
        assertEquals(9, backend.getVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun callVolumeDuckTargetRespectsUnderVoiceDbSeparation() {
        val musicDb = listOf(
            -96f, -42f, -38f, -34f, -30f, -26f, -23f, -20f,
            -17f, -14f, -11f, -8f, -6f, -4f, -2f, 0f,
        )
        // Saved=6 (-23 dB), voiceDb=-20 dB -> need <= -38 dB (index <= 2).
        // 35% of 6 is 2 (-38 dB <= -38 dB) -> 2.
        assertEquals(2, CallVolume.duckTarget(saved = 6, voiceDb = -20f, musicDb = musicDb))
        // Saved=10 (-11 dB), voiceDb=-8 dB -> need <= -26 dB (index <= 5), 35% of 10 is 4 (-30 dB) -> 4.
        assertEquals(4, CallVolume.duckTarget(saved = 10, voiceDb = -8f, musicDb = musicDb))
        // Saved=3 (-34 dB), voiceDb=-30 dB -> need <= -48 dB -> clamps to 1 (never mutes to 0).
        assertEquals(1, CallVolume.duckTarget(saved = 3, voiceDb = -30f, musicDb = musicDb))
    }

    @Test
    fun callVolumeSyncVoiceDelaysHardwareRaiseWhenSchedulerProvided() {
        val prefs = InMemoryPrefs()
        val backend = FakeVolumeBackend(
            musicVolume = 12,
            musicMax = 15,
            voiceVolume = 1,
            voiceMin = 1,
            voiceMax = 5,
        )
        var scheduled: Runnable? = null
        CallVolume.syncVoice(
            prefs = prefs,
            backend = backend,
            voiceApart = true,
            scheduleRaise = { r -> scheduled = r },
        )
        // Hardware step has not jumped yet; trimDb is already updated.
        assertEquals(1, backend.getVolume(AudioManager.STREAM_VOICE_CALL))
        assertTrue(scheduled != null)

        scheduled!!.run()
        assertEquals(5, backend.getVolume(AudioManager.STREAM_VOICE_CALL))
    }

    @Test
    fun matchVoiceIndexForDbPicksClosestDbAndFallsBackWhenUnavailable() {
        // Simulated dB curves: voice 1..5 -> -30, -20, -12, -6, 0 dB
        val voiceDbs = floatArrayOf(0f, -30f, -20f, -12f, -6f, 0f)
        val matched = CallVolume.matchVoiceIndexForDb(
            musicIdx = 8,
            musicMax = 15,
            voiceMin = 1,
            voiceMax = 5,
            musicDb = -11.5f,
            voiceDbAt = { idx -> voiceDbs[idx] },
        )
        assertEquals(3, matched)

        // Fallback to proportional mapping when dB is NaN.
        val fallback = CallVolume.matchVoiceIndexForDb(
            musicIdx = 15,
            musicMax = 15,
            voiceMin = 1,
            voiceMax = 5,
            musicDb = Float.NaN,
            voiceDbAt = { Float.NaN },
        )
        assertEquals(5, fallback)
    }

    private fun encodeConstPcm(samples: Int, amplitude: Short): ByteArray {
        val out = ByteArray(samples * 2)
        val v = amplitude.toInt()
        val lo = (v and 0xFF).toByte()
        val hi = ((v ushr 8) and 0xFF).toByte()
        for (i in 0 until samples) {
            out[i * 2] = lo
            out[i * 2 + 1] = hi
        }
        return out
    }

    private class FakeVolumeBackend(
        private var musicVolume: Int,
        private val musicMax: Int,
        private var voiceVolume: Int = 3,
        private val voiceMin: Int = 1,
        private val voiceMax: Int = 7,
    ) : CallVolume.VolumeBackend {
        override val isVolumeFixed: Boolean = false

        override fun minVolume(stream: Int): Int =
            if (stream == AudioManager.STREAM_VOICE_CALL) voiceMin else 0

        override fun maxVolume(stream: Int): Int =
            if (stream == AudioManager.STREAM_VOICE_CALL) voiceMax else musicMax

        override fun getVolume(stream: Int): Int =
            if (stream == AudioManager.STREAM_VOICE_CALL) voiceVolume else musicVolume

        override fun setVolume(stream: Int, index: Int) {
            if (stream == AudioManager.STREAM_VOICE_CALL) {
                voiceVolume = index
            } else {
                musicVolume = index
            }
        }

        override fun getVolumeDb(stream: Int, index: Int, deviceType: Int): Float {
            val max = maxVolume(stream).coerceAtLeast(1)
            return -40f * (1f - index.toFloat() / max.toFloat())
        }
    }

    private class InMemoryPrefs : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            map[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) updates[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) updates[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) updates[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) updates[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) updates[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) updates[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) map.clear()
                for (k in removals) map.remove(k)
                map.putAll(updates)
            }
        }
    }
}
