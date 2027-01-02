package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.WorldState
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DialogApiTest {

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

    private fun saveWithNpc(role: String): Pair<GameSave, Npc> {
        val world = WorldState()
        val room = Room("r1", "Halle", 8, 6)
        world.addRoom(room)
        val npc = Npc("n1", "Jorin", "r1", 4, 3, characterCard = "Mürrisch.", role = role)
        world.addNpc(npc); room.npcIds.add("n1")
        return GameSave(name = "T", world = world, roomId = "r1") to npc
    }

    @Test
    fun `dialog returns speech and options and filters effects`() {
        val (save, npc) = saveWithNpc("Wächter")
        val ring = Item("i1", "Ring", holder = Item.holderNpc("n1"))
        save.world.addItem(ring)

        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Was willst du?")
            put("optionen", JSONArray().put("Den Ring, bitte.").put("Nichts."))
            put("effekte", JSONArray().put("gib:i1").put("zustand:p99.an=an")) // second one is invalid
        }.toString()))

        val turn = DialogApi.turn(context, save, npc, chosenOption = null)

        assertEquals("Was willst du?", turn.say)
        assertEquals(2, turn.options.size)
        // Only the valid effect remains
        assertEquals(1, turn.effects.size)
        assertTrue(turn.effects.first() is Effect.GiveItemToPlayer)
    }

    @Test
    fun `world IDs copied into speech and options are removed`() {
        val (save, npc) = saveWithNpc("Wächter")
        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Der Ring (i1) liegt beim Wärterhaus b9.")
            put("optionen", JSONArray().put("Zum Wärterhaus b9 gehen").put("Den Wächter n1 nach dem Ring fragen"))
            put("effekte", JSONArray())
        }.toString()))

        val turn = DialogApi.turn(context, save, npc, chosenOption = null)

        assertEquals("Der Ring liegt beim Wärterhaus.", turn.say)
        assertEquals(listOf("Zum Wärterhaus gehen", "Den Wächter nach dem Ring fragen"), turn.options)
        assertTrue(server.takeRequest().body.readUtf8().contains("nie mit ihrer ID"))
    }

    // ---- Plot knowledge, cache, history, mute figures ---------------------------

    private fun say(text: String, vararg effects: String) = anthropic(JSONObject().apply {
        put("sag", text)
        put("optionen", JSONArray().put("Weiter."))
        put("effekte", JSONArray(effects.toList()))
    }.toString())

    private fun system(): String = JSONObject(server.takeRequest().body.readUtf8()).systemText()

    /** Jorin is the plot's fisher F1; [hintStage] is the stage index whose hints hold her signal. */
    private fun plotFigure(hintStage: Int = 0): Pair<GameSave, Npc> {
        val (save, npc) = saveWithNpc("Fischerin")
        val base = PlotFixtures.plot()
        val stages = base.stages.mapIndexed { i, s ->
            Stage(s.id, s.title, s.goal, s.ways, s.rewards, if (i == hintStage) listOf(Hint("W1", "F1")) else emptyList())
        }
        save.world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start)
            .also { it.bindings["F1"] = npc.id }
        return save to npc
    }

    @Test
    fun `the narrator speaks for figures behind a stable cached prefix`() {
        val (save, npc) = saveWithNpc("Wächter")
        server.enqueue(say("Was willst du?"))
        server.enqueue(say("Nun?"))

        DialogApi.turn(context, save, npc, chosenOption = "Wer bist du?")
        save.world.addFact("Der Wind dreht")
        DialogApi.turn(context, save, npc, chosenOption = "Und sonst?")

        val first = JSONObject(server.takeRequest().body.readUtf8())
        val second = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("claude-haiku-5-5", first.getString("model"))
        val stableFirst = first.getJSONArray("system").getJSONObject(0)
        val stableSecond = second.getJSONArray("system").getJSONObject(0)
        assertEquals("ephemeral", stableFirst.getJSONObject("cache_control").getString("type"))
        assertEquals("byte-identical across calls", stableFirst.getString("text"), stableSecond.getString("text"))
        assertTrue(second.getJSONArray("system").getJSONObject(1).getString("text").contains("Der Wind dreht"))
        assertFalse(stableSecond.getString("text").contains("Der Wind dreht"))
    }

    private fun options(vararg options: String) = anthropic(JSONObject().apply {
        put("sag", "Hm.")
        put("optionen", JSONArray(options.toList()))
        put("effekte", JSONArray())
    }.toString())

    @Test
    fun `farewells are not offered, the leave button ends the talk`() {
        val (save, npc) = saveWithNpc("Fischerin")
        server.enqueue(options("Bis bald, Fenna.", "Was weißt du über den Turm?", "(Du gehst deines Weges.)", "(Ohne ein weiteres Wort weitergehen.)"))
        server.enqueue(options("Leb wohl.", "Danke, ich sehe mich um.", "Tschüss!"))

        val mixed = DialogApi.turn(context, save, npc, chosenOption = "Hallo?")
        val onlyFarewells = DialogApi.turn(context, save, npc, chosenOption = "Noch etwas?")

        assertEquals(listOf("Was weißt du über den Turm?"), mixed.options)
        assertTrue("nothing to choose that would call the AI again", onlyFarewells.options.isEmpty())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `an opening with only farewells still offers a way on and is not cached empty`() {
        val (save, npc) = saveWithNpc("Fischerin")
        server.enqueue(options("Leb wohl.", "Bis bald!"))
        server.enqueue(options("Leb wohl."))
        server.enqueue(options("Was ist hier los?"))

        val opening = DialogApi.turn(context, save, npc, chosenOption = null)
        val empty = DialogApi.turn(context, save, npc, chosenOption = "Erzähl mir mehr.")
        DialogApi.turn(context, save, npc, chosenOption = "Erzähl mir mehr.")

        assertEquals(listOf("Erzähl mir mehr."), opening.options)
        assertTrue(empty.options.isEmpty())
        assertTrue("a turn without options is asked anew", save.dialogCache.values.none { it.options.isEmpty() })
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `real questions are no farewells`() {
        listOf(
            "Kennst du den Weg zum Turm?", "Gehst du oft zum Hafen?", "Zeig mir die Laterne.",
            "Wie kann ich hier weitergehen?", "Bis dann der Nebel kommt – was tun wir?", "(Du gehst mit ihr zum Hafen.)",
        ).forEach {
            assertFalse(it, DialogApi.isFarewell(it))
        }
        listOf("Auf Wiedersehen!", "Ich muss jetzt los.", "(Du wendest dich ab und gehst.)").forEach {
            assertTrue(it, DialogApi.isFarewell(it))
        }
    }

    @Test
    fun `every figure is told not to say goodbye and not to repeat hints`() {
        val (save, npc) = plotFigure(hintStage = 1)
        server.enqueue(say("Nichts Neues."))

        DialogApi.turn(context, save, npc, chosenOption = "Und sonst?")

        val prompt = system()
        assertTrue(prompt, "keine Abschiede und kein Weggehen" in prompt)
        assertTrue(prompt, "Wiederhole keine Hinweise, die im Gespräch schon gefallen sind" in prompt)
        assertTrue(prompt, "Zum aktuellen Ziel weißt du gerade nichts Neues" in prompt)
    }

    @Test
    fun `a plot figure reveals its knowledge through wissen`() {
        val (save, npc) = plotFigure()
        server.enqueue(say("Drei kurz, einmal lang – so rief der Turm.", "wissen:w1"))

        val turn = DialogApi.turn(context, save, npc, chosenOption = "Kennst du das Signal?")

        val prompt = system()
        assertTrue(prompt, "Verraten darfst du jetzt: W1 „Signalfolge“" in prompt && "wissen:W1" in prompt)
        val learn = turn.effects.filterIsInstance<Effect.LearnKnowledge>().single()
        assertEquals("W1", learn.knowledgeId)
        GameEngine.apply(save, turn.effects)
        assertTrue("W1" in save.world.plot!!.progress.learned)
        assertEquals("Jorin", save.world.plot!!.progress.sources["W1"])
    }

    @Test
    fun `a figure may let the player do a planned use with a carried item`() {
        val (save, npc) = saveWithNpc("Wirtin")
        val room = save.world.room("r1")!!
        val fire = com.appsonar.thellmadventure.world.Prop("p1", com.appsonar.thellmadventure.world.PropType.KAMIN, 2, 1, "Leuchtfeuer")
        room.props.add(fire)
        save.world.plot = PlotFixtures.plot().also { it.bindings["X1"] = fire.id }
        server.enqueue(say("Nur zu, stell sie hinein.", "benutze:i5@p1"))
        server.enqueue(say("Nur zu, stell sie hinein.", "benutze:i5@p1"))

        val before = DialogApi.turn(context, save, npc, chosenOption = "Darf ich ans Feuer?")
        assertFalse("nothing carried, nothing offered", "benutze:" in system())
        assertTrue(before.effects.none { it is Effect.UseItemOn })

        save.world.addItem(Item("i5", "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY))
        val turn = DialogApi.turn(context, save, npc, chosenOption = "Darf ich ans Feuer?")

        assertEquals("the carried item is not met by the cached answer", 2, server.requestCount)
        val prompt = system()
        assertTrue(prompt, "„Gefüllte Laterne“ bei sich und kann es hier an „Leuchtfeuer“ benutzen" in prompt)
        assertTrue(prompt, "benutze:i5@p1" in prompt)
        val use = turn.effects.filterIsInstance<Effect.UseItemOn>().single()
        assertEquals("p1", use.targetId)
    }

    @Test
    fun `knowledge of a later stage stays unsaid`() {
        val (save, npc) = plotFigure(hintStage = 1)
        server.enqueue(say("Das erzähle ich dir ein andermal.", "wissen:W1"))

        val turn = DialogApi.turn(context, save, npc, chosenOption = "Kennst du das Signal?")

        val prompt = system()
        assertTrue(prompt, "Du weißt noch mehr, doch dafür ist es zu früh" in prompt)
        assertFalse(prompt, "wissen:W1" in prompt)
        assertTrue(turn.effects.none { it is Effect.LearnKnowledge })
    }

    @Test
    fun `a figure outside the plot cannot reveal plot knowledge`() {
        val (save, npc) = saveWithNpc("Wächter")
        save.world.plot = PlotFixtures.plot()
        server.enqueue(say("Das Signal? Drei kurz, einmal lang.", "wissen:W1"))

        val turn = DialogApi.turn(context, save, npc, chosenOption = "Kennst du das Signal?")

        assertFalse(system().contains("DEIN WISSEN"))
        assertTrue(turn.effects.none { it is Effect.LearnKnowledge })
    }

    @Test
    fun `a silent knowledge holder lets its knowledge through after three questions`() {
        val (save, npc) = plotFigure()
        repeat(3) { server.enqueue(say("Hm.")) }

        val turns = listOf("Wer bist du?", "Was ist mit dem Turm?", "Und das Signal?").map {
            DialogApi.turn(context, save, npc, chosenOption = it)
        }

        assertTrue(turns.take(2).all { t -> t.effects.none { it is Effect.LearnKnowledge } })
        assertEquals("W1", turns.last().effects.filterIsInstance<Effect.LearnKnowledge>().single().knowledgeId)
    }

    @Test
    fun `the same choice in the same stage gets the cached answer`() {
        val (save, npc) = saveWithNpc("Wächter")
        save.world.addItem(com.appsonar.thellmadventure.world.Item("i1", "Ring", holder = com.appsonar.thellmadventure.world.Item.holderNpc("n1")))
        server.enqueue(say("Nimm ihn.", "gib:i1"))

        val first = DialogApi.turn(context, save, npc, chosenOption = "Den Ring, bitte.")
        GameEngine.apply(save, first.effects)
        val again = DialogApi.turn(context, save, npc, chosenOption = "den Ring – bitte!")

        assertEquals(1, server.requestCount)
        assertEquals("Nimm ihn.", again.say)
        assertEquals(first.options, again.options)
        assertTrue("world effects are not repeated", again.effects.isEmpty())
    }

    @Test
    fun `only the last twelve history entries are sent`() {
        val (save, npc) = saveWithNpc("Wächter")
        val history = save.historyFor(npc.id)
        repeat(10) { i ->
            history.add(com.appsonar.thellmadventure.data.DialogMessage(com.appsonar.thellmadventure.data.DialogMessage.ROLE_NPC, "Antwort $i"))
            history.add(com.appsonar.thellmadventure.data.DialogMessage(com.appsonar.thellmadventure.data.DialogMessage.ROLE_PLAYER, "Frage $i"))
        }
        server.enqueue(say("Schon wieder du."))

        DialogApi.turn(context, save, npc, chosenOption = "Noch eine Frage.")

        val messages = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertTrue(messages.length() <= DialogApi.HISTORY_SENT + 2)
        assertEquals("assistant", messages.getJSONObject(1).getString("role"))
        assertEquals("Noch eine Frage.", messages.getJSONObject(messages.length() - 1).getString("content"))
        assertEquals("the stored history stays complete", 20, history.size)
    }

    @Test
    fun `whether a figure speaks is left to the AI's reading of its card`() {
        val portier = Npc("n7", "Bertram", "r1", 2, 2, characterCard = "Spricht nicht gern über den Krieg.", role = "Portier")
        val mute = Npc("n8", "Ole", "r1", 3, 3, characterCard = "Stumm seit dem Sturm; zeigt, was er meint.", role = "Fährmann")
        listOf(portier, mute).forEach { npc ->
            val (save, _) = saveWithNpc("Wächter")
            save.world.addNpc(npc)
            server.enqueue(say("Guten Tag."))

            DialogApi.turn(context, save, npc, chosenOption = null)

            val prompt = system()
            // The same rule for everyone, no code path forces gestures.
            assertEquals(1, prompt.split(DialogApi.MUTE_RULE).size - 1)
            assertFalse(prompt.contains("Diese Figur spricht nicht"))
        }
    }

    @Test
    fun `a conversation served from the cache still releases the knowledge`() {
        val (save, npc) = plotFigure()
        server.enqueue(say("Hm."))

        val turns = (1..4).map { DialogApi.turn(context, save, npc, chosenOption = "Und sonst?") }

        assertEquals(1, server.requestCount)
        val released = turns.indexOfFirst { t -> t.effects.any { it is Effect.LearnKnowledge } }
        assertEquals("the third question lets it through", 2, released)
        assertTrue(save.dialogCache.values.single().knowledge == listOf("W1"))
    }

    @Test
    fun `a choice after a different line of the figure is asked anew`() {
        val (save, npc) = saveWithNpc("Wächter")
        server.enqueue(say("Was willst du?"))
        server.enqueue(say("Schon wieder?"))

        DialogApi.turn(context, save, npc, chosenOption = "Und sonst?")
        save.historyFor(npc.id).add(com.appsonar.thellmadventure.data.DialogMessage(com.appsonar.thellmadventure.data.DialogMessage.ROLE_NPC, "Etwas ganz anderes."))
        val again = DialogApi.turn(context, save, npc, chosenOption = "Und sonst?")

        assertEquals(2, server.requestCount)
        assertEquals("Schon wieder?", again.say)
    }

    private fun gift(name: String) = JSONObject().apply {
        put("sag", "Hier, nimm.")
        put("optionen", JSONArray().put("Danke."))
        put("effekte", JSONArray().put("erhalte:NEU"))
        put("neues_item", JSONObject().put("name", name).put("beschreibung", "Ein Geschenk.")
            .put("icon", JSONObject().put("motiv", "ring").put("material", "messing").put("farbe", 3).put("leuchtet", false).put("abgenutzt", false)))
    }.toString()

    @Test
    fun `a gift with a used name is renamed, a gift with a plot name is refused`() {
        val (save, npc) = saveWithNpc("Händler")
        save.world.addItem(com.appsonar.thellmadventure.world.Item("i7", "Ring", holder = com.appsonar.thellmadventure.world.Item.HOLDER_CONSUMED))
        save.world.plot = com.appsonar.thellmadventure.world.PlotFixtures.plot()
        server.enqueue(anthropic(gift("Ring")))
        server.enqueue(anthropic(gift("Lampenöl vom Hafen")))

        val renamed = DialogApi.turn(context, save, npc, chosenOption = null)
        val refused = DialogApi.turn(context, save, npc, chosenOption = null)

        val given = save.world.items[(renamed.effects.single { it is Effect.GiveItemToPlayer } as Effect.GiveItemToPlayer).itemId]!!
        assertEquals("Ring II", given.name)
        assertTrue(refused.effects.none { it is Effect.GiveItemToPlayer })
        assertTrue(save.world.items.values.none { "Lampenöl" in it.name })
    }

    @Test
    fun `new item without erhalte-NEU is discarded`() {
        val (save, npc) = saveWithNpc("Händler") // may create
        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Hier, nimm.")
            put("optionen", JSONArray().put("Danke."))
            put("effekte", JSONArray()) // NO erhalte:NEU
            put("neues_item", JSONObject().put("name", "Trank")
                .put("icon", JSONObject().put("motiv", "flasche").put("material", "glas").put("farbe", 2).put("leuchtet", false).put("abgenutzt", false)))
        }.toString()))

        val turn = DialogApi.turn(context, save, npc, chosenOption = null)

        // Without erhalte:NEU no item may move into the inventory
        assertTrue(turn.effects.none { it is Effect.GiveItemToPlayer })
    }

    @Test
    fun `prose instead of JSON is retried once with error feedback`() {
        val (save, npc) = saveWithNpc("Wächter")
        server.enqueue(anthropic("Die Zeichen, die du überall siehst, sind uralt."))
        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Also gut.")
            put("optionen", JSONArray().put("Danke."))
            put("effekte", JSONArray())
        }.toString()))

        val turn = DialogApi.turn(context, save, npc, chosenOption = null)

        assertEquals("Also gut.", turn.say)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `conversation always starts and ends with a user message`() {
        val (save, npc) = saveWithNpc("Wächter")
        // Earlier conversation: the character's opening (assistant) is at the start
        // AND at the end of the history – newer models reject that as a prefill.
        save.historyFor(npc.id).add(
            com.appsonar.thellmadventure.data.DialogMessage(
                com.appsonar.thellmadventure.data.DialogMessage.ROLE_NPC, "Geh weiter."
            )
        )
        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Du schon wieder?")
            put("optionen", JSONArray().put("Ja."))
            put("effekte", JSONArray())
        }.toString()))

        DialogApi.turn(context, save, npc, chosenOption = null)

        val body = JSONObject(server.takeRequest().body.readUtf8())
        val messages = body.getJSONArray("messages")
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(messages.length() - 1).getString("role"))
    }

    @Test
    fun `role without giver trait may not create anything`() {
        val (save, npc) = saveWithNpc("Gespenst") // not a giver role
        server.enqueue(anthropic(JSONObject().apply {
            put("sag", "Buh.")
            put("optionen", JSONArray().put("Hallo."))
            put("effekte", JSONArray().put("erhalte:NEU"))
            put("neues_item", JSONObject().put("name", "Schatz")
                .put("icon", JSONObject().put("motiv", "muenze").put("material", "messing").put("farbe", 3).put("leuchtet", false).put("abgenutzt", false)))
        }.toString()))

        val turn = DialogApi.turn(context, save, npc, chosenOption = null)
        assertTrue(turn.effects.none { it is Effect.GiveItemToPlayer })
    }
}
