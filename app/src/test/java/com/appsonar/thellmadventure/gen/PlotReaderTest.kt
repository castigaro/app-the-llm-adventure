package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.game.PlotValidator
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Reward
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlotReaderTest {

    @Test
    fun `the plan of the synthesis becomes the plot model`() {
        val result = PlotReader.read(PlotFixtures.planJson())
        val plot = result.plot!!
        val expected = PlotFixtures.plot()

        assertEquals(emptyList<String>(), result.errors)
        assertEquals(emptyList<String>(), PlotValidator.validate(plot))
        assertEquals(expected.elements.map { it.id to it.kind }, plot.elements.map { it.id to it.kind })
        assertEquals(expected.elements.map { it.role }, plot.elements.map { it.role })
        assertEquals(
            expected.stages.map { s -> s.ways.map { w -> w.blocks.map { it.key } } },
            plot.stages.map { s -> s.ways.map { w -> w.blocks.map { it.key } } },
        )
        assertEquals(expected.stages.map { s -> s.rewards.map { it.key } }, plot.stages.map { s -> s.rewards.map { it.key } })
        assertEquals(listOf("S1", "S2", "S3", "S4"), plot.stages.map { it.id })
        assertEquals(LockKind.CONTAINER, plot.lock("L2")?.kind)
        assertEquals("G4", plot.recipes.single().toolId)
        assertEquals("X1", plot.finale.targetId)
        assertEquals(listOf("G4"), plot.start)
    }

    @Test
    fun `ids are upper case and German spellings are understood`() {
        val json = PlotFixtures.planJson()
        val stage = json.getJSONArray("etappen").getJSONObject(2)
        stage.put("belohnung", JSONArray().put("Öffne: l1"))
        stage.put("wege", JSONArray().put(JSONArray().put("werke:r1").put("Benutze: g5 @ x1")))
        json.getJSONArray("schloesser").getJSONObject(0).put("art", "Tür")
        json.getJSONArray("elemente").getJSONObject(5).put("rolle", "Schlüssel")

        val plot = PlotReader.read(json).plot!!

        assertEquals(Reward.OpenLock("L1"), plot.stages[2].rewards.single())
        assertEquals(listOf(Block.Craft("R1"), Block.Use("G5", "X1")), plot.stages[2].ways.single().blocks)
        assertEquals(LockKind.DOOR, plot.lock("L1")?.kind)
        assertEquals(ItemRole.KEY, plot.element("G6")?.role)
    }

    @Test
    fun `unreadable blocks and kinds are reported`() {
        val json = PlotFixtures.planJson()
        json.getJSONArray("etappen").getJSONObject(0).put("wege", JSONArray().put(JSONArray().put("fliege:G2")))
        json.getJSONArray("elemente").getJSONObject(6).put("art", "drache")

        val result = PlotReader.read(json)

        assertTrue(result.errors.toString(), result.errors.any { "„fliege:G2“ ist unlesbar" in it })
        assertTrue(result.errors.toString(), result.errors.any { "F1 hat die unbekannte Art „drache“" in it })
        assertEquals(0, result.plot!!.stages[0].ways.size)
        assertNull(result.plot!!.element("F1"))
        assertTrue(result.plot!!.elements.none { it.kind == ElementKind.CHARACTER })
    }

    @Test
    fun `a plan without finale goal is no plot`() {
        val json = PlotFixtures.planJson()
        json.remove("finale")

        val result = PlotReader.read(json)

        assertNull(result.plot)
        assertTrue(result.errors.any { "Finale" in it })
    }
}
