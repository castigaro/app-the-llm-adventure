package com.appsonar.thellmadventure.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Two channels as floating-point buffers before they become 16-bit PCM. */
class Stereo(val length: Int) {

    val left = FloatArray(length)
    val right = FloatArray(length)

    /**
     * Mixes in [source] from sample [at] on. [pan] ranges from -1 (left) to
     * 1 (right). What overhangs at the end continues at the start ([ring]) (so
     * a loop stays seamless even with a long tail) or is dropped.
     */
    fun add(source: FloatArray, at: Int, pan: Float, gain: Float, ring: Boolean = true) {
        val w = (pan + 1f) * PI.toFloat() / 4f
        val gl = cos(w) * gain
        val gr = sin(w) * gain
        var i = ((at % length) + length) % length
        for (value in source) {
            if (i >= length) { if (ring) i = 0 else return }
            left[i] += value * gl
            right[i] += value * gr
            i++
        }
    }

    fun add(other: Stereo, gain: Float) {
        for (i in 0 until length) {
            left[i] += other.left[i] * gain
            right[i] += other.right[i] * gain
        }
    }

    /** Mean loudness of both channels (root mean square). */
    fun loudness(): Float {
        var s = 0.0
        for (i in 0 until length) s += left[i] * left[i] + right[i] * right[i]
        return sqrt(s / (2.0 * length.coerceAtLeast(1))).toFloat()
    }

    fun peak(): Float {
        var s = 0f
        for (i in 0 until length) s = maxOf(s, abs(left[i]), abs(right[i]))
        return s
    }

    /** Interleaved 16-bit PCM (left, right, …); peaks are soft-clipped. */
    fun pcm(gain: Float): ShortArray {
        val out = ShortArray(length * 2)
        for (i in 0 until length) {
            out[i * 2] = (soft(left[i] * gain) * 32767f).toInt().toShort()
            out[i * 2 + 1] = (soft(right[i] * gain) * 32767f).toInt().toShort()
        }
        return out
    }

    private fun soft(x: Float): Float = when {
        x > 0.7f -> 0.7f + 0.29f * (1f - exp(-(x - 0.7f) / 0.29f))
        x < -0.7f -> -0.7f - 0.29f * (1f - exp((x + 0.7f) / 0.29f))
        else -> x
    }
}

/**
 * The instrument kit: strings, flute, bells, pads, filters, reverb. All of it
 * pure computation without Android and without real randomness – the same input
 * yields exactly the same PCM, testable as a fast JVM test.
 */
object SoundKit {

    const val RATE = 44100

    /** Small, repeatable noise generator; values in -1..1. */
    class Noise(seed: Int) {
        private var z = seed * 747796405 + 1
        fun value(): Float {
            z = z * 1664525 + 1013904223
            return z / 2147483648f
        }
        /** Random value in [from]..[upTo]. */
        fun between(from: Float, upTo: Float): Float = from + (upTo - from) * (value() + 1f) / 2f
        fun buffer(n: Int) = FloatArray(n) { value() }
    }

    fun frequency(midi: Int): Float = 440f * 2f.pow((midi - 69) / 12f)
    fun samples(seconds: Float): Int = (seconds * RATE).toInt().coerceAtLeast(1)

    // Sine table: many times faster than sin() on the phone.
    private const val TABLE_SIZE = 4096
    private val sine = FloatArray(TABLE_SIZE + 1) { sin(2.0 * PI * it / TABLE_SIZE).toFloat() }

    /** Sine of a phase in turns (1 = one full cycle, ≥ 0). */
    fun sin1(phase: Float): Float {
        val p = (phase - phase.toInt()) * TABLE_SIZE
        val i = p.toInt()
        return sine[i] + (sine[i + 1] - sine[i]) * (p - i)
    }

    // ---- Filters (work in the buffer passed in) -----------------------------------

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

    fun lowpass(x: FloatArray, hz: Float, q: Float = 0.707f): FloatArray {
        val w = 2.0 * PI * min(hz, RATE * 0.45f) / RATE
        val a = sin(w) / (2.0 * q)
        val k = cos(w)
        return biquad(x, (1 - k) / 2, 1 - k, (1 - k) / 2, 1 + a, -2 * k, 1 - a)
    }

    fun highpass(x: FloatArray, hz: Float): FloatArray {
        val w = 2.0 * PI * hz / RATE
        val a = sin(w) / 1.414
        val k = cos(w)
        return biquad(x, (1 + k) / 2, -(1 + k), (1 + k) / 2, 1 + a, -2 * k, 1 - a)
    }

    fun bandpass(x: FloatArray, hz: Float, q: Float): FloatArray {
        val w = 2.0 * PI * min(hz, RATE * 0.45f) / RATE
        val a = sin(w) / (2.0 * q)
        return biquad(x, a, 0.0, -a, 1 + a, -2 * cos(w), 1 - a)
    }

    // ---- Instruments ---------------------------------------------------------------

    /** Plucked string (Karplus-Strong). [bright] in 0..1 controls the attack. */
    fun string(midi: Int, seconds: Float, bright: Float, seed: Int): FloatArray {
        val n = samples(seconds)
        // The damping below itself delays by 0.48 samples – without subtracting it the string would sound too low.
        val period = RATE / frequency(midi) - 0.48f
        val p = period.toInt()
        val rest = period - p
        val draw = lowpass(Noise(seed).buffer(p * 3), 1400f + 5600f * bright)
        val line = FloatArray(p + 2) { draw[(it + p) % draw.size] }
        val out = FloatArray(n)
        var i = 0
        var old = 0f
        val sustain = 0.9985f - 0.0012f * bright
        for (k in 0 until n) {
            // Interpolated value for clean tuning, averaging as damping of the highs
            val a = line[i]
            val b = line[(i + 1) % (p + 1)]
            val s = a + (b - a) * (1f - rest)
            val y = (s * 0.52f + old * 0.48f) * sustain
            old = s
            line[i] = y
            out[k] = s
            i = (i + 1) % (p + 1)
        }
        envelope(out, 0.0016f, 0.06f)
        return normalize(out)
    }

    /** Soft flute with a gentle breath and late vibrato. */
    fun flute(midi: Int, seconds: Float, seed: Int): FloatArray {
        val n = samples(seconds)
        val out = FloatArray(n)
        val breath = bandpass(Noise(seed).buffer(n), 2200f, 0.8f)
        val phaseStep = frequency(midi) / RATE
        var ph = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            val vib = 1f + 0.0042f * sin1(t * 5.2f) * min(1f, t / 0.45f)
            ph += phaseStep * vib
            if (ph >= 1f) ph -= 1f
            val on = min(1f, t / 0.07f)
            out[i] = (sin1(ph) + 0.24f * on * sin1(ph * 2f) + 0.08f * sin1(ph * 3f) + 0.10f * breath[i]) * 0.8f
        }
        envelope(out, 0.065f, min(0.22f, seconds * 0.4f))
        return out
    }

    /** Bell or glockenspiel with inharmonic overtones. */
    fun bell(midi: Int, seconds: Float): FloatArray {
        val n = samples(seconds)
        val out = FloatArray(n)
        val f = frequency(midi) / RATE
        val parts = floatArrayOf(1f, 1f, 2.6f, 2.01f, 0.48f, 4.2f, 2.98f, 0.26f, 6f, 5.41f, 0.13f, 11f)
        for (k in parts.indices step 3) {
            if (f * parts[k] > 0.45f) continue
            var level = parts[k + 1]
            val falloff = exp(-parts[k + 2] / RATE / (seconds / 1.6f))
            for (i in 0 until n) {
                out[i] += level * sin1(f * parts[k] * i % 1f)
                level *= falloff
            }
        }
        envelope(out, 0.002f, 0.08f)
        return normalize(out)
    }

    /** Small organ: five stops, slightly detuned against each other. */
    fun organ(midi: Int, seconds: Float): FloatArray {
        val n = samples(seconds)
        val out = FloatArray(n)
        val f = frequency(midi) / RATE
        val register = floatArrayOf(0.5f, 0.35f, 1f, 1f, 2.003f, 0.42f, 3.01f, 0.16f, 4.006f, 0.10f)
        for (k in register.indices step 2) for (i in 0 until n) out[i] += register[k + 1] * sin1(f * register[k] * i % 1f)
        envelope(out, 0.05f, min(0.3f, seconds * 0.4f))
        return normalize(out)
    }

    /** Sustained pad of three detuned sawtooth waves behind a lowpass. */
    fun area(hz: Float, seconds: Float, phase: Float, gloss: Float): FloatArray {
        val n = samples(seconds)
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
        lowpass(out, 720f + 1300f * gloss)
        lowpass(out, 1300f + 2000f * gloss)
        envelope(out, min(1.1f, seconds * 0.35f), min(1.3f, seconds * 0.45f))
        return normalize(out)
    }

    /** Fade-in and fade-out with soft (sinusoidal) edges. */
    fun envelope(x: FloatArray, inSeconds: Float, outSeconds: Float): FloatArray {
        val on = samples(inSeconds).coerceAtMost(x.size)
        val at = samples(outSeconds).coerceAtMost(x.size)
        for (i in 0 until on) x[i] *= sin1(i.toFloat() / on * 0.25f)
        for (i in 0 until at) x[x.size - 1 - i] *= sin1(i.toFloat() / at * 0.25f)
        return x
    }

    /** Exponential decay with time constant [seconds]. */
    fun decay(x: FloatArray, seconds: Float): FloatArray {
        val d = exp(-1f / (seconds * RATE))
        var g = 1f
        for (i in x.indices) { x[i] *= g; g *= d }
        return x
    }

    /** Brings the peak to 1 – this makes instruments comparably loud. */
    fun normalize(x: FloatArray): FloatArray {
        var s = 1e-6f
        for (v in x) s = maxOf(s, abs(v))
        for (i in x.indices) x[i] /= s
        return x
    }

    // ---- Room sound ------------------------------------------------------------------

    private val COMB = intArrayOf(1557, 1617, 1491, 1422, 1277, 1356)
    private val ALLPASS = intArrayOf(556, 441, 341)

    /**
     * Reverb (Schroeder/Freeverb). For a loop ([ring]) the signal runs once
     * silently ahead, so that the reverb of the end already sounds at the start.
     */
    fun reverb(source: Stereo, size: Float, damping: Float, ring: Boolean): Stereo {
        val out = Stereo(source.length)
        for (channel in 0..1) {
            val input = if (channel == 0) source.left else source.right
            val output = if (channel == 0) out.left else out.right
            val offset = channel * 23
            val comb = Array(COMB.size) { FloatArray(COMB[it] + offset) }
            val kPos = IntArray(COMB.size)
            val kDamp = FloatArray(COMB.size)
            val ap = Array(ALLPASS.size) { FloatArray(ALLPASS[it] + offset) }
            val aPos = IntArray(ALLPASS.size)
            for (round in (if (ring) 0 else 1)..1) {
                // The pre-run only needs as long as the reverb takes to die away.
                val from = if (round == 0) maxOf(0, input.size - RATE * 3) else 0
                for (i in from until input.size) {
                    val e = input[i] * 0.06f
                    var s = 0f
                    for (k in COMB.indices) {
                        val buffer = comb[k]
                        val v = buffer[kPos[k]]
                        kDamp[k] = v * (1f - damping) + kDamp[k] * damping
                        buffer[kPos[k]] = e + kDamp[k] * size
                        if (++kPos[k] == buffer.size) kPos[k] = 0
                        s += v
                    }
                    for (k in ALLPASS.indices) {
                        val buffer = ap[k]
                        val v = buffer[aPos[k]]
                        buffer[aPos[k]] = s + v * 0.5f
                        s = v - s * 0.5f
                        if (++aPos[k] == buffer.size) aPos[k] = 0
                    }
                    if (round == 1) output[i] = s
                }
            }
        }
        return out
    }
}
