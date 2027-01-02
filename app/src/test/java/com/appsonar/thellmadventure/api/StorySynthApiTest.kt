package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.game.MinimalPlot
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.PlotFixtures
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
        useModel("claude-sonnet-5")
    }

    private fun useModel(model: String) {
        ProviderSettings.save(
            context,
            primaryProvider = ProviderSettings.PROVIDER_ANTHROPIC,
            anthropicKey = "sk-test", anthropicModel = model, anthropicEnabled = true,
            openaiKey = "", openaiModel = "gpt-4o-mini", openaiEnabled = false,
        )
    }

    private val answers = listOf(
        Frame.IntakeAnswer("Wen sollen wir wecken?", "„Die Technikerin.“", "Technik steht im Mittelpunkt."),
        Frame.IntakeAnswer("Was fühlst du?", "Trotz", "Das Ziel ist, sich zu behaupten."),
    )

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
        put("plan", PlotFixtures.planJson())
    }.toString()

    @Test
    fun `synthesis builds a story with secret goal, start area and inventory`() {
        server.enqueue(anthropic(validStory()))

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), answers)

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

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), answers)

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

        val save = StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), answers)

        assertNotNull(save.world.story)
        assertEquals(2, server.requestCount)
    }

    // ---- Answers without an enforced schema ----------------------------------

    private fun schemaRejected() = MockResponse().setResponseCode(400).setBody(
        JSONObject().put("error", JSONObject().put("message", "Schema is too complex for compilation.")).toString()
    )

    private fun story(modify: JSONObject.() -> Unit): String = JSONObject(validStory()).apply(modify).toString()

    private fun synthesize() =
        StorySynthApi.synthesize(context, Frame.baseStory("mondstation"), answers)

    private fun goalOf(save: com.appsonar.thellmadventure.data.GameSave): Item =
        save.world.items[save.world.story!!.secretGoal.goalId]!!

    @Test
    fun `rejected schema is then written out in the request`() {
        server.enqueue(schemaRejected())
        server.enqueue(anthropic(validStory()))

        assertEquals("Kernschlüssel", goalOf(synthesize()).name)

        val withSchema = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(withSchema.getJSONObject("output_config").has("format"))
        assertTrue("\"zielItem\": {" !in withSchema.systemText())
        val withoutSchema = JSONObject(server.takeRequest().body.readUtf8())
        // output_config still carries the effort, but no format any more.
        assertTrue(withoutSchema.optJSONObject("output_config")?.has("format") != true)
        assertTrue("\"zielItem\": {" in withoutSchema.systemText())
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

    // ---- Plot ("roter Faden") --------------------------------------------------

    private fun userPrompt(request: JSONObject): String {
        val messages = request.getJSONArray("messages")
        return messages.getJSONObject(messages.length() - 1).getString("content")
    }

    @Test
    fun `synthesis reads the plot and binds it to the goal and the start`() {
        server.enqueue(anthropic(validStory()))

        val save = synthesize()
        val plot = save.world.plot!!
        val goal = goalOf(save)

        assertEquals(4, plot.stages.size)
        assertEquals(0, plot.progress.stageIndex)
        // The finale's goal element IS the goal item – same name, one thing in the world.
        assertEquals(goal.id, plot.bindings[plot.finale.goalId])
        assertEquals("Kernschlüssel", plot.element(plot.finale.goalId)?.name)
        assertEquals(1, save.world.items.values.count { it.name == "Kernschlüssel" })
        assertEquals(GoalType.BESITZE_ITEM, save.world.story!!.secretGoal.type)
        // A start element that is not in the start inventory is handed out.
        val flint = save.world.items[plot.bindings["G4"]]!!
        assertEquals("Feuerstein", flint.name)
        assertEquals(Item.HOLDER_INVENTORY, flint.holder)
    }

    @Test
    fun `synthesis thinks hard and hands over the answers verbatim`() {
        server.enqueue(anthropic(validStory()))

        synthesize()

        val request = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("the planner weaves the story", "claude-sonnet-5", request.getString("model"))
        assertTrue("the long call streams", request.getBoolean("stream"))
        assertEquals("high", request.getJSONObject("output_config").getString("effort"))
        assertTrue(request.getJSONObject("output_config").has("format"))
        val prompt = userPrompt(request)
        assertTrue(prompt, "Frage: „Wen sollen wir wecken?“ Antwort: „„Die Technikerin.““ Richtung: Technik steht im Mittelpunkt." in prompt)
        // Sonnet plans as the medium tier.
        assertTrue(prompt, "etappen: genau 4" in prompt && "wege: 1-2 " in prompt)
    }

    @Test
    fun `the planner tier follows the model`() {
        useModel("claude-haiku-5-5")
        server.enqueue(anthropic(validStory()))

        synthesize()

        val prompt = userPrompt(JSONObject(server.takeRequest().body.readUtf8()))
        assertTrue(prompt, "etappen: genau 3" in prompt && "wege: 1-1 " in prompt)
    }

    @Test
    fun `an unsolvable plot is sent back once with the findings`() {
        server.enqueue(anthropic(story {
            getJSONObject("plan").getJSONArray("rezepte").getJSONObject(0).put("zutaten", JSONArray().put("G2").put("G2"))
        }))
        server.enqueue(anthropic(validStory()))

        val save = synthesize()

        assertEquals(2, server.requestCount)
        server.takeRequest()
        val retry = userPrompt(JSONObject(server.takeRequest().body.readUtf8()))
        assertTrue(retry, "Rezept R1 braucht genau zwei verschiedene Zutaten" in retry)
        assertEquals(listOf("G2", "G3"), save.world.plot!!.recipes.single().inputs)
    }

    @Test
    fun `a plot unsolvable twice gives way to the minimal plot`() {
        val broken = story { getJSONObject("plan").put("etappen", JSONArray()) }
        repeat(2) { server.enqueue(anthropic(broken)) }

        val save = synthesize()
        val plot = save.world.plot!!

        assertEquals(2, server.requestCount)
        assertEquals("Eine erste Spur", plot.stages.first().title)
        assertEquals(MinimalPlot.GOAL_ID, plot.finale.goalId)
        assertEquals(goalOf(save).id, plot.bindings[MinimalPlot.GOAL_ID])
        assertEquals("Das Echo der Station", save.name)
    }

    @Test
    fun `the start area's plot figure is bound and a namesake of a gated item removed`() {
        server.enqueue(anthropic(story {
            val area = getJSONObject("startgebiet")
            area.put("figuren", JSONArray().put(JSONObject().apply {
                put("name", "Alte Fischerin"); put("rolle", "Fischerin"); put("tx", 2); put("ty", 8)
                put("charakterkarte", "Sie kennt das alte Signal des Turms gut.")
            }))
            area.getJSONArray("requisiten").put(JSONObject().apply {
                put("typ", "kiste"); put("tx", 8); put("ty", 8); put("name", "Kiste"); put("farbe", 1); put("blockiert", true)
                put("enthaeltItem", JSONObject().put("name", "Gefüllte Laterne des Wärters").put("beschreibung", "Voll."))
            })
        }))

        val save = synthesize()
        val plot = save.world.plot!!

        assertEquals(save.world.npcs.values.single { it.name == "Alte Fischerin" }.id, plot.bindings["F1"])
        // The filled lantern is a recipe result: nothing loose may pass for it.
        assertTrue(save.world.items.values.none { "Gefüllte Laterne" in it.name })
        val start = save.world.outdoor!!.parcels.values.first()
        start.props.mapNotNull { it.itemId }.forEach {
            com.appsonar.thellmadventure.game.GameEngine.apply(save, listOf(com.appsonar.thellmadventure.game.Effect.TakeItem(it)))
        }
        assertTrue(plot.bindings["G5"] == null)
    }

    @Test
    fun `a missing plan is asked for once`() {
        server.enqueue(anthropic(story { remove("plan") }))
        server.enqueue(anthropic(validStory()))

        val save = synthesize()

        assertEquals(2, server.requestCount)
        assertEquals(4, save.world.plot!!.stages.size)
    }
}
