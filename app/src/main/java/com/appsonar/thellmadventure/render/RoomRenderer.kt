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
 * Malt einen Raum in Weltkoordinaten: eine Bodenplatte mit Material je nach
 * Farbstimmung, Nord-/Westwände mit Verkleidung und Türbögen. Unentdeckte
 * Türen (Ziel noch nicht generiert) leuchten violett — dahinter entsteht die
 * Welt erst.
 *
 * Die Canvas ist beim Aufruf bereits kamera-transformiert (IsoView). Boden
 * und Wände nimmt die IsoView einmal in ein Picture auf; animiert sind nur
 * die Türen ([drawDoorLabels]).
 */
object RoomRenderer {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H
    private val WALL_H = IsoMath.WALL_H

    /** Dicke der Bodenplatte — der Raum steht wie ein Modell im Dunkeln. */
    val PLATTE = TH * 0.42f

    /** Farbe des Unbekannten: Türen und Nebel, hinter denen noch nichts ist. */
    const val UNBEKANNT = 0xFF9678FF.toInt()

    private enum class Stoff { HOLZ, STEIN, METALL, EIS }

    private fun stoff(p: Palette): Stoff = when (p) {
        Palette.ROST, Palette.KORALLE, Palette.PURPUR -> Stoff.HOLZ
        Palette.SAND, Palette.MOOS, Palette.NACHT -> Stoff.STEIN
        Palette.STAHL -> Stoff.METALL
        Palette.EIS -> Stoff.EIS
    }

    /** Sattes Moosgrün wird bemooster Stein, heller Sand bleibt auch im Lampenlicht gelb statt weiß. */
    private fun grundton(p: Palette, farbe: Int): Int = when (p) {
        Palette.MOOS -> PaintKit.mix(farbe, 0xFF7C7E6C.toInt(), 0.56f)
        Palette.SAND -> PaintKit.mix(farbe, 0xFF9C8862.toInt(), 0.36f)
        else -> farbe
    }

    /** Fester Zufallswert in 0..1. */
    private fun zufall(a: Float, b: Float): Float {
        val x = sin(a * 127.1 + b * 311.7) * 43758.5453
        return (x - floor(x)).toFloat()
    }

    // ---- Boden -----------------------------------------------------------------

    fun drawFloor(canvas: Canvas, room: Room) {
        val w = room.w.toFloat()
        val h = room.h.toFloat()
        val grund = grundton(room.palette, room.palette.floorA)

        plattenrand(canvas, w, h, grund)
        room.doors.forEach { if (it.wall == Wall.S || it.wall == Wall.O) steg(canvas, room, it) }

        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f)) // ab hier: 1 = eine Kachel
        canvas.drawRect(0f, 0f, w, h, PaintKit.solid(PaintKit.shade(grund, 0.52f)))
        when (stoff(room.palette)) {
            Stoff.HOLZ -> dielen(canvas, w, h, grund)
            Stoff.STEIN -> platten(canvas, room.w, room.h, grund, moos = room.palette == Palette.MOOS)
            Stoff.METALL -> bleche(canvas, room.w, room.h, grund)
            Stoff.EIS -> eisschollen(canvas, room.w, room.h, grund)
        }
        // Umgebungsschatten: Wo Boden und Wand sich treffen, sammelt sich Dunkel.
        val dunkel = 0x9E0A050C.toInt()
        canvas.drawRect(0f, 0f, w, 0.45f, PaintKit.verlauf(0f, 0f, 0f, 0.45f, dunkel, PaintKit.withAlpha(dunkel, 62)))
        canvas.drawRect(0f, 0.45f, w, 1.5f, PaintKit.verlauf(0f, 0.45f, 0f, 1.5f, PaintKit.withAlpha(dunkel, 62), PaintKit.withAlpha(dunkel, 0)))
        canvas.drawRect(0f, 0f, 0.45f, h, PaintKit.verlauf(0f, 0f, 0.45f, 0f, dunkel, PaintKit.withAlpha(dunkel, 62)))
        canvas.drawRect(0.45f, 0f, 1.5f, h, PaintKit.verlauf(0.45f, 0f, 1.5f, 0f, PaintKit.withAlpha(dunkel, 62), PaintKit.withAlpha(dunkel, 0)))
        canvas.restore()
    }

    private fun plattenrand(canvas: Canvas, w: Float, h: Float, grund: Int) {
        val lx = IsoMath.worldX(0f, h); val ly = IsoMath.worldY(0f, h)
        val ux = IsoMath.worldX(w, h); val uy = IsoMath.worldY(w, h)
        val rx = IsoMath.worldX(w, 0f); val ry = IsoMath.worldY(w, 0f)
        canvas.drawPath(
            PaintKit.poly(lx, ly, ux, uy, ux, uy + PLATTE, lx, ly + PLATTE),
            PaintKit.verlauf(lx, 0f, ux, 0f, PaintKit.kalt(grund, 0.30f, 8), PaintKit.kalt(grund, 0.44f, 8)),
        )
        canvas.drawPath(
            PaintKit.poly(ux, uy, rx, ry, rx, ry + PLATTE, ux, uy + PLATTE),
            PaintKit.verlauf(ux, 0f, rx, 0f, PaintKit.warm(grund, 0.52f, 2), PaintKit.warm(grund, 0.66f, 4)),
        )
        val licht = PaintKit.line(PaintKit.withAlpha(PaintKit.warm(grund, 1.5f, 20), 120), TH * 0.03f)
        canvas.drawLine(lx, ly, ux, uy, licht)
        canvas.drawLine(ux, uy, rx, ry, licht)
    }

    /** Ausgang an den offenen Seiten: eine Zunge, die sich im Dunkel verliert. */
    private fun steg(canvas: Canvas, room: Room, door: Door) {
        val (tx, ty) = door.tile(room.w, room.h)
        val grund = if (door.targetRoomId == null) UNBEKANNT else PaintKit.warm(room.palette.floorA, 1.05f)
        canvas.save()
        canvas.concat(PaintKit.isoMatrix(0f, 0f, TW / 2f, TH / 2f))
        val aus = PaintKit.withAlpha(grund, 0)
        val an = PaintKit.withAlpha(grund, if (door.targetRoomId == null) 150 else 190)
        if (door.wall == Wall.S) {
            canvas.drawRect(tx + 0.14f, ty + 1f, tx + 0.86f, ty + 1.85f, PaintKit.verlauf(0f, ty + 1f, 0f, ty + 1.85f, an, aus))
        } else {
            canvas.drawRect(tx + 1f, ty + 0.14f, tx + 1.85f, ty + 0.86f, PaintKit.verlauf(tx + 1f, 0f, tx + 1.85f, 0f, an, aus))
        }
        canvas.restore()
    }

    private fun dielen(canvas: Canvas, w: Float, h: Float, grund: Int) {
        val n = 4 // Dielen je Kachel
        val maserung = ArrayList<Float>()
        for (r in 0 until (h * n).toInt()) {
            val y = r / n.toFloat()
            var x = -zufall(r.toFloat(), 9f) * 2.4f
            while (x < w) {
                val laenge = 1.7f + zufall(r.toFloat(), x + 3f) * 1.8f
                val x0 = maxOf(0f, x)
                val x1 = minOf(w, x + laenge)
                if (x1 - x0 > 0.03f) {
                    // Sechs feste Holztöne reichen — viele Farben hieße viele Paints.
                    val ton = (zufall(r + 5f, floor(x * 7f)) * 5.99f).toInt()
                    val farbe = PaintKit.warm(grund, 0.84f + ton * 0.055f, (ton * 5) % 7 * 3 - 9)
                    canvas.drawRect(x0 + 0.012f, y + 0.012f, x1 - 0.012f, y + 1f / n - 0.012f, PaintKit.solid(farbe))
                    canvas.drawRect(x0 + 0.02f, y + 0.014f, x1 - 0.02f, y + 0.032f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(grund, 1.5f), 50)))
                    for (k in 0..1) {
                        val my = y + 0.07f + k * 0.09f
                        val knick = (zufall(x + k, r.toFloat()) - 0.5f) * 0.05f
                        val mx = x0 + (x1 - x0) * (0.35f + zufall(r.toFloat(), x + k) * 0.3f)
                        maserung.addAll(listOf(x0 + 0.08f, my, mx, my + knick, mx, my + knick, x1 - 0.08f, my))
                    }
                }
                x += laenge
            }
        }
        canvas.drawLines(maserung.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(grund, 0.58f), 70), 0.013f))
    }

    private fun platten(canvas: Canvas, w: Int, h: Int, grund: Int, moos: Boolean) {
        val sprung = ArrayList<Float>()
        val kante = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(grund, 1.6f), 46))
        for (ty in 0 until h) for (tx in 0 until w) {
            // Jede zweite Reihe versetzt; manche Platten sind geteilt.
            val z = zufall(tx * 1.7f, ty * 2.3f)
            val teile = when {
                z < 0.30f -> arrayOf(floatArrayOf(0f, 0f, 1f, 0.5f), floatArrayOf(0f, 0.5f, 1f, 1f))
                z < 0.60f -> arrayOf(floatArrayOf(0f, 0f, 0.5f, 1f), floatArrayOf(0.5f, 0f, 1f, 1f))
                else -> arrayOf(floatArrayOf(0f, 0f, 1f, 1f))
            }
            teile.forEachIndexed { i, t ->
                val ton = (zufall(tx + i * 7f, ty * 3f + i) * 5.99f).toInt()
                val farbe = PaintKit.warm(grund, 0.86f + ton * 0.05f, ton * 3 - 7)
                canvas.drawRoundRect(tx + t[0] + 0.02f, ty + t[1] + 0.02f, tx + t[2] - 0.02f, ty + t[3] - 0.02f, 0.05f, 0.05f, PaintKit.solid(farbe))
                canvas.drawRect(tx + t[0] + 0.05f, ty + t[1] + 0.03f, tx + t[2] - 0.05f, ty + t[1] + 0.055f, kante)
            }
            if (z > 0.86f) {
                sprung.addAll(
                    listOf(
                        tx + 0.2f, ty + 0.1f, tx + 0.42f, ty + 0.45f, tx + 0.42f, ty + 0.45f, tx + 0.36f, ty + 0.7f,
                        tx + 0.42f, ty + 0.45f, tx + 0.75f, ty + 0.6f,
                    ),
                )
            }
            if (moos && zufall(tx * 5f, ty * 9f) > 0.45f) {
                val gruen = PaintKit.solid(PaintKit.withAlpha(0xFF7DB35A.toInt(), 70))
                for (k in 0..3) {
                    val mx = tx + zufall(tx + k * 3f, ty.toFloat())
                    val my = ty + (if (k % 2 == 0) 0.02f else 0.96f) + (zufall(ty + k * 2f, tx.toFloat()) - 0.5f) * 0.12f
                    canvas.drawCircle(mx, my, 0.05f + zufall(k.toFloat(), mx) * 0.07f, gruen)
                }
            }
        }
        if (sprung.isNotEmpty()) canvas.drawLines(sprung.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(grund, 0.5f), 150), 0.018f))
    }

    private fun bleche(canvas: Canvas, w: Int, h: Int, grund: Int) {
        val nieten = ArrayList<Float>()
        val riffel = ArrayList<Float>()
        for (ty in 0 until h step 2) for (tx in 0 until w step 2) {
            val x1 = minOf(w, tx + 2).toFloat()
            val y1 = minOf(h, ty + 2).toFloat()
            val ton = (zufall(tx * 1.3f, ty * 1.9f) * 4.99f).toInt()
            canvas.drawRoundRect(tx + 0.025f, ty + 0.025f, x1 - 0.025f, y1 - 0.025f, 0.08f, 0.08f, PaintKit.solid(PaintKit.warm(grund, 0.86f + ton * 0.05f, ton * 2 - 4)))
            canvas.drawRect(tx + 0.06f, ty + 0.03f, x1 - 0.06f, ty + 0.055f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 44)))
            for (nx in floatArrayOf(tx + 0.16f, x1 - 0.16f)) for (ny in floatArrayOf(ty + 0.16f, y1 - 0.16f)) { nieten.add(nx); nieten.add(ny) }
            if (zufall(tx + 2f, ty + 7f) > 0.55f) {
                // Riffelblech: kurze Stege im Fischgrät
                var gy = ty + 0.35f
                while (gy < y1 - 0.3f) {
                    var gx = tx + 0.35f
                    while (gx < x1 - 0.3f) {
                        val s = if (((gx * 5).toInt() + (gy * 5).toInt()) % 2 == 0) 0.05f else -0.05f
                        riffel.addAll(listOf(gx - 0.05f, gy - s, gx + 0.05f, gy + s))
                        gx += 0.2f
                    }
                    gy += 0.2f
                }
            }
        }
        canvas.drawLines(riffel.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.shade(grund, 1.45f), 110), 0.03f))
        canvas.drawPoints(nieten.toFloatArray(), PaintKit.line(PaintKit.shade(grund, 0.55f), 0.1f))
        canvas.drawPoints(nieten.toFloatArray(), PaintKit.line(PaintKit.shade(grund, 1.25f), 0.06f))
    }

    private fun eisschollen(canvas: Canvas, w: Int, h: Int, grund: Int) {
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), PaintKit.solid(PaintKit.shade(grund, 0.78f)))
        val risse = ArrayList<Float>()
        for (ty in 0 until h) for (tx in 0 until w) {
            fun eckX(x: Int, y: Int) = x + (if (x in 1 until w) (zufall(x * 3.1f, y * 1.7f) - 0.5f) * 0.55f else 0f)
            fun eckY(x: Int, y: Int) = y + (if (y in 1 until h) (zufall(x * 1.9f, y * 2.9f) - 0.5f) * 0.55f else 0f)
            val ton = (zufall(tx * 2.1f, ty * 1.1f) * 4.99f).toInt()
            val p = PaintKit.poly(
                eckX(tx, ty), eckY(tx, ty), eckX(tx + 1, ty), eckY(tx + 1, ty),
                eckX(tx + 1, ty + 1), eckY(tx + 1, ty + 1), eckX(tx, ty + 1), eckY(tx, ty + 1),
            )
            canvas.drawPath(p, PaintKit.solid(PaintKit.kalt(grund, 0.88f + ton * 0.035f, 4 + ton)))
            risse.addAll(listOf(eckX(tx, ty), eckY(tx, ty), eckX(tx + 1, ty), eckY(tx + 1, ty), eckX(tx, ty), eckY(tx, ty), eckX(tx, ty + 1), eckY(tx, ty + 1)))
            if (ton == 2) {
                canvas.drawPath(PaintKit.poly(tx + 0.2f, ty + 0.7f, tx + 0.62f, ty + 0.2f, tx + 0.7f, ty + 0.28f, tx + 0.3f, ty + 0.76f), PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 90)))
            }
        }
        canvas.drawLines(risse.toFloatArray(), PaintKit.line(PaintKit.withAlpha(0xFF5E93A8.toInt(), 150), 0.03f))
        canvas.drawLines(risse.toFloatArray(), PaintKit.line(PaintKit.withAlpha(PaintKit.WEISS, 120), 0.01f))
    }

    // ---- Wände -----------------------------------------------------------------

    /** Nord- und Westwand mit Türöffnungen. */
    fun drawWalls(canvas: Canvas, room: Room) {
        val art = stoff(room.palette)
        wand(canvas, room, Wall.W, room.h, art)
        wand(canvas, room, Wall.N, room.w, art)
        // Eckpfosten, wo beide Wände sich treffen
        canvas.drawRect(
            -TH * 0.05f, -WALL_H * 1.05f, TH * 0.05f, TH * 0.02f,
            PaintKit.verlauf(-TH * 0.05f, 0f, TH * 0.05f, 0f, PaintKit.shade(grundton(room.palette, room.palette.wallDark), 0.5f), PaintKit.shade(grundton(room.palette, room.palette.wallLight), 0.6f)),
        )
    }

    /** Wandkoordinaten: x = Kacheln entlang der Wand, y = 0 (Boden) bis 1 (Oberkante). */
    private fun wandMatrix(wall: Wall): Matrix = Matrix().apply {
        val sx = if (wall == Wall.N) TW / 2f else -TW / 2f
        setValues(floatArrayOf(sx, 0f, 0f, TH / 2f, -WALL_H, 0f, 0f, 0f, 1f))
    }

    private fun wand(canvas: Canvas, room: Room, wall: Wall, laenge: Int, art: Stoff) {
        val nord = wall == Wall.N
        val farbe = grundton(room.palette, if (nord) room.palette.wallLight else room.palette.wallDark)
        fun ton(f: Float) = if (nord) PaintKit.warm(farbe, f, 8) else PaintKit.kalt(farbe, f, 9)
        val l = laenge.toFloat()

        canvas.save()
        canvas.concat(wandMatrix(wall))
        canvas.drawRect(0f, 0f, l, 1f, PaintKit.verlauf(0f, 0f, 0f, 1f, ton(0.58f), ton(1.10f)))
        when (art) {
            Stoff.HOLZ -> putzMitTaefelung(canvas, laenge, farbe, nord)
            Stoff.STEIN -> mauerwerk(canvas, laenge, farbe, ::ton)
            Stoff.METALL -> paneele(canvas, laenge, farbe, room.palette.accent, ::ton)
            Stoff.EIS -> eiswand(canvas, laenge, farbe, ::ton)
        }
        // Deckbalken mit Lichtkante
        canvas.drawRect(-0.02f, 0.94f, l + 0.02f, 1.05f, PaintKit.verlauf(0f, 0.94f, 0f, 1.05f, ton(0.62f), ton(0.92f)))
        canvas.drawRect(-0.02f, 1.03f, l + 0.02f, 1.055f, PaintKit.solid(PaintKit.withAlpha(PaintKit.warm(farbe, 1.6f, 24), 210)))
        // Schatten unter dem Balken und am Boden
        canvas.drawRect(0f, 0.84f, l, 0.94f, PaintKit.verlauf(0f, 0.84f, 0f, 0.94f, 0x000A050C, 0x6E0A050C))
        canvas.drawRect(0f, 0f, l, 0.16f, PaintKit.verlauf(0f, 0f, 0f, 0.16f, 0x780A050C, 0x000A050C))
        room.doors.forEach { if (it.wall == wall) tuer(canvas, it, ton(1f)) }
        canvas.restore()
    }

    private fun putzMitTaefelung(canvas: Canvas, laenge: Int, farbe: Int, nord: Boolean) {
        val holz = if (nord) PaintKit.warm(farbe, 0.58f, 6) else PaintKit.kalt(farbe, 0.62f, 4)
        val fleck = intArrayOf(PaintKit.withAlpha(PaintKit.shade(farbe, 1.25f), 34), PaintKit.withAlpha(PaintKit.shade(farbe, 0.75f), 40))
        for (i in 0 until laenge) {
            for (k in 0..4) {
                val r = 0.03f + zufall(i + k * 3f, 2f) * 0.07f
                val x = i + zufall(i * 2f, k.toFloat())
                val y = 0.48f + zufall(k.toFloat(), i * 5f) * 0.38f
                canvas.drawOval(x - r, y - r * 0.6f, x + r, y + r * 0.6f, PaintKit.solid(fleck[k % 2]))
            }
        }
        canvas.drawRect(0f, 0f, laenge.toFloat(), 0.36f, PaintKit.solid(holz))
        for (i in 0 until laenge * 4) {
            canvas.drawRect(i / 4f + 0.012f, 0.03f, (i + 1) / 4f - 0.012f, 0.325f, PaintKit.solid(PaintKit.shade(holz, 1.12f + (zufall(i.toFloat(), if (nord) 1f else 4f) * 2.99f).toInt() * 0.07f)))
        }
        canvas.drawRect(0f, 0.345f, laenge.toFloat(), 0.355f, PaintKit.solid(PaintKit.shade(holz, 0.5f)))
        canvas.drawRect(0f, 0.355f, laenge.toFloat(), 0.40f, PaintKit.solid(PaintKit.shade(holz, 1.55f)))
        for (i in 1 until laenge) {
            canvas.drawRect(i - 0.045f, 0f, i + 0.045f, 0.94f, PaintKit.verlauf(i - 0.045f, 0f, i + 0.045f, 0f, PaintKit.shade(holz, 1.25f), PaintKit.shade(holz, 0.72f)))
        }
    }

    private fun mauerwerk(canvas: Canvas, laenge: Int, farbe: Int, ton: (Float) -> Int) {
        canvas.drawRect(0f, 0f, laenge.toFloat(), 0.94f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(farbe, 0.45f), 170)))
        val reihen = 6
        for (r in 0 until reihen) {
            val y0 = r * 0.94f / reihen
            val y1 = y0 + 0.94f / reihen
            var x = if (r % 2 == 0) 0f else -0.3f
            var i = 0
            while (x < laenge) {
                val b = 0.5f + zufall(r * 3f, i * 2f + farbe % 13) * 0.3f
                val x0 = maxOf(0f, x)
                val x1 = minOf(laenge.toFloat(), x + b)
                if (x1 - x0 > 0.05f) {
                    val t = (zufall(i * 1.3f, r * 2.1f) * 4.99f).toInt()
                    val hell = 0.62f + r * 0.07f + t * 0.05f
                    canvas.drawRoundRect(x0 + 0.012f, y0 + 0.012f, x1 - 0.012f, y1 - 0.012f, 0.03f, 0.03f, PaintKit.solid(ton(hell)))
                    canvas.drawRect(x0 + 0.03f, y1 - 0.03f, x1 - 0.03f, y1 - 0.017f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 26)))
                }
                x += b
                i++
            }
        }
    }

    private fun paneele(canvas: Canvas, laenge: Int, farbe: Int, akzent: Int, ton: (Float) -> Int) {
        val nieten = ArrayList<Float>()
        for (i in 0 until laenge) {
            canvas.drawRect(i + 0.02f, 0.10f, i + 0.98f, 0.52f, PaintKit.solid(ton(0.74f + (zufall(i.toFloat(), 3f) * 2.99f).toInt() * 0.05f)))
            canvas.drawRect(i + 0.02f, 0.545f, i + 0.98f, 0.92f, PaintKit.solid(ton(0.92f + (zufall(i.toFloat(), 8f) * 2.99f).toInt() * 0.05f)))
            canvas.drawRect(i + 0.02f, 0.505f, i + 0.98f, 0.52f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 50)))
            canvas.drawRect(i + 0.02f, 0.905f, i + 0.98f, 0.92f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 50)))
            for (nx in floatArrayOf(i + 0.1f, i + 0.9f)) for (ny in floatArrayOf(0.15f, 0.46f, 0.60f, 0.86f)) { nieten.add(nx); nieten.add(ny) }
            if (zufall(i * 2f, 5f) > 0.62f) {
                for (k in 0..3) canvas.drawRect(i + 0.28f, 0.64f + k * 0.055f, i + 0.72f, 0.665f + k * 0.055f, PaintKit.solid(PaintKit.shade(farbe, 0.34f)))
            }
        }
        // Sockel und durchlaufendes Lichtband
        canvas.drawRect(0f, 0f, laenge.toFloat(), 0.085f, PaintKit.solid(PaintKit.shade(farbe, 0.42f)))
        canvas.drawRect(0f, 0.522f, laenge.toFloat(), 0.543f, PaintKit.solid(PaintKit.withAlpha(akzent, 190)))
        canvas.drawPoints(nieten.toFloatArray(), PaintKit.line(PaintKit.shade(farbe, 0.5f), 0.045f))
    }

    private fun eiswand(canvas: Canvas, laenge: Int, farbe: Int, ton: (Float) -> Int) {
        for (i in 0 until laenge * 2) {
            val x0 = i / 2f
            val knick = 0.3f + zufall(i.toFloat(), 2f) * 0.4f
            val t = (zufall(i * 1.7f, 6f) * 3.99f).toInt()
            canvas.drawPath(PaintKit.poly(x0, 0f, x0 + 0.5f, 0f, x0 + 0.5f, knick, x0, knick + 0.14f), PaintKit.solid(ton(0.66f + t * 0.05f)))
            canvas.drawPath(PaintKit.poly(x0, knick + 0.14f, x0 + 0.5f, knick, x0 + 0.5f, 0.94f, x0, 0.94f), PaintKit.solid(ton(0.90f + t * 0.05f)))
            canvas.drawRect(x0, 0f, x0 + 0.02f, 0.94f, PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 60)))
            // Eiszapfen am Balken
            val lang = 0.08f + zufall(i * 3f, 1f) * 0.16f
            canvas.drawPath(PaintKit.poly(x0 + 0.1f, 0.94f, x0 + 0.24f, 0.94f, x0 + 0.17f, 0.94f - lang), PaintKit.solid(PaintKit.withAlpha(PaintKit.WEISS, 170)))
        }
        canvas.drawRect(0f, 0f, laenge.toFloat(), 0.08f, PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(farbe, 1.3f), 120)))
    }

    private fun bogen(mitte: Float, halb: Float, hoch: Float): Path = Path().apply {
        moveTo(mitte - halb, 0f)
        lineTo(mitte - halb, hoch * 0.70f)
        quadTo(mitte - halb, hoch, mitte, hoch)
        quadTo(mitte + halb, hoch, mitte + halb, hoch * 0.70f)
        lineTo(mitte + halb, 0f)
        close()
    }

    private fun tuer(canvas: Canvas, door: Door, wandfarbe: Int) {
        val m = door.pos + 0.5f
        canvas.drawPath(bogen(m, 0.385f, 0.90f), PaintKit.solid(PaintKit.shade(wandfarbe, 0.36f)))
        canvas.drawPath(bogen(m, 0.365f, 0.885f), PaintKit.verlauf(m - 0.37f, 0f, m + 0.37f, 0f, PaintKit.shade(wandfarbe, 1.12f), PaintKit.shade(wandfarbe, 0.78f)))
        canvas.drawPath(bogen(m, 0.295f, 0.83f), PaintKit.solid(PaintKit.shade(wandfarbe, 0.30f)))
        val (oben, unten) = when {
            door.targetRoomId == null -> 0xFF1A1440.toInt() to 0xFF6246C0.toInt()
            else -> 0xFF0F0908.toInt() to 0xFF4A3A24.toInt()
        }
        canvas.drawPath(bogen(m, 0.28f, 0.815f), PaintKit.verlauf(0f, 0f, 0f, 0.8f, unten, oben))
        if (door.locked) tuerblatt(canvas, m)
    }

    /** Verschlossen: schwere Bohlentür mit Bändern und Schloss. */
    private fun tuerblatt(canvas: Canvas, m: Float) {
        val holz = 0xFF6B4526.toInt()
        canvas.save()
        canvas.clipPath(bogen(m, 0.28f, 0.815f))
        for (i in 0..3) {
            canvas.drawRect(m - 0.28f + i * 0.14f + 0.005f, 0f, m - 0.28f + (i + 1) * 0.14f - 0.005f, 0.82f, PaintKit.solid(PaintKit.shade(holz, 0.86f + (i % 3) * 0.12f)))
        }
        val eisen = PaintKit.solid(0xFF2E2A2C.toInt())
        canvas.drawRect(m - 0.28f, 0.16f, m + 0.28f, 0.22f, eisen)
        canvas.drawRect(m - 0.28f, 0.56f, m + 0.28f, 0.62f, eisen)
        canvas.restore()
        canvas.drawRoundRect(m + 0.06f, 0.31f, m + 0.20f, 0.45f, 0.02f, 0.02f, PaintKit.solid(PaintKit.GOLD))
        canvas.drawOval(m + 0.105f, 0.35f, m + 0.155f, 0.41f, PaintKit.solid(PaintKit.TINTE))
    }

    /** Warmer oder violetter Lichtfleck auf jeder Türkachel. */
    fun drawDoorMarkers(canvas: Canvas, room: Room) {
        room.doors.forEach { door ->
            val (tx, ty) = door.tile(room.w, room.h)
            val farbe = if (door.targetRoomId == null) UNBEKANNT else room.palette.accent
            PaintKit.fleck(
                canvas, IsoMath.tileCenterX(tx, ty), IsoMath.tileCenterY(tx, ty),
                TW * 0.46f, TH * 0.46f, PaintKit.withAlpha(farbe, if (door.targetRoomId == null) 120 else 84),
            )
        }
    }

    // ---- Beschriftung ------------------------------------------------------------

    /** Mitte der Türöffnung in Weltkoordinaten (Wandtüren: in der Wand, sonst über der Kachel). */
    fun tuerMitte(room: Room, door: Door): Pair<Float, Float> = when (door.wall) {
        Wall.N -> IsoMath.worldX(door.pos + 0.5f, 0f) to IsoMath.worldY(door.pos + 0.5f, 0f) - WALL_H * 0.5f
        Wall.W -> IsoMath.worldX(0f, door.pos + 0.5f) to IsoMath.worldY(0f, door.pos + 0.5f) - WALL_H * 0.5f
        Wall.S, Wall.O -> door.tile(room.w, room.h).let { (tx, ty) ->
            IsoMath.tileCenterX(tx, ty) to IsoMath.tileCenterY(tx, ty) - TH * 0.9f
        }
    }

    /**
     * Beschriftung/Status aller Türen — wird NACH den Entities gezeichnet,
     * damit Requisiten und Figuren die Namen nicht verdecken. Unentdecktes
     * lässt Funken aufsteigen ([bewegt] = false: ein ruhiges Leuchten).
     */
    fun drawDoorLabels(canvas: Canvas, room: Room, timeMs: Long, labelScale: Float = 1f, bewegt: Boolean = true) {
        room.doors.forEach { door ->
            val (cx, cy) = tuerMitte(room, door)
            val frei = door.wall == Wall.S || door.wall == Wall.O
            if (door.targetRoomId == null) {
                if (bewegt) Teilchen.funken(canvas, cx, cy + TH * 0.75f, TW * 0.14f, TH * 1.3f, 7, timeMs, 0xFFC9B8FF.toInt())
            }
            if (door.locked && frei) schloss(canvas, cx, cy + TH * 0.35f, TH * 0.13f)
            beschriften(canvas, door.label, cx, if (frei) cy - TH * 0.10f else cy - WALL_H * 0.62f, labelScale)
        }
    }

    /** Kleines Vorhängeschloss — das Zeichen für „verschlossen" auf der ganzen Spielfläche. */
    fun schloss(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawArc(
            cx - r * 0.62f, cy - r * 1.45f, cx + r * 0.62f, cy + r * 0.1f, 180f, 180f, false,
            PaintKit.line(0xFFB9B3A6.toInt(), r * 0.30f),
        )
        canvas.drawRoundRect(cx - r, cy - r * 0.68f, cx + r, cy + r * 0.85f, r * 0.25f, r * 0.25f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.62f)))
        canvas.drawRoundRect(cx - r * 0.9f, cy - r * 0.68f, cx + r, cy + r * 0.72f, r * 0.25f, r * 0.25f, PaintKit.solid(PaintKit.GOLD))
        canvas.drawCircle(cx, cy - r * 0.08f, r * 0.24f, PaintKit.solid(PaintKit.TINTE))
        canvas.drawRect(cx - r * 0.1f, cy, cx + r * 0.1f, cy + r * 0.42f, PaintKit.solid(PaintKit.TINTE))
    }

    /**
     * Name auf weichem, dunklem Grund. Über [labelScale] (Basiszoom/Zoom)
     * bleibt er beim Herauszoomen lesbar.
     */
    fun beschriften(canvas: Canvas, text: String, cx: Float, cy: Float, labelScale: Float) {
        val p: Paint = PaintKit.text
        p.textSize = TH * 0.17f * labelScale
        val halb = p.measureText(text) / 2f
        PaintKit.fleck(canvas, cx, cy - p.textSize * 0.35f, halb * 1.5f + p.textSize, p.textSize * 1.5f, 0x8C0A0714.toInt())
        p.color = PaintKit.WEISS
        canvas.drawText(text, cx, cy, p)
    }
}
