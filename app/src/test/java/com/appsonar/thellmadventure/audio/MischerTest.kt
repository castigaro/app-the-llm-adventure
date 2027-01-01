package com.appsonar.thellmadventure.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MischerTest {

    private val ton = ShortArray(2000) { 10_000 }

    private fun Mischer.laufe(sekunden: Float): ShortArray {
        val block = ShortArray(2048)
        repeat((sekunden * Klang.RATE / 1024).toInt()) { fuellen(block) }
        return block
    }

    private fun ShortArray.laut() = maxOf { abs(it.toInt()) }

    private fun mischer() = Mischer().apply { musikLautstaerke = 0.5f; umgebungLautstaerke = 0.5f }

    @Test
    fun `Musik blendet ein und haelt ihre Lautstaerke`() {
        val m = mischer()
        m.musik("a", ton)
        assertTrue(m.laufe(0.3f).laut() < 2_500)
        assertEquals(5_000.0, m.laufe(4f).laut().toDouble(), 60.0)
    }

    @Test
    fun `beim Wechsel bricht der Klang weder ab noch verdoppelt er sich`() {
        val m = mischer()
        m.musik("a", ton)
        m.laufe(4f)
        m.musik("b", ton)
        assertEquals("b", m.musikId)
        repeat(8) { assertTrue(m.laufe(0.3f).laut() in 4_500..7_500) }
        assertEquals(5_000.0, m.laufe(3f).laut().toDouble(), 60.0)
    }

    @Test
    fun `Sprachausgabe daempft und gibt wieder frei`() {
        val m = mischer()
        m.musik("a", ton)
        m.laufe(4f)
        m.gedaempft = true
        assertEquals(1_500.0, m.laufe(1f).laut().toDouble(), 60.0)
        m.gedaempft = false
        assertEquals(5_000.0, m.laufe(1f).laut().toDouble(), 60.0)
    }

    @Test
    fun `Dauerklaenge verschwinden wenn der Ort sie nicht mehr hat`() {
        val m = mischer()
        m.umgebung(Dauerklang.FEUER, 1f, ton)
        assertTrue(m.laufe(2f).laut() > 4_500)
        m.umgebungNur(setOf(Dauerklang.WIND))
        assertEquals(0, m.laufe(2f).laut())
    }

    @Test
    fun `Ausblenden endet in Stille und laesst sich fortsetzen`() {
        val m = mischer()
        m.musik("a", ton)
        m.laufe(4f)
        m.ausblenden = true
        m.laufe(0.5f)
        assertTrue(m.verstummt)
        m.ausblenden = false
        assertTrue(m.laufe(1f).laut() > 4_500)
    }
}
