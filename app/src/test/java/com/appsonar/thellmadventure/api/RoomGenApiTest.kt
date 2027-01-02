package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Interiors
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Room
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomGenApiTest {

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

    private fun anthropic(text: String) = MockResponse().setBody(JSONObject().apply {
        put("stop_reason", "end_turn")
        put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 5))
        put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
    }.toString())

    /** World with a start room whose east door leads into the unknown. */
    private fun saveWithOrigin(): GameSave {
        val world = WorldState()
        val origin = Room(world.nextId("r"), "Halle", 8, 6)
        origin.doors.add(Door(Wall.O, 3))
        world.addRoom(origin)
        return GameSave(name = "T", world = world, roomId = origin.id)
    }

    private fun validAnswer(): String = JSONObject().apply {
        put("raum", JSONObject().apply {
            put("name", "Stille Kammer")
            put("breite", 8)
            put("hoehe", 6)
            put("palette", "stahl")
            put("tueren", JSONArray().put(JSONObject().apply {
                put("wand", "n"); put("pos", 4); put("verschlossen", false); put("name", "Tür")
            }))
            put("requisiten", JSONArray())
            put("figuren", JSONArray())
        })
        put("fakt", "Hier riecht es nach altem Papier.")
    }.toString()

    /** Hooks a hidden goal object together with a story into the world. */
    private fun hiddenGoal(save: GameSave): Item {
        val world = save.world
        val goal = Item(world.nextId("i"), "Amulett", holder = StorySynthApi.HOLDER_HIDDEN)
        world.addItem(goal)
        world.story = Story(
            title = "Das Echo",
            premise = "Etwas wartet.",
            secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id, paraphrase = "Das Amulett"),
        )
        return goal
    }

    @Test
    fun `generated room is manifested and the door is wired up`() {
        val save = saveWithOrigin()
        val origin = save.world.room(save.roomId)!!
        val door = origin.doors.first()
        server.enqueue(anthropic(validAnswer()))

        val room = RoomGenApi.generate(context, save, origin, door)

        assertEquals(room.id, door.targetRoomId)
        assertNotNull(save.world.room(room.id))
        // Back door through the west wall to the origin room, open
        val back = room.doors.first { it.wall == Wall.W }
        assertEquals(origin.id, back.targetRoomId)
        assertTrue(!back.locked)
        // Discovery is manifested as a fact
        assertTrue(save.world.facts.any { it.contains("entdeckt hinter") })
        assertEquals(1, server.requestCount)
        assertEquals("the planner builds rooms", "claude-sonnet-5", JSONObject(server.takeRequest().body.readUtf8()).getString("model"))
    }

    @Test
    fun `invalid answer is retried once with an error text`() {
        val save = saveWithOrigin()
        val origin = save.world.room(save.roomId)!!
        server.enqueue(anthropic("{}")) // valid JSON, but without 'raum'
        server.enqueue(anthropic(validAnswer()))

        val room = RoomGenApi.generate(context, save, origin, origin.doors.first())

        assertNotNull(save.world.room(room.id))
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val retryBody = server.takeRequest().body.readUtf8()
        assertTrue("Retry muss den Fehler nennen", retryBody.contains("ungültig"))
    }

    @Test
    fun `generation aborts after the second failed attempt`() {
        val save = saveWithOrigin()
        val origin = save.world.room(save.roomId)!!
        server.enqueue(anthropic("{}"))
        server.enqueue(anthropic("{}"))

        val result = runCatching { RoomGenApi.generate(context, save, origin, origin.doors.first()) }

        assertTrue(result.isFailure)
        assertEquals(2, server.requestCount)
        // Nothing was manifested half-finished
        assertEquals(1, save.world.rooms.size)
    }

    @Test
    fun `the old goal placement is gone – a hidden goal stays hidden without a plot`() {
        val save = saveWithOrigin()
        val world = save.world
        val goal = hiddenGoal(save)
        while (world.rooms.size < Limits.MAX_PLACES - 2) world.addRoom(Room(world.nextId("r"), "Füllraum", 6, 4))
        server.enqueue(anthropic(validAnswer()))

        val origin = world.room(save.roomId)!!
        RoomGenApi.generate(context, save, origin, origin.doors.first())

        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
        val prompt = JSONObject(server.takeRequest().body.readUtf8()).toString()
        assertTrue("zielHier" !in prompt && "PLATZIERE HIER" !in prompt)
    }

    @Test
    fun `the room realises the requested plot elements under their plan names`() {
        val save = saveWithOrigin()
        val world = save.world
        val goal = hiddenGoal(save)
        // The last stage is open: now the goal's door and the fire are asked for.
        world.plot = PlotFixtures.plot().also {
            it.bindings["G1"] = goal.id
            it.progress.stageIndex = 3
        }
        server.enqueue(anthropic(JSONObject().apply {
            put("raum", JSONObject().apply {
                put("name", "Fischerstube"); put("breite", 8); put("hoehe", 6); put("palette", "holz"); put("planId", "")
                put("tueren", JSONArray().put(JSONObject().apply {
                    put("wand", "n"); put("pos", 4); put("verschlossen", true); put("hinweis", "Rost am Schloss.")
                    put("name", "Schwere Tür"); put("planId", "L1")
                }))
                put("requisiten", JSONArray()
                    .put(JSONObject().apply {
                        put("typ", "kiste"); put("tx", 2); put("ty", 2); put("name", "Kiste"); put("farbe", 0); put("blockiert", true)
                        put("enthaeltItem", JSONObject().put("name", "Laterne, leer").put("beschreibung", "Verbeult.").put("planId", "G2"))
                        put("planId", "")
                    })
                    .put(JSONObject().apply {
                        put("typ", "kamin"); put("tx", 5); put("ty", 2); put("name", "Feuerstelle"); put("farbe", 0); put("blockiert", true)
                        put("enthaeltItem", JSONObject.NULL); put("planId", "X1")
                    }))
                put("figuren", JSONArray())
            })
            put("fakt", "Es riecht nach Tran.")
        }.toString()))

        val origin = world.room(save.roomId)!!
        val room = RoomGenApi.generate(context, save, origin, origin.doors.first())

        val prompt = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(prompt, "PLATZIERE HIER" in prompt && "L1 „Tür des Leuchtturms“" in prompt && "X1 „Leuchtfeuer“" in prompt)
        val plot = world.plot!!
        // Not requested here: the lantern in the chest is a plain filler.
        assertTrue(plot.bindings["G2"] == null)
        val door = room.doors.single { it.wall == Wall.N }
        assertTrue(door.locked)
        assertEquals("Tür des Leuchtturms", door.label)
        assertEquals(world.doorKey(room.id, door), plot.bindings["L1"])
        assertEquals("Leuchtfeuer", room.props.single { it.id == plot.bindings["X1"] }.name)
        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
    }

    @Test
    fun `generateInterior enforces the back door to the outside`() {
        val world = WorldState()
        world.outdoor = OutdoorMap()
        val parcel = Parcel(world.nextId("g"), 0, 0, "Wiese")
        world.outdoor!!.addParcel(parcel)
        val building = Building(world.nextId("b"), "Kate", tx = 4, ty = 4, w = 2, h = 2)
        world.outdoor!!.buildings[building.id] = building
        parcel.buildingIds.add(building.id)
        val save = GameSave(name = "T", world = world, roomId = GameSave.PLACE_OUTDOORS)
        server.enqueue(anthropic(validAnswer()))

        val room = RoomGenApi.generateInterior(context, save, building)

        // The building is wired up, the south wall leads outside
        assertEquals(room.id, building.targetRoomId)
        val back = room.doors.first { it.wall == Wall.S }
        assertEquals("welt:${building.id}", back.targetRoomId)
        assertTrue(!back.locked)
    }

    /** A building of [style] on a meadow, still without an interior. */
    private fun saveWithBuilding(style: BuildingStyle): Pair<GameSave, Building> {
        val world = WorldState()
        world.outdoor = OutdoorMap()
        val parcel = Parcel(world.nextId("g"), 0, 0, "Wiese")
        world.outdoor!!.addParcel(parcel)
        val building = Building(world.nextId("b"), "Kate", tx = 4, ty = 4, w = 2, h = 2, style = style)
        world.outdoor!!.buildings[building.id] = building
        parcel.buildingIds.add(building.id)
        return GameSave(name = "T", world = world, roomId = GameSave.PLACE_OUTDOORS) to building
    }

    private fun userText(): String =
        JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages").getJSONObject(0).getString("content")

    @Test
    fun `a small hut is a single room – its door into the unknown is dropped`() {
        val (save, hut) = saveWithBuilding(BuildingStyle.HUETTE)
        server.enqueue(anthropic(validAnswer()))

        val room = RoomGenApi.generateInterior(context, save, hut)

        assertTrue(userText().contains("letzte Raum dieses Gebäudes"))
        assertEquals(listOf("welt:${hut.id}"), room.doors.map { it.targetRoomId })
    }

    @Test
    fun `a house stops growing at its budget – only the way back remains`() {
        val (save, house) = saveWithBuilding(BuildingStyle.HAUS)
        server.enqueue(anthropic(validAnswer()))
        server.enqueue(anthropic(validAnswer()))

        val hall = RoomGenApi.generateInterior(context, save, house)
        assertTrue(userText().contains("noch Platz für 1 weitere"))
        val north = hall.doors.single { it.targetRoomId == null }

        val last = RoomGenApi.generate(context, save, hall, north)
        assertTrue(userText().contains("letzte Raum dieses Gebäudes"))
        assertEquals("only the way back", listOf(hall.id), last.doors.map { it.targetRoomId })
        assertEquals(setOf(hall.id, last.id), Interiors.rooms(save.world, house))
    }

    @Test
    fun `every place prompt allows one hint object and no repeated hint`() {
        val save = saveWithOrigin()
        val origin = save.world.room(save.roomId)!!
        server.enqueue(anthropic(validAnswer()))

        RoomGenApi.generate(context, save, origin, origin.doors.first())

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("Höchstens EIN Hinweis-Ding"))
        assertTrue(body.contains("nie ein Hinweis, den es anderswo schon gibt"))
        assertTrue(body.contains("wo das Gesuchte zu finden ist"))
    }
}
