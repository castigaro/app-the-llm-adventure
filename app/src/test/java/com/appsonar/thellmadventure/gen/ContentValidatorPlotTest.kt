package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Plot tags, plot-only locks and name checks when the AI builds places. */
@RunWith(RobolectricTestRunner::class)
class ContentValidatorPlotTest {

    private fun room(doors: JSONArray = JSONArray(), props: JSONArray = JSONArray(), figures: JSONArray = JSONArray()) =
        JSONObject().apply {
            put("name", "Kammer"); put("breite", 8); put("hoehe", 6); put("palette", "stahl")
            put("tueren", doors); put("requisiten", props); put("figuren", figures); put("planId", "")
        }

    private fun door(wall: String, pos: Int, locked: Boolean, planId: String = "") = JSONObject().apply {
        put("wand", wall); put("pos", pos); put("verschlossen", locked); put("hinweis", "Klemmt."); put("name", "Tür"); put("planId", planId)
    }

    private fun prop(type: String, tx: Int, name: String, locked: Boolean = false, planId: String = "", item: JSONObject? = null) =
        JSONObject().apply {
            put("typ", type); put("tx", tx); put("ty", 2); put("name", name); put("farbe", 0); put("blockiert", false)
            put("zustaende", JSONObject().put("verschlossen", locked))
            put("enthaeltItem", item ?: JSONObject.NULL)
            put("planId", planId)
        }

    private fun item(name: String, planId: String = "") = JSONObject().put("name", name).put("beschreibung", "…").put("planId", planId)

    private fun figure(name: String, card: String, planId: String = "") = JSONObject().apply {
        put("name", name); put("rolle", "Fischerin"); put("charakterkarte", card); put("tx", 4); put("ty", 3); put("planId", planId)
    }

    private val plotTags get() = PlanTags(
        listOf(
            Placement("L1", "Tür des Leuchtturms", "", Slot.ENTRANCE_LOCK, forced = true),
            Placement("L2", "Versiegelte Flasche", "", Slot.CONTAINER_LOCK, forced = false),
            Placement("G3", "Lampenöl", "", Slot.ITEM, forced = true),
        ),
        reserved = setOf("leere laterne", "alte fischerin"),
    )

    @Test
    fun `only plot locks stay locked`() {
        val world = WorldState()
        val tags = plotTags
        val json = room(
            doors = JSONArray().put(door("n", 4, locked = true)).put(door("o", 2, locked = true, planId = "L1")),
            props = JSONArray()
                .put(prop("kiste", 1, "Kiste", locked = true))
                .put(prop("fass", 3, "Versiegelte Flasche", locked = false, planId = "L2", item = item("Kram"))),
        )

        val room = ContentValidator.buildRoom(json, world, tags = tags)

        val north = room.doors.single { it.wall == Wall.N }
        val east = room.doors.single { it.wall == Wall.O }
        assertFalse(north.locked)
        assertNull(north.lockHint)
        assertTrue(east.locked)
        assertEquals(world.doorKey(room.id, east), tags.placed["L1"])
        assertNull(room.props.single { it.name == "Kiste" }.states["verschlossen"])
        val bottle = room.props.single { it.name == "Versiegelte Flasche" }
        assertEquals(true, bottle.states["verschlossen"])
        assertNull("the engine fills a plot lock", bottle.itemId)
        assertEquals(bottle.id, tags.placed["L2"])
    }

    @Test
    fun `a building is locked only as a plot lock`() {
        val world = WorldState().also { it.outdoor = OutdoorMap() }
        fun building(name: String, tx: Int, planId: String) = JSONObject().apply {
            put("name", name); put("tx", tx); put("ty", 2); put("breite", 2); put("tiefe", 2); put("stil", "haus"); put("farbe", 1)
            put("verschlossen", true); put("hinweis", "Zu."); put("planId", planId)
        }
        val json = JSONObject().apply {
            put("name", "Strand"); put("palette", "sand"); put("planId", "")
            put("gelaende", JSONArray().apply { repeat(12) { put("gggggggggggg") } })
            put("gebaeude", JSONArray().put(building("Schuppen", 1, "")).put(building("Leuchtturm", 6, "L1")))
            put("requisiten", JSONArray()); put("figuren", JSONArray())
        }
        val tags = plotTags

        val parcel = ContentValidator.buildParcel(json, world, 0, 0, tags)

        val buildings = parcel.buildingIds.map { world.outdoor!!.buildings[it]!! }
        assertFalse(buildings.single { it.name == "Schuppen" }.locked)
        val tower = buildings.single { it.name == "Leuchtturm" }
        assertTrue(tower.locked)
        assertEquals(tower.id, tags.placed["L1"])
    }

    @Test
    fun `fillers never take a plot name and get a numeral for a used name`() {
        val world = WorldState()
        world.addItem(Item(world.nextId("i"), "Kerze"))
        world.addNpc(Npc(world.nextId("n"), "Jorin", "r0", 1, 1))
        val tags = plotTags
        val json = room(
            props = JSONArray()
                .put(prop("kiste", 1, "Kiste A", item = item("Kerze")))
                .put(prop("kiste", 3, "Kiste B", item = item("Leere Laterne")))
                .put(prop("kiste", 5, "Kiste C", item = item("Altes Öl", planId = "G3")))
                .put(prop("kiste", 6, "Kiste D", item = item("Die leere Laterne des Wärters"))),
            figures = JSONArray()
                .put(figure("Jorin", "Ein zweiter Jorin, der niemandem auffällt."))
                .put(figure("Alte Fischerin", "Sie gehört in eine andere Gegend dieser Welt.")),
        )

        val room = ContentValidator.buildRoom(json, world, tags = tags)

        assertEquals("Kerze II", world.items[room.props.single { it.name == "Kiste A" }.itemId]!!.name)
        assertNull(room.props.single { it.name == "Kiste B" }.itemId)
        // A longer name would still pass for the plot item under the matching rule.
        assertNull(room.props.single { it.name == "Kiste D" }.itemId)
        // The requested plot item keeps its plan name.
        val oil = world.items[room.props.single { it.name == "Kiste C" }.itemId]!!
        assertEquals("Lampenöl", oil.name)
        assertEquals(oil.id, tags.placed["G3"])
        assertEquals(listOf("Jorin II"), room.npcIds.map { world.npcs[it]!!.name })
        assertEquals(1, world.items.values.count { it.name == "Kerze" })
    }

    @Test
    fun `weak character cards get a fallback`() {
        val world = WorldState()
        val json = room(
            figures = JSONArray()
                .put(figure("Mira", "n3"))
                .put(figure("Alma", "Eine Köchin, die jedes Gewürz beim Namen kennt.")),
        )

        ContentValidator.buildRoom(json, world)

        val cards = world.npcs.values.associate { it.name to it.characterCard }
        assertTrue(cards["Mira"]!!.startsWith("Mira, Fischerin."))
        assertEquals("Eine Köchin, die jedes Gewürz beim Namen kennt.", cards["Alma"])
        assertTrue(ContentValidator.characterCard("Kurz.", "Tobi", "Wirt").startsWith("Tobi, Wirt."))
        assertTrue(ContentValidator.characterCard("F1.", "Ida", "Botin").startsWith("Ida, Botin."))
    }
}
