package com.appsonar.thellmadventure.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.world.DemoWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SaveStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun cleanUp() {
        SaveStore.resetForTest()
        File(context.filesDir, "saves").deleteRecursively()
    }

    @Test
    fun `save game survives saving and reloading from disk`() {
        val save = DemoWorld.newSave("Welt A")
        SaveStore.add(context, save)

        SaveStore.resetForTest() // discard the in-memory cache → the file counts
        val loaded = SaveStore.get(context, save.id)!!

        assertEquals("Welt A", loaded.name)
        assertEquals(save.world.rooms.keys, loaded.world.rooms.keys)
    }

    @Test
    fun `every save game gets its own file`() {
        val a = DemoWorld.newSave("Welt A")
        val b = DemoWorld.newSave("Welt B")
        SaveStore.add(context, a)
        SaveStore.add(context, b)

        assertTrue(SaveStore.fileFor(context, a.id).exists())
        assertTrue(SaveStore.fileFor(context, b.id).exists())
    }

    @Test
    fun `update writes only its own file`() {
        val a = DemoWorld.newSave("Welt A")
        val b = DemoWorld.newSave("Welt B")
        SaveStore.add(context, a)
        SaveStore.add(context, b)

        val bContentBefore = SaveStore.fileFor(context, b.id).readText()
        a.name = "Welt A umbenannt"
        SaveStore.update(context, a)

        assertEquals(bContentBefore, SaveStore.fileFor(context, b.id).readText())
        SaveStore.resetForTest()
        assertEquals("Welt A umbenannt", SaveStore.get(context, a.id)!!.name)
    }

    @Test
    fun `atomic write leaves no temp file behind`() {
        val save = DemoWorld.newSave("Welt A")
        SaveStore.add(context, save)
        SaveStore.update(context, save)

        val leftovers = File(context.filesDir, "saves")
            .listFiles { f -> f.name.endsWith(".tmp") }
        assertEquals(0, leftovers?.size ?: 0)
    }

    @Test
    fun `delete removes the file and the cache entry`() {
        val save = DemoWorld.newSave("Welt A")
        SaveStore.add(context, save)
        SaveStore.delete(context, save)

        assertFalse(SaveStore.fileFor(context, save.id).exists())
        assertNull(SaveStore.get(context, save.id))
        SaveStore.resetForTest()
        assertNull(SaveStore.get(context, save.id))
    }

    @Test
    fun `newest returns the most recently updated save`() {
        val old = DemoWorld.newSave("Alt")
        val newer = DemoWorld.newSave("Neu")
        SaveStore.add(context, old)
        SaveStore.add(context, newer)
        old.updatedAt = 1000L
        newer.updatedAt = 2000L
        SaveStore.add(context, old)
        SaveStore.add(context, newer)

        assertEquals("Neu", SaveStore.newest(context)!!.name)
    }

    @Test
    fun `broken file is skipped on load`() {
        val save = DemoWorld.newSave("Welt A")
        SaveStore.add(context, save)
        File(context.filesDir, "saves/kaputt.json").writeText("{nicht json")

        SaveStore.resetForTest()
        assertEquals(1, SaveStore.getAll(context).size)
    }
}
