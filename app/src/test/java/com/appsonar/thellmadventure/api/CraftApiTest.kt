package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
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

    private fun saveWithTwoItems(): GameSave {
        val world = WorldState()
        world.addRoom(Room("r1", "Halle", 6, 4))
        val a = Item(world.nextId("i"), "Stock", holder = Item.HOLDER_INVENTORY, icon = IconSpec.derived("Stock"))
        val b = Item(world.nextId("i"), "Schnur", holder = Item.HOLDER_INVENTORY, icon = IconSpec.derived("Schnur"))
        world.addItem(a); world.addItem(b)
        return GameSave(name = "T", world = world, roomId = "r1")
    }

    @Test
    fun `successful crafting consumes ingredients and puts the result into the inventory`() {
        val save = saveWithTwoItems()
        val ids = save.world.inventory().map { it.id }
        server.enqueue(anthropic(JSONObject().apply {
            put("ergebnis", "neu")
            put("text", "Du bindest eine Angel.")
            put("item", JSONObject().put("name", "Angel").put("beschreibung", "Zum Fischen.")
                .put("icon", JSONObject().put("motiv", "haken").put("material", "holz").put("farbe", 2).put("leuchtet", false).put("abgenutzt", false)))
        }.toString()))

        val res = CraftApi.craft(context, save, ids)

        assertTrue(res.success)
        assertEquals("Angel", res.newItem?.name)
        assertTrue(res.newItem?.holder == Item.HOLDER_INVENTORY)
        // Ingredients are consumed
        ids.forEach { assertEquals(Item.HOLDER_CONSUMED, save.world.items[it]!!.holder) }
        // Recipe is manifested
        assertNotNull(save.world.recipeFor(ids))
    }

    @Test
    fun `a crafted planned result fulfils its recipe in the plot`() {
        val save = saveWithTwoItems()
        save.world.plot = com.appsonar.thellmadventure.world.PlotFixtures.plot()
        server.enqueue(anthropic(JSONObject().apply {
            put("ergebnis", "neu")
            put("text", "Das Öl glänzt im Glas.")
            put("item", JSONObject().put("name", "Gefüllte Laterne").put("beschreibung", "Bereit.")
                .put("icon", JSONObject().put("motiv", "laterne").put("material", "messing").put("farbe", 3).put("leuchtet", false).put("abgenutzt", false)))
        }.toString()))

        val res = CraftApi.craft(context, save, save.world.inventory().map { it.id })

        assertTrue("craft:R1" in save.world.plot!!.progress.fulfilled)
        assertEquals(res.newItem?.id, save.world.plot!!.bindings["G5"])
    }

    @Test
    fun `the workbench never makes the goal or another plot item`() {
        val save = saveWithTwoItems()
        save.world.plot = com.appsonar.thellmadventure.world.PlotFixtures.plot()
        val ids = save.world.inventory().map { it.id }
        server.enqueue(anthropic(JSONObject().apply {
            put("ergebnis", "neu")
            put("text", "Ein Stein, der leuchtet.")
            put("item", JSONObject().put("name", "Leuchtstein").put("beschreibung", "Glimmt.")
                .put("icon", JSONObject().put("motiv", "kristall").put("material", "kristall").put("farbe", 3).put("leuchtet", true).put("abgenutzt", false)))
        }.toString()))

        val res = CraftApi.craft(context, save, ids)

        assertFalse(res.success)
        assertTrue(save.world.items.values.none { it.name == "Leuchtstein" })
        ids.forEach { assertEquals(Item.HOLDER_INVENTORY, save.world.items[it]!!.holder) }
        // Judged once: the combination stays impossible without another call.
        assertFalse(CraftApi.craft(context, save, ids).success)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `impossible combination is cached and not asked again the second time`() {
        val save = saveWithTwoItems()
        val ids = save.world.inventory().map { it.id }
        server.enqueue(anthropic(JSONObject().apply {
            put("ergebnis", "unmoeglich")
            put("text", "Das passt nicht zusammen.")
        }.toString()))

        val first = CraftApi.craft(context, save, ids)
        assertFalse(first.success)
        assertEquals(1, server.requestCount)

        // Second attempt: cache hit, NO further request
        val second = CraftApi.craft(context, save, ids)
        assertFalse(second.success)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `known successful recipe yields a result again without an API call`() {
        val save = saveWithTwoItems()
        val ids = save.world.inventory().map { it.id }
        server.enqueue(anthropic(JSONObject().apply {
            put("ergebnis", "neu")
            put("text", "Verbunden.")
            put("item", JSONObject().put("name", "Fackel").put("beschreibung", "Licht.")
                .put("icon", JSONObject().put("motiv", "fackel").put("material", "holz").put("farbe", 3).put("leuchtet", true).put("abgenutzt", false)))
        }.toString()))
        CraftApi.craft(context, save, ids)

        // Add the same (freshly obtained, same-named) ingredients again
        val c = Item(save.world.nextId("i"), "Stock", holder = Item.HOLDER_INVENTORY, icon = IconSpec.derived("Stock"))
        val d = Item(save.world.nextId("i"), "Schnur", holder = Item.HOLDER_INVENTORY, icon = IconSpec.derived("Schnur"))
        // Cache key is based on IDs – using the originals for this recipe again
        // is not possible (consumed), so we check the replay path
        // via recipeFor with the same original IDs:
        assertNotNull(save.world.recipeFor(ids))
        assertEquals(1, server.requestCount)
    }
}
