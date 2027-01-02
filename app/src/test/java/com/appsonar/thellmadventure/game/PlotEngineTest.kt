package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.api.StorySynthApi
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.PlotNotice
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.Way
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

        // Stage 2: the fisher reveals the signal in dialogue (her wissen: effect).
        GameEngine.apply(save, listOf(Effect.LearnKnowledge("W1", scene.fisher.name)))
        assertTrue("W1" in save.plot().progress.learned)
        assertEquals("Alte Fischerin", save.plot().progress.sources["W1"])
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
    fun `a fully fulfilled later way completes nothing while stage 1 is open`() {
        val scene = scene()
        val save = scene.save
        Item(save.world.nextId("i"), "Rostiger Schlüssel", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.oil.id)))

        // The second way of stage 2 (oil plus key) is complete, stage 1 (the lantern) is not.
        assertTrue(listOf("own:G3", "own:G6").all { it in save.plot().progress.fulfilled })
        assertEquals(0, save.plot().progress.stageIndex)
        assertTrue(save.plot().progress.completed.isEmpty())

        // Once stage 1 is done, stage 2 follows at once; the reward is the key already carried.
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.lantern.id)))
        assertEquals(listOf("S1", "S2"), save.plot().progress.completed)
        assertEquals(1, save.world.items.values.count { it.name == "Rostiger Schlüssel" })
    }

    @Test
    fun `a namesake of the goal does not count as the goal`() {
        val scene = scene()
        val save = scene.save
        Item(save.world.nextId("i"), "Leuchtstein", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)
        save.plot().progress.stageIndex = 3

        PlotEngine.observe(save)

        assertFalse("own:G1" in save.plot().progress.fulfilled)
        assertEquals(3, save.plot().progress.stageIndex)
        assertFalse(GoalChecker.isReached(save))
    }

    @Test
    fun `a shorter world name does not realise a longer plan name`() {
        val scene = scene()
        val save = scene.save
        val bare = Item(save.world.nextId("i"), "Laterne", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)

        PlotEngine.observe(save)
        assertFalse("own:G2" in save.plot().progress.fulfilled)
        assertNull(save.plot().bindings["G2"])

        bare.name = "Die alte leere Laterne"
        PlotEngine.observe(save)
        assertTrue("own:G2" in save.plot().progress.fulfilled)
    }

    @Test
    fun `one world item realises one element only`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        // A second key element whose name the filler also contains; it opens the bottle.
        val locks = listOf(base.locks[0], Lock("L2", LockKind.CONTAINER, "Versiegelte Flasche", listOf(Block.Own("G7")), listOf("W2")))
        save.world.plot = Plot(
            base.elements + PlotElement("G7", ElementKind.ITEM, "Schlüssel", "Irgendeiner.", ItemRole.KEY),
            locks, base.recipes, base.stages, base.secrets, base.finale, base.start, bindings = base.bindings,
        )
        val filler = Item(save.world.nextId("i"), "Rostiger Schlüssel", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)

        PlotEngine.observe(save)

        assertEquals(filler.id, save.plot().bindings["G6"])
        assertFalse("own:G7" in save.plot().progress.fulfilled)
        assertFalse("L2" in save.plot().progress.opened)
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
    fun `a figure may reveal its knowledge only from the hint's stage on`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        val stages = base.stages.mapIndexed { i, s ->
            Stage(s.id, s.title, s.goal, s.ways, s.rewards, if (i == 1) listOf(Hint("W1", "F1")) else emptyList())
        }
        save.world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings)
        save.plot().bindings["F1"] = scene.fisher.id

        val early = PlotEngine.figureKnowledge(save, scene.fisher.id)!!
        assertTrue(early.revealable.isEmpty())
        assertTrue(early.holdsMore)

        GameEngine.apply(save, listOf(Effect.TakeItem(scene.lantern.id)))
        assertEquals(listOf("W1"), PlotEngine.figureKnowledge(save, scene.fisher.id)!!.revealable.map { it.id })

        GameEngine.apply(save, listOf(Effect.LearnKnowledge("W1", scene.fisher.name)))
        val after = PlotEngine.figureKnowledge(save, scene.fisher.id)!!
        assertTrue(after.revealable.isEmpty())
        assertEquals(listOf("W1"), after.revealed.map { it.id })
    }

    @Test
    fun `the talk count starts anew when the figure has new knowledge to reveal`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        val stages = base.stages.mapIndexed { i, s ->
            val hints = when (i) { 0 -> listOf(Hint("W1", "F1")); 1 -> listOf(Hint("W2", "F1")); else -> emptyList() }
            Stage(s.id, s.title, s.goal, s.ways, s.rewards, hints)
        }
        save.world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings)
        save.plot().bindings["F1"] = scene.fisher.id

        repeat(2) { assertFalse(PlotEngine.noteTalk(save, scene.fisher.id, revealed = false)) }
        // W1 is learned elsewhere and stage 2 begins: now W2 is pending, counted from zero.
        GameEngine.apply(save, listOf(Effect.LearnKnowledge("W1", "Tagebuch"), Effect.TakeItem(scene.lantern.id)))
        assertEquals(listOf("W2"), PlotEngine.figureKnowledge(save, scene.fisher.id)!!.revealable.map { it.id })
        assertFalse(PlotEngine.noteTalk(save, scene.fisher.id, revealed = false))
        assertFalse(PlotEngine.noteTalk(save, scene.fisher.id, revealed = false))
        assertTrue(PlotEngine.noteTalk(save, scene.fisher.id, revealed = false))
    }

    @Test
    fun `a step on a lock counts however the lock opened`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        // Stage 1 asks to use the key on the tower door, but the door opens with the flint already carried.
        val stages = base.stages.mapIndexed { i, s -> if (i == 0) Stage(s.id, s.title, s.goal, listOf(Way(listOf(Block.Use("G6", "L1")))), s.rewards, s.hints) else s }
        val locks = listOf(Lock("L1", LockKind.DOOR, "Tür des Leuchtturms", listOf(Block.Own("G4")), listOf("G1")), base.locks[1])
        save.world.plot = Plot(base.elements, locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings)

        PlotEngine.observe(save)

        assertTrue("L1" in save.plot().progress.opened)
        assertTrue("use:G6@L1" in save.plot().progress.fulfilled)
        assertEquals("S1", save.plot().progress.completed.first())
    }

    @Test
    fun `a figure teaches nothing by mere contact`() {
        val scene = scene()
        scene.save.plot().bindings["F1"] = scene.fisher.id

        GameEngine.apply(scene.save, listOf(Effect.Contact(scene.fisher.id)))

        assertTrue(scene.save.plot().progress.learned.isEmpty())
        assertNull(PlotEngine.figureKnowledge(scene.save, "n999"))
    }

    @Test
    fun `a planned use is an open step of this or a later stage, or a lock opener`() {
        val scene = scene()
        val save = scene.save
        val plot = save.plot()
        val filled = Item(save.world.nextId("i"), "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)
        plot.bindings["G5"] = filled.id
        plot.bindings["X1"] = scene.fire.id

        assertEquals("use:G5@X1", PlotEngine.plannedUse(save, filled.id, scene.fire.id)?.key)
        assertNull(PlotEngine.plannedUse(save, filled.id, scene.bottle.id))
        assertNull(PlotEngine.plannedUse(save, scene.oil.id, scene.fire.id))
        // The flint opens the sealed bottle (lock L2, bound by name).
        assertEquals("use:G4@L2", PlotEngine.plannedUse(save, plot.bindings["G4"]!!, scene.bottle.id)?.key)

        GameEngine.apply(save, listOf(Effect.UseItemOn(filled.id, scene.fire.id)))
        assertNull("done is no longer planned", PlotEngine.plannedUse(save, filled.id, scene.fire.id))
    }

    @Test
    fun `a planned use is offered only while the player carries its item`() {
        val scene = scene()
        val save = scene.save
        val plot = save.plot()
        plot.bindings["X1"] = scene.fire.id

        assertNull("nothing carried, nothing spoiled", PlotEngine.offeredUse(save, scene.fire.id))
        val filled = Item(save.world.nextId("i"), "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)
        assertEquals(filled.id, PlotEngine.offeredUse(save, scene.fire.id)?.id)
        // A lock opener counts too: the flint from the start opens the sealed bottle.
        val flint = PlotEngine.offeredUse(save, scene.bottle.id)!!
        assertEquals("Feuerstein", flint.name)
        assertNull("a prop outside the plot offers nothing", PlotEngine.offeredUse(save, save.world.rooms.values.first().props.first().id))
        assertEquals(listOf(filled.id to scene.fire.id, flint.id to scene.bottle.id), PlotEngine.openUsesAt(save, save.roomId).map { (item, prop) -> item.id to prop })

        assertEquals(PlotEngine.LockUse.OPENED, PlotEngine.useOnLock(save, flint.id, scene.bottle.id))
        GameEngine.apply(save, listOf(Effect.UseItemOn(filled.id, scene.fire.id)))
        assertNull("done is no longer offered", PlotEngine.offeredUse(save, scene.bottle.id))
        assertNull(PlotEngine.offeredUse(save, scene.fire.id))
    }

    @Test
    fun `an object source reveals its knowledge from its stage on and names itself`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        val stages = base.stages.mapIndexed { i, s -> Stage(s.id, s.title, s.goal, s.ways, s.rewards, if (i == 0) listOf(Hint("W2", "X1")) else emptyList()) }
        save.world.plot = Plot(base.elements, base.locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings)
        save.plot().bindings["X1"] = scene.fire.id

        assertEquals(listOf("W2"), PlotEngine.revealsAt(save, scene.fire.id).map { it.id })
        GameEngine.apply(save, listOf(Effect.Contact(scene.fire.id)))

        assertTrue("W2" in save.plot().progress.learned)
        assertEquals("Das Leuchtfeuer", save.plot().progress.sources["W2"])
        assertTrue(PlotEngine.revealsAt(save, scene.fire.id).isEmpty())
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

    // ---- Plot locks in the world ---------------------------------------------------

    private fun keyFor(scene: Scene): Item {
        val world = scene.save.world
        return Item(world.nextId("i"), "Rostiger Schlüssel", holder = Item.HOLDER_INVENTORY).also {
            world.addItem(it)
            scene.save.plot().bindings["G6"] = it.id
        }
    }

    @Test
    fun `a container lock opens only with its opener and holds its content`() {
        val scene = scene()
        val save = scene.save
        val room = save.world.rooms.values.first()
        val chest = Prop(save.world.nextId("p"), PropType.TRUHE, 7, 4, "Alte Truhe", states = mutableMapOf("verschlossen" to true))
        room.props.add(chest)
        save.plot().bindings["L1"] = chest.id
        val key = keyFor(scene)
        val stone = Item(save.world.nextId("i"), "Kiesel", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)

        assertEquals(PlotEngine.LockUse.STAYS_SHUT, PlotEngine.useOnLock(save, stone.id, chest.id))
        assertEquals(true, chest.states["verschlossen"])

        assertEquals(PlotEngine.LockUse.OPENED, PlotEngine.useOnLock(save, key.id, chest.id))
        assertNull(chest.states["verschlossen"])
        // The goal lies in the chest now – the player still has to take it.
        assertEquals(scene.goal.id, chest.itemId)
        assertEquals(Item.holderProp(chest.id), scene.goal.holder)
        assertFalse(GoalChecker.isReached(save))
        assertTrue(PlotEngine.drainNotices(save).any { it is PlotNotice.LockOpened && it.name == "Tür des Leuchtturms" })
    }

    @Test
    fun `a building lock opens and its content waits for the interior`() {
        val scene = scene()
        val save = scene.save
        val world = save.world
        world.outdoor = OutdoorMap()
        val parcel = Parcel(world.nextId("g"), 0, 0, "Strand").also { world.outdoor!!.addParcel(it) }
        val tower = Building(world.nextId("b"), "Leuchtturm", 4, 4, 2, 3, locked = true, lockHint = "Rostig.")
        world.outdoor!!.buildings[tower.id] = tower
        parcel.buildingIds.add(tower.id)
        save.plot().bindings["L1"] = tower.id

        assertEquals(PlotEngine.LockUse.OPENED, PlotEngine.useOnLock(save, keyFor(scene).id, tower.id))

        assertFalse(tower.locked)
        assertEquals(Item.HOLDER_HIDDEN, scene.goal.holder)
        val inside = PlotPlacer.nextBindings(save, PlotPlacer.PlaceKind.ROOM, behind = tower.id)
        assertEquals("G1", inside.first().planId)
        assertTrue(inside.first().forced)
    }

    @Test
    fun `a door lock opens and fills an existing room behind it`() {
        val scene = scene()
        val save = scene.save
        val world = save.world
        val hut = world.rooms.values.first()
        val cellar = Room(world.nextId("r"), "Keller", 6, 4).also(world::addRoom)
        val door = Door(Wall.O, 2, targetRoomId = cellar.id, locked = true, label = "Kellertür").also(hut.doors::add)
        save.plot().bindings["L1"] = world.doorKey(hut.id, door)

        assertEquals(PlotEngine.LockUse.OPENED, PlotEngine.useOnLock(save, keyFor(scene).id, world.doorKey(hut.id, door)))

        assertFalse(door.locked)
        assertTrue(cellar.props.any { it.itemId == scene.goal.id })
    }

    @Test
    fun `tapping a lock tries the active item or shows the hint`() {
        val scene = scene()
        val save = scene.save
        val room = save.world.rooms.values.first()
        val chest = Prop(save.world.nextId("p"), PropType.TRUHE, 7, 4, "Alte Truhe", states = mutableMapOf("verschlossen" to true))
        room.props.add(chest)
        save.plot().bindings["L1"] = chest.id
        val key = keyFor(scene)

        assertEquals(PlotEngine.LockTap.ShowHint, PlotEngine.tapLock(save, null, chest.id))
        // An item that is not carried is no active item.
        assertEquals(PlotEngine.LockTap.ShowHint, PlotEngine.tapLock(save, scene.lantern.id, chest.id))
        GameEngine.apply(save, listOf(Effect.TakeItem(scene.oil.id)))
        val shut = PlotEngine.tapLock(save, scene.oil.id, chest.id) as PlotEngine.LockTap.StaysShut
        assertEquals("Lampenöl", shut.itemName)
        assertEquals(PlotEngine.LockTap.Opened, PlotEngine.tapLock(save, key.id, chest.id))
    }

    @Test
    fun `a thing without a plot lock is no lock`() {
        val scene = scene()
        assertEquals(PlotEngine.LockUse.NOT_A_LOCK, PlotEngine.useOnLock(scene.save, scene.lantern.id, "p999"))
    }

    @Test
    fun `an exact name wins over a contained one, whatever the block order`() {
        val scene = scene()
        val save = scene.save
        val base = save.plot()
        // Stage 1 asks for a plain "Schlüssel" first; the filler is the rusty key of stage 2.
        val stages = base.stages.mapIndexed { i, s ->
            if (i == 0) Stage(s.id, s.title, s.goal, listOf(Way(listOf(Block.Own("G7")))), s.rewards, s.hints) else s
        }
        save.world.plot = Plot(
            base.elements + PlotElement("G7", ElementKind.ITEM, "Schlüssel", "Irgendeiner.", ItemRole.KEY),
            base.locks, base.recipes, stages, base.secrets, base.finale, base.start, bindings = base.bindings,
        )
        val rusty = Item(save.world.nextId("i"), "Rostiger Schlüssel", holder = Item.HOLDER_INVENTORY).also(save.world::addItem)

        PlotEngine.observe(save)

        assertEquals(rusty.id, save.plot().bindings["G6"])
        assertNull(save.plot().bindings["G7"])
        assertEquals(0, save.plot().progress.stageIndex)
    }

    @Test
    fun `a world without a plot is left alone`() {
        val save = GameSave(name = "Alt", world = WorldState())
        PlotEngine.observe(save)
        assertNull(PlotEngine.view(save))
        assertTrue(PlotEngine.drainNotices(save).isEmpty())
    }
}
