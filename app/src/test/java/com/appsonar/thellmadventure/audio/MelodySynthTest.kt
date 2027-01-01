package com.appsonar.thellmadventure.audio

import com.appsonar.thellmadventure.world.Chord
import com.appsonar.thellmadventure.world.MelodySpec
import com.appsonar.thellmadventure.world.Note
import com.appsonar.thellmadventure.world.Timbre
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MelodySynthTest {

    private fun spec(id: String = "t", tempo: Int = 90) = MelodySpec(
        id = id, tempoBpm = tempo, timbre = Timbre.WEICH,
        chords = listOf(Chord.C, Chord.AM, Chord.F, Chord.G),
        bass = listOf(48, 45, 41, 43),
        melody = listOf(Note(64, 1), Note(67, 1), Note(0, 1), Note(72, 1)),
    )

    @Test
    fun `gleiche Spec ergibt identisches PCM (deterministisch)`() {
        val a = MelodySynth.render(spec())
        val b = MelodySynth.render(spec())
        assertArrayEquals(a, b)
    }

    @Test
    fun `Schleife besteht aus ganzen Durchgaengen in Stereo`() {
        val spec = spec(tempo = 90)
        val pcm = MelodySynth.render(spec)
        val schlag = MelodySynth.SAMPLE_RATE * 60 / 90
        // 8 Schläge je Durchgang: max(Melodie 4, Akkorde * 2 = 8, 8)
        assertEquals(8, MelodySynth.schlaege(spec))
        assertEquals(8 * MelodySynth.durchgaenge(spec) * schlag * MelodySynth.KANAELE, pcm.size)
        assertTrue("lang genug, um nicht zu nerven", pcm.size / MelodySynth.KANAELE / MelodySynth.SAMPLE_RATE >= 25)
    }

    @Test
    fun `lange KI-Melodien laufen nur einmal und sprengen den Speicher nicht`() {
        val lang = MelodySpec("l", tempoBpm = 60, melody = List(64) { Note(60 + it % 12, 4) })
        assertEquals(64, MelodySynth.schlaege(lang))
        assertEquals(1, MelodySynth.durchgaenge(lang))
    }

    @Test
    fun `alle Melodien sind gleich laut und uebersteuern nicht`() {
        Melodies.BUILTINS.forEach { melody ->
            val pcm = MelodySynth.render(melody)
            val mittel = Math.sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size) / 32768
            assertEquals(melody.id, 0.085, mittel, 0.01)
            assertTrue(melody.id, pcm.maxOf { Math.abs(it.toInt()) } < 31_000)
        }
    }

    @Test
    fun `alle eingebauten Melodien rendern ohne Absturz und mit Inhalt`() {
        Melodies.BUILTINS.forEach { melody ->
            val pcm = MelodySynth.render(melody)
            assertTrue("${melody.id} sollte klingen", pcm.isNotEmpty())
            assertTrue("${melody.id} sollte nicht nur Stille sein", pcm.any { it.toInt() != 0 })
        }
    }

    @Test
    fun `forRoom ist deterministisch fuer dieselbe Raum-Id`() {
        assertEquals(Melodies.forRoom("r7").id, Melodies.forRoom("r7").id)
    }

    @Test
    fun `leere Melodie ergibt trotzdem einen hoerbaren Pad-Loop`() {
        val nurPads = MelodySpec(
            id = "p", tempoBpm = 80, timbre = Timbre.ORGEL,
            chords = listOf(Chord.C, Chord.G), bass = emptyList(), melody = emptyList(),
        )
        val pcm = MelodySynth.render(nurPads)
        assertTrue(pcm.isNotEmpty())
        assertTrue(pcm.any { it.toInt() != 0 })
    }
}
