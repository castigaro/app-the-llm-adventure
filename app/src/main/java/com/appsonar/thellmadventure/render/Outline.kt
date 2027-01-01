package com.appsonar.thellmadventure.render

/**
 * Outlines of connected tile areas (lake, path, sandbank) – pure
 * computation without Android, so that it stays testable as a fast JVM test.
 *
 * Instead of painting every tile separately, [trace] runs around the outside once.
 * This yields shores and path edges without jagged steps and without seams between tiles.
 */
object Outline {

    /**
     * A closed loop in unit steps over the tile grid; the area lies
     * to the right in walking direction (y points down). [x]/[y] are
     * the grid points, [dx]/[dy] the direction of the step that starts there.
     */
    class Ring(val x: IntArray, val y: IntArray, val dx: IntArray, val dy: IntArray) {
        val size get() = x.size
    }

    /** All loops (outer ones and around holes) of the tiles in the rectangle for which [inside] holds. */
    fun trace(x0: Int, y0: Int, x1: Int, y1: Int, inside: (Int, Int) -> Boolean): List<Ring> {
        val w = x1 - x0
        fun present(x: Int, y: Int) = x in x0 until x1 && y in y0 until y1 && inside(x, y)

        // Open steps per start point: bit 0..3 = east, south, west, north.
        val open = IntArray((w + 1) * (y1 - y0 + 1))
        fun idx(x: Int, y: Int) = (y - y0) * (w + 1) + (x - x0)
        for (ty in y0 until y1) for (tx in x0 until x1) {
            if (!present(tx, ty)) continue
            if (!present(tx, ty - 1)) open[idx(tx, ty)] = open[idx(tx, ty)] or 1
            if (!present(tx + 1, ty)) open[idx(tx + 1, ty)] = open[idx(tx + 1, ty)] or 2
            if (!present(tx, ty + 1)) open[idx(tx + 1, ty + 1)] = open[idx(tx + 1, ty + 1)] or 4
            if (!present(tx - 1, ty)) open[idx(tx, ty + 1)] = open[idx(tx, ty + 1)] or 8
        }

        val rings = ArrayList<Ring>()
        for (start in open.indices) {
            while (open[start] != 0) {
                val xs = ArrayList<Int>()
                val ys = ArrayList<Int>()
                val rs = ArrayList<Int>()
                var x = x0 + start % (w + 1)
                var y = y0 + start / (w + 1)
                val first = Integer.numberOfTrailingZeros(open[start])
                var direction = first
                while (true) {
                    val i = idx(x, y)
                    open[i] = open[i] and (1 shl direction).inv()
                    xs.add(x); ys.add(y); rs.add(direction)
                    x += DX[direction]
                    y += DY[direction]
                    // At corners where two areas only touch: turn right,
                    // then both stay separate. The first step closes the ring.
                    val home = idx(x, y) == start
                    val next = open[idx(x, y)] or (if (home) 1 shl first else 0)
                    direction = TURNS.map { (direction + it) % 4 }.first { next and (1 shl it) != 0 }
                    if (home && direction == first) break
                }
                rings.add(Ring(xs.toIntArray(), ys.toIntArray(), rs.map { DX[it] }.toIntArray(), rs.map { DY[it] }.toIntArray()))
            }
        }
        return rings
    }

    /** Order when walking on: right, straight ahead, left. */
    private val TURNS = intArrayOf(1, 0, 3)
    private val DX = intArrayOf(1, 0, -1, 0)
    private val DY = intArrayOf(0, 1, 0, -1)

    /**
     * Emits a ring as a smooth curve: [start] once, then per grid point
     * an arc with a control point. [inset] moves the edge inward (negative:
     * outward), [jitter] wobbles it by a fixed amount per grid point – so
     * neighboring parcels meet exactly.
     */
    fun curve(
        ring: Ring, inset: Float, jitter: Float,
        start: (Float, Float) -> Unit,
        arch: (Float, Float, Float, Float) -> Unit,
    ) {
        val n = ring.size
        fun centerX(i: Int) = ring.x[i] + ring.dx[i] * 0.5f - ring.dy[i] * inset
        fun centerY(i: Int) = ring.y[i] + ring.dy[i] * 0.5f + ring.dx[i] * inset
        start(centerX(0), centerY(0))
        for (k in 1..n) {
            val i = k % n
            val v = (i + n - 1) % n
            val corner = ring.dx[i] != ring.dx[v] || ring.dy[i] != ring.dy[v]
            val nx = -(ring.dy[i] + if (corner) ring.dy[v] else 0)
            val ny = ring.dx[i] + if (corner) ring.dx[v] else 0
            arch(
                ring.x[i] + nx * inset + scatter(ring.x[i], ring.y[i], 1) * jitter,
                ring.y[i] + ny * inset + scatter(ring.x[i], ring.y[i], 2) * jitter,
                centerX(i), centerY(i),
            )
        }
    }

    /** Fixed random value in -1..1 per grid point. */
    fun scatter(x: Int, y: Int, salt: Int): Float =
        (TerrainPainter.hash(x * 3 + salt * 101, y * 7 - salt * 57) % 2001) / 1000f - 1f
}
