package com.appsonar.thellmadventure.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Eine Lichtquelle in Weltkoordinaten. ([bodenX], [bodenY]) ist ihr Fußpunkt,
 * [hoehe] hebt den sichtbaren Kern darüber. [flackern] in 0..1.
 */
class Quelle(
    val bodenX: Float, val bodenY: Float, val hoehe: Float,
    val farbe: Int, val radius: Float, val flackern: Float,
)

/** Welche Dinge leuchten — reine Zuordnung, ohne Zeichnen. */
object Lichtquellen {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    /** Das Licht einer Requisite in ihrem jetzigen Zustand, oder null. */
    fun von(prop: Prop): Quelle? {
        val an = prop.states["an"]
        val x = IsoMath.tileCenterX(prop.tx, prop.ty)
        val y = IsoMath.tileCenterY(prop.tx, prop.ty)
        fun quelle(hoehe: Float, farbe: Long, radius: Float, flackern: Float = 0f) =
            Quelle(x, y, TH * hoehe, farbe.toInt(), TW * radius, flackern)
        return when (prop.type) {
            PropType.KAMIN -> if (an == true) quelle(0.45f, 0xFFFF9A42, 2.7f, 1f) else null
            PropType.OFEN -> if (an == true) quelle(0.42f, 0xFFFF8C3A, 1.8f, 0.7f) else null
            PropType.KESSEL -> if (an == true) quelle(0.2f, 0xFFFF8C3A, 1.6f, 0.8f) else null
            PropType.LAMPE -> if (an != false) quelle(1.45f, 0xFFFFD68C, 2.2f, 0.12f) else null
            PropType.KRISTALL -> quelle(0.6f, 0xFF78C0FF, 1.6f, 0.25f)
            PropType.TERMINAL -> if (an == true) quelle(0.85f, 0xFF74E8C4, 1.35f, 0.1f) else null
            PropType.KONSOLE -> if (an == true) quelle(0.6f, 0xFF78C8FF, 1.25f, 0.1f) else null
            PropType.ALTAR -> quelle(0.9f, 0xFFFFC46A, 1.3f, 0.5f)
            else -> null
        }
    }

    fun imRaum(room: Room): List<Quelle> =
        room.props.mapNotNull(::von) + room.doors.filter { it.targetRoomId == null }.map { door ->
            val (tx, ty) = door.tile(room.w, room.h)
            val x = IsoMath.tileCenterX(tx, ty)
            val y = IsoMath.tileCenterY(tx, ty)
            val hoehe = if (door.wall == Wall.N || door.wall == Wall.W) TH * 0.7f else 0f
            Quelle(x, y, hoehe, RoomRenderer.UNBEKANNT, TW * 1.15f, 0.2f)
        }

    /** Ändert sich genau dann, wenn sich am Licht oder den Türen eines Raums etwas ändert. */
    fun stand(room: Room): Int {
        var h = 17
        room.props.forEach { p ->
            val leuchtet = von(p) != null
            h = h * 31 + if (leuchtet) p.tx * 64 + p.ty + 1 else 0
        }
        room.doors.forEach { h = h * 31 + (if (it.targetRoomId == null) 1 else 0) + (if (it.locked) 2 else 0) }
        return h
    }
}

/**
 * Die Beleuchtung eines Raums. Der teure Teil — welcher Punkt bekommt wie viel
 * Licht — steckt in einer kleinen Karte, die nur neu entsteht, wenn sich eine
 * Quelle ändert. Pro Bild bleibt EINE multiplizierte Fläche plus je Quelle ein
 * flackernder Schein; der Rest der Arbeit liegt bei der Grafikeinheit.
 */
class Raumlicht(room: Room) {

    val quellen: List<Quelle> = Lichtquellen.imRaum(room)

    private val huelle: Path
    private val karte: Paint

    /** Richtung, in die ein Schatten fällt — Ergebnis von [richten]. */
    var schattenX = -0.45f
        private set
    var schattenY = 0.2f
        private set

    init {
        val w = room.w.toFloat()
        val h = room.h.toFloat()
        val lx = IsoMath.worldX(0f, h)
        val ly = IsoMath.worldY(0f, h)
        val rx = IsoMath.worldX(w, 0f)
        val ry = IsoMath.worldY(w, 0f)
        val uy = IsoMath.worldY(w, h) + RoomRenderer.PLATTE
        val ux = IsoMath.worldX(w, h)
        val oben = IsoMath.WALL_H * 1.08f
        huelle = PaintKit.poly(
            lx - 2f, ly - oben, 0f, -oben, rx + 2f, ry - oben,
            rx + 2f, ry + RoomRenderer.PLATTE, ux, uy, lx - 2f, ly + RoomRenderer.PLATTE,
        )

        val bild = Bitmap.createBitmap(
            ceil((rx - lx) / RASTER).toInt() + 2, ceil((uy + oben) / RASTER).toInt() + 2, Bitmap.Config.ARGB_8888,
        )
        val c = Canvas(bild)
        c.drawColor(grundlicht(room.palette))
        c.scale(1f / RASTER, 1f / RASTER)
        c.translate(-lx + RASTER, oben + RASTER)
        // Ein sanftes Licht über der Raummitte, damit auch lampenlose Räume leben.
        val mitteY = IsoMath.worldY(w, h) / 2f
        lichtkegel(c, IsoMath.worldX(w, h) / 2f, mitteY, (rx - lx) * 0.52f, 0xFF4A4440.toInt())
        quellen.forEach { lichtkegel(c, it.bodenX, it.bodenY - it.hoehe * 0.35f, it.radius * 1.3f, it.farbe) }

        karte = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            shader = BitmapShader(bild, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(RASTER, RASTER); postTranslate(lx - RASTER, -oben - RASTER) })
            }
            isFilterBitmap = true
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        }
    }

    private fun lichtkegel(c: Canvas, x: Float, y: Float, radius: Float, farbe: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(farbe, PaintKit.withAlpha(farbe, 168), PaintKit.withAlpha(farbe, 64), PaintKit.withAlpha(farbe, 0)),
                floatArrayOf(0f, 0.30f, 0.64f, 1f), Shader.TileMode.CLAMP,
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        c.save()
        c.translate(x, y)
        c.scale(radius, radius * 0.74f)
        c.drawCircle(0f, 0f, 1f, p)
        c.restore()
    }

    /** Bestimmt [schattenX]/[schattenY] für ein Ding am Fußpunkt ([x], [y]): weg vom stärksten Licht. */
    fun richten(x: Float, y: Float) {
        var bestes = 0f
        schattenX = -0.35f
        schattenY = 0.16f
        for (q in quellen) {
            val dx = x - q.bodenX
            val dy = (y - q.bodenY) * 2f // Iso-Stauchung herausrechnen
            val abstand = hypot(dx, dy)
            if (abstand < 1f || abstand > q.radius * 1.6f) continue
            val staerke = q.radius / (abstand + 40f)
            if (staerke <= bestes) continue
            bestes = staerke
            val laenge = 0.55f + min(0.55f, abstand / q.radius * 0.6f)
            schattenX = dx / abstand * laenge
            schattenY = dy / abstand * laenge * 0.5f
        }
    }

    /** Legt das Licht über den fertig gezeichneten Raum. */
    fun zeichnen(canvas: Canvas, timeMs: Long) {
        canvas.drawPath(huelle, karte)
        quellen.forEach { schein(canvas, it, timeMs) }
    }

    companion object {
        /** Weltpixel je Punkt der Lichtkarte. */
        private const val RASTER = 8f

        /** Der sichtbare Schein um eine Quelle; Feuer flackert, Lampen atmen nur. */
        fun schein(canvas: Canvas, q: Quelle, timeMs: Long, staerke: Float = 1f) {
            val unruhe = sin(timeMs / 97.0 + q.bodenX) * 0.55 + sin(timeMs / 41.0 + q.bodenY) * 0.45
            val puls = 1f + (unruhe * 0.13f * q.flackern).toFloat()
            val y = q.bodenY - q.hoehe
            PaintKit.schein(canvas, q.bodenX, y, q.radius * 0.72f * puls, q.radius * 0.54f * puls, PaintKit.withAlpha(q.farbe, (44 * staerke).toInt()))
            PaintKit.schein(canvas, q.bodenX, y, q.radius * 0.24f * puls, q.radius * 0.24f * puls, PaintKit.withAlpha(q.farbe, (118 * staerke * puls).toInt()))
        }

        /** Was ohne Lampe bleibt — getönt nach der Stimmung des Raums. */
        private fun grundlicht(p: Palette): Int = when (p) {
            Palette.ROST -> 0xFF8C7F9A
            Palette.KORALLE -> 0xFF907E98
            Palette.PURPUR -> 0xFF8478AC
            Palette.SAND -> 0xFFA2988F
            Palette.MOOS -> 0xFF869488
            Palette.NACHT -> 0xFF8088B4
            Palette.STAHL -> 0xFF8896AA
            Palette.EIS -> 0xFFA2AFC0
        }.toInt()
    }
}

/**
 * Stimmung über dem ganzen Bild, in Bildschirmkoordinaten: draußen schräges
 * Tageslicht, überall ein dunkler Rand. Die Farbverläufe entstehen nur bei
 * neuer Bildgröße oder neuer Stimmung.
 */
class Bildstimmung {

    private var w = 0f
    private var h = 0f
    private var palette: Palette? = null
    private val himmel = Paint()
    private val sonne = Paint()
    private val rand = Paint()

    private fun einrichten(breite: Float, hoehe: Float, p: Palette) {
        if (breite == w && hoehe == h && p == palette) return
        w = breite
        h = hoehe
        palette = p
        val (hell, kuehl, strahl) = tageszeit(p)
        himmel.shader = LinearGradient(w, 0f, 0f, h, hell, kuehl, Shader.TileMode.CLAMP)
        himmel.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        sonne.shader = LinearGradient(w, 0f, w * 0.35f, h * 0.65f, strahl, PaintKit.withAlpha(strahl, 0), Shader.TileMode.CLAMP)
        sonne.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        rand.shader = RadialGradient(
            w / 2f, h / 2f, hypot(w, h) * 0.56f,
            intArrayOf(0x00080514, 0x00080514, 0x70080514), floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP,
        )
    }

    /** Licht von rechts oben, Kühle links unten, Strahl darüber. */
    private fun tageszeit(p: Palette): Triple<Int, Int, Int> = when (p) {
        Palette.NACHT -> Triple(0xFFA9B6E8.toInt(), 0xFF6E78A4.toInt(), 0x38B4C4FF)
        Palette.PURPUR -> Triple(0xFFE4C8F0.toInt(), 0xFF8470B4.toInt(), 0x38FFB8E0)
        Palette.EIS -> Triple(0xFFF4FAFF.toInt(), 0xFFB0C6E4.toInt(), 0x34E8F6FF)
        Palette.STAHL -> Triple(0xFFE8EEF4.toInt(), 0xFFA8B4CA.toInt(), 0x28DCEBFF)
        Palette.ROST, Palette.KORALLE -> Triple(0xFFFFE2C4.toInt(), 0xFFB29EBE.toInt(), 0x40FFB070)
        Palette.SAND -> Triple(0xFFFFF6E0.toInt(), 0xFFC8BCCA.toInt(), 0x3CFFE0A0)
        Palette.MOOS -> Triple(0xFFFFF8E4.toInt(), 0xFFB6C2DA.toInt(), 0x40FFE29A)
    }

    fun draussen(canvas: Canvas, breite: Float, hoehe: Float, p: Palette) {
        einrichten(breite, hoehe, p)
        canvas.drawRect(0f, 0f, w, h, himmel)
        canvas.drawRect(0f, 0f, w, h, sonne)
    }

    fun rand(canvas: Canvas, breite: Float, hoehe: Float, p: Palette) {
        einrichten(breite, hoehe, p)
        canvas.drawRect(0f, 0f, w, h, rand)
    }
}
