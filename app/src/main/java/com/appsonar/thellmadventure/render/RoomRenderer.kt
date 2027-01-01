package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import kotlin.math.floor
import kotlin.math.sin

/**
 * Paints a room in world coordinates: a floor slab with a material depending on
 * the color mood, north/west walls with cladding and door arches. Undiscovered
 * doors (target not generated yet) glow violet – the world behind them is yet
 * to be created.
 *
 * The canvas is already camera-transformed when this is called (IsoView). The
 * IsoView records floor and walls once into a Picture; only the doors are
 * animated ([drawDoorLabels]).
 */
object RoomRenderer {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H
    private val WALL_H = IsoMath.WALL_H

    /** Thickness of the floor slab – the room stands like a model in the dark. */
    val SLAB = TH * 0.42f

    /** Color of the unknown: doors and fog with nothing behind them yet. */
    const val UNKNOWN = 0xFF9678FF.toInt()

    private enum class Material { WOOD, STONE, METAL, ICE }

    private fun materialFor(p: Palette): Material = when (p) {
        Palette.ROST, Palette.KORALLE, Palette.PURPUR -> Material.WOOD
        Palette.SAND, Palette.MOOS, Palette.NACHT -> Material.STONE
        Palette.STAHL -> Material.METAL
        Palette.EIS -> Material.ICE
    }

    /** Rich moss green becomes mossy stone, light sand stays yellow instead of white even in lamplight. */
    private fun rootNote(p: Palette, color: Int): Int = when (p) {
        Palette.MOOS -> PaintKit.mix(color, 0xFF7C7E6C.toInt(), 0.56f)
        Palette.SAND -> PaintKit.mix(color, 0xFF9C8862.toInt(), 0.36f)
        else -> color
    }

    /** Fixed random value in 0..1. */
    private fun random(a: Float, b: Float): Float {
        val x = sin(a * 127.1 + b * 311.7) * 43758.5453
        return (x - floor(x)).toFloat()
    }

    // ---- Floor -----------------------------------------------------------------

    fun drawFloor(canvas: Canvas, room: Room) {
        val w = room.w.toFloat()
        val h = room.h.toFloat()
        val base = rootNote(room.palette, room.palette.floorA)

        slabEdge(canvas, w, h, base)
        room.doors.forEach { if (it.wall == Wall.S || it.wall == Wall.O) threshold(canvas, room, it) }

        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f)) // from here on: 1 = one tile
        canvas.drawRect(0f, 0f, w, h, PaintKit.solid(PaintKit.shade(base, 0.52f)))
        when (materialFor(room.palette)) {
            Material.WOOD -> boards(canvas, w, h, base)
            Material.STONE -> slabs(canvas, room.w, room.h, base, moss = room.palette == Palette.MOOS)
            Material.METAL -> plates(canvas, room.w, room.h, base)
            Material.ICE -> iceFloes(canvas, room.w, room.h, base)
        }
        // Ambient shadow: where floor and wall meet, darkness gathers.
        val dark = 0x9E0A050C.toInt()
        canvas.drawRect(0f, 0f, w, 0.45f, PaintKit.gradient(0f, 0f, 0f, 0.45f, dark, PaintKit.withAlpha(dark, 62)))
        canvas.drawRect(0f, 0.45f, w, 1.5f, PaintKit.gradient(0f, 0.45f, 0f, 1.5f, PaintKit.withAlpha(dark, 62), PaintKit.withAlpha(dark, 0)))
        canvas.drawRect(0f, 0f, 0.45f, h, PaintKit.gradient(0f, 0f, 0.45f, 0f, dark, PaintKit.withAlpha(dark, 62)))
        canvas.drawRect(0.45f, 0f, 1.5f, h, PaintKit.gradient(0.45f, 0f, 1.5f, 0f, PaintKit.withAlpha(dark, 62), PaintKit.withAlpha(dark, 0)))
        canvas.restore()
    }

    private fun slabEdge(canvas: Canvas, w: Float, h: Float, base: Int) {
        val lx = IsoMath.worldX(0f, h); val ly = IsoMath.worldY(0f, h)
        val ux = IsoMath.worldX(w, h); val uy = IsoMath.worldY(w, h)
        val rx = IsoMath.worldX(w, 0f); val ry = IsoMath.worldY(w, 0f)
        canvas.drawPath(
            PaintKit.poly(lx, ly, ux, uy, ux, uy + SLAB, lx, ly + SLAB),
            PaintKit.gradient(lx, 0f, ux, 0f, PaintKit.cool(base, 0.30f, 8), PaintKit.cool(base, 0.44f, 8)),
        )
        canvas.drawPath(
            PaintKit.poly(ux, uy, rx, ry, rx, ry + SLAB, ux, uy + SLAB),
            PaintKit.gradient(ux, 0f, rx, 0f, PaintKit.warm(base, 0.52f, 2), PaintKit.warm(base, 0.66f, 4)),
        )
        val light = PaintKit.line(PaintKit.withAlpha(PaintKit.warm(base, 1.5f, 20), 120), TH * 0.03f)
        canvas.drawLine(lx, ly, ux, uy, light)
        canvas.drawLine(ux, uy, rx, ry, light)
    }

    /** Exit on the open sides: a tongue that fades away into the dark. */
    private fun threshold(canvas: Canvas, room: Room, door: Door) {
        val (tx, ty) = door.tile(room.w, room.h)
        val base = if (door.targetRoomId == null) UNKNOWN else PaintKit.warm(room.palette.floorA, 1.05f)
        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f))
        val transparent = PaintKit.withAlpha(base, 0)
        val opaque = PaintKit.withAlpha(base, if (door.targetRoomId == null) 150 else 190)
        if (door.wall == Wall.S) {
            canvas.drawRect(tx + 0.14f, ty + 1f, tx + 0.86f, ty + 1.85f, PaintKit.gradient(0f, ty + 1f, 0f, ty + 1.85f, opaque, transparent))
        } else {
            canvas.drawRect(tx + 1f, ty + 0.14f, tx + 1.85f, ty + 0.86f, PaintKit.gradient(tx + 1f, 0f, tx + 1.85f, 0f, opaque, transparent))
        }
        canvas.restore()
    }

    private fun boards(canvas: Canvas, w: Float, h: Float, base: Int) {
        val n = 4 // boards per tile
        val grain = ArrayList<Float>()
        for (r in 0 until (h * n).toInt()) {
            val y = r / n.toFloat()
            var x = -random(r.toFloat(), 9f) * 2.4f
            while (x < w) {
                val length = 1.7f + random(r.toFloat(), x + 3f) * 1.8f
                val x0 = maxOf(0f, x)
                val x1 = minOf(w, x + length)
                if (x1 - x0 > 0.03f) {
                    // Six fixed wood tones are enough – many colors would mean many Paints.
                    val tone = (random(r + 5f, floor(x * 7f)) * 5.99f).toInt()
                    val color = PaintKit.warm(base, 0.84f + tone * 0.055f, (tone * 5) % 7 * 3 - 9)
                    canvas.drawRect(x0 + 0.012f, y + 0.012f, x1 - 0.012f, y + 1f / n - 0.012f, PaintKit.solid(color))
                    canvas.drawRect(x0 + 0.02f, y + 0.014f, x1 - 0.02f, y + 0.032f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(base, 1.5f), 50)))
                    for (k in 0..1) {
                        val my = y + 0.07f + k * 0.09f
                        val kink = (random(x + k, r.toFloat()) - 0.5f) * 0.05f
                        val mx = x0 + (x1 - x0) * (0.35f + random(r.toFloat(), x + k) * 0.3f)
                        grain.addAll(listOf(x0 + 0.08f, my, mx, my + kink, mx, my + kink, x1 - 0.08f, my))
                    }
                }
                x += length
            }
        }
        canvas.drawLines(grain.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(base, 0.58f), 70), 0.013f))
    }

    private fun slabs(canvas: Canvas, w: Int, h: Int, base: Int, moss: Boolean) {
        val jump = ArrayList<Float>()
        val edge = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(base, 1.6f), 46))
        for (ty in 0 until h) for (tx in 0 until w) {
            // Every second row is offset; some slabs are split.
            val z = random(tx * 1.7f, ty * 2.3f)
            val parts = when {
                z < 0.30f -> arrayOf(floatArrayOf(0f, 0f, 1f, 0.5f), floatArrayOf(0f, 0.5f, 1f, 1f))
                z < 0.60f -> arrayOf(floatArrayOf(0f, 0f, 0.5f, 1f), floatArrayOf(0.5f, 0f, 1f, 1f))
                else -> arrayOf(floatArrayOf(0f, 0f, 1f, 1f))
            }
            parts.forEachIndexed { i, t ->
                val tone = (random(tx + i * 7f, ty * 3f + i) * 5.99f).toInt()
                val color = PaintKit.warm(base, 0.86f + tone * 0.05f, tone * 3 - 7)
                canvas.drawRoundRect(tx + t[0] + 0.02f, ty + t[1] + 0.02f, tx + t[2] - 0.02f, ty + t[3] - 0.02f, 0.05f, 0.05f, PaintKit.solid(color))
                canvas.drawRect(tx + t[0] + 0.05f, ty + t[1] + 0.03f, tx + t[2] - 0.05f, ty + t[1] + 0.055f, edge)
            }
            if (z > 0.86f) {
                jump.addAll(
                    listOf(
                        tx + 0.2f, ty + 0.1f, tx + 0.42f, ty + 0.45f, tx + 0.42f, ty + 0.45f, tx + 0.36f, ty + 0.7f,
                        tx + 0.42f, ty + 0.45f, tx + 0.75f, ty + 0.6f,
                    ),
                )
            }
            if (moss && random(tx * 5f, ty * 9f) > 0.45f) {
                val green = PaintKit.solid(PaintKit.withAlpha(0xFF7DB35A.toInt(), 70))
                for (k in 0..3) {
                    val mx = tx + random(tx + k * 3f, ty.toFloat())
                    val my = ty + (if (k % 2 == 0) 0.02f else 0.96f) + (random(ty + k * 2f, tx.toFloat()) - 0.5f) * 0.12f
                    canvas.drawCircle(mx, my, 0.05f + random(k.toFloat(), mx) * 0.07f, green)
                }
            }
        }
        if (jump.isNotEmpty()) canvas.drawLines(jump.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(base, 0.5f), 150), 0.018f))
    }

    private fun plates(canvas: Canvas, w: Int, h: Int, base: Int) {
        val rivets = ArrayList<Float>()
        val ridges = ArrayList<Float>()
        for (ty in 0 until h step 2) for (tx in 0 until w step 2) {
            val x1 = minOf(w, tx + 2).toFloat()
            val y1 = minOf(h, ty + 2).toFloat()
            val tone = (random(tx * 1.3f, ty * 1.9f) * 4.99f).toInt()
            canvas.drawRoundRect(tx + 0.025f, ty + 0.025f, x1 - 0.025f, y1 - 0.025f, 0.08f, 0.08f, PaintKit.solid(PaintKit.warm(base, 0.86f + tone * 0.05f, tone * 2 - 4)))
            canvas.drawRect(tx + 0.06f, ty + 0.03f, x1 - 0.06f, ty + 0.055f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 44)))
            for (nx in floatArrayOf(tx + 0.16f, x1 - 0.16f)) for (ny in floatArrayOf(ty + 0.16f, y1 - 0.16f)) { rivets.add(nx); rivets.add(ny) }
            if (random(tx + 2f, ty + 7f) > 0.55f) {
                // Checker plate: short ridges in a herringbone pattern
                var gy = ty + 0.35f
                while (gy < y1 - 0.3f) {
                    var gx = tx + 0.35f
                    while (gx < x1 - 0.3f) {
                        val s = if (((gx * 5).toInt() + (gy * 5).toInt()) % 2 == 0) 0.05f else -0.05f
                        ridges.addAll(listOf(gx - 0.05f, gy - s, gx + 0.05f, gy + s))
                        gx += 0.2f
                    }
                    gy += 0.2f
                }
            }
        }
        canvas.drawLines(ridges.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(base, 1.45f), 110), 0.03f))
        canvas.drawPoints(rivets.toFloatArray(), PaintKit.line(PaintKit.shade(base, 0.55f), 0.1f))
        canvas.drawPoints(rivets.toFloatArray(), PaintKit.line(PaintKit.shade(base, 1.25f), 0.06f))
    }

    private fun iceFloes(canvas: Canvas, w: Int, h: Int, base: Int) {
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), PaintKit.solid(PaintKit.shade(base, 0.78f)))
        val cracks = ArrayList<Float>()
        for (ty in 0 until h) for (tx in 0 until w) {
            fun cornerX(x: Int, y: Int) = x + (if (x in 1 until w) (random(x * 3.1f, y * 1.7f) - 0.5f) * 0.55f else 0f)
            fun cornerY(x: Int, y: Int) = y + (if (y in 1 until h) (random(x * 1.9f, y * 2.9f) - 0.5f) * 0.55f else 0f)
            val tone = (random(tx * 2.1f, ty * 1.1f) * 4.99f).toInt()
            val p = PaintKit.poly(
                cornerX(tx, ty), cornerY(tx, ty), cornerX(tx + 1, ty), cornerY(tx + 1, ty),
                cornerX(tx + 1, ty + 1), cornerY(tx + 1, ty + 1), cornerX(tx, ty + 1), cornerY(tx, ty + 1),
            )
            canvas.drawPath(p, PaintKit.solid(PaintKit.cool(base, 0.88f + tone * 0.035f, 4 + tone)))
            cracks.addAll(listOf(cornerX(tx, ty), cornerY(tx, ty), cornerX(tx + 1, ty), cornerY(tx + 1, ty), cornerX(tx, ty), cornerY(tx, ty), cornerX(tx, ty + 1), cornerY(tx, ty + 1)))
            if (tone == 2) {
                canvas.drawPath(PaintKit.poly(tx + 0.2f, ty + 0.7f, tx + 0.62f, ty + 0.2f, tx + 0.7f, ty + 0.28f, tx + 0.3f, ty + 0.76f), PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 90)))
            }
        }
        canvas.drawLines(cracks.toFloatArray(), PaintKit.line(PaintKit.withAlpha(0xFF5E93A8.toInt(), 150), 0.03f))
        canvas.drawLines(cracks.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 120), 0.01f))
    }

    // ---- Walls -----------------------------------------------------------------

    /** North and west wall with door openings. */
    fun drawWalls(canvas: Canvas, room: Room) {
        val kind = materialFor(room.palette)
        drawWall(canvas, room, Wall.W, room.h, kind)
        drawWall(canvas, room, Wall.N, room.w, kind)
        // Corner post where both walls meet
        canvas.drawRect(
            -TH * 0.05f, -WALL_H * 1.05f, TH * 0.05f, TH * 0.02f,
            PaintKit.gradient(-TH * 0.05f, 0f, TH * 0.05f, 0f, PaintKit.shade(rootNote(room.palette, room.palette.wallDark), 0.5f), PaintKit.shade(rootNote(room.palette, room.palette.wallLight), 0.6f)),
        )
    }

    /** Wall coordinates: x = tiles along the wall, y = 0 (floor) to 1 (top edge). */
    private fun wallMatrix(wall: Wall): Matrix = Matrix().apply {
        val sx = if (wall == Wall.N) TW / 2f else -TW / 2f
        setValues(floatArrayOf(sx, 0f, 0f, TH / 2f, -WALL_H, 0f, 0f, 0f, 1f))
    }

    private fun drawWall(canvas: Canvas, room: Room, wall: Wall, length: Int, kind: Material) {
        val north = wall == Wall.N
        val color = rootNote(room.palette, if (north) room.palette.wallLight else room.palette.wallDark)
        fun tone(f: Float) = if (north) PaintKit.warm(color, f, 8) else PaintKit.cool(color, f, 9)
        val l = length.toFloat()

        canvas.save()
        canvas.concat(wallMatrix(wall))
        canvas.drawRect(0f, 0f, l, 1f, PaintKit.gradient(0f, 0f, 0f, 1f, tone(0.58f), tone(1.10f)))
        when (kind) {
            Material.WOOD -> plasterWithPaneling(canvas, length, color, north)
            Material.STONE -> masonry(canvas, length, color, ::tone)
            Material.METAL -> panels(canvas, length, color, room.palette.accent, ::tone)
            Material.ICE -> iceWall(canvas, length, color, ::tone)
        }
        // Top beam with light edge
        canvas.drawRect(-0.02f, 0.94f, l + 0.02f, 1.05f, PaintKit.gradient(0f, 0.94f, 0f, 1.05f, tone(0.62f), tone(0.92f)))
        canvas.drawRect(-0.02f, 1.03f, l + 0.02f, 1.055f, PaintKit.solid(PaintKit.withAlpha(PaintKit.warm(color, 1.6f, 24), 210)))
        // Shadow under the beam and at the floor
        canvas.drawRect(0f, 0.84f, l, 0.94f, PaintKit.gradient(0f, 0.84f, 0f, 0.94f, 0x000A050C, 0x6E0A050C))
        canvas.drawRect(0f, 0f, l, 0.16f, PaintKit.gradient(0f, 0f, 0f, 0.16f, 0x780A050C, 0x000A050C))
        room.doors.forEach { if (it.wall == wall) drawDoor(canvas, it, tone(1f)) }
        canvas.restore()
    }

    private fun plasterWithPaneling(canvas: Canvas, length: Int, color: Int, north: Boolean) {
        val wood = if (north) PaintKit.warm(color, 0.58f, 6) else PaintKit.cool(color, 0.62f, 4)
        val blot = intArrayOf(PaintKit.withAlpha(PaintKit.shade(color, 1.25f), 34), PaintKit.withAlpha(PaintKit.shade(color, 0.75f), 40))
        for (i in 0 until length) {
            for (k in 0..4) {
                val r = 0.03f + random(i + k * 3f, 2f) * 0.07f
                val x = i + random(i * 2f, k.toFloat())
                val y = 0.48f + random(k.toFloat(), i * 5f) * 0.38f
                canvas.drawOval(x - r, y - r * 0.6f, x + r, y + r * 0.6f, PaintKit.solid(blot[k % 2]))
            }
        }
        canvas.drawRect(0f, 0f, length.toFloat(), 0.36f, PaintKit.solid(wood))
        for (i in 0 until length * 4) {
            canvas.drawRect(i / 4f + 0.012f, 0.03f, (i + 1) / 4f - 0.012f, 0.325f, PaintKit.solid(PaintKit.shade(wood, 1.12f + (random(i.toFloat(), if (north) 1f else 4f) * 2.99f).toInt() * 0.07f)))
        }
        canvas.drawRect(0f, 0.345f, length.toFloat(), 0.355f, PaintKit.solid(PaintKit.shade(wood, 0.5f)))
        canvas.drawRect(0f, 0.355f, length.toFloat(), 0.40f, PaintKit.solid(PaintKit.shade(wood, 1.55f)))
        for (i in 1 until length) {
            canvas.drawRect(i - 0.045f, 0f, i + 0.045f, 0.94f, PaintKit.gradient(i - 0.045f, 0f, i + 0.045f, 0f, PaintKit.shade(wood, 1.25f), PaintKit.shade(wood, 0.72f)))
        }
    }

    private fun masonry(canvas: Canvas, length: Int, color: Int, tone: (Float) -> Int) {
        canvas.drawRect(0f, 0f, length.toFloat(), 0.94f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(color, 0.45f), 170)))
        val rows = 6
        for (r in 0 until rows) {
            val y0 = r * 0.94f / rows
            val y1 = y0 + 0.94f / rows
            var x = if (r % 2 == 0) 0f else -0.3f
            var i = 0
            while (x < length) {
                val b = 0.5f + random(r * 3f, i * 2f + color % 13) * 0.3f
                val x0 = maxOf(0f, x)
                val x1 = minOf(length.toFloat(), x + b)
                if (x1 - x0 > 0.05f) {
                    val t = (random(i * 1.3f, r * 2.1f) * 4.99f).toInt()
                    val bright = 0.62f + r * 0.07f + t * 0.05f
                    canvas.drawRoundRect(x0 + 0.012f, y0 + 0.012f, x1 - 0.012f, y1 - 0.012f, 0.03f, 0.03f, PaintKit.solid(tone(bright)))
                    canvas.drawRect(x0 + 0.03f, y1 - 0.03f, x1 - 0.03f, y1 - 0.017f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 26)))
                }
                x += b
                i++
            }
        }
    }

    private fun panels(canvas: Canvas, length: Int, color: Int, accent: Int, tone: (Float) -> Int) {
        val rivets = ArrayList<Float>()
        for (i in 0 until length) {
            canvas.drawRect(i + 0.02f, 0.10f, i + 0.98f, 0.52f, PaintKit.solid(tone(0.74f + (random(i.toFloat(), 3f) * 2.99f).toInt() * 0.05f)))
            canvas.drawRect(i + 0.02f, 0.545f, i + 0.98f, 0.92f, PaintKit.solid(tone(0.92f + (random(i.toFloat(), 8f) * 2.99f).toInt() * 0.05f)))
            canvas.drawRect(i + 0.02f, 0.505f, i + 0.98f, 0.52f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 50)))
            canvas.drawRect(i + 0.02f, 0.905f, i + 0.98f, 0.92f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 50)))
            for (nx in floatArrayOf(i + 0.1f, i + 0.9f)) for (ny in floatArrayOf(0.15f, 0.46f, 0.60f, 0.86f)) { rivets.add(nx); rivets.add(ny) }
            if (random(i * 2f, 5f) > 0.62f) {
                for (k in 0..3) canvas.drawRect(i + 0.28f, 0.64f + k * 0.055f, i + 0.72f, 0.665f + k * 0.055f, PaintKit.solid(PaintKit.shade(color, 0.34f)))
            }
        }
        // Plinth and continuous light strip
        canvas.drawRect(0f, 0f, length.toFloat(), 0.085f, PaintKit.solid(PaintKit.shade(color, 0.42f)))
        canvas.drawRect(0f, 0.522f, length.toFloat(), 0.543f, PaintKit.solid(PaintKit.withAlpha(accent, 190)))
        canvas.drawPoints(rivets.toFloatArray(), PaintKit.line(PaintKit.shade(color, 0.5f), 0.045f))
    }

    private fun iceWall(canvas: Canvas, length: Int, color: Int, tone: (Float) -> Int) {
        for (i in 0 until length * 2) {
            val x0 = i / 2f
            val kink = 0.3f + random(i.toFloat(), 2f) * 0.4f
            val t = (random(i * 1.7f, 6f) * 3.99f).toInt()
            canvas.drawPath(PaintKit.poly(x0, 0f, x0 + 0.5f, 0f, x0 + 0.5f, kink, x0, kink + 0.14f), PaintKit.solid(tone(0.66f + t * 0.05f)))
            canvas.drawPath(PaintKit.poly(x0, kink + 0.14f, x0 + 0.5f, kink, x0 + 0.5f, 0.94f, x0, 0.94f), PaintKit.solid(tone(0.90f + t * 0.05f)))
            canvas.drawRect(x0, 0f, x0 + 0.02f, 0.94f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 60)))
            // Icicles on the beam
            val tipLength = 0.08f + random(i * 3f, 1f) * 0.16f
            canvas.drawPath(PaintKit.poly(x0 + 0.1f, 0.94f, x0 + 0.24f, 0.94f, x0 + 0.17f, 0.94f - tipLength), PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 170)))
        }
        canvas.drawRect(0f, 0f, length.toFloat(), 0.08f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(color, 1.3f), 120)))
    }

    private fun arch(middle: Float, half: Float, high: Float): Path = Path().apply {
        moveTo(middle - half, 0f)
        lineTo(middle - half, high * 0.70f)
        quadTo(middle - half, high, middle, high)
        quadTo(middle + half, high, middle + half, high * 0.70f)
        lineTo(middle + half, 0f)
        close()
    }

    private fun drawDoor(canvas: Canvas, door: Door, wallColor: Int) {
        val m = door.pos + 0.5f
        canvas.drawPath(arch(m, 0.385f, 0.90f), PaintKit.solid(PaintKit.shade(wallColor, 0.36f)))
        canvas.drawPath(arch(m, 0.365f, 0.885f), PaintKit.gradient(m - 0.37f, 0f, m + 0.37f, 0f, PaintKit.shade(wallColor, 1.12f), PaintKit.shade(wallColor, 0.78f)))
        canvas.drawPath(arch(m, 0.295f, 0.83f), PaintKit.solid(PaintKit.shade(wallColor, 0.30f)))
        val (top, bottom) = when {
            door.targetRoomId == null -> 0xFF1A1440.toInt() to 0xFF6246C0.toInt()
            else -> 0xFF0F0908.toInt() to 0xFF4A3A24.toInt()
        }
        canvas.drawPath(arch(m, 0.28f, 0.815f), PaintKit.gradient(0f, 0f, 0f, 0.8f, bottom, top))
        if (door.locked) doorLeaf(canvas, m)
    }

    /** Locked: heavy plank door with iron bands and a lock. */
    private fun doorLeaf(canvas: Canvas, m: Float) {
        val wood = 0xFF6B4526.toInt()
        canvas.save()
        canvas.clipPath(arch(m, 0.28f, 0.815f))
        for (i in 0..3) {
            canvas.drawRect(m - 0.28f + i * 0.14f + 0.005f, 0f, m - 0.28f + (i + 1) * 0.14f - 0.005f, 0.82f, PaintKit.solid(PaintKit.shade(wood, 0.86f + (i % 3) * 0.12f)))
        }
        val iron = PaintKit.solid(0xFF2E2A2C.toInt())
        canvas.drawRect(m - 0.28f, 0.16f, m + 0.28f, 0.22f, iron)
        canvas.drawRect(m - 0.28f, 0.56f, m + 0.28f, 0.62f, iron)
        canvas.restore()
        canvas.drawRoundRect(m + 0.06f, 0.31f, m + 0.20f, 0.45f, 0.02f, 0.02f, PaintKit.solid(PaintKit.GOLD))
        canvas.drawOval(m + 0.105f, 0.35f, m + 0.155f, 0.41f, PaintKit.solid(PaintKit.INK))
    }

    /** Warm or violet light blot on every door tile. */
    fun drawDoorMarkers(canvas: Canvas, room: Room) {
        room.doors.forEach { door ->
            val (tx, ty) = door.tile(room.w, room.h)
            val color = if (door.targetRoomId == null) UNKNOWN else room.palette.accent
            PaintKit.blot(
                canvas, IsoMath.tileCenterX(tx, ty), IsoMath.tileCenterY(tx, ty),
                TW * 0.46f, TH * 0.46f, PaintKit.withAlpha(color, if (door.targetRoomId == null) 120 else 84),
            )
        }
    }

    // ---- Labels ------------------------------------------------------------------

    /** Center of the door opening in world coordinates (wall doors: in the wall, otherwise above the tile). */
    fun doorCenter(room: Room, door: Door): Pair<Float, Float> = when (door.wall) {
        Wall.N -> IsoMath.worldX(door.pos + 0.5f, 0f) to IsoMath.worldY(door.pos + 0.5f, 0f) - WALL_H * 0.5f
        Wall.W -> IsoMath.worldX(0f, door.pos + 0.5f) to IsoMath.worldY(0f, door.pos + 0.5f) - WALL_H * 0.5f
        Wall.S, Wall.O -> door.tile(room.w, room.h).let { (tx, ty) ->
            IsoMath.tileCenterX(tx, ty) to IsoMath.tileCenterY(tx, ty) - TH * 0.9f
        }
    }

    /**
     * Label/status of all doors – drawn AFTER the entities,
     * so that props and figures do not cover the names. Undiscovered doors
     * let sparks rise ([moving] = false: a calm glow).
     */
    fun drawDoorLabels(canvas: Canvas, room: Room, timeMs: Long, labelScale: Float = 1f, moving: Boolean = true) {
        room.doors.forEach { door ->
            val (cx, cy) = doorCenter(room, door)
            val free = door.wall == Wall.S || door.wall == Wall.O
            if (door.targetRoomId == null) {
                if (moving) Particles.sparks(canvas, cx, cy + TH * 0.75f, TW * 0.14f, TH * 1.3f, 7, timeMs, 0xFFC9B8FF.toInt())
            }
            if (door.locked && free) lock(canvas, cx, cy + TH * 0.35f, TH * 0.13f)
            label(canvas, door.label, cx, if (free) cy - TH * 0.10f else cy - WALL_H * 0.62f, labelScale)
        }
    }

    /** Small padlock – the symbol for "locked" across the whole playing field. */
    fun lock(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawArc(
            cx - r * 0.62f, cy - r * 1.45f, cx + r * 0.62f, cy + r * 0.1f, 180f, 180f, false,
            PaintKit.line(0xFFB9B3A6.toInt(), r * 0.30f),
        )
        canvas.drawRoundRect(cx - r, cy - r * 0.68f, cx + r, cy + r * 0.85f, r * 0.25f, r * 0.25f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.62f)))
        canvas.drawRoundRect(cx - r * 0.9f, cy - r * 0.68f, cx + r, cy + r * 0.72f, r * 0.25f, r * 0.25f, PaintKit.solid(PaintKit.GOLD))
        canvas.drawCircle(cx, cy - r * 0.08f, r * 0.24f, PaintKit.solid(PaintKit.INK))
        canvas.drawRect(cx - r * 0.1f, cy, cx + r * 0.1f, cy + r * 0.42f, PaintKit.solid(PaintKit.INK))
    }

    /**
     * Name on a soft, dark background. Through [labelScale] (base zoom/zoom)
     * it stays readable when zooming out.
     */
    fun label(canvas: Canvas, text: String, cx: Float, cy: Float, labelScale: Float) {
        val p: Paint = PaintKit.text
        p.textSize = TH * 0.17f * labelScale
        val half = p.measureText(text) / 2f
        PaintKit.blot(canvas, cx, cy - p.textSize * 0.35f, half * 1.5f + p.textSize, p.textSize * 1.5f, 0x8C0A0714.toInt())
        p.color = PaintKit.WHITE
        canvas.drawText(text, cx, cy, p)
    }
}
