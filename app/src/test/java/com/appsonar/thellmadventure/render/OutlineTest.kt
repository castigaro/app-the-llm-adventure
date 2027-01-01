package com.appsonar.thellmadventure.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineTest {

    private fun rings(vararg lines: String) =
        Outline.trace(0, 0, lines[0].length, lines.size) { x, y -> lines[y][x] == '#' }

    @Test
    fun `a single tile has four steps and closes`() {
        val ring = rings("...", ".#.", "...").single()
        assertEquals(4, ring.size)
        assertEquals(0, ring.dx.sum())
        assertEquals(0, ring.dy.sum())
    }

    @Test
    fun `a connected area yields one ring without inner edges`() {
        assertEquals(10, rings("###", ".#.").single().size)
    }

    @Test
    fun `tiles touching only at a corner stay separate`() {
        assertEquals(listOf(4, 4), rings("#.", ".#").map { it.size })
        assertEquals(listOf(4, 4), rings(".#", "#.").map { it.size })
    }

    @Test
    fun `a hole gets its own ring`() {
        assertEquals(listOf(12, 4), rings("###", "#.#", "###").map { it.size }.sortedDescending())
    }

    @Test
    fun `the area always lies to the right of the direction of travel`() {
        val lines = arrayOf("##..", ".###", "..#.")
        for (r in rings(*lines)) for (i in 0 until r.size) {
            // Half ahead, half to the right: a tile of the area must lie there.
            val x = Math.floor(r.x[i] + r.dx[i] * 0.5 - r.dy[i] * 0.5).toInt()
            val y = Math.floor(r.y[i] + r.dy[i] * 0.5 + r.dx[i] * 0.5).toInt()
            assertEquals('#', lines[y][x])
        }
    }

    @Test
    fun `shores of two parcels meet exactly at the seam`() {
        // A river across x = 12; each parcel also sees two tiles of its neighbor.
        fun river(x: Int, y: Int) = y in 4..6
        fun points(x0: Int, x1: Int): Set<Pair<Int, Int>> {
            val p = HashSet<Pair<Int, Int>>()
            fun record(x: Float, y: Float) { if (x in 11f..13f) p.add((x * 1000).toInt() to (y * 1000).toInt()) }
            Outline.trace(x0, 0, x1, 12, ::river).forEach { r -> Outline.curve(r, 0.07f, 0.05f, ::record) { a, b, x, y -> record(a, b); record(x, y) } }
            return p
        }
        val left = points(-2, 14)
        assertTrue(left.size > 6)
        assertEquals(left, points(10, 26))
    }
}
