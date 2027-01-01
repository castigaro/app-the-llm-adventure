package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Terrain

/** Worauf jemand läuft — bestimmt den Klang der Schritte. */
enum class Boden {
    HOLZ, STEIN, METALL, TEPPICH, GRAS, SAND, ERDE, EIS;

    companion object {
        fun imRaum(palette: Palette, aufTeppich: Boolean): Boden = when {
            aufTeppich -> TEPPICH
            palette == Palette.STAHL -> METALL
            palette == Palette.EIS -> EIS
            palette == Palette.SAND || palette == Palette.MOOS || palette == Palette.NACHT -> STEIN
            else -> HOLZ
        }

        fun draussen(terrain: Terrain?): Boden = when (terrain) {
            Terrain.WEG, Terrain.ERDE -> ERDE
            Terrain.SAND -> SAND
            Terrain.FELS -> STEIN
            else -> GRAS
        }
    }
}

/**
 * Alle kurzen Geräusche als reine Rechnung ohne Android. Ein Name ergibt
 * immer dasselbe verschränkte Stereo-PCM.
 */
object SfxSynth {

    const val SCHRITT_ARTEN = 4

    fun schritt(boden: Boden, art: Int): String = "schritt-${boden.name}-${art % SCHRITT_ARTEN}"

    fun render(name: String): ShortArray? = when (name) {
        Sfx.PICKUP -> fund()
        Sfx.DOOR -> tuer()
        Sfx.CRAFT -> basteln()
        Sfx.SUCCESS -> erfolg()
        Sfx.ERROR -> geht_nicht()
        Sfx.VERSCHLOSSEN -> verschlossen()
        Sfx.TIPP -> tipp()
        Sfx.DIALOG -> dialog()
        Sfx.NEBEL -> nebel()
        Sfx.HEBEL -> hebel()
        Sfx.TECHNIK -> technik()
        else -> schrittDaten(name)?.let { (boden, art) -> schritt(boden, art, name.hashCode()) }
    }

    private fun schrittDaten(name: String): Pair<Boden, Int>? {
        val teile = name.split('-')
        if (teile.size != 3 || teile[0] != "schritt") return null
        val boden = Boden.entries.firstOrNull { it.name == teile[1] } ?: return null
        return boden to (teile[2].toIntOrNull() ?: return null)
    }

    /** Sammelt Töne, gibt Hall dazu und bringt das Ganze auf die Spitze [spitze]. */
    private fun clip(sekunden: Float, spitze: Float, hall: Float, groesse: Float = 0.74f, fuellen: (Stereo) -> Unit): ShortArray {
        val s = Stereo(Klang.samples(sekunden))
        fuellen(s)
        if (hall > 0f) s.dazu(Klang.hall(s, groesse, 0.35f, ring = false), hall)
        for (x in listOf(s.links, s.rechts)) Klang.huelle(x, 0.0005f, 0.05f)
        return s.pcm(spitze / s.spitze().coerceAtLeast(1e-5f))
    }

    private fun Stereo.ton(x: FloatArray, ab: Float, staerke: Float, seite: Float = 0f) = dazu(x, Klang.samples(ab) - 1, seite, staerke, ring = false)

    private fun schlag(z: Klang.Rauschen, hz: Float, guete: Float, lang: Float, ab: Float = lang * 0.25f): FloatArray =
        Klang.gleichlaut(Klang.abklingen(Klang.bandpass(z.puffer(Klang.samples(lang)), hz, guete), ab))

    private fun puls(hz: Float, lang: Float, ab: Float, fall: Float = 0f): FloatArray {
        var p = 0f
        val n = Klang.samples(lang)
        return Klang.huelle(Klang.abklingen(FloatArray(n) { i ->
            p = (p + hz * (1f - fall * i / n) / Klang.RATE) % 1f
            Klang.sin1(p)
        }, ab), 0.001f, 0.01f)
    }

    private fun fund() = clip(1.5f, 0.50f, 1.2f, 0.80f) { s ->
        intArrayOf(76, 83, 88).forEachIndexed { i, m -> s.ton(Klang.glocke(m, 1.1f), i * 0.085f, 0.6f, -0.3f + i * 0.3f) }
    }

    private fun tuer() = clip(1.5f, 0.55f, 0.7f, 0.78f) { s ->
        val z = Klang.Rauschen(11)
        s.ton(schlag(z, 1900f, 1.6f, 0.05f), 0f, 0.7f, 0.1f)
        s.ton(schlag(z, 950f, 2f, 0.06f), 0.06f, 0.6f, 0.1f)
        // Knarren: schnarrende Impulsfolge, deren Tempo steigt und fällt
        val n = Klang.samples(0.72f)
        var p = 0f
        val knarren = FloatArray(n) { i ->
            val u = i.toFloat() / n
            val hz = 62f + 58f * Klang.sin1(u * 0.5f) + 13f * Klang.sin1(u * 2.6f)
            p += hz / Klang.RATE
            if (p >= 1f) { p -= 1f; 1f } else -0.02f
        }
        val holz = Klang.bandpass(knarren.copyOf(), 620f, 3f)
        Klang.bandpass(knarren, 1350f, 4f)
        for (i in 0 until n) knarren[i] = knarren[i] * 0.7f + holz[i]
        s.ton(Klang.gleichlaut(Klang.huelle(knarren, 0.10f, 0.25f)), 0.14f, 0.34f, 0.15f)
        s.ton(puls(82f, 0.25f, 0.06f, 0.3f), 0.88f, 0.9f)
        s.ton(schlag(z, 320f, 0.8f, 0.12f), 0.88f, 0.5f)
    }

    private fun basteln() = clip(1.5f, 0.50f, 0.9f) { s ->
        val z = Klang.Rauschen(23)
        for ((i, t) in floatArrayOf(0f, 0.16f, 0.29f).withIndex()) {
            s.ton(schlag(z, 2400f + i * 420f, 9f, 0.16f, 0.03f), t, 0.45f, -0.2f + i * 0.2f)
            s.ton(puls(190f, 0.08f, 0.02f), t, 0.5f)
        }
        intArrayOf(69, 76, 81).forEachIndexed { i, m -> s.ton(Klang.glocke(m, 1.0f), 0.44f + i * 0.05f, 0.45f, 0.2f - i * 0.2f) }
    }

    private fun erfolg() = clip(3.2f, 0.60f, 1.3f, 0.84f) { s ->
        intArrayOf(60, 64, 67, 72, 76, 79).forEachIndexed { i, m ->
            s.ton(Klang.saite(m, 2.0f, 0.7f, m), i * 0.11f, 0.5f, -0.5f + i * 0.2f)
            s.ton(Klang.glocke(m + 12, 1.6f), i * 0.11f + 0.02f, 0.22f, 0.5f - i * 0.2f)
        }
        for (m in intArrayOf(60, 67, 72, 76)) for (seite in floatArrayOf(-0.6f, 0.6f)) s.ton(Klang.flaeche(Klang.frequenz(m) * (1f + seite * 0.002f), 2.3f, 0.3f, 0.7f), 0.6f, 0.14f, seite)
    }

    private fun geht_nicht() = clip(0.4f, 0.32f, 0.3f) { s ->
        s.ton(puls(208f, 0.14f, 0.05f, 0.12f), 0f, 0.8f)
        s.ton(puls(165f, 0.2f, 0.07f, 0.12f), 0.12f, 0.8f)
    }

    private fun verschlossen() = clip(0.7f, 0.50f, 0.6f) { s ->
        val z = Klang.Rauschen(31)
        for (t in floatArrayOf(0f, 0.10f, 0.19f, 0.33f)) {
            s.ton(schlag(z, 3100f, 6f, 0.07f, 0.014f), t, 0.5f, 0.1f)
            s.ton(schlag(z, 540f, 2f, 0.06f, 0.016f), t, 0.7f, 0.1f)
        }
    }

    private fun tipp() = clip(0.12f, 0.28f, 0.2f) { s -> s.ton(puls(920f, 0.05f, 0.010f, 0.2f), 0f, 0.8f) }

    private fun dialog() = clip(0.9f, 0.34f, 0.9f) { s ->
        s.ton(Klang.saite(67, 0.7f, 0.5f, 3), 0f, 0.6f, -0.15f)
        s.ton(Klang.saite(74, 0.8f, 0.5f, 4), 0.09f, 0.6f, 0.15f)
    }

    private fun nebel() = clip(3.0f, 0.50f, 1.4f, 0.86f) { s ->
        val z = Klang.Rauschen(41)
        for (seite in floatArrayOf(-0.8f, 0.8f)) {
            val x = Klang.bandpass(z.puffer(Klang.samples(2.1f)), 900f, 0.7f)
            s.ton(Klang.huelle(x, 1.1f, 0.9f), 0f, 1.1f, seite)
        }
        intArrayOf(69, 76, 78, 81, 88).forEachIndexed { i, m -> s.ton(Klang.glocke(m, 1.8f), 0.9f + i * 0.12f, 0.26f, -0.6f + i * 0.3f) }
    }

    private fun hebel() = clip(0.5f, 0.55f, 0.5f) { s ->
        val z = Klang.Rauschen(53)
        s.ton(schlag(z, 1500f, 2.5f, 0.05f, 0.008f), 0f, 0.6f)
        s.ton(schlag(z, 700f, 1.6f, 0.12f, 0.03f), 0.11f, 0.9f)
        s.ton(puls(96f, 0.16f, 0.04f, 0.3f), 0.11f, 0.9f)
    }

    private fun technik() = clip(0.5f, 0.30f, 0.4f) { s ->
        s.ton(puls(880f, 0.07f, 0.2f), 0f, 0.6f, -0.1f)
        s.ton(puls(1318f, 0.11f, 0.2f), 0.09f, 0.6f, 0.1f)
    }

    /** Ferse, dann Ballen — je nach Boden dumpf, hart, knirschend oder raschelnd. */
    private fun schritt(boden: Boden, art: Int, saat: Int): ShortArray {
        val z = Klang.Rauschen(saat)
        val v = 1f + (art - 1.5f) * 0.055f
        fun koernig(s: Stereo, hz: Float, lang: Float, staerke: Float, koerner: Int) {
            // Viele kleine Körner statt eines glatten Rauschens: Gras, Kies, Schnee
            repeat(koerner) {
                val t = lang * (it + z.zwischen(0f, 1f)) / koerner
                s.ton(schlag(z, hz * z.zwischen(0.7f, 1.4f), 1.1f, 0.022f, 0.005f), t, staerke * z.zwischen(0.3f, 1f), z.zwischen(-0.2f, 0.2f))
            }
        }
        return when (boden) {
            Boden.HOLZ -> clip(0.28f, 0.34f, 0.35f) { s ->
                s.ton(puls(112f * v, 0.12f, 0.026f, 0.4f), 0f, 1f)
                s.ton(schlag(z, 780f * v, 1.4f, 0.05f, 0.011f), 0f, 0.45f)
                s.ton(schlag(z, 1200f * v, 1.6f, 0.03f, 0.006f), 0.055f, 0.22f)
            }
            Boden.STEIN -> clip(0.40f, 0.30f, 0.9f, 0.82f) { s ->
                s.ton(schlag(z, 1650f * v, 1.6f, 0.04f, 0.007f), 0f, 0.8f)
                s.ton(puls(150f * v, 0.06f, 0.014f, 0.3f), 0f, 0.6f)
                s.ton(schlag(z, 2300f * v, 1.4f, 0.03f, 0.005f), 0.05f, 0.4f)
            }
            Boden.METALL -> clip(0.45f, 0.28f, 0.8f, 0.80f) { s ->
                s.ton(schlag(z, 1100f * v, 14f, 0.25f, 0.05f), 0f, 0.5f)
                s.ton(schlag(z, 2650f * v, 18f, 0.2f, 0.035f), 0f, 0.3f)
                s.ton(puls(140f * v, 0.08f, 0.02f, 0.3f), 0f, 0.8f)
            }
            Boden.TEPPICH -> clip(0.18f, 0.22f, 0f) { s -> s.ton(puls(92f * v, 0.1f, 0.022f, 0.3f), 0f, 1f); s.ton(schlag(z, 420f, 0.8f, 0.05f, 0.012f), 0f, 0.3f) }
            Boden.GRAS -> clip(0.24f, 0.20f, 0f) { s -> koernig(s, 3400f * v, 0.13f, 0.6f, 15); s.ton(puls(84f * v, 0.08f, 0.02f, 0.3f), 0f, 0.35f) }
            Boden.SAND -> clip(0.26f, 0.20f, 0f) { s -> s.ton(Klang.huelle(Klang.bandpass(z.puffer(Klang.samples(0.17f)), 1900f * v, 0.7f), 0.03f, 0.12f), 0f, 1f) }
            Boden.ERDE -> clip(0.24f, 0.26f, 0f) { s -> s.ton(puls(96f * v, 0.1f, 0.024f, 0.35f), 0f, 0.9f); koernig(s, 2200f * v, 0.10f, 0.35f, 9) }
            Boden.EIS -> clip(0.34f, 0.28f, 0.5f) { s -> koernig(s, 4200f * v, 0.15f, 0.7f, 20); s.ton(puls(120f * v, 0.07f, 0.018f, 0.3f), 0f, 0.4f) }
        }
    }
}
