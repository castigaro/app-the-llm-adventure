package com.appsonar.thellmadventure.world

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric provides the real org.json implementation for JVM tests.
@RunWith(RobolectricTestRunner::class)
class PlotTest {

    @Test
    fun `plot survives a JSON round trip with progress and bindings`() {
        val plot = PlotFixtures.plot()
        with(plot.progress) {
            stageIndex = 2
            completed.addAll(listOf("S1", "S2"))
            fulfilled.addAll(listOf("own:G2", "learn:W1"))
            learned.add("W1")
            opened.add("L2")
            revealed.add("O1")
            granted.add("G6")
        }
        plot.bindings["G1"] = "i4"

        val loaded = Plot.fromJson(JSONObject(plot.toJson().toString()))!!

        assertEquals(plot.toJson().toString(), loaded.toJson().toString())
        assertEquals(listOf(Block.Craft("R1"), Block.Use("G5", "X1")), loaded.stages[2].ways.single().blocks)
        assertEquals(2, loaded.stages[1].ways.size)
        assertEquals(Reward.OpenLock("L1"), loaded.stages[2].rewards.single())
        assertEquals("F1", loaded.stages[0].hints.single().sourceId)
        assertEquals(LockKind.DOOR, loaded.lock("L1")?.kind)
        assertEquals("G4", loaded.recipes.single().toolId)
        assertEquals(ItemRole.GOAL, loaded.element("G1")?.role)
        assertNull(loaded.element("F1")?.role)
        assertEquals("X1", loaded.finale.targetId)
        assertEquals("L2", loaded.secrets.single().lockId)
        assertEquals(listOf("G4"), loaded.start)
        assertEquals(2, loaded.progress.stageIndex)
        assertEquals(setOf("own:G2", "learn:W1"), loaded.progress.fulfilled)
        assertEquals("i4", loaded.bindings["G1"])
    }

    @Test
    fun `unreadable parts are dropped and a plot without finale is none`() {
        val json = PlotFixtures.plot().toJson()
        json.getJSONArray("stages").getJSONObject(0).put("ways", JSONArray().put(JSONArray().put("fly:G2")))
        json.getJSONArray("elements").put(JSONObject().put("id", "Z1").put("kind", "DRACHE"))

        val loaded = Plot.fromJson(json)!!
        assertEquals(0, loaded.stages[0].ways.size)
        assertNull(loaded.element("Z1"))

        json.remove("finale")
        assertNull(Plot.fromJson(json))
    }
}
