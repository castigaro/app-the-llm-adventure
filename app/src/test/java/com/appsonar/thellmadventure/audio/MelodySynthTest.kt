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
    fun `same spec yields identical PCM (deterministic)`() {
        val a = MelodySynth.render(spec())
        val b = MelodySynth.render(spec())
        assertArrayEquals(a, b)
    }

    @Test
    fun `loop consists of whole passes in stereo`() {
        val spec = spec(tempo = 90)
        val pcm = MelodySynth.render(spec)
        val beat = MelodySynth.SAMPLE_RATE * 60 / 90
        // 8 beats per pass: max(melody 4, chords * 2 = 8, 8)
        assertEquals(8, MelodySynth.hits(spec))
        assertEquals(8 * MelodySynth.passes(spec) * beat * MelodySynth.CHANNELS, pcm.size)
        assertTrue("lang genug, um nicht zu nerven", pcm.size / MelodySynth.CHANNELS / MelodySynth.SAMPLE_RATE >= 25)
    }

    @Test
    fun `long AI melodies play only once and do not overflow the memory`() {
        val longSpec = MelodySpec("l", tempoBpm = 60, melody = List(64) { Note(60 + it % 12, 4) })
        assertEquals(64, MelodySynth.hits(longSpec))
        assertEquals(1, MelodySynth.passes(longSpec))
    }

    @Test
    fun `all melodies are equally loud and do not clip`() {
        Melodies.BUILTINS.forEach { melody ->
            val pcm = MelodySynth.render(melody)
            val mean = Math.sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size) / 32768
            assertEquals(melody.id, 0.085, mean, 0.01)
            assertTrue(melody.id, pcm.maxOf { Math.abs(it.toInt()) } < 31_000)
        }
    }

    @Test
    fun `all built-in melodies render without crashing and with content`() {
        Melodies.BUILTINS.forEach { melody ->
            val pcm = MelodySynth.render(melody)
            assertTrue("${melody.id} sollte klingen", pcm.isNotEmpty())
            assertTrue("${melody.id} sollte nicht nur Stille sein", pcm.any { it.toInt() != 0 })
        }
    }

    @Test
    fun `forRoom is deterministic for the same room id`() {
        assertEquals(Melodies.forRoom("r7").id, Melodies.forRoom("r7").id)
    }

    @Test
    fun `empty melody still yields an audible pad loop`() {
        val padsOnly = MelodySpec(
            id = "p", tempoBpm = 80, timbre = Timbre.ORGEL,
            chords = listOf(Chord.C, Chord.G), bass = emptyList(), melody = emptyList(),
        )
        val pcm = MelodySynth.render(padsOnly)
        assertTrue(pcm.isNotEmpty())
        assertTrue(pcm.any { it.toInt() != 0 })
    }
}
