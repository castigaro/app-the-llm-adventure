package com.appsonar.thellmadventure.data

import com.appsonar.thellmadventure.world.DemoWorld
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric provides the real org.json implementation for JVM tests.
@RunWith(RobolectricTestRunner::class)
class SaveExportTest {

    @Test
    fun `file name carries the save name and a time stamp`() {
        val name = SaveExport.fileName("Die Pirateninsel", 0L)
        assertTrue(name, Regex("""the-llm-adventure-Die-Pirateninsel-\d{8}-\d{4}\.json""").matches(name))
    }

    @Test
    fun `file name keeps umlauts and replaces unsafe characters`() {
        assertTrue(SaveExport.fileName("Höhle: des/Feuers?", 0L).startsWith("the-llm-adventure-Höhle-des-Feuers-"))
        assertTrue(SaveExport.fileName(" ?/ ", 0L).startsWith("the-llm-adventure-spielstand-"))
    }

    @Test
    fun `exported JSON loads back as the same save`() {
        val save = DemoWorld.newSave("Testwelt")
        save.historyFor("n1").add(DialogMessage(DialogMessage.ROLE_NPC, "Hallo."))

        val loaded = GameSave.fromJson(JSONObject(SaveExport.json(save)))

        assertEquals(save.id, loaded.id)
        assertEquals(save.world.rooms.keys, loaded.world.rooms.keys)
        assertEquals(save.world.facts, loaded.world.facts)
        assertEquals("Hallo.", loaded.historyFor("n1").single().text)
    }
}
