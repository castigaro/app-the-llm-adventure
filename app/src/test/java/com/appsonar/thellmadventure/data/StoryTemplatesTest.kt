package com.appsonar.thellmadventure.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.game.GoalChecker
import com.appsonar.thellmadventure.game.PlotEngine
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
        val flint = item("Feuerstein", Item.HOLDER_INVENTORY)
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
        assertTrue("the start item stays", created.world.inventory().any { it.id == flint.id })
        assertTrue(created.world.door(plot.bindings["L1"]!!)!!.second.locked)
        PlotEngine.observe(created)
        assertFalse(GoalChecker.isReached(created))
        assertEquals(0, plot.progress.stageIndex)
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
