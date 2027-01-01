package com.appsonar.thellmadventure.audio

/**
 * Mixes music and ambient sounds into one continuous stereo stream: new
 * sounds fade in, old ones fade out, nothing cuts off. Pure computation
 * without Android; the [MusicDirector] plays the result.
 */
class Mixer {

    private class Track(val id: String, val pcm: ShortArray, val music: Boolean, var target: Float, var level: Float = 0f) {
        var pos = 0
        val frames get() = pcm.size / 2
    }

    private val tracks = ArrayList<Track>()
    private var master = 0f
    private var duckGain = 1f

    /** Target values; the mixer moves towards them smoothly. */
    @Volatile var musicVolume = 0f
    @Volatile var ambienceVolume = 0f
    @Volatile var ducked = false
    @Volatile var fadeOut = false

    /** true once nothing is audible any more after [fadeOut]. */
    val silenced: Boolean @Synchronized get() = fadeOut && master <= 0f

    val musicId: String? @Synchronized get() = tracks.lastOrNull { it.music && it.target > 0f }?.id

    /** Switches to the music [id]; a null [pcm] only stops it. */
    @Synchronized
    fun music(id: String?, pcm: ShortArray?) {
        if (id != null && id == musicId) return
        tracks.forEach { if (it.music) it.target = 0f }
        if (id == null || pcm == null || pcm.size < 2) return
        // If the piece is still fading out, bring it back instead of playing it twice.
        tracks.firstOrNull { it.music && it.id == id }?.let { it.target = 1f; tracks.remove(it); tracks.add(it); return }
        tracks.add(Track(id, pcm, music = true, target = 1f))
    }

    /** Sets an ambient sound to [level] (0 = off); [pcm] is only needed the first time. */
    @Synchronized
    fun ambience(sound: AmbientSound, level: Float, pcm: ShortArray?) {
        val existing = tracks.firstOrNull { !it.music && it.id == sound.name }
        if (existing != null) existing.target = level
        else if (level > 0f && pcm != null && pcm.size >= 2) tracks.add(Track(sound.name, pcm, music = false, target = level))
    }

    /** All ambient sounds that are not in [keep] fade out. */
    @Synchronized
    fun ambienceOnly(keep: Set<AmbientSound>) {
        tracks.forEach { s -> if (!s.music && keep.none { it.name == s.id }) s.target = 0f }
    }

    /** Fills [out] (interleaved left/right) with the next samples. */
    @Synchronized
    fun fill(out: ShortArray) {
        val frames = out.size / 2
        val mix = FloatArray(out.size)
        val musicLevel = musicVolume
        val ambienceLevel = ambienceVolume
        for (s in tracks) {
            val tempo = 1f / (SoundKit.RATE * if (s.music) MUSIC_FADE else AMBIENCE_FADE)
            val channelLevel = if (s.music) musicLevel else ambienceLevel
            for (i in 0 until frames) {
                s.level = if (s.level < s.target) minOf(s.target, s.level + tempo) else maxOf(s.target, s.level - tempo)
                // Sine curve: during a crossfade the sum stays equally loud.
                val g = SoundKit.sin1(s.level * 0.25f) * channelLevel / 32768f
                mix[i * 2] += s.pcm[s.pos * 2] * g
                mix[i * 2 + 1] += s.pcm[s.pos * 2 + 1] * g
                if (++s.pos >= s.frames) s.pos = 0
            }
        }
        tracks.removeAll { it.target <= 0f && it.level <= 0f }

        val duckTarget = if (ducked) DUCK_FACTOR else 1f
        val masterTarget = if (fadeOut) 0f else 1f
        for (i in 0 until frames) {
            duckGain += (duckTarget - duckGain).coerceIn(-DUCK_SPEED, DUCK_SPEED)
            master += (masterTarget - master).coerceIn(-MASTER_SPEED, MASTER_SPEED)
            val g = duckGain * master * 32767f
            out[i * 2] = (mix[i * 2] * g).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (mix[i * 2 + 1] * g).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    companion object {
        /** How far everything steps back while the speech output is talking. */
        const val DUCK_FACTOR = 0.3f
        const val MUSIC_FADE = 2.4f
        const val AMBIENCE_FADE = 1.2f
        private const val DUCK_SPEED = 1f / (SoundKit.RATE * 0.25f)
        private const val MASTER_SPEED = 1f / (SoundKit.RATE * 0.18f)
    }
}
