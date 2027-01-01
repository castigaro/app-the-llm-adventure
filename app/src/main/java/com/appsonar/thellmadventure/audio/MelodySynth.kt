package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.MelodySpec
import com.appsonar.thellmadventure.world.Timbre
import kotlin.math.log2
import kotlin.math.roundToInt

/**
 * Turns a data-driven [MelodySpec] into a small arrangement: pads, bass and
 * accompaniment carry it, above them the melody moves through several
 * passes with changing instrumentation. Deliberately a pure function without
 * Android: the same spec yields exactly the same PCM. That way the AI can
 * "compose" new loops at runtime without having to know anything about sound.
 */
object MelodySynth {

    const val SAMPLE_RATE = SoundKit.RATE

    /** PCM is interleaved: left, right, left, … */
    const val CHANNELS = 2

    private const val TARGET_SECONDS = 40f
    private const val TARGET_LOUDNESS = 0.085f

    /** Beats of one pass – as the spec sets them, at least 8. */
    fun hits(spec: MelodySpec): Int =
        maxOf(spec.melody.sumOf { it.duration }, spec.chords.size * 2, 8).coerceAtMost(64)

    /** How often the theme plays before the loop starts over. */
    fun passes(spec: MelodySpec): Int =
        (TARGET_SECONDS * spec.tempoBpm / 60f / hits(spec)).roundToInt().coerceIn(1, 6)

    /** Renders a seamless loop as 16-bit stereo PCM. */
    fun render(spec: MelodySpec): ShortArray {
        val beat = SAMPLE_RATE * 60 / spec.tempoBpm
        val bar = hits(spec)
        val rounds = passes(spec)
        val dry = Stereo(rounds * bar * beat)
        val wet = Stereo(dry.length)

        fun mix(tone: FloatArray, at: Int, pan: Float, gain: Float, reverbShare: Float) {
            dry.add(tone, at, pan, gain * (1f - reverbShare * 0.4f))
            wet.add(tone, at, pan, gain * reverbShare)
        }

        for (round in 0 until rounds) {
            val start = round * bar * beat
            chords(spec, start, bar * beat, round, ::mix)
            bass(spec, start, bar * beat, round, ::mix)
            accompaniment(spec, start, bar, beat, round, ::mix)
            melody(spec, start, bar, beat, round, rounds, ::mix)
        }

        dry.add(SoundKit.reverb(wet, size = 0.82f, damping = 0.32f, ring = true), 0.9f)
        val loudness = dry.loudness().coerceAtLeast(1e-5f)
        return dry.pcm((TARGET_LOUDNESS / loudness).coerceAtMost(0.95f / dry.peak().coerceAtLeast(1e-5f) * 1.25f))
    }

    private fun interface Mix { fun tone(t: FloatArray, at: Int, pan: Float, gain: Float, reverb: Float) }

    /** Chord tones moved into a middle register – the specs partly jump an octave. */
    private fun register(hz: Double): Float {
        var f = hz.toFloat()
        while (f >= 370f) f /= 2f
        while (f < 185f) f *= 2f
        return f
    }

    private fun midi(hz: Float): Int = (69 + 12 * log2(hz / 440f)).roundToInt()

    private fun chords(spec: MelodySpec, start: Int, length: Int, round: Int, m: Mix) {
        if (spec.chords.isEmpty()) return
        val part = length / spec.chords.size
        val duration = part.toFloat() / SAMPLE_RATE + 1.1f
        val gain = when (spec.timbre) {
            Timbre.ORGEL -> 0.13f
            Timbre.GLOCKE -> 0.085f
            else -> 0.10f
        }
        spec.chords.forEachIndexed { c, chord ->
            chord.freqs.forEachIndexed { k, hz ->
                val f = register(hz)
                // Separate phases left and right: makes the pad wide.
                for (pan in floatArrayOf(-0.9f, 0.9f)) {
                    val tone = SoundKit.area(f * (1f + pan * 0.0011f), duration, (c * 0.31f + k * 0.17f + pan + 1f) % 1f, if (round % 2 == 1) 0.55f else 0.25f)
                    m.tone(tone, start + c * part - SAMPLE_RATE / 6, pan, gain * 0.5f, 0.55f)
                }
            }
        }
    }

    private fun bass(spec: MelodySpec, start: Int, length: Int, round: Int, m: Mix) {
        if (spec.bass.isEmpty()) return
        val part = length / spec.bass.size
        spec.bass.forEachIndexed { b, note ->
            if (note <= 0) return@forEachIndexed
            val sec = (part.toFloat() / SAMPLE_RATE).coerceIn(0.9f, 3.2f)
            m.tone(SoundKit.string(note, sec, 0.12f, note + b * 7), start + b * part, -0.05f, 0.30f, 0.14f)
            // In later passes the fifth bounces in afterwards.
            if (round % 2 == 1 && part > SAMPLE_RATE) m.tone(SoundKit.string(note + 7, sec * 0.6f, 0.10f, note + b * 11), start + b * part + part / 2, 0.05f, 0.15f, 0.14f)
        }
    }

    /** Broken chords on the beats; bell and organ leave more room. */
    private fun accompaniment(spec: MelodySpec, start: Int, bar: Int, beat: Int, round: Int, m: Mix) {
        if (spec.chords.isEmpty() || round == 0) return
        val random = SoundKit.Noise(spec.tempoBpm * 31 + round)
        val stride = when (spec.timbre) { Timbre.GLOCKE, Timbre.ORGEL -> 2; else -> 1 }
        for (s in 0 until bar step stride) {
            val chord = spec.chords[(s * spec.chords.size / bar).coerceAtMost(spec.chords.size - 1)]
            val k = intArrayOf(0, 2, 1, 2)[s / stride % 4] % chord.freqs.size
            val at = start + s * beat + (random.between(0f, 0.012f) * SAMPLE_RATE).toInt()
            val note = midi(register(chord.freqs[k]))
            m.tone(SoundKit.string(note, 1.7f, 0.42f, note + s), at, if (s % 4 < 2) 0.6f else 0.35f, 0.085f * random.between(0.8f, 1.1f), 0.35f)
            // A touch of brush on the unaccented beats
            if (spec.timbre != Timbre.ORGEL && s % 2 == 1) {
                val broom = SoundKit.decay(SoundKit.highpass(random.buffer(SoundKit.samples(0.09f)), 4200f), 0.018f)
                m.tone(broom, at, 0.2f, 0.016f, 0.3f)
            }
        }
    }

    private fun melody(spec: MelodySpec, start: Int, bar: Int, beat: Int, round: Int, rounds: Int, m: Mix) {
        // The last of many passes breathes out: only every second note, high and quiet.
        val tail = rounds >= 4 && round == rounds - 1
        val random = SoundKit.Noise(spec.tempoBpm + round * 97)
        var pos = 0
        spec.melody.forEachIndexed { i, note ->
            if (pos >= bar) return
            if (note.midi != 0 && !(tail && i % 2 == 1)) {
                val sec = note.duration * beat.toFloat() / SAMPLE_RATE
                val at = start + pos * beat + (random.between(-0.008f, 0.010f) * SAMPLE_RATE).toInt()
                val level = random.between(0.88f, 1.06f) * (if (i % 4 == 0) 1.08f else 1f)
                val seed = note.midi * 13 + i
                if (tail) {
                    m.tone(SoundKit.bell(note.midi + 12, 2.2f), at, 0.15f, 0.07f * level, 0.65f)
                } else {
                    when (spec.timbre) {
                        Timbre.ZUPF -> m.tone(SoundKit.string(note.midi, maxOf(1.4f, sec * 1.5f), 0.78f, seed), at, -0.35f, 0.27f * level, 0.32f)
                        Timbre.GLOCKE -> m.tone(SoundKit.bell(note.midi, maxOf(1.9f, sec * 1.6f)), at, -0.35f, 0.15f * level, 0.55f)
                        Timbre.ORGEL -> m.tone(SoundKit.organ(note.midi, sec * 1.06f + 0.12f), at, -0.1f, 0.13f * level, 0.50f)
                        Timbre.WEICH -> m.tone(
                            if (round % 2 == 0) SoundKit.string(note.midi, maxOf(1.6f, sec * 1.6f), 0.50f, seed) else SoundKit.flute(note.midi, sec * 1.12f + 0.08f, seed),
                            at, -0.32f, (if (round % 2 == 0) 0.25f else 0.11f) * level, 0.45f,
                        )
                    }
                    // From the third pass on, a flute plays along quietly.
                    if (round >= 2 && round % 2 == 0 && spec.timbre != Timbre.ORGEL) m.tone(SoundKit.flute(note.midi, sec * 1.1f + 0.06f, seed + 5), at, 0.45f, 0.06f * level, 0.55f)
                }
            }
            pos += note.duration
        }
    }
}
