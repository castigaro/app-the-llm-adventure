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
class AntwortLeserTest {

    private fun name(wert: Any?) = AntwortLeser.item(wert, WorldState())?.name

    @Test
    fun `Feldnamen gelten unabhaengig von Schreibweise und Reihenfolge`() {
        val json = JSONObject().put("Ziel_Item", "a").put("zielObjekt", "b")
        assertEquals("a", AntwortLeser.feld(json, "zielItem", "zielObjekt"))
        assertEquals("b", AntwortLeser.feld(json, "zielobjekt"))
        assertNull(AntwortLeser.feld(JSONObject().put("zielItem", JSONObject.NULL), "zielItem"))
    }

    @Test
    fun `Umschlag wird nur ausgepackt wenn das Feld dort steht`() {
        val innen = JSONObject().put("startgebiet", JSONObject())
        assertSame(innen, AntwortLeser.auspacken(JSONObject().put("welt", innen), "startgebiet"))
        assertSame(innen, AntwortLeser.auspacken(innen, "startgebiet"))
        val ohne = JSONObject().put("welt", JSONObject())
        assertSame(ohne, AntwortLeser.auspacken(ohne, "startgebiet"))
    }

    @Test
    fun `Gegenstand als Text trennt Name und Beschreibung`() {
        assertEquals("Kompass", name("Kompass"))
        assertEquals("Kompass", name("Kompass – er zwitschert"))
        assertEquals("Kompass", name("Kompass: er zwitschert"))
        assertEquals("See-Kompass", name("See-Kompass (rostig)"))
        assertEquals("Amulett", name(JSONObject().put("name", "Amulett")))
    }

    @Test
    fun `Leeres ist kein Gegenstand`() {
        listOf(null, JSONObject.NULL, "", "  ", "null", 7, JSONObject()).forEach { assertNull("$it", name(it)) }
    }
}
