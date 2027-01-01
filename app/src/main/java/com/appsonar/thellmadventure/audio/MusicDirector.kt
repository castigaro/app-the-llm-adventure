package com.appsonar.thellmadventure.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.world.MelodySpec
import java.util.concurrent.Executors

/**
 * Plays the matching music and the ambient sounds for each place. The [Mixer]
 * mixes both; this class holds the playback thread, the background rendering
 * and a small cache, so that a re-entered place sounds right away. Switches
 * and volumes via [AppSettings]; the AI can contribute melodies of its
 * own.
 */
class MusicDirector(private val context: Context) {

    private val mixer = Mixer()
    @Volatile private var running: Output? = null

    @Volatile private var desiredMusic: String? = null
    @Volatile private var desiredAmbience: Map<AmbientSound, Float> = emptyMap()

    /**
     * Always render only one piece at a time, with priority for the picture. Not
     * THREAD_PRIORITY_BACKGROUND: there Android allots so little CPU time that
     * the music would keep the player waiting for many seconds.
     */
    private val renderer = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4 * Process.THREAD_PRIORITY_LESS_FAVORABLE); r.run() }, "Klangrechner").apply { isDaemon = true }
    }

    /** Rendered loops; the oldest drop out at [CACHE_SAMPLES]. Used only on [renderer]. */
    private val cache = LinkedHashMap<String, ShortArray>(16, 0.75f, true)

    private fun loop(id: String, compute: () -> ShortArray): ShortArray {
        cache[id]?.let { return it }
        val pcm = compute()
        cache[id] = pcm
        val oldKeys = cache.keys.iterator()
        while (cache.size > 1 && cache.values.sumOf { it.size } > CACHE_SAMPLES) { oldKeys.next().let { if (it != id) oldKeys.remove() } }
        return pcm
    }

    /**
     * Switches to the melody of a place. [spec] is the manifested
     * AI melody (or null → a built-in one by place id).
     */
    fun switchTo(roomId: String, spec: MelodySpec?) {
        applyVolume()
        if (!AppSettings.isMusicEnabled(context)) {
            desiredMusic = null
            mixer.music(null, null)
            return
        }
        val melody = spec ?: Melodies.forRoom(roomId)
        // AI melodies carry an id that is unique only within one save game.
        val id = "${melody.id}/${System.identityHashCode(melody)}"
        desiredMusic = id
        start()
        if (mixer.musicId == id) return
        renderer.execute {
            if (desiredMusic != id) return@execute // moved on in the meantime
            val pcm = loop(id) { MelodySynth.render(melody) }
            if (desiredMusic == id) mixer.music(id, pcm)
        }
    }

    /** Sets the ambient sounds; may be called on every step. */
    fun ambience(sounds: Map<AmbientSound, Float>) {
        val active = if (AppSettings.isSfxEnabled(context)) sounds else emptyMap()
        desiredAmbience = active
        mixer.ambienceOnly(active.keys)
        if (active.isEmpty()) return
        start()
        active.forEach { (sound, level) ->
            mixer.ambience(sound, level, null)
            renderer.execute {
                val current = desiredAmbience[sound] ?: return@execute
                mixer.ambience(sound, current, loop("umgebung/$sound") { AmbienceSynth.render(sound) })
            }
        }
    }

    /** Fades out briefly and releases the audio output. */
    fun stop() {
        desiredMusic = null
        desiredAmbience = emptyMap()
        mixer.fadeOut = true
        running = null
    }

    fun applyVolume() {
        mixer.musicVolume = AppSettings.musicVolume(context)
        mixer.ambienceVolume = AppSettings.sfxVolume(context) * AMBIENCE_SHARE
    }

    /** Turns everything down while the speech output is talking. */
    fun duck(active: Boolean) {
        mixer.ducked = active
    }

    /** Final cleanup (the screen is being destroyed). */
    fun release() {
        stop()
        renderer.shutdownNow()
    }

    private fun start() {
        applyVolume()
        mixer.fadeOut = false
        if (running?.isAlive == true) return
        running = Output().also { it.start() }
    }

    /** Writes the mixer continuously into an AudioTrack until it has gone silent. */
    private inner class Output : Thread("Mischpult") {
        init { isDaemon = true }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val track = runCatching { open() }.getOrNull() ?: return
            runCatching {
                track.play()
                val block = ShortArray(BLOCK_FRAMES * 2)
                // A replaced output ends as soon as it has faded out.
                while (!mixer.silenced && (running === this || mixer.fadeOut)) {
                    mixer.fill(block)
                    if (track.write(block, 0, block.size) < 0) break
                }
                track.stop()
            }
            runCatching { track.release() }
        }

        private fun open(): AudioTrack {
            val minimum = AudioTrack.getMinBufferSize(SoundKit.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SoundKit.RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minimum, BLOCK_FRAMES * 4 * 3))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }
    }

    private companion object {
        /** One block is just under 100 ms – rare enough for the battery, fast enough for ducking. */
        const val BLOCK_FRAMES = 4096
        /** About 24 MB of rendered loops. */
        const val CACHE_SAMPLES = 12_000_000
        /** The ambience stays in the background even when effects are turned up. */
        const val AMBIENCE_SHARE = 0.26f
    }
}
