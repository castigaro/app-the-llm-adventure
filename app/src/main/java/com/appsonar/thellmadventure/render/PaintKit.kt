package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * Shared drawing tools. Everything is painted programmatically – no image
 * assets, so that the AI can create content as pure DATA.
 *
 * Light falls from the upper right everywhere: right faces are warm and bright,
 * left ones cool and dark, shadows lie to the lower left. Anyone painting new
 * shapes sticks to this – otherwise the image looks thrown together.
 */
object PaintKit {

    const val WHITE = 0xFFF5F1E6.toInt()
    const val GOLD = 0xFFE0A73C.toInt()
    const val INK = 0xFF20140C.toInt()
    private const val SHADOW = 0xFF080510.toInt()

    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        textAlign = Paint.Align.CENTER
    }

    // Paint caches: the painters request hundreds of Paints per frame – without
    // a cache that would be just as many allocations. IMPORTANT: returned
    // Paints must NOT be modified by callers (shared instances); only [text]
    // is mutable. Drawing runs exclusively on the UI thread, so plain
    // HashMaps are enough.
    private val solidCache = HashMap<Int, Paint>()
    private val lineCache = HashMap<Long, Paint>()

    fun solid(color: Int): Paint = solidCache.getOrPut(color) {
        Paint(fill).apply { this.color = color }
    }

    fun line(color: Int, width: Float): Paint {
        val key = (color.toLong() shl 32) or (width.toRawBits().toLong() and 0xFFFFFFFFL)
        return lineCache.getOrPut(key) {
            Paint(stroke).apply {
                this.color = color
                this.strokeWidth = width
            }
        }
    }

    /** Lightens (factor > 1) or darkens (factor < 1) a color per channel. */
    fun shade(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /**
     * Lightens additively (light edges, highlights) – unlike [shade], it also
     * works on very dark colors. (Pattern from Kap-Krakenzahn.)
     */
    fun lighten(color: Int, amount: Int = 40): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) + amount).coerceIn(0, 255),
        (Color.green(color) + amount).coerceIn(0, 255),
        (Color.blue(color) + amount).coerceIn(0, 255),
    )

    /** Toward the light side: brighter/darker by factor and additionally warmer. */
    fun warm(color: Int, factor: Float, warmth: Int = 10): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * factor + warmth).toInt().coerceIn(0, 255),
        (Color.green(color) * factor + warmth * 0.45f).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor - warmth * 0.3f).toInt().coerceIn(0, 255),
    )

    /** Toward the shadow side: darker by factor and additionally cooler. */
    fun cool(color: Int, factor: Float, coolness: Int = 14): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * factor - coolness * 0.4f).toInt().coerceIn(0, 255),
        (Color.green(color) * factor - coolness * 0.1f).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor + coolness).toInt().coerceIn(0, 255),
    )

    /** Mixes two colors including alpha; [t] = 0 yields [a], 1 yields [b]. */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun channel(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return Color.argb(
            channel(Color.alpha(a), Color.alpha(b)), channel(Color.red(a), Color.red(b)),
            channel(Color.green(a), Color.green(b)), channel(Color.blue(a), Color.blue(b)),
        )
    }

    private data class Gradient(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val a: Int, val b: Int)

    private val gradientCache = HashMap<Gradient, Paint>()

    /**
     * Linear gradient, cached. Use only with FIXED coordinates
     * (local around the origin, not in world coordinates) – otherwise the
     * cache grows with every position. The upper limit is only a last resort.
     */
    fun gradient(x0: Float, y0: Float, x1: Float, y1: Float, a: Int, b: Int): Paint {
        if (gradientCache.size > 1500) gradientCache.clear()
        return gradientCache.getOrPut(Gradient(x0, y0, x1, y1, a, b)) {
            Paint(fill).apply { shader = LinearGradient(x0, y0, x1, y1, a, b, Shader.TileMode.CLAMP) }
        }
    }

    // Soft blots: ONE unit-circle gradient per color, scaled via the canvas.
    private val blotCache = HashMap<Int, Paint>()
    private val glowCache = HashMap<Int, Paint>()

    private fun blotPaint(rgb: Int): Paint = Paint(fill).apply {
        // Approximation of a bell curve – there are no hard edges anywhere.
        shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(rgb, withAlpha(rgb, 184), withAlpha(rgb, 71), withAlpha(rgb, 0)),
            floatArrayOf(0f, 0.34f, 0.66f, 1f), Shader.TileMode.CLAMP,
        )
    }

    private fun unitCircle(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, paint: Paint, alpha: Int) {
        if (alpha <= 0) return
        paint.alpha = alpha.coerceAtMost(255)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(rx, ry)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }

    /** Soft blot that fades out toward the edge (shadows, fog). Alpha comes from [color]. */
    fun blot(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) {
        val rgb = withAlpha(color, 255)
        unitCircle(canvas, cx, cy, rx, ry, blotCache.getOrPut(rgb) { blotPaint(rgb) }, Color.alpha(color))
    }

    /** Like [blot], but as light: brightens the ground instead of covering it. */
    fun glow(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) {
        val rgb = withAlpha(color, 255)
        val paint = glowCache.getOrPut(rgb) {
            blotPaint(rgb).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        }
        unitCircle(canvas, cx, cy, rx, ry, paint, Color.alpha(color))
    }

    /** Vertical gradient over a rectangle (background). */
    fun verticalGradient(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        colorTop: Int, colorBottom: Int,
    ) {
        val p = Paint()
        p.shader = LinearGradient(0f, top, 0f, bottom, colorTop, colorBottom, Shader.TileMode.CLAMP)
        canvas.drawRect(left, top, right, bottom, p)
    }

    /** Iso diamond around a center point. */
    fun diamond(cx: Float, cy: Float, halfW: Float, halfH: Float): Path = Path().apply {
        moveTo(cx, cy - halfH)
        lineTo(cx + halfW, cy)
        lineTo(cx, cy + halfH)
        lineTo(cx - halfW, cy)
        close()
    }

    /** Closed polygon from x/y pairs. */
    fun poly(vararg xy: Float): Path = Path().apply {
        moveTo(xy[0], xy[1])
        for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
        close()
    }

    /**
     * An iso cuboid standing on a tile center: top diamond plus
     * left and right side faces, each with a gradient. Basic building block
     * of almost all props.
     */
    fun cube(
        canvas: Canvas, cx: Float, baseY: Float,
        halfW: Float, halfH: Float, height: Float, color: Int,
    ) {
        val topY = baseY - height
        val bottom = baseY + halfH
        canvas.drawPath(
            poly(cx - halfW, topY, cx, topY + halfH, cx, bottom, cx - halfW, baseY),
            gradient(0f, topY, 0f, bottom, cool(color, 0.76f), cool(color, 0.50f)),
        )
        canvas.drawPath(
            poly(cx + halfW, topY, cx, topY + halfH, cx, bottom, cx + halfW, baseY),
            gradient(0f, topY, 0f, bottom, warm(color, 1.02f), warm(color, 0.72f, 4)),
        )
        canvas.drawPath(
            diamond(cx, topY, halfW, halfH),
            gradient(cx - halfW, 0f, cx + halfW, 0f, warm(color, 1.10f), warm(color, 1.34f, 16)),
        )
        // Light edge along the front top edges
        val edge = line(withAlpha(warm(color, 1.7f, 30), 150), halfH * 0.07f)
        canvas.drawLine(cx - halfW, topY, cx, topY + halfH, edge)
        canvas.drawLine(cx, topY + halfH, cx + halfW, topY, edge)
    }

    /** Subtle outer edges around an iso cuboid – the same geometry as [cube]. */
    fun cubeEdges(
        canvas: Canvas, cx: Float, baseY: Float,
        halfW: Float, halfH: Float, height: Float, color: Int, width: Float,
    ) {
        val topY = baseY - height
        val edge = line(withAlpha(cool(color, 0.28f), 150), width * 0.6f)
        canvas.drawLine(cx - halfW, topY, cx - halfW, baseY, edge)
        canvas.drawLine(cx + halfW, topY, cx + halfW, baseY, edge)
        canvas.drawLine(cx - halfW, baseY, cx, baseY + halfH, edge)
        canvas.drawLine(cx, baseY + halfH, cx + halfW, baseY, edge)
    }

    /**
     * Draws into the left side face of a cuboid: x runs 0..[halfW]
     * forward, y from 0 (floor) upward into the negative. Only sheared, not
     * scaled – stroke widths are preserved.
     */
    inline fun leftSide(canvas: Canvas, cx: Float, baseY: Float, halfW: Float, halfH: Float, block: () -> Unit) {
        canvas.save()
        canvas.translate(cx - halfW, baseY)
        canvas.skew(0f, halfH / halfW)
        block()
        canvas.restore()
    }

    /** Like [leftSide] for the right face: x runs 0..[halfW] from the front edge toward the back. */
    inline fun rightSide(canvas: Canvas, cx: Float, baseY: Float, halfW: Float, halfH: Float, block: () -> Unit) {
        canvas.save()
        canvas.translate(cx, baseY + halfH)
        canvas.skew(0f, -halfH / halfW)
        block()
        canvas.restore()
    }

    /**
     * Draws into a horizontal iso area: (0,0) is the back corner,
     * (1,0) the right one, (0,1) the left one. [halfW]/[halfH] are the half
     * diamond dimensions, [topY] the height of the diamond center.
     */
    inline fun area(canvas: Canvas, cx: Float, topY: Float, halfW: Float, halfH: Float, block: () -> Unit) {
        canvas.save()
        canvas.concat(isoMatrix(cx, topY - halfH, halfW, halfH))
        block()
        canvas.restore()
    }

    /** Mapping from tile coordinates → iso area with origin ([x0], [y0]). */
    fun isoMatrix(x0: Float, y0: Float, halfW: Float, halfH: Float): Matrix = Matrix().apply {
        setValues(floatArrayOf(halfW, -halfW, x0, halfH, halfH, y0, 0f, 0f, 1f))
    }

    /** Standing cylinder (barrel, kettle, fountain). */
    fun cylinder(
        canvas: Canvas, cx: Float, baseY: Float,
        radius: Float, height: Float, color: Int,
    ) {
        val topY = baseY - height
        val oval = radius * 0.5f
        cylinderWall(canvas, cx, topY, baseY, radius, radius, color)
        canvas.drawOval(
            RectF(cx - radius, topY - oval, cx + radius, topY + oval),
            gradient(cx - radius, 0f, cx + radius, 0f, warm(color, 1.05f), warm(color, 1.35f, 18)),
        )
    }

    /** Only the round outer wall, [rTop] wide at the top, [rBottom] at the bottom – with a soft gloss on the right. */
    fun cylinderWall(canvas: Canvas, cx: Float, topY: Float, baseY: Float, rTop: Float, rBottom: Float, color: Int) {
        val r = maxOf(rTop, rBottom)
        val form = Path().apply {
            moveTo(cx - rTop, topY)
            lineTo(cx - rBottom, baseY)
            quadTo(cx - rBottom * 0.9f, baseY + rBottom * 0.5f, cx, baseY + rBottom * 0.5f)
            quadTo(cx + rBottom * 0.9f, baseY + rBottom * 0.5f, cx + rBottom, baseY)
            lineTo(cx + rTop, topY)
            close()
        }
        canvas.drawPath(form, gradient(cx - r, 0f, cx + r * 0.45f, 0f, cool(color, 0.48f), warm(color, 1.20f, 16)))
        canvas.drawPath(form, gradient(cx + r * 0.45f, 0f, cx + r, 0f, withAlpha(color, 0), cool(withAlpha(color, 190), 0.55f, 4)))
    }

    /**
     * Soft ground shadow: a dark contact blot directly under the object and
     * a larger one that falls away from the light ([dx]/[dy] as fractions of [halfW]).
     */
    fun dropShadow(canvas: Canvas, cx: Float, cy: Float, halfW: Float, dx: Float = -0.45f, dy: Float = 0.2f) {
        blot(canvas, cx + halfW * dx, cy + halfW * dy, halfW * 1.75f, halfW * 0.78f, withAlpha(SHADOW, 120))
        blot(canvas, cx, cy, halfW * 1.25f, halfW * 0.56f, withAlpha(SHADOW, 165))
    }

    fun roundedRect(l: Float, t: Float, r: Float, b: Float, radius: Float): Path =
        Path().apply { addRoundRect(RectF(l, t, r, b), radius, radius, Path.Direction.CW) }
}
