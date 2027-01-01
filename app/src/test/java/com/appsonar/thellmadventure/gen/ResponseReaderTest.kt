package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ResponseReaderTest {

    private fun name(value: Any?) = ResponseReader.item(value, WorldState())?.name

    @Test
    fun `field names match regardless of spelling and order`() {
        val json = JSONObject().put("Ziel_Item", "a").put("zielObjekt", "b")
        assertEquals("a", ResponseReader.field(json, "zielItem", "zielObjekt"))
        assertEquals("b", ResponseReader.field(json, "zielobjekt"))
        assertNull(ResponseReader.field(JSONObject().put("zielItem", JSONObject.NULL), "zielItem"))
    }

    @Test
    fun `envelope is unwrapped only when the field is inside it`() {
        val inner = JSONObject().put("startgebiet", JSONObject())
        assertSame(inner, ResponseReader.unwrap(JSONObject().put("welt", inner), "startgebiet"))
        assertSame(inner, ResponseReader.unwrap(inner, "startgebiet"))
        val without = JSONObject().put("welt", JSONObject())
        assertSame(without, ResponseReader.unwrap(without, "startgebiet"))
    }

    @Test
    fun `item as text separates name and description`() {
        assertEquals("Kompass", name("Kompass"))
        assertEquals("Kompass", name("Kompass – er zwitschert"))
        assertEquals("Kompass", name("Kompass: er zwitschert"))
        assertEquals("See-Kompass", name("See-Kompass (rostig)"))
        assertEquals("Amulett", name(JSONObject().put("name", "Amulett")))
    }

    @Test
    fun `empty input is not an item`() {
        listOf(null, JSONObject.NULL, "", "  ", "null", 7, JSONObject()).forEach { assertNull("$it", name(it)) }
    }
}
