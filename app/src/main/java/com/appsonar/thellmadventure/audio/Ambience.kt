package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Terrain
import kotlin.math.hypot

/** Continuous sounds that make a place feel alive. */
enum class AmbientSound { FIRE, WATER, WIND, BIRDS, CRICKETS, MACHINES, DRIPS, CLOCK, BUBBLING }

/** Which ambient sounds play at a place and how loud (0..1) – pure rules, easy to test. */
object Ambience {

    /** Volume of a source at a distance of [d] tiles: clear up close, barely audible after ~8 tiles. */
    private fun proximity(d: Float): Float = 1f / (1f + (d / 2.6f) * (d / 2.6f))

    private fun MutableMap<AmbientSound, Float>.minimum(k: AmbientSound, level: Float) {
        if (level > (this[k] ?: 0f)) this[k] = level.coerceIn(0f, 1f)
    }

    fun inRoom(room: Room, tx: Int, ty: Int): Map<AmbientSound, Float> {
        val m = mutableMapOf<AmbientSound, Float>()
        when (room.palette) {
            Palette.STAHL -> m[AmbientSound.MACHINES] = 0.5f
            Palette.MOOS, Palette.NACHT -> m[AmbientSound.DRIPS] = 0.55f
            Palette.EIS -> m[AmbientSound.WIND] = 0.35f
            else -> Unit
        }
        for (p in room.props) {
            val n = proximity(hypot((p.tx - tx).toFloat(), (p.ty - ty).toFloat()))
            val on = p.states["an"] == true
            when (p.type) {
                PropType.KAMIN -> if (on) m.minimum(AmbientSound.FIRE, n)
                PropType.OFEN -> if (on) m.minimum(AmbientSound.FIRE, n * 0.6f)
                PropType.KESSEL -> { m.minimum(AmbientSound.BUBBLING, n * 0.8f); if (on) m.minimum(AmbientSound.FIRE, n * 0.5f) }
                PropType.BRUNNEN -> m.minimum(AmbientSound.WATER, n * 0.5f)
                PropType.UHR -> m.minimum(AmbientSound.CLOCK, n)
                PropType.TERMINAL, PropType.KONSOLE -> if (on) m.minimum(AmbientSound.MACHINES, n * 0.7f)
                else -> Unit
            }
        }
        return m
    }

    fun outdoors(map: OutdoorMap, tx: Int, ty: Int): Map<AmbientSound, Float> {
        val m = mutableMapOf<AmbientSound, Float>()
        when (map.parcelForTile(tx, ty)?.palette ?: Palette.MOOS) {
            Palette.MOOS, Palette.ROST, Palette.KORALLE -> { m[AmbientSound.BIRDS] = 0.75f; m[AmbientSound.WIND] = 0.30f }
            Palette.SAND -> { m[AmbientSound.BIRDS] = 0.35f; m[AmbientSound.WIND] = 0.50f }
            Palette.NACHT, Palette.PURPUR -> { m[AmbientSound.CRICKETS] = 0.65f; m[AmbientSound.WIND] = 0.28f }
            Palette.EIS -> m[AmbientSound.WIND] = 0.95f
            Palette.STAHL -> { m[AmbientSound.WIND] = 0.55f; m[AmbientSound.MACHINES] = 0.25f }
        }
        for (dy in -HEARING_RANGE..HEARING_RANGE) for (dx in -HEARING_RANGE..HEARING_RANGE) {
            if (map.terrainAt(tx + dx, ty + dy) == Terrain.WASSER) m.minimum(AmbientSound.WATER, proximity(hypot(dx.toFloat(), dy.toFloat())))
        }
        map.parcelForTile(tx, ty)?.props?.forEach { p ->
            val n = proximity(hypot((p.tx - tx).toFloat(), (p.ty - ty).toFloat()))
            when (p.type) {
                PropType.BRUNNEN -> m.minimum(AmbientSound.WATER, n * 0.5f)
                PropType.KAMIN, PropType.OFEN -> if (p.states["an"] == true) m.minimum(AmbientSound.FIRE, n * 0.8f)
                PropType.KESSEL -> m.minimum(AmbientSound.BUBBLING, n * 0.7f)
                else -> Unit
            }
        }
        return m
    }

    private const val HEARING_RANGE = 7
}

/** Renders the ambient sounds as seamless stereo loops, all at roughly the same loudness. */
object AmbienceSynth {

    private const val SECONDS = 12f
    private const val TARGET_LOUDNESS = 0.05f

    fun render(sound: AmbientSound): ShortArray {
        val s = Stereo(SoundKit.samples(SECONDS))
        val z = SoundKit.Noise(sound.ordinal * 7919 + 17)
        when (sound) {
            AmbientSound.FIRE -> fire(s, z)
            AmbientSound.WATER -> water(s, z)
            AmbientSound.WIND -> wind(s, z)
            AmbientSound.BIRDS -> birds(s, z)
            AmbientSound.CRICKETS -> crickets(s, z)
            AmbientSound.MACHINES -> machines(s)
            AmbientSound.DRIPS -> drips(s, z)
            AmbientSound.CLOCK -> clock(s, z)
            AmbientSound.BUBBLING -> bubbling(s, z)
        }
        // Ticking and dripping are almost pure peak – the peak limits then, not the loudness.
        return s.pcm(minOf(TARGET_LOUDNESS / s.loudness().coerceAtLeast(1e-5f), 0.45f / s.peak().coerceAtLeast(1e-5f)))
    }

    /**
     * Filtered noise whose volume breathes slowly. Start and end are
     * crossfaded, otherwise the loop clicks.
     */
    private fun carpet(s: Stereo, z: SoundKit.Noise, gain: Float, breath: Float, waves: Int, filter: (FloatArray) -> FloatArray) {
        val n = s.length
        val seam = SoundKit.samples(1f)
        for (pan in floatArrayOf(-0.8f, 0.8f)) {
            val raw = filter(z.buffer(n + seam))
            val x = FloatArray(n) { i ->
                if (i < seam) { val t = i.toFloat() / seam; raw[i] * SoundKit.sin1(t * 0.25f) + raw[n + i] * SoundKit.sin1(0.25f + t * 0.25f) } else raw[i]
            }
            val phase = z.between(0f, 1f)
            for (i in 0 until n) {
                val t = i.toFloat() / n
                val a = 0.5f + 0.28f * SoundKit.sin1(t * waves + phase) + 0.22f * SoundKit.sin1(t * (waves * 2 + 1) + phase * 2f)
                x[i] *= (1f - breath) + breath * a
            }
            s.add(x, 0, pan, gain)
        }
    }

    private fun fire(s: Stereo, z: SoundKit.Noise) {
        // Small speakers reproduce hardly anything below 200 Hz – the roar of the fire sits above that.
        carpet(s, z, 0.9f, 0.5f, 5) { SoundKit.bandpass(it, 330f, 0.7f) }
        repeat(110) {
            // Crackling: tiny, sharp bursts, now and then a loud snap
            val level = if (it % 13 == 0) z.between(0.5f, 0.9f) else z.between(0.06f, 0.35f)
            val n = SoundKit.samples(z.between(0.006f, 0.03f))
            val x = SoundKit.decay(SoundKit.bandpass(z.buffer(n), z.between(1400f, 5200f), 1.2f), n * 0.22f / SoundKit.RATE)
            s.add(SoundKit.normalize(x), (z.between(0f, 1f) * s.length).toInt(), z.between(-0.5f, 0.5f), level * 0.9f)
        }
    }

    private fun water(s: Stereo, z: SoundKit.Noise) {
        carpet(s, z, 0.9f, 0.75f, 3) { SoundKit.highpass(SoundKit.lowpass(it, 900f), 160f) }
        carpet(s, z, 0.20f, 0.85f, 4) { SoundKit.bandpass(it, 2600f, 0.6f) }
        repeat(46) { s.add(bubble(z, z.between(380f, 1100f), 0.06f), (z.between(0f, 1f) * s.length).toInt(), z.between(-0.8f, 0.8f), z.between(0.02f, 0.07f)) }
    }

    /** A gurgle: a short tone that slides upward. */
    private fun bubble(z: SoundKit.Noise, hz: Float, seconds: Float): FloatArray {
        val n = SoundKit.samples(seconds * z.between(0.7f, 1.6f))
        var p = 0f
        val x = FloatArray(n) { i ->
            p = (p + hz * (1f + 0.9f * i / n) / SoundKit.RATE) % 1f
            SoundKit.sin1(p)
        }
        return SoundKit.envelope(SoundKit.decay(x, seconds * 0.35f), 0.002f, 0.01f)
    }

    private fun wind(s: Stereo, z: SoundKit.Noise) {
        carpet(s, z, 1.3f, 0.9f, 2) { SoundKit.lowpass(it, 420f) }
        carpet(s, z, 0.5f, 1f, 3) { SoundKit.bandpass(it, 760f, 3.2f) }
        carpet(s, z, 0.12f, 1f, 5) { SoundKit.bandpass(it, 2400f, 1.2f) }
    }

    private fun birds(s: Stereo, z: SoundKit.Noise) {
        carpet(s, z, 0.05f, 0.4f, 2) { SoundKit.bandpass(it, 3000f, 0.5f) } // rustling leaves
        val wet = Stereo(s.length)
        var t = 0.3f
        var kind = 0
        while (t < SECONDS - 0.6f) {
            val pan = z.between(-0.9f, 0.9f)
            val base = z.between(2500f, 4300f)
            val syllables = 2 + (kind * 7 % 5)
            val duration = if (kind % 3 == 0) 0.13f else 0.065f
            for (k in 0 until syllables) {
                val n = SoundKit.samples(duration)
                var p = 0f
                val up = if ((kind + k) % 2 == 0) 0.28f else -0.22f
                val x = FloatArray(n) { i ->
                    val u = i.toFloat() / n
                    val hz = base * (1f + up * u + 0.05f * SoundKit.sin1(u * 4f) + k * 0.03f)
                    p = (p + hz / SoundKit.RATE) % 1f
                    SoundKit.sin1(p) + 0.15f * SoundKit.sin1(p * 2f % 1f)
                }
                SoundKit.envelope(x, duration * 0.25f, duration * 0.55f)
                val at = SoundKit.samples(t + k * duration * 1.45f)
                s.add(x, at, pan, 0.16f)
                wet.add(x, at, pan, 0.16f)
            }
            t += syllables * duration * 1.45f + z.between(0.35f, 1.7f)
            kind++
        }
        s.add(SoundKit.reverb(wet, 0.84f, 0.5f, ring = true), 0.9f)
    }

    private fun crickets(s: Stereo, z: SoundKit.Noise) {
        for (k in 0..3) {
            val hz = 3900f + k * 260f
            val pan = -0.8f + k * 0.52f
            var t = z.between(0f, 0.4f)
            while (t < SECONDS - 0.3f) {
                repeat(3) { pulse ->
                    val n = SoundKit.samples(0.022f)
                    val x = SoundKit.envelope(FloatArray(n) { i -> SoundKit.sin1(hz * i / SoundKit.RATE % 1f) }, 0.006f, 0.012f)
                    s.add(x, SoundKit.samples(t + pulse * 0.034f), pan, 0.10f + 0.03f * (k % 2))
                }
                t += z.between(0.38f, 0.62f) + k * 0.07f
            }
        }
        carpet(s, z, 0.10f, 0.5f, 2) { SoundKit.lowpass(it, 300f) }
    }

    private fun machines(s: Stereo) {
        // Whole numbers of cycles per loop: then the end fits the start.
        for ((hz, level) in listOf(50f to 1f, 100.25f to 0.5f, 150f to 0.16f, 200.5f to 0.12f)) {
            val full = (hz * s.length / SoundKit.RATE).toInt()
            for (pan in floatArrayOf(-0.6f, 0.6f)) {
                val g = full + if (pan > 0) 1 else 0
                s.add(FloatArray(s.length) { i -> SoundKit.sin1((i.toLong() * g % s.length).toFloat() / s.length) }, 0, pan, level * 0.5f)
            }
        }
        val z = SoundKit.Noise(5)
        carpet(s, z, 0.10f, 0.2f, 3) { SoundKit.bandpass(it, 1300f, 0.7f) }
        for (t in floatArrayOf(2.1f, 7.4f)) {
            val x = SoundKit.envelope(FloatArray(SoundKit.samples(0.09f)) { i -> SoundKit.sin1(1180f * i / SoundKit.RATE % 1f) }, 0.01f, 0.05f)
            s.add(x, SoundKit.samples(t), 0.6f, 0.10f)
        }
    }

    private fun drips(s: Stereo, z: SoundKit.Noise) {
        val wet = Stereo(s.length)
        var t = 0.4f
        while (t < SECONDS - 0.3f) {
            val x = bubble(z, z.between(900f, 1900f), 0.05f)
            val pan = z.between(-0.8f, 0.8f)
            s.add(x, SoundKit.samples(t), pan, 0.20f)
            wet.add(x, SoundKit.samples(t), pan, 0.5f)
            t += z.between(0.5f, 2.2f)
        }
        s.add(SoundKit.reverb(wet, 0.90f, 0.20f, ring = true), 1f)
        carpet(s, z, 0.10f, 0.5f, 2) { SoundKit.lowpass(it, 240f) }
    }

    private fun clock(s: Stereo, z: SoundKit.Noise) {
        for (k in 0 until SECONDS.toInt() * 2) {
            val hz = if (k % 2 == 0) 2300f else 1750f
            val n = SoundKit.samples(0.05f)
            val x = SoundKit.normalize(SoundKit.decay(SoundKit.bandpass(z.buffer(n), hz, 5f), 0.006f))
            s.add(x, SoundKit.samples(k * 0.5f), 0.1f, 0.5f)
            s.add(SoundKit.decay(FloatArray(n) { i -> SoundKit.sin1(190f * i / SoundKit.RATE % 1f) }, 0.010f), SoundKit.samples(k * 0.5f), 0.1f, 0.25f)
        }
    }

    private fun bubbling(s: Stereo, z: SoundKit.Noise) {
        carpet(s, z, 0.5f, 0.6f, 4) { SoundKit.lowpass(it, 320f) }
        repeat(130) { s.add(bubble(z, z.between(150f, 520f), 0.07f), (z.between(0f, 1f) * s.length).toInt(), z.between(-0.4f, 0.4f), z.between(0.08f, 0.3f)) }
    }
}
