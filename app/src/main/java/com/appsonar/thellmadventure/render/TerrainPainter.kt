package com.appsonar.thellmadventure.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Terrain
import kotlin.math.floor
import kotlin.math.sin

/**
 * Paints the terrain of a whole parcel at once instead of tile by tile:
 * a continuous meadow with soft color changes, on it paths, sand, earth
 * and water as connected areas with rounded edges ([Outline]),
 * on top grass blades, flowers and stones. Everything random follows from the
 * tile coordinate – the image stands still, and neighboring parcels fit
 * together seamlessly.
 */
object TerrainPainter {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private val MEADOW = intArrayOf(0xFF3E7A3E.toInt(), 0xFF7CA84A.toInt())
    private val BLOSSOMS = intArrayOf(0xFFF0B64C.toInt(), 0xFFE88AA4.toInt(), 0xFFF6EED0.toInt(), 0xFF8CCBEA.toInt())

    /** One area layer: color and inset of the edge in tiles (negative = outward). */
    private class Layer(val color: Int, val inset: Float)

    private fun layers(t: Terrain): List<Layer> = when (t) {
        Terrain.WEG -> listOf(Layer(0xFF7D6A3C.toInt(), -0.12f), Layer(0xFFC29C62.toInt(), -0.03f), Layer(0xFFD3B074.toInt(), 0.14f))
        Terrain.SAND -> listOf(Layer(0xFFAF9A60.toInt(), -0.13f), Layer(0xFFE6D19C.toInt(), -0.03f), Layer(0xFFF0DFB0.toInt(), 0.16f))
        Terrain.ERDE -> listOf(Layer(0xFF56422A.toInt(), -0.12f), Layer(0xFF855A38.toInt(), -0.03f), Layer(0xFF95663F.toInt(), 0.15f))
        Terrain.WASSER -> listOf(
            Layer(0xFF8F8250.toInt(), -0.20f), Layer(0xFFDCCB98.toInt(), -0.14f), Layer(0xFF7FC4C4.toInt(), -0.03f),
            Layer(0xFFD2ECEA.toInt(), 0.02f), Layer(0xFF45A0B2.toInt(), 0.07f), Layer(0xFF3486A6.toInt(), 0.20f), Layer(0xFF2A7098.toInt(), 0.36f),
        )
        Terrain.FELS -> listOf(Layer(0xFF4E5A48.toInt(), -0.10f), Layer(0xFF7A7C78.toInt(), 0.02f), Layer(0xFF898A84.toInt(), 0.18f))
        Terrain.GRAS, Terrain.BLUMEN -> emptyList()
    }

    /** From bottom to top: water cuts into sand, paths run over earth. */
    private val ORDER = listOf(Terrain.ERDE, Terrain.SAND, Terrain.WASSER, Terrain.WEG, Terrain.FELS)

    private fun floorMod(a: Int, n: Int): Int = ((a % n) + n) % n

    /** Deterministic, positive scatter value per tile (public for tests). */
    fun hash(tx: Int, ty: Int): Int {
        var h = tx * 73856093 xor ty * 19349663
        h = h xor (h shr 13)
        h *= 0x5bd1e995
        h = h xor (h ushr 15)
        return h and 0x7FFFFFFF
    }

    /** Fixed value in 0..1 from tile and [salt]. */
    private fun z(tx: Int, ty: Int, salt: Int): Float = (hash(tx * 5 + salt * 31, ty * 3 - salt * 17) % 1000) / 1000f

    /**
     * The entire static terrain of a parcel, drawn in
     * world coordinates. [terrainAt] returns null for fog – there the
     * terrain simply continues, and the fog covers it.
     */
    fun drawParcel(canvas: Canvas, parcel: Parcel, terrainAt: (Int, Int) -> Terrain?) {
        val g = Limits.PARCEL
        val ox = parcel.originTx()
        val oy = parcel.originTy()
        fun clamp(v: Int, o: Int) = v.coerceIn(o, o + g - 1)
        fun kind(x: Int, y: Int): Terrain = terrainAt(x, y) ?: terrainAt(clamp(x, ox), clamp(y, oy)) ?: Terrain.GRAS

        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f)) // from here on: 1 = one tile
        // Paint a touch beyond the edge so that no seam remains between parcels.
        val l = ox - OVERHANG; val t = oy - OVERHANG
        val r = ox + g + OVERHANG; val b = oy + g + OVERHANG
        canvas.clipPath(PaintKit.poly(l, t, r, t, r, b, l, b))
        canvas.drawRect(l, t, r, b, meadowPaint)
        for (terrain in ORDER) {
            // Include a two-tile margin: shores toward the neighbor then turn out the same on both sides.
            val rings = Outline.trace(ox - 2, oy - 2, ox + g + 2, oy + g + 2) { x, y -> kind(x, y) == terrain }
            if (rings.isEmpty()) continue
            for (layer in layers(terrain)) {
                val p = Path()
                rings.forEach { ring -> Outline.curve(ring, layer.inset, 0.055f, p::moveTo, p::quadTo); p.close() }
                canvas.drawPath(p, PaintKit.solid(layer.color))
            }
        }
        canvas.restore()

        clutter(canvas, ox, oy, g, ::kind)
    }

    private const val OVERHANG = 0.02f

    /**
     * Meadow as a tiny, repeated color map. Its pattern has two scales –
     * large blots and fine jitter – and joins seamlessly at the edges.
     */
    private val meadowPaint: Paint by lazy {
        val n = 64
        val px = IntArray(n * n) { i ->
            val x = (i % n).toFloat() / n
            val y = (i / n).toFloat() / n
            val value = noise(x, y, 4, 1) * 0.55f + noise(x, y, 10, 2) * 0.28f + noise(x, y, 26, 3) * 0.17f
            PaintKit.mix(MEADOW[0], MEADOW[1], ((value - 0.5f) * 1.35f + 0.5f).coerceIn(0f, 1f))
        }
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            isFilterBitmap = true
            shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                setLocalMatrix(Matrix().apply { setScale(MEADOW_TILES / n, MEADOW_TILES / n) })
            }
        }
    }

    /** This many tiles until the meadow pattern repeats. */
    private const val MEADOW_TILES = 14f

    /** Soft, periodic noise in 0..1 with [fields] support points per edge. */
    private fun noise(x: Float, y: Float, fields: Int, salt: Int): Float {
        val fx = x * fields
        val fy = y * fields
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        fun w(i: Int, j: Int) = z(floorMod(i, fields), floorMod(j, fields), salt + 40)
        fun soft(v: Float) = v * v * (3f - 2f * v)
        val u = soft(fx - x0)
        val v = soft(fy - y0)
        return (w(x0, y0) * (1 - u) + w(x0 + 1, y0) * u) * (1 - v) + (w(x0, y0 + 1) * (1 - u) + w(x0 + 1, y0 + 1) * u) * v
    }

    /** Grass blades, flowers, pebbles, reeds and rocks – strokes of the same kind are batched, which saves draw calls. */
    private fun clutter(canvas: Canvas, ox: Int, oy: Int, g: Int, kind: (Int, Int) -> Terrain) {
        val blades = Array(3) { ArrayList<Float>() }
        val stems = ArrayList<Float>()
        val blossoms = Array(BLOSSOMS.size) { ArrayList<Float>() }
        val middles = ArrayList<Float>()
        val gravelShadow = ArrayList<Float>()
        val gravel = Array(2) { ArrayList<Float>() }

        for (ty in oy until oy + g) for (tx in ox until ox + g) {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            fun px(k: Int, span: Float) = cx + (z(tx, ty, k) - 0.5f) * TW * span
            fun py(k: Int, span: Float) = cy + (z(tx, ty, k + 50) - 0.5f) * TH * span
            when (val t = kind(tx, ty)) {
                Terrain.GRAS, Terrain.BLUMEN -> {
                    val tuft = 2 + hash(tx, ty) % 3
                    for (k in 0 until tuft) {
                        val x = px(k, 0.8f); val y = py(k, 0.8f)
                        val s = 0.8f + z(tx, ty, k + 9) * 0.5f
                        blades[0].addAll(listOf(x - 1.5f, y, x - 4.5f * s, y - 7f * s))
                        blades[1].addAll(listOf(x, y, x + 0.8f, y - 10.5f * s))
                        blades[2].addAll(listOf(x + 1.5f, y, x + 4.8f * s, y - 7.5f * s))
                    }
                    val flowers = if (t == Terrain.BLUMEN) 7 else if (hash(tx + 3, ty) % 8 == 0) 2 else 0
                    for (k in 0 until flowers) {
                        val x = px(k + 20, 0.82f); val y = py(k + 20, 0.8f)
                        val f = hash(tx * 3 + k, ty) % BLOSSOMS.size
                        stems.addAll(listOf(x, y, x, y - 7f))
                        for (a in 0..4) {
                            blossoms[f].add(x + sin(a * 1.257f) * 2.5f)
                            blossoms[f].add(y - 8f + sin(a * 1.257f + 1.571f) * 1.9f)
                        }
                        middles.add(x); middles.add(y - 8f)
                    }
                }
                Terrain.WEG, Terrain.ERDE, Terrain.SAND -> for (k in 0 until 3 + hash(tx, ty + 1) % 3) {
                    val x = px(k, 0.62f); val y = py(k, 0.56f)
                    gravelShadow.add(x - 0.8f); gravelShadow.add(y + 1f)
                    gravel[k % 2].add(x); gravel[k % 2].add(y)
                }
                Terrain.FELS -> {
                    val s = 0.72f + z(tx, ty, 4) * 0.5f
                    PaintKit.dropShadow(canvas, cx, cy, TW * 0.26f * s)
                    PropPainter.chunk(canvas, px(1, 0.12f), py(1, 0.12f) + 4f, s, 0xFF858880.toInt(), moss = hash(tx, ty + 9) % 3 == 0)
                    if (hash(tx + 1, ty) % 2 == 0) PropPainter.chunk(canvas, cx + 30f, cy + 9f, 0.34f, 0xFF7C8078.toInt(), moss = false)
                }
                Terrain.WASSER -> {
                    // Reeds where the shore lies behind the water
                    if (!kind(tx, ty - 1).isWaterLike() && hash(tx * 7, ty) % 3 == 0) {
                        for (k in 0..4) {
                            val x = IsoMath.worldX(tx + 0.25f + k * 0.11f, ty + 0.14f); val y = IsoMath.worldY(tx + 0.25f + k * 0.11f, ty + 0.14f)
                            stems.addAll(listOf(x, y, x + (k - 2) * 1.6f, y - 15f - (k * 7 % 3) * 4f))
                        }
                    }
                    if (hash(tx, ty * 5) % 6 == 0) waterLily(canvas, px(3, 0.3f), py(3, 0.3f))
                }
            }
        }

        fun lines(f: ArrayList<Float>, color: Int, width: Float) { if (f.isNotEmpty()) canvas.drawLines(f.toFloatArray(), PaintKit.line(color, width)) }
        fun points(f: ArrayList<Float>, color: Int, width: Float) { if (f.isNotEmpty()) canvas.drawPoints(f.toFloatArray(), PaintKit.line(color, width)) }
        lines(blades[0], 0xFF3F7A3C.toInt(), 1.7f)
        lines(blades[2], 0xFF64A04A.toInt(), 1.7f)
        lines(blades[1], 0xFF93C260.toInt(), 1.7f)
        lines(stems, 0xFF4B8A44.toInt(), 1.5f)
        blossoms.forEachIndexed { i, f -> points(f, BLOSSOMS[i], 3.4f) }
        points(middles, 0xFFFFF0B0.toInt(), 2.6f)
        points(gravelShadow, 0x46301C10, 5f)
        points(gravel[0], 0xFFD8C6A0.toInt(), 4.2f)
        points(gravel[1], 0xFFAE9A78.toInt(), 3.6f)
    }

    private fun Terrain.isWaterLike() = this == Terrain.WASSER

    private fun waterLily(canvas: Canvas, x: Float, y: Float) {
        for ((dx, dy, r) in listOf(Triple(0f, 0f, 10f), Triple(15f, 4f, 7.5f), Triple(-9f, 7f, 6.5f))) {
            canvas.drawOval(x + dx - r, y + dy - r * 0.48f, x + dx + r, y + dy + r * 0.48f, PaintKit.solid(0xFF3E8A4A.toInt()))
            canvas.drawOval(x + dx - r * 0.72f, y + dy - r * 0.38f, x + dx + r * 0.82f, y + dy + r * 0.30f, PaintKit.solid(0xFF57A558.toInt()))
        }
        for (k in 0..5) {
            val w = k * 1.047f
            canvas.drawCircle(x + 2f + sin(w) * 2.8f, y - 3f + sin(w + 1.571f) * 1.9f, 2.1f, PaintKit.solid(0xFFF6D8E4.toInt()))
        }
        canvas.drawCircle(x + 2f, y - 3.4f, 1.5f, PaintKit.solid(0xFFFFE07A.toInt()))
    }
}
