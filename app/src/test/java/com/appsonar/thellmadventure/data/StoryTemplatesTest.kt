package com.appsonar.thellmadventure.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.game.GoalChecker
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.game.PlotPlacer
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Recipe
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.PlotFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StoryTemplatesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun cleanUp() {
        StoryTemplates.resetForTest()
        File(context.filesDir, "templates.json").delete()
    }

    @Test
    fun `snapshot keeps the world but removes dialog histories`() {
        val save = DemoWorld.newSave("Laufende Partie")
        save.historyFor("n1").add(DialogMessage(DialogMessage.ROLE_NPC, "Hallo."))
        save.playtimeMs = 999_000L

        val template = StoryTemplates.saveFrom(context, save, "Meine Geschichte")
        val created = StoryTemplates.newSaveFrom(template, "Neuer Lauf")

        // World (rooms, facts) is kept
        assertEquals(save.world.rooms.keys, created.world.rooms.keys)
        assertTrue(created.world.facts.isNotEmpty())
        // Histories and playtime are cleared, new id
        assertTrue(created.dialogHistories.isEmpty())
        assertEquals(0L, created.playtimeMs)
        assertFalse(created.finished)
        assertTrue(created.id != save.id)
        // Player stands outdoors on a walkable tile
        assertTrue(created.world.outdoor!!.walkable(created.ptx, created.pty))
    }

    @Test
    fun `the plot comes along with its progress reset`() {
        val save = DemoWorld.newSave("Laufende Partie")
        val itemId = save.world.items.keys.first()
        save.world.plot = PlotFixtures.plot().also { plot ->
            plot.progress.stageIndex = 2
            plot.progress.completed.addAll(listOf("S1", "S2"))
            plot.progress.learned.add("W1")
            plot.progress.opened.add("L2")
            plot.bindings["G2"] = itemId
            plot.bindings["X1"] = "p999"
        }

        val created = StoryTemplates.newSaveFrom(StoryTemplates.saveFrom(context, save, "Nochmal"), "Neuer Lauf")
        val plot = created.world.plot!!

        assertEquals(0, plot.progress.stageIndex)
        assertTrue(plot.progress.completed.isEmpty() && plot.progress.learned.isEmpty() && plot.progress.opened.isEmpty())
        // Bound in a discovered place: stays; pointing at nothing: open again.
        assertEquals(itemId, plot.bindings["G2"])
        assertFalse(plot.bindings.containsKey("X1"))
        // The running game keeps its progress.
        assertEquals(2, save.world.plot!!.progress.stageIndex)
    }

    @Test
    fun `a template from a won game starts the plot from scratch`() {
        val save = DemoWorld.newSave("Gewonnen")
        val world = save.world
        val hut = world.rooms.values.first()
        val towerDoor = Door(Wall.N, 3, locked = false, label = "Tür des Leuchtturms").also(hut.doors::add)
        fun item(name: String, holder: String) = Item(world.nextId("i"), name, holder = holder).also(world::addItem)
        val goal = item("Leuchtstein", Item.HOLDER_INVENTORY)
        val key = item("Rostiger Schlüssel", Item.HOLDER_INVENTORY)
        val lantern = item("Leere Laterne", Item.HOLDER_CONSUMED)
        val flint = item("Feuerstein", Item.HOLDER_CONSUMED)
        world.story = Story("Das Licht", "…", secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id))
        world.plot = PlotFixtures.plot().also { plot ->
            plot.bindings.putAll(mapOf("G1" to goal.id, "G6" to key.id, "G2" to lantern.id, "G4" to flint.id, "L1" to world.doorKey(hut.id, towerDoor)))
            plot.progress.stageIndex = 4
            plot.progress.completed.addAll(listOf("S1", "S2", "S3", "S4"))
            plot.progress.opened.add("L1")
        }
        save.finished = true

        val created = StoryTemplates.newSaveFrom(StoryTemplates.saveFrom(context, save, "Nochmal"), "Neuer Lauf")
        val plot = created.world.plot!!

        assertEquals(Item.HOLDER_HIDDEN, created.world.items[goal.id]!!.holder)
        assertEquals(goal.id, plot.bindings["G1"])
        assertFalse(created.world.items.containsKey(key.id) || created.world.items.containsKey(lantern.id))
        assertFalse(plot.bindings.containsKey("G6") || plot.bindings.containsKey("G2"))
        assertTrue("a used-up start item returns", created.world.inventory().any { it.id == flint.id })
        assertTrue(created.world.door(plot.bindings["L1"]!!)!!.second.locked)
        PlotEngine.observe(created)
        assertFalse(GoalChecker.isReached(created))
        assertEquals(0, plot.progress.stageIndex)
    }

    @Test
    fun `an entrance with a generated room behind stays open in a replay`() {
        val save = DemoWorld.newSave("Mitten im Spiel")
        val world = save.world
        val hut = world.rooms.values.first()
        val cellar = Room(world.nextId("r"), "Keller", 8, 6).also(world::addRoom)
        val door = Door(Wall.N, 3, targetRoomId = cellar.id, label = "Tür des Leuchtturms").also(hut.doors::add)
        fun item(name: String, holder: String) = Item(world.nextId("i"), name, holder = holder).also(world::addItem)
        val goal = item("Leuchtstein", Item.HOLDER_INVENTORY)
        val lantern = item("Leere Laterne", Item.HOLDER_INVENTORY)
        val chest = Prop(world.nextId("p"), PropType.KISTE, 2, 2, "Kiste", itemId = lantern.id).also(cellar.props::add)
        lantern.holder = Item.holderProp(chest.id)
        val oil = item("Lampenöl", Item.HOLDER_CONSUMED)
        val filled = item("Gefüllte Laterne", Item.HOLDER_INVENTORY)
        world.recipes.add(Recipe(world.nextId("c"), listOf(lantern.id, oil.id), filled.id))
        world.story = Story("Das Licht", "…", secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id))
        val base = PlotFixtures.plot()
        // The tower door here holds the goal and the oil.
        val locks = listOf(Lock("L1", LockKind.DOOR, "Tür des Leuchtturms", listOf(Block.Use("G6", "L1")), listOf("G1", "G3")), base.locks[1])
        world.plot = Plot(base.elements, locks, base.recipes, base.stages, base.secrets, base.finale, base.start).also { plot ->
            plot.bindings.putAll(mapOf("G1" to goal.id, "G2" to lantern.id, "G3" to oil.id, "G5" to filled.id, "L1" to world.doorKey(hut.id, door)))
            plot.progress.stageIndex = 3
            plot.progress.opened.add("L1")
        }

        val created = StoryTemplates.newSaveFrom(StoryTemplates.saveFrom(context, save, "Nochmal"), "Neuer Lauf")
        val plot = created.world.plot!!
        val createdCellar = created.world.rooms[cellar.id]!!

        assertFalse(created.world.door(plot.bindings["L1"]!!)!!.second.locked)
        assertTrue("L1" in plot.progress.opened && "use:G6@L1" in plot.progress.fulfilled)
        // What lies behind stays reachable; the used-up oil is back there.
        assertEquals(lantern.id, plot.bindings["G2"])
        assertEquals(lantern.id, createdCellar.props.single { it.id == chest.id }.itemId)
        val newOil = created.world.items[plot.bindings["G3"]]!!
        assertTrue(createdCellar.props.any { it.itemId == newOil.id })
        // The goal does not wait behind the open door; it comes with the finale again.
        assertEquals(Item.HOLDER_HIDDEN, created.world.items[goal.id]!!.holder)
        assertTrue(createdCellar.props.none { it.itemId == goal.id })
        plot.progress.stageIndex = 3
        assertTrue(PlotPlacer.nextBindings(created, PlotPlacer.PlaceKind.ROOM).any { it.planId == "G1" })
        // The recipe whose result left the world is gone.
        assertTrue(created.world.recipes.none { it.outputItemId == filled.id })
    }

    @Test
    fun `a goal still lying in a chest hides again in a replay`() {
        val save = DemoWorld.newSave("Mitten im Spiel")
        val world = save.world
        val hut = world.rooms.values.first()
        val cellar = Room(world.nextId("r"), "Keller", 8, 6).also(world::addRoom)
        val door = Door(Wall.N, 3, targetRoomId = cellar.id, label = "Tür des Leuchtturms").also(hut.doors::add)
        val goal = Item(world.nextId("i"), "Leuchtstein", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        val chest = Prop(world.nextId("p"), PropType.KISTE, 2, 2, "Kiste", itemId = goal.id).also(cellar.props::add)
        goal.holder = Item.holderProp(chest.id)
        world.story = Story("Das Licht", "…", secretGoal = SecretGoal(GoalType.BESITZE_ITEM, goal.id))
        world.plot = PlotFixtures.plot().also { plot ->
            plot.bindings.putAll(mapOf("G1" to goal.id, "L1" to world.doorKey(hut.id, door)))
            plot.progress.stageIndex = 3
            plot.progress.opened.add("L1")
        }

        val created = StoryTemplates.newSaveFrom(StoryTemplates.saveFrom(context, save, "Nochmal"), "Neuer Lauf")

        assertEquals(Item.HOLDER_HIDDEN, created.world.items[goal.id]!!.holder)
        assertEquals(null, created.world.rooms[cellar.id]!!.props.single { it.id == chest.id }.itemId)
        assertEquals(goal.id, created.world.plot!!.bindings["G1"])
    }

    @Test
    fun `templates of an older format cannot be started`() {
        val current = StoryTemplates.saveFrom(context, DemoWorld.newSave("Neu"), "Neu")
        val older = StoryTemplates.saveFrom(context, DemoWorld.newSave("Alt").also { it.version = 3 }, "Alt")

        assertTrue(StoryTemplates.isPlayable(current))
        assertFalse(StoryTemplates.isPlayable(older))
    }

    @Test
    fun `template survives saving and reloading from disk`() {
        val save = DemoWorld.newSave("Partie")
        StoryTemplates.saveFrom(context, save, "Gesichert")

        StoryTemplates.resetForTest()
        val loaded = StoryTemplates.getAll(context)
        assertEquals(1, loaded.size)
        assertEquals("Gesichert", loaded.first().name)
    }

    @Test
    fun `delete removes the template`() {
        val save = DemoWorld.newSave("Partie")
        val t = StoryTemplates.saveFrom(context, save, "Weg damit")
        StoryTemplates.delete(context, t)
        assertTrue(StoryTemplates.getAll(context).isEmpty())
    }
}
