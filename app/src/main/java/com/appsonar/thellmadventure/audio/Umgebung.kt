package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Terrain
import kotlin.math.hypot

/** Dauergeräusche, die einen Ort lebendig machen. */
enum class Dauerklang { FEUER, WASSER, WIND, VOEGEL, GRILLEN, MASCHINEN, TROPFEN, UHR, BRODELN }

/** Welche Dauerklänge an einem Ort wie laut sind (0..1) — reine Regeln, leicht zu prüfen. */
object Umgebung {

    /** Lautstärke einer Quelle im Abstand [d] Kacheln: nah deutlich, nach ~8 Kacheln kaum noch. */
    private fun naehe(d: Float): Float = 1f / (1f + (d / 2.6f) * (d / 2.6f))

    private fun MutableMap<Dauerklang, Float>.mindestens(k: Dauerklang, laut: Float) {
        if (laut > (this[k] ?: 0f)) this[k] = laut.coerceIn(0f, 1f)
    }

    fun imRaum(room: Room, tx: Int, ty: Int): Map<Dauerklang, Float> {
        val m = mutableMapOf<Dauerklang, Float>()
        when (room.palette) {
            Palette.STAHL -> m[Dauerklang.MASCHINEN] = 0.5f
            Palette.MOOS, Palette.NACHT -> m[Dauerklang.TROPFEN] = 0.55f
            Palette.EIS -> m[Dauerklang.WIND] = 0.35f
            else -> Unit
        }
        for (p in room.props) {
            val n = naehe(hypot((p.tx - tx).toFloat(), (p.ty - ty).toFloat()))
            val an = p.states["an"] == true
            when (p.type) {
                PropType.KAMIN -> if (an) m.mindestens(Dauerklang.FEUER, n)
                PropType.OFEN -> if (an) m.mindestens(Dauerklang.FEUER, n * 0.6f)
                PropType.KESSEL -> { m.mindestens(Dauerklang.BRODELN, n * 0.8f); if (an) m.mindestens(Dauerklang.FEUER, n * 0.5f) }
                PropType.BRUNNEN -> m.mindestens(Dauerklang.WASSER, n * 0.5f)
                PropType.UHR -> m.mindestens(Dauerklang.UHR, n)
                PropType.TERMINAL, PropType.KONSOLE -> if (an) m.mindestens(Dauerklang.MASCHINEN, n * 0.7f)
                else -> Unit
            }
        }
        return m
    }

    fun draussen(map: OutdoorMap, tx: Int, ty: Int): Map<Dauerklang, Float> {
        val m = mutableMapOf<Dauerklang, Float>()
        when (map.parcelForTile(tx, ty)?.palette ?: Palette.MOOS) {
            Palette.MOOS, Palette.ROST, Palette.KORALLE -> { m[Dauerklang.VOEGEL] = 0.75f; m[Dauerklang.WIND] = 0.30f }
            Palette.SAND -> { m[Dauerklang.VOEGEL] = 0.35f; m[Dauerklang.WIND] = 0.50f }
            Palette.NACHT, Palette.PURPUR -> { m[Dauerklang.GRILLEN] = 0.65f; m[Dauerklang.WIND] = 0.28f }
            Palette.EIS -> m[Dauerklang.WIND] = 0.95f
            Palette.STAHL -> { m[Dauerklang.WIND] = 0.55f; m[Dauerklang.MASCHINEN] = 0.25f }
        }
        for (dy in -HOERWEITE..HOERWEITE) for (dx in -HOERWEITE..HOERWEITE) {
            if (map.terrainAt(tx + dx, ty + dy) == Terrain.WASSER) m.mindestens(Dauerklang.WASSER, naehe(hypot(dx.toFloat(), dy.toFloat())))
        }
        map.parcelForTile(tx, ty)?.props?.forEach { p ->
            val n = naehe(hypot((p.tx - tx).toFloat(), (p.ty - ty).toFloat()))
            when (p.type) {
                PropType.BRUNNEN -> m.mindestens(Dauerklang.WASSER, n * 0.5f)
                PropType.KAMIN, PropType.OFEN -> if (p.states["an"] == true) m.mindestens(Dauerklang.FEUER, n * 0.8f)
                PropType.KESSEL -> m.mindestens(Dauerklang.BRODELN, n * 0.7f)
                else -> Unit
            }
        }
        return m
    }

    private const val HOERWEITE = 7
}

/** Rechnet die Dauerklänge als nahtlose Stereo-Schleifen; alle etwa gleich laut. */
object UmgebungSynth {

    private const val SEKUNDEN = 12f
    private const val ZIEL_LAUTHEIT = 0.05f

    fun render(klang: Dauerklang): ShortArray {
        val s = Stereo(Klang.samples(SEKUNDEN))
        val z = Klang.Rauschen(klang.ordinal * 7919 + 17)
        when (klang) {
            Dauerklang.FEUER -> feuer(s, z)
            Dauerklang.WASSER -> wasser(s, z)
            Dauerklang.WIND -> wind(s, z)
            Dauerklang.VOEGEL -> voegel(s, z)
            Dauerklang.GRILLEN -> grillen(s, z)
            Dauerklang.MASCHINEN -> maschinen(s)
            Dauerklang.TROPFEN -> tropfen(s, z)
            Dauerklang.UHR -> uhr(s, z)
            Dauerklang.BRODELN -> brodeln(s, z)
        }
        // Ticken und Tropfen sind fast nur Spitze — die begrenzt dann, nicht die Lautheit.
        return s.pcm(minOf(ZIEL_LAUTHEIT / s.lautheit().coerceAtLeast(1e-5f), 0.45f / s.spitze().coerceAtLeast(1e-5f)))
    }

    /**
     * Gefiltertes Rauschen, dessen Lautstärke langsam atmet. Anfang und Ende
     * werden überblendet, sonst knackt die Schleife.
     */
    private fun teppich(s: Stereo, z: Klang.Rauschen, staerke: Float, atem: Float, wellen: Int, filter: (FloatArray) -> FloatArray) {
        val n = s.laenge
        val naht = Klang.samples(1f)
        for (seite in floatArrayOf(-0.8f, 0.8f)) {
            val roh = filter(z.puffer(n + naht))
            val x = FloatArray(n) { i ->
                if (i < naht) { val t = i.toFloat() / naht; roh[i] * Klang.sin1(t * 0.25f) + roh[n + i] * Klang.sin1(0.25f + t * 0.25f) } else roh[i]
            }
            val phase = z.zwischen(0f, 1f)
            for (i in 0 until n) {
                val t = i.toFloat() / n
                val a = 0.5f + 0.28f * Klang.sin1(t * wellen + phase) + 0.22f * Klang.sin1(t * (wellen * 2 + 1) + phase * 2f)
                x[i] *= (1f - atem) + atem * a
            }
            s.dazu(x, 0, seite, staerke)
        }
    }

    private fun feuer(s: Stereo, z: Klang.Rauschen) {
        // Kleine Lautsprecher geben unter 200 Hz kaum etwas wieder — das Lodern liegt darüber.
        teppich(s, z, 0.9f, 0.5f, 5) { Klang.bandpass(it, 330f, 0.7f) }
        repeat(110) {
            // Knistern: winzige, scharfe Ausbrüche, ab und zu ein lauter Knacks
            val laut = if (it % 13 == 0) z.zwischen(0.5f, 0.9f) else z.zwischen(0.06f, 0.35f)
            val n = Klang.samples(z.zwischen(0.006f, 0.03f))
            val x = Klang.abklingen(Klang.bandpass(z.puffer(n), z.zwischen(1400f, 5200f), 1.2f), n * 0.22f / Klang.RATE)
            s.dazu(Klang.gleichlaut(x), (z.zwischen(0f, 1f) * s.laenge).toInt(), z.zwischen(-0.5f, 0.5f), laut * 0.9f)
        }
    }

    private fun wasser(s: Stereo, z: Klang.Rauschen) {
        teppich(s, z, 0.9f, 0.75f, 3) { Klang.hochpass(Klang.tiefpass(it, 900f), 160f) }
        teppich(s, z, 0.20f, 0.85f, 4) { Klang.bandpass(it, 2600f, 0.6f) }
        repeat(46) { s.dazu(blase(z, z.zwischen(380f, 1100f), 0.06f), (z.zwischen(0f, 1f) * s.laenge).toInt(), z.zwischen(-0.8f, 0.8f), z.zwischen(0.02f, 0.07f)) }
    }

    /** Ein Glucksen: kurzer Ton, der nach oben wegrutscht. */
    private fun blase(z: Klang.Rauschen, hz: Float, sekunden: Float): FloatArray {
        val n = Klang.samples(sekunden * z.zwischen(0.7f, 1.6f))
        var p = 0f
        val x = FloatArray(n) { i ->
            p = (p + hz * (1f + 0.9f * i / n) / Klang.RATE) % 1f
            Klang.sin1(p)
        }
        return Klang.huelle(Klang.abklingen(x, sekunden * 0.35f), 0.002f, 0.01f)
    }

    private fun wind(s: Stereo, z: Klang.Rauschen) {
        teppich(s, z, 1.3f, 0.9f, 2) { Klang.tiefpass(it, 420f) }
        teppich(s, z, 0.5f, 1f, 3) { Klang.bandpass(it, 760f, 3.2f) }
        teppich(s, z, 0.12f, 1f, 5) { Klang.bandpass(it, 2400f, 1.2f) }
    }

    private fun voegel(s: Stereo, z: Klang.Rauschen) {
        teppich(s, z, 0.05f, 0.4f, 2) { Klang.bandpass(it, 3000f, 0.5f) } // Blätterrauschen
        val nass = Stereo(s.laenge)
        var t = 0.3f
        var art = 0
        while (t < SEKUNDEN - 0.6f) {
            val seite = z.zwischen(-0.9f, 0.9f)
            val grund = z.zwischen(2500f, 4300f)
            val silben = 2 + (art * 7 % 5)
            val lang = if (art % 3 == 0) 0.13f else 0.065f
            for (k in 0 until silben) {
                val n = Klang.samples(lang)
                var p = 0f
                val auf = if ((art + k) % 2 == 0) 0.28f else -0.22f
                val x = FloatArray(n) { i ->
                    val u = i.toFloat() / n
                    val hz = grund * (1f + auf * u + 0.05f * Klang.sin1(u * 4f) + k * 0.03f)
                    p = (p + hz / Klang.RATE) % 1f
                    Klang.sin1(p) + 0.15f * Klang.sin1(p * 2f % 1f)
                }
                Klang.huelle(x, lang * 0.25f, lang * 0.55f)
                val ab = Klang.samples(t + k * lang * 1.45f)
                s.dazu(x, ab, seite, 0.16f)
                nass.dazu(x, ab, seite, 0.16f)
            }
            t += silben * lang * 1.45f + z.zwischen(0.35f, 1.7f)
            art++
        }
        s.dazu(Klang.hall(nass, 0.84f, 0.5f, ring = true), 0.9f)
    }

    private fun grillen(s: Stereo, z: Klang.Rauschen) {
        for (k in 0..3) {
            val hz = 3900f + k * 260f
            val seite = -0.8f + k * 0.52f
            var t = z.zwischen(0f, 0.4f)
            while (t < SEKUNDEN - 0.3f) {
                repeat(3) { puls ->
                    val n = Klang.samples(0.022f)
                    val x = Klang.huelle(FloatArray(n) { i -> Klang.sin1(hz * i / Klang.RATE % 1f) }, 0.006f, 0.012f)
                    s.dazu(x, Klang.samples(t + puls * 0.034f), seite, 0.10f + 0.03f * (k % 2))
                }
                t += z.zwischen(0.38f, 0.62f) + k * 0.07f
            }
        }
        teppich(s, z, 0.10f, 0.5f, 2) { Klang.tiefpass(it, 300f) }
    }

    private fun maschinen(s: Stereo) {
        // Ganze Schwingungszahlen je Schleife: dann passt das Ende auf den Anfang.
        for ((hz, laut) in listOf(50f to 1f, 100.25f to 0.5f, 150f to 0.16f, 200.5f to 0.12f)) {
            val ganz = (hz * s.laenge / Klang.RATE).toInt()
            for (seite in floatArrayOf(-0.6f, 0.6f)) {
                val g = ganz + if (seite > 0) 1 else 0
                s.dazu(FloatArray(s.laenge) { i -> Klang.sin1((i.toLong() * g % s.laenge).toFloat() / s.laenge) }, 0, seite, laut * 0.5f)
            }
        }
        val z = Klang.Rauschen(5)
        teppich(s, z, 0.10f, 0.2f, 3) { Klang.bandpass(it, 1300f, 0.7f) }
        for (t in floatArrayOf(2.1f, 7.4f)) {
            val x = Klang.huelle(FloatArray(Klang.samples(0.09f)) { i -> Klang.sin1(1180f * i / Klang.RATE % 1f) }, 0.01f, 0.05f)
            s.dazu(x, Klang.samples(t), 0.6f, 0.10f)
        }
    }

    private fun tropfen(s: Stereo, z: Klang.Rauschen) {
        val nass = Stereo(s.laenge)
        var t = 0.4f
        while (t < SEKUNDEN - 0.3f) {
            val x = blase(z, z.zwischen(900f, 1900f), 0.05f)
            val seite = z.zwischen(-0.8f, 0.8f)
            s.dazu(x, Klang.samples(t), seite, 0.20f)
            nass.dazu(x, Klang.samples(t), seite, 0.5f)
            t += z.zwischen(0.5f, 2.2f)
        }
        s.dazu(Klang.hall(nass, 0.90f, 0.20f, ring = true), 1f)
        teppich(s, z, 0.10f, 0.5f, 2) { Klang.tiefpass(it, 240f) }
    }

    private fun uhr(s: Stereo, z: Klang.Rauschen) {
        for (k in 0 until SEKUNDEN.toInt() * 2) {
            val hz = if (k % 2 == 0) 2300f else 1750f
            val n = Klang.samples(0.05f)
            val x = Klang.gleichlaut(Klang.abklingen(Klang.bandpass(z.puffer(n), hz, 5f), 0.006f))
            s.dazu(x, Klang.samples(k * 0.5f), 0.1f, 0.5f)
            s.dazu(Klang.abklingen(FloatArray(n) { i -> Klang.sin1(190f * i / Klang.RATE % 1f) }, 0.010f), Klang.samples(k * 0.5f), 0.1f, 0.25f)
        }
    }

    private fun brodeln(s: Stereo, z: Klang.Rauschen) {
        teppich(s, z, 0.5f, 0.6f, 4) { Klang.tiefpass(it, 320f) }
        repeat(130) { s.dazu(blase(z, z.zwischen(150f, 520f), 0.07f), (z.zwischen(0f, 1f) * s.laenge).toInt(), z.zwischen(-0.4f, 0.4f), z.zwischen(0.08f, 0.3f)) }
    }
}
