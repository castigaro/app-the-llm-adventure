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
 * Spielt je Ort die passende Musik und die Geräusche der Umgebung. Beides
 * mischt der [Mischer]; hier liegen der Abspiel-Thread, das Rechnen im
 * Hintergrund und ein kleiner Zwischenspeicher, damit ein wiederbetretener Ort
 * sofort klingt. Schalter und Lautstärken über [AppSettings]; die KI kann
 * eigene Melodien beisteuern.
 */
class MusicDirector(private val context: Context) {

    private val mischer = Mischer()
    @Volatile private var laeuft: Ausgabe? = null

    @Volatile private var gewuenschteMusik: String? = null
    @Volatile private var gewuenschteUmgebung: Map<Dauerklang, Float> = emptyMap()

    /**
     * Stets nur ein Stück auf einmal rechnen, mit Vorrang für das Bild. Nicht
     * THREAD_PRIORITY_BACKGROUND: Dort teilt Android so wenig Rechenzeit zu,
     * dass die Musik viele Sekunden auf sich warten ließe.
     */
    private val rechner = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4 * Process.THREAD_PRIORITY_LESS_FAVORABLE); r.run() }, "Klangrechner").apply { isDaemon = true }
    }

    /** Gerechnete Schleifen, die ältesten fallen bei [CACHE_SAMPLES] heraus. Nur auf [rechner] benutzt. */
    private val cache = LinkedHashMap<String, ShortArray>(16, 0.75f, true)

    private fun schleife(id: String, rechnen: () -> ShortArray): ShortArray {
        cache[id]?.let { return it }
        val pcm = rechnen()
        cache[id] = pcm
        val alte = cache.keys.iterator()
        while (cache.size > 1 && cache.values.sumOf { it.size } > CACHE_SAMPLES) { alte.next().let { if (it != id) alte.remove() } }
        return pcm
    }

    /**
     * Wechselt zur Melodie eines Orts. [spec] ist die manifestierte
     * KI-Melodie (oder null → eingebaute nach Orts-Id).
     */
    fun switchTo(roomId: String, spec: MelodySpec?) {
        applyVolume()
        if (!AppSettings.isMusicEnabled(context)) {
            gewuenschteMusik = null
            mischer.musik(null, null)
            return
        }
        val melodie = spec ?: Melodies.forRoom(roomId)
        // KI-Melodien tragen ihre Id nur innerhalb eines Spielstands eindeutig.
        val id = "${melodie.id}/${System.identityHashCode(melodie)}"
        gewuenschteMusik = id
        starten()
        if (mischer.musikId == id) return
        rechner.execute {
            if (gewuenschteMusik != id) return@execute // inzwischen weitergezogen
            val pcm = schleife(id) { MelodySynth.render(melodie) }
            if (gewuenschteMusik == id) mischer.musik(id, pcm)
        }
    }

    /** Stellt die Geräusche der Umgebung ein; darf bei jedem Schritt gerufen werden. */
    fun umgebung(klaenge: Map<Dauerklang, Float>) {
        val aktiv = if (AppSettings.isSfxEnabled(context)) klaenge else emptyMap()
        gewuenschteUmgebung = aktiv
        mischer.umgebungNur(aktiv.keys)
        if (aktiv.isEmpty()) return
        starten()
        aktiv.forEach { (klang, laut) ->
            mischer.umgebung(klang, laut, null)
            rechner.execute {
                val jetzt = gewuenschteUmgebung[klang] ?: return@execute
                mischer.umgebung(klang, jetzt, schleife("umgebung/$klang") { UmgebungSynth.render(klang) })
            }
        }
    }

    /** Blendet kurz aus und gibt die Tonausgabe frei. */
    fun stop() {
        gewuenschteMusik = null
        gewuenschteUmgebung = emptyMap()
        mischer.ausblenden = true
        laeuft = null
    }

    fun applyVolume() {
        mischer.musikLautstaerke = AppSettings.musicVolume(context)
        mischer.umgebungLautstaerke = AppSettings.sfxVolume(context) * UMGEBUNG_ANTEIL
    }

    /** Alles leiser drehen, solange die Sprachausgabe spricht. */
    fun duck(active: Boolean) {
        mischer.gedaempft = active
    }

    /** Endgültig aufräumen (Bildschirm wird zerstört). */
    fun release() {
        stop()
        rechner.shutdownNow()
    }

    private fun starten() {
        applyVolume()
        mischer.ausblenden = false
        if (laeuft?.isAlive == true) return
        laeuft = Ausgabe().also { it.start() }
    }

    /** Schreibt den Mischer fortlaufend in einen AudioTrack, bis er verstummt ist. */
    private inner class Ausgabe : Thread("Mischpult") {
        init { isDaemon = true }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val track = runCatching { oeffnen() }.getOrNull() ?: return
            runCatching {
                track.play()
                val block = ShortArray(BLOCK_FRAMES * 2)
                // Eine abgelöste Ausgabe endet, sobald sie ausgeblendet hat.
                while (!mischer.verstummt && (laeuft === this || mischer.ausblenden)) {
                    mischer.fuellen(block)
                    if (track.write(block, 0, block.size) < 0) break
                }
                track.stop()
            }
            runCatching { track.release() }
        }

        private fun oeffnen(): AudioTrack {
            val mindestens = AudioTrack.getMinBufferSize(Klang.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(Klang.RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(mindestens, BLOCK_FRAMES * 4 * 3))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }
    }

    private companion object {
        /** Ein Block sind knapp 100 ms — selten genug für den Akku, schnell genug zum Dämpfen. */
        const val BLOCK_FRAMES = 4096
        /** Rund 24 MB gerechnete Schleifen. */
        const val CACHE_SAMPLES = 12_000_000
        /** Die Umgebung bleibt Hintergrund, auch wenn Effekte laut gestellt sind. */
        const val UMGEBUNG_ANTEIL = 0.26f
    }
}
