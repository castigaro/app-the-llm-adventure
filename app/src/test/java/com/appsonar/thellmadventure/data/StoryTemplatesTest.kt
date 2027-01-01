package com.appsonar.thellmadventure.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.world.DemoWorld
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
