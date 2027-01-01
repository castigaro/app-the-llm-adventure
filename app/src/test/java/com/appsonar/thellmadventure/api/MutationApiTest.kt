package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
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
class MutationApiTest {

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

    private fun response(success: Boolean, vararg effects: String): String = JSONObject().apply {
        put("text", "Es knirscht.")
        put("erfolg", success)
        put("effekte", JSONArray().apply { effects.forEach { put(it) } })
    }.toString()

    /** Room with a single chest, without items or locked doors. */
    private fun saveWithProp(): Triple<GameSave, Room, Prop> {
        val world = WorldState()
        val room = Room(world.nextId("r"), "Halle", 6, 4)
        val prop = Prop(world.nextId("p"), PropType.KISTE, 2, 2, "Kiste")
        room.props.add(prop)
        world.addRoom(room)
        return Triple(GameSave(name = "T", world = world, roomId = room.id), room, prop)
    }

    @Test
    fun `non-whitelisted effects are discarded`() {
        val (save, room, prop) = saveWithProp()
        server.enqueue(anthropic(response(
            true,
            "zustand:${prop.id}.offen=an",   // allowed (state of THIS prop)
            "gib:i99",                        // not allowed → discard
            "oeffne:${room.id}.N.2",          // no locked door → discard
            "fakt:Die Kiste steht offen.",    // fakt: is always allowed
        )))

        val res = MutationApi.interact(context, save, room.id, prop, withItem = null)

        assertTrue(res.success)
        assertEquals(2, res.effects.filterNot { it is Effect.Contact }.size)
        assertTrue(res.effects.any { it is Effect.SetPropState })
        assertTrue(res.effects.any { it is Effect.AddFact })
        // The plot learns that the prop was handled.
        assertTrue(res.effects.any { it is Effect.Contact && it.entityId == prop.id })
    }

    @Test
    fun `a cached interaction still lets a later hint source speak`() {
        val (save, room, prop) = saveWithProp()
        val base = PlotFixtures.plot()
        // The chest reveals the signal, but only from stage 2 on.
        val stages = base.stages.mapIndexed { i, s ->
            Stage(s.id, s.title, s.goal, s.ways, s.rewards, if (i == 1) listOf(Hint("W1", "X2")) else emptyList())
        }
        save.world.plot = Plot(
            base.elements + PlotElement("X2", ElementKind.OBJECT, "Kiste", "Eine alte Kiste."),
            base.locks, base.recipes, stages, base.secrets, base.finale, base.start,
        )
        server.enqueue(anthropic(response(true)))

        GameEngine.apply(save, MutationApi.interact(context, save, room.id, prop, withItem = null).effects)
        assertFalse("W1" in save.world.plot!!.progress.learned)

        save.world.plot!!.progress.stageIndex = 1
        val again = MutationApi.interact(context, save, room.id, prop, withItem = null)
        GameEngine.apply(save, again.effects)

        assertTrue(again.cached)
        assertEquals(1, server.requestCount)
        assertTrue("W1" in save.world.plot!!.progress.learned)
    }

    @Test
    fun `a failed interaction leaves no fact behind`() {
        val (save, room, prop) = saveWithProp()
        server.enqueue(anthropic(response(false, "fakt:Die Kiste bleibt zu.", "zustand:${prop.id}.kaputt=an")))
        val factsBefore = save.world.facts.size

        val res = MutationApi.interact(context, save, room.id, prop, withItem = null)

        assertFalse(res.success)
        assertTrue(res.effects.none { it is Effect.AddFact || it is Effect.Contact })
        assertEquals(factsBefore, save.world.facts.size)
    }

    @Test
    fun `a successful use with an item is reported to the plot`() {
        val (save, room, prop) = saveWithProp()
        val key = com.appsonar.thellmadventure.world.Item(save.world.nextId("i"), "Schlüssel")
        save.world.addItem(key)
        server.enqueue(anthropic(response(true)))

        val res = MutationApi.interact(context, save, room.id, prop, withItem = key)

        val use = res.effects.filterIsInstance<Effect.UseItemOn>().single()
        assertEquals(key.id to prop.id, use.itemId to use.targetId)
    }

    @Test
    fun `successful interaction is cached and then runs without the API`() {
        val (save, room, prop) = saveWithProp()
        server.enqueue(anthropic(response(true, "zustand:${prop.id}.offen=an")))

        val first = MutationApi.interact(context, save, room.id, prop, withItem = null)
        assertFalse(first.cached)
        assertEquals(1, server.requestCount)

        val second = MutationApi.interact(context, save, room.id, prop, withItem = null)
        assertTrue(second.cached)
        assertTrue(second.success)
        // Manifested effects are not applied again, only the observation for the plot.
        assertTrue(second.effects.single() is Effect.Contact)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `failure is not cached and is judged again`() {
        val (save, room, prop) = saveWithProp()
        server.enqueue(anthropic(response(false)))
        server.enqueue(anthropic(response(false)))

        val first = MutationApi.interact(context, save, room.id, prop, withItem = null)
        assertFalse(first.success)
        assertTrue(save.world.mutationCache.isEmpty())

        MutationApi.interact(context, save, room.id, prop, withItem = null)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `API error is not cached`() {
        val (save, room, prop) = saveWithProp()
        // 404 = non-transient, so it is not retried automatically.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"kaputt"}}"""))

        val result = runCatching { MutationApi.interact(context, save, room.id, prop, withItem = null) }

        assertTrue(result.isFailure)
        assertTrue(save.world.mutationCache.isEmpty())

        // After the error the interaction is judged again as usual
        server.enqueue(anthropic(response(true)))
        val retry = MutationApi.interact(context, save, room.id, prop, withItem = null)
        assertFalse(retry.cached)
        assertTrue(retry.success)
        assertEquals(2, server.requestCount)
    }
}
