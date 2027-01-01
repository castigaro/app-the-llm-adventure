package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Schwebende Kleinigkeiten: Funken, Glut, Staub, Glühwürmchen. Ohne Zustand —
 * jede Position folgt allein aus der Zeit. Das kostet keinen Speicher, und ein
 * ausgelassener Frame bringt nichts durcheinander.
 */
object Teilchen {

    /** Aufsteigende Funken über ([cx], [baseY]), die sich nach oben verlieren. */
    fun funken(
        canvas: Canvas, cx: Float, baseY: Float, breite: Float, hoehe: Float,
        anzahl: Int, timeMs: Long, farbe: Int, dauerMs: Float = 2600f,
    ) {
        for (k in 0 until anzahl) {
            val t = ((timeMs / dauerMs + k.toFloat() / anzahl + k * 0.137f) % 1f)
            val x = cx + sin(k * 2.4f + t * 4f) * breite
            val y = baseY - t * hoehe
            val r = 1.5f + (1f - t) * 1.7f
            val alpha = (sin(t * PI.toFloat()) * 225f).toInt()
            PaintKit.schein(canvas, x, y, r * 3.2f, r * 3.2f, PaintKit.withAlpha(farbe, alpha / 2))
            canvas.drawCircle(x, y, r, PaintKit.solid(PaintKit.withAlpha(farbe, stufe(alpha))))
        }
    }

    /** Träge treibende Punkte in einem Rechteck (Staub im Licht, Pollen, Glühwürmchen). */
    fun schweben(
        canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float,
        anzahl: Int, timeMs: Long, farbe: Int, groesse: Float, blinken: Boolean,
    ) {
        for (k in 0 until anzahl) {
            val a = k * 2.399f
            val tempo = 0.00006f + (k % 5) * 0.00002f
            val u = (0.5f + 0.5f * sin(a * 7.3f + timeMs * tempo * 2.1f + k)).coerceIn(0f, 1f)
            val v = (0.5f + 0.5f * cos(a * 3.1f + timeMs * tempo * 1.7f)).coerceIn(0f, 1f)
            val x = x0 + (x1 - x0) * u
            val y = y0 + (y1 - y0) * v
            val puls = if (blinken) maxOf(0f, sin(timeMs / 700f + a * 5f)) else 0.55f + 0.45f * sin(timeMs / 1900f + a * 3f)
            val alpha = stufe((puls * 210f).toInt())
            if (alpha == 0) continue
            if (blinken) PaintKit.schein(canvas, x, y, groesse * 5f, groesse * 5f, PaintKit.withAlpha(farbe, alpha / 2))
            canvas.drawCircle(x, y, groesse, PaintKit.solid(PaintKit.withAlpha(farbe, alpha)))
        }
    }

    /** Alpha in 16er-Schritten — hält den Paint-Cache klein. */
    fun stufe(alpha: Int): Int = (alpha.coerceIn(0, 255) / 16) * 16
}
