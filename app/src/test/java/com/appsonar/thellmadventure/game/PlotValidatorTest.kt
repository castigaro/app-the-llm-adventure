package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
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
        start: List<String> = base.start,
    ) = Plot(elements, locks, recipes, stages, base.secrets, base.finale, start)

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
    fun `hints count only from their stage on`() {
        val stages = base.stages.mapIndexed { i, s ->
            val ways = if (i == 1) listOf(Way(listOf(Block.Learn("W1")))) else s.ways
            val hints = if (i == 2) listOf(Hint("W1", "F1")) else emptyList()
            Stage(s.id, s.title, s.goal, ways, s.rewards, hints)
        }

        assertRejected(variant(stages = stages), "Etappe 2 („Das Signal“) ist nicht lösbar")
    }

    @Test
    fun `the goal must not be crafted`() {
        assertRejected(
            variant(recipes = listOf(PlotRecipe("R1", listOf("G2", "G3"), "G4", "G1"))),
            "Der Zielgegenstand darf kein Rezeptergebnis sein",
        )
    }

    @Test
    fun `the goal must not be carried from the start`() {
        assertRejected(variant(start = listOf("G4", "G1")), "Der Zielgegenstand darf nicht im Start liegen")
    }

    @Test
    fun `items are used only on objects and locks`() {
        listOf("F1", "O1", "G3").forEach { target ->
            val stages = base.stages.toMutableList()
            stages[0] = stages[0].withWays(listOf(Block.Use("G2", target)))
            assertRejected(variant(stages = stages), "$target ist kein Objekt und kein Schloss")
        }
    }

    @Test
    fun `a place is no hint source`() {
        val stages = base.stages.toMutableList()
        val first = stages[0]
        stages[0] = Stage(first.id, first.title, first.goal, first.ways, first.rewards, listOf(Hint("W1", "O1")))

        assertRejected(variant(stages = stages), "Hinweisquelle O1 ist keine Figur")
    }

    // ---- Consumption ----------------------------------------------------------

    private fun withLastStageUsingTheLantern(role: ItemRole): Plot {
        val elements = base.elements.map { if (it.id == "G2") PlotElement("G2", it.kind, it.name, it.description, role) else it }
        val stages = base.stages.toMutableList()
        stages[3] = stages[3].withWays(listOf(Block.Use("G2", "X1")))
        return Plot(elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start)
    }

    @Test
    fun `an item used up before a later stage needs it is rejected`() {
        assertRejected(
            withLastStageUsingTheLantern(ItemRole.INGREDIENT),
            "„Leere Laterne“ wird in Etappe 3 verbraucht, Etappe 4 braucht es danach noch",
        )
    }

    @Test
    fun `a tool is never used up`() {
        assertEquals(emptyList<String>(), PlotValidator.validate(withLastStageUsingTheLantern(ItemRole.TOOL)))
    }

    @Test
    fun `one way cannot use the same item up twice`() {
        val elements = base.elements + PlotElement("G7", ElementKind.ITEM, "Laternenkranz", "…", ItemRole.JUNK)
        val recipes = base.recipes + PlotRecipe("R2", listOf("G2", "G6"), null, "G7")
        val stages = base.stages.toMutableList()
        stages[2] = stages[2].withWays(listOf(Block.Craft("R1"), Block.Craft("R2"), Block.Use("G5", "X1")))

        assertRejected(variant(elements = elements, recipes = recipes, stages = stages), "„Leere Laterne“ kann nur einmal verbraucht werden")
    }

    @Test
    fun `a way that uses an item up is checked on its own`() {
        // Stage 3: way 1 crafts the lantern away, way 2 does without; stage 4 needs the lantern.
        val stages = base.stages.toMutableList()
        stages[2] = stages[2].withWays(listOf(Block.Craft("R1"), Block.Use("G5", "X1")), listOf(Block.Use("G6", "X1")))
        stages[3] = stages[3].withWays(listOf(Block.Use("G2", "X1")))

        assertRejected(variant(stages = stages), "„Leere Laterne“ wird in Etappe 3 (Weg 1) verbraucht, Etappe 4 braucht es danach noch")
    }

    @Test
    fun `a lock opener needed later cannot rely on an item used up before`() {
        // The tower door opens with the lantern instead of by a reward – but stage 3 uses the lantern up.
        val stages = base.stages.toMutableList()
        stages[2] = Stage("S3", "Licht im Turm", "…", stages[2].ways, emptyList(), emptyList())
        val locks = listOf(Lock("L1", LockKind.DOOR, "Tür des Leuchtturms", listOf(Block.Use("G2", "L1")), listOf("G1")), base.locks[1])

        assertRejected(variant(locks = locks, stages = stages), "Schloss „Tür des Leuchtturms“ braucht „Leere Laterne“, das in Etappe 3 verbraucht wird")
    }

    /** The bottle opens with the lantern, which stage 3 uses up. */
    private val bottleOpenedByLantern = listOf(base.locks[0], Lock("L2", LockKind.CONTAINER, "Versiegelte Flasche", listOf(Block.Use("G2", "L2")), listOf("W2")))

    @Test
    fun `a lock needed later on only one way is no dead end`() {
        val stages = base.stages.toMutableList()
        stages[3] = stages[3].withWays(listOf(Block.Learn("W2")), listOf(Block.Use("G6", "X1")))

        val errors = PlotValidator.validate(variant(locks = bottleOpenedByLantern, stages = stages))

        assertTrue(errors.toString(), errors.none { "Versiegelte Flasche" in it })
    }

    @Test
    fun `a lock mentioned early but needed later on every way is checked at that later stage`() {
        val stages = base.stages.toMutableList()
        stages[0] = stages[0].withWays(listOf(Block.Own("G2")), listOf(Block.Learn("W2")))
        stages[3] = stages[3].withWays(listOf(Block.Learn("W2")))

        assertRejected(
            variant(locks = bottleOpenedByLantern, stages = stages),
            "Schloss „Versiegelte Flasche“ braucht „Leere Laterne“, das in Etappe 3 verbraucht wird",
        )
    }

    @Test
    fun `a secret cannot rely on an item every way uses up`() {
        val locks = listOf(base.locks[0], Lock("L2", LockKind.CONTAINER, "Versiegelte Flasche", listOf(Block.Use("G3", "L2")), listOf("W2")))

        assertRejected(variant(locks = locks), "Schloss „Versiegelte Flasche“ braucht „Lampenöl“, das in Etappe 3 verbraucht wird")
    }

    @Test
    fun `a recipe must use something up`() {
        val elements = base.elements.map {
            if (it.id == "G2" || it.id == "G3") PlotElement(it.id, it.kind, it.name, it.description, ItemRole.TOOL) else it
        }

        assertRejected(variant(elements = elements), "Rezept R1 verbraucht nichts")
    }

    @Test
    fun `too few stages are rejected`() {
        assertRejected(variant(stages = base.stages.take(2)), "Der Plan braucht 3 bis 5 Etappen, erhalten: 2")
    }
}
