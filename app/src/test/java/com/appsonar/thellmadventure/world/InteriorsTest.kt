package com.appsonar.thellmadventure.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The room budget of a building and the quick way back out. */
class InteriorsTest {

    private fun building(style: BuildingStyle, w: Int, h: Int) = Building("b1", "Haus", 4, 4, w, h, style)

    @Test
    fun `the budget follows style and footprint`() {
        assertEquals(1, Interiors.budget(building(BuildingStyle.HUETTE, 2, 2)))
        assertEquals(2, Interiors.budget(building(BuildingStyle.HUETTE, 3, 2)))
        assertEquals(1, Interiors.budget(building(BuildingStyle.SCHEUNE, 2, 2)))
        assertEquals(2, Interiors.budget(building(BuildingStyle.SCHEUNE, 3, 3)))
        assertEquals(2, Interiors.budget(building(BuildingStyle.HAUS, 2, 2)))
        assertEquals(3, Interiors.budget(building(BuildingStyle.HAUS, 3, 2)))
        assertEquals(3, Interiors.budget(building(BuildingStyle.TURM, 1, 1)))
    }

    /** A 3×2 house (budget 3) with its hall and, behind the hall's north door, a kitchen. */
    private class House(val world: WorldState, val house: Building, val hall: Room, val kitchen: Room)

    private fun house(): House {
        val world = WorldState().also { it.outdoor = OutdoorMap() }
        val house = building(BuildingStyle.HAUS, 3, 2).also { world.outdoor!!.buildings[it.id] = it }
        val hall = Room("r1", "Diele", 8, 6).also(world::addRoom)
        val kitchen = Room("r2", "Küche", 6, 4).also(world::addRoom)
        hall.doors.add(Door(Wall.S, 3, targetRoomId = "welt:b1"))
        hall.doors.add(Door(Wall.N, 3, targetRoomId = kitchen.id))
        kitchen.doors.add(Door(Wall.S, 2, targetRoomId = hall.id))
        house.targetRoomId = hall.id
        return House(world, house, hall, kitchen)
    }

    @Test
    fun `the interior is every room reached from the entrance`() {
        val h = house()
        val cellar = Room("r3", "Keller", 6, 4).also(h.world::addRoom)

        assertEquals(setOf("r1", "r2"), Interiors.rooms(h.world, h.house))
        assertEquals(h.house, Interiors.buildingOf(h.world, h.kitchen.id))
        assertNull("a room of no building", Interiors.buildingOf(h.world, cellar.id))
    }

    @Test
    fun `the quick way back leads in front of the entrance, only from inside`() {
        val h = house()

        assertEquals(h.house.doorTile(), Interiors.exitTile(h.world, h.kitchen.id))
        assertEquals(5 to 6, Interiors.exitTile(h.world, h.hall.id))
        assertNull(Interiors.exitTile(h.world, "outdoors"))
    }

    @Test
    fun `new doors count the rooms there are and every door still open`() {
        val h = house()
        val passing = Door(Wall.O, 2).also(h.kitchen.doors::add)

        // Two rooms, the new one behind the kitchen's east door: the house is full.
        assertEquals(0, Interiors.newDoorsAllowed(h.world, h.house, passing))
        h.kitchen.doors.remove(passing)
        h.hall.doors.add(Door(Wall.O, 2))
        val another = Door(Wall.W, 2).also(h.kitchen.doors::add)
        // The hall's open east door holds the last place, so the room behind the kitchen may open nothing more.
        assertEquals(0, Interiors.newDoorsAllowed(h.world, h.house, another))
        assertEquals(Int.MAX_VALUE, Interiors.newDoorsAllowed(h.world, null, another))

        val tower = Building("b2", "Turm", 10, 4, 1, 1, BuildingStyle.TURM)
        assertEquals("a fresh tower: the entrance room and two more", 2, Interiors.newDoorsAllowed(h.world, tower, null))
    }
}
