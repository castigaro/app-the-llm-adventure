package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Picture
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.SLOT_COLORS
import com.appsonar.thellmadventure.world.Terrain
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * What on the map only changes when new parcels are uncovered:
 * water tiles, fog wisps and the places where the world continues. Collected
 * once per map state, so that not every frame searches all tiles.
 */
class MapDecor(map: OutdoorMap) {

    val water = ArrayList<Pair<Int, Int>>()

    /** Per wisp: x, y, radius, opacity, phase. */
    val fog: FloatArray

    /** Walkable edge tiles behind which the world is still missing (centre x/y). */
    val border: FloatArray

    init {
        val b = map.bounds()
        val n = ArrayList<Float>()
        val g = ArrayList<Float>()
        for (ty in b[1] - RINGS until b[3] + RINGS) for (tx in b[0] - RINGS until b[2] + RINGS) {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            if (map.parcelForTile(tx, ty) != null) {
                if (map.terrainAt(tx, ty) == Terrain.WASSER) water.add(tx to ty)
                if (map.frontierAt(tx, ty) != null) { g.add(cx); g.add(cy) }
                continue
            }
            val distance = landDistance(map, tx, ty) ?: continue
            val z = (TerrainPainter.hash(tx, ty) % 1000) / 1000f
            val phase = z * 6.28f
            when (distance) {
                1 -> {
                    n.addAll(listOf(cx, cy, IsoMath.TILE_W * (0.74f + z * 0.20f), 225f, phase))
                    // Cover the land edge itself: a wisp halfway over the neighbouring tile
                    for ((dx, dy) in NEIGHBORS) if (map.parcelForTile(tx + dx, ty + dy) != null) {
                        n.addAll(
                            listOf(
                                cx + (IsoMath.tileCenterX(tx + dx, ty + dy) - cx) * 0.62f, cy + (IsoMath.tileCenterY(tx + dx, ty + dy) - cy) * 0.62f,
                                IsoMath.TILE_W * (0.60f + z * 0.16f), 190f, phase + 2f,
                            ),
                        )
                    }
                }
                2 -> n.addAll(listOf(cx, cy, IsoMath.TILE_W * (0.84f + z * 0.2f), 170f, phase))
                else -> if (z > 0.35f) n.addAll(listOf(cx, cy, IsoMath.TILE_W * 1.05f, 96f, phase))
            }
        }
        fog = n.toFloatArray()
        border = g.toFloatArray()
    }

    /** Tile distance to the nearest uncovered land (1..[RINGS]), otherwise null. */
    private fun landDistance(map: OutdoorMap, tx: Int, ty: Int): Int? {
        for (d in 1..RINGS) for (dy in -d..d) for (dx in -d..d) {
            if (max(abs(dx), abs(dy)) != d || abs(dx) + abs(dy) > d + 1) continue
            if (map.parcelForTile(tx + dx, ty + dy) != null) return d
        }
        return null
    }

    private companion object {
        const val RINGS = 3
        val NEIGHBORS = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    }
}

/**
 * Paints the outdoor map in world coordinates: terrain (detail in
 * [TerrainPainter]), fog behind which the world only comes into being, and
 * buildings as iso bodies. Outdoors there are no walls – the map fades out
 * into the fog.
 *
 * The canvas is already camera-transformed when called (IsoView). Terrain
 * and buildings are each recorded once into a [Picture]; what stays animated
 * is water, fog and the sparks at the border to the unknown.
 */
object MapRenderer {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private const val ROOF = 0xFF9A4E3C.toInt()
    private const val FOG = 0xFFC6C2E4.toInt()

    /** Static terrain of ONE parcel – for the Picture recording of the IsoView. */
    fun drawParcelStatic(canvas: Canvas, map: OutdoorMap, parcel: Parcel) =
        TerrainPainter.drawParcel(canvas, parcel, map::terrainAt)

    private val waves = arrayOf(Path(), Path())

    /** Travelling wave crests in the visible area; true if water is visible. */
    fun drawWaterGlint(canvas: Canvas, decor: MapDecor, range: IntArray, timeMs: Long): Boolean {
        waves.forEach { it.rewind() }
        var visible = false
        for ((tx, ty) in decor.water) {
            if (tx < range[0] || tx >= range[2] || ty < range[1] || ty >= range[3]) continue
            visible = true
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            val h = TerrainPainter.hash(tx, ty)
            for (i in 0..1) {
                val t = timeMs / 1100f + h % 7 + i * 2.1f
                val y = cy + sin(t) * TH * 0.09f + (i - 0.5f) * TH * 0.32f
                val x = cx + sin(t * 0.6f) * TW * 0.05f + (i - 0.5f) * TW * 0.14f
                val half = TW * (0.13f + 0.05f * sin(t * 1.3f))
                waves[(h + i) % 2].apply {
                    moveTo(x - half, y)
                    quadTo(x - half * 0.5f, y - 3.6f, x, y)
                    quadTo(x + half * 0.5f, y + 3.6f, x + half, y)
                }
            }
        }
        if (visible) {
            canvas.drawPath(waves[0], PaintKit.line(0x6EE4F8FF, 1.9f))
            canvas.drawPath(waves[1], PaintKit.line(0x3CE4F8FF, 2.6f))
        }
        return visible
    }

    /** Glow and sparks where a step into the fog uncovers new land. */
    fun drawBorder(canvas: Canvas, decor: MapDecor, view: FloatArray, timeMs: Long, moving: Boolean): Boolean {
        var visible = false
        for (i in decor.border.indices step 2) {
            val x = decor.border[i]
            val y = decor.border[i + 1]
            if (outside(view, x, y, TW)) continue
            visible = true
            val pulse = if (moving) sin(timeMs / 800f + i * 0.9f) else 0f
            PaintKit.blot(canvas, x, y, TW * 0.52f, TH * 0.50f, PaintKit.withAlpha(0xFFCFC4FF.toInt(), (64 + 22 * pulse).toInt()))
            if (moving && (i / 2) % 2 == 0) Particles.sparks(canvas, x, y + 6f, TW * 0.16f, TH * 1.0f, 2, timeMs + i * 431L, 0xFFE2D8FF.toInt(), 3200f)
        }
        return visible
    }

    /** Drifting fog banks in front of the unknown – AFTER the entities, they shroud everything at the edge. */
    fun drawFog(canvas: Canvas, decor: MapDecor, view: FloatArray, timeMs: Long): Boolean {
        var visible = false
        val n = decor.fog
        for (i in n.indices step 5) {
            val r = n[i + 2]
            if (outside(view, n[i], n[i + 1], r)) continue
            visible = true
            val x = n[i] + sin(timeMs / 5200f + n[i + 4]) * TW * 0.12f
            val y = n[i + 1] + sin(timeMs / 6900f + n[i + 4] * 1.7f) * TH * 0.10f
            PaintKit.blot(canvas, x, y, r, r * 0.60f, PaintKit.withAlpha(FOG, n[i + 3].toInt()))
        }
        return visible
    }

    private fun outside(view: FloatArray, x: Float, y: Float, r: Float) =
        x + r < view[0] || x - r > view[2] || y + r < view[1] || y - r > view[3]

    /** Wall height of a building style in world pixels. */
    private fun wallHeight(style: BuildingStyle): Float = when (style) {
        BuildingStyle.HUETTE -> TH * 1.2f
        BuildingStyle.HAUS -> TH * 1.6f
        BuildingStyle.TURM -> TH * 2.6f
        BuildingStyle.SCHEUNE -> TH * 1.4f
    }

    private fun roofHeight(style: BuildingStyle): Float = when (style) {
        BuildingStyle.HUETTE -> TH * 0.7f
        BuildingStyle.HAUS -> TH * 0.9f
        BuildingStyle.TURM -> 0f
        BuildingStyle.SCHEUNE -> TH * 0.8f
    }

    /** Total height (for label position and hit test). */
    fun totalHeight(style: BuildingStyle): Float = wallHeight(style) + roofHeight(style)

    // ---- Buildings ----------------------------------------------------------------

    private data class BuildKind(val style: BuildingStyle, val w: Int, val h: Int, val color: Int, val closed: Boolean, val isNew: Boolean, val pattern: Int)

    private val buildingCache = object : LinkedHashMap<BuildKind, Picture>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<BuildKind, Picture>): Boolean = size > 32
    }

    private const val IMAGE = 700
    private const val CENTER_X = 350f
    private const val CENTER_Y = 330f

    /**
     * A building as an iso body. The origin of the recording is the rear corner
     * of the footprint; the door side (south) lies at the front left in shadow,
     * the east side at the front right in the light.
     */
    fun drawBuilding(canvas: Canvas, b: Building) {
        val kind = BuildKind(b.style, b.w, b.h, b.colorSlot.coerceIn(0, SLOT_COLORS.size - 1), b.locked, b.targetRoomId == null, TerrainPainter.hash(b.tx, b.ty) % 3)
        val image = buildingCache.getOrPut(kind) {
            Picture().apply {
                val c = beginRecording(IMAGE, IMAGE)
                c.translate(CENTER_X, CENTER_Y)
                build(c, kind)
                endRecording()
            }
        }
        canvas.save()
        canvas.translate(IsoMath.worldX(b.tx.toFloat(), b.ty.toFloat()) - CENTER_X, IsoMath.worldY(b.tx.toFloat(), b.ty.toFloat()) - CENTER_Y)
        canvas.drawPicture(image)
        canvas.restore()
    }

    /** Warm light from windows and door, as a glow above everything. */
    fun drawHouseLight(canvas: Canvas, b: Building, timeMs: Long) {
        val x = IsoMath.worldX(b.tx + WINDOW_U, (b.ty + b.h).toFloat())
        val y = IsoMath.worldY(b.tx + WINDOW_U, (b.ty + b.h).toFloat()) - wallHeight(b.style) * 0.6f
        val pulse = 1f + 0.05f * sin(timeMs / 310f + b.tx)
        PaintKit.glow(canvas, x, y, TW * 0.46f * pulse, TH * 0.80f * pulse, 0x8CFFC05A.toInt())
        if (b.targetRoomId == null) {
            val (dx, dy) = b.doorTile()
            PaintKit.glow(canvas, IsoMath.tileCenterX(dx, dy), IsoMath.tileCenterY(dx, dy) - TH * 0.3f, TW * 0.5f, TH * 0.7f, 0x8C8C6EFF.toInt())
        }
    }

    private const val WINDOW_U = 0.52f

    private fun build(c: Canvas, kind: BuildKind) {
        val w = kind.w.toFloat()
        val h = kind.h.toFloat()
        val height = wallHeight(kind.style)
        val roof = roofHeight(kind.style)
        val base = SLOT_COLORS[kind.color]
        val tower = kind.style == BuildingStyle.TURM

        val lx = IsoMath.worldX(0f, h); val ly = IsoMath.worldY(0f, h)
        val ux = IsoMath.worldX(w, h); val uy = IsoMath.worldY(w, h)
        val rx = IsoMath.worldX(w, 0f); val ry = IsoMath.worldY(w, 0f)

        // Cast shadow towards the front left, soft from several layers
        for (k in 0..6) {
            val wide = TW * (0.42f + k * 0.08f) * (height / (TH * 1.5f)).coerceAtMost(1.5f)
            c.drawPath(
                PaintKit.poly(lx, ly, lx - wide, ly + wide * 0.16f, ux - wide, uy + wide * 0.20f, ux, uy),
                PaintKit.solid(0x15101428),
            )
        }
        // Base slab and door step
        val (tu, tv) = kind.w / 2 + 0.5f to h + 0.5f
        c.drawPath(PaintKit.diamond(IsoMath.worldX(tu, tv), IsoMath.worldY(tu, tv), TW * 0.34f, TH * 0.34f), PaintKit.solid(0xFF8E8674.toInt()))
        c.drawPath(PaintKit.diamond(IsoMath.worldX(tu, tv), IsoMath.worldY(tu, tv) - 3f, TW * 0.33f, TH * 0.33f), PaintKit.solid(0xFFB4AC98.toInt()))

        // South side: x runs from the left to the front corner
        c.save()
        c.translate(lx, ly)
        c.skew(0f, TH / TW)
        facade(c, kind, w * TW / 2f, height, base, light = false)
        doorAndWindows(c, kind, height, base)
        c.restore()
        // East side: x runs from the front to the right corner
        c.save()
        c.translate(ux, uy)
        c.skew(0f, -TH / TW)
        facade(c, kind, h * TW / 2f, height, base, light = true)
        window(c, h * TW / 4f, -height * 0.60f, 13f, height * 0.15f, base)
        c.restore()
        c.drawLine(ux, uy, ux, uy - height, PaintKit.line(PaintKit.withAlpha(PaintKit.warm(base, 1.5f, 18), 130), 2.2f))

        if (tower) battlements(c, w, h, height, base) else gableRoof(c, kind, w, h, height, roof, base)
    }

    /** Wall surface in local coordinates: x 0..[width], y 0 (ground) to -[height]. */
    private fun facade(c: Canvas, kind: BuildKind, width: Float, height: Float, base: Int, light: Boolean) {
        fun tone(f: Float) = if (light) PaintKit.warm(base, f * 1.12f, 10) else PaintKit.cool(base, f * 0.78f, 9)
        c.drawRect(0f, -height, width, 0f, PaintKit.gradient(0f, -height, 0f, 0f, tone(1.08f), tone(0.74f)))
        when (kind.style) {
            BuildingStyle.TURM -> {
                // Rubble stone
                val row = 11f
                var y = 0f
                var z = 0
                while (y < height - 2f) {
                    var x = if (z % 2 == 0) 0f else -9f
                    var i = 0
                    while (x < width) {
                        val b = 16f + (TerrainPainter.hash(i + z * 7, kind.pattern + z) % 5) * 2.2f
                        val l = maxOf(0f, x) + 0.9f
                        val r = minOf(width, x + b) - 0.9f
                        if (r > l + 1f) c.drawRoundRect(l, -minOf(height, y + row) + 0.9f, r, -y - 0.9f, 2f, 2f, PaintKit.solid(tone(0.80f + (TerrainPainter.hash(i * 3, z * 5) % 5) * 0.075f)))
                        x += b
                        i++
                    }
                    y += row
                    z++
                }
            }
            BuildingStyle.SCHEUNE -> {
                // Vertical boards with a crossbar
                var x = 0f
                var i = 0
                while (x < width) {
                    c.drawRect(x + 0.7f, -height, minOf(width, x + 11f) - 0.7f, 0f, PaintKit.solid(PaintKit.withAlpha(tone(0.82f + (i * 7 % 5) * 0.08f), 190)))
                    x += 11f
                    i++
                }
                c.drawRect(0f, -height * 0.54f, width, -height * 0.48f, PaintKit.solid(tone(1.25f)))
            }
            BuildingStyle.HUETTE -> {
                // Horizontal logs
                val n = 6
                for (k in 0 until n) {
                    val y1 = -height * k / n
                    val y0 = -height * (k + 1) / n
                    c.drawRect(0f, y0, width, y1, PaintKit.gradient(0f, y0, 0f, y1, tone(1.12f + (k % 2) * 0.06f), tone(0.60f)))
                }
            }
            BuildingStyle.HAUS -> {
                // Plaster with half-timbering
                val plaster = PaintKit.mix(0xFFEADFC6.toInt(), base, 0.16f)
                c.drawRect(0f, -height, width, 0f, PaintKit.gradient(0f, -height, 0f, 0f, if (light) PaintKit.warm(plaster, 1.02f, 6) else PaintKit.cool(plaster, 0.74f, 10), if (light) PaintKit.warm(plaster, 0.84f, 4) else PaintKit.cool(plaster, 0.56f, 10)))
                val beam = PaintKit.line(if (light) PaintKit.warm(base, 0.62f, 4) else PaintKit.cool(base, 0.46f, 6), 5.5f)
                c.drawLine(2.7f, 0f, 2.7f, -height, beam)
                c.drawLine(width - 2.7f, 0f, width - 2.7f, -height, beam)
                c.drawLine(0f, -height * 0.42f, width, -height * 0.42f, beam)
                c.drawLine(0f, -height + 2.7f, width, -height + 2.7f, beam)
                c.drawLine(4f, -height * 0.42f, width * 0.24f, -4f, beam)
                c.drawLine(width - 4f, -height * 0.42f, width * 0.76f, -4f, beam)
            }
        }
        // Stone plinth
        if (kind.style != BuildingStyle.TURM) {
            var x = 0f
            var i = 0
            while (x < width) {
                c.drawRoundRect(x + 0.6f, -9f, minOf(width, x + 15f) - 0.6f, 0f, 2f, 2f, PaintKit.solid(if (light) PaintKit.warm(0xFF8E8778.toInt(), 0.95f + (i % 3) * 0.1f, 5) else PaintKit.cool(0xFF8E8778.toInt(), 0.60f + (i % 3) * 0.07f, 8)))
                x += 15f
                i++
            }
        }
        // Shadow under the eaves
        c.drawRect(0f, -height, width, -height * 0.84f, PaintKit.gradient(0f, -height, 0f, -height * 0.84f, 0x78080510, 0x00080510))
    }

    private fun window(c: Canvas, x: Float, y: Float, halfW: Float, halfH: Float, base: Int) {
        c.drawRect(x - halfW - 3f, y - halfH - 3f, x + halfW + 3f, y + halfH + 3f, PaintKit.solid(PaintKit.shade(base, 0.42f)))
        c.drawRect(x - halfW, y - halfH, x + halfW, y + halfH, PaintKit.gradient(0f, y - halfH, 0f, y + halfH, 0xFFFFC964.toInt(), 0xFFFFF0B8.toInt()))
        val muntin = PaintKit.solid(PaintKit.shade(base, 0.42f))
        c.drawRect(x - 1f, y - halfH, x + 1f, y + halfH, muntin)
        c.drawRect(x - halfW, y - 1f, x + halfW, y + 1f, muntin)
        c.drawRect(x - halfW - 5f, y + halfH + 2f, x + halfW + 5f, y + halfH + 5.5f, PaintKit.solid(PaintKit.warm(base, 1.2f)))
    }

    private fun doorAndWindows(c: Canvas, kind: BuildKind, height: Float, base: Int) {
        window(c, WINDOW_U * TW / 2f, -height * 0.60f, 12f, minOf(height * 0.15f, 15f), base)
        val m = (kind.w / 2 + 0.5f) * TW / 2f
        val doorW = 17f
        val th = minOf(TH * 0.98f, height * 0.74f)
        fun arch(d: Float) = Path().apply {
            moveTo(m - doorW - d, 0f)
            lineTo(m - doorW - d, -th * 0.72f)
            quadTo(m - doorW - d, -th - d, m, -th - d)
            quadTo(m + doorW + d, -th - d, m + doorW + d, -th * 0.72f)
            lineTo(m + doorW + d, 0f)
            close()
        }
        c.drawPath(arch(4.5f), PaintKit.solid(PaintKit.shade(0xFFA89E8A.toInt(), 0.72f)))
        when {
            kind.closed || !kind.isNew -> {
                val wood = if (kind.closed) 0xFF5A3A22.toInt() else 0xFF7A5030.toInt()
                c.drawPath(arch(0f), PaintKit.solid(PaintKit.shade(wood, 0.6f)))
                c.save()
                c.clipPath(arch(0f))
                for (k in 0..3) c.drawRect(m - doorW + k * doorW / 2f + 0.6f, -th, m - doorW + (k + 1) * doorW / 2f - 0.6f, 0f, PaintKit.solid(PaintKit.shade(wood, 0.82f + (k % 2) * 0.12f)))
                c.drawRect(m - doorW, -th * 0.30f, m + doorW, -th * 0.24f, PaintKit.solid(0xFF2E2A2C.toInt()))
                c.drawRect(m - doorW, -th * 0.72f, m + doorW, -th * 0.66f, PaintKit.solid(0xFF2E2A2C.toInt()))
                c.restore()
                c.drawCircle(m + doorW * 0.6f, -th * 0.46f, 2.2f, PaintKit.solid(PaintKit.GOLD))
            }
            else -> c.drawPath(arch(0f), PaintKit.gradient(0f, -th, 0f, 0f, 0xFF1A1440.toInt(), 0xFF6E52CC.toInt()))
        }
    }

    private fun gableRoof(c: Canvas, kind: BuildKind, w: Float, h: Float, height: Float, roof: Float, base: Int) {
        val color = when {
            kind.style == BuildingStyle.HUETTE -> 0xFFB48C4A.toInt() // thatch
            kind.pattern == 0 -> ROOF
            kind.pattern == 1 -> 0xFF5C6A80.toInt() // slate
            else -> 0xFF8A5A3A.toInt() // wooden shingles
        }
        fun px(u: Float, v: Float) = IsoMath.worldX(u, v)
        fun py(u: Float, v: Float, z: Float) = IsoMath.worldY(u, v) - z
        val overhang = 0.16f // roof overhang in tiles
        val fall = roof * overhang / (h / 2f) // the eaves sit this much lower
        val ridge = height + roof

        // Gable in the east: closes the triangle above the lit side
        c.drawPath(
            PaintKit.poly(px(w, h), py(w, h, height), px(w, 0f), py(w, 0f, height), px(w, h / 2f), py(w, h / 2f, ridge)),
            PaintKit.gradient(0f, py(w, h / 2f, ridge), 0f, py(w, h, height), PaintKit.warm(base, 0.84f), PaintKit.warm(base, 1.16f, 12)),
        )
        c.drawCircle(px(w, h / 2f), py(w, h / 2f, height + roof * 0.40f), 6.5f, PaintKit.solid(PaintKit.shade(base, 0.4f)))
        c.drawCircle(px(w, h / 2f), py(w, h / 2f, height + roof * 0.40f), 4.6f, PaintKit.solid(0xFFFFDC8C.toInt()))

        // Rear roof surface, grazed by the light
        c.drawPath(
            PaintKit.poly(
                px(-overhang, -overhang), py(-overhang, -overhang, height - fall), px(w + overhang, -overhang), py(w + overhang, -overhang, height - fall),
                px(w + overhang, h / 2f), py(w + overhang, h / 2f, ridge), px(-overhang, h / 2f), py(-overhang, h / 2f, ridge),
            ),
            PaintKit.solid(PaintKit.warm(color, 1.18f, 14)),
        )
        // Front roof surface above the door side, in rows of tiles
        val rows = if (kind.style == BuildingStyle.HUETTE) 5 else 8
        for (k in 0 until rows) {
            fun v(i: Int) = h + overhang - (h / 2f + overhang) * i / rows
            fun z(i: Int) = height - fall + (roof + fall) * i / rows
            val v0 = v(k); val v1 = v(k + 1)
            c.drawPath(
                PaintKit.poly(
                    px(-overhang, v0), py(-overhang, v0, z(k)), px(w + overhang, v0), py(w + overhang, v0, z(k)),
                    px(w + overhang, v1), py(w + overhang, v1, z(k + 1)), px(-overhang, v1), py(-overhang, v1, z(k + 1)),
                ),
                PaintKit.solid(PaintKit.cool(color, 0.74f + k * 0.028f + (k % 2) * 0.035f, 6)),
            )
            c.drawLine(px(-overhang, v0), py(-overhang, v0, z(k)), px(w + overhang, v0), py(w + overhang, v0, z(k)), PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.34f), 150), 1.7f))
            // Butt joints, offset per row
            val joints = ArrayList<Float>()
            var u = -overhang + (if (k % 2 == 0) 0.10f else 0.20f)
            while (u < w + overhang) {
                joints.addAll(listOf(px(u, v0), py(u, v0, z(k)), px(u, v1), py(u, v1, z(k + 1))))
                u += 0.20f
            }
            c.drawLines(joints.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.36f), 90), 1.2f))
        }
        // Verge and ridge
        c.drawLine(px(w + overhang, h + overhang), py(w + overhang, h + overhang, height - fall), px(w + overhang, h / 2f), py(w + overhang, h / 2f, ridge), PaintKit.line(PaintKit.warm(color, 0.74f), 5f))
        c.drawLine(px(w + overhang, -overhang), py(w + overhang, -overhang, height - fall), px(w + overhang, h / 2f), py(w + overhang, h / 2f, ridge), PaintKit.line(PaintKit.warm(color, 1.0f), 5f))
        c.drawLine(px(-overhang, h / 2f), py(-overhang, h / 2f, ridge), px(w + overhang, h / 2f), py(w + overhang, h / 2f, ridge), PaintKit.line(PaintKit.warm(color, 1.42f, 20), 5f))

        if (kind.style == BuildingStyle.HAUS) {
            // Chimney on the lit side of the ridge
            val sx = px(w * 0.72f, h * 0.36f)
            val sy = py(w * 0.72f, h * 0.36f, ridge - roof * 0.16f)
            PaintKit.cube(c, sx, sy, 8f, 4f, 26f, 0xFF9A6A56.toInt())
            PaintKit.cube(c, sx, sy - 25f, 9.5f, 4.8f, 4f, 0xFFB49A88.toInt())
        }
    }

    private fun battlements(c: Canvas, w: Float, h: Float, height: Float, base: Int) {
        // Projecting corbel ring, battlement platform, then merlons from back to front
        fun px(u: Float, v: Float) = IsoMath.worldX(u, v)
        fun py(u: Float, v: Float, z: Float) = IsoMath.worldY(u, v) - z
        val k = 0.10f
        val corbel = TH * 0.30f
        c.drawPath(PaintKit.poly(px(-k, h + k), py(-k, h + k, height), px(w + k, h + k), py(w + k, h + k, height), px(w + k, h + k), py(w + k, h + k, height + corbel), px(-k, h + k), py(-k, h + k, height + corbel)), PaintKit.solid(PaintKit.cool(base, 0.82f)))
        c.drawPath(PaintKit.poly(px(w + k, h + k), py(w + k, h + k, height), px(w + k, -k), py(w + k, -k, height), px(w + k, -k), py(w + k, -k, height + corbel), px(w + k, h + k), py(w + k, h + k, height + corbel)), PaintKit.solid(PaintKit.warm(base, 1.22f)))
        c.drawPath(PaintKit.poly(px(-k, -k), py(-k, -k, height + corbel), px(w + k, -k), py(w + k, -k, height + corbel), px(w + k, h + k), py(w + k, h + k, height + corbel), px(-k, h + k), py(-k, h + k, height + corbel)), PaintKit.solid(PaintKit.shade(base, 0.62f)))
        val places = ArrayList<Pair<Float, Float>>()
        for (i in 0..4) {
            val a = -k + 0.12f + i * (w + 2 * k - 0.24f) / 4f
            val b = -k + 0.12f + i * (h + 2 * k - 0.24f) / 4f
            places.add(a to -k + 0.12f); places.add(-k + 0.12f to b); places.add(w + k - 0.12f to b); places.add(a to h + k - 0.12f)
        }
        places.distinct().sortedBy { it.first + it.second }.forEach { (u, v) ->
            PaintKit.cube(c, px(u, v), py(u, v, height + corbel), TW * 0.115f, TH * 0.115f, TH * 0.24f, PaintKit.shade(base, 1.05f))
        }
        // Pennant
        val mx = px(w / 2f, h / 2f); val my = py(w / 2f, h / 2f, height + corbel)
        c.drawLine(mx, my, mx, my - 46f, PaintKit.line(0xFF5E4630.toInt(), 3f))
        c.drawPath(Path().apply { moveTo(mx, my - 46f); quadTo(mx + 14f, my - 50f, mx + 30f, my - 40f); quadTo(mx + 14f, my - 36f, mx, my - 30f); close() }, PaintKit.solid(0xFFC0463A.toInt()))
    }

    /**
     * Building names and lock – AFTER the entities, so that nothing covers the
     * labels. Undiscovered buildings let sparks rise from the door;
     * true if something like that is visible.
     */
    fun drawBuildingLabels(canvas: Canvas, map: OutdoorMap, range: IntArray, timeMs: Long, labelScale: Float, moving: Boolean): Boolean {
        var shimmer = false
        map.buildings.values.toList().forEach { b ->
            if (b.tx + b.w < range[0] || b.tx > range[2] || b.ty + b.h < range[1] || b.ty > range[3]) return@forEach
            val cx = IsoMath.worldX(b.tx + b.w / 2f, b.ty + b.h / 2f)
            val cy = IsoMath.worldY(b.tx + b.w / 2f, b.ty + b.h / 2f) - totalHeight(b.style)
            val doorX = IsoMath.worldX(b.tx + b.w / 2 + 0.5f, (b.ty + b.h).toFloat())
            val doorY = IsoMath.worldY(b.tx + b.w / 2 + 0.5f, (b.ty + b.h).toFloat())
            if (b.targetRoomId == null && moving) {
                shimmer = true
                Particles.sparks(canvas, doorX, doorY, TW * 0.13f, TH * 1.3f, 6, timeMs, 0xFFC9B8FF.toInt())
            }
            if (b.locked) RoomRenderer.lock(canvas, doorX, doorY - TH * 0.5f, TH * 0.13f)
            RoomRenderer.label(canvas, b.name, cx, cy - TH * (if (b.style == BuildingStyle.TURM) 1.35f else 0.42f), labelScale)
        }
        return shimmer
    }
}
