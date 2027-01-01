package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Terrain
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
class ParcelGenApiTest {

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

    /** World with a start parcel at (0,0); the player is outdoors. */
    private fun saveWithStart(): GameSave {
        val world = WorldState()
        world.outdoor = OutdoorMap()
        world.outdoor!!.addParcel(Parcel(world.nextId("g"), 0, 0, "Startwiese"))
        return GameSave(name = "T", world = world, roomId = GameSave.PLACE_OUTDOORS, ptx = 5, pty = 5)
    }

    private fun validAnswer(goalHere: Boolean = false): String = JSONObject().apply {
        put("parzelle", JSONObject().apply {
            put("name", "Nebliges Moor")
            put("palette", "moos")
            put("gelaende", JSONArray().apply { repeat(12) { put("gggggg~~gggg") } })
            put("gebaeude", JSONArray())
            put("requisiten", JSONArray().put(
                JSONObject().put("typ", "kiste").put("tx", 3).put("ty", 3)
                    .put("name", "Moorkiste").put("farbe", 6).put("blockiert", true)
            ))
            put("figuren", JSONArray())
        })
        put("fakt", "Im Moor blubbert es.")
        put("zielHier", goalHere)
    }.toString()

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
    fun `generated parcel is manifested and wired up`() {
        val save = saveWithStart()
        server.enqueue(anthropic(validAnswer()))

        val parcel = ParcelGenApi.generate(context, save, gx = 1, gy = 0)

        assertEquals(parcel, save.world.outdoor!!.parcelAt(1, 0))
        assertEquals("Nebliges Moor", parcel.name)
        assertTrue(parcel.props.any { it.name == "Moorkiste" })
        // Discovery is manifested as a fact
        assertTrue(save.world.facts.any { it.contains("aufgedeckt") })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `prompt quotes the seam edges of existing neighbours verbatim`() {
        val save = saveWithStart()
        // Distinctive east edge of the start parcel
        val start = save.world.outdoor!!.parcelAt(0, 0)!!
        for (ly in 0 until 12) start.setTerrainLocal(11, ly, if (ly < 6) Terrain.WEG else Terrain.GRAS)
        server.enqueue(anthropic(validAnswer()))

        ParcelGenApi.generate(context, save, gx = 1, gy = 0)

        val body = server.takeRequest().body.readUtf8()
        assertTrue("Nahtkante muss im Prompt stehen", body.contains("wwwwwwgggggg"))
        assertTrue(body.contains("NAHTKANTEN"))
    }

    @Test
    fun `invalid answer is retried once with an error text`() {
        val save = saveWithStart()
        server.enqueue(anthropic("{}")) // valid JSON, but without 'parzelle'
        server.enqueue(anthropic(validAnswer()))

        val parcel = ParcelGenApi.generate(context, save, gx = 0, gy = 1)

        assertNotNull(save.world.outdoor!!.parcelAt(0, 1))
        assertEquals("Nebliges Moor", parcel.name)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `goal object is not placed before the minimum place count`() {
        val save = saveWithStart()
        val goal = hiddenGoal(save)
        server.enqueue(anthropic(validAnswer(goalHere = true)))

        ParcelGenApi.generate(context, save, gx = 1, gy = 0)

        // The guard ignores zielHier: the goal stays hidden (only 2 places so far).
        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
    }

    @Test
    fun `goal object may be hidden once the minimum place count is reached`() {
        val save = saveWithStart()
        val goal = hiddenGoal(save)
        // Fill the map up to the minimum place count (reached with the new one)
        val outdoor = save.world.outdoor!!
        var gx = 0
        while (save.world.placeCount() < com.appsonar.thellmadventure.world.Limits.GOAL_MIN_PLACES - 1) {
            gx++
            outdoor.addParcel(Parcel(save.world.nextId("g"), gx, 1, "Füllgebiet"))
        }
        server.enqueue(anthropic(validAnswer(goalHere = true)))

        val parcel = ParcelGenApi.generate(context, save, gx = 1, gy = 0)

        assertTrue(goal.holder.startsWith("prop:"))
        assertTrue(parcel.props.any { it.itemId == goal.id })
    }
}
