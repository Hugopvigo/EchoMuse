package io.echomuse.app.audio

/**
 * Maps each music volume level (typically 0..15) to the voice-call stream step (typically 1..5
 * on Echo Show 5, up to 21 dB apart) plus a fine software [Step.trimDb] so Muse's voice tracks
 * every single music volume step smoothly.
 *
 * The voice targets [ABOVE_MUSIC] music step louder than the current music level (with
 * [CallVolume.top] reserving that top step) and selects a voice stream step with at least
 * [ROOM_DB] of headroom above the target so [VoiceLift] can boost speech without clipping.
 *
 * Pure logic, no Android dependencies.
 */
internal class VoiceSteps(
    val musicDb: List<Float?>,
    private val voiceDb: List<Float?>,
    private val least: Int,
) {
    /** Hardware voice-stream step [index] and software [trimDb] adjustment. */
    data class Step(val index: Int, val trimDb: Float)

    /** Returns the voice-stream step and fine dB trim for music volume [music]. */
    fun of(music: Int): Step {
        val want = wanted(music) ?: return Step(byShare(music), 0f)
        val knownSteps = known()
        val chosen = knownSteps.firstOrNull { it.second >= want + ROOM_DB } ?: knownSteps.last()
        return Step(chosen.first, want - chosen.second)
    }

    /** Target loudness in dB for Muse's voice when music is at [music]. */
    fun voiceLoudness(music: Int): Float? = musicDb.getOrNull(above(music))

    private fun above(music: Int): Int =
        if (musicDb.isEmpty()) 0 else (music + ABOVE_MUSIC).coerceIn(0, musicDb.size - 1)

    private fun known(): List<Pair<Int, Float>> =
        voiceDb.mapIndexedNotNull { i, db -> db?.let { least + i to it } }

    /** Never below the voice stream's lowest step so Muse stays audible even with music at 0. */
    private fun wanted(music: Int): Float? {
        val db = voiceLoudness(music) ?: return null
        val lowestVoiceDb = known().firstOrNull()?.second ?: return null
        return maxOf(db, lowestVoiceDb)
    }

    private fun byShare(music: Int): Int {
        val most = least + (voiceDb.size - 1).coerceAtLeast(0)
        val musicMax = (musicDb.size - 1).coerceAtLeast(0)
        return if (musicMax <= 0) {
            most
        } else {
            ((above(music) * most + musicMax / 2) / musicMax).coerceIn(least, most)
        }
    }

    companion object {
        /** Headroom in dB kept above target voice level so [VoiceLift] does not clip. */
        const val ROOM_DB = 10f
        /** Music levels reserved above max music volume for Muse's voice ([CallVolume.top]). */
        const val ABOVE_MUSIC = 1
    }
}
