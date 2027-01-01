package com.appsonar.thellmadventure.ui

import com.appsonar.thellmadventure.world.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CraftingControllerTest {

    private fun item(name: String) = Item("i-$name", name)

    @Test
    fun `the workbench has two slots`() {
        assertEquals(2, CraftingController.SLOTS)
    }

    @Test
    fun `names are joined with plus`() {
        val text = CraftingController.slotNamesText(listOf(item("Handspiegel"), item("Feuerstein")))
        assertEquals("Handspiegel + Feuerstein", text)
    }

    @Test
    fun `an open slot appends an ellipsis`() {
        val text = CraftingController.slotNamesText(listOf(item("Handspiegel"), null))
        assertEquals("Handspiegel + …", text)
    }

    @Test
    fun `an empty bench yields null`() {
        assertNull(CraftingController.slotNamesText(listOf(null, null)))
    }
}
