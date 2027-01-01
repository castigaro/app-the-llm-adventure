package com.appsonar.thellmadventure.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Zwei Kanäle als Gleitkommapuffer, bevor daraus 16-Bit-PCM wird. */
class Stereo(val laenge: Int) {

    val links = FloatArray(laenge)
    val rechts = FloatArray(laenge)

    /**
     * Mischt [quelle] ab Sample [ab] hinzu. [seite] reicht von -1 (links) bis
     * 1 (rechts). Was hinten übersteht, läuft vorn weiter ([ring]) — so bleibt
     * eine Schleife auch mit langem Ausklang nahtlos — oder fällt weg.
     */
    fun dazu(quelle: FloatArray, ab: Int, seite: Float, staerke: Float, ring: Boolean = true) {
        val w = (seite + 1f) * PI.toFloat() / 4f
        val gl = cos(w) * staerke
        val gr = sin(w) * staerke
        var i = ((ab % laenge) + laenge) % laenge
        for (wert in quelle) {
            if (i >= laenge) { if (ring) i = 0 else return }
            links[i] += wert * gl
            rechts[i] += wert * gr
            i++
        }
    }

    fun dazu(andere: Stereo, staerke: Float) {
        for (i in 0 until laenge) {
            links[i] += andere.links[i] * staerke
            rechts[i] += andere.rechts[i] * staerke
        }
    }

    /** Mittlere Lautheit beider Kanäle (quadratisches Mittel). */
    fun lautheit(): Float {
        var s = 0.0
        for (i in 0 until laenge) s += links[i] * links[i] + rechts[i] * rechts[i]
        return sqrt(s / (2.0 * laenge.coerceAtLeast(1))).toFloat()
    }

    fun spitze(): Float {
        var s = 0f
        for (i in 0 until laenge) s = maxOf(s, abs(links[i]), abs(rechts[i]))
        return s
    }

    /** Verschränktes 16-Bit-PCM (links, rechts, …); Spitzen werden weich gekappt. */
    fun pcm(staerke: Float): ShortArray {
        val out = ShortArray(laenge * 2)
        for (i in 0 until laenge) {
            out[i * 2] = (weich(links[i] * staerke) * 32767f).toInt().toShort()
            out[i * 2 + 1] = (weich(rechts[i] * staerke) * 32767f).toInt().toShort()
        }
        return out
    }

    private fun weich(x: Float): Float = when {
        x > 0.7f -> 0.7f + 0.29f * (1f - exp(-(x - 0.7f) / 0.29f))
        x < -0.7f -> -0.7f - 0.29f * (1f - exp((x + 0.7f) / 0.29f))
        else -> x
    }
}

/**
 * Der Instrumentenkasten: Saiten, Flöte, Glocken, Flächen, Filter, Hall. Alles
 * reine Rechnung ohne Android und ohne echten Zufall — dieselbe Eingabe ergibt
 * exakt dasselbe PCM, prüfbar als schneller JVM-Test.
 */
object Klang {

    const val RATE = 44100

    /** Kleiner, wiederholbarer Rauschgenerator; Werte in -1..1. */
    class Rauschen(saat: Int) {
        private var z = saat * 747796405 + 1
        fun wert(): Float {
            z = z * 1664525 + 1013904223
            return z / 2147483648f
        }
        /** Zufallswert in [von]..[bis]. */
        fun zwischen(von: Float, bis: Float): Float = von + (bis - von) * (wert() + 1f) / 2f
        fun puffer(n: Int) = FloatArray(n) { wert() }
    }

    fun frequenz(midi: Int): Float = 440f * 2f.pow((midi - 69) / 12f)
    fun samples(sekunden: Float): Int = (sekunden * RATE).toInt().coerceAtLeast(1)

    // Sinustabelle: auf dem Handy um ein Vielfaches schneller als sin().
    private const val TAFEL = 4096
    private val sinus = FloatArray(TAFEL + 1) { sin(2.0 * PI * it / TAFEL).toFloat() }

    /** Sinus einer Phase in Umdrehungen (1 = eine volle Schwingung, ≥ 0). */
    fun sin1(phase: Float): Float {
        val p = (phase - phase.toInt()) * TAFEL
        val i = p.toInt()
        return sinus[i] + (sinus[i + 1] - sinus[i]) * (p - i)
    }

    // ---- Filter (arbeiten im übergebenen Puffer) ----------------------------------

    private fun biquad(x: FloatArray, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double): FloatArray {
        val c0 = (b0 / a0).toFloat(); val c1 = (b1 / a0).toFloat(); val c2 = (b2 / a0).toFloat()
        val d1 = (a1 / a0).toFloat(); val d2 = (a2 / a0).toFloat()
        var z1 = 0f
        var z2 = 0f
        for (i in x.indices) {
            val e = x[i]
            val y = c0 * e + z1
            z1 = c1 * e - d1 * y + z2
            z2 = c2 * e - d2 * y
            x[i] = y
        }
        return x
    }

    fun tiefpass(x: FloatArray, hz: Float, guete: Float = 0.707f): FloatArray {
        val w = 2.0 * PI * min(hz, RATE * 0.45f) / RATE
        val a = sin(w) / (2.0 * guete)
        val k = cos(w)
        return biquad(x, (1 - k) / 2, 1 - k, (1 - k) / 2, 1 + a, -2 * k, 1 - a)
    }

    fun hochpass(x: FloatArray, hz: Float): FloatArray {
        val w = 2.0 * PI * hz / RATE
        val a = sin(w) / 1.414
        val k = cos(w)
        return biquad(x, (1 + k) / 2, -(1 + k), (1 + k) / 2, 1 + a, -2 * k, 1 - a)
    }

    fun bandpass(x: FloatArray, hz: Float, guete: Float): FloatArray {
        val w = 2.0 * PI * min(hz, RATE * 0.45f) / RATE
        val a = sin(w) / (2.0 * guete)
        return biquad(x, a, 0.0, -a, 1 + a, -2 * cos(w), 1 - a)
    }

    // ---- Instrumente ---------------------------------------------------------------

    /** Gezupfte Saite (Karplus-Strong). [hell] in 0..1 steuert den Anschlag. */
    fun saite(midi: Int, sekunden: Float, hell: Float, saat: Int): FloatArray {
        val n = samples(sekunden)
        // Die Dämpfung unten verzögert selbst um 0,48 Samples — ohne Abzug klänge die Saite zu tief.
        val periode = RATE / frequenz(midi) - 0.48f
        val p = periode.toInt()
        val rest = periode - p
        val zug = tiefpass(Rauschen(saat).puffer(p * 3), 1400f + 5600f * hell)
        val linie = FloatArray(p + 2) { zug[(it + p) % zug.size] }
        val out = FloatArray(n)
        var i = 0
        var alt = 0f
        val halten = 0.9985f - 0.0012f * hell
        for (k in 0 until n) {
            // Zwischenwert für saubere Stimmung, Mittelung als Dämpfung der Höhen
            val a = linie[i]
            val b = linie[(i + 1) % (p + 1)]
            val s = a + (b - a) * (1f - rest)
            val y = (s * 0.52f + alt * 0.48f) * halten
            alt = s
            linie[i] = y
            out[k] = s
            i = (i + 1) % (p + 1)
        }
        huelle(out, 0.0016f, 0.06f)
        return gleichlaut(out)
    }

    /** Weiche Flöte mit zartem Atem und spätem Vibrato. */
    fun floete(midi: Int, sekunden: Float, saat: Int): FloatArray {
        val n = samples(sekunden)
        val out = FloatArray(n)
        val atem = bandpass(Rauschen(saat).puffer(n), 2200f, 0.8f)
        val schritt = frequenz(midi) / RATE
        var ph = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            val vib = 1f + 0.0042f * sin1(t * 5.2f) * min(1f, t / 0.45f)
            ph += schritt * vib
            if (ph >= 1f) ph -= 1f
            val an = min(1f, t / 0.07f)
            out[i] = (sin1(ph) + 0.24f * an * sin1(ph * 2f) + 0.08f * sin1(ph * 3f) + 0.10f * atem[i]) * 0.8f
        }
        huelle(out, 0.065f, min(0.22f, sekunden * 0.4f))
        return out
    }

    /** Glocke bzw. Glockenspiel mit unharmonischen Obertönen. */
    fun glocke(midi: Int, sekunden: Float): FloatArray {
        val n = samples(sekunden)
        val out = FloatArray(n)
        val f = frequenz(midi) / RATE
        val teile = floatArrayOf(1f, 1f, 2.6f, 2.01f, 0.48f, 4.2f, 2.98f, 0.26f, 6f, 5.41f, 0.13f, 11f)
        for (k in teile.indices step 3) {
            if (f * teile[k] > 0.45f) continue
            var laut = teile[k + 1]
            val abfall = exp(-teile[k + 2] / RATE / (sekunden / 1.6f))
            for (i in 0 until n) {
                out[i] += laut * sin1(f * teile[k] * i % 1f)
                laut *= abfall
            }
        }
        huelle(out, 0.002f, 0.08f)
        return gleichlaut(out)
    }

    /** Kleine Orgel: fünf Register, leicht gegeneinander verstimmt. */
    fun orgel(midi: Int, sekunden: Float): FloatArray {
        val n = samples(sekunden)
        val out = FloatArray(n)
        val f = frequenz(midi) / RATE
        val register = floatArrayOf(0.5f, 0.35f, 1f, 1f, 2.003f, 0.42f, 3.01f, 0.16f, 4.006f, 0.10f)
        for (k in register.indices step 2) for (i in 0 until n) out[i] += register[k + 1] * sin1(f * register[k] * i % 1f)
        huelle(out, 0.05f, min(0.3f, sekunden * 0.4f))
        return gleichlaut(out)
    }

    /** Getragene Fläche aus drei verstimmten Sägezähnen hinter einem Tiefpass. */
    fun flaeche(hz: Float, sekunden: Float, phase: Float, glanz: Float): FloatArray {
        val n = samples(sekunden)
        val out = FloatArray(n)
        for ((k, v) in floatArrayOf(-0.0042f, 0.0006f, 0.0047f).withIndex()) {
            var p = (phase + k * 0.37f) % 1f
            val d = hz * (1f + v) / RATE
            for (i in 0 until n) {
                out[i] += p * 2f - 1f
                p += d
                if (p >= 1f) p -= 1f
            }
        }
        tiefpass(out, 720f + 1300f * glanz)
        tiefpass(out, 1300f + 2000f * glanz)
        huelle(out, min(1.1f, sekunden * 0.35f), min(1.3f, sekunden * 0.45f))
        return gleichlaut(out)
    }

    /** Ein- und Ausschwingen mit weichen (sinusförmigen) Flanken. */
    fun huelle(x: FloatArray, anSekunden: Float, abSekunden: Float): FloatArray {
        val an = samples(anSekunden).coerceAtMost(x.size)
        val ab = samples(abSekunden).coerceAtMost(x.size)
        for (i in 0 until an) x[i] *= sin1(i.toFloat() / an * 0.25f)
        for (i in 0 until ab) x[x.size - 1 - i] *= sin1(i.toFloat() / ab * 0.25f)
        return x
    }

    /** Exponentielles Abklingen mit Zeitkonstante [sekunden]. */
    fun abklingen(x: FloatArray, sekunden: Float): FloatArray {
        val d = exp(-1f / (sekunden * RATE))
        var g = 1f
        for (i in x.indices) { x[i] *= g; g *= d }
        return x
    }

    /** Bringt die Spitze auf 1 — Instrumente sind damit vergleichbar laut. */
    fun gleichlaut(x: FloatArray): FloatArray {
        var s = 1e-6f
        for (v in x) s = maxOf(s, abs(v))
        for (i in x.indices) x[i] /= s
        return x
    }

    // ---- Raumklang -------------------------------------------------------------------

    private val KAMM = intArrayOf(1557, 1617, 1491, 1422, 1277, 1356)
    private val ALLPASS = intArrayOf(556, 441, 341)

    /**
     * Nachhall (Schroeder/Freeverb). Bei einer Schleife ([ring]) läuft das
     * Signal einmal leer vorweg, damit der Hall vom Ende schon am Anfang klingt.
     */
    fun hall(quelle: Stereo, groesse: Float, daempfung: Float, ring: Boolean): Stereo {
        val out = Stereo(quelle.laenge)
        for (kanal in 0..1) {
            val ein = if (kanal == 0) quelle.links else quelle.rechts
            val aus = if (kanal == 0) out.links else out.rechts
            val versatz = kanal * 23
            val kamm = Array(KAMM.size) { FloatArray(KAMM[it] + versatz) }
            val kPos = IntArray(KAMM.size)
            val kDumpf = FloatArray(KAMM.size)
            val ap = Array(ALLPASS.size) { FloatArray(ALLPASS[it] + versatz) }
            val aPos = IntArray(ALLPASS.size)
            for (runde in (if (ring) 0 else 1)..1) {
                // Der Vorlauf braucht nur so viel, wie der Hall ausklingt.
                val von = if (runde == 0) maxOf(0, ein.size - RATE * 3) else 0
                for (i in von until ein.size) {
                    val e = ein[i] * 0.06f
                    var s = 0f
                    for (k in KAMM.indices) {
                        val puffer = kamm[k]
                        val v = puffer[kPos[k]]
                        kDumpf[k] = v * (1f - daempfung) + kDumpf[k] * daempfung
                        puffer[kPos[k]] = e + kDumpf[k] * groesse
                        if (++kPos[k] == puffer.size) kPos[k] = 0
                        s += v
                    }
                    for (k in ALLPASS.indices) {
                        val puffer = ap[k]
                        val v = puffer[aPos[k]]
                        puffer[aPos[k]] = s + v * 0.5f
                        s = v - s * 0.5f
                        if (++aPos[k] == puffer.size) aPos[k] = 0
                    }
                    if (runde == 1) aus[i] = s
                }
            }
        }
        return out
    }
}
