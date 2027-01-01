package com.appsonar.thellmadventure.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UmrissTest {

    private fun ringe(vararg zeilen: String) =
        Umriss.finden(0, 0, zeilen[0].length, zeilen.size) { x, y -> zeilen[y][x] == '#' }

    @Test
    fun `eine Kachel hat vier Schritte und schliesst sich`() {
        val ring = ringe("...", ".#.", "...").single()
        assertEquals(4, ring.size)
        assertEquals(0, ring.dx.sum())
        assertEquals(0, ring.dy.sum())
    }

    @Test
    fun `zusammenhaengende Flaeche ergibt einen Ring ohne innere Kanten`() {
        assertEquals(10, ringe("###", ".#.").single().size)
    }

    @Test
    fun `nur an der Ecke beruehrende Kacheln bleiben getrennt`() {
        assertEquals(listOf(4, 4), ringe("#.", ".#").map { it.size })
        assertEquals(listOf(4, 4), ringe(".#", "#.").map { it.size })
    }

    @Test
    fun `ein Loch bekommt einen eigenen Ring`() {
        assertEquals(listOf(12, 4), ringe("###", "#.#", "###").map { it.size }.sortedDescending())
    }

    @Test
    fun `Flaeche liegt immer rechts der Laufrichtung`() {
        val zeilen = arrayOf("##..", ".###", "..#.")
        for (r in ringe(*zeilen)) for (i in 0 until r.size) {
            // Halb voran, halb nach rechts: dort muss eine Kachel der Fläche liegen.
            val x = Math.floor(r.x[i] + r.dx[i] * 0.5 - r.dy[i] * 0.5).toInt()
            val y = Math.floor(r.y[i] + r.dy[i] * 0.5 + r.dx[i] * 0.5).toInt()
            assertEquals('#', zeilen[y][x])
        }
    }

    @Test
    fun `Ufer zweier Parzellen treffen sich an der Naht genau`() {
        // Ein Fluss quer über x = 12; jede Parzelle sieht zwei Kacheln des Nachbarn mit.
        fun fluss(x: Int, y: Int) = y in 4..6
        fun punkte(x0: Int, x1: Int): Set<Pair<Int, Int>> {
            val p = HashSet<Pair<Int, Int>>()
            fun merke(x: Float, y: Float) { if (x in 11f..13f) p.add((x * 1000).toInt() to (y * 1000).toInt()) }
            Umriss.finden(x0, 0, x1, 12, ::fluss).forEach { r -> Umriss.kurve(r, 0.07f, 0.05f, ::merke) { a, b, x, y -> merke(a, b); merke(x, y) } }
            return p
        }
        val links = punkte(-2, 14)
        assertTrue(links.size > 6)
        assertEquals(links, punkte(10, 26))
    }
}
