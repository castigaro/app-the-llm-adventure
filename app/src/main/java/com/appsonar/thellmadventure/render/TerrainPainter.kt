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
 * Malt das Gelände einer ganzen Parzelle auf einmal statt Kachel für Kachel:
 * eine durchgehende Wiese mit weichen Farbwechseln, darauf Wege, Sand, Erde
 * und Wasser als zusammenhängende Flächen mit runden Rändern ([Umriss]),
 * obenauf Halme, Blumen und Steine. Alles Zufällige folgt aus der
 * Kachelkoordinate — das Bild steht still, und Nachbar-Parzellen passen
 * nahtlos aneinander.
 */
object TerrainPainter {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private val WIESE = intArrayOf(0xFF3E7A3E.toInt(), 0xFF7CA84A.toInt())
    private val BLUETEN = intArrayOf(0xFFF0B64C.toInt(), 0xFFE88AA4.toInt(), 0xFFF6EED0.toInt(), 0xFF8CCBEA.toInt())

    /** Eine Flächenschicht: Farbe und Einzug des Rands in Kacheln (negativ = nach außen). */
    private class Schicht(val farbe: Int, val einzug: Float)

    private fun schichten(t: Terrain): List<Schicht> = when (t) {
        Terrain.WEG -> listOf(Schicht(0xFF7D6A3C.toInt(), -0.12f), Schicht(0xFFC29C62.toInt(), -0.03f), Schicht(0xFFD3B074.toInt(), 0.14f))
        Terrain.SAND -> listOf(Schicht(0xFFAF9A60.toInt(), -0.13f), Schicht(0xFFE6D19C.toInt(), -0.03f), Schicht(0xFFF0DFB0.toInt(), 0.16f))
        Terrain.ERDE -> listOf(Schicht(0xFF56422A.toInt(), -0.12f), Schicht(0xFF855A38.toInt(), -0.03f), Schicht(0xFF95663F.toInt(), 0.15f))
        Terrain.WASSER -> listOf(
            Schicht(0xFF8F8250.toInt(), -0.20f), Schicht(0xFFDCCB98.toInt(), -0.14f), Schicht(0xFF7FC4C4.toInt(), -0.03f),
            Schicht(0xFFD2ECEA.toInt(), 0.02f), Schicht(0xFF45A0B2.toInt(), 0.07f), Schicht(0xFF3486A6.toInt(), 0.20f), Schicht(0xFF2A7098.toInt(), 0.36f),
        )
        Terrain.FELS -> listOf(Schicht(0xFF4E5A48.toInt(), -0.10f), Schicht(0xFF7A7C78.toInt(), 0.02f), Schicht(0xFF898A84.toInt(), 0.18f))
        Terrain.GRAS, Terrain.BLUMEN -> emptyList()
    }

    /** Von unten nach oben: Wasser schneidet in Sand, Wege laufen über Erde. */
    private val REIHENFOLGE = listOf(Terrain.ERDE, Terrain.SAND, Terrain.WASSER, Terrain.WEG, Terrain.FELS)

    private fun floorMod(a: Int, n: Int): Int = ((a % n) + n) % n

    /** Deterministischer, positiver Streuwert je Kachel (öffentlich für Tests). */
    fun hash(tx: Int, ty: Int): Int {
        var h = tx * 73856093 xor ty * 19349663
        h = h xor (h shr 13)
        h *= 0x5bd1e995
        h = h xor (h ushr 15)
        return h and 0x7FFFFFFF
    }

    /** Fester Wert in 0..1 aus Kachel und [salz]. */
    private fun z(tx: Int, ty: Int, salz: Int): Float = (hash(tx * 5 + salz * 31, ty * 3 - salz * 17) % 1000) / 1000f

    /**
     * Gesamtes unbewegtes Gelände einer Parzelle, gezeichnet in
     * Weltkoordinaten. [gelaende] liefert null für Nebel — dort läuft das
     * Gelände einfach weiter, der Nebel deckt es zu.
     */
    fun drawParcel(canvas: Canvas, parcel: Parcel, gelaende: (Int, Int) -> Terrain?) {
        val g = Limits.PARZELLE
        val ox = parcel.originTx()
        val oy = parcel.originTy()
        fun klemm(v: Int, o: Int) = v.coerceIn(o, o + g - 1)
        fun art(x: Int, y: Int): Terrain = gelaende(x, y) ?: gelaende(klemm(x, ox), klemm(y, oy)) ?: Terrain.GRAS

        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f)) // ab hier: 1 = eine Kachel
        // Einen Hauch über den Rand malen, damit zwischen Parzellen keine Fuge bleibt.
        val l = ox - UEBERSTAND; val t = oy - UEBERSTAND
        val r = ox + g + UEBERSTAND; val b = oy + g + UEBERSTAND
        canvas.clipPath(PaintKit.poly(l, t, r, t, r, b, l, b))
        canvas.drawRect(l, t, r, b, wiesenPaint)
        for (terrain in REIHENFOLGE) {
            // Zwei Kacheln Rand mitnehmen: Ufer zum Nachbarn entstehen dann auf beiden Seiten gleich.
            val ringe = Umriss.finden(ox - 2, oy - 2, ox + g + 2, oy + g + 2) { x, y -> art(x, y) == terrain }
            if (ringe.isEmpty()) continue
            for (schicht in schichten(terrain)) {
                val p = Path()
                ringe.forEach { ring -> Umriss.kurve(ring, schicht.einzug, 0.055f, p::moveTo, p::quadTo); p.close() }
                canvas.drawPath(p, PaintKit.solid(schicht.farbe))
            }
        }
        canvas.restore()

        kleinkram(canvas, ox, oy, g, ::art)
    }

    private const val UEBERSTAND = 0.02f

    /**
     * Wiese als winzige, wiederholte Farbkarte. Ihr Muster hat zwei Maßstäbe —
     * große Flecken und feine Unruhe — und schließt an den Rändern an.
     */
    private val wiesenPaint: Paint by lazy {
        val n = 64
        val px = IntArray(n * n) { i ->
            val x = (i % n).toFloat() / n
            val y = (i / n).toFloat() / n
            val wert = rauschen(x, y, 4, 1) * 0.55f + rauschen(x, y, 10, 2) * 0.28f + rauschen(x, y, 26, 3) * 0.17f
            PaintKit.mix(WIESE[0], WIESE[1], ((wert - 0.5f) * 1.35f + 0.5f).coerceIn(0f, 1f))
        }
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            isFilterBitmap = true
            shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                setLocalMatrix(Matrix().apply { setScale(WIESE_KACHELN / n, WIESE_KACHELN / n) })
            }
        }
    }

    /** So viele Kacheln, bis sich das Wiesenmuster wiederholt. */
    private const val WIESE_KACHELN = 14f

    /** Weiches, periodisches Rauschen in 0..1 mit [felder] Stützpunkten je Kante. */
    private fun rauschen(x: Float, y: Float, felder: Int, salz: Int): Float {
        val fx = x * felder
        val fy = y * felder
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        fun w(i: Int, j: Int) = z(floorMod(i, felder), floorMod(j, felder), salz + 40)
        fun weich(v: Float) = v * v * (3f - 2f * v)
        val u = weich(fx - x0)
        val v = weich(fy - y0)
        return (w(x0, y0) * (1 - u) + w(x0 + 1, y0) * u) * (1 - v) + (w(x0, y0 + 1) * (1 - u) + w(x0 + 1, y0 + 1) * u) * v
    }

    /** Halme, Blumen, Kiesel, Schilf und Felsen — gleichartige Striche gesammelt, das spart Zeichenbefehle. */
    private fun kleinkram(canvas: Canvas, ox: Int, oy: Int, g: Int, art: (Int, Int) -> Terrain) {
        val halme = Array(3) { ArrayList<Float>() }
        val stiele = ArrayList<Float>()
        val blueten = Array(BLUETEN.size) { ArrayList<Float>() }
        val mitten = ArrayList<Float>()
        val kiesSchatten = ArrayList<Float>()
        val kies = Array(2) { ArrayList<Float>() }

        for (ty in oy until oy + g) for (tx in ox until ox + g) {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            fun px(k: Int, spanne: Float) = cx + (z(tx, ty, k) - 0.5f) * TW * spanne
            fun py(k: Int, spanne: Float) = cy + (z(tx, ty, k + 50) - 0.5f) * TH * spanne
            when (val t = art(tx, ty)) {
                Terrain.GRAS, Terrain.BLUMEN -> {
                    val bueschel = 2 + hash(tx, ty) % 3
                    for (k in 0 until bueschel) {
                        val x = px(k, 0.8f); val y = py(k, 0.8f)
                        val s = 0.8f + z(tx, ty, k + 9) * 0.5f
                        halme[0].addAll(listOf(x - 1.5f, y, x - 4.5f * s, y - 7f * s))
                        halme[1].addAll(listOf(x, y, x + 0.8f, y - 10.5f * s))
                        halme[2].addAll(listOf(x + 1.5f, y, x + 4.8f * s, y - 7.5f * s))
                    }
                    val blumen = if (t == Terrain.BLUMEN) 7 else if (hash(tx + 3, ty) % 8 == 0) 2 else 0
                    for (k in 0 until blumen) {
                        val x = px(k + 20, 0.82f); val y = py(k + 20, 0.8f)
                        val f = hash(tx * 3 + k, ty) % BLUETEN.size
                        stiele.addAll(listOf(x, y, x, y - 7f))
                        for (a in 0..4) {
                            blueten[f].add(x + sin(a * 1.257f) * 2.5f)
                            blueten[f].add(y - 8f + sin(a * 1.257f + 1.571f) * 1.9f)
                        }
                        mitten.add(x); mitten.add(y - 8f)
                    }
                }
                Terrain.WEG, Terrain.ERDE, Terrain.SAND -> for (k in 0 until 3 + hash(tx, ty + 1) % 3) {
                    val x = px(k, 0.62f); val y = py(k, 0.56f)
                    kiesSchatten.add(x - 0.8f); kiesSchatten.add(y + 1f)
                    kies[k % 2].add(x); kies[k % 2].add(y)
                }
                Terrain.FELS -> {
                    val s = 0.72f + z(tx, ty, 4) * 0.5f
                    PaintKit.dropShadow(canvas, cx, cy, TW * 0.26f * s)
                    PropPainter.brocken(canvas, px(1, 0.12f), py(1, 0.12f) + 4f, s, 0xFF858880.toInt(), moos = hash(tx, ty + 9) % 3 == 0)
                    if (hash(tx + 1, ty) % 2 == 0) PropPainter.brocken(canvas, cx + 30f, cy + 9f, 0.34f, 0xFF7C8078.toInt(), moos = false)
                }
                Terrain.WASSER -> {
                    // Schilf, wo das Ufer hinter dem Wasser liegt
                    if (!art(tx, ty - 1).wieWasser() && hash(tx * 7, ty) % 3 == 0) {
                        for (k in 0..4) {
                            val x = IsoMath.worldX(tx + 0.25f + k * 0.11f, ty + 0.14f); val y = IsoMath.worldY(tx + 0.25f + k * 0.11f, ty + 0.14f)
                            stiele.addAll(listOf(x, y, x + (k - 2) * 1.6f, y - 15f - (k * 7 % 3) * 4f))
                        }
                    }
                    if (hash(tx, ty * 5) % 6 == 0) seerose(canvas, px(3, 0.3f), py(3, 0.3f))
                }
            }
        }

        fun linien(f: ArrayList<Float>, farbe: Int, breite: Float) { if (f.isNotEmpty()) canvas.drawLines(f.toFloatArray(), PaintKit.line(farbe, breite)) }
        fun punkte(f: ArrayList<Float>, farbe: Int, breite: Float) { if (f.isNotEmpty()) canvas.drawPoints(f.toFloatArray(), PaintKit.line(farbe, breite)) }
        linien(halme[0], 0xFF3F7A3C.toInt(), 1.7f)
        linien(halme[2], 0xFF64A04A.toInt(), 1.7f)
        linien(halme[1], 0xFF93C260.toInt(), 1.7f)
        linien(stiele, 0xFF4B8A44.toInt(), 1.5f)
        blueten.forEachIndexed { i, f -> punkte(f, BLUETEN[i], 3.4f) }
        punkte(mitten, 0xFFFFF0B0.toInt(), 2.6f)
        punkte(kiesSchatten, 0x46301C10, 5f)
        punkte(kies[0], 0xFFD8C6A0.toInt(), 4.2f)
        punkte(kies[1], 0xFFAE9A78.toInt(), 3.6f)
    }

    private fun Terrain.wieWasser() = this == Terrain.WASSER

    private fun seerose(canvas: Canvas, x: Float, y: Float) {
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
