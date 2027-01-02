package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.game.Pathfinder
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.IconArchetype
import com.appsonar.thellmadventure.world.IconMaterial
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.SLOT_COLORS
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContentValidatorTest {

    private fun roomJson(build: JSONObject.() -> Unit): JSONObject =
        JSONObject().apply {
            put("name", "Testraum")
            put("breite", 8)
            put("hoehe", 6)
            put("palette", "stahl")
            put("tueren", JSONArray())
            put("requisiten", JSONArray())
            put("figuren", JSONArray())
            build()
        }

    @Test
    fun `oversized room is clamped to the maximum`() {
        val world = WorldState()
        val json = roomJson {
            put("breite", 99)
            put("hoehe", 99)
        }
        val room = ContentValidator.buildRoom(json, world)
        assertEquals(Limits.MAX_ROOM_W, room.w)
        assertEquals(Limits.MAX_ROOM_H, room.h)
    }

    @Test
    fun `unknown prop type is dropped`() {
        val world = WorldState()
        val json = roomJson {
            put("requisiten", JSONArray().apply {
                put(prop("kiste", 2, 2))
                put(prop("warpkern", 3, 3))
            })
        }
        val room = ContentValidator.buildRoom(json, world)
        assertEquals(1, room.props.size)
        assertEquals("KISTE", room.props.first().type.name)
    }

    @Test
    fun `props on the same tile are not placed twice`() {
        val world = WorldState()
        val json = roomJson {
            put("requisiten", JSONArray().apply {
                put(prop("kiste", 2, 2))
                put(prop("fass", 2, 2))
            })
        }
        val room = ContentValidator.buildRoom(json, world)
        assertEquals(1, room.props.size)
    }

    @Test
    fun `back door to the origin room is enforced and open`() {
        val world = WorldState()
        val origin = Room("r1", "Halle", 8, 6)
        val door = Door(Wall.O, 3) // player walks through the east wall …
        val json = roomJson {
            // AI delivers NO back door
            put("tueren", JSONArray().put(doorJson("n", 4)))
        }
        val room = ContentValidator.buildRoom(json, world, origin = origin to door)
        // … so the new room must get a west door back to r1
        val back = room.doors.firstOrNull { it.wall == Wall.W }
        assertNotNull(back)
        assertEquals("r1", back!!.targetRoomId)
        assertTrue(!back.locked)
    }

    @Test
    fun `blocking props that cut off doors are made walkable`() {
        val world = WorldState()
        // Two doors on opposite walls, a solid wall between them
        val json = roomJson {
            put("breite", 5)
            put("hoehe", 5)
            put("tueren", JSONArray().apply {
                put(doorJson("n", 2))
                put(doorJson("s", 2))
            })
            put("requisiten", JSONArray().apply {
                // Wall across y=2 blocks the way between the doors
                for (x in 0 until 5) put(prop("stein", x, 2))
            })
        }
        val room = ContentValidator.buildRoom(json, world)
        val north = room.doors.first { it.wall == Wall.N }.tile(room.w, room.h)
        val south = room.doors.first { it.wall == Wall.S }.tile(room.w, room.h)
        val path = Pathfinder.findPath(room.w, room.h, room::walkable, north, south)
        assertTrue("Türen müssen verbunden sein", path.isNotEmpty())
    }

    @Test
    fun `contained item is created and wired up`() {
        val world = WorldState()
        val json = roomJson {
            put("requisiten", JSONArray().apply {
                put(prop("truhe", 2, 2).apply {
                    put("enthaeltItem", JSONObject().apply {
                        put("name", "Goldkelch")
                        put("beschreibung", "Glänzt.")
                        put("icon", JSONObject().put("motiv", "krug").put("material", "messing").put("farbe", 3).put("leuchtet", false).put("abgenutzt", false))
                    })
                })
            })
        }
        val room = ContentValidator.buildRoom(json, world)
        val chest = room.props.first()
        assertNotNull(chest.itemId)
        val item = world.items[chest.itemId]
        assertNotNull(item)
        assertEquals("Goldkelch", item!!.name)
        assertEquals("prop:${chest.id}", item.holder)
    }

    @Test
    fun `unknown icon motif falls back to derivation from the name`() {
        val icon = ContentValidator.buildIcon(
            JSONObject().put("motiv", "portal").put("farbe", 2), "Schlüssel"
        )
        // No crash – and the name leads to the matching motif
        assertEquals(IconArchetype.SCHLUESSEL, icon.motif)
    }

    @Test
    fun `valid icon motif is adopted with material and flags`() {
        val icon = ContentValidator.buildIcon(
            JSONObject().put("motiv", "kristall").put("material", "kristall")
                .put("farbe", 99).put("leuchtet", true).put("abgenutzt", true),
            "Seelenstein",
        )
        assertEquals(IconArchetype.KRISTALL, icon.motif)
        assertEquals(IconMaterial.KRISTALL, icon.material)
        assertTrue(icon.glows)
        assertTrue(icon.worn)
        // Color slot is clamped into the valid range
        assertTrue(icon.colorIdx in SLOT_COLORS.indices)
    }

    @Test
    fun `too many doors are capped at the maximum`() {
        val world = WorldState()
        val json = roomJson {
            put("tueren", JSONArray().apply {
                put(doorJson("n", 1)); put(doorJson("o", 1)); put(doorJson("s", 1))
                put(doorJson("w", 1)); put(doorJson("n", 3)); put(doorJson("s", 3))
            })
        }
        val room = ContentValidator.buildRoom(json, world)
        assertTrue(room.doors.size <= Limits.MAX_DOORS)
    }

    @Test
    fun `melody is clamped into its limits`() {
        val world = WorldState()
        val json = JSONObject().apply {
            put("tempo", 999)
            put("klang", "weich")
            put("akkorde", JSONArray().put("c").put("g"))
            put("bass", JSONArray().put(48).put(200))
            put("melodie", JSONArray().apply {
                put(JSONArray().put(200).put(1)) // too high → clamped
                put(JSONArray().put(0).put(9))    // rest, duration clamped
            })
        }
        val melody = ContentValidator.buildMelody(json, world)!!
        assertTrue(melody.tempoBpm in 60..120)
        assertTrue(melody.melody.all { it.midi == 0 || it.midi in 48..84 })
        assertTrue(melody.melody.all { it.duration in 1..4 })
        assertTrue(melody.bass.all { it in 36..72 })
    }

    @Test
    fun `melody without chords is null`() {
        val world = WorldState()
        assertNull(ContentValidator.buildMelody(JSONObject().put("akkorde", JSONArray()), world))
    }

    @Test
    fun `the room budget drops doors into the unknown, plot doors last, never the way back`() {
        val world = WorldState()
        val origin = Room("r1", "Halle", 8, 6)
        val door = Door(Wall.O, 3)
        val json = roomJson {
            put("tueren", JSONArray().put(doorJson("n", 4)).put(doorJson("s", 2).put("planId", "L1").put("verschlossen", true)))
        }
        val tags = PlanTags(listOf(Placement("L1", "Turmtür", "", Slot.ENTRANCE_LOCK, forced = false)))

        val one = ContentValidator.buildRoom(json, world, origin = origin to door, tags = tags, maxNewDoors = 1)
        val open = one.doors.filter { it.targetRoomId == null }
        assertEquals(listOf(Wall.S), open.map { it.wall })
        assertTrue(open.single().locked)
        assertEquals("r1", one.doors.single { it.wall == Wall.W }.targetRoomId)

        val full = ContentValidator.buildRoom(roomJson {}, world, origin = origin to door, maxNewDoors = 0)
        assertEquals(listOf("r1"), full.doors.map { it.targetRoomId })
    }

    private fun prop(type: String, tx: Int, ty: Int): JSONObject = JSONObject().apply {
        put("typ", type)
        put("tx", tx)
        put("ty", ty)
        put("name", type)
        put("farbe", 0)
        put("blockiert", true)
    }

    private fun doorJson(wall: String, pos: Int): JSONObject = JSONObject().apply {
        put("wand", wall)
        put("pos", pos)
        put("verschlossen", false)
        put("name", "Tür")
    }
}
