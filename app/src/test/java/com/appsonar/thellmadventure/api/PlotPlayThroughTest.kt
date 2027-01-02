package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.game.GoalChecker
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A scripted player solves the fixture plot through generated places: the
 * AI answers place the requested plan ids (or skip them), the engine binds,
 * forces, opens and hands out – up to the goal.
 */
@RunWith(RobolectricTestRunner::class)
class PlotPlayThroughTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        LlmClient.resetForTest()
        LlmClient.anthropicUrl = server.url("/v1/messages").toString()
        ProviderSettings.save(
            context,
            primaryProvider = ProviderSettings.PROVIDER_ANTHROPIC,
            anthropicKey = "sk-test", anthropicModel = "claude-sonnet-5", anthropicEnabled = true,
            openaiKey = "", openaiModel = "gpt-4o-mini", openaiEnabled = false,
        )
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun answer(json: JSONObject) = MockResponse().setBody(JSONObject().apply {
        put("stop_reason", "end_turn")
        put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 5))
        put("content", JSONArray().put(JSONObject().put("type", "text").put("text", json.toString())))
    }.toString())

    private fun prompt(): String =
        JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages").getJSONObject(0).getString("content")

    private fun prop(type: String, tx: Int, name: String, planId: String = "", item: JSONObject? = null) = JSONObject().apply {
        put("typ", type); put("tx", tx); put("ty", 2); put("name", name); put("farbe", 0); put("blockiert", false)
        put("zustaende", JSONObject()); put("enthaeltItem", item ?: JSONObject.NULL); put("planId", planId)
    }

    private fun room(name: String, planId: String, doors: JSONArray, props: JSONArray) = JSONObject().put("raum", JSONObject().apply {
        put("name", name); put("breite", 8); put("hoehe", 6); put("palette", "stahl"); put("planId", planId)
        put("tueren", doors); put("requisiten", props); put("figuren", JSONArray())
    }).put("fakt", "$name liegt still da.")

    private fun icon() = JSONObject().put("motiv", "laterne").put("material", "messing").put("farbe", 3).put("leuchtet", false).put("abgenutzt", false)

    @Test
    fun `the fixture plot is solved through generated places`() {
        // A beach with the fisher's house (room for three rooms); the goal is hidden, the flint carried from the start.
        val world = WorldState().also { it.outdoor = OutdoorMap() }
        val beach = Parcel(world.nextId("g"), 0, 0, "Strand").also { world.outdoor!!.addParcel(it) }
        val hut = Building(world.nextId("b"), "Fischerhütte", 4, 4, 3, 2).also {
            world.outdoor!!.buildings[it.id] = it
            beach.buildingIds.add(it.id)
        }
        val goal = Item(world.nextId("i"), "Leuchtstein", holder = Item.HOLDER_HIDDEN).also(world::addItem)
        val flint = Item(world.nextId("i"), "Feuerstein", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        world.story = Story("Das Licht", "Der Turm ist dunkel.", secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id))
        val plot = PlotFixtures.plot().also {
            it.bindings["G1"] = goal.id
            it.bindings["G4"] = flint.id
        }
        world.plot = plot
        val save = GameSave(name = "T", world = world, roomId = GameSave.PLACE_OUTDOORS, ptx = 5, pty = 8)

        // 1. Inside the hut: the lantern of stage 1; the goal's door is held back for later.
        server.enqueue(answer(room(
            "Fischerstube", "",
            doors = JSONArray().put(JSONObject().apply {
                put("wand", "n"); put("pos", 3); put("verschlossen", false); put("hinweis", JSONObject.NULL)
                put("name", "Hintertür"); put("planId", "")
            }),
            props = JSONArray()
                .put(prop("kiste", 1, "Netzkiste", item = JSONObject().put("name", "Leere Laterne").put("beschreibung", "Verbeult.").put("icon", icon()).put("planId", "G2"))),
        )))
        val stube = RoomGenApi.generateInterior(context, save, hut)
        val first = prompt()
        assertTrue(first.contains("G2 „Leere Laterne“"))
        assertFalse("the goal's door waits for its stage", first.contains("L1 „"))
        val backDoor = stube.doors.single { it.wall == Wall.N }
        assertFalse(backDoor.locked)

        // 2. Taking the lantern completes stage 1; its reward is the key.
        GameEngine.apply(save, listOf(Effect.TakeItem(plot.bindings["G2"]!!)))
        assertEquals(1, plot.progress.stageIndex)
        val key = world.inventory().single { it.name == "Rostiger Schlüssel" }

        // 3. East of the beach: the fisher of stage 2 – the AI forgets the oil, the engine places it.
        server.enqueue(answer(JSONObject().put("parzelle", JSONObject().apply {
            put("name", "Dünen"); put("palette", "moos"); put("planId", "")
            put("gelaende", JSONArray().apply { repeat(12) { put("gggggggggggg") } })
            put("gebaeude", JSONArray()); put("requisiten", JSONArray())
            put("figuren", JSONArray().put(JSONObject().apply {
                put("name", "Alte Fischerin"); put("rolle", "Fischerin"); put("tx", 5); put("ty", 5); put("planId", "F1")
                put("charakterkarte", "Sie hat den Turm noch brennen sehen und kennt sein Signal.")
            }))
        }).put("fakt", "Der Wind pfeift.")))
        val dunes = ParcelGenApi.generate(context, save, gx = 1, gy = 0)
        assertTrue(prompt().contains("F1 „Alte Fischerin“"))
        val fisher = world.npcs[plot.bindings["F1"]]!!
        val oil = world.items[plot.bindings["G3"]]!!
        assertTrue(dunes.props.any { it.itemId == oil.id })
        assertNull("the secret is never forced", plot.bindings["L2"])

        // 4. The fisher tells the signal in dialogue – stage 2 is done, the tower chamber revealed.
        server.enqueue(answer(JSONObject().apply {
            put("sag", "Drei kurz, einmal lang – so rief der Turm.")
            put("optionen", JSONArray().put("Danke."))
            put("effekte", JSONArray().put("wissen:W1"))
        }))
        val told = DialogApi.turn(context, save, fisher, chosenOption = "Wie rief der Turm?")
        assertTrue(JSONObject(server.takeRequest().body.readUtf8()).systemText().contains("Verraten darfst du jetzt: W1"))
        GameEngine.apply(save, told.effects)
        assertEquals("Alte Fischerin", plot.progress.sources["W1"])
        assertEquals(2, plot.progress.stageIndex)
        assertTrue("O1" in plot.progress.revealed)

        // 5. Stage 3: the workshop behind the hut gets the fire and the locked tower door.
        GameEngine.apply(save, listOf(Effect.TakeItem(oil.id)))
        server.enqueue(answer(room(
            "Werkstatt", "",
            doors = JSONArray().put(JSONObject().apply {
                put("wand", "o"); put("pos", 2); put("verschlossen", true); put("hinweis", "Rost am Schloss.")
                put("name", "Turmtür"); put("planId", "L1")
            }),
            props = JSONArray().put(prop("kamin", 4, "Leuchtfeuer", planId = "X1")),
        )))
        val workshop = RoomGenApi.generate(context, save, stube, backDoor)
        assertTrue(prompt().contains("L1 „Tür des Leuchtturms“"))
        val towerDoor = workshop.doors.single { it.wall == Wall.O }
        assertTrue(towerDoor.locked)

        // Oil into the lantern: a planned recipe, made by the engine without asking the AI.
        val lantern = world.items[plot.bindings["G2"]]!!
        val requests = server.requestCount
        val filled = CraftApi.craft(context, save, listOf(lantern.id, oil.id)).newItem!!
        assertEquals(requests, server.requestCount)
        assertEquals(filled.id, plot.bindings["G5"])
        assertEquals("the recipe's tool stays", Item.HOLDER_INVENTORY, flint.holder)
        server.enqueue(answer(JSONObject().put("text", "Das Feuer lodert auf.").put("erfolg", true).put("effekte", JSONArray())))
        val fire = workshop.props.single { it.id == plot.bindings["X1"] }
        val lit = MutationApi.interact(context, save, workshop.id, fire, filled)
        server.takeRequest()
        GameEngine.apply(save, lit.effects)

        // Stage 3's reward opens the tower door; its content waits for the room behind.
        assertEquals(3, plot.progress.stageIndex)
        assertFalse(towerDoor.locked)
        assertEquals(Item.HOLDER_HIDDEN, goal.holder)
        assertTrue(key.holder == Item.HOLDER_INVENTORY)

        // 6. Behind the door: the house's last room with the goal (the AI's copy becomes the real goal).
        server.enqueue(answer(room(
            "Kammer", "O1",
            doors = JSONArray(),
            props = JSONArray().put(prop("truhe", 2, "Truhe", item = JSONObject().put("name", "Leuchtstein").put("beschreibung", "Glimmt.").put("icon", icon()).put("planId", "G1"))),
        )))
        val chamber = RoomGenApi.generate(context, save, workshop, towerDoor)
        val last = prompt()
        assertTrue(last.contains("G1 „Leuchtstein“"))
        assertTrue(last.contains("letzte Raum dieses Gebäudes"))
        assertTrue("the budget is used: only the way back", chamber.doors.none { it.targetRoomId == null })
        assertNull("a plot place is never a room", plot.bindings["O1"])
        assertEquals("Kammer", chamber.name)
        assertEquals(1, world.items.values.count { it.name == "Leuchtstein" })
        val chest = chamber.props.single { it.itemId == goal.id }

        // 7. Taking the goal completes the last stage – and wins.
        GameEngine.apply(save, listOf(Effect.TakeItem(goal.id)))
        assertTrue(plot.allStagesDone)
        assertNull(chest.itemId)
        assertTrue(GoalChecker.isReached(save))
    }
}
