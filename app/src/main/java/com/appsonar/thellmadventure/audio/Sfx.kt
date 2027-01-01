package com.appsonar.thellmadventure.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.world.PropType
import java.util.concurrent.Executors

/**
 * Short sound effects – fully synthesized ([SfxSynth], no audio assets).
 * Rendering, creating and playing run on a thread of their own, so that a
 * footstep sound never costs a frame. Every clip keeps its AudioTrack and is
 * only rewound the next time. Switch and volume via
 * [AppSettings].
 */
object Sfx {

    const val PICKUP = "pickup"
    const val DOOR = "tuer"
    const val CRAFT = "craft"
    const val SUCCESS = "erfolg"
    const val ERROR = "fehler"
    const val LOCKED = "verschlossen"
    const val TAP = "tipp"
    const val DIALOG = "dialog"
    const val FOG = "nebel"
    const val LEVER = "hebel"
    const val TECH = "technik"

    val ALL = listOf(PICKUP, DOOR, CRAFT, SUCCESS, ERROR, LOCKED, TAP, DIALOG, FOG, LEVER, TECH)

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "Sfx").apply { isDaemon = true } }

    // Used only on [thread]. The number of tracks open at the same time is scarce system-wide.
    private val pcm = HashMap<String, ShortArray>()
    private val tracks = object : LinkedHashMap<String, AudioTrack>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, AudioTrack>): Boolean {
            if (size <= MAX_TRACKS) return false
            runCatching { eldest.value.release() }
            return true
        }
    }
    private var stepNo = 0

    fun play(context: Context, name: String) = play(context, name, 1f)

    /** A footstep on [floor]; consecutive footsteps never sound the same. */
    fun footstep(context: Context, floor: Floor) {
        stepNo++
        play(context, SfxSynth.footstep(floor, stepNo * 7 % 5), if (stepNo % 2 == 0) 0.62f else 0.54f)
    }

    /** The matching sound for using a prop, or null. */
    fun forProp(type: PropType): String? = when (type) {
        PropType.HEBEL, PropType.ROHR -> LEVER
        PropType.TERMINAL, PropType.KONSOLE -> TECH
        PropType.KISTE, PropType.TRUHE, PropType.REGAL -> DOOR
        else -> null
    }

    /** Renders all clips in advance, so that the first use comes without delay. */
    fun prepare() {
        ALL.forEach { name -> thread.execute { data(name) } }
    }

    private fun data(name: String): ShortArray? = pcm[name] ?: SfxSynth.render(name)?.also { pcm[name] = it }

    private fun play(context: Context, name: String, gain: Float) {
        if (!AppSettings.isSfxEnabled(context)) return
        val level = AppSettings.sfxVolume(context) * gain
        if (level <= 0f) return
        thread.execute {
            runCatching {
                val data = data(name) ?: return@runCatching
                val old = tracks[name]
                val track = if (old != null) old.also { it.stop(); it.reloadStaticData() } else newTrack(data).also { tracks[name] = it }
                track.setVolume(level)
                track.play()
            }.onFailure { tracks.remove(name)?.let { t -> runCatching { t.release() } } }
        }
    }

    private fun newTrack(pcm: ShortArray): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SoundKit.RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        return track
    }

    private const val MAX_TRACKS = 12
}
