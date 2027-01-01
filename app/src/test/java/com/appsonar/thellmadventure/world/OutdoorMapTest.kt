package com.appsonar.thellmadventure.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric because of org.json (toJson/fromJson round trip).
@RunWith(RobolectricTestRunner::class)
class OutdoorMapTest {

    private fun mapWithTwoParcels(): OutdoorMap {
        val map = OutdoorMap()
        map.addParcel(Parcel("g1", 0, 0, "Wiese"))
        map.addParcel(Parcel("g2", -1, 0, "Westhang"))
        return map
    }

    @Test
    fun `global tiles find their parcel even at negative coordinates`() {
        val map = mapWithTwoParcels()
        assertEquals("g1", map.parcelForTile(0, 0)?.id)
        assertEquals("g1", map.parcelForTile(11, 11)?.id)
        assertEquals("g2", map.parcelForTile(-1, 5)?.id)
        assertEquals("g2", map.parcelForTile(-12, 0)?.id)
        assertNull(map.parcelForTile(12, 0))
        assertNull(map.parcelForTile(0, -1))
    }

    @Test
    fun `walkable respects terrain, buildings and blocking props`() {
        val map = mapWithTwoParcels()
        val g1 = map.parcels["g1"]!!
        g1.setTerrainLocal(3, 3, Terrain.WASSER)
        assertFalse("Wasser ist nicht begehbar", map.walkable(3, 3))
        assertTrue(map.walkable(4, 4))

        val house = Building("b1", "Haus", tx = 5, ty = 5, w = 2, h = 2)
        map.buildings[house.id] = house
        assertFalse("Gebäudekorpus blockiert", map.walkable(5, 5))
        assertFalse(map.walkable(6, 6))
        assertTrue("Die Eingangskachel bleibt begehbar", map.walkable(house.doorTile().first, house.doorTile().second))

        g1.props.add(Prop("p1", PropType.STEIN, 8, 8, "Fels"))
        assertFalse("Blocker-Requisite blockiert", map.walkable(8, 8))
        g1.props.add(Prop("p2", PropType.TEPPICH, 9, 9, "Matte", blocksTile = false))
        assertTrue("Begehbare Requisite blockiert nicht", map.walkable(9, 9))
    }

    @Test
    fun `frontierAt detects only walkable edge tiles facing missing neighbors`() {
        val map = mapWithTwoParcels()
        // East edge of g1 (lx=11): (1,0) is missing beyond it
        assertEquals(1 to 0, map.frontierAt(11, 5))
        // West edge of g1 (lx=0): g2 lies beyond it → no fog edge
        assertNull(map.frontierAt(0, 5))
        // North edge of g2: (-1,-1) is missing beyond it
        assertEquals(-1 to -1, map.frontierAt(-6, 0))
        // An edge tile on water is no gate
        map.parcels["g1"]!!.setTerrainLocal(11, 7, Terrain.WASSER)
        assertNull(map.frontierAt(11, 7))
        // A tile in the middle of the parcel is no edge
        assertNull(map.frontierAt(5, 5))
    }

    @Test
    fun `bounds enclose all parcels`() {
        val map = mapWithTwoParcels()
        val b = map.bounds()
        assertEquals(-12, b[0])
        assertEquals(0, b[1])
        assertEquals(12, b[2])
        assertEquals(12, b[3])
    }

    @Test
    fun `JSON round trip keeps terrain, buildings and props`() {
        val map = mapWithTwoParcels()
        val g1 = map.parcels["g1"]!!
        g1.setTerrainLocal(2, 3, Terrain.WEG)
        g1.setTerrainLocal(4, 4, Terrain.WASSER)
        g1.props.add(Prop("p1", PropType.BRUNNEN, 6, 6, "Brunnen", colorSlot = 5))
        g1.npcIds.add("n1")
        val house = Building(
            "b1", "Mühle", tx = 3, ty = 7, w = 3, h = 2,
            style = BuildingStyle.SCHEUNE, colorSlot = 2,
            targetRoomId = null, locked = true, lockHint = "Zugesperrt.",
        )
        map.buildings[house.id] = house
        g1.buildingIds.add(house.id)

        val loaded = OutdoorMap.fromJson(map.toJson())!!

        assertEquals(map.parcels.keys, loaded.parcels.keys)
        val g1New = loaded.parcels["g1"]!!
        assertTrue(g1New.terrain.contentEquals(g1.terrain))
        assertEquals(1, g1New.props.size)
        assertEquals(listOf("n1"), g1New.npcIds)
        assertEquals(listOf("b1"), g1New.buildingIds)
        val houseNew = loaded.buildings["b1"]!!
        assertEquals(BuildingStyle.SCHEUNE, houseNew.style)
        assertTrue(houseNew.locked)
        assertEquals("Zugesperrt.", houseNew.lockHint)
        assertNull(houseNew.targetRoomId)
        assertEquals(house.doorTile(), houseNew.doorTile())
    }

    @Test
    fun `broken JSON yields an empty but usable map`() {
        val loaded = OutdoorMap.fromJson(org.json.JSONObject("{\"parcels\": \"quatsch\"}"))
        assertNotNull(loaded)
        assertTrue(loaded!!.parcels.isEmpty())
        assertNull(OutdoorMap.fromJson(null))
    }
}
