package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Terrain

/** What someone walks on – determines the sound of the footsteps. */
enum class Floor {
    WOOD, STONE, METAL, CARPET, GRASS, SAND, EARTH, ICE;

    companion object {
        fun inRoom(palette: Palette, onCarpet: Boolean): Floor = when {
            onCarpet -> CARPET
            palette == Palette.STAHL -> METAL
            palette == Palette.EIS -> ICE
            palette == Palette.SAND || palette == Palette.MOOS || palette == Palette.NACHT -> STONE
            else -> WOOD
        }

        fun outdoors(terrain: Terrain?): Floor = when (terrain) {
            Terrain.WEG, Terrain.ERDE -> EARTH
            Terrain.SAND -> SAND
            Terrain.FELS -> STONE
            else -> GRASS
        }
    }
}

/**
 * All short sounds as pure computation without Android. A name always
 * yields the same interleaved stereo PCM.
 */
object SfxSynth {

    const val FOOTSTEP_VARIANTS = 4

    fun footstep(floor: Floor, kind: Int): String = "schritt-${floor.name}-${kind % FOOTSTEP_VARIANTS}"

    fun render(name: String): ShortArray? = when (name) {
        Sfx.PICKUP -> pickup()
        Sfx.DOOR -> door()
        Sfx.CRAFT -> crafting()
        Sfx.SUCCESS -> success()
        Sfx.ERROR -> failure()
        Sfx.LOCKED -> locked()
        Sfx.TAP -> tap()
        Sfx.DIALOG -> dialog()
        Sfx.FOG -> fog()
        Sfx.LEVER -> lever()
        Sfx.TECH -> tech()
        else -> footstepData(name)?.let { (floor, kind) -> footstep(floor, kind, name.hashCode()) }
    }

    private fun footstepData(name: String): Pair<Floor, Int>? {
        val parts = name.split('-')
        if (parts.size != 3 || parts[0] != "schritt") return null
        val floor = Floor.entries.firstOrNull { it.name == parts[1] } ?: return null
        return floor to (parts[2].toIntOrNull() ?: return null)
    }

    /** Collects tones, adds reverb and scales the whole to the peak [peak]. */
    private fun clip(seconds: Float, peak: Float, reverb: Float, size: Float = 0.74f, fill: (Stereo) -> Unit): ShortArray {
        val s = Stereo(SoundKit.samples(seconds))
        fill(s)
        if (reverb > 0f) s.add(SoundKit.reverb(s, size, 0.35f, ring = false), reverb)
        for (x in listOf(s.left, s.right)) SoundKit.envelope(x, 0.0005f, 0.05f)
        return s.pcm(peak / s.peak().coerceAtLeast(1e-5f))
    }

    private fun Stereo.tone(x: FloatArray, at: Float, gain: Float, pan: Float = 0f) = add(x, SoundKit.samples(at) - 1, pan, gain, ring = false)

    private fun beat(z: SoundKit.Noise, hz: Float, q: Float, duration: Float, at: Float = duration * 0.25f): FloatArray =
        SoundKit.normalize(SoundKit.decay(SoundKit.bandpass(z.buffer(SoundKit.samples(duration)), hz, q), at))

    private fun pulse(hz: Float, duration: Float, at: Float, fall: Float = 0f): FloatArray {
        var p = 0f
        val n = SoundKit.samples(duration)
        return SoundKit.envelope(SoundKit.decay(FloatArray(n) { i ->
            p = (p + hz * (1f - fall * i / n) / SoundKit.RATE) % 1f
            SoundKit.sin1(p)
        }, at), 0.001f, 0.01f)
    }

    private fun pickup() = clip(1.5f, 0.50f, 1.2f, 0.80f) { s ->
        intArrayOf(76, 83, 88).forEachIndexed { i, m -> s.tone(SoundKit.bell(m, 1.1f), i * 0.085f, 0.6f, -0.3f + i * 0.3f) }
    }

    private fun door() = clip(1.5f, 0.55f, 0.7f, 0.78f) { s ->
        val z = SoundKit.Noise(11)
        s.tone(beat(z, 1900f, 1.6f, 0.05f), 0f, 0.7f, 0.1f)
        s.tone(beat(z, 950f, 2f, 0.06f), 0.06f, 0.6f, 0.1f)
        // Creak: a rasping pulse train whose rate rises and falls
        val n = SoundKit.samples(0.72f)
        var p = 0f
        val creak = FloatArray(n) { i ->
            val u = i.toFloat() / n
            val hz = 62f + 58f * SoundKit.sin1(u * 0.5f) + 13f * SoundKit.sin1(u * 2.6f)
            p += hz / SoundKit.RATE
            if (p >= 1f) { p -= 1f; 1f } else -0.02f
        }
        val wood = SoundKit.bandpass(creak.copyOf(), 620f, 3f)
        SoundKit.bandpass(creak, 1350f, 4f)
        for (i in 0 until n) creak[i] = creak[i] * 0.7f + wood[i]
        s.tone(SoundKit.normalize(SoundKit.envelope(creak, 0.10f, 0.25f)), 0.14f, 0.34f, 0.15f)
        s.tone(pulse(82f, 0.25f, 0.06f, 0.3f), 0.88f, 0.9f)
        s.tone(beat(z, 320f, 0.8f, 0.12f), 0.88f, 0.5f)
    }

    private fun crafting() = clip(1.5f, 0.50f, 0.9f) { s ->
        val z = SoundKit.Noise(23)
        for ((i, t) in floatArrayOf(0f, 0.16f, 0.29f).withIndex()) {
            s.tone(beat(z, 2400f + i * 420f, 9f, 0.16f, 0.03f), t, 0.45f, -0.2f + i * 0.2f)
            s.tone(pulse(190f, 0.08f, 0.02f), t, 0.5f)
        }
        intArrayOf(69, 76, 81).forEachIndexed { i, m -> s.tone(SoundKit.bell(m, 1.0f), 0.44f + i * 0.05f, 0.45f, 0.2f - i * 0.2f) }
    }

    private fun success() = clip(3.2f, 0.60f, 1.3f, 0.84f) { s ->
        intArrayOf(60, 64, 67, 72, 76, 79).forEachIndexed { i, m ->
            s.tone(SoundKit.string(m, 2.0f, 0.7f, m), i * 0.11f, 0.5f, -0.5f + i * 0.2f)
            s.tone(SoundKit.bell(m + 12, 1.6f), i * 0.11f + 0.02f, 0.22f, 0.5f - i * 0.2f)
        }
        for (m in intArrayOf(60, 67, 72, 76)) for (pan in floatArrayOf(-0.6f, 0.6f)) s.tone(SoundKit.area(SoundKit.frequency(m) * (1f + pan * 0.002f), 2.3f, 0.3f, 0.7f), 0.6f, 0.14f, pan)
    }

    private fun failure() = clip(0.4f, 0.32f, 0.3f) { s ->
        s.tone(pulse(208f, 0.14f, 0.05f, 0.12f), 0f, 0.8f)
        s.tone(pulse(165f, 0.2f, 0.07f, 0.12f), 0.12f, 0.8f)
    }

    private fun locked() = clip(0.7f, 0.50f, 0.6f) { s ->
        val z = SoundKit.Noise(31)
        for (t in floatArrayOf(0f, 0.10f, 0.19f, 0.33f)) {
            s.tone(beat(z, 3100f, 6f, 0.07f, 0.014f), t, 0.5f, 0.1f)
            s.tone(beat(z, 540f, 2f, 0.06f, 0.016f), t, 0.7f, 0.1f)
        }
    }

    private fun tap() = clip(0.12f, 0.28f, 0.2f) { s -> s.tone(pulse(920f, 0.05f, 0.010f, 0.2f), 0f, 0.8f) }

    private fun dialog() = clip(0.9f, 0.34f, 0.9f) { s ->
        s.tone(SoundKit.string(67, 0.7f, 0.5f, 3), 0f, 0.6f, -0.15f)
        s.tone(SoundKit.string(74, 0.8f, 0.5f, 4), 0.09f, 0.6f, 0.15f)
    }

    private fun fog() = clip(3.0f, 0.50f, 1.4f, 0.86f) { s ->
        val z = SoundKit.Noise(41)
        for (pan in floatArrayOf(-0.8f, 0.8f)) {
            val x = SoundKit.bandpass(z.buffer(SoundKit.samples(2.1f)), 900f, 0.7f)
            s.tone(SoundKit.envelope(x, 1.1f, 0.9f), 0f, 1.1f, pan)
        }
        intArrayOf(69, 76, 78, 81, 88).forEachIndexed { i, m -> s.tone(SoundKit.bell(m, 1.8f), 0.9f + i * 0.12f, 0.26f, -0.6f + i * 0.3f) }
    }

    private fun lever() = clip(0.5f, 0.55f, 0.5f) { s ->
        val z = SoundKit.Noise(53)
        s.tone(beat(z, 1500f, 2.5f, 0.05f, 0.008f), 0f, 0.6f)
        s.tone(beat(z, 700f, 1.6f, 0.12f, 0.03f), 0.11f, 0.9f)
        s.tone(pulse(96f, 0.16f, 0.04f, 0.3f), 0.11f, 0.9f)
    }

    private fun tech() = clip(0.5f, 0.30f, 0.4f) { s ->
        s.tone(pulse(880f, 0.07f, 0.2f), 0f, 0.6f, -0.1f)
        s.tone(pulse(1318f, 0.11f, 0.2f), 0.09f, 0.6f, 0.1f)
    }

    /** Heel, then ball of the foot – dull, hard, crunching or rustling depending on the floor. */
    private fun footstep(floor: Floor, kind: Int, seed: Int): ShortArray {
        val z = SoundKit.Noise(seed)
        val v = 1f + (kind - 1.5f) * 0.055f
        fun grainy(s: Stereo, hz: Float, duration: Float, gain: Float, grains: Int) {
            // Many small grains instead of a smooth noise: grass, gravel, snow
            repeat(grains) {
                val t = duration * (it + z.between(0f, 1f)) / grains
                s.tone(beat(z, hz * z.between(0.7f, 1.4f), 1.1f, 0.022f, 0.005f), t, gain * z.between(0.3f, 1f), z.between(-0.2f, 0.2f))
            }
        }
        return when (floor) {
            Floor.WOOD -> clip(0.28f, 0.34f, 0.35f) { s ->
                s.tone(pulse(112f * v, 0.12f, 0.026f, 0.4f), 0f, 1f)
                s.tone(beat(z, 780f * v, 1.4f, 0.05f, 0.011f), 0f, 0.45f)
                s.tone(beat(z, 1200f * v, 1.6f, 0.03f, 0.006f), 0.055f, 0.22f)
            }
            Floor.STONE -> clip(0.40f, 0.30f, 0.9f, 0.82f) { s ->
                s.tone(beat(z, 1650f * v, 1.6f, 0.04f, 0.007f), 0f, 0.8f)
                s.tone(pulse(150f * v, 0.06f, 0.014f, 0.3f), 0f, 0.6f)
                s.tone(beat(z, 2300f * v, 1.4f, 0.03f, 0.005f), 0.05f, 0.4f)
            }
            Floor.METAL -> clip(0.45f, 0.28f, 0.8f, 0.80f) { s ->
                s.tone(beat(z, 1100f * v, 14f, 0.25f, 0.05f), 0f, 0.5f)
                s.tone(beat(z, 2650f * v, 18f, 0.2f, 0.035f), 0f, 0.3f)
                s.tone(pulse(140f * v, 0.08f, 0.02f, 0.3f), 0f, 0.8f)
            }
            Floor.CARPET -> clip(0.18f, 0.22f, 0f) { s -> s.tone(pulse(92f * v, 0.1f, 0.022f, 0.3f), 0f, 1f); s.tone(beat(z, 420f, 0.8f, 0.05f, 0.012f), 0f, 0.3f) }
            Floor.GRASS -> clip(0.24f, 0.20f, 0f) { s -> grainy(s, 3400f * v, 0.13f, 0.6f, 15); s.tone(pulse(84f * v, 0.08f, 0.02f, 0.3f), 0f, 0.35f) }
            Floor.SAND -> clip(0.26f, 0.20f, 0f) { s -> s.tone(SoundKit.envelope(SoundKit.bandpass(z.buffer(SoundKit.samples(0.17f)), 1900f * v, 0.7f), 0.03f, 0.12f), 0f, 1f) }
            Floor.EARTH -> clip(0.24f, 0.26f, 0f) { s -> s.tone(pulse(96f * v, 0.1f, 0.024f, 0.35f), 0f, 0.9f); grainy(s, 2200f * v, 0.10f, 0.35f, 9) }
            Floor.ICE -> clip(0.34f, 0.28f, 0.5f) { s -> grainy(s, 4200f * v, 0.15f, 0.7f, 20); s.tone(pulse(120f * v, 0.07f, 0.018f, 0.3f), 0f, 0.4f) }
        }
    }
}
