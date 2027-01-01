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

class SoundKitTest {

    /** Fundamental frequency via autocorrelation, accurate to fractions of a sample. */
    private fun pitch(x: FloatArray, expected: Float): Float {
        val p = SoundKit.RATE / expected
        val n = 12_000
        val at = 4_000
        fun corr(d: Int): Double { var s = 0.0; for (i in at until at + n) s += x[i].toDouble() * x[i + d]; return s }
        val d = ((p * 0.94f).toInt()..(p * 1.06f).toInt() + 1).maxByOrNull(::corr)!!
        val (l, m, r) = Triple(corr(d - 1), corr(d), corr(d + 1))
        return (SoundKit.RATE / (d + 0.5 * (l - r) / (l - 2 * m + r))).toFloat()
    }

    private fun cent(actual: Float, target: Float) = abs(1200 * log2(actual / target))

    @Test
    fun `instruments are tuned to within a tenth of a semitone`() {
        for (midi in listOf(41, 48, 60, 69, 76)) {
            val target = SoundKit.frequency(midi)
            assertTrue("Saite $midi", cent(pitch(SoundKit.string(midi, 1.2f, 0.5f, 3), target), target) < 10f)
            assertTrue("Flöte $midi", cent(pitch(SoundKit.flute(midi, 1.2f, 3), target), target) < 10f)
        }
    }

    @Test
    fun `every effect and every footstep sounds without clipping`() {
        val names = Sfx.ALL + Floor.entries.flatMap { b -> (0 until SfxSynth.FOOTSTEP_VARIANTS).map { SfxSynth.footstep(b, it) } }
        for (name in names) {
            val pcm = SfxSynth.render(name)
            assertNotNull(name, pcm)
            val peak = pcm!!.maxOf { abs(it.toInt()) }
            assertTrue("$name: $peak", peak in 3_000..25_000)
            assertEquals("$name endet stumm", 0, pcm.last() / 300)
        }
        assertNull(SfxSynth.render("gibt-es-nicht"))
    }

    @Test
    fun `ambient sounds are seamless and evenly loud`() {
        for (k in AmbientSound.entries) {
            val pcm = AmbienceSynth.render(k)
            assertEquals("$k stereo", 0, pcm.size % 2)
            var largestJump = 0
            for (i in 2 until pcm.size) largestJump = maxOf(largestJump, abs(pcm[i] - pcm[i - 2]))
            assertTrue("$k: Naht", abs(pcm[0] - pcm[pcm.size - 2]) <= largestJump)
            assertTrue("$k: Spitze", pcm.maxOf { abs(it.toInt()) } < 25_000)
            assertArrayEquals(pcm, AmbienceSynth.render(k))
        }
    }

    @Test
    fun `closer to the fireplace the crackling is louder and a cold fireplace is silent`() {
        val room = Room("r1", "Stube", 10, 8, Palette.ROST)
        val fireplace = Prop("p1", PropType.KAMIN, 1, 1, "Kamin")
        room.props.add(fireplace)
        assertTrue(AmbientSound.FIRE !in Ambience.inRoom(room, 2, 2))
        fireplace.states["an"] = true
        assertTrue(Ambience.inRoom(room, 2, 2)[AmbientSound.FIRE]!! > Ambience.inRoom(room, 8, 6)[AmbientSound.FIRE]!! * 2)
    }

    @Test
    fun `outdoors the area sets the mood and water is heard from nearby`() {
        val map = OutdoorMap()
        val p = Parcel("g1", 0, 0, "Wiese", Palette.NACHT)
        p.setTerrainLocal(3, 3, Terrain.WASSER)
        map.addParcel(p)
        val near = Ambience.outdoors(map, 3, 4)
        assertTrue(AmbientSound.CRICKETS in near && AmbientSound.BIRDS !in near)
        assertTrue(near[AmbientSound.WATER]!! > Ambience.outdoors(map, 8, 8)[AmbientSound.WATER]!!)
        assertTrue(AmbientSound.WATER !in Ambience.outdoors(map, 11, 11))
    }

    @Test
    fun `footsteps match the floor`() {
        assertEquals(Floor.CARPET, Floor.inRoom(Palette.STAHL, onCarpet = true))
        assertEquals(Floor.METAL, Floor.inRoom(Palette.STAHL, onCarpet = false))
        assertEquals(Floor.GRASS, Floor.outdoors(Terrain.BLUMEN))
        assertEquals(Floor.EARTH, Floor.outdoors(Terrain.WEG))
    }
}
