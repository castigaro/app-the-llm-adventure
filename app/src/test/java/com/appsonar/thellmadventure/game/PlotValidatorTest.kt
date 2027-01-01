package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.PlotRecipe
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotValidatorTest {

    private val base = PlotFixtures.plot()

    private fun variant(
        elements: List<PlotElement> = base.elements,
        locks: List<Lock> = base.locks,
        recipes: List<PlotRecipe> = base.recipes,
        stages: List<Stage> = base.stages,
    ) = Plot(elements, locks, recipes, stages, base.secrets, base.finale, base.start)

    private fun Stage.withWays(vararg ways: List<Block>) =
        Stage(id, title, goal, ways.map { Way(it) }, rewards, hints)

    private fun assertRejected(plot: Plot, fragment: String) {
        val errors = PlotValidator.validate(plot)
        assertTrue("erwartet „$fragment“ in $errors", errors.any { fragment in it })
    }

    @Test
    fun `solvable plot passes`() {
        assertEquals(emptyList<String>(), PlotValidator.validate(base))
    }

    @Test
    fun `minimal plot passes`() {
        assertEquals(emptyList<String>(), PlotValidator.validate(MinimalPlot.build("Kernschlüssel", "Warm und schwer.")))
    }

    @Test
    fun `stage that needs its own reward is unreachable`() {
        val stages = base.stages.toMutableList()
        stages[0] = stages[0].withWays(listOf(Block.Own("G6")))

        assertRejected(variant(stages = stages), "Etappe 1 („Angespült“) ist nicht lösbar")
    }

    @Test
    fun `stage that needs what lies behind a lock it cannot open yet is unreachable`() {
        val stages = base.stages.toMutableList()
        stages[0] = stages[0].withWays(listOf(Block.Own("G2")), listOf(Block.Own("G1")))

        assertEquals(emptyList<String>(), PlotValidator.validate(variant(stages = stages)))
        stages[0] = stages[0].withWays(listOf(Block.Own("G1")))
        assertRejected(variant(stages = stages), "unerreichbar: „Leuchtstein“")
    }

    @Test
    fun `knowledge without a source is unreachable`() {
        val stages = base.stages.toMutableList()
        stages[0] = Stage("S1", "Angespült", "…", listOf(Way(listOf(Block.Learn("W1")))), base.stages[0].rewards, emptyList())

        assertRejected(variant(stages = stages), "unerreichbar: „Signalfolge“")
    }

    @Test
    fun `lock without opener is rejected`() {
        val locks = listOf(Lock("L1", base.locks[0].kind, "Tür des Leuchtturms", emptyList(), listOf("G1")), base.locks[1])

        assertRejected(variant(locks = locks), "„Tür des Leuchtturms“ hat keinen Öffner")
    }

    @Test
    fun `lock without content is rejected`() {
        val locks = listOf(base.locks[0], Lock("L2", base.locks[1].kind, "Versiegelte Flasche", base.locks[1].opener, emptyList()))

        assertRejected(variant(locks = locks), "„Versiegelte Flasche“ ist leer")
    }

    @Test
    fun `lock whose opener lies inside it never opens`() {
        val locks = listOf(base.locks[0], Lock("L2", base.locks[1].kind, "Versiegelte Flasche", listOf(Block.Learn("W2")), listOf("W2")))

        assertRejected(variant(locks = locks), "„Versiegelte Flasche“ lässt sich nie öffnen")
    }

    @Test
    fun `recipe with identical inputs is rejected`() {
        val recipes = listOf(PlotRecipe("R1", listOf("G2", "G2"), "G4", "G5"))

        assertRejected(variant(recipes = recipes), "Rezept R1 braucht genau zwei verschiedene Zutaten")
    }

    @Test
    fun `duplicate names are rejected`() {
        val elements = base.elements.map {
            if (it.id == "G3") PlotElement("G3", it.kind, "Die leere Laterne", it.description, it.role) else it
        }

        assertRejected(variant(elements = elements), "Der Name „Leere Laterne“ ist mehrfach vergeben")
    }

    @Test
    fun `unknown references are rejected`() {
        val stages = base.stages.toMutableList()
        stages[0] = stages[0].withWays(listOf(Block.Own("G99")))

        assertRejected(variant(stages = stages), "G99 ist kein Gegenstand")
    }

    @Test
    fun `too few stages are rejected`() {
        assertRejected(variant(stages = base.stages.take(2)), "Der Plan braucht 3 bis 5 Etappen, erhalten: 2")
    }
}
