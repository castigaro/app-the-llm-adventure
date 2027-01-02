package com.appsonar.thellmadventure.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.data.DialogMessage
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Way
import com.appsonar.thellmadventure.world.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A stage reward names where it comes from, and a figure's handover joins its dialogue. */
@RunWith(RobolectricTestRunner::class)
class PlotNoticeTextTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Scene(val save: GameSave, val fisher: Npc, val fire: Prop, val flint: Item)

    /** Stage 1 is solved by [way]; its reward is the key and the story of the mutiny. */
    private fun scene(way: Block): Scene {
        val world = WorldState()
        val room = Room(world.nextId("r"), "Hütte", 8, 6).also(world::addRoom)
        val fisher = Npc(world.nextId("n"), "Alte Fischerin", room.id, 2, 2).also(world::addNpc)
        val fire = Prop(world.nextId("p"), PropType.KAMIN, 5, 3, "Das Leuchtfeuer").also(room.props::add)
        val flint = Item(world.nextId("i"), "Feuerstein", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        val base = PlotFixtures.plot()
        val stages = base.stages.mapIndexed { i, s ->
            when (i) {
                0 -> Stage(s.id, s.title, s.goal, listOf(Way(listOf(way))), listOf(Reward.GiveItem("G6"), Reward.TeachKnowledge("W2")), listOf(Hint("W1", "F1")))
                // Stage 2 stays open, so only stage 1's reward shows.
                1 -> Stage(s.id, s.title, s.goal, listOf(Way(listOf(Block.Own("G3")))), s.rewards, s.hints)
                else -> s
            }
        }
        world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start).also {
            it.bindings["F1"] = fisher.id
            it.bindings["X1"] = fire.id
            it.bindings["G4"] = flint.id
        }
        return Scene(GameSave(name = "T", world = world, roomId = room.id), fisher, fire, flint)
    }

    private fun lines(save: GameSave): List<String> {
        val notices = PlotEngine.drainNotices(save)
        PlotNoticeText.rememberHandovers(context, save, notices)
        return PlotNoticeText.lines(context, save, notices)
    }

    @Test
    fun `a figure that completes the stage hands the reward over in its dialogue`() {
        val scene = scene(Block.Learn("W1"))
        val history = scene.save.historyFor(scene.fisher.id)
        history.add(DialogMessage(DialogMessage.ROLE_PLAYER, "Wie rief der Turm?"))
        history.add(DialogMessage(DialogMessage.ROLE_NPC, "Drei kurz, einmal lang."))

        GameEngine.apply(scene.save, listOf(Effect.LearnKnowledge("W1", scene.fisher.name, scene.fisher.id)))
        val lines = lines(scene.save)

        assertTrue(lines.toString(), "Alte Fischerin gibt dir: Rostiger Schlüssel." in lines)
        assertTrue(lines.toString(), "Alte Fischerin erzählt dir: Die Meuterei." in lines)
        assertEquals(
            "Drei kurz, einmal lang. (Alte Fischerin gibt dir: Rostiger Schlüssel.) (Alte Fischerin erzählt dir: Die Meuterei.)",
            history.last().text,
        )
        assertEquals(2, history.size)
        assertTrue(scene.save.world.facts.any { "von Alte Fischerin" in it })
        assertEquals("Alte Fischerin", scene.save.world.plot!!.progress.sources["W2"])
    }

    @Test
    fun `an object that completes the stage is where the reward is found`() {
        val scene = scene(Block.Use("G4", "X1"))

        GameEngine.apply(scene.save, listOf(Effect.UseItemOn(scene.flint.id, scene.fire.id)))

        assertTrue(lines(scene.save).contains("Bei „Das Leuchtfeuer“ findest du: Rostiger Schlüssel."))
        assertTrue("no figure history is touched", scene.save.dialogHistories.isEmpty())
    }

    @Test
    fun `anything else names the stage`() {
        val scene = scene(Block.Craft("R1"))
        val filled = Item(scene.save.world.nextId("i"), "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY).also(scene.save.world::addItem)

        PlotEngine.observe(scene.save, PlotEngine.Observation.Crafted(filled.id))

        val lines = lines(scene.save)
        assertTrue(lines.toString(), "Mit „Angespült“ gelöst erhältst du: Rostiger Schlüssel." in lines)
        assertTrue(lines.toString(), "Mit „Angespült“ gelöst weißt du nun: Die Meuterei." in lines)
    }
}
