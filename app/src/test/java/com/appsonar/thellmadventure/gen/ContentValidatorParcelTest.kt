package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.game.Pathfinder
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Terrain
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContentValidatorParcelTest {

    private fun worldWithMap(): WorldState {
        val world = WorldState()
        world.outdoor = OutdoorMap()
        return world
    }

    private fun parcelJson(build: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().apply {
            put("name", "Testgebiet")
            put("palette", "moos")
            put("gelaende", JSONArray().apply { repeat(12) { put("gggggggggggg") } })
            put("gebaeude", JSONArray())
            put("requisiten", JSONArray())
            put("figuren", JSONArray())
            build()
        }

    @Test
    fun `terrain rows are padded and unknown symbols become grass`() {
        val world = worldWithMap()
        val json = parcelJson {
            put("gelaende", JSONArray().apply {
                put("~~X")            // too short, unknown symbol
                put("wwwwwwwwwwwwwww") // too long
                // the remaining rows are missing entirely
            })
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        assertEquals(Terrain.WASSER, parcel.terrainLocal(0, 0))
        assertEquals(Terrain.GRAS, parcel.terrainLocal(2, 0))  // 'X' → grass
        assertEquals(Terrain.GRAS, parcel.terrainLocal(3, 0))  // missing → grass
        assertEquals(Terrain.WEG, parcel.terrainLocal(11, 1))  // truncated to 12
        assertEquals(Terrain.GRAS, parcel.terrainLocal(5, 5))  // missing row → grass
    }

    @Test
    fun `seam edge is adapted to walkable neighbors`() {
        val world = worldWithMap()
        // Existing neighbor to the west: all grass (east edge open)
        world.outdoor!!.addParcel(Parcel("g1", -1, 0, "Wiese"))
        // New parcel: west edge all water
        val json = parcelJson {
            put("gelaende", JSONArray().apply { repeat(12) { put("~ggggggggggg") } })
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        // At least GATE_WIDTH contiguous west tiles were cut walkable
        val walkable = (0 until 12).count { parcel.terrainLocal(0, it).walkable }
        assertTrue("Naht braucht ein Tor, begehbar=$walkable", walkable >= 3)
        // The gate is usable from both sides
        val gate = (0 until 12).first { parcel.terrainLocal(0, it).walkable }
        assertTrue(world.outdoor!!.walkable(0, gate))
        assertTrue(world.outdoor!!.walkable(-1, gate))
    }

    @Test
    fun `closed neighbor shore keeps the seam shut`() {
        val world = worldWithMap()
        // Neighbor to the west with a completely unwalkable east edge (rock wall)
        val neighbor = Parcel("g1", -1, 0, "Klippen")
        for (ly in 0 until 12) neighbor.setTerrainLocal(11, ly, Terrain.FELS)
        world.outdoor!!.addParcel(neighbor)

        val json = parcelJson {
            put("gelaende", JSONArray().apply { repeat(12) { put("~ggggggggggg") } })
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        // No gate forced – the west edge stays water
        assertTrue((0 until 12).none { parcel.terrainLocal(0, it).walkable })
    }

    @Test
    fun `water share is limited by the minimum share of walkable terrain`() {
        val world = worldWithMap()
        val json = parcelJson {
            put("gelaende", JSONArray().apply { repeat(12) { put("~~~~~~~~~~~~") } })
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        val walkable = (0 until 12 * 12).count {
            Terrain.fromSymbol(parcel.terrain[it])?.walkable == true
        }
        assertTrue(walkable >= (144 * Limits.MIN_WALKABLE_SHARE).toInt())
    }

    @Test
    fun `buildings are clamped and their entrance tile is cut free`() {
        val world = worldWithMap()
        val json = parcelJson {
            put("gelaende", JSONArray().apply { repeat(12) { put("~~~~~~~~~~~~") } })
            put("gebaeude", JSONArray()
                .put(JSONObject().apply {
                    put("name", "Mühle"); put("tx", 99); put("ty", -5)
                    put("breite", 9); put("tiefe", 1); put("stil", "scheune"); put("farbe", 2)
                    put("verschlossen", false); put("hinweis", JSONObject.NULL)
                })
            )
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        assertEquals(1, parcel.buildingIds.size)
        val house = world.outdoor!!.buildings[parcel.buildingIds.first()]!!
        // Footprint clamped to 2..3 and into the parcel (with margin)
        assertTrue(house.w in 2..3 && house.h in 2..3)
        assertTrue(house.tx >= 1 && house.tx + house.w <= 11)
        // The entrance tile was cut walkable
        val door = house.doorTile()
        assertTrue(world.outdoor!!.walkable(door.first, door.second))
    }

    @Test
    fun `props only on walkable free terrain`() {
        val world = worldWithMap()
        val json = parcelJson {
            put("gelaende", JSONArray().apply {
                put("~ggggggggggg")
                repeat(11) { put("gggggggggggg") }
            })
            put("requisiten", JSONArray()
                .put(JSONObject().put("typ", "stein").put("tx", 0).put("ty", 0).put("name", "Im Wasser").put("farbe", 0).put("blockiert", true))
                .put(JSONObject().put("typ", "warpkern").put("tx", 3).put("ty", 3).put("name", "Unsinn").put("farbe", 0).put("blockiert", true))
                .put(JSONObject().put("typ", "brunnen").put("tx", 5).put("ty", 5).put("name", "Brunnen").put("farbe", 5).put("blockiert", true))
                .put(JSONObject().put("typ", "fass").put("tx", 5).put("ty", 5).put("name", "Doppelt belegt").put("farbe", 6).put("blockiert", true))
            )
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        assertEquals(1, parcel.props.size)
        val fountain = parcel.props.first()
        assertEquals("Brunnen", fountain.name)
        // Local (5,5) became the global tile
        assertEquals(5 to 5, fountain.tx to fountain.ty)
    }

    @Test
    fun `characters land on free tiles with the parcel id as location`() {
        val world = worldWithMap()
        val json = parcelJson {
            put("figuren", JSONArray().put(JSONObject().apply {
                put("name", "Wanderin"); put("rolle", "Botin"); put("charakterkarte", "Eilig.")
                put("aussehen", JSONObject().put("koerper", "schlank").put("farbeA", 1).put("farbeB", 2).put("kopf", "kapuze"))
                put("tx", 4); put("ty", 4)
            }))
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        assertEquals(1, parcel.npcIds.size)
        val npc = world.npcs[parcel.npcIds.first()]!!
        assertEquals(parcel.id, npc.roomId)
        assertTrue(world.outdoor!!.walkable(npc.tx, npc.ty))
    }

    @Test
    fun `connectivity is enforced across the whole map`() {
        val world = worldWithMap()
        world.outdoor!!.addParcel(Parcel("g1", -1, 0, "Wiese"))
        // New parcel: a water wall separates the west edge from the rest
        val json = parcelJson {
            put("gelaende", JSONArray().apply { repeat(12) { put("g~gggggggggg") } })
        }
        val parcel = ContentValidator.buildParcel(json, world, 0, 0)

        // The parcel center must be reachable from the neighbor gate
        val gate = (0 until 12).first { parcel.terrainLocal(0, it).walkable }
        val b = world.outdoor!!.bounds()
        val path = Pathfinder.findPath(
            b[0], b[1], b[2], b[3], world.outdoor!!::walkable,
            0 to gate, 6 to 6,
        )
        assertTrue("Tor muss die Mitte erreichen", path.isNotEmpty())
    }

    @Test
    fun `duplicate parcel at the same grid cell is rejected`() {
        val world = worldWithMap()
        ContentValidator.buildParcel(parcelJson(), world, 0, 0)
        val result = runCatching { ContentValidator.buildParcel(parcelJson(), world, 0, 0) }
        assertTrue(result.isFailure)
    }
}
