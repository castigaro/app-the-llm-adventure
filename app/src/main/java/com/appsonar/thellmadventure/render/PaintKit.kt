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
 * Gemeinsame Zeichenwerkzeuge. Alles wird programmatisch gemalt — keine
 * Bild-Assets, damit die KI Inhalte als reine DATEN erschaffen kann.
 *
 * Licht fällt überall von rechts oben ein: rechte Flächen sind warm und hell,
 * linke kühl und dunkel, Schatten liegen links unten. Wer neue Formen malt,
 * hält sich daran — sonst wirkt das Bild zusammengewürfelt.
 */
object PaintKit {

    const val WEISS = 0xFFF5F1E6.toInt()
    const val GOLD = 0xFFE0A73C.toInt()
    const val TINTE = 0xFF20140C.toInt()
    private const val SCHATTEN = 0xFF080510.toInt()

    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WEISS
        textAlign = Paint.Align.CENTER
    }

    // Paint-Caches: Die Maler fordern pro Frame hunderte Paints an — ohne
    // Cache wären das ebenso viele Allokationen. WICHTIG: Zurückgegebene
    // Paints dürfen von Aufrufern NICHT verändert werden (geteilte Instanzen);
    // veränderlich ist nur [text]. Zeichnen läuft ausschließlich auf dem
    // UI-Thread, darum reichen einfache HashMaps.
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

    /** Hellt (factor > 1) oder dunkelt (factor < 1) eine Farbe kanalweise ab. */
    fun shade(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /**
     * Hellt additiv auf (Lichtkanten, Glanzpunkte) — wirkt im Gegensatz zu
     * [shade] auch bei sehr dunklen Farben. (Muster aus Kap-Krakenzahn.)
     */
    fun lighten(color: Int, amount: Int = 40): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) + amount).coerceIn(0, 255),
        (Color.green(color) + amount).coerceIn(0, 255),
        (Color.blue(color) + amount).coerceIn(0, 255),
    )

    /** Zur Lichtseite hin: heller/dunkler mit Faktor und zusätzlich wärmer. */
    fun warm(color: Int, factor: Float, waerme: Int = 10): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * factor + waerme).toInt().coerceIn(0, 255),
        (Color.green(color) * factor + waerme * 0.45f).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor - waerme * 0.3f).toInt().coerceIn(0, 255),
    )

    /** Zur Schattenseite hin: dunkler mit Faktor und zusätzlich kühler. */
    fun kalt(color: Int, factor: Float, kuehle: Int = 14): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * factor - kuehle * 0.4f).toInt().coerceIn(0, 255),
        (Color.green(color) * factor - kuehle * 0.1f).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor + kuehle).toInt().coerceIn(0, 255),
    )

    /** Mischt zwei Farben samt Alpha; [t] = 0 ergibt [a], 1 ergibt [b]. */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun kanal(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return Color.argb(
            kanal(Color.alpha(a), Color.alpha(b)), kanal(Color.red(a), Color.red(b)),
            kanal(Color.green(a), Color.green(b)), kanal(Color.blue(a), Color.blue(b)),
        )
    }

    private data class Verlauf(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val a: Int, val b: Int)

    private val verlaufCache = HashMap<Verlauf, Paint>()

    /**
     * Linearer Farbverlauf, gecacht. Nur mit ORTSFESTEN Koordinaten benutzen
     * (lokal um den Ursprung, nicht in Weltkoordinaten) — sonst wächst der
     * Cache mit jeder Position. Die Obergrenze ist nur ein Notnagel.
     */
    fun verlauf(x0: Float, y0: Float, x1: Float, y1: Float, a: Int, b: Int): Paint {
        if (verlaufCache.size > 1500) verlaufCache.clear()
        return verlaufCache.getOrPut(Verlauf(x0, y0, x1, y1, a, b)) {
            Paint(fill).apply { shader = LinearGradient(x0, y0, x1, y1, a, b, Shader.TileMode.CLAMP) }
        }
    }

    // Weiche Flecken: EIN Einheitskreis-Verlauf je Farbe, per Canvas skaliert.
    private val fleckCache = HashMap<Int, Paint>()
    private val scheinCache = HashMap<Int, Paint>()

    private fun fleckPaint(rgb: Int): Paint = Paint(fill).apply {
        // Annäherung an eine Glockenkurve — harte Ränder gibt es nirgends.
        shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(rgb, withAlpha(rgb, 184), withAlpha(rgb, 71), withAlpha(rgb, 0)),
            floatArrayOf(0f, 0.34f, 0.66f, 1f), Shader.TileMode.CLAMP,
        )
    }

    private fun einheitskreis(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, paint: Paint, alpha: Int) {
        if (alpha <= 0) return
        paint.alpha = alpha.coerceAtMost(255)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(rx, ry)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }

    /** Weicher, zum Rand auslaufender Fleck (Schatten, Nebel). Alpha kommt aus [color]. */
    fun fleck(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) {
        val rgb = withAlpha(color, 255)
        einheitskreis(canvas, cx, cy, rx, ry, fleckCache.getOrPut(rgb) { fleckPaint(rgb) }, Color.alpha(color))
    }

    /** Wie [fleck], aber als Licht: hellt den Untergrund auf, statt ihn zu verdecken. */
    fun schein(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) {
        val rgb = withAlpha(color, 255)
        val paint = scheinCache.getOrPut(rgb) {
            fleckPaint(rgb).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        }
        einheitskreis(canvas, cx, cy, rx, ry, paint, Color.alpha(color))
    }

    /** Vertikaler Farbverlauf über ein Rechteck (Hintergrund). */
    fun verticalGradient(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        colorTop: Int, colorBottom: Int,
    ) {
        val p = Paint()
        p.shader = LinearGradient(0f, top, 0f, bottom, colorTop, colorBottom, Shader.TileMode.CLAMP)
        canvas.drawRect(left, top, right, bottom, p)
    }

    /** Iso-Raute um einen Mittelpunkt. */
    fun diamond(cx: Float, cy: Float, halfW: Float, halfH: Float): Path = Path().apply {
        moveTo(cx, cy - halfH)
        lineTo(cx + halfW, cy)
        lineTo(cx, cy + halfH)
        lineTo(cx - halfW, cy)
        close()
    }

    /** Geschlossenes Vieleck aus x/y-Paaren. */
    fun poly(vararg xy: Float): Path = Path().apply {
        moveTo(xy[0], xy[1])
        for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
        close()
    }

    /**
     * Ein Iso-Quader, der auf einer Kachelmitte steht: Deckel-Raute plus
     * linke und rechte Seitenfläche, jede mit Verlauf. Grundbaustein fast
     * aller Requisiten.
     */
    fun cube(
        canvas: Canvas, cx: Float, baseY: Float,
        halfW: Float, halfH: Float, height: Float, color: Int,
    ) {
        val topY = baseY - height
        val unten = baseY + halfH
        canvas.drawPath(
            poly(cx - halfW, topY, cx, topY + halfH, cx, unten, cx - halfW, baseY),
            verlauf(0f, topY, 0f, unten, kalt(color, 0.76f), kalt(color, 0.50f)),
        )
        canvas.drawPath(
            poly(cx + halfW, topY, cx, topY + halfH, cx, unten, cx + halfW, baseY),
            verlauf(0f, topY, 0f, unten, warm(color, 1.02f), warm(color, 0.72f, 4)),
        )
        canvas.drawPath(
            diamond(cx, topY, halfW, halfH),
            verlauf(cx - halfW, 0f, cx + halfW, 0f, warm(color, 1.10f), warm(color, 1.34f, 16)),
        )
        // Lichtkante an den vorderen Deckelkanten
        val kante = line(withAlpha(warm(color, 1.7f, 30), 150), halfH * 0.07f)
        canvas.drawLine(cx - halfW, topY, cx, topY + halfH, kante)
        canvas.drawLine(cx, topY + halfH, cx + halfW, topY, kante)
    }

    /** Dezente Außenkanten um einen Iso-Quader — dieselbe Geometrie wie [cube]. */
    fun cubeEdges(
        canvas: Canvas, cx: Float, baseY: Float,
        halfW: Float, halfH: Float, height: Float, color: Int, width: Float,
    ) {
        val topY = baseY - height
        val edge = line(withAlpha(kalt(color, 0.28f), 150), width * 0.6f)
        canvas.drawLine(cx - halfW, topY, cx - halfW, baseY, edge)
        canvas.drawLine(cx + halfW, topY, cx + halfW, baseY, edge)
        canvas.drawLine(cx - halfW, baseY, cx, baseY + halfH, edge)
        canvas.drawLine(cx, baseY + halfH, cx + halfW, baseY, edge)
    }

    /**
     * Zeichnet in die linke Seitenfläche eines Quaders: x läuft 0..[halfW]
     * nach vorn, y von 0 (Boden) nach oben ins Negative. Nur geschert, nicht
     * skaliert — Strichbreiten bleiben erhalten.
     */
    inline fun linkeSeite(canvas: Canvas, cx: Float, baseY: Float, halfW: Float, halfH: Float, malen: () -> Unit) {
        canvas.save()
        canvas.translate(cx - halfW, baseY)
        canvas.skew(0f, halfH / halfW)
        malen()
        canvas.restore()
    }

    /** Wie [linkeSeite] für die rechte Fläche: x läuft 0..[halfW] von der Vorderkante nach hinten. */
    inline fun rechteSeite(canvas: Canvas, cx: Float, baseY: Float, halfW: Float, halfH: Float, malen: () -> Unit) {
        canvas.save()
        canvas.translate(cx, baseY + halfH)
        canvas.skew(0f, -halfH / halfW)
        malen()
        canvas.restore()
    }

    /**
     * Zeichnet in eine waagerechte Iso-Fläche: (0,0) ist die hintere Ecke,
     * (1,0) die rechte, (0,1) die linke. [halfW]/[halfH] sind die halben
     * Rautenmaße, [topY] die Höhe der Rautenmitte.
     */
    inline fun flaeche(canvas: Canvas, cx: Float, topY: Float, halfW: Float, halfH: Float, malen: () -> Unit) {
        canvas.save()
        canvas.concat(isoMatrix(cx, topY - halfH, halfW, halfH))
        malen()
        canvas.restore()
    }

    /** Abbildung Kachelkoordinaten → Iso-Fläche mit Ursprung ([x0], [y0]). */
    fun isoMatrix(x0: Float, y0: Float, halfW: Float, halfH: Float): Matrix = Matrix().apply {
        setValues(floatArrayOf(halfW, -halfW, x0, halfH, halfH, y0, 0f, 0f, 1f))
    }

    /** Stehender Zylinder (Fass, Kessel, Brunnen). */
    fun cylinder(
        canvas: Canvas, cx: Float, baseY: Float,
        radius: Float, height: Float, color: Int,
    ) {
        val topY = baseY - height
        val oval = radius * 0.5f
        mantel(canvas, cx, topY, baseY, radius, radius, color)
        canvas.drawOval(
            RectF(cx - radius, topY - oval, cx + radius, topY + oval),
            verlauf(cx - radius, 0f, cx + radius, 0f, warm(color, 1.05f), warm(color, 1.35f, 18)),
        )
    }

    /** Nur die runde Außenwand, oben [rOben], unten [rUnten] breit — mit weichem Glanz rechts. */
    fun mantel(canvas: Canvas, cx: Float, topY: Float, baseY: Float, rOben: Float, rUnten: Float, color: Int) {
        val r = maxOf(rOben, rUnten)
        val form = Path().apply {
            moveTo(cx - rOben, topY)
            lineTo(cx - rUnten, baseY)
            quadTo(cx - rUnten * 0.9f, baseY + rUnten * 0.5f, cx, baseY + rUnten * 0.5f)
            quadTo(cx + rUnten * 0.9f, baseY + rUnten * 0.5f, cx + rUnten, baseY)
            lineTo(cx + rOben, topY)
            close()
        }
        canvas.drawPath(form, verlauf(cx - r, 0f, cx + r * 0.45f, 0f, kalt(color, 0.48f), warm(color, 1.20f, 16)))
        canvas.drawPath(form, verlauf(cx + r * 0.45f, 0f, cx + r, 0f, withAlpha(color, 0), kalt(withAlpha(color, 190), 0.55f, 4)))
    }

    /**
     * Weicher Bodenschatten: ein dunkler Kontaktfleck direkt unter dem Ding und
     * ein größerer, der vom Licht weg fällt ([dx]/[dy] in Anteilen von [halfW]).
     */
    fun dropShadow(canvas: Canvas, cx: Float, cy: Float, halfW: Float, dx: Float = -0.45f, dy: Float = 0.2f) {
        fleck(canvas, cx + halfW * dx, cy + halfW * dy, halfW * 1.75f, halfW * 0.78f, withAlpha(SCHATTEN, 120))
        fleck(canvas, cx, cy, halfW * 1.25f, halfW * 0.56f, withAlpha(SCHATTEN, 165))
    }

    fun roundedRect(l: Float, t: Float, r: Float, b: Float, radius: Float): Path =
        Path().apply { addRoundRect(RectF(l, t, r, b), radius, radius, Path.Direction.CW) }
}
