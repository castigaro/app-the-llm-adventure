package com.appsonar.thellmadventure.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathfinderTest {

    private val free = { _: Int, _: Int -> true }

    @Test
    fun `direct path on an open field`() {
        val path = Pathfinder.findPath(10, 10, free, 0 to 0, 3 to 0)
        assertEquals(listOf(1 to 0, 2 to 0, 3 to 0), path)
    }

    @Test
    fun `start equal to goal yields an empty path`() {
        assertTrue(Pathfinder.findPath(10, 10, free, 4 to 4, 4 to 4).isEmpty())
    }

    @Test
    fun `detour around blocked tiles`() {
        // Vertical wall at x=2 with a gap at y=4
        val walkable = { x: Int, y: Int -> x != 2 || y == 4 }
        val path = Pathfinder.findPath(6, 6, walkable, 0 to 0, 4 to 0)
        assertTrue(path.isNotEmpty())
        assertEquals(4 to 0, path.last())
        // The path may cross the wall only through the gap
        path.filter { it.first == 2 }.forEach { assertEquals(4, it.second) }
        // All steps are 4-neighbors
        var prev = 0 to 0
        path.forEach { step ->
            val dist = Math.abs(step.first - prev.first) + Math.abs(step.second - prev.second)
            assertEquals(1, dist)
            prev = step
        }
    }

    @Test
    fun `no path when the goal is walled in`() {
        val walkable = { x: Int, y: Int -> !(x == 4 && y == 4) }
        // Goal itself blocked
        assertTrue(Pathfinder.findPath(10, 10, walkable, 0 to 0, 4 to 4).isEmpty())
        // Goal free, but completely enclosed
        val ring = setOf(3 to 3, 4 to 3, 5 to 3, 3 to 4, 5 to 4, 3 to 5, 4 to 5, 5 to 5)
        val walledIn = { x: Int, y: Int -> (x to y) !in ring }
        assertTrue(Pathfinder.findPath(10, 10, walledIn, 0 to 0, 4 to 4).isEmpty())
    }

    @Test
    fun `findPathAdjacent ends next to the goal`() {
        val blocked = 5 to 5
        val walkable = { x: Int, y: Int -> (x to y) != blocked }
        val path = Pathfinder.findPathAdjacent(10, 10, walkable, 0 to 0, blocked)!!
        assertTrue(path.isNotEmpty())
        val end = path.last()
        val dist = Math.abs(end.first - blocked.first) + Math.abs(end.second - blocked.second)
        assertEquals(1, dist)
    }

    @Test
    fun `findPathAdjacent returns an empty path when already adjacent`() {
        val blocked = 5 to 5
        val walkable = { x: Int, y: Int -> (x to y) != blocked }
        val path = Pathfinder.findPathAdjacent(10, 10, walkable, 5 to 4, blocked)
        assertEquals(emptyList<Pair<Int, Int>>(), path)
    }

    @Test
    fun `findPathAdjacent returns null when the goal is completely enclosed`() {
        val ring = setOf(3 to 3, 4 to 3, 5 to 3, 3 to 4, 4 to 4, 5 to 4, 3 to 5, 4 to 5, 5 to 5)
        val walkable = { x: Int, y: Int -> (x to y) !in ring }
        assertNull(Pathfinder.findPathAdjacent(10, 10, walkable, 0 to 0, 4 to 4))
    }

    @Test
    fun `path runs across negative global coordinates and the parcel seam`() {
        // Two 12-tile parcels side by side: tiles −12..−1 and 0..11.
        val walkable = { _: Int, _: Int -> true }
        val path = Pathfinder.findPath(-12, 0, 12, 12, walkable, -6 to 5, 6 to 5)
        assertEquals(12, path.size)
        assertEquals(6 to 5, path.last())
        // The seam (x = −1 → 0) is no obstacle
        assertTrue(path.contains(0 to 5))
    }

    @Test
    fun `missing parcel acts like a wall`() {
        // Only x in 0..11 is land; west of it is fog (not walkable).
        val walkable = { x: Int, _: Int -> x in 0 until 12 }
        val path = Pathfinder.findPath(-12, 0, 12, 12, walkable, 5 to 5, -3 to 5)
        assertTrue(path.isEmpty())
    }
}
