package com.appsonar.thellmadventure.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainPainterTest {

    @Test
    fun `tile hash is deterministic`() {
        assertEquals(TerrainPainter.hash(3, 7), TerrainPainter.hash(3, 7))
        assertEquals(TerrainPainter.hash(-12, 5), TerrainPainter.hash(-12, 5))
    }

    @Test
    fun `tile hash is never negative, even for negative coordinates`() {
        for (tx in -30..30 step 7) {
            for (ty in -30..30 step 5) {
                assertTrue("hash($tx,$ty) muss >= 0 sein", TerrainPainter.hash(tx, ty) >= 0)
            }
        }
    }

    @Test
    fun `neighboring tiles scatter differently`() {
        // No strict distribution test – only: not all neighbors identical.
        val values = (0..8).map { TerrainPainter.hash(it % 3, it / 3) }.toSet()
        assertTrue("Nachbar-Hashes dürfen nicht kollabieren", values.size > 5)
    }
}
