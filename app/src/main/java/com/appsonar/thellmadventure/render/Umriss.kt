package com.appsonar.thellmadventure.render

/**
 * Umrisse zusammenhängender Kachelflächen (See, Weg, Sandbank) — reine
 * Rechnung ohne Android, damit sie als schneller JVM-Test prüfbar bleibt.
 *
 * Statt jede Kachel einzeln zu malen, läuft [finden] einmal außen herum. So
 * entstehen Ufer und Wegränder ohne Zacken und ohne Fugen zwischen Kacheln.
 */
object Umriss {

    /**
     * Ein geschlossener Umlauf in Einheitsschritten über das Kachelgitter, die
     * Fläche liegt in Laufrichtung rechts (y zeigt nach unten). [x]/[y] sind
     * die Gitterpunkte, [dx]/[dy] die Richtung des Schritts, der dort beginnt.
     */
    class Ring(val x: IntArray, val y: IntArray, val dx: IntArray, val dy: IntArray) {
        val size get() = x.size
    }

    /** Alle Umläufe (außen und um Löcher) der Kacheln im Rechteck, für die [drin] gilt. */
    fun finden(x0: Int, y0: Int, x1: Int, y1: Int, drin: (Int, Int) -> Boolean): List<Ring> {
        val w = x1 - x0
        fun da(x: Int, y: Int) = x in x0 until x1 && y in y0 until y1 && drin(x, y)

        // Offene Schritte je Startpunkt: Bit 0..3 = Ost, Süd, West, Nord.
        val offen = IntArray((w + 1) * (y1 - y0 + 1))
        fun idx(x: Int, y: Int) = (y - y0) * (w + 1) + (x - x0)
        for (ty in y0 until y1) for (tx in x0 until x1) {
            if (!da(tx, ty)) continue
            if (!da(tx, ty - 1)) offen[idx(tx, ty)] = offen[idx(tx, ty)] or 1
            if (!da(tx + 1, ty)) offen[idx(tx + 1, ty)] = offen[idx(tx + 1, ty)] or 2
            if (!da(tx, ty + 1)) offen[idx(tx + 1, ty + 1)] = offen[idx(tx + 1, ty + 1)] or 4
            if (!da(tx - 1, ty)) offen[idx(tx, ty + 1)] = offen[idx(tx, ty + 1)] or 8
        }

        val ringe = ArrayList<Ring>()
        for (start in offen.indices) {
            while (offen[start] != 0) {
                val xs = ArrayList<Int>()
                val ys = ArrayList<Int>()
                val rs = ArrayList<Int>()
                var x = x0 + start % (w + 1)
                var y = y0 + start / (w + 1)
                val erste = Integer.numberOfTrailingZeros(offen[start])
                var richtung = erste
                while (true) {
                    val i = idx(x, y)
                    offen[i] = offen[i] and (1 shl richtung).inv()
                    xs.add(x); ys.add(y); rs.add(richtung)
                    x += DX[richtung]
                    y += DY[richtung]
                    // An Ecken, wo sich zwei Flächen nur berühren: rechts abbiegen,
                    // dann bleiben beide getrennt. Der erste Schritt schließt den Ring.
                    val daheim = idx(x, y) == start
                    val weiter = offen[idx(x, y)] or (if (daheim) 1 shl erste else 0)
                    richtung = ABBIEGEN.map { (richtung + it) % 4 }.first { weiter and (1 shl it) != 0 }
                    if (daheim && richtung == erste) break
                }
                ringe.add(Ring(xs.toIntArray(), ys.toIntArray(), rs.map { DX[it] }.toIntArray(), rs.map { DY[it] }.toIntArray()))
            }
        }
        return ringe
    }

    /** Reihenfolge beim Weiterlaufen: rechts, geradeaus, links. */
    private val ABBIEGEN = intArrayOf(1, 0, 3)
    private val DX = intArrayOf(1, 0, -1, 0)
    private val DY = intArrayOf(0, 1, 0, -1)

    /**
     * Gibt einen Ring als weiche Kurve aus: [start] einmal, dann je Gitterpunkt
     * ein Bogen mit Stützpunkt. [einzug] rückt den Rand nach innen (negativ:
     * nach außen), [unruhe] verwackelt ihn fest je Gitterpunkt — Nachbar-
     * Parzellen treffen sich dadurch exakt.
     */
    fun kurve(
        ring: Ring, einzug: Float, unruhe: Float,
        start: (Float, Float) -> Unit,
        bogen: (Float, Float, Float, Float) -> Unit,
    ) {
        val n = ring.size
        fun mitteX(i: Int) = ring.x[i] + ring.dx[i] * 0.5f - ring.dy[i] * einzug
        fun mitteY(i: Int) = ring.y[i] + ring.dy[i] * 0.5f + ring.dx[i] * einzug
        start(mitteX(0), mitteY(0))
        for (k in 1..n) {
            val i = k % n
            val v = (i + n - 1) % n
            val ecke = ring.dx[i] != ring.dx[v] || ring.dy[i] != ring.dy[v]
            val nx = -(ring.dy[i] + if (ecke) ring.dy[v] else 0)
            val ny = ring.dx[i] + if (ecke) ring.dx[v] else 0
            bogen(
                ring.x[i] + nx * einzug + streu(ring.x[i], ring.y[i], 1) * unruhe,
                ring.y[i] + ny * einzug + streu(ring.x[i], ring.y[i], 2) * unruhe,
                mitteX(i), mitteY(i),
            )
        }
    }

    /** Fester Zufallswert in -1..1 je Gitterpunkt. */
    fun streu(x: Int, y: Int, salz: Int): Float =
        (TerrainPainter.hash(x * 3 + salz * 101, y * 7 - salz * 57) % 2001) / 1000f - 1f
}
