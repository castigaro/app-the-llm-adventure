package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.api.StorySynthApi
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.PlotNotice
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plays the fixture plot through the engine – the proof that it can be solved in the game. */
class PlotEngineTest {

    private class Scene(
        val save: GameSave,
        val lantern: Item,
        val oil: Item,
        val fisher: Npc,
        val fire: Prop,
        val bottle: Prop,
        val goal: Item,
    )

    /** A hut with the empty lantern and the oil in chests, the fisher, the fire and a sealed bottle. */
    private fun scene(): Scene {
        val world = WorldState()
        val room = Room(world.nextId("r"), "Hütte am Strand", 8, 6)
        world.addRoom(room)
        fun chestWith(item: Item): Prop {
            val chest = Prop(world.nextId("p"), PropType.KISTE, room.props.size + 1, 1, "Kiste", itemId = item.id)
            item.holder = Item.holderProp(chest.id)
            world.addItem(item)
            room.props.add(chest)
            return chest
        }
        val lantern = Item(world.nextId("i"), "Leere Laterne")
        val oil = Item(world.nextId("i"), "Lampenöl")
        chestWith(lantern)
        chestWith(oil)
        val flint = Item(world.nextId("i"), "Feuerstein", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        val goal = Item(world.nextId("i"), "Leuchtstein", holder = StorySynthApi.HOLDER_HIDDEN).also(world::addItem)
        val fire = Prop(world.nextId("p"), PropType.KAMIN, 5, 3, "Das Leuchtfeuer").also(room.props::add)
        val bottle = Prop(world.nextId("p"), PropType.FASS, 6, 3, "Versiegelte Flasche").also(room.props::add)
        val fisher = Npc(world.nextId("n"), "Alte Fischerin", room.id, 2, 4).also(world::addNpc)
        room.npcIds.add(fisher.id)
        world.story = Story("Das Licht", "…", secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id))
        world.plot = PlotFixtures.plot().also { plot ->
            plot.bindings["G1"] = goal.id
            plot.bindings["G4"] = flint.id
        }
        return Scene(GameSave(name = "T", world = world, roomId = room.id), lantern, oil, fisher, fire, bottle, goal)
    }

    private fun GameSave.plot() = world.plot!!

    private fun craftFilledLantern(scene: Scene): Item {
        val world = scene.save.world
        listOf(scene.lantern, scene.oil).forEach { it.holder = Item.HOLDER_CONSUMED }
        val filled = Item(world.nextId("i"), "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        PlotEngine.observe(scene.save, PlotEngine.Observation.Crafted(filled.id))
        return filled
    }

    @Test
    fun `fulfilled blocks complete the stages in order up to the finale`() {
        val scene = scene()
        val save = scene.save

        // Stage 1: owning the lantern; the reward hands over the key.
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.lantern.id)))
        assertEquals(1, save.plot().progress.stageIndex)
        assertTrue(save.world.inventory().any { it.name == "Rostiger Schlüssel" })

        // Stage 2: talking to the fisher reveals the signal (her hint is active since stage 1).
        GameEngine.apply(save, listOf(Effect.Contact(scene.fisher.id)))
        assertTrue("W1" in save.plot().progress.learned)
        assertEquals(2, save.plot().progress.stageIndex)
        assertTrue("O1" in save.plot().progress.revealed)

        // Stage 3: the planned recipe and its use on the fire; the reward opens the door to the goal.
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.oil.id)))
        val filled = craftFilledLantern(scene)
        assertEquals(2, save.plot().progress.stageIndex)
        GameEngine.apply(save, listOf(Effect.UseItemOn(filled.id, scene.fire.id)))

        assertTrue("L1" in save.plot().progress.opened)
        assertEquals(Item.HOLDER_INVENTORY, scene.goal.holder)
        assertTrue(save.plot().allStagesDone)
        assertEquals(listOf("S1", "S2", "S3", "S4"), save.plot().progress.completed)
        assertTrue(GoalChecker.isReached(save))
        assertNull(PlotEngine.view(save)!!.stage)
    }

    @Test
    fun `a stage does not complete from a block of a later stage`() {
        val scene = scene()
        GameEngine.apply(scene.save, listOf(Effect.TakeItem(scene.oil.id)))

        assertEquals(0, scene.save.plot().progress.stageIndex)
        assertTrue("own:G3" in scene.save.plot().progress.fulfilled)
    }

    @Test
    fun `blocks fulfilled ahead of their stage count once it is reached`() {
        val scene = scene()
        val save = scene.save
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.oil.id)))
        // Stage 2 has a second way: oil plus the key from the reward of stage 1.
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.lantern.id)))

        assertEquals(listOf("S1", "S2"), save.plot().progress.completed)
    }

    @Test
    fun `a lock opens only with its opener and releases its content`() {
        val scene = scene()
        val save = scene.save
        val stone = Item(save.world.nextId("i"), "Kiesel", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)

        GameEngine.apply(save, listOf(Effect.UseItemOn(stone.id, scene.bottle.id)))
        assertFalse("L2" in save.plot().progress.opened)

        val flint = save.world.inventory().first { it.name == "Feuerstein" }
        GameEngine.apply(save, listOf(Effect.UseItemOn(flint.id, scene.bottle.id)))
        assertTrue("L2" in save.plot().progress.opened)
        assertTrue("W2" in save.plot().progress.learned)
        // The secret is optional: the main thread has not moved.
        assertEquals(0, save.plot().progress.stageIndex)
    }

    @Test
    fun `matching by name binds the element to the world id`() {
        val scene = scene()
        GameEngine.apply(scene.save, listOf(Effect.TakeItem(scene.lantern.id)))

        assertEquals(scene.lantern.id, scene.save.plot().bindings["G2"])
    }

    @Test
    fun `a figure that is no hint source reveals nothing`() {
        val scene = scene()
        val plot = scene.save.plot()
        val stranger = Npc(scene.save.world.nextId("n"), "Fremder Matrose", "r1", 1, 1).also(scene.save.world::addNpc)
        GameEngine.apply(scene.save, listOf(Effect.Contact(stranger.id)))

        assertTrue(plot.progress.learned.isEmpty())
    }

    @Test
    fun `a hint of a later stage stays silent until that stage is reached`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        val stages = base.stages.mapIndexed { i, s ->
            Stage(s.id, s.title, s.goal, s.ways, s.rewards, if (i == 1) listOf(Hint("W1", "F1")) else emptyList())
        }
        save.world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings)

        GameEngine.apply(save, listOf(Effect.Contact(scene.fisher.id)))
        assertFalse("W1" in save.plot().progress.learned)

        GameEngine.apply(save, listOf(Effect.TakeItem(scene.lantern.id), Effect.Contact(scene.fisher.id)))
        assertTrue("W1" in save.plot().progress.learned)
    }

    @Test
    fun `notices are drained once`() {
        val scene = scene()
        GameEngine.apply(scene.save, listOf(Effect.TakeItem(scene.lantern.id)))

        val notices = PlotEngine.drainNotices(scene.save)
        assertTrue(notices.any { it is PlotNotice.StageCompleted && it.title == "Angespült" })
        assertTrue(notices.any { it is PlotNotice.ItemGranted })
        assertTrue(PlotEngine.drainNotices(scene.save).isEmpty())
    }

    @Test
    fun `view shows only the current stage with fulfilled blocks`() {
        val scene = scene()
        GameEngine.apply(scene.save, listOf(Effect.TakeItem(scene.lantern.id), Effect.TakeItem(scene.oil.id)))
        // Stage 2 is completed by oil plus key; stage 3 is current.
        val view = PlotEngine.view(scene.save)!!

        assertEquals(3, view.stageNumber)
        assertEquals("Licht im Turm", view.stage?.title)
        assertEquals(listOf(false, false), view.ways.single().blocks.map { it.second })
        assertEquals(listOf("Angespült", "Das Signal"), view.completed.map { it.title })
    }

    @Test
    fun `a world without a plot is left alone`() {
        val save = GameSave(name = "Alt", world = WorldState())
        PlotEngine.observe(save)
        assertNull(PlotEngine.view(save))
        assertTrue(PlotEngine.drainNotices(save).isEmpty())
    }
}
