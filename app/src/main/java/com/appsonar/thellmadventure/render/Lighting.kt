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
 * A light source in world coordinates. ([floorX], [floorY]) is its base point,
 * [height] lifts the visible core above it. [flicker] in 0..1.
 */
class LightSource(
    val floorX: Float, val floorY: Float, val height: Float,
    val color: Int, val radius: Float, val flicker: Float,
)

/** Which things glow – pure mapping, without drawing. */
object LightSources {

    private val TW = IsoMath.TILE_W
    private val TH = IsoMath.TILE_H

    /** The light of a prop in its current state, or null. */
    fun from(prop: Prop): LightSource? {
        val on = prop.states["an"]
        val x = IsoMath.tileCenterX(prop.tx, prop.ty)
        val y = IsoMath.tileCenterY(prop.tx, prop.ty)
        fun source(height: Float, color: Long, radius: Float, flicker: Float = 0f) =
            LightSource(x, y, TH * height, color.toInt(), TW * radius, flicker)
        return when (prop.type) {
            PropType.KAMIN -> if (on == true) source(0.45f, 0xFFFF9A42, 2.7f, 1f) else null
            PropType.OFEN -> if (on == true) source(0.42f, 0xFFFF8C3A, 1.8f, 0.7f) else null
            PropType.KESSEL -> if (on == true) source(0.2f, 0xFFFF8C3A, 1.6f, 0.8f) else null
            PropType.LAMPE -> if (on != false) source(1.45f, 0xFFFFD68C, 2.2f, 0.12f) else null
            PropType.KRISTALL -> source(0.6f, 0xFF78C0FF, 1.6f, 0.25f)
            PropType.TERMINAL -> if (on == true) source(0.85f, 0xFF74E8C4, 1.35f, 0.1f) else null
            PropType.KONSOLE -> if (on == true) source(0.6f, 0xFF78C8FF, 1.25f, 0.1f) else null
            PropType.ALTAR -> source(0.9f, 0xFFFFC46A, 1.3f, 0.5f)
            else -> null
        }
    }

    fun inRoom(room: Room): List<LightSource> =
        room.props.mapNotNull(::from) + room.doors.filter { it.targetRoomId == null }.map { door ->
            val (tx, ty) = door.tile(room.w, room.h)
            val x = IsoMath.tileCenterX(tx, ty)
            val y = IsoMath.tileCenterY(tx, ty)
            val height = if (door.wall == Wall.N || door.wall == Wall.W) TH * 0.7f else 0f
            LightSource(x, y, height, RoomRenderer.UNKNOWN, TW * 1.15f, 0.2f)
        }

    /** Changes exactly when something about the light or the doors of a room changes. */
    fun state(room: Room): Int {
        var h = 17
        room.props.forEach { p ->
            val glows = from(p) != null
            h = h * 31 + if (glows) p.tx * 64 + p.ty + 1 else 0
        }
        room.doors.forEach { h = h * 31 + (if (it.targetRoomId == null) 1 else 0) + (if (it.locked) 2 else 0) }
        return h
    }
}

/**
 * The lighting of a room. The expensive part – which point gets how much
 * light – sits in a small map that is only rebuilt when a
 * source changes. Per frame there remains ONE multiplied area plus one
 * flickering glow per source; the rest of the work is done by the GPU.
 */
class RoomLight(room: Room) {

    val sources: List<LightSource> = LightSources.inRoom(room)

    private val envelope: Path
    private val map: Paint

    /** Direction in which a shadow falls – result of [aim]. */
    var shadowX = -0.45f
        private set
    var shadowY = 0.2f
        private set

    init {
        val w = room.w.toFloat()
        val h = room.h.toFloat()
        val lx = IsoMath.worldX(0f, h)
        val ly = IsoMath.worldY(0f, h)
        val rx = IsoMath.worldX(w, 0f)
        val ry = IsoMath.worldY(w, 0f)
        val uy = IsoMath.worldY(w, h) + RoomRenderer.SLAB
        val ux = IsoMath.worldX(w, h)
        val top = IsoMath.WALL_H * 1.08f
        envelope = PaintKit.poly(
            lx - 2f, ly - top, 0f, -top, rx + 2f, ry - top,
            rx + 2f, ry + RoomRenderer.SLAB, ux, uy, lx - 2f, ly + RoomRenderer.SLAB,
        )

        val image = Bitmap.createBitmap(
            ceil((rx - lx) / GRID).toInt() + 2, ceil((uy + top) / GRID).toInt() + 2, Bitmap.Config.ARGB_8888,
        )
        val c = Canvas(image)
        c.drawColor(baseLight(room.palette))
        c.scale(1f / GRID, 1f / GRID)
        c.translate(-lx + GRID, top + GRID)
        // A gentle light above the room center, so that rooms without lamps look alive too.
        val centerY = IsoMath.worldY(w, h) / 2f
        lightCone(c, IsoMath.worldX(w, h) / 2f, centerY, (rx - lx) * 0.52f, 0xFF4A4440.toInt())
        sources.forEach { lightCone(c, it.floorX, it.floorY - it.height * 0.35f, it.radius * 1.3f, it.color) }

        map = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(GRID, GRID); postTranslate(lx - GRID, -top - GRID) })
            }
            isFilterBitmap = true
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        }
    }

    private fun lightCone(c: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(color, PaintKit.withAlpha(color, 168), PaintKit.withAlpha(color, 64), PaintKit.withAlpha(color, 0)),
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

    /** Determines [shadowX]/[shadowY] for an object at base point ([x], [y]): away from the strongest light. */
    fun aim(x: Float, y: Float) {
        var bestValue = 0f
        shadowX = -0.35f
        shadowY = 0.16f
        for (q in sources) {
            val dx = x - q.floorX
            val dy = (y - q.floorY) * 2f // undo the iso compression
            val distance = hypot(dx, dy)
            if (distance < 1f || distance > q.radius * 1.6f) continue
            val gain = q.radius / (distance + 40f)
            if (gain <= bestValue) continue
            bestValue = gain
            val length = 0.55f + min(0.55f, distance / q.radius * 0.6f)
            shadowX = dx / distance * length
            shadowY = dy / distance * length * 0.5f
        }
    }

    /** Lays the light over the fully drawn room. */
    fun draw(canvas: Canvas, timeMs: Long) {
        canvas.drawPath(envelope, map)
        sources.forEach { glow(canvas, it, timeMs) }
    }

    companion object {
        /** World pixels per point of the light map. */
        private const val GRID = 8f

        /** The visible glow around a source; fire flickers, lamps only breathe. */
        fun glow(canvas: Canvas, q: LightSource, timeMs: Long, gain: Float = 1f) {
            val jitter = sin(timeMs / 97.0 + q.floorX) * 0.55 + sin(timeMs / 41.0 + q.floorY) * 0.45
            val pulse = 1f + (jitter * 0.13f * q.flicker).toFloat()
            val y = q.floorY - q.height
            PaintKit.glow(canvas, q.floorX, y, q.radius * 0.72f * pulse, q.radius * 0.54f * pulse, PaintKit.withAlpha(q.color, (44 * gain).toInt()))
            PaintKit.glow(canvas, q.floorX, y, q.radius * 0.24f * pulse, q.radius * 0.24f * pulse, PaintKit.withAlpha(q.color, (118 * gain * pulse).toInt()))
        }

        /** What remains without a lamp – tinted by the mood of the room. */
        private fun baseLight(p: Palette): Int = when (p) {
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
 * Mood over the whole image, in screen coordinates: slanted daylight
 * outdoors, a dark border everywhere. The gradients are only created for a
 * new image size or a new mood.
 */
class SceneMood {

    private var w = 0f
    private var h = 0f
    private var palette: Palette? = null
    private val sky = Paint()
    private val sun = Paint()
    private val border = Paint()

    private fun setUp(width: Float, height: Float, p: Palette) {
        if (width == w && height == h && p == palette) return
        w = width
        h = height
        palette = p
        val (bright, cool, ray) = timeOfDay(p)
        sky.shader = LinearGradient(w, 0f, 0f, h, bright, cool, Shader.TileMode.CLAMP)
        sky.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        sun.shader = LinearGradient(w, 0f, w * 0.35f, h * 0.65f, ray, PaintKit.withAlpha(ray, 0), Shader.TileMode.CLAMP)
        sun.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        border.shader = RadialGradient(
            w / 2f, h / 2f, hypot(w, h) * 0.56f,
            intArrayOf(0x00080514, 0x00080514, 0x70080514), floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP,
        )
    }

    /** Light from the upper right, coolness at the lower left, a ray on top. */
    private fun timeOfDay(p: Palette): Triple<Int, Int, Int> = when (p) {
        Palette.NACHT -> Triple(0xFFA9B6E8.toInt(), 0xFF6E78A4.toInt(), 0x38B4C4FF)
        Palette.PURPUR -> Triple(0xFFE4C8F0.toInt(), 0xFF8470B4.toInt(), 0x38FFB8E0)
        Palette.EIS -> Triple(0xFFF4FAFF.toInt(), 0xFFB0C6E4.toInt(), 0x34E8F6FF)
        Palette.STAHL -> Triple(0xFFE8EEF4.toInt(), 0xFFA8B4CA.toInt(), 0x28DCEBFF)
        Palette.ROST, Palette.KORALLE -> Triple(0xFFFFE2C4.toInt(), 0xFFB29EBE.toInt(), 0x40FFB070)
        Palette.SAND -> Triple(0xFFFFF6E0.toInt(), 0xFFC8BCCA.toInt(), 0x3CFFE0A0)
        Palette.MOOS -> Triple(0xFFFFF8E4.toInt(), 0xFFB6C2DA.toInt(), 0x40FFE29A)
    }

    fun outdoors(canvas: Canvas, width: Float, height: Float, p: Palette) {
        setUp(width, height, p)
        canvas.drawRect(0f, 0f, w, h, sky)
        canvas.drawRect(0f, 0f, w, h, sun)
    }

    fun border(canvas: Canvas, width: Float, height: Float, p: Palette) {
        setUp(width, height, p)
        canvas.drawRect(0f, 0f, w, h, border)
    }
}
