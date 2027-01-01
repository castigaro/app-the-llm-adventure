package com.appsonar.thellmadventure.ui

import com.appsonar.thellmadventure.world.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CraftingControllerTest {

    private fun item(name: String) = Item("i-$name", name)

    @Test
    fun `names are joined with plus`() {
        val text = CraftingController.slotNamesText(
            listOf(item("Handspiegel"), item("Feuerstein"), item("Zunder")),
        )
        assertEquals("Handspiegel + Feuerstein + Zunder", text)
    }

    @Test
    fun `an open slot appends an ellipsis`() {
        val text = CraftingController.slotNamesText(
            listOf(item("Handspiegel"), item("Feuerstein"), null),
        )
        assertEquals("Handspiegel + Feuerstein + …", text)
    }

    @Test
    fun `an empty bench yields null`() {
        assertNull(CraftingController.slotNamesText(listOf(null, null, null)))
    }
}
