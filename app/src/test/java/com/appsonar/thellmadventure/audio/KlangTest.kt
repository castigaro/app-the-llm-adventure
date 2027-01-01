package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Terrain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2

class KlangTest {

    /** Grundfrequenz per Autokorrelation, auf Bruchteile eines Samples genau. */
    private fun tonhoehe(x: FloatArray, erwartet: Float): Float {
        val p = Klang.RATE / erwartet
        val n = 12_000
        val ab = 4_000
        fun korr(d: Int): Double { var s = 0.0; for (i in ab until ab + n) s += x[i].toDouble() * x[i + d]; return s }
        val d = ((p * 0.94f).toInt()..(p * 1.06f).toInt() + 1).maxByOrNull(::korr)!!
        val (l, m, r) = Triple(korr(d - 1), korr(d), korr(d + 1))
        return (Klang.RATE / (d + 0.5 * (l - r) / (l - 2 * m + r))).toFloat()
    }

    private fun cent(ist: Float, soll: Float) = abs(1200 * log2(ist / soll))

    @Test
    fun `Instrumente sind auf weniger als einen Zehntelhalbton gestimmt`() {
        for (midi in listOf(41, 48, 60, 69, 76)) {
            val soll = Klang.frequenz(midi)
            assertTrue("Saite $midi", cent(tonhoehe(Klang.saite(midi, 1.2f, 0.5f, 3), soll), soll) < 10f)
            assertTrue("Flöte $midi", cent(tonhoehe(Klang.floete(midi, 1.2f, 3), soll), soll) < 10f)
        }
    }

    @Test
    fun `jeder Effekt und jeder Schritt klingt ohne zu uebersteuern`() {
        val namen = Sfx.ALLE + Boden.entries.flatMap { b -> (0 until SfxSynth.SCHRITT_ARTEN).map { SfxSynth.schritt(b, it) } }
        for (name in namen) {
            val pcm = SfxSynth.render(name)
            assertNotNull(name, pcm)
            val spitze = pcm!!.maxOf { abs(it.toInt()) }
            assertTrue("$name: $spitze", spitze in 3_000..25_000)
            assertEquals("$name endet stumm", 0, pcm.last() / 300)
        }
        assertNull(SfxSynth.render("gibt-es-nicht"))
    }

    @Test
    fun `Dauerklaenge sind nahtlos und gleichmaessig laut`() {
        for (k in Dauerklang.entries) {
            val pcm = UmgebungSynth.render(k)
            assertEquals("$k stereo", 0, pcm.size % 2)
            var groessterSprung = 0
            for (i in 2 until pcm.size) groessterSprung = maxOf(groessterSprung, abs(pcm[i] - pcm[i - 2]))
            assertTrue("$k: Naht", abs(pcm[0] - pcm[pcm.size - 2]) <= groessterSprung)
            assertTrue("$k: Spitze", pcm.maxOf { abs(it.toInt()) } < 25_000)
            assertArrayEquals(pcm, UmgebungSynth.render(k))
        }
    }

    @Test
    fun `naeher am Kamin knistert es lauter und ein kalter Kamin schweigt`() {
        val raum = Room("r1", "Stube", 10, 8, Palette.ROST)
        val kamin = Prop("p1", PropType.KAMIN, 1, 1, "Kamin")
        raum.props.add(kamin)
        assertTrue(Dauerklang.FEUER !in Umgebung.imRaum(raum, 2, 2))
        kamin.states["an"] = true
        assertTrue(Umgebung.imRaum(raum, 2, 2)[Dauerklang.FEUER]!! > Umgebung.imRaum(raum, 8, 6)[Dauerklang.FEUER]!! * 2)
    }

    @Test
    fun `draussen bestimmt das Gebiet die Stimmung und Wasser hoert man aus der Naehe`() {
        val map = OutdoorMap()
        val p = Parcel("g1", 0, 0, "Wiese", Palette.NACHT)
        p.setTerrainLocal(3, 3, Terrain.WASSER)
        map.addParcel(p)
        val nah = Umgebung.draussen(map, 3, 4)
        assertTrue(Dauerklang.GRILLEN in nah && Dauerklang.VOEGEL !in nah)
        assertTrue(nah[Dauerklang.WASSER]!! > Umgebung.draussen(map, 8, 8)[Dauerklang.WASSER]!!)
        assertTrue(Dauerklang.WASSER !in Umgebung.draussen(map, 11, 11))
    }

    @Test
    fun `Schritte passen zum Boden`() {
        assertEquals(Boden.TEPPICH, Boden.imRaum(Palette.STAHL, aufTeppich = true))
        assertEquals(Boden.METALL, Boden.imRaum(Palette.STAHL, aufTeppich = false))
        assertEquals(Boden.GRAS, Boden.draussen(Terrain.BLUMEN))
        assertEquals(Boden.ERDE, Boden.draussen(Terrain.WEG))
    }
}
