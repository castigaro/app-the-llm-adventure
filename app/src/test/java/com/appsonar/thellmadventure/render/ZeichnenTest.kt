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
 * Zeichnet das gesamte Vokabular mit Androids echter Grafikbibliothek. Prüft
 * nicht die Schönheit, sondern dass nichts abstürzt, nichts unsichtbar bleibt
 * und jedes save() sein restore() hat — die KI darf jede Kombination wählen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZeichnenTest {

    private val bild = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bild)

    /** Anteil der bemalten Bildpunkte in Prozent. */
    private fun bemalt(malen: (Canvas) -> Unit): Int {
        bild.eraseColor(0)
        val vorher = canvas.saveCount
        canvas.save()
        canvas.translate(160f, 230f)
        malen(canvas)
        canvas.restore()
        assertEquals("save/restore unausgeglichen", vorher, canvas.saveCount)
        var n = 0
        for (y in 0 until 320 step 4) for (x in 0 until 320 step 4) if (bild.getPixel(x, y) ushr 24 > 40) n++
        return n * 100 / 6400
    }

    @Test
    fun `jede Requisite ist in jedem Zustand sichtbar`() {
        val zustaende = listOf(emptyMap(), mapOf("an" to true), mapOf("offen" to true, "kaputt" to true), mapOf("verschlossen" to true, "an" to false))
        for (typ in PropType.values()) for ((i, z) in zustaende.withIndex()) {
            val prop = Prop("p", typ, 0, 0, typ.name, colorSlot = i * 2, states = z.toMutableMap(), itemId = if (i == 1) "i" else null)
            val anteil = bemalt {
                it.scale(2f, 2f)
                it.translate(-IsoMath.tileCenterX(0, 0), -IsoMath.tileCenterY(0, 0))
                PropPainter.draw(it, prop, Palette.values()[i], 1234L)
            }
            assertTrue("$typ $z: $anteil %", anteil >= 3)
        }
    }

    @Test
    fun `jede Figur ist von vorn und hinten sichtbar`() {
        for (k in BodyShape.values()) for (h in Headgear.values()) for (hinten in listOf(false, true)) {
            val anteil = bemalt { it.scale(1.8f, 1.8f); CharacterPainter.draw(it, Look(k, 1, 4, h), 0f, 0f, Haltung(vonHinten = hinten, geht = hinten, phase = 1f, zeitMs = 999L)) }
            assertTrue("$k $h hinten=$hinten: $anteil %", anteil >= 12)
        }
    }

    @Test
    fun `jeder Baustil steht in jeder Groesse`() {
        for (stil in BuildingStyle.values()) for (w in 2..3) for (h in 2..3) {
            val haus = Building("b$stil$w$h", "Haus", 0, 0, w, h, stil, colorSlot = w + h, locked = w == 3)
            assertTrue("$stil", bemalt { it.scale(0.5f, 0.5f); MapRenderer.drawBuilding(it, haus); MapRenderer.drawHausLicht(it, haus, 5L) } >= 8)
        }
    }

    private fun szene(einfach: Boolean, binden: (IsoView) -> Unit): IntArray {
        val view = IsoView(ApplicationProvider.getApplicationContext<Context>())
        view.einfach = einfach
        view.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 640, 400)
        binden(view)
        val b = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b))
        Thread.sleep(450) // Aufblenden abwarten
        view.draw(Canvas(b))
        return IntArray(64) { b.getPixel(40 + it % 8 * 80, 25 + it / 8 * 50) }
    }

    @Test
    fun `jeder Raum und die Aussenkarte ergeben ein Bild`() {
        for (palette in Palette.values()) {
            val raum = Room("r", "Raum", 9, 7, palette).apply {
                doors.add(Door(Wall.N, 2)); doors.add(Door(Wall.W, 3, targetRoomId = "x", locked = true))
                doors.add(Door(Wall.S, 4)); doors.add(Door(Wall.O, 2, targetRoomId = "y", locked = true))
                props.add(Prop("p", PropType.KAMIN, 4, 1, "Kamin", states = mutableMapOf("an" to true)))
            }
            for (einfach in listOf(false, true)) {
                assertTrue("$palette einfach=$einfach", szene(einfach) { it.bind(raum, 4 to 3) }.toSet().size > 12)
            }
        }
        val save = DemoWorld.newSave("Demo")
        assertTrue(szene(false) { it.bindKarte(save.world.outdoor!!, 6 to 6) }.toSet().size > 20)
    }

    @Test
    fun `am Kartenrand liegt Nebel und die Grenze leuchtet`() {
        val map = DemoWorld.newSave("Demo").world.outdoor!!
        val schmuck = Kartenschmuck(map)
        assertTrue(schmuck.nebel.size > 100)
        assertTrue(schmuck.grenze.isNotEmpty())
        assertTrue(schmuck.wasser.isNotEmpty())
    }
}
