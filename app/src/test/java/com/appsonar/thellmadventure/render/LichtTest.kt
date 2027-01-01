package com.appsonar.thellmadventure.render

import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LichtTest {

    private fun raum() = Room("r1", "Stube", 8, 6, Palette.ROST).apply {
        doors.add(Door(Wall.N, 3, targetRoomId = "r2"))
        props.add(Prop("p1", PropType.KAMIN, 2, 1, "Kamin"))
        props.add(Prop("p2", PropType.KISTE, 5, 3, "Kiste"))
    }

    @Test
    fun `Feuer leuchtet nur wenn es brennt und Lampen ausser sie sind aus`() {
        val kamin = Prop("p1", PropType.KAMIN, 1, 1, "Kamin")
        assertNull(Lichtquellen.von(kamin))
        kamin.states["an"] = true
        assertNotNull(Lichtquellen.von(kamin))
        val lampe = Prop("p2", PropType.LAMPE, 1, 1, "Lampe")
        assertNotNull(Lichtquellen.von(lampe))
        lampe.states["an"] = false
        assertNull(Lichtquellen.von(lampe))
    }

    @Test
    fun `unentdeckte Tueren leuchten`() {
        val r = raum()
        assertEquals(0, Lichtquellen.imRaum(r).size)
        r.doors[0].targetRoomId = null
        assertEquals(RoomRenderer.UNBEKANNT, Lichtquellen.imRaum(r).single().farbe)
    }

    @Test
    fun `der Stand aendert sich genau bei Licht und Tueren`() {
        val r = raum()
        val anfang = Lichtquellen.stand(r)
        r.props[1].states["offen"] = true
        r.props[1].itemId = "i1"
        assertEquals("Kiste öffnen ändert das Licht nicht", anfang, Lichtquellen.stand(r))
        r.props[0].states["an"] = true
        val brennt = Lichtquellen.stand(r)
        assertNotEquals(anfang, brennt)
        r.doors[0].locked = true
        assertNotEquals(brennt, Lichtquellen.stand(r))
    }
}
