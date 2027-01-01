package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.MelodySpec
import com.appsonar.thellmadventure.world.Timbre
import kotlin.math.log2
import kotlin.math.roundToInt

/**
 * Setzt eine datengetriebene [MelodySpec] in ein kleines Arrangement um: Flächen,
 * Bass und Begleitung tragen, darüber wandert die Melodie durch mehrere
 * Durchgänge mit wechselnder Besetzung. Bewusst eine reine Funktion ohne
 * Android: derselbe Spec ergibt exakt dasselbe PCM. So kann die KI zur Laufzeit
 * neue Schleifen „komponieren", ohne etwas über Klang wissen zu müssen.
 */
object MelodySynth {

    const val SAMPLE_RATE = Klang.RATE

    /** PCM ist verschränkt: links, rechts, links, … */
    const val KANAELE = 2

    private const val ZIEL_SEKUNDEN = 40f
    private const val ZIEL_LAUTHEIT = 0.085f

    /** Schläge eines Durchgangs — wie die Spec es vorgibt, mindestens 8. */
    fun schlaege(spec: MelodySpec): Int =
        maxOf(spec.melody.sumOf { it.dauer }, spec.chords.size * 2, 8).coerceAtMost(64)

    /** So oft läuft das Thema, bis die Schleife von vorn beginnt. */
    fun durchgaenge(spec: MelodySpec): Int =
        (ZIEL_SEKUNDEN * spec.tempoBpm / 60f / schlaege(spec)).roundToInt().coerceIn(1, 6)

    /** Rendert eine nahtlose Schleife als 16-Bit-Stereo-PCM. */
    fun render(spec: MelodySpec): ShortArray {
        val schlag = SAMPLE_RATE * 60 / spec.tempoBpm
        val takt = schlaege(spec)
        val runden = durchgaenge(spec)
        val trocken = Stereo(runden * takt * schlag)
        val nass = Stereo(trocken.laenge)

        fun mische(ton: FloatArray, ab: Int, seite: Float, staerke: Float, hallanteil: Float) {
            trocken.dazu(ton, ab, seite, staerke * (1f - hallanteil * 0.4f))
            nass.dazu(ton, ab, seite, staerke * hallanteil)
        }

        for (runde in 0 until runden) {
            val start = runde * takt * schlag
            akkorde(spec, start, takt * schlag, runde, ::mische)
            bass(spec, start, takt * schlag, runde, ::mische)
            begleitung(spec, start, takt, schlag, runde, ::mische)
            melodie(spec, start, takt, schlag, runde, runden, ::mische)
        }

        trocken.dazu(Klang.hall(nass, groesse = 0.82f, daempfung = 0.32f, ring = true), 0.9f)
        val lautheit = trocken.lautheit().coerceAtLeast(1e-5f)
        return trocken.pcm((ZIEL_LAUTHEIT / lautheit).coerceAtMost(0.95f / trocken.spitze().coerceAtLeast(1e-5f) * 1.25f))
    }

    private fun interface Mischung { fun ton(t: FloatArray, ab: Int, seite: Float, staerke: Float, hall: Float) }

    /** Akkordtöne in eine mittlere Lage geholt — die Vorgaben springen teils eine Oktave. */
    private fun lage(hz: Double): Float {
        var f = hz.toFloat()
        while (f >= 370f) f /= 2f
        while (f < 185f) f *= 2f
        return f
    }

    private fun midi(hz: Float): Int = (69 + 12 * log2(hz / 440f)).roundToInt()

    private fun akkorde(spec: MelodySpec, start: Int, laenge: Int, runde: Int, m: Mischung) {
        if (spec.chords.isEmpty()) return
        val teil = laenge / spec.chords.size
        val dauer = teil.toFloat() / SAMPLE_RATE + 1.1f
        val staerke = when (spec.timbre) {
            Timbre.ORGEL -> 0.13f
            Timbre.GLOCKE -> 0.085f
            else -> 0.10f
        }
        spec.chords.forEachIndexed { c, akkord ->
            akkord.freqs.forEachIndexed { k, hz ->
                val f = lage(hz)
                // Links und rechts eigene Phasen: macht die Fläche breit.
                for (seite in floatArrayOf(-0.9f, 0.9f)) {
                    val ton = Klang.flaeche(f * (1f + seite * 0.0011f), dauer, (c * 0.31f + k * 0.17f + seite + 1f) % 1f, if (runde % 2 == 1) 0.55f else 0.25f)
                    m.ton(ton, start + c * teil - SAMPLE_RATE / 6, seite, staerke * 0.5f, 0.55f)
                }
            }
        }
    }

    private fun bass(spec: MelodySpec, start: Int, laenge: Int, runde: Int, m: Mischung) {
        if (spec.bass.isEmpty()) return
        val teil = laenge / spec.bass.size
        spec.bass.forEachIndexed { b, note ->
            if (note <= 0) return@forEachIndexed
            val sek = (teil.toFloat() / SAMPLE_RATE).coerceIn(0.9f, 3.2f)
            m.ton(Klang.saite(note, sek, 0.12f, note + b * 7), start + b * teil, -0.05f, 0.30f, 0.14f)
            // In späteren Durchgängen federt die Quinte nach.
            if (runde % 2 == 1 && teil > SAMPLE_RATE) m.ton(Klang.saite(note + 7, sek * 0.6f, 0.10f, note + b * 11), start + b * teil + teil / 2, 0.05f, 0.15f, 0.14f)
        }
    }

    /** Gebrochene Akkorde auf den Schlägen; Glocke und Orgel lassen mehr Luft. */
    private fun begleitung(spec: MelodySpec, start: Int, takt: Int, schlag: Int, runde: Int, m: Mischung) {
        if (spec.chords.isEmpty() || runde == 0) return
        val zufall = Klang.Rauschen(spec.tempoBpm * 31 + runde)
        val schritt = when (spec.timbre) { Timbre.GLOCKE, Timbre.ORGEL -> 2; else -> 1 }
        for (s in 0 until takt step schritt) {
            val akkord = spec.chords[(s * spec.chords.size / takt).coerceAtMost(spec.chords.size - 1)]
            val k = intArrayOf(0, 2, 1, 2)[s / schritt % 4] % akkord.freqs.size
            val ab = start + s * schlag + (zufall.zwischen(0f, 0.012f) * SAMPLE_RATE).toInt()
            val note = midi(lage(akkord.freqs[k]))
            m.ton(Klang.saite(note, 1.7f, 0.42f, note + s), ab, if (s % 4 < 2) 0.6f else 0.35f, 0.085f * zufall.zwischen(0.8f, 1.1f), 0.35f)
            // Ein Hauch von Besen auf den unbetonten Schlägen
            if (spec.timbre != Timbre.ORGEL && s % 2 == 1) {
                val besen = Klang.abklingen(Klang.hochpass(zufall.puffer(Klang.samples(0.09f)), 4200f), 0.018f)
                m.ton(besen, ab, 0.2f, 0.016f, 0.3f)
            }
        }
    }

    private fun melodie(spec: MelodySpec, start: Int, takt: Int, schlag: Int, runde: Int, runden: Int, m: Mischung) {
        // Der letzte von vielen Durchgängen atmet aus: nur jede zweite Note, hoch und leise.
        val ausklang = runden >= 4 && runde == runden - 1
        val zufall = Klang.Rauschen(spec.tempoBpm + runde * 97)
        var pos = 0
        spec.melody.forEachIndexed { i, note ->
            if (pos >= takt) return
            if (note.midi != 0 && !(ausklang && i % 2 == 1)) {
                val sek = note.dauer * schlag.toFloat() / SAMPLE_RATE
                val ab = start + pos * schlag + (zufall.zwischen(-0.008f, 0.010f) * SAMPLE_RATE).toInt()
                val laut = zufall.zwischen(0.88f, 1.06f) * (if (i % 4 == 0) 1.08f else 1f)
                val saat = note.midi * 13 + i
                if (ausklang) {
                    m.ton(Klang.glocke(note.midi + 12, 2.2f), ab, 0.15f, 0.07f * laut, 0.65f)
                } else {
                    when (spec.timbre) {
                        Timbre.ZUPF -> m.ton(Klang.saite(note.midi, maxOf(1.4f, sek * 1.5f), 0.78f, saat), ab, -0.35f, 0.27f * laut, 0.32f)
                        Timbre.GLOCKE -> m.ton(Klang.glocke(note.midi, maxOf(1.9f, sek * 1.6f)), ab, -0.35f, 0.15f * laut, 0.55f)
                        Timbre.ORGEL -> m.ton(Klang.orgel(note.midi, sek * 1.06f + 0.12f), ab, -0.1f, 0.13f * laut, 0.50f)
                        Timbre.WEICH -> m.ton(
                            if (runde % 2 == 0) Klang.saite(note.midi, maxOf(1.6f, sek * 1.6f), 0.50f, saat) else Klang.floete(note.midi, sek * 1.12f + 0.08f, saat),
                            ab, -0.32f, (if (runde % 2 == 0) 0.25f else 0.11f) * laut, 0.45f,
                        )
                    }
                    // Ab dem dritten Durchgang spielt eine Flöte leise mit.
                    if (runde >= 2 && runde % 2 == 0 && spec.timbre != Timbre.ORGEL) m.ton(Klang.floete(note.midi, sek * 1.1f + 0.06f, saat + 5), ab, 0.45f, 0.06f * laut, 0.55f)
                }
            }
            pos += note.dauer
        }
    }
}
