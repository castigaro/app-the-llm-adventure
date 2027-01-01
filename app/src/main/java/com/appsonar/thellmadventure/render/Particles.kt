package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Small floating things: sparks, embers, dust, fireflies. Without state –
 * every position follows from the time alone. That costs no memory, and a
 * skipped frame does not mix anything up.
 */
object Particles {

    /** Rising sparks above ([cx], [baseY]) that fade out upward. */
    fun sparks(
        canvas: Canvas, cx: Float, baseY: Float, width: Float, height: Float,
        count: Int, timeMs: Long, color: Int, durationMs: Float = 2600f,
    ) {
        for (k in 0 until count) {
            val t = ((timeMs / durationMs + k.toFloat() / count + k * 0.137f) % 1f)
            val x = cx + sin(k * 2.4f + t * 4f) * width
            val y = baseY - t * height
            val r = 1.5f + (1f - t) * 1.7f
            val alpha = (sin(t * PI.toFloat()) * 225f).toInt()
            PaintKit.glow(canvas, x, y, r * 3.2f, r * 3.2f, PaintKit.withAlpha(color, alpha / 2))
            canvas.drawCircle(x, y, r, PaintKit.solid(PaintKit.withAlpha(color, level(alpha))))
        }
    }

    /** Slowly drifting points in a rectangle (dust in the light, pollen, fireflies). */
    fun hover(
        canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float,
        count: Int, timeMs: Long, color: Int, size: Float, blink: Boolean,
    ) {
        for (k in 0 until count) {
            val a = k * 2.399f
            val tempo = 0.00006f + (k % 5) * 0.00002f
            val u = (0.5f + 0.5f * sin(a * 7.3f + timeMs * tempo * 2.1f + k)).coerceIn(0f, 1f)
            val v = (0.5f + 0.5f * cos(a * 3.1f + timeMs * tempo * 1.7f)).coerceIn(0f, 1f)
            val x = x0 + (x1 - x0) * u
            val y = y0 + (y1 - y0) * v
            val pulse = if (blink) maxOf(0f, sin(timeMs / 700f + a * 5f)) else 0.55f + 0.45f * sin(timeMs / 1900f + a * 3f)
            val alpha = level((pulse * 210f).toInt())
            if (alpha == 0) continue
            if (blink) PaintKit.glow(canvas, x, y, size * 5f, size * 5f, PaintKit.withAlpha(color, alpha / 2))
            canvas.drawCircle(x, y, size, PaintKit.solid(PaintKit.withAlpha(color, alpha)))
        }
    }

    /** Alpha in steps of 16 – keeps the Paint cache small. */
    fun level(alpha: Int): Int = (alpha.coerceIn(0, 255) / 16) * 16
}
