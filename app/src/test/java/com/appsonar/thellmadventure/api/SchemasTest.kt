package com.appsonar.thellmadventure.api

import com.appsonar.thellmadventure.gen.AntwortLeser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SchemasTest {

    @Test
    fun `Vorlage zeigt Felder Verschachtelung und Auswahlwerte`() {
        assertEquals(
            """{"ergebnis": "neu|unmoeglich", "text": "…", "item": {"name": "…", "beschreibung": "…", """ +
                """"icon": {"motiv": "…", "material": "…", "farbe": 0, "leuchtet": false, "abgenutzt": false}} oder null}""",
            Schemas.vorlage(Schemas.craft()),
        )
    }

    @Test
    fun `Story-Vorlage nennt jedes Pflichtfeld`() {
        val schema = Schemas.storySynthese()
        val vorlage = Schemas.vorlage(schema)
        val pflicht = schema.getJSONArray("required")
        for (i in 0 until pflicht.length()) assertTrue("\"${pflicht.getString(i)}\": " in vorlage)
        assertTrue(vorlage, "\"zielItem\": {\"name\"" in vorlage && "\"gelaende\": [\"…\", …]" in vorlage)
        assertEquals("nichts", AntwortLeser.felder(JSONObject()))
    }
}
