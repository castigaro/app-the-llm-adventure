package com.appsonar.thellmadventure.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.world.BodyShape
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Headgear
import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the whole vocabulary with Android's real graphics library. Checks not
 * beauty but that nothing crashes, nothing stays invisible and every save()
 * has its restore() – the AI may choose any combination.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingTest {

    private val image = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(image)

    /** Share of painted pixels in percent. */
    private fun painted(block: (Canvas) -> Unit): Int {
        image.eraseColor(0)
        val before = canvas.saveCount
        canvas.save()
        canvas.translate(160f, 230f)
        block(canvas)
        canvas.restore()
        assertEquals("save/restore unausgeglichen", before, canvas.saveCount)
        var n = 0
        for (y in 0 until 320 step 4) for (x in 0 until 320 step 4) if (image.getPixel(x, y) ushr 24 > 40) n++
        return n * 100 / 6400
    }

    @Test
    fun `every prop is visible in every state`() {
        val states = listOf(emptyMap(), mapOf("an" to true), mapOf("offen" to true, "kaputt" to true), mapOf("verschlossen" to true, "an" to false))
        for (type in PropType.values()) for ((i, z) in states.withIndex()) {
            val prop = Prop("p", type, 0, 0, type.name, colorSlot = i * 2, states = z.toMutableMap(), itemId = if (i == 1) "i" else null)
            val share = painted {
                it.scale(2f, 2f)
                it.translate(-IsoMath.tileCenterX(0, 0), -IsoMath.tileCenterY(0, 0))
                PropPainter.draw(it, prop, Palette.values()[i], 1234L)
            }
            assertTrue("$type $z: $share %", share >= 3)
        }
    }

    @Test
    fun `every character is visible from front and back`() {
        for (k in BodyShape.values()) for (h in Headgear.values()) for (back in listOf(false, true)) {
            val share = painted { it.scale(1.8f, 1.8f); CharacterPainter.draw(it, Look(k, 1, 4, h), 0f, 0f, Pose(fromBehind = back, walking = back, phase = 1f, timeMs = 999L)) }
            assertTrue("$k $h hinten=$back: $share %", share >= 12)
        }
    }

    @Test
    fun `every building style stands in every size`() {
        for (style in BuildingStyle.values()) for (w in 2..3) for (h in 2..3) {
            val house = Building("b$style$w$h", "Haus", 0, 0, w, h, style, colorSlot = w + h, locked = w == 3)
            assertTrue("$style", painted { it.scale(0.5f, 0.5f); MapRenderer.drawBuilding(it, house); MapRenderer.drawHouseLight(it, house, 5L) } >= 8)
        }
    }

    private fun scene(simple: Boolean, bind: (IsoView) -> Unit): IntArray {
        val view = IsoView(ApplicationProvider.getApplicationContext<Context>())
        view.simple = simple
        view.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 640, 400)
        bind(view)
        val b = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b))
        Thread.sleep(450) // wait for the fade-in
        view.draw(Canvas(b))
        return IntArray(64) { b.getPixel(40 + it % 8 * 80, 25 + it / 8 * 50) }
    }

    @Test
    fun `every room and the outdoor map produce an image`() {
        for (palette in Palette.values()) {
            val room = Room("r", "Raum", 9, 7, palette).apply {
                doors.add(Door(Wall.N, 2)); doors.add(Door(Wall.W, 3, targetRoomId = "x", locked = true))
                doors.add(Door(Wall.S, 4)); doors.add(Door(Wall.O, 2, targetRoomId = "y", locked = true))
                props.add(Prop("p", PropType.KAMIN, 4, 1, "Kamin", states = mutableMapOf("an" to true)))
            }
            for (simple in listOf(false, true)) {
                assertTrue("$palette einfach=$simple", scene(simple) { it.bind(room, 4 to 3) }.toSet().size > 12)
            }
        }
        val save = DemoWorld.newSave("Demo")
        assertTrue(scene(false) { it.bindMap(save.world.outdoor!!, 6 to 6) }.toSet().size > 20)
    }

    @Test
    fun `fog lies at the map edge and the border glows`() {
        val map = DemoWorld.newSave("Demo").world.outdoor!!
        val decor = MapDecor(map)
        assertTrue(decor.fog.size > 100)
        assertTrue(decor.border.isNotEmpty())
        assertTrue(decor.water.isNotEmpty())
    }
}
