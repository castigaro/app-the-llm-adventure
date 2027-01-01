package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import com.appsonar.thellmadventure.world.IconArchetype
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.SLOT_COLORS

/**
 * Paints a recognisable detail motif for every item onto a uniformly
 * dark tile – pure vector shapes, no image asset (style and tile scheme
 * from Kap-Krakenzahn's ItemIconPainter). All coordinates are
 * fractions of the tile size, so that all dp sizes scale identically.
 *
 * Unlike in Kap-Krakenzahn the items are invented by the AI: instead of one
 * drawing per item there is one per [IconArchetype] motif, parameterised by
 * material base colour, accent colour and the flags glows/worn.
 */
object IconPainter {

    // Uniform tile: a little lighter than the bar, border for separation.
    private const val TILE = 0xFF262433.toInt()
    private const val TILE_LIGHT = 0xFF34324A.toInt()
    private const val TILE_BORDER = 0xFF403D5C.toInt()

    // Fixed motif colours (natural tones, independent of material/accent).
    private const val WOOD = 0xFF8A5A34.toInt()
    private const val WOOD_DARK = 0xFF5E3B21.toInt()
    private const val ROPE = 0xFFC7A26A.toInt()
    private const val FLAME_A = 0xFFE86A2C.toInt()
    private const val FLAME_B = 0xFFF2C24E.toInt()
    private const val CHILI = 0xFFD8402C.toInt()
    private const val GREEN = 0xFF3F7D3A.toInt()
    private const val GLASS_BLUE = 0xFF9FD4E8.toInt()
    private const val INK = 0xFF20242E.toInt()

    /** Paints tile + motif into the square (0,0)–(size,size). */
    fun draw(canvas: Canvas, spec: IconSpec, name: String, size: Float, selected: Boolean = false) {
        val pad = size * 0.1f
        val radius = size * 0.18f
        val tile = PaintKit.roundedRect(pad, pad, size - pad, size - pad, radius)
        canvas.drawPath(tile, PaintKit.solid(TILE))
        canvas.drawPath(
            PaintKit.roundedRect(pad, pad, size - pad, size * 0.32f, radius),
            PaintKit.solid(TILE_LIGHT),
        )
        canvas.drawPath(tile, PaintKit.line(TILE_BORDER, size * 0.02f))

        val (archetype, material) = spec.motifAndMaterial(name)
        val base = material.base
        val accent = SLOT_COLORS[spec.colorIdx.coerceIn(0, SLOT_COLORS.size - 1)]

        if (spec.glows) {
            PaintKit.blot(canvas, size * 0.5f, size * 0.52f, size * 0.44f, size * 0.44f, PaintKit.withAlpha(accent, 130))
        }
        motif(canvas, archetype, size, base, accent)
        if (spec.worn) scratches(canvas, size)

        if (selected) {
            canvas.drawPath(tile, PaintKit.line(PaintKit.GOLD, size * 0.045f))
        }
    }

    /**
     * Motif dispatch – deliberately an expression without else: a new
     * [IconArchetype] forces an addition here instead of silently staying empty.
     */
    private fun motif(canvas: Canvas, archetype: IconArchetype, s: Float, base: Int, accent: Int): Unit = when (archetype) {
        IconArchetype.SCHLUESSEL -> key(canvas, s, base)
        IconArchetype.FLASCHE -> bottle(canvas, s, base, accent)
        IconArchetype.BUCH -> book(canvas, s, base, accent)
        IconArchetype.SCHRIFTROLLE -> scroll(canvas, s, base, accent)
        IconArchetype.WERKZEUG -> tool(canvas, s, base)
        IconArchetype.KLINGE -> blade(canvas, s, base)
        IconArchetype.FACKEL -> torch(canvas, s)
        IconArchetype.LATERNE -> lantern(canvas, s, base)
        IconArchetype.SEIL -> rope(canvas, s)
        IconArchetype.HAKEN -> hook(canvas, s, base)
        IconArchetype.ZAHNRAD -> gear(canvas, s, base)
        IconArchetype.KRISTALL -> crystal(canvas, s, accent)
        IconArchetype.MUENZE -> coin(canvas, s, base)
        IconArchetype.AMULETT -> amulet(canvas, s, base, accent)
        IconArchetype.RING -> ring(canvas, s, base, accent)
        IconArchetype.KARTE -> map(canvas, s, base, accent)
        IconArchetype.KOMPASS -> compass(canvas, s, base)
        IconArchetype.HORN -> horn(canvas, s, base)
        IconArchetype.FEDER -> feather(canvas, s, accent)
        IconArchetype.KRAUT -> herb(canvas, s, accent)
        IconArchetype.PILZ -> mushroom(canvas, s, accent)
        IconArchetype.KNOCHEN -> bone(canvas, s, base)
        IconArchetype.BEUTEL -> pouch(canvas, s, base, accent)
        IconArchetype.KRUG -> jug(canvas, s, base, accent)
        IconArchetype.SPIEGEL -> mirror(canvas, s, base)
        IconArchetype.GLOCKE -> bell(canvas, s, base)
        IconArchetype.STEIN -> stone(canvas, s, base)
        IconArchetype.WUERFEL -> dice(canvas, s, base, accent)
    }

    /** Wear: slight dimming plus three scratch marks across the motif. */
    private fun scratches(canvas: Canvas, s: Float) {
        canvas.drawPath(
            PaintKit.roundedRect(s * 0.1f, s * 0.1f, s * 0.9f, s * 0.9f, s * 0.18f),
            PaintKit.solid(PaintKit.withAlpha(0xFF14121A.toInt(), 50)),
        )
        val k = PaintKit.line(PaintKit.withAlpha(0xFF14121A.toInt(), 170), 0.02f * s)
        canvas.drawLine(0.30f * s, 0.34f * s, 0.44f * s, 0.50f * s, k)
        canvas.drawLine(0.58f * s, 0.40f * s, 0.70f * s, 0.56f * s, k)
        canvas.drawLine(0.36f * s, 0.62f * s, 0.52f * s, 0.72f * s, k)
    }

    // ---- Motifs --------------------------------------------------------------

    /** Key with ring bow, shank and two bit teeth. */
    private fun key(canvas: Canvas, s: Float, base: Int) {
        canvas.drawCircle(0.30f * s, 0.50f * s, 0.10f * s, PaintKit.line(base, 0.055f * s))
        canvas.drawPath(
            PaintKit.roundedRect(0.38f * s, 0.465f * s, 0.78f * s, 0.535f * s, 0.03f * s),
            PaintKit.solid(base),
        )
        canvas.drawRect(0.63f * s, 0.535f * s, 0.69f * s, 0.66f * s, PaintKit.solid(base))
        canvas.drawRect(0.72f * s, 0.535f * s, 0.78f * s, 0.62f * s, PaintKit.solid(base))
        // Highlight on the bow
        canvas.drawCircle(0.27f * s, 0.46f * s, 0.02f * s, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 190)))
    }

    /** Bottle with cork; the filling carries the accent colour. */
    private fun bottle(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.455f * s, 0.22f * s, 0.545f * s, 0.32f * s, 0.02f * s),
            PaintKit.solid(WOOD),
        )
        canvas.drawRect(0.45f * s, 0.30f * s, 0.55f * s, 0.44f * s, PaintKit.solid(base))
        canvas.drawPath(
            PaintKit.roundedRect(0.35f * s, 0.42f * s, 0.65f * s, 0.78f * s, 0.09f * s),
            PaintKit.solid(base),
        )
        canvas.drawPath(
            PaintKit.roundedRect(0.38f * s, 0.55f * s, 0.62f * s, 0.75f * s, 0.06f * s),
            PaintKit.solid(accent),
        )
        canvas.drawLine(
            0.41f * s, 0.47f * s, 0.41f * s, 0.70f * s,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 150), 0.025f * s),
        )
    }

    /** Closed book: cover, spine, page edge, accent emblem. */
    private fun book(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.30f * s, 0.30f * s, 0.72f * s, 0.74f * s, 0.03f * s),
            PaintKit.solid(base),
        )
        // Page edge on the right
        canvas.drawRect(0.66f * s, 0.33f * s, 0.70f * s, 0.71f * s, PaintKit.solid(0xFFE8E0CC.toInt()))
        // Spine on the left
        canvas.drawPath(
            PaintKit.roundedRect(0.30f * s, 0.30f * s, 0.38f * s, 0.74f * s, 0.03f * s),
            PaintKit.solid(PaintKit.shade(base, 0.7f)),
        )
        // Emblem and clasp strap
        canvas.drawPath(PaintKit.diamond(0.52f * s, 0.52f * s, 0.07f * s, 0.09f * s), PaintKit.solid(accent))
        canvas.drawLine(0.38f * s, 0.62f * s, 0.66f * s, 0.62f * s, PaintKit.line(PaintKit.shade(base, 0.7f), 0.02f * s))
    }

    /** Scroll: parchment with rolled-up ends and seal ribbon. */
    private fun scroll(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawRect(0.34f * s, 0.34f * s, 0.66f * s, 0.70f * s, PaintKit.solid(base))
        canvas.drawOval(RectF(0.30f * s, 0.26f * s, 0.70f * s, 0.38f * s), PaintKit.solid(PaintKit.lighten(base, 20)))
        canvas.drawOval(RectF(0.30f * s, 0.66f * s, 0.70f * s, 0.78f * s), PaintKit.solid(PaintKit.shade(base, 0.82f)))
        // Lines of writing
        val line = PaintKit.line(PaintKit.withAlpha(INK, 160), 0.018f * s)
        canvas.drawLine(0.39f * s, 0.45f * s, 0.61f * s, 0.45f * s, line)
        canvas.drawLine(0.39f * s, 0.52f * s, 0.58f * s, 0.52f * s, line)
        // Seal ribbon
        canvas.drawRect(0.34f * s, 0.58f * s, 0.66f * s, 0.63f * s, PaintKit.solid(accent))
    }

    /** Tool: diagonal hammer with wooden handle and metal head. */
    private fun tool(canvas: Canvas, s: Float, base: Int) {
        canvas.save()
        canvas.rotate(-35f, 0.5f * s, 0.5f * s)
        canvas.drawPath(
            PaintKit.roundedRect(0.465f * s, 0.34f * s, 0.535f * s, 0.80f * s, 0.03f * s),
            PaintKit.solid(WOOD),
        )
        canvas.drawRect(0.475f * s, 0.36f * s, 0.495f * s, 0.78f * s, PaintKit.solid(PaintKit.lighten(WOOD, 30)))
        canvas.drawPath(
            PaintKit.roundedRect(0.32f * s, 0.24f * s, 0.68f * s, 0.38f * s, 0.03f * s),
            PaintKit.solid(base),
        )
        canvas.drawRect(0.34f * s, 0.25f * s, 0.66f * s, 0.29f * s, PaintKit.solid(PaintKit.lighten(base, 30)))
        canvas.restore()
    }

    /** Blade: machete with grip and edge gloss (pattern from Kap-Krakenzahn). */
    private fun blade(canvas: Canvas, s: Float, base: Int) {
        canvas.save()
        canvas.rotate(-35f, 0.5f * s, 0.5f * s)
        val steel = PaintKit.lighten(base, 60)
        val leaf = Path().apply {
            moveTo(0.30f * s, 0.46f * s)
            lineTo(0.74f * s, 0.46f * s)
            quadTo(0.84f * s, 0.50f * s, 0.72f * s, 0.58f * s)
            lineTo(0.30f * s, 0.56f * s)
            close()
        }
        canvas.drawPath(leaf, PaintKit.solid(steel))
        canvas.drawLine(
            0.32f * s, 0.565f * s, 0.72f * s, 0.575f * s,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 200), 0.018f * s),
        )
        canvas.drawPath(
            PaintKit.roundedRect(0.14f * s, 0.455f * s, 0.30f * s, 0.565f * s, 0.04f * s),
            PaintKit.solid(0xFF4A3B2A.toInt()),
        )
        canvas.restore()
    }

    /** Torch: diagonal branch with wrapping and two-coloured flame. */
    private fun torch(canvas: Canvas, s: Float) {
        canvas.save()
        canvas.rotate(-40f, 0.5f * s, 0.5f * s)
        canvas.drawPath(
            PaintKit.roundedRect(0.455f * s, 0.28f * s, 0.545f * s, 0.82f * s, 0.04f * s),
            PaintKit.solid(WOOD),
        )
        canvas.drawRect(0.465f * s, 0.30f * s, 0.49f * s, 0.80f * s, PaintKit.solid(PaintKit.lighten(WOOD, 30)))
        canvas.drawRect(0.44f * s, 0.26f * s, 0.56f * s, 0.36f * s, PaintKit.solid(WOOD_DARK))
        flame(canvas, 0.5f * s, 0.14f * s, 0.10f * s)
        canvas.restore()
    }

    /** Storm lantern with warm glass, flame and metal frame. */
    private fun lantern(canvas: Canvas, s: Float, base: Int) {
        val window = PaintKit.roundedRect(0.34f * s, 0.38f * s, 0.66f * s, 0.74f * s, 0.04f * s)
        canvas.drawPath(window, PaintKit.solid(FLAME_B))
        flame(canvas, 0.5f * s, 0.58f * s, 0.09f * s)
        val frame = PaintKit.line(base, 0.045f * s)
        canvas.drawPath(window, frame)
        canvas.drawLine(0.5f * s, 0.38f * s, 0.5f * s, 0.74f * s, frame)
        canvas.drawRect(0.38f * s, 0.32f * s, 0.62f * s, 0.38f * s, PaintKit.solid(base))
        canvas.drawCircle(0.5f * s, 0.26f * s, 0.055f * s, PaintKit.line(base, 0.04f * s))
    }

    /** Coiled rope with a protruding end. */
    private fun rope(canvas: Canvas, s: Float) {
        val cx = 0.48f * s
        val cy = 0.50f * s
        val r = 0.20f * s
        canvas.drawCircle(cx, cy, r, PaintKit.line(ROPE, r * 0.55f))
        val groove = PaintKit.line(PaintKit.shade(ROPE, 0.75f), r * 0.09f)
        canvas.drawCircle(cx, cy, r * 0.82f, groove)
        canvas.drawCircle(cx, cy, r * 1.18f, groove)
        val end = Path().apply {
            moveTo(cx + r * 0.6f, cy + r * 0.9f)
            quadTo(cx + r * 1.1f, cy + r * 1.2f, cx + r * 1.4f, cy + r * 1.1f)
        }
        canvas.drawPath(end, PaintKit.line(ROPE, r * 0.3f))
    }

    /** Three-pronged grappling hook with eyelet. */
    private fun hook(canvas: Canvas, s: Float, base: Int) {
        val cx = 0.5f * s
        val cy = 0.52f * s
        val h = 0.52f * s
        canvas.drawPath(
            PaintKit.roundedRect(cx - h * 0.08f, cy - h * 0.5f, cx + h * 0.08f, cy + h * 0.25f, h * 0.08f),
            PaintKit.solid(base),
        )
        canvas.drawCircle(cx, cy - h * 0.58f, h * 0.11f, PaintKit.line(base, h * 0.07f))
        val prongL = Path().apply {
            moveTo(cx, cy + h * 0.18f)
            quadTo(cx - h * 0.34f, cy + h * 0.30f, cx - h * 0.30f, cy - h * 0.05f)
        }
        canvas.drawPath(prongL, PaintKit.line(base, h * 0.13f))
        val prongR = Path().apply {
            moveTo(cx, cy + h * 0.18f)
            quadTo(cx + h * 0.34f, cy + h * 0.30f, cx + h * 0.30f, cy - h * 0.05f)
        }
        canvas.drawPath(prongR, PaintKit.line(base, h * 0.13f))
        canvas.drawCircle(cx, cy + h * 0.28f, h * 0.09f, PaintKit.solid(base))
    }

    /** Gear with eight teeth, hub and highlight edge. */
    private fun gear(canvas: Canvas, s: Float, base: Int) {
        val c = 0.5f * s
        val body = PaintKit.solid(base)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val zx = c + (0.28f * s) * Math.cos(angle).toFloat()
            val zy = c + (0.28f * s) * Math.sin(angle).toFloat()
            canvas.drawCircle(zx, zy, 0.07f * s, body)
        }
        canvas.drawCircle(c, c, 0.24f * s, body)
        canvas.drawCircle(c, c, 0.09f * s, PaintKit.solid(TILE))
        // Highlight edge at the top left
        canvas.drawArc(
            RectF(c - 0.17f * s, c - 0.17f * s, c + 0.17f * s, c + 0.17f * s),
            150f, 120f, false,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 120), 0.035f * s),
        )
    }

    /** Faceted crystal in accent colour with highlight. */
    private fun crystal(canvas: Canvas, s: Float, accent: Int) {
        val stone = Path().apply {
            moveTo(0.50f * s, 0.24f * s)
            lineTo(0.66f * s, 0.42f * s)
            lineTo(0.60f * s, 0.74f * s)
            lineTo(0.40f * s, 0.74f * s)
            lineTo(0.34f * s, 0.42f * s)
            close()
        }
        canvas.drawPath(stone, PaintKit.solid(accent))
        val facet = Path().apply {
            moveTo(0.50f * s, 0.24f * s)
            lineTo(0.66f * s, 0.42f * s)
            lineTo(0.50f * s, 0.74f * s)
            lineTo(0.50f * s, 0.42f * s)
            close()
        }
        canvas.drawPath(facet, PaintKit.solid(PaintKit.lighten(accent, 45)))
        canvas.drawPath(stone, PaintKit.line(PaintKit.shade(accent, 0.6f), 0.02f * s))
        canvas.drawCircle(0.44f * s, 0.38f * s, 0.025f * s, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 220)))
    }

    /** Coin with embossed rim, star stamp and gloss arc. */
    private fun coin(canvas: Canvas, s: Float, base: Int) {
        val c = 0.5f * s
        val cy = 0.53f * s
        canvas.drawCircle(c, cy, 0.21f * s, PaintKit.solid(base))
        canvas.drawCircle(c, cy, 0.21f * s, PaintKit.line(PaintKit.shade(base, 0.7f), 0.025f * s))
        canvas.drawCircle(c, cy, 0.15f * s, PaintKit.line(PaintKit.shade(base, 0.78f), 0.018f * s))
        canvas.drawPath(PaintKit.diamond(c, cy, 0.07f * s, 0.09f * s), PaintKit.solid(PaintKit.shade(base, 0.72f)))
        canvas.drawArc(
            RectF(c - 0.17f * s, cy - 0.17f * s, c + 0.17f * s, cy + 0.17f * s),
            170f, 90f, false,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 150), 0.03f * s),
        )
    }

    /** Amulet: teardrop stone in accent colour on a leather cord. */
    private fun amulet(canvas: Canvas, s: Float, base: Int, accent: Int) {
        val band = Path().apply {
            moveTo(0.40f * s, 0.34f * s)
            quadTo(0.5f * s, 0.18f * s, 0.60f * s, 0.34f * s)
        }
        canvas.drawPath(band, PaintKit.line(0xFF4A3B2A.toInt(), 0.035f * s))
        // Metal setting
        canvas.drawCircle(0.5f * s, 0.36f * s, 0.045f * s, PaintKit.solid(base))
        val drop = Path().apply {
            moveTo(0.5f * s, 0.36f * s)
            quadTo(0.68f * s, 0.52f * s, 0.5f * s, 0.74f * s)
            quadTo(0.32f * s, 0.52f * s, 0.5f * s, 0.36f * s)
            close()
        }
        canvas.drawPath(drop, PaintKit.solid(accent))
        canvas.drawCircle(0.46f * s, 0.50f * s, 0.045f * s, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 90)))
    }

    /** Finger ring with a set accent stone. */
    private fun ring(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawCircle(0.5f * s, 0.56f * s, 0.15f * s, PaintKit.line(base, 0.055f * s))
        canvas.drawArc(
            RectF(0.35f * s, 0.41f * s, 0.65f * s, 0.71f * s),
            160f, 120f, false,
            PaintKit.line(PaintKit.lighten(base, 45), 0.025f * s),
        )
        canvas.drawPath(PaintKit.diamond(0.5f * s, 0.36f * s, 0.07f * s, 0.08f * s), PaintKit.solid(accent))
        canvas.drawCircle(0.48f * s, 0.34f * s, 0.018f * s, PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 220)))
    }

    /** Map: parchment with fold lines, route dots and X mark. */
    private fun map(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.28f * s, 0.32f * s, 0.72f * s, 0.72f * s, 0.02f * s),
            PaintKit.solid(base),
        )
        val fold = PaintKit.line(PaintKit.shade(base, 0.85f), 0.015f * s)
        canvas.drawLine(0.425f * s, 0.32f * s, 0.425f * s, 0.72f * s, fold)
        canvas.drawLine(0.575f * s, 0.32f * s, 0.575f * s, 0.72f * s, fold)
        // Dotted route to the X mark
        val point = PaintKit.solid(accent)
        canvas.drawCircle(0.34f * s, 0.64f * s, 0.016f * s, point)
        canvas.drawCircle(0.42f * s, 0.56f * s, 0.016f * s, point)
        canvas.drawCircle(0.50f * s, 0.50f * s, 0.016f * s, point)
        canvas.drawCircle(0.56f * s, 0.44f * s, 0.016f * s, point)
        val x = PaintKit.line(CHILI, 0.03f * s)
        canvas.drawLine(0.60f * s, 0.38f * s, 0.66f * s, 0.44f * s, x)
        canvas.drawLine(0.66f * s, 0.38f * s, 0.60f * s, 0.44f * s, x)
    }

    /** Compass: case, light dial, red north needle. */
    private fun compass(canvas: Canvas, s: Float, base: Int) {
        val c = 0.5f * s
        val cy = 0.54f * s
        canvas.drawCircle(c, cy, 0.22f * s, PaintKit.solid(base))
        canvas.drawCircle(c, cy, 0.17f * s, PaintKit.solid(0xFFE8E0CC.toInt()))
        // Needle: red towards north, dark towards south
        val north = Path().apply {
            moveTo(c, cy - 0.13f * s)
            lineTo(c + 0.04f * s, cy)
            lineTo(c - 0.04f * s, cy)
            close()
        }
        canvas.drawPath(north, PaintKit.solid(CHILI))
        val south = Path().apply {
            moveTo(c, cy + 0.13f * s)
            lineTo(c + 0.04f * s, cy)
            lineTo(c - 0.04f * s, cy)
            close()
        }
        canvas.drawPath(south, PaintKit.solid(0xFF46525E.toInt()))
        canvas.drawCircle(c, cy, 0.025f * s, PaintKit.solid(PaintKit.shade(base, 0.7f)))
        // Crown/eyelet at the top
        canvas.drawCircle(c, cy - 0.26f * s, 0.04f * s, PaintKit.line(base, 0.03f * s))
    }

    /** Curved signal horn with cross grooves and mouthpiece. */
    private fun horn(canvas: Canvas, s: Float, base: Int) {
        val arch1 = Path().apply {
            moveTo(0.32f * s, 0.30f * s)
            quadTo(0.26f * s, 0.58f * s, 0.50f * s, 0.68f * s)
        }
        canvas.drawPath(arch1, PaintKit.line(base, 0.11f * s))
        val arch2 = Path().apply {
            moveTo(0.50f * s, 0.68f * s)
            quadTo(0.68f * s, 0.74f * s, 0.74f * s, 0.60f * s)
        }
        canvas.drawPath(arch2, PaintKit.line(base, 0.16f * s))
        // Mouthpiece and bell opening
        canvas.drawCircle(0.32f * s, 0.28f * s, 0.045f * s, PaintKit.solid(PaintKit.shade(base, 0.75f)))
        canvas.drawOval(RectF(0.68f * s, 0.50f * s, 0.82f * s, 0.66f * s), PaintKit.solid(PaintKit.shade(base, 0.68f)))
        // Cross grooves
        val groove = PaintKit.line(PaintKit.shade(base, 0.7f), 0.02f * s)
        canvas.drawLine(0.30f * s, 0.44f * s, 0.38f * s, 0.46f * s, groove)
        canvas.drawLine(0.36f * s, 0.58f * s, 0.44f * s, 0.62f * s, groove)
    }

    /** Quill in accent colour with shaft and ink drop. */
    private fun feather(canvas: Canvas, s: Float, accent: Int) {
        val vane = Path().apply {
            moveTo(0.62f * s, 0.24f * s)
            quadTo(0.74f * s, 0.40f * s, 0.52f * s, 0.60f * s)
            quadTo(0.44f * s, 0.50f * s, 0.62f * s, 0.24f * s)
            close()
        }
        canvas.drawPath(vane, PaintKit.solid(accent))
        val vane2 = Path().apply {
            moveTo(0.62f * s, 0.24f * s)
            quadTo(0.48f * s, 0.42f * s, 0.52f * s, 0.60f * s)
            quadTo(0.40f * s, 0.52f * s, 0.62f * s, 0.24f * s)
            close()
        }
        canvas.drawPath(vane2, PaintKit.solid(PaintKit.lighten(accent, 40)))
        // Shaft down to the tip
        canvas.drawLine(
            0.52f * s, 0.60f * s, 0.36f * s, 0.76f * s,
            PaintKit.line(0xFFE8E0CC.toInt(), 0.03f * s),
        )
        canvas.drawCircle(0.33f * s, 0.79f * s, 0.035f * s, PaintKit.solid(INK))
    }

    /** Herb bundle: three stems with leaves and accent binding ribbon. */
    private fun herb(canvas: Canvas, s: Float, accent: Int) {
        val stem = PaintKit.line(GREEN, 0.03f * s)
        val middle = Path().apply {
            moveTo(0.50f * s, 0.74f * s)
            quadTo(0.50f * s, 0.46f * s, 0.50f * s, 0.30f * s)
        }
        canvas.drawPath(middle, stem)
        val left = Path().apply {
            moveTo(0.50f * s, 0.72f * s)
            quadTo(0.38f * s, 0.56f * s, 0.34f * s, 0.38f * s)
        }
        canvas.drawPath(left, stem)
        val right = Path().apply {
            moveTo(0.50f * s, 0.72f * s)
            quadTo(0.62f * s, 0.56f * s, 0.66f * s, 0.38f * s)
        }
        canvas.drawPath(right, stem)
        // Leaves at the stem ends
        val leaf = PaintKit.solid(PaintKit.lighten(GREEN, 40))
        canvas.drawOval(RectF(0.44f * s, 0.22f * s, 0.56f * s, 0.36f * s), leaf)
        canvas.drawOval(RectF(0.28f * s, 0.32f * s, 0.40f * s, 0.44f * s), leaf)
        canvas.drawOval(RectF(0.60f * s, 0.32f * s, 0.72f * s, 0.44f * s), leaf)
        // Binding ribbon
        canvas.drawRect(0.45f * s, 0.66f * s, 0.55f * s, 0.71f * s, PaintKit.solid(accent))
    }

    /** Mushroom: light stalk, accent cap with dots. */
    private fun mushroom(canvas: Canvas, s: Float, accent: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.44f * s, 0.50f * s, 0.56f * s, 0.76f * s, 0.05f * s),
            PaintKit.solid(0xFFE8E0CC.toInt()),
        )
        val cap = Path().apply {
            moveTo(0.28f * s, 0.52f * s)
            quadTo(0.30f * s, 0.26f * s, 0.50f * s, 0.24f * s)
            quadTo(0.70f * s, 0.26f * s, 0.72f * s, 0.52f * s)
            close()
        }
        canvas.drawPath(cap, PaintKit.solid(accent))
        canvas.drawLine(0.30f * s, 0.52f * s, 0.70f * s, 0.52f * s, PaintKit.line(PaintKit.shade(accent, 0.65f), 0.025f * s))
        val dots = PaintKit.solid(PaintKit.withAlpha(PaintKit.WHITE, 210))
        canvas.drawCircle(0.40f * s, 0.38f * s, 0.035f * s, dots)
        canvas.drawCircle(0.56f * s, 0.32f * s, 0.03f * s, dots)
        canvas.drawCircle(0.60f * s, 0.44f * s, 0.028f * s, dots)
    }

    /** Diagonal bone with joint knobs. */
    private fun bone(canvas: Canvas, s: Float, base: Int) {
        canvas.save()
        canvas.rotate(-30f, 0.5f * s, 0.5f * s)
        canvas.drawPath(
            PaintKit.roundedRect(0.32f * s, 0.465f * s, 0.68f * s, 0.535f * s, 0.03f * s),
            PaintKit.solid(base),
        )
        val knob = PaintKit.solid(base)
        canvas.drawCircle(0.31f * s, 0.455f * s, 0.055f * s, knob)
        canvas.drawCircle(0.31f * s, 0.545f * s, 0.055f * s, knob)
        canvas.drawCircle(0.69f * s, 0.455f * s, 0.055f * s, knob)
        canvas.drawCircle(0.69f * s, 0.545f * s, 0.055f * s, knob)
        canvas.drawLine(
            0.36f * s, 0.48f * s, 0.62f * s, 0.48f * s,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 130), 0.02f * s),
        )
        canvas.restore()
    }

    /** Tied-up pouch with accent patch. */
    private fun pouch(canvas: Canvas, s: Float, base: Int, accent: Int) {
        val shell = Path().apply {
            moveTo(0.38f * s, 0.42f * s)
            quadTo(0.26f * s, 0.70f * s, 0.50f * s, 0.76f * s)
            quadTo(0.74f * s, 0.70f * s, 0.62f * s, 0.42f * s)
            close()
        }
        canvas.drawPath(shell, PaintKit.solid(base))
        // Gathered neck with cord
        canvas.drawPath(
            PaintKit.roundedRect(0.43f * s, 0.32f * s, 0.57f * s, 0.44f * s, 0.03f * s),
            PaintKit.solid(PaintKit.shade(base, 0.85f)),
        )
        canvas.drawLine(0.41f * s, 0.42f * s, 0.59f * s, 0.42f * s, PaintKit.line(ROPE, 0.035f * s))
        // Patch with seams
        canvas.drawPath(
            PaintKit.roundedRect(0.46f * s, 0.56f * s, 0.58f * s, 0.66f * s, 0.02f * s),
            PaintKit.solid(accent),
        )
        val seam = PaintKit.line(PaintKit.shade(accent, 0.6f), 0.015f * s)
        canvas.drawLine(0.48f * s, 0.58f * s, 0.50f * s, 0.60f * s, seam)
        canvas.drawLine(0.54f * s, 0.62f * s, 0.56f * s, 0.64f * s, seam)
    }

    /** Jug with handle; the filling carries the accent colour. */
    private fun jug(canvas: Canvas, s: Float, base: Int, accent: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.34f * s, 0.36f * s, 0.62f * s, 0.76f * s, 0.05f * s),
            PaintKit.solid(base),
        )
        canvas.drawRect(0.37f * s, 0.38f * s, 0.42f * s, 0.74f * s, PaintKit.solid(PaintKit.lighten(base, 30)))
        val handle = Path().apply {
            moveTo(0.62f * s, 0.44f * s)
            quadTo(0.76f * s, 0.48f * s, 0.72f * s, 0.58f * s)
            quadTo(0.69f * s, 0.65f * s, 0.62f * s, 0.64f * s)
        }
        canvas.drawPath(handle, PaintKit.line(PaintKit.shade(base, 0.7f), 0.05f * s))
        canvas.drawOval(RectF(0.36f * s, 0.32f * s, 0.60f * s, 0.42f * s), PaintKit.solid(accent))
    }

    /** Hand mirror with grip, glass surface and light reflection. */
    private fun mirror(canvas: Canvas, s: Float, base: Int) {
        canvas.drawPath(
            PaintKit.roundedRect(0.46f * s, 0.58f * s, 0.54f * s, 0.82f * s, 0.04f * s),
            PaintKit.solid(base),
        )
        canvas.drawCircle(0.5f * s, 0.42f * s, 0.21f * s, PaintKit.solid(base))
        canvas.drawCircle(0.5f * s, 0.42f * s, 0.16f * s, PaintKit.solid(GLASS_BLUE))
        canvas.drawLine(
            0.42f * s, 0.48f * s, 0.55f * s, 0.33f * s,
            PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 200), 0.035f * s),
        )
    }

    /** Bell with crown, sound bow and clapper. */
    private fun bell(canvas: Canvas, s: Float, base: Int) {
        canvas.drawCircle(0.5f * s, 0.26f * s, 0.04f * s, PaintKit.line(PaintKit.shade(base, 0.75f), 0.03f * s))
        val shell = Path().apply {
            moveTo(0.36f * s, 0.62f * s)
            quadTo(0.37f * s, 0.34f * s, 0.50f * s, 0.30f * s)
            quadTo(0.63f * s, 0.34f * s, 0.64f * s, 0.62f * s)
            close()
        }
        canvas.drawPath(shell, PaintKit.solid(base))
        canvas.drawPath(
            PaintKit.roundedRect(0.32f * s, 0.62f * s, 0.68f * s, 0.68f * s, 0.02f * s),
            PaintKit.solid(PaintKit.shade(base, 0.78f)),
        )
        canvas.drawCircle(0.5f * s, 0.73f * s, 0.045f * s, PaintKit.solid(PaintKit.shade(base, 0.6f)))
        // Highlight edge on the left
        val gloss = Path().apply {
            moveTo(0.41f * s, 0.58f * s)
            quadTo(0.41f * s, 0.38f * s, 0.48f * s, 0.33f * s)
        }
        canvas.drawPath(gloss, PaintKit.line(PaintKit.withAlpha(PaintKit.WHITE, 130), 0.025f * s))
    }

    /** Angular boulder with dark facet and chipped edges. */
    private fun stone(canvas: Canvas, s: Float, base: Int) {
        val chunk = Path().apply {
            moveTo(0.36f * s, 0.36f * s)
            lineTo(0.60f * s, 0.30f * s)
            lineTo(0.72f * s, 0.52f * s)
            lineTo(0.56f * s, 0.70f * s)
            lineTo(0.34f * s, 0.62f * s)
            close()
        }
        canvas.drawPath(chunk, PaintKit.solid(base))
        val facet = Path().apply {
            moveTo(0.60f * s, 0.30f * s)
            lineTo(0.72f * s, 0.52f * s)
            lineTo(0.56f * s, 0.70f * s)
            lineTo(0.52f * s, 0.48f * s)
            close()
        }
        canvas.drawPath(facet, PaintKit.solid(PaintKit.shade(base, 0.78f)))
        val edge = PaintKit.line(PaintKit.lighten(base, 35), 0.02f * s)
        canvas.drawLine(0.36f * s, 0.36f * s, 0.52f * s, 0.48f * s, edge)
        canvas.drawLine(0.40f * s, 0.58f * s, 0.50f * s, 0.62f * s, edge)
    }

    /** Game die as an iso cuboid with pips on two faces. */
    private fun dice(canvas: Canvas, s: Float, base: Int, accent: Int) {
        val c = 0.5f * s
        val cy = 0.52f * s
        val r = 0.20f * s
        canvas.drawPath(PaintKit.diamond(c, cy - r * 0.55f, r, r * 0.55f), PaintKit.solid(PaintKit.lighten(base, 25)))
        canvas.drawRect(c - r, cy - r * 0.55f, c, cy + r * 0.75f, PaintKit.solid(PaintKit.shade(base, 0.8f)))
        canvas.drawRect(c, cy - r * 0.55f, c + r, cy + r * 0.75f, PaintKit.solid(PaintKit.shade(base, 0.92f)))
        val eye = PaintKit.solid(PaintKit.shade(accent, 0.75f))
        // One on top, two on the left, three on the right
        canvas.drawCircle(c, cy - r * 0.55f, 0.028f * s, eye)
        canvas.drawCircle(c - r * 0.6f, cy - r * 0.1f, 0.026f * s, eye)
        canvas.drawCircle(c - r * 0.4f, cy + r * 0.4f, 0.026f * s, eye)
        canvas.drawCircle(c + r * 0.4f, cy - r * 0.1f, 0.026f * s, eye)
        canvas.drawCircle(c + r * 0.6f, cy + r * 0.15f, 0.026f * s, eye)
        canvas.drawCircle(c + r * 0.25f, cy + r * 0.4f, 0.026f * s, eye)
    }

    /** Two-coloured flame (orange outside, yellow core). */
    private fun flame(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val outer = Path().apply {
            moveTo(cx, cy - r * 1.2f)
            quadTo(cx + r, cy - r * 0.1f, cx, cy + r * 0.8f)
            quadTo(cx - r, cy - r * 0.1f, cx, cy - r * 1.2f)
            close()
        }
        canvas.drawPath(outer, PaintKit.solid(FLAME_A))
        val inner = Path().apply {
            moveTo(cx, cy - r * 0.5f)
            quadTo(cx + r * 0.45f, cy + r * 0.1f, cx, cy + r * 0.6f)
            quadTo(cx - r * 0.45f, cy + r * 0.1f, cx, cy - r * 0.5f)
            close()
        }
        canvas.drawPath(inner, PaintKit.solid(FLAME_B))
    }
}
