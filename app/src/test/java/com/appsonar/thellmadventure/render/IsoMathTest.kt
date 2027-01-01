package com.appsonar.thellmadventure.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IsoMathTest {

    @Test
    fun `tile to world and back is lossless`() {
        for (tx in -3..20) {
            for (ty in -3..20) {
                val fx = tx + 0.5f
                val fy = ty + 0.5f
                val wx = IsoMath.worldX(fx, fy)
                val wy = IsoMath.worldY(fx, fy)
                assertEquals(fx, IsoMath.tileX(wx, wy), 0.0001f)
                assertEquals(fy, IsoMath.tileY(wx, wy), 0.0001f)
            }
        }
    }

    @Test
    fun `pickTile hits the tile under its center`() {
        for (tx in 0 until 14) {
            for (ty in 0 until 10) {
                val wx = IsoMath.tileCenterX(tx, ty)
                val wy = IsoMath.tileCenterY(tx, ty)
                assertEquals(tx to ty, IsoMath.pickTile(wx, wy, 14, 10))
            }
        }
    }

    @Test
    fun `pickTile returns null outside the room`() {
        // Point to the left of tile (0,0): negative tile coordinate
        val wx = IsoMath.tileCenterX(0, 0) - IsoMath.TILE_W
        val wy = IsoMath.tileCenterY(0, 0)
        assertNull(IsoMath.pickTile(wx, wy, 14, 10))
        // Point beyond the last tile
        assertNull(IsoMath.pickTile(IsoMath.tileCenterX(14, 10), IsoMath.tileCenterY(14, 10), 14, 10))
    }

    @Test
    fun `draw order sorts back before front`() {
        // (0,0) lies behind (1,0)
        assertTrue(IsoMath.drawOrder(0, 0, 1, 0) < 0)
        // Same sum: smaller ty first
        assertTrue(IsoMath.drawOrder(2, 0, 0, 2) < 0)
        // Identical: stable
        assertEquals(0, IsoMath.drawOrder(3, 4, 3, 4))
        // (5,5) lies in front of (1,1)
        assertTrue(IsoMath.drawOrder(5, 5, 1, 1) > 0)
    }

    @Test
    fun `room bounds enclose all tile centers`() {
        val w = 14
        val h = 10
        for (tx in 0 until w) {
            for (ty in 0 until h) {
                val wx = IsoMath.tileCenterX(tx, ty)
                val wy = IsoMath.tileCenterY(tx, ty)
                assertTrue(wx >= IsoMath.roomMinX(h))
                assertTrue(wx <= IsoMath.roomMaxX(w))
                assertTrue(wy >= IsoMath.roomMinY())
                assertTrue(wy <= IsoMath.roomMaxY(w, h))
            }
        }
    }

    @Test
    fun `area bounds also enclose negative tiles`() {
        val minTx = -12
        val minTy = -12
        val maxTx = 12
        val maxTy = 12
        for (tx in minTx until maxTx) {
            for (ty in minTy until maxTy) {
                val wx = IsoMath.tileCenterX(tx, ty)
                val wy = IsoMath.tileCenterY(tx, ty)
                assertTrue(wx >= IsoMath.boundsMinX(minTx, maxTy))
                assertTrue(wx <= IsoMath.boundsMaxX(maxTx, minTy))
                assertTrue(wy >= IsoMath.boundsMinY(minTx, minTy))
                assertTrue(wy <= IsoMath.boundsMaxY(maxTx, maxTy))
            }
        }
    }

    @Test
    fun `visibleTileRange encloses all tiles in the camera viewport`() {
        // Viewport around the origin, including negative tiles
        val range = IsoMath.visibleTileRange(-500f, -300f, 500f, 300f)
        for (tx in -4..4) {
            for (ty in -4..4) {
                val wx = IsoMath.tileCenterX(tx, ty)
                val wy = IsoMath.tileCenterY(tx, ty)
                if (wx in -500f..500f && wy in -300f..300f) {
                    assertTrue("($tx,$ty) muss im Bereich liegen", tx in range[0] until range[2])
                    assertTrue("($tx,$ty) muss im Bereich liegen", ty in range[1] until range[3])
                }
            }
        }
    }

    @Test
    fun `pickTileUnbounded also returns negative tiles`() {
        val wx = IsoMath.tileCenterX(-7, 3)
        val wy = IsoMath.tileCenterY(-7, 3)
        assertEquals(-7 to 3, IsoMath.pickTileUnbounded(wx, wy))
    }
}
