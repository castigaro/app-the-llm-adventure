package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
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

    private fun validAnswer(goalHere: Boolean = false): String = JSONObject().apply {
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
        put("zielHier", goalHere)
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
    fun `goal object is force-placed shortly before the room limit`() {
        val save = saveWithOrigin()
        val world = save.world
        val goal = hiddenGoal(save)
        // Fill the world to just below the limit → forcePlace applies despite zielHier=false
        while (world.rooms.size < Limits.MAX_PLACES - 2) {
            world.addRoom(Room(world.nextId("r"), "Füllraum", 6, 4))
        }
        server.enqueue(anthropic(validAnswer()))

        val origin = world.room(save.roomId)!!
        val room = RoomGenApi.generate(context, save, origin, origin.doors.first())

        // The goal now lies in a prop of the new room
        assertTrue(goal.holder.startsWith("prop:"))
        assertTrue(room.props.any { it.itemId == goal.id })
    }

    @Test
    fun `goal object is not placed before the minimum room count`() {
        val save = saveWithOrigin()
        val goal = hiddenGoal(save)
        // Only the start room exists – the AI wants to hide the goal anyway.
        server.enqueue(anthropic(validAnswer(goalHere = true)))

        val origin = save.world.room(save.roomId)!!
        val room = RoomGenApi.generate(context, save, origin, origin.doors.first())

        // The guard ignores zielHier: the goal stays hidden.
        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
        assertTrue(room.props.none { it.itemId == goal.id })
    }

    @Test
    fun `goal object may be hidden once the minimum room count is reached`() {
        val save = saveWithOrigin()
        val world = save.world
        val goal = hiddenGoal(save)
        // With the new room the world reaches exactly the minimum place count.
        while (world.rooms.size < Limits.GOAL_MIN_PLACES - 1) {
            world.addRoom(Room(world.nextId("r"), "Füllraum", 6, 4))
        }
        server.enqueue(anthropic(validAnswer(goalHere = true)))

        val origin = world.room(save.roomId)!!
        val room = RoomGenApi.generate(context, save, origin, origin.doors.first())

        assertTrue(goal.holder.startsWith("prop:"))
        assertTrue(room.props.any { it.itemId == goal.id })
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
}
