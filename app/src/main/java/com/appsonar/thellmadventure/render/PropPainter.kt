package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Picture
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.SLOT_COLORS
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paints every prop procedurally – a separate drawing per [PropType],
 * tinted via palette and colour slot. The AI only picks type, position and
 * colour.
 *
 * Everything static ([baseImage]) is recorded ONCE per appearance into a
 * [Picture] and only played back afterwards; flames, pendulums and displays
 * are painted over it by [animatedParts]. Within both, (0,0) is the tile centre.
 */
object PropPainter {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private const val WOOD = 0xFF8A5A34.toInt()
    private const val IRON = 0xFF4A4E56.toInt()
    private const val STONE = 0xFF8C8478.toInt()
    private const val DARK = PaintKit.INK

    private data class Appearance(val type: PropType, val color: Int, val palette: Palette, val state: Int)

    // Recording area: origin far enough inside that tall things fit as well.
    private const val IMAGE_W = 280
    private const val IMAGE_H = 300
    private const val CENTER_X = 140f
    private const val CENTER_Y = 220f

    private val images = object : LinkedHashMap<Appearance, Picture>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Appearance, Picture>): Boolean = size > 96
    }

    private fun isOn(prop: Prop) = prop.states["an"] == true

    fun draw(
        canvas: Canvas, prop: Prop, palette: Palette, timeMs: Long,
        shadowX: Float = -0.45f, shadowY: Float = 0.2f,
    ) {
        val cx = IsoMath.tileCenterX(prop.tx, prop.ty)
        val cy = IsoMath.tileCenterY(prop.tx, prop.ty)
        if (prop.type != PropType.TEPPICH) PaintKit.dropShadow(canvas, cx, cy, shadowWidth(prop.type), shadowX, shadowY)

        canvas.save()
        canvas.translate(cx, cy)
        // Greenery sways barely noticeably in the draught.
        if (prop.type == PropType.PFLANZE) canvas.skew(sin(timeMs / 1300f + prop.tx) * 0.018f, 0f)
        canvas.save()
        canvas.translate(-CENTER_X, -CENTER_Y)
        canvas.drawPicture(images.getOrPut(appearance(prop, palette)) { record(prop, palette) })
        canvas.restore()
        animatedParts(canvas, prop, palette, timeMs)
        if (prop.states["verschlossen"] == true) RoomRenderer.lock(canvas, TW * 0.20f, -TH * 0.62f, TH * 0.13f)
        if (prop.itemId != null) gloss(canvas, -height(prop.type) - TH * 0.20f, timeMs)
        canvas.restore()
    }

    private fun appearance(prop: Prop, palette: Palette) = Appearance(
        prop.type, prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1), palette,
        (if (prop.states["offen"] == true) 1 else 0) or (if (isOn(prop)) 2 else 0) or
            (if (prop.states["kaputt"] == true) 4 else 0) or (if (prop.states["an"] == false) 8 else 0),
    )

    private fun record(prop: Prop, palette: Palette): Picture = Picture().apply {
        val c = beginRecording(IMAGE_W, IMAGE_H)
        c.translate(CENTER_X, CENTER_Y)
        baseImage(c, prop, palette)
        if (prop.states["kaputt"] == true) damage(c, prop.type)
        endRecording()
    }

    private fun shadowWidth(type: PropType): Float = TW * when (type) {
        PropType.LAMPE, PropType.HEBEL, PropType.ROHR, PropType.SCHILD, PropType.KAKTUS, PropType.LEITER -> 0.15f
        PropType.STUHL, PropType.UHR, PropType.PFLANZE, PropType.PILZ, PropType.SPIEGEL, PropType.ANKER, PropType.STATUE -> 0.20f
        PropType.FASS, PropType.KESSEL, PropType.SEIL, PropType.KRISTALL, PropType.TERMINAL -> 0.24f
        else -> 0.30f
    }

    /** Approximate height in world pixels – that is where the sparkle of a find sits. */
    private fun height(type: PropType): Float = TH * when (type) {
        PropType.TEPPICH -> 0.1f
        PropType.SEIL, PropType.HEBEL -> 0.5f
        PropType.BETT, PropType.KONSOLE, PropType.TISCH, PropType.STEIN -> 0.7f
        PropType.KISTE, PropType.TRUHE, PropType.FASS, PropType.KESSEL, PropType.ALTAR, PropType.STUHL, PropType.PILZ -> 0.95f
        else -> 1.45f
    }

    private fun baseImage(c: Canvas, prop: Prop, palette: Palette) {
        val color = SLOT_COLORS[prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1)]
        val open = prop.states["offen"] == true
        when (prop.type) {
            PropType.KISTE -> crate(c, color, open)
            PropType.TRUHE -> chest(c, color, open)
            PropType.FASS -> barrel(c, color)
            PropType.REGAL -> shelf(c, color)
            PropType.TISCH -> table(c, color)
            PropType.STUHL -> chair(c, color)
            PropType.BETT -> bed(c, color)
            PropType.OFEN -> stove(c, color)
            PropType.KAMIN -> fireplace(c, color)
            PropType.TERMINAL -> terminal(c, color)
            PropType.KONSOLE -> console(c, color)
            PropType.HEBEL -> lever(c, color, isOn(prop))
            PropType.ROHR -> pipe(c, color)
            PropType.LAMPE -> lamp(c, color, prop.states["an"] != false)
            PropType.STATUE -> statue(c, color)
            PropType.BRUNNEN -> fountain(c, color)
            PropType.KESSEL -> kettle(c, color)
            PropType.PFLANZE -> plant(c, color)
            PropType.KAKTUS -> cactus(c, color)
            PropType.PILZ -> mushroom(c, color)
            PropType.KRISTALL -> crystal(c, color)
            PropType.STEIN -> stone(c)
            PropType.TEPPICH -> carpet(c, color)
            PropType.SCHILD -> sign(c, color)
            PropType.SPIEGEL -> mirror(c, color, palette)
            PropType.ALTAR -> altar(c, color)
            PropType.ANKER -> anchor(c)
            PropType.SEIL -> rope(c, color)
            PropType.LEITER -> ladder(c, color)
            PropType.UHR -> clock(c, color)
        }
    }

    // ---- Small helpers -----------------------------------------------------------

    private inline fun left(c: Canvas, hw: Float, hh: Float, baseY: Float = 0f, cx: Float = 0f, block: () -> Unit) =
        PaintKit.leftSide(c, cx, baseY, hw, hh, block)

    private inline fun right(c: Canvas, hw: Float, hh: Float, baseY: Float = 0f, cx: Float = 0f, block: () -> Unit) =
        PaintKit.rightSide(c, cx, baseY, hw, hh, block)

    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) =
        c.drawRoundRect(l, t, r, b, radius, radius, PaintKit.solid(color))

    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) =
        c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, PaintKit.solid(color))

    /** Round rod between two points: dark core, bright gloss stripe. */
    private fun rod(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Int) {
        c.drawLine(x0, y0, x1, y1, PaintKit.line(PaintKit.cool(color, 0.62f, 6), thickness))
        c.drawLine(x0 + thickness * 0.12f, y0, x1 + thickness * 0.12f, y1, PaintKit.line(PaintKit.warm(color, 1.0f), thickness * 0.62f))
        c.drawLine(x0 + thickness * 0.2f, y0, x1 + thickness * 0.2f, y1, PaintKit.line(PaintKit.warm(color, 1.4f, 14), thickness * 0.2f))
    }

    private fun across(r: Float, color: Int, dark: Float = 0.6f, bright: Float = 1.28f) =
        PaintKit.gradient(-r, 0f, r, 0f, PaintKit.cool(color, dark), PaintKit.warm(color, bright, 14))

    private fun pulse(timeMs: Long, min: Int, max: Int, tempo: Float = 350f): Int =
        (min + (max - min) * (sin(timeMs / tempo) + 1f) / 2f).toInt()

    // ---- Furniture and containers --------------------------------------------------

    private fun crate(c: Canvas, color: Int, open: Boolean) {
        val hw = TW * 0.29f; val hh = TH * 0.29f; val h = TH * 0.66f
        PaintKit.cube(c, 0f, 0f, hw, hh, h, color)
        fun side(f: Float) {
            val joint = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.32f), 170), 1.4f)
            for (i in 1..3) c.drawLine(0f, -h * i / 4f, hw, -h * i / 4f, joint)
            val strip = PaintKit.shade(color, f)
            // Frame and brace, with shadow edge
            c.drawLine(4f, -5f, hw - 4f, -h + 5f, PaintKit.line(PaintKit.shade(strip, 0.62f), 7f))
            c.drawLine(4f, -6.2f, hw - 4f, -h + 3.8f, PaintKit.line(strip, 5f))
            for (x in floatArrayOf(0f, hw - 6.5f)) {
                c.drawRect(x, -h, x + 6.5f, 0f, PaintKit.solid(strip))
                c.drawRect(x + 6.5f, -h, x + 7.6f, 0f, PaintKit.solid(PaintKit.withAlpha(DARK, 90)))
                for (y in floatArrayOf(-4f, -h + 4f)) c.drawCircle(x + 3.2f, y, 1.1f, PaintKit.solid(PaintKit.shade(color, 0.35f)))
            }
        }
        left(c, hw, hh) { side(0.78f) }
        right(c, hw, hh) { side(1.16f) }
        if (open) {
            c.drawPath(PaintKit.diamond(0f, -h, hw * 0.86f, hh * 0.86f), PaintKit.solid(DARK))
            c.drawPath(PaintKit.poly(-hw * 0.7f, -h + 1f, 0f, -h + hh * 0.72f, hw * 0.7f, -h + 1f, 0f, -h - hh * 0.2f), PaintKit.solid(0xFF8C7434.toInt()))
            // The lid leans behind it
            c.drawPath(PaintKit.poly(-hw, -h, 0f, -h - hh, 0f, -h - hh - TH * 0.5f, -hw, -h - TH * 0.5f), PaintKit.gradient(-hw, 0f, 0f, 0f, PaintKit.shade(color, 0.6f), PaintKit.shade(color, 0.9f)))
        } else {
            PaintKit.area(c, 0f, -h, hw, hh) {
                val joint = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(color, 0.5f), 150))
                for (i in 1..3) c.drawRect(i / 4f - 0.01f, 0f, i / 4f + 0.01f, 1f, joint)
                c.drawRect(0f, 0.10f, 1f, 0.22f, PaintKit.solid(PaintKit.shade(color, 1.42f)))
                c.drawRect(0f, 0.78f, 1f, 0.90f, PaintKit.solid(PaintKit.shade(color, 1.42f)))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, color, 2.2f)
    }

    private fun chest(c: Canvas, color: Int, open: Boolean) {
        val hw = TW * 0.31f; val hh = TH * 0.31f; val h = TH * 0.44f
        val iron = PaintKit.shade(IRON, 0.8f)
        PaintKit.cube(c, 0f, 0f, hw, hh, h, color)
        fun planks() {
            val joint = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.32f), 170), 1.3f)
            for (i in 1..2) c.drawLine(0f, -h * i / 3f, hw, -h * i / 3f, joint)
        }
        left(c, hw, hh) { planks(); for (x in floatArrayOf(0f, hw - 5f)) c.drawRect(x, -h, x + 5f, 0f, PaintKit.solid(PaintKit.shade(iron, 0.8f))) }
        right(c, hw, hh) {
            planks()
            for (x in floatArrayOf(0f, hw * 0.24f, hw * 0.68f, hw - 5f)) c.drawRect(x, -h, x + 5f, 0f, PaintKit.solid(PaintKit.shade(iron, 1.25f)))
        }
        // Lid: profile of the arch on the left side, extruded towards the back right
        val ax = -hw; val ay = -h; val fx = 0f; val fy = -h + hh
        val wx = hw; val wy = -hh // extrusion direction
        val kx = (ax + fx) / 2f; val ky = (ay + fy) / 2f - TH * 0.58f
        val mx = (ax + 2 * kx + fx) / 4f; val my = (ay + 2 * ky + fy) / 4f
        if (open) {
            c.drawPath(PaintKit.diamond(0f, -h, hw * 0.90f, hh * 0.90f), PaintKit.solid(DARK))
            // Lined with fabric – whether something lies inside is shown by the sparkle alone
            c.drawPath(PaintKit.poly(-hw * 0.72f, -h + 2f, 0f, -h + hh * 0.76f, hw * 0.72f, -h + 2f, 0f, -h - hh * 0.10f), PaintKit.gradient(-hw, 0f, hw, 0f, 0xFF4A1A22.toInt(), 0xFF8E3240.toInt()))
            val inner = PaintKit.poly(ax, ay, ax + wx, ay + wy, ax + wx, ay + wy - TH * 0.50f, ax, ay - TH * 0.50f)
            c.drawPath(inner, PaintKit.gradient(0f, ay - TH * 0.5f, 0f, ay, PaintKit.shade(color, 0.95f), PaintKit.shade(color, 0.45f)))
            c.drawPath(inner, PaintKit.line(iron, 3f))
            return
        }
        c.drawPath(
            Path().apply { moveTo(ax, ay); quadTo(kx, ky, fx, fy); close() },
            PaintKit.gradient(0f, my, 0f, fy, PaintKit.cool(color, 0.86f), PaintKit.cool(color, 0.58f)),
        )
        fun frontArch(s: Float) = Path().apply {
            moveTo(fx + wx * s, fy + wy * s)
            quadTo((fx + kx) / 2f + wx * s, (fy + ky) / 2f + wy * s, mx + wx * s, my + wy * s)
        }
        c.drawPath(
            Path().apply {
                moveTo(fx, fy)
                lineTo(fx + wx, fy + wy)
                quadTo((fx + kx) / 2f + wx, (fy + ky) / 2f + wy, mx + wx, my + wy)
                lineTo(mx, my)
                quadTo((fx + kx) / 2f, (fy + ky) / 2f, fx, fy)
                close()
            },
            PaintKit.gradient(0f, my + wy, 0f, fy, PaintKit.warm(color, 1.45f, 18), PaintKit.warm(color, 0.92f)),
        )
        for (s in floatArrayOf(0.05f, 0.30f, 0.74f, 0.96f)) c.drawPath(frontArch(s), PaintKit.line(PaintKit.shade(iron, 1.3f), 5f))
        c.drawLine(fx, fy, fx + wx, fy + wy, PaintKit.line(PaintKit.shade(iron, 1.1f), 3.4f))
        right(c, hw, hh) {
            rr(c, hw * 0.40f, -h - 5f, hw * 0.62f, -h + 12f, 2.5f, PaintKit.shade(PaintKit.GOLD, 0.62f))
            rr(c, hw * 0.41f, -h - 5f, hw * 0.62f, -h + 10.6f, 2.5f, PaintKit.GOLD)
            c.drawCircle(hw * 0.515f, -h + 1f, 2f, PaintKit.solid(DARK))
            c.drawRect(hw * 0.515f - 0.9f, -h + 1f, hw * 0.515f + 0.9f, -h + 6.5f, PaintKit.solid(DARK))
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, color, 2f)
    }

    private fun barrel(c: Canvas, color: Int) {
        val r = TW * 0.195f; val belly = TW * 0.245f; val h = TH * 0.88f
        val form = Path().apply {
            moveTo(-r, -h)
            quadTo(-belly * 1.12f, -h * 0.5f, -r, 0f)
            quadTo(-r * 0.9f, r * 0.5f, 0f, r * 0.5f)
            quadTo(r * 0.9f, r * 0.5f, r, 0f)
            quadTo(belly * 1.12f, -h * 0.5f, r, -h)
            close()
        }
        c.drawPath(form, PaintKit.gradient(-belly, 0f, belly * 0.5f, 0f, PaintKit.cool(color, 0.46f), PaintKit.warm(color, 1.26f, 18)))
        c.drawPath(form, PaintKit.gradient(belly * 0.5f, 0f, belly, 0f, 0x00100818, 0x78100818))
        c.save()
        c.clipPath(form)
        val stave = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.34f), 150), 1.3f)
        for (k in -3..3) {
            val u = sin(k * 0.42f)
            c.drawPath(Path().apply { moveTo(u * r, -h); quadTo(u * belly * 1.12f, -h * 0.5f, u * r, r * 0.5f) }, stave)
        }
        // Iron hoops follow the curvature
        for ((y, br) in listOf(-h * 0.86f to r * 1.02f, -h * 0.62f to belly, -h * 0.28f to belly, -h * 0.05f to r * 1.02f)) {
            c.drawPath(Path().apply { moveTo(-br * 1.1f, y); quadTo(0f, y + br * 0.95f, br * 1.1f, y) }, PaintKit.line(PaintKit.shade(IRON, 0.62f), 6.2f))
            c.drawPath(Path().apply { moveTo(-br * 0.1f, y + br * 0.44f); quadTo(br * 0.5f, y + br * 0.42f, br * 0.9f, y + br * 0.12f) }, PaintKit.line(PaintKit.shade(IRON, 1.55f), 2f))
        }
        c.restore()
        oval(c, 0f, -h, r, r * 0.5f, PaintKit.shade(color, 0.62f))
        c.drawOval(-r * 0.86f, -h - r * 0.40f, r * 0.86f, -h + r * 0.44f, across(r, color, 0.86f, 1.34f))
        for (k in -2..2) c.drawLine(k * r * 0.3f - 5f, -h - r * 0.34f * (1f - k * k * 0.1f), k * r * 0.3f + 5f, -h + r * 0.38f * (1f - k * k * 0.1f), stave)
    }

    private fun shelf(c: Canvas, color: Int) {
        val hw = TW * 0.30f; val hh = TH * 0.30f; val h = TH * 1.62f
        PaintKit.cube(c, 0f, 0f, hw, hh, h, PaintKit.shade(color, 0.92f))
        left(c, hw, hh) {
            val joint = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.3f), 130), 1.2f)
            c.drawLine(hw * 0.5f, -h, hw * 0.5f, 0f, joint)
        }
        right(c, hw, hh) {
            c.drawRect(3.5f, -h + 5f, hw - 3.5f, -5f, PaintKit.gradient(0f, -h, 0f, 0f, PaintKit.shade(color, 0.34f), PaintKit.shade(color, 0.24f)))
            val colorful = intArrayOf(0xFF9C3B2E.toInt(), 0xFF2F6A58.toInt(), 0xFFC79A3E.toInt(), 0xFF3B568C.toInt(), 0xFF7B4A76.toInt(), 0xFFB8A488.toInt())
            val compartment = (h - 10f) / 4f
            for (row in 0..3) {
                val floor = -5f - row * compartment
                var x = 5.5f
                var i = row * 3
                while (x < hw - 8f) {
                    val width = 3.2f + (i * 7 % 5) * 0.6f
                    val high = compartment * (0.52f + (i * 5 % 4) * 0.09f)
                    if ((i * 11 + row) % 7 == 0) {
                        // A jug between the books
                        oval(c, x + 4f, floor - 6.5f, 4.2f, 5.6f, PaintKit.warm(0xFF9A7A56.toInt(), 1.1f))
                        c.drawRect(x + 2.2f, floor - 14f, x + 5.8f, floor - 10f, PaintKit.solid(0xFF7A5E40.toInt()))
                        x += 9.5f
                    } else {
                        val f = colorful[(i * 3 + row) % colorful.size]
                        c.drawRect(x, floor - high, x + width, floor - 1.5f, PaintKit.gradient(x, 0f, x + width, 0f, PaintKit.shade(f, 0.72f), PaintKit.warm(f, 1.2f)))
                        c.drawRect(x, floor - high * 0.82f, x + width, floor - high * 0.74f, PaintKit.solid(PaintKit.withAlpha(PaintKit.GOLD, 190)))
                        x += width + 0.7f
                    }
                    i++
                }
                c.drawRect(2.5f, floor - 1.5f, hw - 2.5f, floor + 2f, PaintKit.solid(PaintKit.warm(color, 1.2f)))
                c.drawRect(3.5f, floor + 2f, hw - 3.5f, floor + 6f, PaintKit.solid(0x60100810))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, color, 2.2f)
    }

    /** Table top with thickness, slightly overhanging. */
    private fun slab(c: Canvas, y: Float, hw: Float, hh: Float, thickness: Float, color: Int) {
        PaintKit.cube(c, 0f, y, hw, hh, thickness, color)
        PaintKit.area(c, 0f, y - thickness, hw, hh) {
            val joint = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(color, 0.55f), 130))
            for (i in 1..3) c.drawRect(0f, i / 4f - 0.008f, 1f, i / 4f + 0.008f, joint)
        }
    }

    private fun table(c: Canvas, color: Int) {
        val y = -TH * 0.46f
        val hw = TW * 0.35f; val hh = TH * 0.35f
        for ((x, yy) in listOf(0f to -hh * 0.72f, -hw * 0.76f to 0f, hw * 0.76f to 0f, 0f to hh * 0.74f)) {
            c.drawRect(x - 3.4f, y + yy, x + 3.4f, yy + 2f, PaintKit.gradient(x - 3.4f, 0f, x + 3.4f, 0f, PaintKit.cool(color, 0.42f), PaintKit.warm(color, 0.88f)))
        }
        PaintKit.blot(c, 0f, 2f, hw * 0.9f, hh * 0.9f, 0x46080510)
        slab(c, y, hw, hh, TH * 0.085f, color)
        val top = y - TH * 0.085f
        // Plate and cup
        oval(c, -hw * 0.18f, top + hh * 0.10f, 11f, 5.6f, 0xFF8E8578.toInt())
        oval(c, -hw * 0.18f, top + hh * 0.07f, 10.4f, 5.2f, 0xFFE2D8C4.toInt())
        oval(c, -hw * 0.18f, top + hh * 0.09f, 6.6f, 3.2f, 0xFFC9BDA6.toInt())
        c.save()
        c.translate(hw * 0.28f, top - hh * 0.10f)
        PaintKit.cylinderWall(c, 0f, -12f, 0f, 4.8f, 4.2f, 0xFF9C8A6C.toInt())
        oval(c, 0f, -12f, 4.8f, 2.3f, 0xFF4A3220.toInt())
        c.restore()
    }

    private fun chair(c: Canvas, color: Int) {
        val hw = TW * 0.155f; val hh = TH * 0.155f; val seat = -TH * 0.36f
        val leg = PaintKit.line(PaintKit.shade(color, 0.58f), 3.8f)
        for ((x, y) in listOf(0f to -hh, -hw to 0f, hw to 0f, 0f to hh)) c.drawLine(x * 0.84f, seat + y, x * 0.9f, y, leg)
        // Backrest on the rear left edge
        val backrest = PaintKit.poly(-hw, seat, 0f, seat - hh, 0f, seat - hh - TH * 0.56f, -hw, seat - TH * 0.56f)
        c.drawPath(backrest, PaintKit.gradient(-hw, 0f, 0f, 0f, PaintKit.warm(color, 0.70f), PaintKit.warm(color, 1.05f)))
        c.drawPath(backrest, PaintKit.line(PaintKit.shade(color, 0.5f), 1.6f))
        c.drawLine(-hw * 0.66f, seat - TH * 0.50f, -hw * 0.66f, seat - TH * 0.10f, PaintKit.line(PaintKit.shade(color, 0.5f), 2f))
        c.drawLine(-hw * 0.33f, seat - TH * 0.55f, -hw * 0.33f, seat - TH * 0.16f, PaintKit.line(PaintKit.shade(color, 0.5f), 2f))
        PaintKit.cube(c, 0f, seat + 2f, hw, hh, TH * 0.09f, color)
    }

    private fun bed(c: Canvas, color: Int) {
        val hw = TW * 0.38f; val hh = TH * 0.38f; val frame = TH * 0.24f
        // Headboard at the back left
        val head = PaintKit.poly(-hw, -frame, 0f, -frame - hh, 0f, -TH * 0.86f - hh, -hw, -TH * 0.86f)
        c.drawPath(head, PaintKit.gradient(-hw, 0f, 0f, 0f, PaintKit.warm(WOOD, 0.62f), PaintKit.warm(WOOD, 1.02f)))
        c.drawPath(head, PaintKit.line(PaintKit.shade(WOOD, 0.5f), 2f))
        PaintKit.cube(c, 0f, 0f, hw, hh, frame, WOOD)
        // Mattress and blanket with a folded-back edge
        val m = -frame - TH * 0.11f
        PaintKit.cube(c, 0f, -frame + 1f, hw * 0.95f, hh * 0.95f, TH * 0.12f, 0xFFE8E0D0.toInt())
        PaintKit.area(c, 0f, m, hw * 0.95f, hh * 0.95f) {
            c.drawRect(0.36f, 0f, 1f, 1f, PaintKit.gradient(0.36f, 0f, 1f, 0f, PaintKit.warm(color, 0.96f), PaintKit.warm(color, 1.22f, 16)))
            c.drawRect(0.30f, 0f, 0.40f, 1f, PaintKit.solid(PaintKit.warm(color, 1.5f, 22)))
            val fold = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(color, 0.42f), 110), 0.022f)
            c.drawLine(0.46f, 0.18f, 0.94f, 0.28f, fold)
            c.drawLine(0.44f, 0.60f, 0.88f, 0.52f, fold)
            c.drawLine(0.56f, 0.86f, 0.96f, 0.80f, fold)
            c.drawRoundRect(0.045f, 0.16f, 0.27f, 0.86f, 0.10f, 0.10f, PaintKit.solid(0xFFB8AE9E.toInt()))
            c.drawRoundRect(0.035f, 0.13f, 0.26f, 0.83f, 0.10f, 0.10f, PaintKit.solid(0xFFFBF6EA.toInt()))
        }
        // The blanket hangs over the edge at the front
        val dw = hw * 0.95f; val dh = hh * 0.95f
        right(c, dw, dh, -frame + 1f) { c.drawRect(0f, -TH * 0.12f, dw, 3f, PaintKit.gradient(0f, -TH * 0.12f, 0f, 3f, PaintKit.warm(color, 1.0f), PaintKit.warm(color, 0.68f))) }
        left(c, dw, dh, -frame + 1f) { c.drawRect(dw * 0.36f, -TH * 0.12f, dw, 3f, PaintKit.gradient(0f, -TH * 0.12f, 0f, 3f, PaintKit.cool(color, 0.74f), PaintKit.cool(color, 0.48f))) }
    }

    // ---- Fire and machinery ----------------------------------------------------------

    private fun stove(c: Canvas, color: Int) {
        val castIron = PaintKit.mix(0xFF3E4046.toInt(), color, 0.28f)
        val hw = TW * 0.27f; val hh = TH * 0.27f; val h = TH * 0.80f
        // Pipe first, it stands at the back
        PaintKit.cylinder(c, 0f, -h - hh * 0.35f, TW * 0.055f, TH * 0.80f, PaintKit.shade(castIron, 0.9f))
        PaintKit.cylinderWall(c, 0f, -h - hh * 0.35f - TH * 0.42f, -h - hh * 0.35f - TH * 0.34f, TW * 0.068f, TW * 0.068f, PaintKit.shade(castIron, 1.15f))
        for ((x, y) in listOf(-hw * 0.86f to 0f, hw * 0.86f to 0f, 0f to hh * 0.86f)) c.drawRect(x - 3.5f, y - 8f, x + 3.5f, y + 2f, PaintKit.solid(PaintKit.shade(castIron, 0.5f)))
        PaintKit.cube(c, 0f, -6f, hw, hh, h - 6f, castIron)
        PaintKit.cube(c, 0f, -h + 1f, hw * 1.08f, hh * 1.08f, 5f, PaintKit.shade(castIron, 1.12f))
        PaintKit.area(c, 0f, -h - 4f, hw, hh) {
            c.drawCircle(0.62f, 0.60f, 0.20f, PaintKit.line(PaintKit.shade(castIron, 0.5f), 0.05f))
            c.drawCircle(0.62f, 0.60f, 0.09f, PaintKit.line(PaintKit.shade(castIron, 0.5f), 0.04f))
        }
        right(c, hw, hh, -6f) {
            rr(c, hw * 0.16f, -h * 0.74f, hw * 0.86f, -h * 0.24f, 4f, PaintKit.shade(castIron, 1.45f))
            rr(c, hw * 0.22f, -h * 0.70f, hw * 0.80f, -h * 0.28f, 3f, 0xFF160C0A.toInt())
            rr(c, hw * 0.22f, -h * 0.17f, hw * 0.80f, -h * 0.07f, 2f, PaintKit.shade(castIron, 0.55f))
            c.drawCircle(hw * 0.80f, -h * 0.49f, 2.4f, PaintKit.solid(PaintKit.GOLD))
        }
        left(c, hw, hh, -6f) { for (k in 0..2) c.drawRect(hw * 0.2f, -h * (0.30f + k * 0.14f), hw * 0.8f, -h * (0.27f + k * 0.14f), PaintKit.solid(PaintKit.shade(castIron, 0.42f))) }
        PaintKit.cubeEdges(c, 0f, -6f, hw, hh, h - 6f, castIron, 2f)
    }

    private val fireplaceHw = TW * 0.36f
    private val fireplaceHh = TH * 0.36f
    private val fireplaceH = TH * 1.72f

    private fun fireplaceOpening(border: Float) = Path().apply {
        val l = fireplaceHw * 0.15f - border
        val r = fireplaceHw * 0.85f + border
        val top = -fireplaceH * 0.50f - border
        moveTo(l, -3f)
        lineTo(l, top * 0.66f)
        quadTo(l, top, (l + r) / 2f, top)
        quadTo(r, top, r, top * 0.66f)
        lineTo(r, -3f)
        close()
    }

    private fun fireplace(c: Canvas, color: Int) {
        val stone = PaintKit.mix(0xFF8E8078.toInt(), color, 0.20f)
        /** Masonry on a side face of width [b] and height [h]. */
        fun wall(b: Float, h: Float, salt: Int, tone: (Float) -> Int) {
            val layers = (h / 13f).toInt()
            val row = h / layers
            for (z in 0 until layers) {
                var x = if (z % 2 == 0) 0f else -8f
                var i = 0
                while (x < b) {
                    val brickLength = 14f + ((i * 7 + z * 5 + salt) % 4) * 2.4f
                    val l = maxOf(0f, x) + 0.9f
                    val r = minOf(b, x + brickLength) - 0.9f
                    if (r - l > 1.5f) rr(c, l, -(z + 1) * row + 0.9f, r, -z * row - 0.9f, 1.8f, tone(0.78f + ((i * 11 + z * 13 + salt) % 5) * 0.085f))
                    x += brickLength
                    i++
                }
            }
        }
        val stoneTone = { f: Float -> PaintKit.cool(stone, f * 0.78f, 8) }
        val warm = { f: Float -> PaintKit.warm(stone, f * 1.08f, 8) }
        val bottom = fireplaceH * 0.62f
        PaintKit.cube(c, 0f, 0f, fireplaceHw, fireplaceHh, bottom, PaintKit.shade(stone, 0.55f))
        left(c, fireplaceHw, fireplaceHh) { wall(fireplaceHw, bottom, 3, stoneTone) }
        right(c, fireplaceHw, fireplaceHh) {
            wall(fireplaceHw, bottom, 0, warm)
            c.drawPath(fireplaceOpening(5f), PaintKit.solid(PaintKit.warm(stone, 1.28f)))
            c.drawPath(fireplaceOpening(0f), PaintKit.solid(0xFF140807.toInt()))
            // Cold wood always lies ready
            c.drawLine(fireplaceHw * 0.24f, -6f, fireplaceHw * 0.76f, -10f, PaintKit.line(0xFF4A2A18.toInt(), 7f))
            c.drawLine(fireplaceHw * 0.27f, -11f, fireplaceHw * 0.74f, -6f, PaintKit.line(0xFF5E3A20.toInt(), 6f))
        }
        // Wooden mantel, on top of it the narrower flue
        val sill = TH * 0.11f
        PaintKit.cube(c, 0f, -bottom, fireplaceHw * 1.10f, fireplaceHh * 1.10f, sill, PaintKit.warm(WOOD, 0.95f))
        val hw = fireplaceHw * 0.74f; val hh = fireplaceHh * 0.74f
        val foot = -bottom - sill
        val high = fireplaceH - bottom - sill
        PaintKit.blot(c, -6f, foot + 2f, hw * 1.3f, hh * 1.3f, 0x8C080510.toInt())
        PaintKit.cube(c, 0f, foot, hw, hh, high, PaintKit.shade(stone, 0.55f))
        left(c, hw, hh, foot) { wall(hw, high, 5, stoneTone) }
        right(c, hw, hh, foot) { wall(hw, high, 2, warm) }
        PaintKit.cube(c, 0f, foot - high, hw * 1.12f, hh * 1.12f, 5f, PaintKit.shade(stone, 1.04f))
        PaintKit.area(c, 0f, foot - high - 5f, hw, hh) { c.drawRect(0.24f, 0.24f, 0.76f, 0.76f, PaintKit.solid(0xFF1E1614.toInt())) }
    }

    /** Blazing flames with their base at ([x], [y]), within an area [width] × [height]. */
    private fun flames(c: Canvas, x: Float, y: Float, width: Float, height: Float, timeMs: Long) {
        PaintKit.blot(c, x, y - height * 0.2f, width * 0.8f, height * 0.8f, 0xB4FF7A1E.toInt())
        for (i in FLAMES.indices step 4) {
            val dx = FLAMES[i] * width
            val scale = FLAMES[i + 1]
            val flameH = height * scale * (1f + 0.13f * sin(timeMs / 95f + i * 2.1f) + 0.06f * sin(timeMs / 41f + i))
            val b = width * FLAMES[i + 2]
            val sway = sin(timeMs / 140f + i * 1.3f) * width * 0.06f
            c.drawPath(
                Path().apply {
                    moveTo(x + dx - b, y)
                    cubicTo(x + dx - b * 1.4f, y - flameH * 0.5f, x + dx + sway * 0.3f, y - flameH * 0.6f, x + dx + sway, y - flameH)
                    cubicTo(x + dx + b * 0.6f + sway * 0.4f, y - flameH * 0.6f, x + dx + b * 1.6f, y - flameH * 0.42f, x + dx + b, y)
                    close()
                },
                PaintKit.solid(FLAME_COLORS[FLAMES[i + 3].toInt()]),
            )
        }
    }

    // per tongue: offset, height, half width, colour
    private val FLAMES = floatArrayOf(
        -0.26f, 0.62f, 0.17f, 0f, 0.27f, 0.70f, 0.17f, 0f, 0.02f, 0.98f, 0.24f, 0f,
        -0.15f, 0.56f, 0.15f, 1f, 0.16f, 0.60f, 0.14f, 1f, 0.02f, 0.80f, 0.18f, 1f,
        0.00f, 0.54f, 0.13f, 2f, 0.02f, 0.32f, 0.09f, 3f,
    )
    private val FLAME_COLORS = intArrayOf(0xFFF26A1B.toInt(), 0xFFFF9A2C.toInt(), 0xFFFFCB52.toInt(), 0xFFFFF2C0.toInt())

    private val terminalHw = TW * 0.23f
    private val terminalHh = TH * 0.23f
    private val terminalH = TH * 1.12f

    private fun terminal(c: Canvas, color: Int) {
        val plate = PaintKit.mix(0xFF59626E.toInt(), color, 0.35f)
        val hw = terminalHw; val hh = terminalHh; val h = terminalH
        PaintKit.cube(c, 0f, 0f, hw, hh, h, plate)
        PaintKit.cube(c, 0f, -h + 1f, hw * 1.06f, hh * 1.06f, 5f, PaintKit.shade(plate, 1.15f))
        right(c, hw, hh) {
            rr(c, hw * 0.10f, -h * 0.94f, hw * 0.92f, -h * 0.52f, 3.5f, PaintKit.shade(plate, 0.42f))
            rr(c, hw * 0.16f, -h * 0.915f, hw * 0.86f, -h * 0.545f, 2.5f, 0xFF0E1418.toInt())
            // Rows of keys
            for (z in 0..2) for (i in 0..4) rr(c, hw * (0.14f + i * 0.15f), -h * (0.44f - z * 0.075f), hw * (0.25f + i * 0.15f), -h * (0.39f - z * 0.075f), 1f, PaintKit.shade(plate, 1.5f - z * 0.1f))
            rr(c, hw * 0.14f, -h * 0.20f, hw * 0.60f, -h * 0.08f, 1.5f, PaintKit.shade(plate, 0.5f))
        }
        left(c, hw, hh) {
            for (k in 0..4) c.drawRect(hw * 0.2f, -h * (0.34f + k * 0.07f), hw * 0.8f, -h * (0.315f + k * 0.07f), PaintKit.solid(PaintKit.shade(plate, 0.4f)))
            c.drawRect(hw * 0.2f, -h * 0.16f, hw * 0.45f, -h * 0.12f, PaintKit.solid(PaintKit.GOLD))
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, plate, 2f)
    }

    private val consoleHw = TW * 0.33f
    private val consoleHh = TH * 0.33f
    private val consoleH = TH * 0.52f

    private fun console(c: Canvas, color: Int) {
        val plate = PaintKit.mix(0xFF59626E.toInt(), color, 0.35f)
        val hw = consoleHw; val hh = consoleHh; val h = consoleH
        PaintKit.cube(c, 0f, 0f, hw * 0.92f, hh * 0.92f, h * 0.8f, PaintKit.shade(plate, 0.8f))
        PaintKit.cube(c, 0f, -h * 0.72f, hw, hh, h * 0.28f, plate)
        right(c, hw * 0.92f, hh * 0.92f) {
            rr(c, hw * 0.10f, -h * 0.60f, hw * 0.44f, -h * 0.14f, 2f, PaintKit.shade(plate, 0.6f))
            rr(c, hw * 0.50f, -h * 0.60f, hw * 0.84f, -h * 0.14f, 2f, PaintKit.shade(plate, 0.6f))
        }
        PaintKit.area(c, 0f, -h, hw, hh) {
            c.drawRoundRect(0.07f, 0.07f, 0.93f, 0.93f, 0.05f, 0.05f, PaintKit.solid(PaintKit.shade(plate, 0.50f)))
            c.drawRoundRect(0.14f, 0.14f, 0.52f, 0.86f, 0.03f, 0.03f, PaintKit.solid(0xFF0E1418.toInt()))
            for (z in 0..2) {
                c.drawRect(0.60f, 0.20f + z * 0.13f, 0.88f, 0.225f + z * 0.13f, PaintKit.solid(PaintKit.shade(plate, 0.25f)))
                c.drawCircle(0.66f + z * 0.08f, 0.212f + z * 0.13f, 0.038f, PaintKit.solid(PaintKit.GOLD))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw * 0.92f, hh * 0.92f, h * 0.72f, plate, 2f)
    }

    private fun lever(c: Canvas, color: Int, on: Boolean) {
        val metal = PaintKit.mix(IRON, color, 0.3f)
        PaintKit.cube(c, 0f, 0f, TW * 0.16f, TH * 0.16f, TH * 0.20f, metal)
        PaintKit.area(c, 0f, -TH * 0.20f, TW * 0.16f, TH * 0.16f) { c.drawRoundRect(0.12f, 0.40f, 0.88f, 0.60f, 0.08f, 0.08f, PaintKit.solid(DARK)) }
        val s = if (on) 1f else -1f
        rod(c, 0f, -TH * 0.19f, s * TW * 0.13f, -TH * (if (on) 0.66f else 0.86f), 5.5f, 0xFF9AA2AA.toInt())
        val kx = s * TW * 0.135f; val ky = -TH * (if (on) 0.69f else 0.89f)
        c.drawCircle(kx, ky, 7f, PaintKit.gradient(kx - 7f, 0f, kx + 7f, 0f, 0xFF8A1E18.toInt(), 0xFFF0604A.toInt()))
        c.drawCircle(kx + 2f, ky - 2.4f, 1.8f, PaintKit.solid(0xC8FFFFFF.toInt()))
    }

    private fun pipe(c: Canvas, color: Int) {
        val metal = PaintKit.mix(0xFFA0704A.toInt(), color, 0.45f)
        val r = TW * 0.085f
        PaintKit.cylinderWall(c, 0f, -TH * 0.10f, 0f, r * 1.45f, r * 1.45f, PaintKit.shade(metal, 0.8f))
        PaintKit.cylinderWall(c, 0f, -TH * 1.22f, -TH * 0.10f, r, r, metal)
        // Bend to the right with flange
        c.drawPath(
            Path().apply {
                moveTo(-r, -TH * 1.20f)
                cubicTo(-r, -TH * 1.72f, r * 1.2f, -TH * 1.72f, TW * 0.20f, -TH * 1.72f)
                lineTo(TW * 0.20f, -TH * 1.72f + r * 2f)
                cubicTo(r * 1.6f, -TH * 1.72f + r * 2f, r, -TH * 1.44f, r, -TH * 1.20f)
                close()
            },
            PaintKit.gradient(0f, -TH * 1.72f, 0f, -TH * 1.20f, PaintKit.warm(metal, 1.35f, 16), PaintKit.cool(metal, 0.66f)),
        )
        rr(c, TW * 0.185f, -TH * 1.79f, TW * 0.235f, -TH * 1.72f + r * 2.4f, 2f, PaintKit.shade(metal, 0.78f))
        oval(c, TW * 0.235f, -TH * 1.72f + r, r * 0.42f, r * 1.08f, 0xFF1C1412.toInt())
        for (y in floatArrayOf(-0.34f, -1.02f)) PaintKit.cylinderWall(c, 0f, TH * y - 7f, TH * y, r * 1.28f, r * 1.28f, PaintKit.shade(metal, 0.92f))
        // Handwheel
        c.drawLine(r * 0.5f, -TH * 0.68f, r * 2.0f, -TH * 0.62f, PaintKit.line(PaintKit.shade(IRON, 1.2f), 4f))
        c.drawOval(r * 1.25f, -TH * 0.82f, r * 2.75f, -TH * 0.42f, PaintKit.line(0xFFB03A2C.toInt(), 4.4f))
        c.drawLine(r * 2.0f, -TH * 0.80f, r * 2.0f, -TH * 0.44f, PaintKit.line(0xFF8A2A20.toInt(), 2.6f))
    }

    private fun lamp(c: Canvas, color: Int, on: Boolean) {
        val metal = PaintKit.mix(0xFF6A5A48.toInt(), color, 0.35f)
        oval(c, 0f, 0f, 15f, 7.5f, PaintKit.shade(metal, 0.55f))
        c.drawOval(-13.5f, -9f, 13.5f, 4f, across(13f, metal))
        rod(c, 0f, -4f, 0f, -TH * 1.16f, 6f, metal)
        c.drawCircle(0f, -TH * 0.6f, 4.6f, across(5f, metal, 0.7f, 1.5f))
        // Lantern with four struts
        val u = -TH * 1.16f; val o = -TH * 1.66f
        c.drawPath(PaintKit.poly(-9f, u, 9f, u, 12f, o, -12f, o), if (on) PaintKit.gradient(0f, o, 0f, u, 0xFFFFC35A.toInt(), 0xFFFFF4CC.toInt()) else PaintKit.gradient(-12f, 0f, 12f, 0f, 0xFF3A4048.toInt(), 0xFF6E7A86.toInt()))
        val strut = PaintKit.line(PaintKit.shade(metal, 0.6f), 2.4f)
        c.drawLine(-9f, u, -12f, o, strut)
        c.drawLine(9f, u, 12f, o, strut)
        c.drawLine(0f, u, 0f, o, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(metal, 0.6f), 150), 1.6f))
        rr(c, -11f, u - 1f, 11f, u + 4f, 2f, PaintKit.shade(metal, 0.8f))
        c.drawPath(PaintKit.poly(-15f, o, 15f, o, 4f, o - 11f, -4f, o - 11f), across(14f, metal, 0.6f, 1.35f))
        c.drawCircle(0f, o - 13f, 3f, PaintKit.solid(PaintKit.warm(metal, 1.2f)))
    }

    private fun kettle(c: Canvas, color: Int) {
        val castIron = 0xFF34363C.toInt()
        val r = TW * 0.215f
        for (s in intArrayOf(-1, 1)) c.drawLine(s * r * 0.62f, -10f, s * r * 0.78f, 4f, PaintKit.line(PaintKit.shade(castIron, 0.7f), 5f))
        c.drawLine(0f, -4f, 0f, 10f, PaintKit.line(PaintKit.shade(castIron, 0.85f), 5f))
        c.drawPath(
            Path().apply {
                moveTo(-r * 0.92f, -TH * 0.66f)
                cubicTo(-r * 1.42f, -TH * 0.34f, -r * 0.85f, TH * 0.06f, 0f, TH * 0.06f)
                cubicTo(r * 0.85f, TH * 0.06f, r * 1.42f, -TH * 0.34f, r * 0.92f, -TH * 0.66f)
                close()
            },
            across(r * 1.1f, castIron, 0.55f, 2.0f),
        )
        oval(c, 0f, -TH * 0.66f, r * 1.06f, r * 0.50f, PaintKit.shade(castIron, 1.6f))
        oval(c, 0f, -TH * 0.66f, r * 0.90f, r * 0.40f, PaintKit.shade(castIron, 0.5f))
        c.drawOval(-r * 0.84f, -TH * 0.66f - r * 0.28f, r * 0.84f, -TH * 0.66f + r * 0.40f, across(r, PaintKit.warm(color, 1.1f), 0.8f, 1.5f))
        for (s in intArrayOf(-1, 1)) c.drawCircle(s * r * 1.16f, -TH * 0.44f, 5f, PaintKit.line(PaintKit.shade(castIron, 1.4f), 2.4f))
    }

    // ---- Stone and ornaments ----------------------------------------------------------

    private fun statue(c: Canvas, color: Int) {
        val stone = PaintKit.mix(0xFFA09A90.toInt(), color, 0.20f)
        PaintKit.cube(c, 0f, 0f, TW * 0.23f, TH * 0.23f, TH * 0.18f, PaintKit.shade(stone, 0.85f))
        PaintKit.cube(c, 0f, -TH * 0.18f, TW * 0.185f, TH * 0.185f, TH * 0.20f, stone)
        val y = -TH * 0.38f
        // Robe
        c.drawPath(
            Path().apply {
                moveTo(-13f, y + 3f)
                quadTo(-15f, y - 40f, -9f, y - 62f)
                quadTo(0f, y - 70f, 9f, y - 62f)
                quadTo(15f, y - 40f, 13f, y + 3f)
                quadTo(0f, y + 10f, -13f, y + 3f)
                close()
            },
            across(14f, stone, 0.55f, 1.35f),
        )
        val fold = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(stone, 0.42f), 150), 1.5f)
        c.drawLine(-5f, y - 40f, -7f, y + 3f, fold)
        c.drawLine(1f, y - 36f, 1f, y + 5f, fold)
        c.drawLine(6f, y - 40f, 8f, y + 3f, fold)
        // Head with hood, hands on the sword pommel
        c.drawPath(Path().apply { moveTo(-9f, y - 60f); quadTo(-12f, y - 84f, 0f, y - 85f); quadTo(12f, y - 84f, 9f, y - 60f); close() }, across(10f, stone, 0.6f, 1.3f))
        oval(c, 2f, y - 71f, 5.6f, 7.6f, PaintKit.shade(stone, 0.62f))
        c.drawLine(4f, y - 44f, 4f, y + 2f, PaintKit.line(PaintKit.warm(stone, 1.35f), 3.2f))
        c.drawLine(-3f, y - 38f, 11f, y - 38f, PaintKit.line(PaintKit.shade(stone, 0.8f), 3.2f))
        oval(c, 4f, y - 45f, 5.4f, 3.8f, PaintKit.warm(stone, 1.18f))
        // Moss on the pedestal
        for (k in 0..4) oval(c, -TW * 0.15f + k * 9f, -TH * 0.16f + (k * 7 % 5) * 1.6f, 4.5f, 2f, 0x826FA052.toInt())
    }

    private fun fountain(c: Canvas, color: Int) {
        val stone = PaintKit.mix(0xFF928A80.toInt(), color, 0.22f)
        val r = TW * 0.285f; val h = TH * 0.44f
        val beam = 0xFF6B4526.toInt()
        // the ring does not hide the rear post halves – the posts stand at the sides
        PaintKit.cylinderWall(c, 0f, -h, 0f, r, r, stone)
        // Stone courses in the ring
        for (course in 0..2) {
            val y = -h + course * h / 3f
            for (k in 0..8) {
                val w0 = PI.toFloat() * (k + (course % 2) * 0.5f) / 9f
                val w1 = w0 + PI.toFloat() / 9f * 0.92f
                if (w1 > PI.toFloat()) continue
                val x0 = -cos(w0) * r; val x1 = -cos(w1) * r
                val y0 = sin(w0) * r * 0.5f; val y1 = sin(w1) * r * 0.5f
                val bright = 0.62f + (k / 9f) * 0.55f + ((k * 5 + course * 3) % 4) * 0.05f
                c.drawPath(PaintKit.poly(x0, y + y0 + 1f, x1, y + y1 + 1f, x1, y + y1 + h / 3f - 1f, x0, y + y0 + h / 3f - 1f), PaintKit.solid(PaintKit.warm(stone, bright, 6)))
            }
        }
        oval(c, 0f, -h, r * 1.04f, r * 0.54f, PaintKit.warm(stone, 1.18f))
        oval(c, 0f, -h + 1f, r * 0.80f, r * 0.40f, 0xFF2A2622.toInt())
        c.drawOval(-r * 0.76f, -h + 5f - r * 0.30f, r * 0.76f, -h + 5f + r * 0.34f, PaintKit.gradient(-r, 0f, r, 0f, 0xFF1D5874.toInt(), 0xFF5FB4CC.toInt()))
        // Frame with roof, winch and bucket
        rod(c, -r * 0.88f, -h + 2f, -r * 0.88f, -TH * 1.42f, 6f, beam)
        rod(c, r * 0.88f, -h + 2f, r * 0.88f, -TH * 1.42f, 6f, beam)
        rod(c, -r * 0.95f, -TH * 1.16f, r * 0.95f, -TH * 1.16f, 5f, beam)
        c.drawLine(0f, -TH * 1.16f, 0f, -TH * 0.84f, PaintKit.line(0xFFC7A26A.toInt(), 2f))
        PaintKit.cylinderWall(c, 0f, -TH * 0.84f, -TH * 0.66f, 6.6f, 5f, WOOD)
        oval(c, 0f, -TH * 0.84f, 6.6f, 3f, 0xFF3A2416.toInt())
        val roof = 0xFF8A4A3A.toInt()
        c.drawPath(PaintKit.poly(-r * 1.22f, -TH * 1.36f, 0f, -TH * 1.92f, 0f, -TH * 1.44f), PaintKit.solid(PaintKit.cool(roof, 0.66f)))
        c.drawPath(PaintKit.poly(r * 1.22f, -TH * 1.36f, 0f, -TH * 1.92f, 0f, -TH * 1.44f), PaintKit.solid(PaintKit.warm(roof, 1.16f)))
        c.drawPath(PaintKit.poly(-r * 1.22f, -TH * 1.36f, 0f, -TH * 1.44f, r * 1.22f, -TH * 1.36f, 0f, -TH * 1.24f), PaintKit.solid(PaintKit.shade(roof, 0.42f)))
    }

    private fun altar(c: Canvas, color: Int) {
        val stone = PaintKit.mix(0xFF9A9288.toInt(), color, 0.12f)
        val hw = TW * 0.34f; val hh = TH * 0.34f; val h = TH * 0.56f
        PaintKit.cube(c, 0f, 0f, hw * 1.06f, hh * 1.06f, 6f, PaintKit.shade(stone, 0.8f))
        PaintKit.cube(c, 0f, -6f, hw * 0.88f, hh * 0.88f, h - 12f, stone)
        PaintKit.cube(c, 0f, -h + 5f, hw, hh, 7f, PaintKit.shade(stone, 1.08f))
        // Cloth over the middle, falls down at the front right
        PaintKit.area(c, 0f, -h - 2f, hw, hh) {
            c.drawRect(0.30f, 0f, 0.70f, 1f, PaintKit.gradient(0f, 0f, 0f, 1f, PaintKit.warm(color, 0.92f), PaintKit.warm(color, 1.25f, 16)))
            c.drawRect(0.30f, 0f, 0.335f, 1f, PaintKit.solid(PaintKit.GOLD))
            c.drawRect(0.665f, 0f, 0.70f, 1f, PaintKit.solid(PaintKit.GOLD))
        }
        left(c, hw, hh, -h + 5f) {
            c.drawRect(hw * 0.30f, -7f, hw * 0.70f, 17f, PaintKit.gradient(0f, -7f, 0f, 17f, PaintKit.cool(color, 0.80f), PaintKit.cool(color, 0.52f)))
            c.drawRect(hw * 0.30f, 14f, hw * 0.70f, 17f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.75f)))
        }
        // Bowl and two candles
        oval(c, 0f, -h - 3f, 11f, 5f, PaintKit.shade(PaintKit.GOLD, 0.55f))
        c.drawOval(-11f, -h - 11f, 11f, -h - 1f, across(11f, PaintKit.GOLD, 0.6f, 1.25f))
        oval(c, 0f, -h - 7f, 8.5f, 3.2f, 0xFF3A2A18.toInt())
        for (s in intArrayOf(-1, 1)) rr(c, s * hw * 0.62f - 3.2f, -h - 20f, s * hw * 0.62f + 3.2f, -h - 1f, 1.5f, 0xFFF2E8D0.toInt())
    }

    private fun crystal(c: Canvas, color: Int) {
        val k = PaintKit.mix(color, 0xFF6EC6FF.toInt(), 0.45f)
        // Rocky base
        c.drawPath(PaintKit.poly(-30f, 2f, -24f, -9f, -8f, -13f, 12f, -12f, 27f, -6f, 30f, 3f, 14f, 11f, -14f, 11f), PaintKit.gradient(-30f, 0f, 30f, 0f, 0xFF3E3A46.toInt(), 0xFF8A8290.toInt()))
        // Points: x, width, height, tilt – back ones first
        val tips = floatArrayOf(-15f, 7.5f, 46f, -9f, 14f, 8f, 52f, 8f, -1f, 11f, 82f, 1f, -21f, 5f, 26f, -11f, 21f, 5.5f, 30f, 11f, 6f, 6f, 36f, 4f)
        for (i in tips.indices step 4) {
            val x = tips[i]; val b = tips[i + 1]; val h = tips[i + 2]; val n = tips[i + 3]
            val sx = x + n; val sy = -4f - h
            val knee = h * 0.24f
            c.drawPath(PaintKit.poly(x - b, -4f, x - b + n * 0.8f, sy + knee, sx, sy, x + n * 0.85f - b * 0.1f, sy + knee * 1.25f, x - b * 0.1f, 2f), PaintKit.gradient(0f, sy, 0f, 0f, PaintKit.cool(k, 0.92f), PaintKit.cool(k, 0.50f)))
            c.drawPath(PaintKit.poly(x - b * 0.1f, 2f, x + n * 0.85f - b * 0.1f, sy + knee * 1.25f, sx, sy, x + b + n * 0.8f, sy + knee, x + b, -4f), PaintKit.gradient(0f, sy, 0f, 0f, PaintKit.warm(k, 1.55f, 10), PaintKit.shade(k, 0.95f)))
            c.drawLine(x - b * 0.1f, 0f, x + n * 0.85f - b * 0.1f, sy + knee * 1.25f, PaintKit.line(0x96FFFFFF.toInt(), 1.2f))
            c.drawLine(x + n * 0.85f - b * 0.1f, sy + knee * 1.25f, sx, sy, PaintKit.line(0xB4FFFFFF.toInt(), 1.2f))
        }
    }

    private fun stone(c: Canvas) = chunk(c, 0f, 0f, 1f, STONE, moss = true)

    /** A boulder made of a few facets; the terrain uses it as well. */
    fun chunk(c: Canvas, x: Float, y: Float, s: Float, color: Int, moss: Boolean) {
        c.save()
        c.translate(x, y)
        c.scale(s, s)
        c.drawPath(PaintKit.poly(-34f, 2f, -30f, -20f, -14f, -38f, -4f, -12f, -10f, 12f), PaintKit.gradient(0f, -38f, 0f, 12f, PaintKit.cool(color, 0.86f), PaintKit.cool(color, 0.52f)))
        c.drawPath(PaintKit.poly(-14f, -38f, 8f, -42f, 24f, -26f, -4f, -12f), PaintKit.solid(PaintKit.warm(color, 1.34f, 12)))
        c.drawPath(PaintKit.poly(-4f, -12f, 24f, -26f, 34f, -6f, 28f, 6f, 8f, 13f, -10f, 12f), PaintKit.gradient(0f, -26f, 0f, 13f, PaintKit.warm(color, 1.12f), PaintKit.warm(color, 0.74f, 4)))
        val edge = PaintKit.line(PaintKit.withAlpha(PaintKit.warm(color, 1.7f, 20), 120), 1.3f)
        c.drawLine(-14f, -38f, -4f, -12f, edge)
        c.drawLine(-4f, -12f, 24f, -26f, edge)
        c.drawLine(8f, 0f, 16f, -10f, PaintKit.line(PaintKit.withAlpha(DARK, 90), 1.4f))
        if (moss) {
            for ((mx, my, r) in listOf(Triple(-22f, -14f, 6f), Triple(-15f, -8f, 4.5f), Triple(-2f, -35f, 6.5f), Triple(8f, -36f, 4.6f), Triple(20f, 2f, 5f))) {
                oval(c, mx, my, r, r * 0.55f, 0xC85F9148.toInt())
                oval(c, mx + 1f, my - 1f, r * 0.6f, r * 0.3f, 0xC88AB85E.toInt())
            }
        }
        c.restore()
    }

    private fun carpet(c: Canvas, color: Int) {
        PaintKit.area(c, 0f, 0f, TW * 0.47f, TH * 0.47f) {
            val fringe = PaintKit.line(0xFFD8C8A4.toInt(), 0.016f)
            for (i in 0..15) {
                val v = 0.06f + i * 0.0587f
                c.drawLine(0.02f, v, 0.06f, v, fringe)
                c.drawLine(0.94f, v, 0.98f, v, fringe)
            }
            c.drawRect(0.055f, 0.045f, 0.945f, 0.955f, PaintKit.solid(PaintKit.shade(color, 0.62f)))
            c.drawRect(0.085f, 0.075f, 0.915f, 0.925f, PaintKit.solid(PaintKit.warm(color, 1.05f)))
            c.drawRect(0.13f, 0.12f, 0.87f, 0.88f, PaintKit.line(PaintKit.withAlpha(PaintKit.GOLD, 200), 0.022f))
            val bright = PaintKit.solid(PaintKit.warm(color, 1.5f, 24))
            for (i in 0..6) for (r in floatArrayOf(0.2f, 0.8f)) {
                val u = 0.2f + i * 0.1f
                c.drawPath(PaintKit.poly(u, r - 0.035f, u + 0.035f, r, u, r + 0.035f, u - 0.035f, r), bright)
            }
            c.drawPath(PaintKit.poly(0.5f, 0.27f, 0.74f, 0.5f, 0.5f, 0.73f, 0.26f, 0.5f), PaintKit.solid(PaintKit.shade(color, 0.72f)))
            c.drawPath(PaintKit.poly(0.5f, 0.33f, 0.68f, 0.5f, 0.5f, 0.67f, 0.32f, 0.5f), PaintKit.line(PaintKit.GOLD, 0.02f))
            c.drawPath(PaintKit.poly(0.5f, 0.42f, 0.58f, 0.5f, 0.5f, 0.58f, 0.42f, 0.5f), bright)
        }
    }

    private fun mirror(c: Canvas, color: Int, palette: Palette) {
        val frame = PaintKit.mix(PaintKit.GOLD, color, 0.35f)
        oval(c, 0f, 1f, 17f, 7f, PaintKit.shade(frame, 0.5f))
        rod(c, -13f, 1f, -17f, -TH * 0.9f, 4f, frame)
        rod(c, 13f, 1f, 17f, -TH * 0.9f, 4f, frame)
        c.drawOval(-20f, -TH * 1.66f, 20f, -TH * 0.16f, across(20f, frame, 0.55f, 1.3f))
        c.drawOval(-15.5f, -TH * 1.58f, 15.5f, -TH * 0.24f, PaintKit.gradient(-15f, -TH * 1.5f, 15f, -TH * 0.3f, 0xFFD6E6EE.toInt(), PaintKit.mix(palette.bgTop, 0xFF6C8698.toInt(), 0.5f)))
        c.save()
        c.clipPath(Path().apply { addOval(-15.5f, -TH * 1.58f, 15.5f, -TH * 0.24f, Path.Direction.CW) })
        c.drawPath(PaintKit.poly(-16f, -TH * 0.9f, 4f, -TH * 1.6f, 10f, -TH * 1.6f, -16f, -TH * 0.66f), PaintKit.solid(0x6EFFFFFF))
        c.drawPath(PaintKit.poly(-8f, -TH * 0.42f, 16f, -TH * 1.26f, 16f, -TH * 1.14f, -4f, -TH * 0.36f), PaintKit.solid(0x46FFFFFF))
        c.restore()
        c.drawCircle(0f, -TH * 1.68f, 4.5f, PaintKit.solid(PaintKit.warm(frame, 1.25f)))
    }

    // ---- Plants ------------------------------------------------------------------------

    private fun leaf(c: Canvas, x: Float, y: Float, angle: Float, length: Float, width: Float, color: Int) {
        c.save()
        c.translate(x, y)
        c.rotate(angle)
        c.drawPath(
            Path().apply { moveTo(0f, 0f); quadTo(-width, -length * 0.55f, 0f, -length); quadTo(width, -length * 0.55f, 0f, 0f); close() },
            PaintKit.gradient(-width * 0.6f, 0f, width * 0.6f, 0f, PaintKit.cool(color, 0.70f, 6), PaintKit.warm(color, 1.30f, 8)),
        )
        c.drawLine(0f, -length * 0.06f, 0f, -length * 0.88f, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(color, 0.55f), 150), 1.1f))
        c.restore()
    }

    private fun plant(c: Canvas, color: Int) {
        val tone = 0xFFB0643C.toInt()
        PaintKit.cylinderWall(c, 0f, -TH * 0.34f, 0f, TW * 0.125f, TW * 0.095f, tone)
        PaintKit.cylinderWall(c, 0f, -TH * 0.42f, -TH * 0.32f, TW * 0.14f, TW * 0.138f, PaintKit.shade(tone, 1.08f))
        oval(c, 0f, -TH * 0.42f, TW * 0.14f, TW * 0.065f, PaintKit.warm(tone, 1.15f))
        oval(c, 0f, -TH * 0.41f, TW * 0.118f, TW * 0.05f, 0xFF3A2618.toInt())
        val green = 0xFF3A8A4A.toInt()
        val y = -TH * 0.42f
        val leaves = floatArrayOf(-62f, 40f, 9f, 0.72f, 60f, 42f, 9f, 0.80f, -38f, 54f, 11f, 0.86f, 40f, 56f, 11f, 0.95f, -16f, 66f, 12f, 1.0f, 18f, 68f, 12f, 1.08f, 0f, 56f, 11f, 1.2f, -50f, 30f, 8f, 1.12f, 48f, 32f, 8f, 1.18f)
        for (i in leaves.indices step 4) leaf(c, leaves[i] * 0.05f, y, leaves[i], leaves[i + 1], leaves[i + 2], PaintKit.shade(green, leaves[i + 3]))
        // Blossoms in the colour of the object
        for ((bx, by) in listOf(-14f to -58f, 12f to -66f, 1f to -48f)) {
            for (k in 0..4) { val w = k * 1.257f; c.drawCircle(bx + cos(w) * 3.4f, y + by + 20f + sin(w) * 3f, 2.9f, PaintKit.solid(PaintKit.warm(color, 1.35f, 20))) }
            c.drawCircle(bx, y + by + 20f, 2f, PaintKit.solid(0xFFFFE9A0.toInt()))
        }
    }

    private fun cactus(c: Canvas, color: Int) {
        val green = 0xFF4C9452.toInt()
        // Arms: out horizontally, then upwards – as thick, round lines
        fun arm(p: Path, thickness: Float) {
            c.drawPath(p, PaintKit.line(PaintKit.cool(green, 0.50f), thickness))
            c.save(); c.translate(thickness * 0.10f, 0f)
            c.drawPath(p, PaintKit.line(green, thickness * 0.72f))
            c.translate(thickness * 0.10f, 0f)
            c.drawPath(p, PaintKit.line(PaintKit.warm(green, 1.36f), thickness * 0.26f))
            c.restore()
        }
        arm(Path().apply { moveTo(0f, -TH * 0.46f); quadTo(-22f, -TH * 0.44f, -22f, -TH * 0.66f); lineTo(-22f, -TH * 0.92f) }, 12f)
        arm(Path().apply { moveTo(0f, -TH * 0.62f); quadTo(23f, -TH * 0.60f, 23f, -TH * 0.82f); lineTo(23f, -TH * 1.18f) }, 12f)
        arm(Path().apply { moveTo(0f, 0f); lineTo(0f, -TH * 1.34f) }, 22f)
        val groove = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(green, 0.40f), 150), 1.3f)
        for (x in floatArrayOf(-5f, 1f, 6.5f)) c.drawLine(x, -TH * 1.38f, x, 2f, groove)
        val spine = PaintKit.line(0xFFF4EBC8.toInt(), 1f)
        for (k in 0..8) {
            val y = -6f - k * 9.4f
            for (x in floatArrayOf(-8f, -2f, 4f, 9f)) c.drawLine(x, y, x + 2.6f, y - 2.6f, spine)
        }
        for (k in 0..5) { val w = k * 1.047f; oval(c, cos(w) * 4.4f, -TH * 1.50f + sin(w) * 3f, 3.6f, 3f, PaintKit.warm(color, 1.45f, 26)) }
        c.drawCircle(0f, -TH * 1.50f, 2.6f, PaintKit.solid(0xFFFFE07A.toInt()))
        oval(c, 0f, 4f, 17f, 6f, 0x3C5A4020)
    }

    private fun mushroom(c: Canvas, color: Int) {
        fun single(x: Float, y: Float, s: Float) {
            c.save()
            c.translate(x, y)
            c.scale(s, s)
            PaintKit.cylinderWall(c, 0f, -34f, 0f, 7.5f, 10f, 0xFFE8DCC4.toInt())
            // Gills under the cap
            oval(c, 0f, -33f, 27f, 9f, 0xFFB8A484.toInt())
            for (k in -4..4) c.drawLine(k * 2f, -33f, k * 5.6f, -29f + (16 - k * k) * 0.25f, PaintKit.line(0xFF8C7A5E.toInt(), 1f))
            val cap = Path().apply {
                moveTo(-30f, -33f)
                cubicTo(-30f, -60f, -12f, -70f, 0f, -70f)
                cubicTo(12f, -70f, 30f, -60f, 30f, -33f)
                quadTo(0f, -22f, -30f, -33f)
                close()
            }
            c.drawPath(cap, PaintKit.gradient(-28f, 0f, 24f, 0f, PaintKit.cool(color, 0.62f), PaintKit.warm(color, 1.45f, 22)))
            c.drawPath(cap, PaintKit.gradient(0f, -50f, 0f, -24f, 0x00180810, 0x6E180810))
            for ((fx, fy, r) in listOf(Triple(-13f, -48f, 4.6f), Triple(5f, -60f, 5f), Triple(15f, -44f, 4.2f), Triple(-2f, -41f, 3.2f), Triple(-21f, -37f, 2.6f))) oval(c, fx, fy, r, r * 0.76f, 0xF0FFF6E4.toInt())
            c.restore()
        }
        single(-20f, 5f, 0.46f)
        single(0f, 2f, 0.92f)
        single(21f, 8f, 0.38f)
    }

    // ---- Odds and ends -----------------------------------------------------------------

    private fun sign(c: Canvas, color: Int) {
        rod(c, 0f, 3f, 0f, -TH * 1.28f, 7f, 0xFF7A5230.toInt())
        val board = PaintKit.mix(0xFFA87844.toInt(), color, 0.45f)
        c.save()
        c.translate(0f, -TH * 0.98f)
        c.rotate(-2.5f)
        c.drawPath(PaintKit.poly(-27f, -13f, 22f, -13f, 32f, 1f, 22f, 15f, -27f, 15f), PaintKit.solid(PaintKit.shade(board, 0.5f)))
        c.drawPath(PaintKit.poly(-27f, -15f, 22f, -15f, 32f, -1f, 22f, 13f, -27f, 13f), PaintKit.gradient(-27f, 0f, 30f, 0f, PaintKit.cool(board, 0.80f, 6), PaintKit.warm(board, 1.26f)))
        val joint = PaintKit.line(PaintKit.withAlpha(PaintKit.shade(board, 0.45f), 120), 1.1f)
        c.drawLine(-27f, -1f, 30f, -1f, joint)
        val ink = PaintKit.line(PaintKit.shade(board, 0.32f), 2.4f)
        c.drawLine(-19f, -8f, 14f, -8f, ink)
        c.drawLine(-19f, 6f, 8f, 6f, ink)
        c.drawCircle(-23f, -1f, 1.6f, PaintKit.solid(0xFF3A3634.toInt()))
        c.drawCircle(21f, -1f, 1.6f, PaintKit.solid(0xFF3A3634.toInt()))
        c.restore()
        for (k in -2..2) c.drawLine(k * 4f, 4f, k * 5.4f, -5f, PaintKit.line(0xFF5E9A4C.toInt(), 1.8f))
    }

    private fun anchor(c: Canvas) {
        c.save()
        c.rotate(11f)
        fun form(color: Int, d: Float, v: Float) {
            c.save()
            c.translate(v, -v * 0.6f)
            val p = PaintKit.line(color, d)
            c.drawLine(0f, -TH * 1.12f, 0f, -TH * 0.10f, p)
            c.drawCircle(0f, -TH * 1.26f, 8f, PaintKit.line(color, d * 0.7f))
            c.drawLine(-20f, -TH * 0.94f, 20f, -TH * 0.94f, PaintKit.line(color, d * 0.85f))
            c.drawPath(Path().apply { moveTo(-29f, -TH * 0.46f); quadTo(-26f, -TH * 0.06f, 0f, -TH * 0.04f); quadTo(26f, -TH * 0.06f, 29f, -TH * 0.46f) }, p)
            c.drawPath(PaintKit.poly(-36f, -TH * 0.38f, -28f, -TH * 0.66f, -19f, -TH * 0.42f), PaintKit.solid(color))
            c.drawPath(PaintKit.poly(36f, -TH * 0.38f, 28f, -TH * 0.66f, 19f, -TH * 0.42f), PaintKit.solid(color))
            c.restore()
        }
        form(0xFF2A2E36.toInt(), 10f, 0f)
        form(0xFF59616C.toInt(), 7.6f, 0.8f)
        form(0xFF9AA6B2.toInt(), 2f, 2.2f)
        c.restore()
        // Rust spots and a piece of chain
        for ((x, y) in listOf(-8f to -40f, 12f to -14f, -18f to -16f)) oval(c, x, y, 4f, 2.6f, 0xA09A5030.toInt())
        for (k in 0..5) c.drawOval(14f + k * 6.5f, 2f + (k % 2) * 2f, 22f + k * 6.5f, 7f + (k % 2) * 2f, PaintKit.line(0xFF5A626C.toInt(), 2.2f))
    }

    private fun rope(c: Canvas, color: Int) {
        val hemp = PaintKit.mix(0xFFC2A06A.toInt(), color, 0.28f)
        fun coil(y: Float, rx: Float) {
            val ry = rx * 0.48f
            c.drawOval(-rx, y - ry, rx, y + ry, PaintKit.line(PaintKit.cool(hemp, 0.46f), 9.5f))
            c.drawOval(-rx, y - ry - 0.8f, rx, y + ry - 0.8f, PaintKit.line(hemp, 7.4f))
            // Twist of the rope: short slanted strokes all around
            val twist = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(hemp, 0.45f), 190), 1.3f)
            for (k in 0 until 30) {
                val w = k * 2f * PI.toFloat() / 30f
                val x = cos(w) * rx
                val yy = y + sin(w) * ry - 0.8f
                c.drawLine(x - 2.2f, yy - 2.6f, x + 2.2f, yy + 2.6f, twist)
            }
        }
        coil(2f, 27f)
        coil(-6f, 26f)
        coil(-14f, 24.5f)
        coil(-15f, 14f)
        c.drawPath(Path().apply { moveTo(22f, 6f); quadTo(38f, 12f, 40f, 2f) }, PaintKit.line(PaintKit.cool(hemp, 0.5f), 8f))
        c.drawPath(Path().apply { moveTo(22f, 5f); quadTo(38f, 11f, 40f, 1f) }, PaintKit.line(hemp, 5.8f))
    }

    private fun ladder(c: Canvas, color: Int) {
        val wood = PaintKit.mix(0xFF9A6C3E.toInt(), color, 0.35f)
        for (i in 0..6) {
            val y = -8f - i * 15f
            val x = -3f + i * 0.9f
            rod(c, x - 13f, y + 2.6f, x + 15f, y - 3.4f, 4.6f, PaintKit.shade(wood, 0.92f))
        }
        rod(c, -19f, 4f, -9f, -TH * 1.78f, 6.4f, wood)
        rod(c, 13f, -3f, 21f, -TH * 1.88f, 6.4f, wood)
    }

    private val clockHw = TW * 0.155f
    private val clockHh = TH * 0.155f
    private val clockH = TH * 1.62f

    private fun clock(c: Canvas, color: Int) {
        val wood = PaintKit.mix(0xFF6E4426.toInt(), color, 0.30f)
        PaintKit.cube(c, 0f, 0f, clockHw * 1.14f, clockHh * 1.14f, 8f, PaintKit.shade(wood, 0.9f))
        PaintKit.cube(c, 0f, -7f, clockHw, clockHh, clockH - 14f, wood)
        PaintKit.cube(c, 0f, -clockH + 8f, clockHw * 1.16f, clockHh * 1.16f, 7f, PaintKit.shade(wood, 1.1f))
        c.drawPath(PaintKit.poly(-clockHw, -clockH + 1f, 0f, -clockH - 15f, clockHw, -clockH + 1f, 0f, -clockH + clockHh), PaintKit.gradient(-clockHw, 0f, clockHw, 0f, PaintKit.cool(wood, 0.6f), PaintKit.warm(wood, 1.35f)))
        right(c, clockHw, clockHh) {
            rr(c, clockHw * 0.20f, -clockH * 0.60f, clockHw * 0.80f, -clockH * 0.14f, 2f, 0xFF1C1210.toInt())
            val m = clockHw * 0.5f
            c.drawCircle(m, -clockH * 0.765f, clockHw * 0.44f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.8f)))
            c.drawCircle(m, -clockH * 0.765f, clockHw * 0.37f, PaintKit.solid(0xFFF6EEDC.toInt()))
            for (k in 0..11) { val w = k * 0.5236f; c.drawCircle(m + cos(w) * clockHw * 0.30f, -clockH * 0.765f + sin(w) * clockHw * 0.30f, 0.6f, PaintKit.solid(DARK)) }
        }
        PaintKit.cubeEdges(c, 0f, -7f, clockHw, clockHh, clockH - 14f, wood, 2f)
    }

    // ---- Animated parts, states, sparkle ---------------------------------------------------

    private fun animatedParts(c: Canvas, prop: Prop, palette: Palette, timeMs: Long) {
        when (prop.type) {
            PropType.KAMIN -> if (isOn(prop)) right(c, fireplaceHw, fireplaceHh) {
                c.save()
                c.clipPath(fireplaceOpening(0f))
                flames(c, fireplaceHw * 0.5f, -7f, fireplaceHw * 0.62f, fireplaceH * 0.42f, timeMs)
                c.restore()
            }
            PropType.OFEN -> if (isOn(prop)) right(c, TW * 0.27f, TH * 0.27f, -6f) {
                val hw = TW * 0.27f; val h = TH * 0.80f
                c.save()
                c.clipRect(hw * 0.22f, -h * 0.70f, hw * 0.80f, -h * 0.28f)
                flames(c, hw * 0.51f, -h * 0.28f, hw * 0.5f, h * 0.42f, timeMs)
                c.restore()
                for (k in 1..3) c.drawLine(hw * (0.22f + k * 0.145f), -h * 0.70f, hw * (0.22f + k * 0.145f), -h * 0.28f, PaintKit.line(0xFF241E20.toInt(), 1.6f))
            }
            PropType.KESSEL -> {
                if (isOn(prop)) flames(c, 0f, 8f, TW * 0.22f, TH * 0.34f, timeMs)
                val color = PaintKit.warm(SLOT_COLORS[prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1)], 1.6f, 20)
                for (k in 0..4) {
                    val t = (timeMs / 1500f + k * 0.21f) % 1f
                    c.drawCircle(sin(k * 2.7f) * TW * 0.13f, -TH * 0.66f + cos(k * 1.9f) * 5f, 1f + t * 3.4f, PaintKit.line(PaintKit.withAlpha(color, Particles.level(((1f - t) * 220f).toInt())), 1.3f))
                }
            }
            PropType.TERMINAL -> if (isOn(prop)) right(c, terminalHw, terminalHh) { screen(c, terminalHw, terminalH, palette, timeMs) }
            PropType.KONSOLE -> if (isOn(prop)) PaintKit.area(c, 0f, -consoleH, consoleHw, consoleHh) {
                c.drawRoundRect(0.14f, 0.14f, 0.52f, 0.86f, 0.03f, 0.03f, PaintKit.solid(PaintKit.shade(palette.accent, 0.36f)))
                val w = timeMs / 900f
                c.drawCircle(0.33f, 0.5f, 0.15f, PaintKit.line(PaintKit.withAlpha(palette.accent, 150), 0.012f))
                c.drawCircle(0.33f, 0.5f, 0.07f, PaintKit.line(PaintKit.withAlpha(palette.accent, 150), 0.012f))
                c.drawLine(0.33f, 0.5f, 0.33f + cos(w) * 0.15f, 0.5f + sin(w) * 0.15f, PaintKit.line(PaintKit.warm(palette.accent, 1.3f), 0.02f))
                for (i in 0..5) {
                    val color = if (i % 3 == 0) 0xFFFF7A5A.toInt() else if (i % 3 == 1) 0xFF74E09A.toInt() else palette.accent
                    c.drawCircle(0.63f + (i % 3) * 0.11f, 0.64f + (i / 3) * 0.15f, 0.036f, PaintKit.solid(PaintKit.withAlpha(color, Particles.level(pulse(timeMs + i * 700L, 70, 255)))))
                }
            }
            PropType.ALTAR -> for (s in intArrayOf(-1, 1)) {
                val x = s * TW * 0.34f * 0.62f
                val y = -TH * 0.56f - 20f
                val sway = sin(timeMs / 160f + s) * 1.2f
                PaintKit.glow(c, x, y - 4f, 13f, 13f, 0x8CFFB450.toInt())
                c.drawPath(Path().apply { moveTo(x - 2.2f, y); quadTo(x - 3f, y - 5f, x + sway, y - 11f); quadTo(x + 3.2f, y - 5f, x + 2.2f, y); close() }, PaintKit.solid(0xFFFFD56A.toInt()))
            }
            PropType.KRISTALL -> PaintKit.glow(c, 0f, -TH * 0.6f, TW * 0.26f, TH * 0.9f, PaintKit.withAlpha(0xFF8AD0FF.toInt(), pulse(timeMs, 40, 110, 700f)))
            PropType.BRUNNEN -> {
                val t = (timeMs / 2400f) % 1f
                c.drawOval(-TW * 0.18f * t, -TH * 0.44f + 5f - TW * 0.08f * t, TW * 0.18f * t, -TH * 0.44f + 6f + TW * 0.08f * t, PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, Particles.level(((1f - t) * 130f).toInt())), 1.3f))
            }
            PropType.UHR -> right(c, clockHw, clockHh) {
                val m = clockHw * 0.5f
                val w = sin(timeMs / 1000f * PI.toFloat()) * 0.24f
                val y0 = -clockH * 0.58f
                val l = clockH * 0.33f
                c.drawLine(m, y0, m + sin(w) * l, y0 + cos(w) * l, PaintKit.line(0xFFC9A04A.toInt(), 1.3f))
                c.drawCircle(m + sin(w) * l, y0 + cos(w) * l, 3.2f, PaintKit.solid(PaintKit.warm(PaintKit.GOLD, 1.1f)))
                val zy = -clockH * 0.765f
                val minute = timeMs / 60000f * 6.283f
                c.drawLine(m, zy, m + sin(minute) * clockHw * 0.28f, zy - cos(minute) * clockHw * 0.28f, PaintKit.line(DARK, 1.1f))
                c.drawLine(m, zy, m + clockHw * 0.15f, zy - clockHw * 0.12f, PaintKit.line(DARK, 1.6f))
            }
            else -> Unit
        }
    }

    private fun screen(c: Canvas, hw: Float, h: Float, palette: Palette, timeMs: Long) {
        val l = hw * 0.16f; val t = -h * 0.915f; val r = hw * 0.86f; val b = -h * 0.545f
        rr(c, l, t, r, b, 2.5f, PaintKit.shade(palette.accent, 0.34f))
        val lettering = PaintKit.line(PaintKit.warm(palette.accent, 1.15f), 1.5f)
        val cycle = (timeMs / 900L).toInt()
        for (i in 0..4) c.drawLine(l + 2.5f, t + 4f + i * 4.6f, l + 2.5f + (r - l - 5f) * (0.35f + ((i + cycle) * 37 % 60) / 100f), t + 4f + i * 4.6f, lettering)
        if (timeMs / 500L % 2L == 0L) c.drawRect(l + 2.5f, b - 4.5f, l + 5.5f, b - 1.5f, PaintKit.solid(PaintKit.WHITE))
        c.drawPath(PaintKit.poly(l, t, l + (r - l) * 0.45f, t, l, b), PaintKit.solid(0x1EFFFFFF))
    }

    /** Visible damage: cracks and chipped-off pieces on the floor. */
    private fun damage(c: Canvas, type: PropType) {
        if (shadowWidth(type) >= TW * 0.2f && type != PropType.TEPPICH && type != PropType.SEIL) {
            // Cracks only where there is a surface to crack
            val h = height(type)
            val crack = PaintKit.line(0xBE120A08.toInt(), 1.8f)
            c.drawLine(-TW * 0.13f, -h * 0.70f, -TW * 0.07f, -h * 0.56f, crack)
            c.drawLine(-TW * 0.07f, -h * 0.56f, -TW * 0.10f, -h * 0.44f, crack)
            c.drawLine(-TW * 0.10f, -h * 0.44f, -TW * 0.05f, -h * 0.22f, crack)
            c.drawLine(-TW * 0.07f, -h * 0.56f, -TW * 0.01f, -h * 0.47f, PaintKit.line(0xBE120A08.toInt(), 1.2f))
        }
        for ((x, y) in listOf(-30f to 13f, -14f to 19f, 24f to 15f)) {
            c.drawPath(PaintKit.poly(x - 6f, y, x - 1f, y - 5f, x + 6f, y - 2f, x + 2f, y + 3f), PaintKit.solid(0xFF6A5A4C.toInt()))
        }
    }

    /** Sparkling star above props that hold an item. */
    private fun gloss(c: Canvas, y: Float, timeMs: Long) {
        val t = sin(timeMs / 420f)
        val r = TH * (0.105f + 0.03f * t)
        val yy = y + sin(timeMs / 900f) * 3f
        PaintKit.glow(c, 0f, yy, r * 4.2f, r * 4.2f, PaintKit.withAlpha(0xFFFFCE62.toInt(), (110 + 50 * t).toInt()))
        star(c, 0f, yy, r * 2f, 0xFFFFE9AE.toInt())
        star(c, r * 2.1f, yy - r * 1.4f, r * (0.75f - 0.35f * t), 0xFFFFF6DC.toInt())
    }

    private fun star(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val k = r * 0.16f
        c.drawPath(PaintKit.poly(x, y - r, x + k, y - k, x + r, y, x + k, y + k, x, y + r, x - k, y + k, x - r, y, x - k, y - k), PaintKit.solid(color))
    }
}
