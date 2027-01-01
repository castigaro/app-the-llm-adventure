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
 * Was sich auf der Karte nur mit dem Aufdecken neuer Parzellen ändert:
 * Wasserkacheln, Nebelschwaden und die Stellen, an denen es weitergeht. Wird
 * einmal je Kartenstand gesammelt, damit nicht jedes Bild alle Kacheln absucht.
 */
class Kartenschmuck(map: OutdoorMap) {

    val wasser = ArrayList<Pair<Int, Int>>()

    /** Je Schwade: x, y, Radius, Deckkraft, Phase. */
    val nebel: FloatArray

    /** Begehbare Randkacheln, hinter denen die Welt noch fehlt (Mitte x/y). */
    val grenze: FloatArray

    init {
        val b = map.bounds()
        val n = ArrayList<Float>()
        val g = ArrayList<Float>()
        for (ty in b[1] - RINGE until b[3] + RINGE) for (tx in b[0] - RINGE until b[2] + RINGE) {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            if (map.parcelForTile(tx, ty) != null) {
                if (map.terrainAt(tx, ty) == Terrain.WASSER) wasser.add(tx to ty)
                if (map.frontierAt(tx, ty) != null) { g.add(cx); g.add(cy) }
                continue
            }
            val abstand = landAbstand(map, tx, ty) ?: continue
            val z = (TerrainPainter.hash(tx, ty) % 1000) / 1000f
            val phase = z * 6.28f
            when (abstand) {
                1 -> {
                    n.addAll(listOf(cx, cy, IsoMath.TILE_W * (0.74f + z * 0.20f), 225f, phase))
                    // Die Landkante selbst zudecken: eine Schwade halb über die Nachbarkachel
                    for ((dx, dy) in NACHBARN) if (map.parcelForTile(tx + dx, ty + dy) != null) {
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
        nebel = n.toFloatArray()
        grenze = g.toFloatArray()
    }

    /** Kachelabstand zum nächsten aufgedeckten Land (1..[RINGE]), sonst null. */
    private fun landAbstand(map: OutdoorMap, tx: Int, ty: Int): Int? {
        for (d in 1..RINGE) for (dy in -d..d) for (dx in -d..d) {
            if (max(abs(dx), abs(dy)) != d || abs(dx) + abs(dy) > d + 1) continue
            if (map.parcelForTile(tx + dx, ty + dy) != null) return d
        }
        return null
    }

    private companion object {
        const val RINGE = 3
        val NACHBARN = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    }
}

/**
 * Malt die Außenkarte in Weltkoordinaten: Gelände (Detail im
 * [TerrainPainter]), Nebel, hinter dem die Welt erst entsteht, und Gebäude
 * als Iso-Körper. Draußen gibt es keine Wände — die Karte läuft in den Nebel
 * aus.
 *
 * Die Canvas ist beim Aufruf bereits kamera-transformiert (IsoView). Gelände
 * und Gebäude werden je einmal in ein [Picture] aufgenommen; animiert bleiben
 * Wasser, Nebel und die Funken an der Grenze zum Unbekannten.
 */
object MapRenderer {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private const val DACH = 0xFF9A4E3C.toInt()
    private const val NEBEL = 0xFFC6C2E4.toInt()

    /** Statisches Gelände EINER Parzelle — für die Picture-Aufnahme der IsoView. */
    fun drawParcelStatic(canvas: Canvas, map: OutdoorMap, parcel: Parcel) =
        TerrainPainter.drawParcel(canvas, parcel, map::terrainAt)

    private val wellen = arrayOf(Path(), Path())

    /** Wandernde Wellenkämme im Sichtbereich; true, wenn Wasser sichtbar ist. */
    fun drawWasserGlanz(canvas: Canvas, schmuck: Kartenschmuck, range: IntArray, timeMs: Long): Boolean {
        wellen.forEach { it.rewind() }
        var sichtbar = false
        for ((tx, ty) in schmuck.wasser) {
            if (tx < range[0] || tx >= range[2] || ty < range[1] || ty >= range[3]) continue
            sichtbar = true
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            val h = TerrainPainter.hash(tx, ty)
            for (i in 0..1) {
                val t = timeMs / 1100f + h % 7 + i * 2.1f
                val y = cy + sin(t) * TH * 0.09f + (i - 0.5f) * TH * 0.32f
                val x = cx + sin(t * 0.6f) * TW * 0.05f + (i - 0.5f) * TW * 0.14f
                val halb = TW * (0.13f + 0.05f * sin(t * 1.3f))
                wellen[(h + i) % 2].apply {
                    moveTo(x - halb, y)
                    quadTo(x - halb * 0.5f, y - 3.6f, x, y)
                    quadTo(x + halb * 0.5f, y + 3.6f, x + halb, y)
                }
            }
        }
        if (sichtbar) {
            canvas.drawPath(wellen[0], PaintKit.line(0x6EE4F8FF, 1.9f))
            canvas.drawPath(wellen[1], PaintKit.line(0x3CE4F8FF, 2.6f))
        }
        return sichtbar
    }

    /** Leuchten und Funken dort, wo ein Schritt in den Nebel neues Land aufdeckt. */
    fun drawGrenze(canvas: Canvas, schmuck: Kartenschmuck, sicht: FloatArray, timeMs: Long, bewegt: Boolean): Boolean {
        var sichtbar = false
        for (i in schmuck.grenze.indices step 2) {
            val x = schmuck.grenze[i]
            val y = schmuck.grenze[i + 1]
            if (ausserhalb(sicht, x, y, TW)) continue
            sichtbar = true
            val puls = if (bewegt) sin(timeMs / 800f + i * 0.9f) else 0f
            PaintKit.fleck(canvas, x, y, TW * 0.52f, TH * 0.50f, PaintKit.withAlpha(0xFFCFC4FF.toInt(), (64 + 22 * puls).toInt()))
            if (bewegt && (i / 2) % 2 == 0) Teilchen.funken(canvas, x, y + 6f, TW * 0.16f, TH * 1.0f, 2, timeMs + i * 431L, 0xFFE2D8FF.toInt(), 3200f)
        }
        return sichtbar
    }

    /** Treibende Nebelbänke vor dem Unbekannten — NACH den Entities, sie hüllen alles am Rand ein. */
    fun drawFog(canvas: Canvas, schmuck: Kartenschmuck, sicht: FloatArray, timeMs: Long): Boolean {
        var sichtbar = false
        val n = schmuck.nebel
        for (i in n.indices step 5) {
            val r = n[i + 2]
            if (ausserhalb(sicht, n[i], n[i + 1], r)) continue
            sichtbar = true
            val x = n[i] + sin(timeMs / 5200f + n[i + 4]) * TW * 0.12f
            val y = n[i + 1] + sin(timeMs / 6900f + n[i + 4] * 1.7f) * TH * 0.10f
            PaintKit.fleck(canvas, x, y, r, r * 0.60f, PaintKit.withAlpha(NEBEL, n[i + 3].toInt()))
        }
        return sichtbar
    }

    private fun ausserhalb(sicht: FloatArray, x: Float, y: Float, r: Float) =
        x + r < sicht[0] || x - r > sicht[2] || y + r < sicht[1] || y - r > sicht[3]

    /** Wandhöhe eines Gebäudestils in Weltpixeln. */
    private fun wandHoehe(stil: BuildingStyle): Float = when (stil) {
        BuildingStyle.HUETTE -> TH * 1.2f
        BuildingStyle.HAUS -> TH * 1.6f
        BuildingStyle.TURM -> TH * 2.6f
        BuildingStyle.SCHEUNE -> TH * 1.4f
    }

    private fun dachHoehe(stil: BuildingStyle): Float = when (stil) {
        BuildingStyle.HUETTE -> TH * 0.7f
        BuildingStyle.HAUS -> TH * 0.9f
        BuildingStyle.TURM -> 0f
        BuildingStyle.SCHEUNE -> TH * 0.8f
    }

    /** Gesamthöhe (für Label-Position und Treffer-Test). */
    fun gesamtHoehe(stil: BuildingStyle): Float = wandHoehe(stil) + dachHoehe(stil)

    // ---- Gebäude ------------------------------------------------------------------

    private data class Bauart(val stil: BuildingStyle, val w: Int, val h: Int, val farbe: Int, val zu: Boolean, val neu: Boolean, val muster: Int)

    private val bauten = object : LinkedHashMap<Bauart, Picture>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Bauart, Picture>): Boolean = size > 32
    }

    private const val BILD = 700
    private const val MITTE_X = 350f
    private const val MITTE_Y = 330f

    /**
     * Ein Gebäude als Iso-Körper. Ursprung der Aufnahme ist die hintere Ecke
     * des Grundrisses; die Türseite (Süd) liegt vorn links im Schatten, die
     * Ostseite vorn rechts im Licht.
     */
    fun drawBuilding(canvas: Canvas, b: Building) {
        val art = Bauart(b.stil, b.w, b.h, b.colorSlot.coerceIn(0, SLOT_COLORS.size - 1), b.locked, b.targetRoomId == null, TerrainPainter.hash(b.tx, b.ty) % 3)
        val bild = bauten.getOrPut(art) {
            Picture().apply {
                val c = beginRecording(BILD, BILD)
                c.translate(MITTE_X, MITTE_Y)
                bauen(c, art)
                endRecording()
            }
        }
        canvas.save()
        canvas.translate(IsoMath.worldX(b.tx.toFloat(), b.ty.toFloat()) - MITTE_X, IsoMath.worldY(b.tx.toFloat(), b.ty.toFloat()) - MITTE_Y)
        canvas.drawPicture(bild)
        canvas.restore()
    }

    /** Warmes Licht aus Fenstern und Tür, als Schein über allem. */
    fun drawHausLicht(canvas: Canvas, b: Building, timeMs: Long) {
        val x = IsoMath.worldX(b.tx + FENSTER_U, (b.ty + b.h).toFloat())
        val y = IsoMath.worldY(b.tx + FENSTER_U, (b.ty + b.h).toFloat()) - wandHoehe(b.stil) * 0.6f
        val puls = 1f + 0.05f * sin(timeMs / 310f + b.tx)
        PaintKit.schein(canvas, x, y, TW * 0.46f * puls, TH * 0.80f * puls, 0x8CFFC05A.toInt())
        if (b.targetRoomId == null) {
            val (dx, dy) = b.doorTile()
            PaintKit.schein(canvas, IsoMath.tileCenterX(dx, dy), IsoMath.tileCenterY(dx, dy) - TH * 0.3f, TW * 0.5f, TH * 0.7f, 0x8C8C6EFF.toInt())
        }
    }

    private const val FENSTER_U = 0.52f

    private fun bauen(c: Canvas, art: Bauart) {
        val w = art.w.toFloat()
        val h = art.h.toFloat()
        val hoehe = wandHoehe(art.stil)
        val dach = dachHoehe(art.stil)
        val grund = SLOT_COLORS[art.farbe]
        val turm = art.stil == BuildingStyle.TURM

        val lx = IsoMath.worldX(0f, h); val ly = IsoMath.worldY(0f, h)
        val ux = IsoMath.worldX(w, h); val uy = IsoMath.worldY(w, h)
        val rx = IsoMath.worldX(w, 0f); val ry = IsoMath.worldY(w, 0f)

        // Schlagschatten nach links vorn, weich aus mehreren Lagen
        for (k in 0..6) {
            val weit = TW * (0.42f + k * 0.08f) * (hoehe / (TH * 1.5f)).coerceAtMost(1.5f)
            c.drawPath(
                PaintKit.poly(lx, ly, lx - weit, ly + weit * 0.16f, ux - weit, uy + weit * 0.20f, ux, uy),
                PaintKit.solid(0x15101428),
            )
        }
        // Sockelplatz und Türstufe
        val (tu, tv) = art.w / 2 + 0.5f to h + 0.5f
        c.drawPath(PaintKit.diamond(IsoMath.worldX(tu, tv), IsoMath.worldY(tu, tv), TW * 0.34f, TH * 0.34f), PaintKit.solid(0xFF8E8674.toInt()))
        c.drawPath(PaintKit.diamond(IsoMath.worldX(tu, tv), IsoMath.worldY(tu, tv) - 3f, TW * 0.33f, TH * 0.33f), PaintKit.solid(0xFFB4AC98.toInt()))

        // Südseite: x läuft von der linken zur vorderen Ecke
        c.save()
        c.translate(lx, ly)
        c.skew(0f, TH / TW)
        fassade(c, art, w * TW / 2f, hoehe, grund, licht = false)
        tuerUndFenster(c, art, hoehe, grund)
        c.restore()
        // Ostseite: x läuft von der vorderen zur rechten Ecke
        c.save()
        c.translate(ux, uy)
        c.skew(0f, -TH / TW)
        fassade(c, art, h * TW / 2f, hoehe, grund, licht = true)
        fenster(c, h * TW / 4f, -hoehe * 0.60f, 13f, hoehe * 0.15f, grund)
        c.restore()
        c.drawLine(ux, uy, ux, uy - hoehe, PaintKit.line(PaintKit.withAlpha(PaintKit.warm(grund, 1.5f, 18), 130), 2.2f))

        if (turm) zinnen(c, w, h, hoehe, grund) else satteldach(c, art, w, h, hoehe, dach, grund)
    }

    /** Wandfläche in lokalen Koordinaten: x 0..[breite], y 0 (Boden) bis -[hoehe]. */
    private fun fassade(c: Canvas, art: Bauart, breite: Float, hoehe: Float, grund: Int, licht: Boolean) {
        fun ton(f: Float) = if (licht) PaintKit.warm(grund, f * 1.12f, 10) else PaintKit.kalt(grund, f * 0.78f, 9)
        c.drawRect(0f, -hoehe, breite, 0f, PaintKit.verlauf(0f, -hoehe, 0f, 0f, ton(1.08f), ton(0.74f)))
        when (art.stil) {
            BuildingStyle.TURM -> {
                // Bruchstein
                val reihe = 11f
                var y = 0f
                var z = 0
                while (y < hoehe - 2f) {
                    var x = if (z % 2 == 0) 0f else -9f
                    var i = 0
                    while (x < breite) {
                        val b = 16f + (TerrainPainter.hash(i + z * 7, art.muster + z) % 5) * 2.2f
                        val l = maxOf(0f, x) + 0.9f
                        val r = minOf(breite, x + b) - 0.9f
                        if (r > l + 1f) c.drawRoundRect(l, -minOf(hoehe, y + reihe) + 0.9f, r, -y - 0.9f, 2f, 2f, PaintKit.solid(ton(0.80f + (TerrainPainter.hash(i * 3, z * 5) % 5) * 0.075f)))
                        x += b
                        i++
                    }
                    y += reihe
                    z++
                }
            }
            BuildingStyle.SCHEUNE -> {
                // Senkrechte Bretter mit Querriegel
                var x = 0f
                var i = 0
                while (x < breite) {
                    c.drawRect(x + 0.7f, -hoehe, minOf(breite, x + 11f) - 0.7f, 0f, PaintKit.solid(PaintKit.withAlpha(ton(0.82f + (i * 7 % 5) * 0.08f), 190)))
                    x += 11f
                    i++
                }
                c.drawRect(0f, -hoehe * 0.54f, breite, -hoehe * 0.48f, PaintKit.solid(ton(1.25f)))
            }
            BuildingStyle.HUETTE -> {
                // Liegende Stämme
                val n = 6
                for (k in 0 until n) {
                    val y1 = -hoehe * k / n
                    val y0 = -hoehe * (k + 1) / n
                    c.drawRect(0f, y0, breite, y1, PaintKit.verlauf(0f, y0, 0f, y1, ton(1.12f + (k % 2) * 0.06f), ton(0.60f)))
                }
            }
            BuildingStyle.HAUS -> {
                // Putz mit Fachwerk
                val putz = PaintKit.mix(0xFFEADFC6.toInt(), grund, 0.16f)
                c.drawRect(0f, -hoehe, breite, 0f, PaintKit.verlauf(0f, -hoehe, 0f, 0f, if (licht) PaintKit.warm(putz, 1.02f, 6) else PaintKit.kalt(putz, 0.74f, 10), if (licht) PaintKit.warm(putz, 0.84f, 4) else PaintKit.kalt(putz, 0.56f, 10)))
                val balken = PaintKit.line(if (licht) PaintKit.warm(grund, 0.62f, 4) else PaintKit.kalt(grund, 0.46f, 6), 5.5f)
                c.drawLine(2.7f, 0f, 2.7f, -hoehe, balken)
                c.drawLine(breite - 2.7f, 0f, breite - 2.7f, -hoehe, balken)
                c.drawLine(0f, -hoehe * 0.42f, breite, -hoehe * 0.42f, balken)
                c.drawLine(0f, -hoehe + 2.7f, breite, -hoehe + 2.7f, balken)
                c.drawLine(4f, -hoehe * 0.42f, breite * 0.24f, -4f, balken)
                c.drawLine(breite - 4f, -hoehe * 0.42f, breite * 0.76f, -4f, balken)
            }
        }
        // Steinsockel
        if (art.stil != BuildingStyle.TURM) {
            var x = 0f
            var i = 0
            while (x < breite) {
                c.drawRoundRect(x + 0.6f, -9f, minOf(breite, x + 15f) - 0.6f, 0f, 2f, 2f, PaintKit.solid(if (licht) PaintKit.warm(0xFF8E8778.toInt(), 0.95f + (i % 3) * 0.1f, 5) else PaintKit.kalt(0xFF8E8778.toInt(), 0.60f + (i % 3) * 0.07f, 8)))
                x += 15f
                i++
            }
        }
        // Schatten unter der Traufe
        c.drawRect(0f, -hoehe, breite, -hoehe * 0.84f, PaintKit.verlauf(0f, -hoehe, 0f, -hoehe * 0.84f, 0x78080510, 0x00080510))
    }

    private fun fenster(c: Canvas, x: Float, y: Float, halbB: Float, halbH: Float, grund: Int) {
        c.drawRect(x - halbB - 3f, y - halbH - 3f, x + halbB + 3f, y + halbH + 3f, PaintKit.solid(PaintKit.shade(grund, 0.42f)))
        c.drawRect(x - halbB, y - halbH, x + halbB, y + halbH, PaintKit.verlauf(0f, y - halbH, 0f, y + halbH, 0xFFFFC964.toInt(), 0xFFFFF0B8.toInt()))
        val sprosse = PaintKit.solid(PaintKit.shade(grund, 0.42f))
        c.drawRect(x - 1f, y - halbH, x + 1f, y + halbH, sprosse)
        c.drawRect(x - halbB, y - 1f, x + halbB, y + 1f, sprosse)
        c.drawRect(x - halbB - 5f, y + halbH + 2f, x + halbB + 5f, y + halbH + 5.5f, PaintKit.solid(PaintKit.warm(grund, 1.2f)))
    }

    private fun tuerUndFenster(c: Canvas, art: Bauart, hoehe: Float, grund: Int) {
        fenster(c, FENSTER_U * TW / 2f, -hoehe * 0.60f, 12f, minOf(hoehe * 0.15f, 15f), grund)
        val m = (art.w / 2 + 0.5f) * TW / 2f
        val tb = 17f
        val th = minOf(TH * 0.98f, hoehe * 0.74f)
        fun bogen(d: Float) = Path().apply {
            moveTo(m - tb - d, 0f)
            lineTo(m - tb - d, -th * 0.72f)
            quadTo(m - tb - d, -th - d, m, -th - d)
            quadTo(m + tb + d, -th - d, m + tb + d, -th * 0.72f)
            lineTo(m + tb + d, 0f)
            close()
        }
        c.drawPath(bogen(4.5f), PaintKit.solid(PaintKit.shade(0xFFA89E8A.toInt(), 0.72f)))
        when {
            art.zu || !art.neu -> {
                val holz = if (art.zu) 0xFF5A3A22.toInt() else 0xFF7A5030.toInt()
                c.drawPath(bogen(0f), PaintKit.solid(PaintKit.shade(holz, 0.6f)))
                c.save()
                c.clipPath(bogen(0f))
                for (k in 0..3) c.drawRect(m - tb + k * tb / 2f + 0.6f, -th, m - tb + (k + 1) * tb / 2f - 0.6f, 0f, PaintKit.solid(PaintKit.shade(holz, 0.82f + (k % 2) * 0.12f)))
                c.drawRect(m - tb, -th * 0.30f, m + tb, -th * 0.24f, PaintKit.solid(0xFF2E2A2C.toInt()))
                c.drawRect(m - tb, -th * 0.72f, m + tb, -th * 0.66f, PaintKit.solid(0xFF2E2A2C.toInt()))
                c.restore()
                c.drawCircle(m + tb * 0.6f, -th * 0.46f, 2.2f, PaintKit.solid(PaintKit.GOLD))
            }
            else -> c.drawPath(bogen(0f), PaintKit.verlauf(0f, -th, 0f, 0f, 0xFF1A1440.toInt(), 0xFF6E52CC.toInt()))
        }
    }

    private fun satteldach(c: Canvas, art: Bauart, w: Float, h: Float, hoehe: Float, dach: Float, grund: Int) {
        val farbe = when {
            art.stil == BuildingStyle.HUETTE -> 0xFFB48C4A.toInt() // Reet
            art.muster == 0 -> DACH
            art.muster == 1 -> 0xFF5C6A80.toInt() // Schiefer
            else -> 0xFF8A5A3A.toInt() // Holzschindeln
        }
        fun px(u: Float, v: Float) = IsoMath.worldX(u, v)
        fun py(u: Float, v: Float, z: Float) = IsoMath.worldY(u, v) - z
        val ue = 0.16f // Dachüberstand in Kacheln
        val fall = dach * ue / (h / 2f) // um so viel liegt die Traufe tiefer
        val first = hoehe + dach

        // Giebel im Osten: schließt das Dreieck über der Lichtseite
        c.drawPath(
            PaintKit.poly(px(w, h), py(w, h, hoehe), px(w, 0f), py(w, 0f, hoehe), px(w, h / 2f), py(w, h / 2f, first)),
            PaintKit.verlauf(0f, py(w, h / 2f, first), 0f, py(w, h, hoehe), PaintKit.warm(grund, 0.84f), PaintKit.warm(grund, 1.16f, 12)),
        )
        c.drawCircle(px(w, h / 2f), py(w, h / 2f, hoehe + dach * 0.40f), 6.5f, PaintKit.solid(PaintKit.shade(grund, 0.4f)))
        c.drawCircle(px(w, h / 2f), py(w, h / 2f, hoehe + dach * 0.40f), 4.6f, PaintKit.solid(0xFFFFDC8C.toInt()))

        // Hintere Dachfläche, vom Licht gestreift
        c.drawPath(
            PaintKit.poly(
                px(-ue, -ue), py(-ue, -ue, hoehe - fall), px(w + ue, -ue), py(w + ue, -ue, hoehe - fall),
                px(w + ue, h / 2f), py(w + ue, h / 2f, first), px(-ue, h / 2f), py(-ue, h / 2f, first),
            ),
            PaintKit.solid(PaintKit.warm(farbe, 1.18f, 14)),
        )
        // Vordere Dachfläche über der Türseite, in Ziegelreihen
        val reihen = if (art.stil == BuildingStyle.HUETTE) 5 else 8
        for (k in 0 until reihen) {
            fun v(i: Int) = h + ue - (h / 2f + ue) * i / reihen
            fun z(i: Int) = hoehe - fall + (dach + fall) * i / reihen
            val v0 = v(k); val v1 = v(k + 1)
            c.drawPath(
                PaintKit.poly(
                    px(-ue, v0), py(-ue, v0, z(k)), px(w + ue, v0), py(w + ue, v0, z(k)),
                    px(w + ue, v1), py(w + ue, v1, z(k + 1)), px(-ue, v1), py(-ue, v1, z(k + 1)),
                ),
                PaintKit.solid(PaintKit.kalt(farbe, 0.74f + k * 0.028f + (k % 2) * 0.035f, 6)),
            )
            c.drawLine(px(-ue, v0), py(-ue, v0, z(k)), px(w + ue, v0), py(w + ue, v0, z(k)), PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.34f), 150), 1.7f))
            // Stoßfugen, je Reihe versetzt
            val fugen = ArrayList<Float>()
            var u = -ue + (if (k % 2 == 0) 0.10f else 0.20f)
            while (u < w + ue) {
                fugen.addAll(listOf(px(u, v0), py(u, v0, z(k)), px(u, v1), py(u, v1, z(k + 1))))
                u += 0.20f
            }
            c.drawLines(fugen.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.36f), 90), 1.2f))
        }
        // Ortgang und First
        c.drawLine(px(w + ue, h + ue), py(w + ue, h + ue, hoehe - fall), px(w + ue, h / 2f), py(w + ue, h / 2f, first), PaintKit.line(PaintKit.warm(farbe, 0.74f), 5f))
        c.drawLine(px(w + ue, -ue), py(w + ue, -ue, hoehe - fall), px(w + ue, h / 2f), py(w + ue, h / 2f, first), PaintKit.line(PaintKit.warm(farbe, 1.0f), 5f))
        c.drawLine(px(-ue, h / 2f), py(-ue, h / 2f, first), px(w + ue, h / 2f), py(w + ue, h / 2f, first), PaintKit.line(PaintKit.warm(farbe, 1.42f, 20), 5f))

        if (art.stil == BuildingStyle.HAUS) {
            // Schornstein auf der Lichtseite des Firsts
            val sx = px(w * 0.72f, h * 0.36f)
            val sy = py(w * 0.72f, h * 0.36f, first - dach * 0.16f)
            PaintKit.cube(c, sx, sy, 8f, 4f, 26f, 0xFF9A6A56.toInt())
            PaintKit.cube(c, sx, sy - 25f, 9.5f, 4.8f, 4f, 0xFFB49A88.toInt())
        }
    }

    private fun zinnen(c: Canvas, w: Float, h: Float, hoehe: Float, grund: Int) {
        // Auskragender Kranz, Wehrplatte, dann Zinnen von hinten nach vorn
        fun px(u: Float, v: Float) = IsoMath.worldX(u, v)
        fun py(u: Float, v: Float, z: Float) = IsoMath.worldY(u, v) - z
        val k = 0.10f
        val kranz = TH * 0.30f
        c.drawPath(PaintKit.poly(px(-k, h + k), py(-k, h + k, hoehe), px(w + k, h + k), py(w + k, h + k, hoehe), px(w + k, h + k), py(w + k, h + k, hoehe + kranz), px(-k, h + k), py(-k, h + k, hoehe + kranz)), PaintKit.solid(PaintKit.kalt(grund, 0.82f)))
        c.drawPath(PaintKit.poly(px(w + k, h + k), py(w + k, h + k, hoehe), px(w + k, -k), py(w + k, -k, hoehe), px(w + k, -k), py(w + k, -k, hoehe + kranz), px(w + k, h + k), py(w + k, h + k, hoehe + kranz)), PaintKit.solid(PaintKit.warm(grund, 1.22f)))
        c.drawPath(PaintKit.poly(px(-k, -k), py(-k, -k, hoehe + kranz), px(w + k, -k), py(w + k, -k, hoehe + kranz), px(w + k, h + k), py(w + k, h + k, hoehe + kranz), px(-k, h + k), py(-k, h + k, hoehe + kranz)), PaintKit.solid(PaintKit.shade(grund, 0.62f)))
        val orte = ArrayList<Pair<Float, Float>>()
        for (i in 0..4) {
            val a = -k + 0.12f + i * (w + 2 * k - 0.24f) / 4f
            val b = -k + 0.12f + i * (h + 2 * k - 0.24f) / 4f
            orte.add(a to -k + 0.12f); orte.add(-k + 0.12f to b); orte.add(w + k - 0.12f to b); orte.add(a to h + k - 0.12f)
        }
        orte.distinct().sortedBy { it.first + it.second }.forEach { (u, v) ->
            PaintKit.cube(c, px(u, v), py(u, v, hoehe + kranz), TW * 0.115f, TH * 0.115f, TH * 0.24f, PaintKit.shade(grund, 1.05f))
        }
        // Wimpel
        val mx = px(w / 2f, h / 2f); val my = py(w / 2f, h / 2f, hoehe + kranz)
        c.drawLine(mx, my, mx, my - 46f, PaintKit.line(0xFF5E4630.toInt(), 3f))
        c.drawPath(Path().apply { moveTo(mx, my - 46f); quadTo(mx + 14f, my - 50f, mx + 30f, my - 40f); quadTo(mx + 14f, my - 36f, mx, my - 30f); close() }, PaintKit.solid(0xFFC0463A.toInt()))
    }

    /**
     * Gebäudenamen und Schloss — NACH den Entities, damit nichts die
     * Beschriftung verdeckt. Unentdeckte Gebäude lassen Funken aus der Tür
     * steigen; true, wenn so etwas sichtbar ist.
     */
    fun drawBuildingLabels(canvas: Canvas, map: OutdoorMap, range: IntArray, timeMs: Long, labelScale: Float, bewegt: Boolean): Boolean {
        var schimmer = false
        map.buildings.values.toList().forEach { b ->
            if (b.tx + b.w < range[0] || b.tx > range[2] || b.ty + b.h < range[1] || b.ty > range[3]) return@forEach
            val cx = IsoMath.worldX(b.tx + b.w / 2f, b.ty + b.h / 2f)
            val cy = IsoMath.worldY(b.tx + b.w / 2f, b.ty + b.h / 2f) - gesamtHoehe(b.stil)
            val tuerX = IsoMath.worldX(b.tx + b.w / 2 + 0.5f, (b.ty + b.h).toFloat())
            val tuerY = IsoMath.worldY(b.tx + b.w / 2 + 0.5f, (b.ty + b.h).toFloat())
            if (b.targetRoomId == null && bewegt) {
                schimmer = true
                Teilchen.funken(canvas, tuerX, tuerY, TW * 0.13f, TH * 1.3f, 6, timeMs, 0xFFC9B8FF.toInt())
            }
            if (b.locked) RoomRenderer.schloss(canvas, tuerX, tuerY - TH * 0.5f, TH * 0.13f)
            RoomRenderer.beschriften(canvas, b.name, cx, cy - TH * (if (b.stil == BuildingStyle.TURM) 1.35f else 0.42f), labelScale)
        }
        return schimmer
    }
}
