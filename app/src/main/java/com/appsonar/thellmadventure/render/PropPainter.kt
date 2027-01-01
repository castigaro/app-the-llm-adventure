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
 * Malt jede Requisite prozedural — pro [PropType] eine eigene Zeichnung,
 * eingefärbt über Palette und Farb-Slot. Die KI wählt nur Typ, Position und
 * Farbe.
 *
 * Alles Unbewegte ([grundbild]) wird je Aussehen EINMAL in ein [Picture]
 * aufgenommen und danach nur noch abgespielt; Flammen, Pendel und Anzeigen
 * malt [bewegtes] darüber. Innerhalb beider ist (0,0) die Kachelmitte.
 */
object PropPainter {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    private const val HOLZ = 0xFF8A5A34.toInt()
    private const val EISEN = 0xFF4A4E56.toInt()
    private const val STEIN = 0xFF8C8478.toInt()
    private const val DUNKEL = PaintKit.TINTE

    private data class Aussehen(val typ: PropType, val farbe: Int, val palette: Palette, val zustand: Int)

    // Aufnahmefläche: Ursprung weit genug innen, dass auch hohe Dinge hineinpassen.
    private const val BILD_W = 280
    private const val BILD_H = 300
    private const val MITTE_X = 140f
    private const val MITTE_Y = 220f

    private val bilder = object : LinkedHashMap<Aussehen, Picture>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Aussehen, Picture>): Boolean = size > 96
    }

    private fun an(prop: Prop) = prop.states["an"] == true

    fun draw(
        canvas: Canvas, prop: Prop, palette: Palette, timeMs: Long,
        schattenX: Float = -0.45f, schattenY: Float = 0.2f,
    ) {
        val cx = IsoMath.tileCenterX(prop.tx, prop.ty)
        val cy = IsoMath.tileCenterY(prop.tx, prop.ty)
        if (prop.type != PropType.TEPPICH) PaintKit.dropShadow(canvas, cx, cy, schattenbreite(prop.type), schattenX, schattenY)

        canvas.save()
        canvas.translate(cx, cy)
        // Grünes wiegt sich kaum merklich im Luftzug.
        if (prop.type == PropType.PFLANZE) canvas.skew(sin(timeMs / 1300f + prop.tx) * 0.018f, 0f)
        canvas.save()
        canvas.translate(-MITTE_X, -MITTE_Y)
        canvas.drawPicture(bilder.getOrPut(aussehen(prop, palette)) { aufnehmen(prop, palette) })
        canvas.restore()
        bewegtes(canvas, prop, palette, timeMs)
        if (prop.states["verschlossen"] == true) RoomRenderer.schloss(canvas, TW * 0.20f, -TH * 0.62f, TH * 0.13f)
        if (prop.itemId != null) glanz(canvas, -hoehe(prop.type) - TH * 0.20f, timeMs)
        canvas.restore()
    }

    private fun aussehen(prop: Prop, palette: Palette) = Aussehen(
        prop.type, prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1), palette,
        (if (prop.states["offen"] == true) 1 else 0) or (if (an(prop)) 2 else 0) or
            (if (prop.states["kaputt"] == true) 4 else 0) or (if (prop.states["an"] == false) 8 else 0),
    )

    private fun aufnehmen(prop: Prop, palette: Palette): Picture = Picture().apply {
        val c = beginRecording(BILD_W, BILD_H)
        c.translate(MITTE_X, MITTE_Y)
        grundbild(c, prop, palette)
        if (prop.states["kaputt"] == true) schaden(c, prop.type)
        endRecording()
    }

    private fun schattenbreite(typ: PropType): Float = TW * when (typ) {
        PropType.LAMPE, PropType.HEBEL, PropType.ROHR, PropType.SCHILD, PropType.KAKTUS, PropType.LEITER -> 0.15f
        PropType.STUHL, PropType.UHR, PropType.PFLANZE, PropType.PILZ, PropType.SPIEGEL, PropType.ANKER, PropType.STATUE -> 0.20f
        PropType.FASS, PropType.KESSEL, PropType.SEIL, PropType.KRISTALL, PropType.TERMINAL -> 0.24f
        else -> 0.30f
    }

    /** Ungefähre Höhe in Weltpixeln — dort sitzt das Funkeln eines Fundes. */
    private fun hoehe(typ: PropType): Float = TH * when (typ) {
        PropType.TEPPICH -> 0.1f
        PropType.SEIL, PropType.HEBEL -> 0.5f
        PropType.BETT, PropType.KONSOLE, PropType.TISCH, PropType.STEIN -> 0.7f
        PropType.KISTE, PropType.TRUHE, PropType.FASS, PropType.KESSEL, PropType.ALTAR, PropType.STUHL, PropType.PILZ -> 0.95f
        else -> 1.45f
    }

    private fun grundbild(c: Canvas, prop: Prop, palette: Palette) {
        val farbe = SLOT_COLORS[prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1)]
        val offen = prop.states["offen"] == true
        when (prop.type) {
            PropType.KISTE -> kiste(c, farbe, offen)
            PropType.TRUHE -> truhe(c, farbe, offen)
            PropType.FASS -> fass(c, farbe)
            PropType.REGAL -> regal(c, farbe)
            PropType.TISCH -> tisch(c, farbe)
            PropType.STUHL -> stuhl(c, farbe)
            PropType.BETT -> bett(c, farbe)
            PropType.OFEN -> ofen(c, farbe)
            PropType.KAMIN -> kamin(c, farbe)
            PropType.TERMINAL -> terminal(c, farbe)
            PropType.KONSOLE -> konsole(c, farbe)
            PropType.HEBEL -> hebel(c, farbe, an(prop))
            PropType.ROHR -> rohr(c, farbe)
            PropType.LAMPE -> lampe(c, farbe, prop.states["an"] != false)
            PropType.STATUE -> statue(c, farbe)
            PropType.BRUNNEN -> brunnen(c, farbe)
            PropType.KESSEL -> kessel(c, farbe)
            PropType.PFLANZE -> pflanze(c, farbe)
            PropType.KAKTUS -> kaktus(c, farbe)
            PropType.PILZ -> pilz(c, farbe)
            PropType.KRISTALL -> kristall(c, farbe)
            PropType.STEIN -> stein(c)
            PropType.TEPPICH -> teppich(c, farbe)
            PropType.SCHILD -> schild(c, farbe)
            PropType.SPIEGEL -> spiegel(c, farbe, palette)
            PropType.ALTAR -> altar(c, farbe)
            PropType.ANKER -> anker(c)
            PropType.SEIL -> seil(c, farbe)
            PropType.LEITER -> leiter(c, farbe)
            PropType.UHR -> uhr(c, farbe)
        }
    }

    // ---- Kleine Helfer -----------------------------------------------------------

    private inline fun links(c: Canvas, hw: Float, hh: Float, baseY: Float = 0f, cx: Float = 0f, malen: () -> Unit) =
        PaintKit.linkeSeite(c, cx, baseY, hw, hh, malen)

    private inline fun rechts(c: Canvas, hw: Float, hh: Float, baseY: Float = 0f, cx: Float = 0f, malen: () -> Unit) =
        PaintKit.rechteSeite(c, cx, baseY, hw, hh, malen)

    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, farbe: Int) =
        c.drawRoundRect(l, t, r, b, radius, radius, PaintKit.solid(farbe))

    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, farbe: Int) =
        c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, PaintKit.solid(farbe))

    /** Rundstab zwischen zwei Punkten: dunkler Kern, heller Glanzstreifen. */
    private fun stab(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, dicke: Float, farbe: Int) {
        c.drawLine(x0, y0, x1, y1, PaintKit.line(PaintKit.kalt(farbe, 0.62f, 6), dicke))
        c.drawLine(x0 + dicke * 0.12f, y0, x1 + dicke * 0.12f, y1, PaintKit.line(PaintKit.warm(farbe, 1.0f), dicke * 0.62f))
        c.drawLine(x0 + dicke * 0.2f, y0, x1 + dicke * 0.2f, y1, PaintKit.line(PaintKit.warm(farbe, 1.4f, 14), dicke * 0.2f))
    }

    private fun quer(r: Float, farbe: Int, dunkel: Float = 0.6f, hell: Float = 1.28f) =
        PaintKit.verlauf(-r, 0f, r, 0f, PaintKit.kalt(farbe, dunkel), PaintKit.warm(farbe, hell, 14))

    private fun puls(timeMs: Long, min: Int, max: Int, tempo: Float = 350f): Int =
        (min + (max - min) * (sin(timeMs / tempo) + 1f) / 2f).toInt()

    // ---- Möbel und Behälter --------------------------------------------------------

    private fun kiste(c: Canvas, farbe: Int, offen: Boolean) {
        val hw = TW * 0.29f; val hh = TH * 0.29f; val h = TH * 0.66f
        PaintKit.cube(c, 0f, 0f, hw, hh, h, farbe)
        fun seite(f: Float) {
            val fuge = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.32f), 170), 1.4f)
            for (i in 1..3) c.drawLine(0f, -h * i / 4f, hw, -h * i / 4f, fuge)
            val leiste = PaintKit.shade(farbe, f)
            // Rahmen und Strebe, mit Schattenkante
            c.drawLine(4f, -5f, hw - 4f, -h + 5f, PaintKit.line(PaintKit.shade(leiste, 0.62f), 7f))
            c.drawLine(4f, -6.2f, hw - 4f, -h + 3.8f, PaintKit.line(leiste, 5f))
            for (x in floatArrayOf(0f, hw - 6.5f)) {
                c.drawRect(x, -h, x + 6.5f, 0f, PaintKit.solid(leiste))
                c.drawRect(x + 6.5f, -h, x + 7.6f, 0f, PaintKit.solid(PaintKit.withAlpha(DUNKEL, 90)))
                for (y in floatArrayOf(-4f, -h + 4f)) c.drawCircle(x + 3.2f, y, 1.1f, PaintKit.solid(PaintKit.shade(farbe, 0.35f)))
            }
        }
        links(c, hw, hh) { seite(0.78f) }
        rechts(c, hw, hh) { seite(1.16f) }
        if (offen) {
            c.drawPath(PaintKit.diamond(0f, -h, hw * 0.86f, hh * 0.86f), PaintKit.solid(DUNKEL))
            c.drawPath(PaintKit.poly(-hw * 0.7f, -h + 1f, 0f, -h + hh * 0.72f, hw * 0.7f, -h + 1f, 0f, -h - hh * 0.2f), PaintKit.solid(0xFF8C7434.toInt()))
            // Deckel lehnt dahinter
            c.drawPath(PaintKit.poly(-hw, -h, 0f, -h - hh, 0f, -h - hh - TH * 0.5f, -hw, -h - TH * 0.5f), PaintKit.verlauf(-hw, 0f, 0f, 0f, PaintKit.shade(farbe, 0.6f), PaintKit.shade(farbe, 0.9f)))
        } else {
            PaintKit.flaeche(c, 0f, -h, hw, hh) {
                val fuge = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(farbe, 0.5f), 150))
                for (i in 1..3) c.drawRect(i / 4f - 0.01f, 0f, i / 4f + 0.01f, 1f, fuge)
                c.drawRect(0f, 0.10f, 1f, 0.22f, PaintKit.solid(PaintKit.shade(farbe, 1.42f)))
                c.drawRect(0f, 0.78f, 1f, 0.90f, PaintKit.solid(PaintKit.shade(farbe, 1.42f)))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, farbe, 2.2f)
    }

    private fun truhe(c: Canvas, farbe: Int, offen: Boolean) {
        val hw = TW * 0.31f; val hh = TH * 0.31f; val h = TH * 0.44f
        val eisen = PaintKit.shade(EISEN, 0.8f)
        PaintKit.cube(c, 0f, 0f, hw, hh, h, farbe)
        fun planken() {
            val fuge = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.32f), 170), 1.3f)
            for (i in 1..2) c.drawLine(0f, -h * i / 3f, hw, -h * i / 3f, fuge)
        }
        links(c, hw, hh) { planken(); for (x in floatArrayOf(0f, hw - 5f)) c.drawRect(x, -h, x + 5f, 0f, PaintKit.solid(PaintKit.shade(eisen, 0.8f))) }
        rechts(c, hw, hh) {
            planken()
            for (x in floatArrayOf(0f, hw * 0.24f, hw * 0.68f, hw - 5f)) c.drawRect(x, -h, x + 5f, 0f, PaintKit.solid(PaintKit.shade(eisen, 1.25f)))
        }
        // Deckel: Profil der Wölbung auf der linken Seite, nach rechts hinten gezogen
        val ax = -hw; val ay = -h; val fx = 0f; val fy = -h + hh
        val wx = hw; val wy = -hh // Zugrichtung
        val kx = (ax + fx) / 2f; val ky = (ay + fy) / 2f - TH * 0.58f
        val mx = (ax + 2 * kx + fx) / 4f; val my = (ay + 2 * ky + fy) / 4f
        if (offen) {
            c.drawPath(PaintKit.diamond(0f, -h, hw * 0.90f, hh * 0.90f), PaintKit.solid(DUNKEL))
            // Mit Stoff ausgeschlagen — ob etwas drinliegt, zeigt allein das Funkeln
            c.drawPath(PaintKit.poly(-hw * 0.72f, -h + 2f, 0f, -h + hh * 0.76f, hw * 0.72f, -h + 2f, 0f, -h - hh * 0.10f), PaintKit.verlauf(-hw, 0f, hw, 0f, 0xFF4A1A22.toInt(), 0xFF8E3240.toInt()))
            val innen = PaintKit.poly(ax, ay, ax + wx, ay + wy, ax + wx, ay + wy - TH * 0.50f, ax, ay - TH * 0.50f)
            c.drawPath(innen, PaintKit.verlauf(0f, ay - TH * 0.5f, 0f, ay, PaintKit.shade(farbe, 0.95f), PaintKit.shade(farbe, 0.45f)))
            c.drawPath(innen, PaintKit.line(eisen, 3f))
            return
        }
        c.drawPath(
            Path().apply { moveTo(ax, ay); quadTo(kx, ky, fx, fy); close() },
            PaintKit.verlauf(0f, my, 0f, fy, PaintKit.kalt(farbe, 0.86f), PaintKit.kalt(farbe, 0.58f)),
        )
        fun vorderbogen(s: Float) = Path().apply {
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
            PaintKit.verlauf(0f, my + wy, 0f, fy, PaintKit.warm(farbe, 1.45f, 18), PaintKit.warm(farbe, 0.92f)),
        )
        for (s in floatArrayOf(0.05f, 0.30f, 0.74f, 0.96f)) c.drawPath(vorderbogen(s), PaintKit.line(PaintKit.shade(eisen, 1.3f), 5f))
        c.drawLine(fx, fy, fx + wx, fy + wy, PaintKit.line(PaintKit.shade(eisen, 1.1f), 3.4f))
        rechts(c, hw, hh) {
            rr(c, hw * 0.40f, -h - 5f, hw * 0.62f, -h + 12f, 2.5f, PaintKit.shade(PaintKit.GOLD, 0.62f))
            rr(c, hw * 0.41f, -h - 5f, hw * 0.62f, -h + 10.6f, 2.5f, PaintKit.GOLD)
            c.drawCircle(hw * 0.515f, -h + 1f, 2f, PaintKit.solid(DUNKEL))
            c.drawRect(hw * 0.515f - 0.9f, -h + 1f, hw * 0.515f + 0.9f, -h + 6.5f, PaintKit.solid(DUNKEL))
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, farbe, 2f)
    }

    private fun fass(c: Canvas, farbe: Int) {
        val r = TW * 0.195f; val bauch = TW * 0.245f; val h = TH * 0.88f
        val form = Path().apply {
            moveTo(-r, -h)
            quadTo(-bauch * 1.12f, -h * 0.5f, -r, 0f)
            quadTo(-r * 0.9f, r * 0.5f, 0f, r * 0.5f)
            quadTo(r * 0.9f, r * 0.5f, r, 0f)
            quadTo(bauch * 1.12f, -h * 0.5f, r, -h)
            close()
        }
        c.drawPath(form, PaintKit.verlauf(-bauch, 0f, bauch * 0.5f, 0f, PaintKit.kalt(farbe, 0.46f), PaintKit.warm(farbe, 1.26f, 18)))
        c.drawPath(form, PaintKit.verlauf(bauch * 0.5f, 0f, bauch, 0f, 0x00100818, 0x78100818))
        c.save()
        c.clipPath(form)
        val daube = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.34f), 150), 1.3f)
        for (k in -3..3) {
            val u = sin(k * 0.42f)
            c.drawPath(Path().apply { moveTo(u * r, -h); quadTo(u * bauch * 1.12f, -h * 0.5f, u * r, r * 0.5f) }, daube)
        }
        // Eisenreifen folgen der Rundung
        for ((y, br) in listOf(-h * 0.86f to r * 1.02f, -h * 0.62f to bauch, -h * 0.28f to bauch, -h * 0.05f to r * 1.02f)) {
            c.drawPath(Path().apply { moveTo(-br * 1.1f, y); quadTo(0f, y + br * 0.95f, br * 1.1f, y) }, PaintKit.line(PaintKit.shade(EISEN, 0.62f), 6.2f))
            c.drawPath(Path().apply { moveTo(-br * 0.1f, y + br * 0.44f); quadTo(br * 0.5f, y + br * 0.42f, br * 0.9f, y + br * 0.12f) }, PaintKit.line(PaintKit.shade(EISEN, 1.55f), 2f))
        }
        c.restore()
        oval(c, 0f, -h, r, r * 0.5f, PaintKit.shade(farbe, 0.62f))
        c.drawOval(-r * 0.86f, -h - r * 0.40f, r * 0.86f, -h + r * 0.44f, quer(r, farbe, 0.86f, 1.34f))
        for (k in -2..2) c.drawLine(k * r * 0.3f - 5f, -h - r * 0.34f * (1f - k * k * 0.1f), k * r * 0.3f + 5f, -h + r * 0.38f * (1f - k * k * 0.1f), daube)
    }

    private fun regal(c: Canvas, farbe: Int) {
        val hw = TW * 0.30f; val hh = TH * 0.30f; val h = TH * 1.62f
        PaintKit.cube(c, 0f, 0f, hw, hh, h, PaintKit.shade(farbe, 0.92f))
        links(c, hw, hh) {
            val fuge = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.3f), 130), 1.2f)
            c.drawLine(hw * 0.5f, -h, hw * 0.5f, 0f, fuge)
        }
        rechts(c, hw, hh) {
            c.drawRect(3.5f, -h + 5f, hw - 3.5f, -5f, PaintKit.verlauf(0f, -h, 0f, 0f, PaintKit.shade(farbe, 0.34f), PaintKit.shade(farbe, 0.24f)))
            val bunt = intArrayOf(0xFF9C3B2E.toInt(), 0xFF2F6A58.toInt(), 0xFFC79A3E.toInt(), 0xFF3B568C.toInt(), 0xFF7B4A76.toInt(), 0xFFB8A488.toInt())
            val fach = (h - 10f) / 4f
            for (reihe in 0..3) {
                val boden = -5f - reihe * fach
                var x = 5.5f
                var i = reihe * 3
                while (x < hw - 8f) {
                    val breite = 3.2f + (i * 7 % 5) * 0.6f
                    val hoch = fach * (0.52f + (i * 5 % 4) * 0.09f)
                    if ((i * 11 + reihe) % 7 == 0) {
                        // Ein Krug zwischen den Büchern
                        oval(c, x + 4f, boden - 6.5f, 4.2f, 5.6f, PaintKit.warm(0xFF9A7A56.toInt(), 1.1f))
                        c.drawRect(x + 2.2f, boden - 14f, x + 5.8f, boden - 10f, PaintKit.solid(0xFF7A5E40.toInt()))
                        x += 9.5f
                    } else {
                        val f = bunt[(i * 3 + reihe) % bunt.size]
                        c.drawRect(x, boden - hoch, x + breite, boden - 1.5f, PaintKit.verlauf(x, 0f, x + breite, 0f, PaintKit.shade(f, 0.72f), PaintKit.warm(f, 1.2f)))
                        c.drawRect(x, boden - hoch * 0.82f, x + breite, boden - hoch * 0.74f, PaintKit.solid(PaintKit.withAlpha(PaintKit.GOLD, 190)))
                        x += breite + 0.7f
                    }
                    i++
                }
                c.drawRect(2.5f, boden - 1.5f, hw - 2.5f, boden + 2f, PaintKit.solid(PaintKit.warm(farbe, 1.2f)))
                c.drawRect(3.5f, boden + 2f, hw - 3.5f, boden + 6f, PaintKit.solid(0x60100810))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, farbe, 2.2f)
    }

    /** Tischplatte mit Dicke, leicht überstehend. */
    private fun platte(c: Canvas, y: Float, hw: Float, hh: Float, dicke: Float, farbe: Int) {
        PaintKit.cube(c, 0f, y, hw, hh, dicke, farbe)
        PaintKit.flaeche(c, 0f, y - dicke, hw, hh) {
            val fuge = PaintKit.solid(PaintKit.withAlpha(PaintKit.shade(farbe, 0.55f), 130))
            for (i in 1..3) c.drawRect(0f, i / 4f - 0.008f, 1f, i / 4f + 0.008f, fuge)
        }
    }

    private fun tisch(c: Canvas, farbe: Int) {
        val y = -TH * 0.46f
        val hw = TW * 0.35f; val hh = TH * 0.35f
        for ((x, yy) in listOf(0f to -hh * 0.72f, -hw * 0.76f to 0f, hw * 0.76f to 0f, 0f to hh * 0.74f)) {
            c.drawRect(x - 3.4f, y + yy, x + 3.4f, yy + 2f, PaintKit.verlauf(x - 3.4f, 0f, x + 3.4f, 0f, PaintKit.kalt(farbe, 0.42f), PaintKit.warm(farbe, 0.88f)))
        }
        PaintKit.fleck(c, 0f, 2f, hw * 0.9f, hh * 0.9f, 0x46080510)
        platte(c, y, hw, hh, TH * 0.085f, farbe)
        val oben = y - TH * 0.085f
        // Teller und Becher
        oval(c, -hw * 0.18f, oben + hh * 0.10f, 11f, 5.6f, 0xFF8E8578.toInt())
        oval(c, -hw * 0.18f, oben + hh * 0.07f, 10.4f, 5.2f, 0xFFE2D8C4.toInt())
        oval(c, -hw * 0.18f, oben + hh * 0.09f, 6.6f, 3.2f, 0xFFC9BDA6.toInt())
        c.save()
        c.translate(hw * 0.28f, oben - hh * 0.10f)
        PaintKit.mantel(c, 0f, -12f, 0f, 4.8f, 4.2f, 0xFF9C8A6C.toInt())
        oval(c, 0f, -12f, 4.8f, 2.3f, 0xFF4A3220.toInt())
        c.restore()
    }

    private fun stuhl(c: Canvas, farbe: Int) {
        val hw = TW * 0.155f; val hh = TH * 0.155f; val sitz = -TH * 0.36f
        val bein = PaintKit.line(PaintKit.shade(farbe, 0.58f), 3.8f)
        for ((x, y) in listOf(0f to -hh, -hw to 0f, hw to 0f, 0f to hh)) c.drawLine(x * 0.84f, sitz + y, x * 0.9f, y, bein)
        // Lehne an der hinteren linken Kante
        val lehne = PaintKit.poly(-hw, sitz, 0f, sitz - hh, 0f, sitz - hh - TH * 0.56f, -hw, sitz - TH * 0.56f)
        c.drawPath(lehne, PaintKit.verlauf(-hw, 0f, 0f, 0f, PaintKit.warm(farbe, 0.70f), PaintKit.warm(farbe, 1.05f)))
        c.drawPath(lehne, PaintKit.line(PaintKit.shade(farbe, 0.5f), 1.6f))
        c.drawLine(-hw * 0.66f, sitz - TH * 0.50f, -hw * 0.66f, sitz - TH * 0.10f, PaintKit.line(PaintKit.shade(farbe, 0.5f), 2f))
        c.drawLine(-hw * 0.33f, sitz - TH * 0.55f, -hw * 0.33f, sitz - TH * 0.16f, PaintKit.line(PaintKit.shade(farbe, 0.5f), 2f))
        PaintKit.cube(c, 0f, sitz + 2f, hw, hh, TH * 0.09f, farbe)
    }

    private fun bett(c: Canvas, farbe: Int) {
        val hw = TW * 0.38f; val hh = TH * 0.38f; val rahmen = TH * 0.24f
        // Kopfteil hinten links
        val kopf = PaintKit.poly(-hw, -rahmen, 0f, -rahmen - hh, 0f, -TH * 0.86f - hh, -hw, -TH * 0.86f)
        c.drawPath(kopf, PaintKit.verlauf(-hw, 0f, 0f, 0f, PaintKit.warm(HOLZ, 0.62f), PaintKit.warm(HOLZ, 1.02f)))
        c.drawPath(kopf, PaintKit.line(PaintKit.shade(HOLZ, 0.5f), 2f))
        PaintKit.cube(c, 0f, 0f, hw, hh, rahmen, HOLZ)
        // Matratze und Decke mit umgeschlagenem Rand
        val m = -rahmen - TH * 0.11f
        PaintKit.cube(c, 0f, -rahmen + 1f, hw * 0.95f, hh * 0.95f, TH * 0.12f, 0xFFE8E0D0.toInt())
        PaintKit.flaeche(c, 0f, m, hw * 0.95f, hh * 0.95f) {
            c.drawRect(0.36f, 0f, 1f, 1f, PaintKit.verlauf(0.36f, 0f, 1f, 0f, PaintKit.warm(farbe, 0.96f), PaintKit.warm(farbe, 1.22f, 16)))
            c.drawRect(0.30f, 0f, 0.40f, 1f, PaintKit.solid(PaintKit.warm(farbe, 1.5f, 22)))
            val falte = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbe, 0.42f), 110), 0.022f)
            c.drawLine(0.46f, 0.18f, 0.94f, 0.28f, falte)
            c.drawLine(0.44f, 0.60f, 0.88f, 0.52f, falte)
            c.drawLine(0.56f, 0.86f, 0.96f, 0.80f, falte)
            c.drawRoundRect(0.045f, 0.16f, 0.27f, 0.86f, 0.10f, 0.10f, PaintKit.solid(0xFFB8AE9E.toInt()))
            c.drawRoundRect(0.035f, 0.13f, 0.26f, 0.83f, 0.10f, 0.10f, PaintKit.solid(0xFFFBF6EA.toInt()))
        }
        // Decke hängt vorn über den Rand
        val dw = hw * 0.95f; val dh = hh * 0.95f
        rechts(c, dw, dh, -rahmen + 1f) { c.drawRect(0f, -TH * 0.12f, dw, 3f, PaintKit.verlauf(0f, -TH * 0.12f, 0f, 3f, PaintKit.warm(farbe, 1.0f), PaintKit.warm(farbe, 0.68f))) }
        links(c, dw, dh, -rahmen + 1f) { c.drawRect(dw * 0.36f, -TH * 0.12f, dw, 3f, PaintKit.verlauf(0f, -TH * 0.12f, 0f, 3f, PaintKit.kalt(farbe, 0.74f), PaintKit.kalt(farbe, 0.48f))) }
    }

    // ---- Feuer und Technik -----------------------------------------------------------

    private fun ofen(c: Canvas, farbe: Int) {
        val guss = PaintKit.mix(0xFF3E4046.toInt(), farbe, 0.28f)
        val hw = TW * 0.27f; val hh = TH * 0.27f; val h = TH * 0.80f
        // Rohr zuerst, es steht hinten
        PaintKit.cylinder(c, 0f, -h - hh * 0.35f, TW * 0.055f, TH * 0.80f, PaintKit.shade(guss, 0.9f))
        PaintKit.mantel(c, 0f, -h - hh * 0.35f - TH * 0.42f, -h - hh * 0.35f - TH * 0.34f, TW * 0.068f, TW * 0.068f, PaintKit.shade(guss, 1.15f))
        for ((x, y) in listOf(-hw * 0.86f to 0f, hw * 0.86f to 0f, 0f to hh * 0.86f)) c.drawRect(x - 3.5f, y - 8f, x + 3.5f, y + 2f, PaintKit.solid(PaintKit.shade(guss, 0.5f)))
        PaintKit.cube(c, 0f, -6f, hw, hh, h - 6f, guss)
        PaintKit.cube(c, 0f, -h + 1f, hw * 1.08f, hh * 1.08f, 5f, PaintKit.shade(guss, 1.12f))
        PaintKit.flaeche(c, 0f, -h - 4f, hw, hh) {
            c.drawCircle(0.62f, 0.60f, 0.20f, PaintKit.line(PaintKit.shade(guss, 0.5f), 0.05f))
            c.drawCircle(0.62f, 0.60f, 0.09f, PaintKit.line(PaintKit.shade(guss, 0.5f), 0.04f))
        }
        rechts(c, hw, hh, -6f) {
            rr(c, hw * 0.16f, -h * 0.74f, hw * 0.86f, -h * 0.24f, 4f, PaintKit.shade(guss, 1.45f))
            rr(c, hw * 0.22f, -h * 0.70f, hw * 0.80f, -h * 0.28f, 3f, 0xFF160C0A.toInt())
            rr(c, hw * 0.22f, -h * 0.17f, hw * 0.80f, -h * 0.07f, 2f, PaintKit.shade(guss, 0.55f))
            c.drawCircle(hw * 0.80f, -h * 0.49f, 2.4f, PaintKit.solid(PaintKit.GOLD))
        }
        links(c, hw, hh, -6f) { for (k in 0..2) c.drawRect(hw * 0.2f, -h * (0.30f + k * 0.14f), hw * 0.8f, -h * (0.27f + k * 0.14f), PaintKit.solid(PaintKit.shade(guss, 0.42f))) }
        PaintKit.cubeEdges(c, 0f, -6f, hw, hh, h - 6f, guss, 2f)
    }

    private val kaminHw = TW * 0.36f
    private val kaminHh = TH * 0.36f
    private val kaminH = TH * 1.72f

    private fun kaminOeffnung(rand: Float) = Path().apply {
        val l = kaminHw * 0.15f - rand
        val r = kaminHw * 0.85f + rand
        val oben = -kaminH * 0.50f - rand
        moveTo(l, -3f)
        lineTo(l, oben * 0.66f)
        quadTo(l, oben, (l + r) / 2f, oben)
        quadTo(r, oben, r, oben * 0.66f)
        lineTo(r, -3f)
        close()
    }

    private fun kamin(c: Canvas, farbe: Int) {
        val stein = PaintKit.mix(0xFF8E8078.toInt(), farbe, 0.20f)
        /** Mauerwerk auf einer Seitenfläche der Breite [b] und Höhe [h]. */
        fun mauer(b: Float, h: Float, salz: Int, ton: (Float) -> Int) {
            val lagen = (h / 13f).toInt()
            val reihe = h / lagen
            for (z in 0 until lagen) {
                var x = if (z % 2 == 0) 0f else -8f
                var i = 0
                while (x < b) {
                    val lang = 14f + ((i * 7 + z * 5 + salz) % 4) * 2.4f
                    val l = maxOf(0f, x) + 0.9f
                    val r = minOf(b, x + lang) - 0.9f
                    if (r - l > 1.5f) rr(c, l, -(z + 1) * reihe + 0.9f, r, -z * reihe - 0.9f, 1.8f, ton(0.78f + ((i * 11 + z * 13 + salz) % 5) * 0.085f))
                    x += lang
                    i++
                }
            }
        }
        val kuehl = { f: Float -> PaintKit.kalt(stein, f * 0.78f, 8) }
        val warm = { f: Float -> PaintKit.warm(stein, f * 1.08f, 8) }
        val unten = kaminH * 0.62f
        PaintKit.cube(c, 0f, 0f, kaminHw, kaminHh, unten, PaintKit.shade(stein, 0.55f))
        links(c, kaminHw, kaminHh) { mauer(kaminHw, unten, 3, kuehl) }
        rechts(c, kaminHw, kaminHh) {
            mauer(kaminHw, unten, 0, warm)
            c.drawPath(kaminOeffnung(5f), PaintKit.solid(PaintKit.warm(stein, 1.28f)))
            c.drawPath(kaminOeffnung(0f), PaintKit.solid(0xFF140807.toInt()))
            // Kaltes Holz liegt immer bereit
            c.drawLine(kaminHw * 0.24f, -6f, kaminHw * 0.76f, -10f, PaintKit.line(0xFF4A2A18.toInt(), 7f))
            c.drawLine(kaminHw * 0.27f, -11f, kaminHw * 0.74f, -6f, PaintKit.line(0xFF5E3A20.toInt(), 6f))
        }
        // Sims aus Holz, darauf der schmalere Abzug
        val sims = TH * 0.11f
        PaintKit.cube(c, 0f, -unten, kaminHw * 1.10f, kaminHh * 1.10f, sims, PaintKit.warm(HOLZ, 0.95f))
        val hw = kaminHw * 0.74f; val hh = kaminHh * 0.74f
        val fuss = -unten - sims
        val hoch = kaminH - unten - sims
        PaintKit.fleck(c, -6f, fuss + 2f, hw * 1.3f, hh * 1.3f, 0x8C080510.toInt())
        PaintKit.cube(c, 0f, fuss, hw, hh, hoch, PaintKit.shade(stein, 0.55f))
        links(c, hw, hh, fuss) { mauer(hw, hoch, 5, kuehl) }
        rechts(c, hw, hh, fuss) { mauer(hw, hoch, 2, warm) }
        PaintKit.cube(c, 0f, fuss - hoch, hw * 1.12f, hh * 1.12f, 5f, PaintKit.shade(stein, 1.04f))
        PaintKit.flaeche(c, 0f, fuss - hoch - 5f, hw, hh) { c.drawRect(0.24f, 0.24f, 0.76f, 0.76f, PaintKit.solid(0xFF1E1614.toInt())) }
    }

    /** Lodernde Flammen mit Fuß bei ([x], [y]), in einem Bereich [breite] × [hoehe]. */
    private fun flammen(c: Canvas, x: Float, y: Float, breite: Float, hoehe: Float, timeMs: Long) {
        PaintKit.fleck(c, x, y - hoehe * 0.2f, breite * 0.8f, hoehe * 0.8f, 0xB4FF7A1E.toInt())
        for (i in FLAMMEN.indices step 4) {
            val dx = FLAMMEN[i] * breite
            val gr = FLAMMEN[i + 1]
            val ho = hoehe * gr * (1f + 0.13f * sin(timeMs / 95f + i * 2.1f) + 0.06f * sin(timeMs / 41f + i))
            val b = breite * FLAMMEN[i + 2]
            val weh = sin(timeMs / 140f + i * 1.3f) * breite * 0.06f
            c.drawPath(
                Path().apply {
                    moveTo(x + dx - b, y)
                    cubicTo(x + dx - b * 1.4f, y - ho * 0.5f, x + dx + weh * 0.3f, y - ho * 0.6f, x + dx + weh, y - ho)
                    cubicTo(x + dx + b * 0.6f + weh * 0.4f, y - ho * 0.6f, x + dx + b * 1.6f, y - ho * 0.42f, x + dx + b, y)
                    close()
                },
                PaintKit.solid(FLAMMENFARBE[FLAMMEN[i + 3].toInt()]),
            )
        }
    }

    // je Zunge: Versatz, Höhe, halbe Breite, Farbe
    private val FLAMMEN = floatArrayOf(
        -0.26f, 0.62f, 0.17f, 0f, 0.27f, 0.70f, 0.17f, 0f, 0.02f, 0.98f, 0.24f, 0f,
        -0.15f, 0.56f, 0.15f, 1f, 0.16f, 0.60f, 0.14f, 1f, 0.02f, 0.80f, 0.18f, 1f,
        0.00f, 0.54f, 0.13f, 2f, 0.02f, 0.32f, 0.09f, 3f,
    )
    private val FLAMMENFARBE = intArrayOf(0xFFF26A1B.toInt(), 0xFFFF9A2C.toInt(), 0xFFFFCB52.toInt(), 0xFFFFF2C0.toInt())

    private val terminalHw = TW * 0.23f
    private val terminalHh = TH * 0.23f
    private val terminalH = TH * 1.12f

    private fun terminal(c: Canvas, farbe: Int) {
        val blech = PaintKit.mix(0xFF59626E.toInt(), farbe, 0.35f)
        val hw = terminalHw; val hh = terminalHh; val h = terminalH
        PaintKit.cube(c, 0f, 0f, hw, hh, h, blech)
        PaintKit.cube(c, 0f, -h + 1f, hw * 1.06f, hh * 1.06f, 5f, PaintKit.shade(blech, 1.15f))
        rechts(c, hw, hh) {
            rr(c, hw * 0.10f, -h * 0.94f, hw * 0.92f, -h * 0.52f, 3.5f, PaintKit.shade(blech, 0.42f))
            rr(c, hw * 0.16f, -h * 0.915f, hw * 0.86f, -h * 0.545f, 2.5f, 0xFF0E1418.toInt())
            // Tastenreihen
            for (z in 0..2) for (i in 0..4) rr(c, hw * (0.14f + i * 0.15f), -h * (0.44f - z * 0.075f), hw * (0.25f + i * 0.15f), -h * (0.39f - z * 0.075f), 1f, PaintKit.shade(blech, 1.5f - z * 0.1f))
            rr(c, hw * 0.14f, -h * 0.20f, hw * 0.60f, -h * 0.08f, 1.5f, PaintKit.shade(blech, 0.5f))
        }
        links(c, hw, hh) {
            for (k in 0..4) c.drawRect(hw * 0.2f, -h * (0.34f + k * 0.07f), hw * 0.8f, -h * (0.315f + k * 0.07f), PaintKit.solid(PaintKit.shade(blech, 0.4f)))
            c.drawRect(hw * 0.2f, -h * 0.16f, hw * 0.45f, -h * 0.12f, PaintKit.solid(PaintKit.GOLD))
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw, hh, h, blech, 2f)
    }

    private val konsoleHw = TW * 0.33f
    private val konsoleHh = TH * 0.33f
    private val konsoleH = TH * 0.52f

    private fun konsole(c: Canvas, farbe: Int) {
        val blech = PaintKit.mix(0xFF59626E.toInt(), farbe, 0.35f)
        val hw = konsoleHw; val hh = konsoleHh; val h = konsoleH
        PaintKit.cube(c, 0f, 0f, hw * 0.92f, hh * 0.92f, h * 0.8f, PaintKit.shade(blech, 0.8f))
        PaintKit.cube(c, 0f, -h * 0.72f, hw, hh, h * 0.28f, blech)
        rechts(c, hw * 0.92f, hh * 0.92f) {
            rr(c, hw * 0.10f, -h * 0.60f, hw * 0.44f, -h * 0.14f, 2f, PaintKit.shade(blech, 0.6f))
            rr(c, hw * 0.50f, -h * 0.60f, hw * 0.84f, -h * 0.14f, 2f, PaintKit.shade(blech, 0.6f))
        }
        PaintKit.flaeche(c, 0f, -h, hw, hh) {
            c.drawRoundRect(0.07f, 0.07f, 0.93f, 0.93f, 0.05f, 0.05f, PaintKit.solid(PaintKit.shade(blech, 0.50f)))
            c.drawRoundRect(0.14f, 0.14f, 0.52f, 0.86f, 0.03f, 0.03f, PaintKit.solid(0xFF0E1418.toInt()))
            for (z in 0..2) {
                c.drawRect(0.60f, 0.20f + z * 0.13f, 0.88f, 0.225f + z * 0.13f, PaintKit.solid(PaintKit.shade(blech, 0.25f)))
                c.drawCircle(0.66f + z * 0.08f, 0.212f + z * 0.13f, 0.038f, PaintKit.solid(PaintKit.GOLD))
            }
        }
        PaintKit.cubeEdges(c, 0f, 0f, hw * 0.92f, hh * 0.92f, h * 0.72f, blech, 2f)
    }

    private fun hebel(c: Canvas, farbe: Int, an: Boolean) {
        val metall = PaintKit.mix(EISEN, farbe, 0.3f)
        PaintKit.cube(c, 0f, 0f, TW * 0.16f, TH * 0.16f, TH * 0.20f, metall)
        PaintKit.flaeche(c, 0f, -TH * 0.20f, TW * 0.16f, TH * 0.16f) { c.drawRoundRect(0.12f, 0.40f, 0.88f, 0.60f, 0.08f, 0.08f, PaintKit.solid(DUNKEL)) }
        val s = if (an) 1f else -1f
        stab(c, 0f, -TH * 0.19f, s * TW * 0.13f, -TH * (if (an) 0.66f else 0.86f), 5.5f, 0xFF9AA2AA.toInt())
        val kx = s * TW * 0.135f; val ky = -TH * (if (an) 0.69f else 0.89f)
        c.drawCircle(kx, ky, 7f, PaintKit.verlauf(kx - 7f, 0f, kx + 7f, 0f, 0xFF8A1E18.toInt(), 0xFFF0604A.toInt()))
        c.drawCircle(kx + 2f, ky - 2.4f, 1.8f, PaintKit.solid(0xC8FFFFFF.toInt()))
    }

    private fun rohr(c: Canvas, farbe: Int) {
        val metall = PaintKit.mix(0xFFA0704A.toInt(), farbe, 0.45f)
        val r = TW * 0.085f
        PaintKit.mantel(c, 0f, -TH * 0.10f, 0f, r * 1.45f, r * 1.45f, PaintKit.shade(metall, 0.8f))
        PaintKit.mantel(c, 0f, -TH * 1.22f, -TH * 0.10f, r, r, metall)
        // Bogen nach rechts mit Flansch
        c.drawPath(
            Path().apply {
                moveTo(-r, -TH * 1.20f)
                cubicTo(-r, -TH * 1.72f, r * 1.2f, -TH * 1.72f, TW * 0.20f, -TH * 1.72f)
                lineTo(TW * 0.20f, -TH * 1.72f + r * 2f)
                cubicTo(r * 1.6f, -TH * 1.72f + r * 2f, r, -TH * 1.44f, r, -TH * 1.20f)
                close()
            },
            PaintKit.verlauf(0f, -TH * 1.72f, 0f, -TH * 1.20f, PaintKit.warm(metall, 1.35f, 16), PaintKit.kalt(metall, 0.66f)),
        )
        rr(c, TW * 0.185f, -TH * 1.79f, TW * 0.235f, -TH * 1.72f + r * 2.4f, 2f, PaintKit.shade(metall, 0.78f))
        oval(c, TW * 0.235f, -TH * 1.72f + r, r * 0.42f, r * 1.08f, 0xFF1C1412.toInt())
        for (y in floatArrayOf(-0.34f, -1.02f)) PaintKit.mantel(c, 0f, TH * y - 7f, TH * y, r * 1.28f, r * 1.28f, PaintKit.shade(metall, 0.92f))
        // Handrad
        c.drawLine(r * 0.5f, -TH * 0.68f, r * 2.0f, -TH * 0.62f, PaintKit.line(PaintKit.shade(EISEN, 1.2f), 4f))
        c.drawOval(r * 1.25f, -TH * 0.82f, r * 2.75f, -TH * 0.42f, PaintKit.line(0xFFB03A2C.toInt(), 4.4f))
        c.drawLine(r * 2.0f, -TH * 0.80f, r * 2.0f, -TH * 0.44f, PaintKit.line(0xFF8A2A20.toInt(), 2.6f))
    }

    private fun lampe(c: Canvas, farbe: Int, an: Boolean) {
        val metall = PaintKit.mix(0xFF6A5A48.toInt(), farbe, 0.35f)
        oval(c, 0f, 0f, 15f, 7.5f, PaintKit.shade(metall, 0.55f))
        c.drawOval(-13.5f, -9f, 13.5f, 4f, quer(13f, metall))
        stab(c, 0f, -4f, 0f, -TH * 1.16f, 6f, metall)
        c.drawCircle(0f, -TH * 0.6f, 4.6f, quer(5f, metall, 0.7f, 1.5f))
        // Laterne mit vier Streben
        val u = -TH * 1.16f; val o = -TH * 1.66f
        c.drawPath(PaintKit.poly(-9f, u, 9f, u, 12f, o, -12f, o), if (an) PaintKit.verlauf(0f, o, 0f, u, 0xFFFFC35A.toInt(), 0xFFFFF4CC.toInt()) else PaintKit.verlauf(-12f, 0f, 12f, 0f, 0xFF3A4048.toInt(), 0xFF6E7A86.toInt()))
        val strebe = PaintKit.line(PaintKit.shade(metall, 0.6f), 2.4f)
        c.drawLine(-9f, u, -12f, o, strebe)
        c.drawLine(9f, u, 12f, o, strebe)
        c.drawLine(0f, u, 0f, o, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(metall, 0.6f), 150), 1.6f))
        rr(c, -11f, u - 1f, 11f, u + 4f, 2f, PaintKit.shade(metall, 0.8f))
        c.drawPath(PaintKit.poly(-15f, o, 15f, o, 4f, o - 11f, -4f, o - 11f), quer(14f, metall, 0.6f, 1.35f))
        c.drawCircle(0f, o - 13f, 3f, PaintKit.solid(PaintKit.warm(metall, 1.2f)))
    }

    private fun kessel(c: Canvas, farbe: Int) {
        val guss = 0xFF34363C.toInt()
        val r = TW * 0.215f
        for (s in intArrayOf(-1, 1)) c.drawLine(s * r * 0.62f, -10f, s * r * 0.78f, 4f, PaintKit.line(PaintKit.shade(guss, 0.7f), 5f))
        c.drawLine(0f, -4f, 0f, 10f, PaintKit.line(PaintKit.shade(guss, 0.85f), 5f))
        c.drawPath(
            Path().apply {
                moveTo(-r * 0.92f, -TH * 0.66f)
                cubicTo(-r * 1.42f, -TH * 0.34f, -r * 0.85f, TH * 0.06f, 0f, TH * 0.06f)
                cubicTo(r * 0.85f, TH * 0.06f, r * 1.42f, -TH * 0.34f, r * 0.92f, -TH * 0.66f)
                close()
            },
            quer(r * 1.1f, guss, 0.55f, 2.0f),
        )
        oval(c, 0f, -TH * 0.66f, r * 1.06f, r * 0.50f, PaintKit.shade(guss, 1.6f))
        oval(c, 0f, -TH * 0.66f, r * 0.90f, r * 0.40f, PaintKit.shade(guss, 0.5f))
        c.drawOval(-r * 0.84f, -TH * 0.66f - r * 0.28f, r * 0.84f, -TH * 0.66f + r * 0.40f, quer(r, PaintKit.warm(farbe, 1.1f), 0.8f, 1.5f))
        for (s in intArrayOf(-1, 1)) c.drawCircle(s * r * 1.16f, -TH * 0.44f, 5f, PaintKit.line(PaintKit.shade(guss, 1.4f), 2.4f))
    }

    // ---- Stein und Schmuck ------------------------------------------------------------

    private fun statue(c: Canvas, farbe: Int) {
        val stein = PaintKit.mix(0xFFA09A90.toInt(), farbe, 0.20f)
        PaintKit.cube(c, 0f, 0f, TW * 0.23f, TH * 0.23f, TH * 0.18f, PaintKit.shade(stein, 0.85f))
        PaintKit.cube(c, 0f, -TH * 0.18f, TW * 0.185f, TH * 0.185f, TH * 0.20f, stein)
        val y = -TH * 0.38f
        // Gewand
        c.drawPath(
            Path().apply {
                moveTo(-13f, y + 3f)
                quadTo(-15f, y - 40f, -9f, y - 62f)
                quadTo(0f, y - 70f, 9f, y - 62f)
                quadTo(15f, y - 40f, 13f, y + 3f)
                quadTo(0f, y + 10f, -13f, y + 3f)
                close()
            },
            quer(14f, stein, 0.55f, 1.35f),
        )
        val falte = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(stein, 0.42f), 150), 1.5f)
        c.drawLine(-5f, y - 40f, -7f, y + 3f, falte)
        c.drawLine(1f, y - 36f, 1f, y + 5f, falte)
        c.drawLine(6f, y - 40f, 8f, y + 3f, falte)
        // Kopf mit Kapuze, Hände auf dem Schwertknauf
        c.drawPath(Path().apply { moveTo(-9f, y - 60f); quadTo(-12f, y - 84f, 0f, y - 85f); quadTo(12f, y - 84f, 9f, y - 60f); close() }, quer(10f, stein, 0.6f, 1.3f))
        oval(c, 2f, y - 71f, 5.6f, 7.6f, PaintKit.shade(stein, 0.62f))
        c.drawLine(4f, y - 44f, 4f, y + 2f, PaintKit.line(PaintKit.warm(stein, 1.35f), 3.2f))
        c.drawLine(-3f, y - 38f, 11f, y - 38f, PaintKit.line(PaintKit.shade(stein, 0.8f), 3.2f))
        oval(c, 4f, y - 45f, 5.4f, 3.8f, PaintKit.warm(stein, 1.18f))
        // Moos am Sockel
        for (k in 0..4) oval(c, -TW * 0.15f + k * 9f, -TH * 0.16f + (k * 7 % 5) * 1.6f, 4.5f, 2f, 0x826FA052.toInt())
    }

    private fun brunnen(c: Canvas, farbe: Int) {
        val stein = PaintKit.mix(0xFF928A80.toInt(), farbe, 0.22f)
        val r = TW * 0.285f; val h = TH * 0.44f
        val balken = 0xFF6B4526.toInt()
        // hintere Pfosten-Hälften verdeckt der Ring nicht — Pfosten stehen seitlich
        PaintKit.mantel(c, 0f, -h, 0f, r, r, stein)
        // Steinlagen im Ring
        for (lage in 0..2) {
            val y = -h + lage * h / 3f
            for (k in 0..8) {
                val w0 = PI.toFloat() * (k + (lage % 2) * 0.5f) / 9f
                val w1 = w0 + PI.toFloat() / 9f * 0.92f
                if (w1 > PI.toFloat()) continue
                val x0 = -cos(w0) * r; val x1 = -cos(w1) * r
                val y0 = sin(w0) * r * 0.5f; val y1 = sin(w1) * r * 0.5f
                val hell = 0.62f + (k / 9f) * 0.55f + ((k * 5 + lage * 3) % 4) * 0.05f
                c.drawPath(PaintKit.poly(x0, y + y0 + 1f, x1, y + y1 + 1f, x1, y + y1 + h / 3f - 1f, x0, y + y0 + h / 3f - 1f), PaintKit.solid(PaintKit.warm(stein, hell, 6)))
            }
        }
        oval(c, 0f, -h, r * 1.04f, r * 0.54f, PaintKit.warm(stein, 1.18f))
        oval(c, 0f, -h + 1f, r * 0.80f, r * 0.40f, 0xFF2A2622.toInt())
        c.drawOval(-r * 0.76f, -h + 5f - r * 0.30f, r * 0.76f, -h + 5f + r * 0.34f, PaintKit.verlauf(-r, 0f, r, 0f, 0xFF1D5874.toInt(), 0xFF5FB4CC.toInt()))
        // Gestell mit Dach, Winde und Eimer
        stab(c, -r * 0.88f, -h + 2f, -r * 0.88f, -TH * 1.42f, 6f, balken)
        stab(c, r * 0.88f, -h + 2f, r * 0.88f, -TH * 1.42f, 6f, balken)
        stab(c, -r * 0.95f, -TH * 1.16f, r * 0.95f, -TH * 1.16f, 5f, balken)
        c.drawLine(0f, -TH * 1.16f, 0f, -TH * 0.84f, PaintKit.line(0xFFC7A26A.toInt(), 2f))
        PaintKit.mantel(c, 0f, -TH * 0.84f, -TH * 0.66f, 6.6f, 5f, HOLZ)
        oval(c, 0f, -TH * 0.84f, 6.6f, 3f, 0xFF3A2416.toInt())
        val dach = 0xFF8A4A3A.toInt()
        c.drawPath(PaintKit.poly(-r * 1.22f, -TH * 1.36f, 0f, -TH * 1.92f, 0f, -TH * 1.44f), PaintKit.solid(PaintKit.kalt(dach, 0.66f)))
        c.drawPath(PaintKit.poly(r * 1.22f, -TH * 1.36f, 0f, -TH * 1.92f, 0f, -TH * 1.44f), PaintKit.solid(PaintKit.warm(dach, 1.16f)))
        c.drawPath(PaintKit.poly(-r * 1.22f, -TH * 1.36f, 0f, -TH * 1.44f, r * 1.22f, -TH * 1.36f, 0f, -TH * 1.24f), PaintKit.solid(PaintKit.shade(dach, 0.42f)))
    }

    private fun altar(c: Canvas, farbe: Int) {
        val stein = PaintKit.mix(0xFF9A9288.toInt(), farbe, 0.12f)
        val hw = TW * 0.34f; val hh = TH * 0.34f; val h = TH * 0.56f
        PaintKit.cube(c, 0f, 0f, hw * 1.06f, hh * 1.06f, 6f, PaintKit.shade(stein, 0.8f))
        PaintKit.cube(c, 0f, -6f, hw * 0.88f, hh * 0.88f, h - 12f, stein)
        PaintKit.cube(c, 0f, -h + 5f, hw, hh, 7f, PaintKit.shade(stein, 1.08f))
        // Tuch über der Mitte, fällt vorn rechts herunter
        PaintKit.flaeche(c, 0f, -h - 2f, hw, hh) {
            c.drawRect(0.30f, 0f, 0.70f, 1f, PaintKit.verlauf(0f, 0f, 0f, 1f, PaintKit.warm(farbe, 0.92f), PaintKit.warm(farbe, 1.25f, 16)))
            c.drawRect(0.30f, 0f, 0.335f, 1f, PaintKit.solid(PaintKit.GOLD))
            c.drawRect(0.665f, 0f, 0.70f, 1f, PaintKit.solid(PaintKit.GOLD))
        }
        links(c, hw, hh, -h + 5f) {
            c.drawRect(hw * 0.30f, -7f, hw * 0.70f, 17f, PaintKit.verlauf(0f, -7f, 0f, 17f, PaintKit.kalt(farbe, 0.80f), PaintKit.kalt(farbe, 0.52f)))
            c.drawRect(hw * 0.30f, 14f, hw * 0.70f, 17f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.75f)))
        }
        // Schale und zwei Kerzen
        oval(c, 0f, -h - 3f, 11f, 5f, PaintKit.shade(PaintKit.GOLD, 0.55f))
        c.drawOval(-11f, -h - 11f, 11f, -h - 1f, quer(11f, PaintKit.GOLD, 0.6f, 1.25f))
        oval(c, 0f, -h - 7f, 8.5f, 3.2f, 0xFF3A2A18.toInt())
        for (s in intArrayOf(-1, 1)) rr(c, s * hw * 0.62f - 3.2f, -h - 20f, s * hw * 0.62f + 3.2f, -h - 1f, 1.5f, 0xFFF2E8D0.toInt())
    }

    private fun kristall(c: Canvas, farbe: Int) {
        val k = PaintKit.mix(farbe, 0xFF6EC6FF.toInt(), 0.45f)
        // Felsiger Fuß
        c.drawPath(PaintKit.poly(-30f, 2f, -24f, -9f, -8f, -13f, 12f, -12f, 27f, -6f, 30f, 3f, 14f, 11f, -14f, 11f), PaintKit.verlauf(-30f, 0f, 30f, 0f, 0xFF3E3A46.toInt(), 0xFF8A8290.toInt()))
        // Spitzen: x, Breite, Höhe, Neigung — hinten zuerst
        val spitzen = floatArrayOf(-15f, 7.5f, 46f, -9f, 14f, 8f, 52f, 8f, -1f, 11f, 82f, 1f, -21f, 5f, 26f, -11f, 21f, 5.5f, 30f, 11f, 6f, 6f, 36f, 4f)
        for (i in spitzen.indices step 4) {
            val x = spitzen[i]; val b = spitzen[i + 1]; val h = spitzen[i + 2]; val n = spitzen[i + 3]
            val sx = x + n; val sy = -4f - h
            val knie = h * 0.24f
            c.drawPath(PaintKit.poly(x - b, -4f, x - b + n * 0.8f, sy + knie, sx, sy, x + n * 0.85f - b * 0.1f, sy + knie * 1.25f, x - b * 0.1f, 2f), PaintKit.verlauf(0f, sy, 0f, 0f, PaintKit.kalt(k, 0.92f), PaintKit.kalt(k, 0.50f)))
            c.drawPath(PaintKit.poly(x - b * 0.1f, 2f, x + n * 0.85f - b * 0.1f, sy + knie * 1.25f, sx, sy, x + b + n * 0.8f, sy + knie, x + b, -4f), PaintKit.verlauf(0f, sy, 0f, 0f, PaintKit.warm(k, 1.55f, 10), PaintKit.shade(k, 0.95f)))
            c.drawLine(x - b * 0.1f, 0f, x + n * 0.85f - b * 0.1f, sy + knie * 1.25f, PaintKit.line(0x96FFFFFF.toInt(), 1.2f))
            c.drawLine(x + n * 0.85f - b * 0.1f, sy + knie * 1.25f, sx, sy, PaintKit.line(0xB4FFFFFF.toInt(), 1.2f))
        }
    }

    private fun stein(c: Canvas) = brocken(c, 0f, 0f, 1f, STEIN, moos = true)

    /** Ein Felsbrocken aus wenigen Facetten; auch das Gelände benutzt ihn. */
    fun brocken(c: Canvas, x: Float, y: Float, s: Float, farbe: Int, moos: Boolean) {
        c.save()
        c.translate(x, y)
        c.scale(s, s)
        c.drawPath(PaintKit.poly(-34f, 2f, -30f, -20f, -14f, -38f, -4f, -12f, -10f, 12f), PaintKit.verlauf(0f, -38f, 0f, 12f, PaintKit.kalt(farbe, 0.86f), PaintKit.kalt(farbe, 0.52f)))
        c.drawPath(PaintKit.poly(-14f, -38f, 8f, -42f, 24f, -26f, -4f, -12f), PaintKit.solid(PaintKit.warm(farbe, 1.34f, 12)))
        c.drawPath(PaintKit.poly(-4f, -12f, 24f, -26f, 34f, -6f, 28f, 6f, 8f, 13f, -10f, 12f), PaintKit.verlauf(0f, -26f, 0f, 13f, PaintKit.warm(farbe, 1.12f), PaintKit.warm(farbe, 0.74f, 4)))
        val kante = PaintKit.line(PaintKit.withAlpha(PaintKit.warm(farbe, 1.7f, 20), 120), 1.3f)
        c.drawLine(-14f, -38f, -4f, -12f, kante)
        c.drawLine(-4f, -12f, 24f, -26f, kante)
        c.drawLine(8f, 0f, 16f, -10f, PaintKit.line(PaintKit.withAlpha(DUNKEL, 90), 1.4f))
        if (moos) {
            for ((mx, my, r) in listOf(Triple(-22f, -14f, 6f), Triple(-15f, -8f, 4.5f), Triple(-2f, -35f, 6.5f), Triple(8f, -36f, 4.6f), Triple(20f, 2f, 5f))) {
                oval(c, mx, my, r, r * 0.55f, 0xC85F9148.toInt())
                oval(c, mx + 1f, my - 1f, r * 0.6f, r * 0.3f, 0xC88AB85E.toInt())
            }
        }
        c.restore()
    }

    private fun teppich(c: Canvas, farbe: Int) {
        PaintKit.flaeche(c, 0f, 0f, TW * 0.47f, TH * 0.47f) {
            val franse = PaintKit.line(0xFFD8C8A4.toInt(), 0.016f)
            for (i in 0..15) {
                val v = 0.06f + i * 0.0587f
                c.drawLine(0.02f, v, 0.06f, v, franse)
                c.drawLine(0.94f, v, 0.98f, v, franse)
            }
            c.drawRect(0.055f, 0.045f, 0.945f, 0.955f, PaintKit.solid(PaintKit.shade(farbe, 0.62f)))
            c.drawRect(0.085f, 0.075f, 0.915f, 0.925f, PaintKit.solid(PaintKit.warm(farbe, 1.05f)))
            c.drawRect(0.13f, 0.12f, 0.87f, 0.88f, PaintKit.line(PaintKit.withAlpha(PaintKit.GOLD, 200), 0.022f))
            val hell = PaintKit.solid(PaintKit.warm(farbe, 1.5f, 24))
            for (i in 0..6) for (r in floatArrayOf(0.2f, 0.8f)) {
                val u = 0.2f + i * 0.1f
                c.drawPath(PaintKit.poly(u, r - 0.035f, u + 0.035f, r, u, r + 0.035f, u - 0.035f, r), hell)
            }
            c.drawPath(PaintKit.poly(0.5f, 0.27f, 0.74f, 0.5f, 0.5f, 0.73f, 0.26f, 0.5f), PaintKit.solid(PaintKit.shade(farbe, 0.72f)))
            c.drawPath(PaintKit.poly(0.5f, 0.33f, 0.68f, 0.5f, 0.5f, 0.67f, 0.32f, 0.5f), PaintKit.line(PaintKit.GOLD, 0.02f))
            c.drawPath(PaintKit.poly(0.5f, 0.42f, 0.58f, 0.5f, 0.5f, 0.58f, 0.42f, 0.5f), hell)
        }
    }

    private fun spiegel(c: Canvas, farbe: Int, palette: Palette) {
        val rahmen = PaintKit.mix(PaintKit.GOLD, farbe, 0.35f)
        oval(c, 0f, 1f, 17f, 7f, PaintKit.shade(rahmen, 0.5f))
        stab(c, -13f, 1f, -17f, -TH * 0.9f, 4f, rahmen)
        stab(c, 13f, 1f, 17f, -TH * 0.9f, 4f, rahmen)
        c.drawOval(-20f, -TH * 1.66f, 20f, -TH * 0.16f, quer(20f, rahmen, 0.55f, 1.3f))
        c.drawOval(-15.5f, -TH * 1.58f, 15.5f, -TH * 0.24f, PaintKit.verlauf(-15f, -TH * 1.5f, 15f, -TH * 0.3f, 0xFFD6E6EE.toInt(), PaintKit.mix(palette.bgTop, 0xFF6C8698.toInt(), 0.5f)))
        c.save()
        c.clipPath(Path().apply { addOval(-15.5f, -TH * 1.58f, 15.5f, -TH * 0.24f, Path.Direction.CW) })
        c.drawPath(PaintKit.poly(-16f, -TH * 0.9f, 4f, -TH * 1.6f, 10f, -TH * 1.6f, -16f, -TH * 0.66f), PaintKit.solid(0x6EFFFFFF))
        c.drawPath(PaintKit.poly(-8f, -TH * 0.42f, 16f, -TH * 1.26f, 16f, -TH * 1.14f, -4f, -TH * 0.36f), PaintKit.solid(0x46FFFFFF))
        c.restore()
        c.drawCircle(0f, -TH * 1.68f, 4.5f, PaintKit.solid(PaintKit.warm(rahmen, 1.25f)))
    }

    // ---- Gewächse ----------------------------------------------------------------------

    private fun blatt(c: Canvas, x: Float, y: Float, winkel: Float, laenge: Float, breite: Float, farbe: Int) {
        c.save()
        c.translate(x, y)
        c.rotate(winkel)
        c.drawPath(
            Path().apply { moveTo(0f, 0f); quadTo(-breite, -laenge * 0.55f, 0f, -laenge); quadTo(breite, -laenge * 0.55f, 0f, 0f); close() },
            PaintKit.verlauf(-breite * 0.6f, 0f, breite * 0.6f, 0f, PaintKit.kalt(farbe, 0.70f, 6), PaintKit.warm(farbe, 1.30f, 8)),
        )
        c.drawLine(0f, -laenge * 0.06f, 0f, -laenge * 0.88f, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(farbe, 0.55f), 150), 1.1f))
        c.restore()
    }

    private fun pflanze(c: Canvas, farbe: Int) {
        val ton = 0xFFB0643C.toInt()
        PaintKit.mantel(c, 0f, -TH * 0.34f, 0f, TW * 0.125f, TW * 0.095f, ton)
        PaintKit.mantel(c, 0f, -TH * 0.42f, -TH * 0.32f, TW * 0.14f, TW * 0.138f, PaintKit.shade(ton, 1.08f))
        oval(c, 0f, -TH * 0.42f, TW * 0.14f, TW * 0.065f, PaintKit.warm(ton, 1.15f))
        oval(c, 0f, -TH * 0.41f, TW * 0.118f, TW * 0.05f, 0xFF3A2618.toInt())
        val gruen = 0xFF3A8A4A.toInt()
        val y = -TH * 0.42f
        val blaetter = floatArrayOf(-62f, 40f, 9f, 0.72f, 60f, 42f, 9f, 0.80f, -38f, 54f, 11f, 0.86f, 40f, 56f, 11f, 0.95f, -16f, 66f, 12f, 1.0f, 18f, 68f, 12f, 1.08f, 0f, 56f, 11f, 1.2f, -50f, 30f, 8f, 1.12f, 48f, 32f, 8f, 1.18f)
        for (i in blaetter.indices step 4) blatt(c, blaetter[i] * 0.05f, y, blaetter[i], blaetter[i + 1], blaetter[i + 2], PaintKit.shade(gruen, blaetter[i + 3]))
        // Blüten in der Farbe des Gegenstands
        for ((bx, by) in listOf(-14f to -58f, 12f to -66f, 1f to -48f)) {
            for (k in 0..4) { val w = k * 1.257f; c.drawCircle(bx + cos(w) * 3.4f, y + by + 20f + sin(w) * 3f, 2.9f, PaintKit.solid(PaintKit.warm(farbe, 1.35f, 20))) }
            c.drawCircle(bx, y + by + 20f, 2f, PaintKit.solid(0xFFFFE9A0.toInt()))
        }
    }

    private fun kaktus(c: Canvas, farbe: Int) {
        val gruen = 0xFF4C9452.toInt()
        // Arme: waagerecht heraus, dann nach oben — als dicke, runde Linien
        fun arm(p: Path, dicke: Float) {
            c.drawPath(p, PaintKit.line(PaintKit.kalt(gruen, 0.50f), dicke))
            c.save(); c.translate(dicke * 0.10f, 0f)
            c.drawPath(p, PaintKit.line(gruen, dicke * 0.72f))
            c.translate(dicke * 0.10f, 0f)
            c.drawPath(p, PaintKit.line(PaintKit.warm(gruen, 1.36f), dicke * 0.26f))
            c.restore()
        }
        arm(Path().apply { moveTo(0f, -TH * 0.46f); quadTo(-22f, -TH * 0.44f, -22f, -TH * 0.66f); lineTo(-22f, -TH * 0.92f) }, 12f)
        arm(Path().apply { moveTo(0f, -TH * 0.62f); quadTo(23f, -TH * 0.60f, 23f, -TH * 0.82f); lineTo(23f, -TH * 1.18f) }, 12f)
        arm(Path().apply { moveTo(0f, 0f); lineTo(0f, -TH * 1.34f) }, 22f)
        val rille = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(gruen, 0.40f), 150), 1.3f)
        for (x in floatArrayOf(-5f, 1f, 6.5f)) c.drawLine(x, -TH * 1.38f, x, 2f, rille)
        val stachel = PaintKit.line(0xFFF4EBC8.toInt(), 1f)
        for (k in 0..8) {
            val y = -6f - k * 9.4f
            for (x in floatArrayOf(-8f, -2f, 4f, 9f)) c.drawLine(x, y, x + 2.6f, y - 2.6f, stachel)
        }
        for (k in 0..5) { val w = k * 1.047f; oval(c, cos(w) * 4.4f, -TH * 1.50f + sin(w) * 3f, 3.6f, 3f, PaintKit.warm(farbe, 1.45f, 26)) }
        c.drawCircle(0f, -TH * 1.50f, 2.6f, PaintKit.solid(0xFFFFE07A.toInt()))
        oval(c, 0f, 4f, 17f, 6f, 0x3C5A4020)
    }

    private fun pilz(c: Canvas, farbe: Int) {
        fun einer(x: Float, y: Float, s: Float) {
            c.save()
            c.translate(x, y)
            c.scale(s, s)
            PaintKit.mantel(c, 0f, -34f, 0f, 7.5f, 10f, 0xFFE8DCC4.toInt())
            // Lamellen unter dem Hut
            oval(c, 0f, -33f, 27f, 9f, 0xFFB8A484.toInt())
            for (k in -4..4) c.drawLine(k * 2f, -33f, k * 5.6f, -29f + (16 - k * k) * 0.25f, PaintKit.line(0xFF8C7A5E.toInt(), 1f))
            val hut = Path().apply {
                moveTo(-30f, -33f)
                cubicTo(-30f, -60f, -12f, -70f, 0f, -70f)
                cubicTo(12f, -70f, 30f, -60f, 30f, -33f)
                quadTo(0f, -22f, -30f, -33f)
                close()
            }
            c.drawPath(hut, PaintKit.verlauf(-28f, 0f, 24f, 0f, PaintKit.kalt(farbe, 0.62f), PaintKit.warm(farbe, 1.45f, 22)))
            c.drawPath(hut, PaintKit.verlauf(0f, -50f, 0f, -24f, 0x00180810, 0x6E180810))
            for ((fx, fy, r) in listOf(Triple(-13f, -48f, 4.6f), Triple(5f, -60f, 5f), Triple(15f, -44f, 4.2f), Triple(-2f, -41f, 3.2f), Triple(-21f, -37f, 2.6f))) oval(c, fx, fy, r, r * 0.76f, 0xF0FFF6E4.toInt())
            c.restore()
        }
        einer(-20f, 5f, 0.46f)
        einer(0f, 2f, 0.92f)
        einer(21f, 8f, 0.38f)
    }

    // ---- Kleinkram ----------------------------------------------------------------------

    private fun schild(c: Canvas, farbe: Int) {
        stab(c, 0f, 3f, 0f, -TH * 1.28f, 7f, 0xFF7A5230.toInt())
        val brett = PaintKit.mix(0xFFA87844.toInt(), farbe, 0.45f)
        c.save()
        c.translate(0f, -TH * 0.98f)
        c.rotate(-2.5f)
        c.drawPath(PaintKit.poly(-27f, -13f, 22f, -13f, 32f, 1f, 22f, 15f, -27f, 15f), PaintKit.solid(PaintKit.shade(brett, 0.5f)))
        c.drawPath(PaintKit.poly(-27f, -15f, 22f, -15f, 32f, -1f, 22f, 13f, -27f, 13f), PaintKit.verlauf(-27f, 0f, 30f, 0f, PaintKit.kalt(brett, 0.80f, 6), PaintKit.warm(brett, 1.26f)))
        val fuge = PaintKit.line(PaintKit.withAlpha(PaintKit.shade(brett, 0.45f), 120), 1.1f)
        c.drawLine(-27f, -1f, 30f, -1f, fuge)
        val tinte = PaintKit.line(PaintKit.shade(brett, 0.32f), 2.4f)
        c.drawLine(-19f, -8f, 14f, -8f, tinte)
        c.drawLine(-19f, 6f, 8f, 6f, tinte)
        c.drawCircle(-23f, -1f, 1.6f, PaintKit.solid(0xFF3A3634.toInt()))
        c.drawCircle(21f, -1f, 1.6f, PaintKit.solid(0xFF3A3634.toInt()))
        c.restore()
        for (k in -2..2) c.drawLine(k * 4f, 4f, k * 5.4f, -5f, PaintKit.line(0xFF5E9A4C.toInt(), 1.8f))
    }

    private fun anker(c: Canvas) {
        c.save()
        c.rotate(11f)
        fun form(farbe: Int, d: Float, v: Float) {
            c.save()
            c.translate(v, -v * 0.6f)
            val p = PaintKit.line(farbe, d)
            c.drawLine(0f, -TH * 1.12f, 0f, -TH * 0.10f, p)
            c.drawCircle(0f, -TH * 1.26f, 8f, PaintKit.line(farbe, d * 0.7f))
            c.drawLine(-20f, -TH * 0.94f, 20f, -TH * 0.94f, PaintKit.line(farbe, d * 0.85f))
            c.drawPath(Path().apply { moveTo(-29f, -TH * 0.46f); quadTo(-26f, -TH * 0.06f, 0f, -TH * 0.04f); quadTo(26f, -TH * 0.06f, 29f, -TH * 0.46f) }, p)
            c.drawPath(PaintKit.poly(-36f, -TH * 0.38f, -28f, -TH * 0.66f, -19f, -TH * 0.42f), PaintKit.solid(farbe))
            c.drawPath(PaintKit.poly(36f, -TH * 0.38f, 28f, -TH * 0.66f, 19f, -TH * 0.42f), PaintKit.solid(farbe))
            c.restore()
        }
        form(0xFF2A2E36.toInt(), 10f, 0f)
        form(0xFF59616C.toInt(), 7.6f, 0.8f)
        form(0xFF9AA6B2.toInt(), 2f, 2.2f)
        c.restore()
        // Rostflecken und ein Stück Kette
        for ((x, y) in listOf(-8f to -40f, 12f to -14f, -18f to -16f)) oval(c, x, y, 4f, 2.6f, 0xA09A5030.toInt())
        for (k in 0..5) c.drawOval(14f + k * 6.5f, 2f + (k % 2) * 2f, 22f + k * 6.5f, 7f + (k % 2) * 2f, PaintKit.line(0xFF5A626C.toInt(), 2.2f))
    }

    private fun seil(c: Canvas, farbe: Int) {
        val hanf = PaintKit.mix(0xFFC2A06A.toInt(), farbe, 0.28f)
        fun lage(y: Float, rx: Float) {
            val ry = rx * 0.48f
            c.drawOval(-rx, y - ry, rx, y + ry, PaintKit.line(PaintKit.kalt(hanf, 0.46f), 9.5f))
            c.drawOval(-rx, y - ry - 0.8f, rx, y + ry - 0.8f, PaintKit.line(hanf, 7.4f))
            // Drall des Seils: kurze schräge Striche rundherum
            val drall = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(hanf, 0.45f), 190), 1.3f)
            for (k in 0 until 30) {
                val w = k * 2f * PI.toFloat() / 30f
                val x = cos(w) * rx
                val yy = y + sin(w) * ry - 0.8f
                c.drawLine(x - 2.2f, yy - 2.6f, x + 2.2f, yy + 2.6f, drall)
            }
        }
        lage(2f, 27f)
        lage(-6f, 26f)
        lage(-14f, 24.5f)
        lage(-15f, 14f)
        c.drawPath(Path().apply { moveTo(22f, 6f); quadTo(38f, 12f, 40f, 2f) }, PaintKit.line(PaintKit.kalt(hanf, 0.5f), 8f))
        c.drawPath(Path().apply { moveTo(22f, 5f); quadTo(38f, 11f, 40f, 1f) }, PaintKit.line(hanf, 5.8f))
    }

    private fun leiter(c: Canvas, farbe: Int) {
        val holz = PaintKit.mix(0xFF9A6C3E.toInt(), farbe, 0.35f)
        for (i in 0..6) {
            val y = -8f - i * 15f
            val x = -3f + i * 0.9f
            stab(c, x - 13f, y + 2.6f, x + 15f, y - 3.4f, 4.6f, PaintKit.shade(holz, 0.92f))
        }
        stab(c, -19f, 4f, -9f, -TH * 1.78f, 6.4f, holz)
        stab(c, 13f, -3f, 21f, -TH * 1.88f, 6.4f, holz)
    }

    private val uhrHw = TW * 0.155f
    private val uhrHh = TH * 0.155f
    private val uhrH = TH * 1.62f

    private fun uhr(c: Canvas, farbe: Int) {
        val holz = PaintKit.mix(0xFF6E4426.toInt(), farbe, 0.30f)
        PaintKit.cube(c, 0f, 0f, uhrHw * 1.14f, uhrHh * 1.14f, 8f, PaintKit.shade(holz, 0.9f))
        PaintKit.cube(c, 0f, -7f, uhrHw, uhrHh, uhrH - 14f, holz)
        PaintKit.cube(c, 0f, -uhrH + 8f, uhrHw * 1.16f, uhrHh * 1.16f, 7f, PaintKit.shade(holz, 1.1f))
        c.drawPath(PaintKit.poly(-uhrHw, -uhrH + 1f, 0f, -uhrH - 15f, uhrHw, -uhrH + 1f, 0f, -uhrH + uhrHh), PaintKit.verlauf(-uhrHw, 0f, uhrHw, 0f, PaintKit.kalt(holz, 0.6f), PaintKit.warm(holz, 1.35f)))
        rechts(c, uhrHw, uhrHh) {
            rr(c, uhrHw * 0.20f, -uhrH * 0.60f, uhrHw * 0.80f, -uhrH * 0.14f, 2f, 0xFF1C1210.toInt())
            val m = uhrHw * 0.5f
            c.drawCircle(m, -uhrH * 0.765f, uhrHw * 0.44f, PaintKit.solid(PaintKit.shade(PaintKit.GOLD, 0.8f)))
            c.drawCircle(m, -uhrH * 0.765f, uhrHw * 0.37f, PaintKit.solid(0xFFF6EEDC.toInt()))
            for (k in 0..11) { val w = k * 0.5236f; c.drawCircle(m + cos(w) * uhrHw * 0.30f, -uhrH * 0.765f + sin(w) * uhrHw * 0.30f, 0.6f, PaintKit.solid(DUNKEL)) }
        }
        PaintKit.cubeEdges(c, 0f, -7f, uhrHw, uhrHh, uhrH - 14f, holz, 2f)
    }

    // ---- Bewegtes, Zustände, Funkeln -------------------------------------------------------

    private fun bewegtes(c: Canvas, prop: Prop, palette: Palette, timeMs: Long) {
        when (prop.type) {
            PropType.KAMIN -> if (an(prop)) rechts(c, kaminHw, kaminHh) {
                c.save()
                c.clipPath(kaminOeffnung(0f))
                flammen(c, kaminHw * 0.5f, -7f, kaminHw * 0.62f, kaminH * 0.42f, timeMs)
                c.restore()
            }
            PropType.OFEN -> if (an(prop)) rechts(c, TW * 0.27f, TH * 0.27f, -6f) {
                val hw = TW * 0.27f; val h = TH * 0.80f
                c.save()
                c.clipRect(hw * 0.22f, -h * 0.70f, hw * 0.80f, -h * 0.28f)
                flammen(c, hw * 0.51f, -h * 0.28f, hw * 0.5f, h * 0.42f, timeMs)
                c.restore()
                for (k in 1..3) c.drawLine(hw * (0.22f + k * 0.145f), -h * 0.70f, hw * (0.22f + k * 0.145f), -h * 0.28f, PaintKit.line(0xFF241E20.toInt(), 1.6f))
            }
            PropType.KESSEL -> {
                if (an(prop)) flammen(c, 0f, 8f, TW * 0.22f, TH * 0.34f, timeMs)
                val farbe = PaintKit.warm(SLOT_COLORS[prop.colorSlot.coerceIn(0, SLOT_COLORS.size - 1)], 1.6f, 20)
                for (k in 0..4) {
                    val t = (timeMs / 1500f + k * 0.21f) % 1f
                    c.drawCircle(sin(k * 2.7f) * TW * 0.13f, -TH * 0.66f + cos(k * 1.9f) * 5f, 1f + t * 3.4f, PaintKit.line(PaintKit.withAlpha(farbe, Teilchen.stufe(((1f - t) * 220f).toInt())), 1.3f))
                }
            }
            PropType.TERMINAL -> if (an(prop)) rechts(c, terminalHw, terminalHh) { schirm(c, terminalHw, terminalH, palette, timeMs) }
            PropType.KONSOLE -> if (an(prop)) PaintKit.flaeche(c, 0f, -konsoleH, konsoleHw, konsoleHh) {
                c.drawRoundRect(0.14f, 0.14f, 0.52f, 0.86f, 0.03f, 0.03f, PaintKit.solid(PaintKit.shade(palette.accent, 0.36f)))
                val w = timeMs / 900f
                c.drawCircle(0.33f, 0.5f, 0.15f, PaintKit.line(PaintKit.withAlpha(palette.accent, 150), 0.012f))
                c.drawCircle(0.33f, 0.5f, 0.07f, PaintKit.line(PaintKit.withAlpha(palette.accent, 150), 0.012f))
                c.drawLine(0.33f, 0.5f, 0.33f + cos(w) * 0.15f, 0.5f + sin(w) * 0.15f, PaintKit.line(PaintKit.warm(palette.accent, 1.3f), 0.02f))
                for (i in 0..5) {
                    val farbe = if (i % 3 == 0) 0xFFFF7A5A.toInt() else if (i % 3 == 1) 0xFF74E09A.toInt() else palette.accent
                    c.drawCircle(0.63f + (i % 3) * 0.11f, 0.64f + (i / 3) * 0.15f, 0.036f, PaintKit.solid(PaintKit.withAlpha(farbe, Teilchen.stufe(puls(timeMs + i * 700L, 70, 255)))))
                }
            }
            PropType.ALTAR -> for (s in intArrayOf(-1, 1)) {
                val x = s * TW * 0.34f * 0.62f
                val y = -TH * 0.56f - 20f
                val weh = sin(timeMs / 160f + s) * 1.2f
                PaintKit.schein(c, x, y - 4f, 13f, 13f, 0x8CFFB450.toInt())
                c.drawPath(Path().apply { moveTo(x - 2.2f, y); quadTo(x - 3f, y - 5f, x + weh, y - 11f); quadTo(x + 3.2f, y - 5f, x + 2.2f, y); close() }, PaintKit.solid(0xFFFFD56A.toInt()))
            }
            PropType.KRISTALL -> PaintKit.schein(c, 0f, -TH * 0.6f, TW * 0.26f, TH * 0.9f, PaintKit.withAlpha(0xFF8AD0FF.toInt(), puls(timeMs, 40, 110, 700f)))
            PropType.BRUNNEN -> {
                val t = (timeMs / 2400f) % 1f
                c.drawOval(-TW * 0.18f * t, -TH * 0.44f + 5f - TW * 0.08f * t, TW * 0.18f * t, -TH * 0.44f + 6f + TW * 0.08f * t, PaintKit.line(PaintKit.withAlpha(PaintKit.WEISS, Teilchen.stufe(((1f - t) * 130f).toInt())), 1.3f))
            }
            PropType.UHR -> rechts(c, uhrHw, uhrHh) {
                val m = uhrHw * 0.5f
                val w = sin(timeMs / 1000f * PI.toFloat()) * 0.24f
                val y0 = -uhrH * 0.58f
                val l = uhrH * 0.33f
                c.drawLine(m, y0, m + sin(w) * l, y0 + cos(w) * l, PaintKit.line(0xFFC9A04A.toInt(), 1.3f))
                c.drawCircle(m + sin(w) * l, y0 + cos(w) * l, 3.2f, PaintKit.solid(PaintKit.warm(PaintKit.GOLD, 1.1f)))
                val zy = -uhrH * 0.765f
                val minute = timeMs / 60000f * 6.283f
                c.drawLine(m, zy, m + sin(minute) * uhrHw * 0.28f, zy - cos(minute) * uhrHw * 0.28f, PaintKit.line(DUNKEL, 1.1f))
                c.drawLine(m, zy, m + uhrHw * 0.15f, zy - uhrHw * 0.12f, PaintKit.line(DUNKEL, 1.6f))
            }
            else -> Unit
        }
    }

    private fun schirm(c: Canvas, hw: Float, h: Float, palette: Palette, timeMs: Long) {
        val l = hw * 0.16f; val t = -h * 0.915f; val r = hw * 0.86f; val b = -h * 0.545f
        rr(c, l, t, r, b, 2.5f, PaintKit.shade(palette.accent, 0.34f))
        val schrift = PaintKit.line(PaintKit.warm(palette.accent, 1.15f), 1.5f)
        val lauf = (timeMs / 900L).toInt()
        for (i in 0..4) c.drawLine(l + 2.5f, t + 4f + i * 4.6f, l + 2.5f + (r - l - 5f) * (0.35f + ((i + lauf) * 37 % 60) / 100f), t + 4f + i * 4.6f, schrift)
        if (timeMs / 500L % 2L == 0L) c.drawRect(l + 2.5f, b - 4.5f, l + 5.5f, b - 1.5f, PaintKit.solid(PaintKit.WEISS))
        c.drawPath(PaintKit.poly(l, t, l + (r - l) * 0.45f, t, l, b), PaintKit.solid(0x1EFFFFFF))
    }

    /** Sichtbarer Schaden: Risse und abgeplatzte Stücke am Boden. */
    private fun schaden(c: Canvas, typ: PropType) {
        if (schattenbreite(typ) >= TW * 0.2f && typ != PropType.TEPPICH && typ != PropType.SEIL) {
            // Risse nur, wo es eine Fläche zum Reißen gibt
            val h = hoehe(typ)
            val riss = PaintKit.line(0xBE120A08.toInt(), 1.8f)
            c.drawLine(-TW * 0.13f, -h * 0.70f, -TW * 0.07f, -h * 0.56f, riss)
            c.drawLine(-TW * 0.07f, -h * 0.56f, -TW * 0.10f, -h * 0.44f, riss)
            c.drawLine(-TW * 0.10f, -h * 0.44f, -TW * 0.05f, -h * 0.22f, riss)
            c.drawLine(-TW * 0.07f, -h * 0.56f, -TW * 0.01f, -h * 0.47f, PaintKit.line(0xBE120A08.toInt(), 1.2f))
        }
        for ((x, y) in listOf(-30f to 13f, -14f to 19f, 24f to 15f)) {
            c.drawPath(PaintKit.poly(x - 6f, y, x - 1f, y - 5f, x + 6f, y - 2f, x + 2f, y + 3f), PaintKit.solid(0xFF6A5A4C.toInt()))
        }
    }

    /** Funkelnder Stern über Requisiten, die einen Gegenstand bergen. */
    private fun glanz(c: Canvas, y: Float, timeMs: Long) {
        val t = sin(timeMs / 420f)
        val r = TH * (0.105f + 0.03f * t)
        val yy = y + sin(timeMs / 900f) * 3f
        PaintKit.schein(c, 0f, yy, r * 4.2f, r * 4.2f, PaintKit.withAlpha(0xFFFFCE62.toInt(), (110 + 50 * t).toInt()))
        stern(c, 0f, yy, r * 2f, 0xFFFFE9AE.toInt())
        stern(c, r * 2.1f, yy - r * 1.4f, r * (0.75f - 0.35f * t), 0xFFFFF6DC.toInt())
    }

    private fun stern(c: Canvas, x: Float, y: Float, r: Float, farbe: Int) {
        val k = r * 0.16f
        c.drawPath(PaintKit.poly(x, y - r, x + k, y - k, x + r, y, x + k, y + k, x, y + r, x - k, y + k, x - r, y, x - k, y - k), PaintKit.solid(farbe))
    }
}
