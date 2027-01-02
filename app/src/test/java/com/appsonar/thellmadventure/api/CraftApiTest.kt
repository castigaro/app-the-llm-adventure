package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.WorldState
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CraftApiTest {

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

    private class Bench(val save: GameSave, val lantern: Item, val oil: Item, val flint: Item)

    /** The lantern, the oil and the flint (the recipe's tool) carried, bound to the fixture plot. */
    private fun bench(plot: Plot = PlotFixtures.plot()): Bench {
        val world = WorldState()
        world.addRoom(Room("r1", "Werkstatt", 6, 4))
        fun carried(name: String) = Item(world.nextId("i"), name, holder = Item.HOLDER_INVENTORY).also(world::addItem)
        val lantern = carried("Leere Laterne")
        val oil = carried("Lampenöl")
        val flint = carried("Feuerstein")
        world.plot = plot.also {
            it.bindings["G2"] = lantern.id
            it.bindings["G3"] = oil.id
            it.bindings["G4"] = flint.id
        }
        return Bench(GameSave(name = "T", world = world, roomId = "r1"), lantern, oil, flint)
    }

    @Test
    fun `a planned recipe is made by the engine without an AI call`() {
        val bench = bench()
        val plot = bench.save.world.plot!!
        // Stage 3 needs the recipe and the use on the fire; the use is already done.
        plot.progress.stageIndex = 2
        plot.progress.fulfilled.add("use:G5@X1")

        val res = CraftApi.craft(context, bench.save, listOf(bench.oil.id, bench.lantern.id))

        assertEquals(0, server.requestCount)
        assertTrue(res.success)
        assertEquals("Aus Lampenöl und Leere Laterne entsteht Gefüllte Laterne.", res.text)
        val filled = res.newItem!!
        assertEquals("Gefüllte Laterne", filled.name)
        assertEquals(Item.HOLDER_INVENTORY, filled.holder)
        assertEquals(filled.id, plot.bindings["G5"])
        assertEquals(Item.HOLDER_CONSUMED, bench.lantern.holder)
        assertEquals(Item.HOLDER_CONSUMED, bench.oil.holder)
        assertEquals("the recipe's tool stays", Item.HOLDER_INVENTORY, bench.flint.holder)
        assertTrue("craft:R1" in plot.progress.fulfilled)
        assertTrue("the stage advances", "S3" in plot.progress.completed)
        assertNotNull(bench.save.world.recipes.single { it.outputItemId == filled.id })
    }

    @Test
    fun `an input that is a tool is kept`() {
        val base = PlotFixtures.plot()
        val elements = base.elements.map { if (it.id == "G2") PlotElement("G2", it.kind, it.name, it.description, ItemRole.TOOL) else it }
        val bench = bench(Plot(elements, base.locks, base.recipes, base.stages, base.secrets, base.finale, base.start))

        assertTrue(CraftApi.craft(context, bench.save, listOf(bench.lantern.id, bench.oil.id)).success)

        assertEquals(Item.HOLDER_INVENTORY, bench.lantern.holder)
        assertEquals(Item.HOLDER_CONSUMED, bench.oil.holder)
    }

    @Test
    fun `a planned recipe needs its tool carried`() {
        val bench = bench()
        bench.flint.holder = Item.HOLDER_CONSUMED

        val res = CraftApi.craft(context, bench.save, listOf(bench.lantern.id, bench.oil.id))

        assertFalse(res.success)
        assertEquals("Dafür fehlt dir noch das passende Werkzeug.", res.text)
        assertEquals(Item.HOLDER_INVENTORY, bench.lantern.holder)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an unplanned pair makes nothing and its reason is cached`() {
        val bench = bench()
        val world = bench.save.world
        val itemsBefore = world.items.size
        server.enqueue(anthropic(JSONObject().put("text", "Öl und Stein wollen nichts miteinander zu tun haben.").toString()))

        val first = CraftApi.craft(context, bench.save, listOf(bench.oil.id, bench.flint.id))
        val again = CraftApi.craft(context, bench.save, listOf(bench.flint.id, bench.oil.id))

        assertFalse(first.success)
        assertEquals("Öl und Stein wollen nichts miteinander zu tun haben.", first.text)
        assertEquals(first.text, again.text)
        assertEquals(1, server.requestCount)
        assertEquals(itemsBefore, world.items.size)
        assertTrue(listOf(bench.oil, bench.flint).all { it.holder == Item.HOLDER_INVENTORY })
        assertTrue(world.recipes.single().outputItemId == null)
        val request = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("the narrator gives the reason", "claude-haiku-5-5", request.getString("model"))
        val prompt = request.systemText()
        assertTrue(prompt, "EIN kurzer, stimmiger Satz" in prompt && "Kein neuer Gegenstand" in prompt)
    }

    @Test
    fun `the workbench joins exactly two items`() {
        val bench = bench()

        val res = CraftApi.craft(context, bench.save, listOf(bench.lantern.id))

        assertFalse(res.success)
        assertEquals(0, server.requestCount)
    }
}
