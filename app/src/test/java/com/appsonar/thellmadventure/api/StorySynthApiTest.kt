package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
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
class StorySynthApiTest {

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

    private fun validStory(): String = JSONObject().apply {
        put("titel", "Das Echo der Station")
        put("praemisse", "Juna erwacht allein.")
        put("ton", "still")
        put("zielItem", JSONObject().apply {
            put("name", "Kernschlüssel")
            put("beschreibung", "Warm und schwer.")
            put("icon", JSONObject().put("motiv", "schluessel").put("material", "messing").put("farbe", 3).put("leuchtet", true).put("abgenutzt", false))
        })
        put("zielUmschreibung", "Er öffnet den Reaktor.")
        put("spielerAussehen", JSONObject().put("koerper", "schlank").put("farbeA", 1).put("farbeB", 5).put("kopf", "helm"))
        put("startInventar", JSONArray().put(JSONObject().apply {
            put("name", "Brecheisen")
            put("beschreibung", "Ehrlich.")
            put("icon", JSONObject().put("motiv", "werkzeug").put("material", "eisen").put("farbe", 7).put("leuchtet", false).put("abgenutzt", false))
        }))
        put("startgebiet", JSONObject().apply {
            put("name", "Mondsenke")
            put("palette", "eis")
            put("gelaende", JSONArray().apply {
                repeat(12) { put("gggggggggggg") }
            })
            put("gebaeude", JSONArray().put(JSONObject().apply {
                put("name", "Basisstation"); put("tx", 4); put("ty", 4)
                put("breite", 3); put("tiefe", 2); put("stil", "haus"); put("farbe", 7)
                put("verschlossen", false); put("hinweis", JSONObject.NULL)
            }))
            put("requisiten", JSONArray().put(JSONObject().put("typ", "terminal").put("tx", 2).put("ty", 1).put("name", "Terminal").put("farbe", 7).put("blockiert", true)))
            put("figuren", JSONArray())
        })
    }.toString()

    @Test
    fun `synthesis builds a story with secret goal, start area and inventory`() {
        server.enqueue(anthropic(validStory()))

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), listOf("praktisch", "still"))

        assertEquals("Das Echo der Station", save.name)
        assertEquals("Das Echo der Station", save.world.story?.title)
        assertEquals(GoalType.BESITZE_ITEM, save.world.story?.secretGoal?.type)
        // Player starts outdoors on the start parcel
        assertEquals(com.appsonar.thellmadventure.data.GameSave.PLACE_OUTDOORS, save.roomId)
        val outdoor = save.world.outdoor!!
        assertEquals(1, outdoor.parcels.size)
        // The building is placed, its interior still undiscovered
        assertEquals(1, outdoor.buildings.size)
        assertTrue(outdoor.buildings.values.all { it.targetRoomId == null })
        // Goal object exists but is not placed yet (hidden)
        val goal = save.world.items[save.world.story!!.secretGoal.goalId]!!
        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
        // Start inventory is in the inventory
        assertTrue(save.world.inventory().any { it.name == "Brecheisen" })
        // Player starts on a walkable tile
        assertTrue(outdoor.walkable(save.ptx, save.pty))
    }

    @Test
    fun `synthesis without buildings gets an emergency hut`() {
        val withoutBuildings = JSONObject(validStory()).apply {
            getJSONObject("startgebiet").put("gebaeude", JSONArray())
        }.toString()
        server.enqueue(anthropic(withoutBuildings))

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), listOf("praktisch"))

        val outdoor = save.world.outdoor!!
        assertEquals(1, outdoor.buildings.size)
        // The hut's entrance tile is walkable
        val hut = outdoor.buildings.values.first()
        assertTrue(outdoor.walkable(hut.doorTile().first, hut.doorTile().second))
    }

    @Test
    fun `invalid first answer leads to a retry`() {
        server.enqueue(anthropic("kein json hier"))       // 1st attempt fails
        server.enqueue(anthropic(validStory()))            // 2nd attempt succeeds

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), listOf("praktisch"))

        assertNotNull(save.world.story)
        assertEquals(2, server.requestCount)
    }

    // ---- Answers without an enforced schema ----------------------------------

    private fun schemaRejected() = MockResponse().setResponseCode(400).setBody(
        JSONObject().put("error", JSONObject().put("message", "Schema is too complex for compilation.")).toString()
    )

    private fun story(modify: JSONObject.() -> Unit): String = JSONObject(validStory()).apply(modify).toString()

    private fun synthesize() =
        StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), listOf("praktisch"))

    private fun goalOf(save: com.appsonar.thellmadventure.data.GameSave): Item =
        save.world.items[save.world.story!!.secretGoal.goalId]!!

    @Test
    fun `rejected schema is then written out in the request`() {
        server.enqueue(schemaRejected())
        server.enqueue(anthropic(validStory()))

        assertEquals("Kernschlüssel", goalOf(synthesize()).name)

        val withSchema = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(withSchema.has("output_config"))
        assertTrue("\"zielItem\": {" !in withSchema.getString("system"))
        val withoutSchema = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(!withoutSchema.has("output_config"))
        assertTrue("\"zielItem\": {" in withoutSchema.getString("system"))
    }

    @Test
    fun `goal object as plain text is accepted`() {
        server.enqueue(schemaRejected())
        server.enqueue(anthropic(story { put("zielItem", "Der Kernschlüssel – warm und schwer, er summt leise") }))

        val goal = goalOf(synthesize())

        assertEquals("Der Kernschlüssel", goal.name)
        assertTrue("summt leise" in goal.description)
        assertEquals(StorySynthApi.HOLDER_HIDDEN, goal.holder)
        assertEquals("kein zweiter, bezahlter Aufruf", 2, server.requestCount)
    }

    @Test
    fun `deviating field name and envelope are read`() {
        server.enqueue(anthropic(JSONObject().put("geschichte", JSONObject(validStory()).apply {
            put("ziel_objekt", getJSONObject("zielItem"))
            remove("zielItem")
        }).toString()))

        val save = synthesize()

        assertEquals("Kernschlüssel", goalOf(save).name)
        assertEquals("Das Echo der Station", save.name)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a goal object missing twice gets a substitute`() {
        repeat(2) { server.enqueue(anthropic(story { remove("zielItem") })) }

        val save = synthesize()

        assertTrue(goalOf(save).name.isNotBlank())
        assertEquals("Er öffnet den Reaktor.", save.world.story!!.secretGoal.paraphrase)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `if the follow-up fails the usable first answer counts`() {
        server.enqueue(anthropic(story { remove("zielItem") }))
        server.enqueue(anthropic("Entschuldige, das geht nicht."))

        assertEquals("Das Echo der Station", synthesize().name)
    }

    @Test
    fun `unusable answer names the fields and the reason of the schema rejection`() {
        server.enqueue(schemaRejected())
        repeat(2) { server.enqueue(anthropic(JSONObject().put("titel", "Nur ein Titel").toString())) }

        val message = runCatching { synthesize() }.exceptionOrNull()?.message.orEmpty()

        assertTrue(message, "startgebiet" in message && "titel" in message && "too complex" in message)
    }
}
