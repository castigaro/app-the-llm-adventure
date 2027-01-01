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

class LightingTest {

    private fun room() = Room("r1", "Stube", 8, 6, Palette.ROST).apply {
        doors.add(Door(Wall.N, 3, targetRoomId = "r2"))
        props.add(Prop("p1", PropType.KAMIN, 2, 1, "Kamin"))
        props.add(Prop("p2", PropType.KISTE, 5, 3, "Kiste"))
    }

    @Test
    fun `fire glows only while burning, and lamps unless they are off`() {
        val fireplace = Prop("p1", PropType.KAMIN, 1, 1, "Kamin")
        assertNull(LightSources.from(fireplace))
        fireplace.states["an"] = true
        assertNotNull(LightSources.from(fireplace))
        val lamp = Prop("p2", PropType.LAMPE, 1, 1, "Lampe")
        assertNotNull(LightSources.from(lamp))
        lamp.states["an"] = false
        assertNull(LightSources.from(lamp))
    }

    @Test
    fun `undiscovered doors glow`() {
        val r = room()
        assertEquals(0, LightSources.inRoom(r).size)
        r.doors[0].targetRoomId = null
        assertEquals(RoomRenderer.UNKNOWN, LightSources.inRoom(r).single().color)
    }

    @Test
    fun `the state changes exactly with light and doors`() {
        val r = room()
        val initial = LightSources.state(r)
        r.props[1].states["offen"] = true
        r.props[1].itemId = "i1"
        assertEquals("Kiste öffnen ändert das Licht nicht", initial, LightSources.state(r))
        r.props[0].states["an"] = true
        val burning = LightSources.state(r)
        assertNotEquals(initial, burning)
        r.doors[0].locked = true
        assertNotEquals(burning, LightSources.state(r))
    }
}
