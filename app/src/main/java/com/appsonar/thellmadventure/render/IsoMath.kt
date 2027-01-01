package com.appsonar.thellmadventure.render

import kotlin.math.floor

/**
 * Pure isometric math (2:1 diamonds), deliberately without Android imports –
 * so that it stays testable as a fast JVM unit test.
 *
 * Coordinate systems:
 *  - Tile (tx, ty): the column axis runs toward the "lower right", the row axis
 *    toward the "lower left". The center of tile (i, j) is (i+0.5, j+0.5).
 *  - World (wx, wy): pixels in unzoomed world space; origin at the top
 *    room corner (tile 0,0).
 *  - Screen: world minus camera position, times zoom, plus viewport center
 *    (done by the [Camera] or the canvas transformation in the IsoView).
 */
object IsoMath {

    const val TILE_W = 128f
    const val TILE_H = 64f

    /** Wall height in world pixels (north/west wall rises upward). */
    const val WALL_H = TILE_H * 1.8f

    fun worldX(tx: Float, ty: Float): Float = (tx - ty) * (TILE_W / 2f)

    fun worldY(tx: Float, ty: Float): Float = (tx + ty) * (TILE_H / 2f)

    fun tileX(wx: Float, wy: Float): Float = (wx / (TILE_W / 2f) + wy / (TILE_H / 2f)) / 2f

    fun tileY(wx: Float, wy: Float): Float = (wy / (TILE_H / 2f) - wx / (TILE_W / 2f)) / 2f

    /** World position of the center of tile (tx, ty). */
    fun tileCenterX(tx: Int, ty: Int): Float = worldX(tx + 0.5f, ty + 0.5f)

    fun tileCenterY(tx: Int, ty: Int): Float = worldY(tx + 0.5f, ty + 0.5f)

    /** Integer tile under a world point, or null outside the room. */
    fun pickTile(wx: Float, wy: Float, roomW: Int, roomH: Int): Pair<Int, Int>? {
        val tx = floor(tileX(wx, wy)).toInt()
        val ty = floor(tileY(wx, wy)).toInt()
        return if (tx in 0 until roomW && ty in 0 until roomH) tx to ty else null
    }

    /** Integer tile under a world point – without bounds (outdoor map). */
    fun pickTileUnbounded(wx: Float, wy: Float): Pair<Int, Int> =
        floor(tileX(wx, wy)).toInt() to floor(tileY(wx, wy)).toInt()

    /**
     * Painter's algorithm: entities with a smaller tile sum lie "behind"
     * and are drawn first; on a tie the smaller ty wins.
     * Negative = draw a before b.
     */
    fun drawOrder(aTx: Int, aTy: Int, bTx: Int, bTy: Int): Int {
        val sum = (aTx + aTy).compareTo(bTx + bTy)
        return if (sum != 0) sum else aTy.compareTo(bTy)
    }

    // Room bounds in world coordinates (bounding box of all four floor corners).

    fun roomMinX(roomH: Int): Float = worldX(0f, roomH.toFloat())

    fun roomMaxX(roomW: Int): Float = worldX(roomW.toFloat(), 0f)

    /** Top edge including wall height. */
    fun roomMinY(): Float = -WALL_H

    fun roomMaxY(roomW: Int, roomH: Int): Float = worldY(roomW.toFloat(), roomH.toFloat())

    // Bounds of an arbitrary tile range [minTx..maxTxExcl) × [minTy..maxTyExcl)
    // in world coordinates – the extremes lie at the four corner tiles of the diamond.

    fun boundsMinX(minTx: Int, maxTyExcl: Int): Float = worldX(minTx.toFloat(), maxTyExcl.toFloat())

    fun boundsMaxX(maxTxExcl: Int, minTy: Int): Float = worldX(maxTxExcl.toFloat(), minTy.toFloat())

    fun boundsMinY(minTx: Int, minTy: Int): Float = worldY(minTx.toFloat(), minTy.toFloat())

    fun boundsMaxY(maxTxExcl: Int, maxTyExcl: Int): Float = worldY(maxTxExcl.toFloat(), maxTyExcl.toFloat())

    /**
     * Tile range that fully encloses a world rectangle (camera
     * viewport): [minTx, minTy, maxTxExcl, maxTyExcl]. Basis of
     * frustum culling – only these tiles are drawn. [padTiles]
     * adds margin for tall sprites/buildings that reach into the viewport.
     */
    fun visibleTileRange(
        minWx: Float, minWy: Float, maxWx: Float, maxWy: Float,
        padTiles: Int = 3,
    ): IntArray {
        val corners = arrayOf(
            tileX(minWx, minWy) to tileY(minWx, minWy),
            tileX(maxWx, minWy) to tileY(maxWx, minWy),
            tileX(minWx, maxWy) to tileY(minWx, maxWy),
            tileX(maxWx, maxWy) to tileY(maxWx, maxWy),
        )
        val minTx = floor(corners.minOf { it.first }).toInt() - padTiles
        val maxTx = floor(corners.maxOf { it.first }).toInt() + 1 + padTiles
        val minTy = floor(corners.minOf { it.second }).toInt() - padTiles
        val maxTy = floor(corners.maxOf { it.second }).toInt() + 1 + padTiles
        return intArrayOf(minTx, minTy, maxTx, maxTy)
    }
}
