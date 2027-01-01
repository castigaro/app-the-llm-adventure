package com.appsonar.thellmadventure.api

import com.appsonar.thellmadventure.gen.ResponseReader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SchemasTest {

    @Test
    fun `template shows fields, nesting and choice values`() {
        assertEquals(
            """{"sag": "…", "optionen": ["…", …], "effekte": ["…", …], "neues_item": {"name": "…", "beschreibung": "…", """ +
                """"icon": {"motiv": "…", "material": "…", "farbe": 0, "leuchtet": false, "abgenutzt": false}} oder null}""",
            Schemas.template(Schemas.dialog()),
        )
        assertTrue("\"palette\": \"rost|stahl|" in Schemas.template(Schemas.room()))
        assertEquals("""{"text": "…"}""", Schemas.template(Schemas.craftRefusal()))
    }

    @Test
    fun `story template names every required field`() {
        val schema = Schemas.storySynthesis()
        val template = Schemas.template(schema)
        val required = schema.getJSONArray("required")
        for (i in 0 until required.length()) assertTrue("\"${required.getString(i)}\": " in template)
        assertTrue(template, "\"zielItem\": {\"name\"" in template && "\"gelaende\": [\"…\", …]" in template)
        assertEquals("nichts", ResponseReader.fields(JSONObject()))
    }
}
