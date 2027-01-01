package com.appsonar.thellmadventure.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.world.PropType
import java.util.concurrent.Executors

/**
 * Kurze Soundeffekte — komplett synthetisiert ([SfxSynth], keine Audio-Assets).
 * Rechnen, Anlegen und Abspielen laufen auf einem eigenen Thread, damit ein
 * Schrittgeräusch nie ein Bild kostet. Jeder Clip behält seinen AudioTrack und
 * wird beim nächsten Mal nur zurückgespult. Schalter und Lautstärke über
 * [AppSettings].
 */
object Sfx {

    const val PICKUP = "pickup"
    const val DOOR = "tuer"
    const val CRAFT = "craft"
    const val SUCCESS = "erfolg"
    const val ERROR = "fehler"
    const val VERSCHLOSSEN = "verschlossen"
    const val TIPP = "tipp"
    const val DIALOG = "dialog"
    const val NEBEL = "nebel"
    const val HEBEL = "hebel"
    const val TECHNIK = "technik"

    val ALLE = listOf(PICKUP, DOOR, CRAFT, SUCCESS, ERROR, VERSCHLOSSEN, TIPP, DIALOG, NEBEL, HEBEL, TECHNIK)

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "Sfx").apply { isDaemon = true } }

    // Nur auf [thread] benutzt. Die Zahl gleichzeitig offener Tracks ist systemweit knapp.
    private val pcm = HashMap<String, ShortArray>()
    private val tracks = object : LinkedHashMap<String, AudioTrack>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, AudioTrack>): Boolean {
            if (size <= MAX_TRACKS) return false
            runCatching { eldest.value.release() }
            return true
        }
    }
    private var schrittNr = 0

    fun play(context: Context, name: String) = spielen(context, name, 1f)

    /** Ein Schritt auf [boden]; aufeinanderfolgende Schritte klingen nie gleich. */
    fun schritt(context: Context, boden: Boden) {
        schrittNr++
        spielen(context, SfxSynth.schritt(boden, schrittNr * 7 % 5), if (schrittNr % 2 == 0) 0.62f else 0.54f)
    }

    /** Passendes Geräusch zum Benutzen einer Requisite, oder null. */
    fun fuer(typ: PropType): String? = when (typ) {
        PropType.HEBEL, PropType.ROHR -> HEBEL
        PropType.TERMINAL, PropType.KONSOLE -> TECHNIK
        PropType.KISTE, PropType.TRUHE, PropType.REGAL -> DOOR
        else -> null
    }

    /** Rechnet alle Clips im Voraus, damit der erste Einsatz ohne Verzögerung kommt. */
    fun vorbereiten() {
        ALLE.forEach { name -> thread.execute { daten(name) } }
    }

    private fun daten(name: String): ShortArray? = pcm[name] ?: SfxSynth.render(name)?.also { pcm[name] = it }

    private fun spielen(context: Context, name: String, staerke: Float) {
        if (!AppSettings.isSfxEnabled(context)) return
        val laut = AppSettings.sfxVolume(context) * staerke
        if (laut <= 0f) return
        thread.execute {
            runCatching {
                val daten = daten(name) ?: return@runCatching
                val alt = tracks[name]
                val track = if (alt != null) alt.also { it.stop(); it.reloadStaticData() } else neuerTrack(daten).also { tracks[name] = it }
                track.setVolume(laut)
                track.play()
            }.onFailure { tracks.remove(name)?.let { t -> runCatching { t.release() } } }
        }
    }

    private fun neuerTrack(pcm: ShortArray): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(Klang.RATE)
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
