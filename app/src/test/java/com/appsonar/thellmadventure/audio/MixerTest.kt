package com.appsonar.thellmadventure.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MixerTest {

    private val tone = ShortArray(2000) { 10_000 }

    private fun Mixer.render(seconds: Float): ShortArray {
        val block = ShortArray(2048)
        repeat((seconds * SoundKit.RATE / 1024).toInt()) { fill(block) }
        return block
    }

    private fun ShortArray.level() = maxOf { abs(it.toInt()) }

    private fun mixer() = Mixer().apply { musicVolume = 0.5f; ambienceVolume = 0.5f }

    @Test
    fun `music fades in and holds its volume`() {
        val m = mixer()
        m.music("a", tone)
        assertTrue(m.render(0.3f).level() < 2_500)
        assertEquals(5_000.0, m.render(4f).level().toDouble(), 60.0)
    }

    @Test
    fun `on a switch the sound neither cuts out nor doubles`() {
        val m = mixer()
        m.music("a", tone)
        m.render(4f)
        m.music("b", tone)
        assertEquals("b", m.musicId)
        repeat(8) { assertTrue(m.render(0.3f).level() in 4_500..7_500) }
        assertEquals(5_000.0, m.render(3f).level().toDouble(), 60.0)
    }

    @Test
    fun `speech output ducks and releases again`() {
        val m = mixer()
        m.music("a", tone)
        m.render(4f)
        m.ducked = true
        assertEquals(1_500.0, m.render(1f).level().toDouble(), 60.0)
        m.ducked = false
        assertEquals(5_000.0, m.render(1f).level().toDouble(), 60.0)
    }

    @Test
    fun `ambient sounds disappear when the place no longer has them`() {
        val m = mixer()
        m.ambience(AmbientSound.FIRE, 1f, tone)
        assertTrue(m.render(2f).level() > 4_500)
        m.ambienceOnly(setOf(AmbientSound.WIND))
        assertEquals(0, m.render(2f).level())
    }

    @Test
    fun `fade-out ends in silence and can be resumed`() {
        val m = mixer()
        m.music("a", tone)
        m.render(4f)
        m.fadeOut = true
        m.render(0.5f)
        assertTrue(m.silenced)
        m.fadeOut = false
        assertTrue(m.render(1f).level() > 4_500)
    }
}
