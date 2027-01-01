package com.appsonar.thellmadventure.api

import com.appsonar.thellmadventure.world.BodyShape
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Chord
import com.appsonar.thellmadventure.world.Headgear
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Timbre
import com.appsonar.thellmadventure.world.Wall
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON schemas for Structured Outputs (Anthropic output_config.format /
 * OpenAI response_format). Deliberately without numeric bounds (min/max) –
 * the APIs do not support them; the ContentValidator does all clamping.
 * Field names are German so that prompt and schema speak the same language.
 */
object Schemas {

    /**
     * A schema as a written-out template for the prompt – the substitute when
     * a model does not accept the schema itself. Derived from the schema so
     * that the two never drift apart.
     */
    fun template(schema: JSONObject): String {
        schema.optJSONArray("anyOf")?.let { variants ->
            return (0 until variants.length()).joinToString(" oder ") { template(variants.getJSONObject(it)) }
        }
        schema.optJSONArray("enum")?.let { values ->
            return (0 until values.length()).joinToString("|", "\"", "\"") { values.getString(it) }
        }
        return when (schema.optString("type")) {
            "object" -> {
                val fields = schema.optJSONObject("properties") ?: JSONObject()
                fields.keys().asSequence().joinToString(", ", "{", "}") { "\"$it\": ${template(fields.getJSONObject(it))}" }
            }
            "array" -> "[${schema.optJSONObject("items")?.let(::template).orEmpty()}, …]"
            "integer" -> "0"
            "boolean" -> "false"
            "null" -> "null"
            else -> "\"…\""
        }
    }

    // ---- Building blocks -----------------------------------------------------

    private fun obj(vararg props: Pair<String, JSONObject>): JSONObject = JSONObject().apply {
        put("type", "object")
        put("additionalProperties", false)
        put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        put("required", JSONArray().apply { props.forEach { (k, _) -> put(k) } })
    }

    private fun str(): JSONObject = JSONObject().put("type", "string")

    private fun int(): JSONObject = JSONObject().put("type", "integer")

    private fun bool(): JSONObject = JSONObject().put("type", "boolean")

    private fun enumStr(values: List<String>): JSONObject = JSONObject().apply {
        put("type", "string")
        put("enum", JSONArray().apply { values.forEach { put(it.lowercase()) } })
    }

    private fun arr(items: JSONObject): JSONObject = JSONObject().apply {
        put("type", "array")
        put("items", items)
    }

    private fun nullable(schema: JSONObject): JSONObject = JSONObject().apply {
        put("anyOf", JSONArray().put(schema).put(JSONObject().put("type", "null")))
    }

    private inline fun <reified T : Enum<T>> enumOf(): JSONObject =
        enumStr(enumValues<T>().map { it.name })

    // ---- Content schemas -----------------------------------------------------

    // Large enums (IconArchetype 28, IconMaterial 8, PropType 30) appear in
    // the schema as free strings: the Anthropic API rejects overly large
    // compiled grammars with HTTP 400 ("compiled grammar is too large"). The
    // catalogue text in the prompt lists the allowed values; the
    // ContentValidator enforces them anyway (unknown → dropped/derived).
    private fun icon(): JSONObject = obj(
        "motiv" to str(),
        "material" to str(),
        "farbe" to int(),
        "leuchtet" to bool(),
        "abgenutzt" to bool(),
    )

    fun item(): JSONObject = obj(
        "name" to str(),
        "beschreibung" to str(),
        "icon" to icon(),
    )

    // planId is a plain string, empty unless the thing realises a plot element
    // from PLATZIERE HIER – a nullable field would add a union per occurrence.

    /** An item inside a prop; it may realise a plot item. */
    private fun placedItem(): JSONObject = obj(
        "name" to str(),
        "beschreibung" to str(),
        "icon" to icon(),
        "planId" to str(),
    )

    private fun appearance(): JSONObject = obj(
        "koerper" to enumOf<BodyShape>(),
        "farbeA" to int(),
        "farbeB" to int(),
        "kopf" to enumOf<Headgear>(),
    )

    private fun states(): JSONObject = obj(
        "offen" to bool(),
        "an" to bool(),
        "kaputt" to bool(),
        "verschlossen" to bool(),
    )

    private fun prop(): JSONObject = obj(
        "typ" to str(), // PropType – as a string, see the comment at icon()
        "tx" to int(),
        "ty" to int(),
        "name" to str(),
        "farbe" to int(),
        "zustaende" to states(),
        "blockiert" to bool(),
        "enthaeltItem" to nullable(placedItem()),
        "planId" to str(),
    )

    private fun door(): JSONObject = obj(
        "wand" to enumOf<Wall>(),
        "pos" to int(),
        "verschlossen" to bool(),
        "hinweis" to nullable(str()),
        "name" to str(),
        "planId" to str(),
    )

    private fun figure(): JSONObject = obj(
        "name" to str(),
        "rolle" to str(),
        "charakterkarte" to str(),
        "aussehen" to appearance(),
        "tx" to int(),
        "ty" to int(),
        "planId" to str(),
    )

    fun room(): JSONObject = obj(
        "name" to str(),
        "breite" to int(),
        "hoehe" to int(),
        "palette" to enumOf<Palette>(),
        "tueren" to arr(door()),
        "requisiten" to arr(prop()),
        "figuren" to arr(figure()),
        "planId" to str(),
    )

    private fun building(): JSONObject = obj(
        "name" to str(),
        "tx" to int(),
        "ty" to int(),
        "breite" to int(),
        "tiefe" to int(),
        "stil" to enumOf<BuildingStyle>(),
        "farbe" to int(),
        "verschlossen" to bool(),
        "hinweis" to nullable(str()),
        "planId" to str(),
    )

    /** A 12×12 outdoor parcel; gelaende = 12 rows of 12 terrain characters. */
    fun parcel(): JSONObject = obj(
        "name" to str(),
        "palette" to enumOf<Palette>(),
        "gelaende" to arr(str()),
        "gebaeude" to arr(building()),
        "requisiten" to arr(prop()),
        "figuren" to arr(figure()),
        "planId" to str(),
    )

    fun melody(): JSONObject = obj(
        "tempo" to int(),
        "klang" to enumOf<Timbre>(),
        "akkorde" to arr(enumOf<Chord>()),
        "bass" to arr(int()),
        "melodie" to arr(arr(int())),
    )

    /** Intake questions at game start: 3–4 questions with 3 answers and a direction each. */
    fun intake(): JSONObject = obj(
        "fragen" to arr(obj(
            "frage" to str(),
            "antworten" to arr(obj("text" to str(), "richtung" to str())),
        )),
    )

    // The plot stays shallow: blocks and rewards are short strings
    // ("besitze:G1", "oeffne:L1"), read and checked by PlotReader/PlotValidator.

    private fun planElement(): JSONObject = obj(
        "id" to str(),
        "art" to enumStr(listOf("gegenstand", "figur", "wissen", "ort", "objekt")),
        "name" to str(),
        "beschreibung" to str(),
        "rolle" to str(),
    )

    private fun planLock(): JSONObject = obj(
        "id" to str(),
        "art" to enumStr(listOf("gebaeude", "tuer", "behaelter")),
        "name" to str(),
        "oeffner" to arr(str()),
        "inhalt" to arr(str()),
    )

    private fun planRecipe(): JSONObject = obj(
        "id" to str(),
        "zutaten" to arr(str()),
        "werkzeug" to nullable(str()),
        "ergebnis" to str(),
    )

    private fun planStage(): JSONObject = obj(
        "titel" to str(),
        "ziel" to str(),
        "wege" to arr(arr(str())),
        "belohnung" to arr(str()),
        "hinweise" to arr(obj("wissen" to str(), "quelle" to str())),
    )

    /** The plot ("roter Faden") of the story synthesis. */
    fun plan(): JSONObject = obj(
        "elemente" to arr(planElement()),
        "schloesser" to arr(planLock()),
        "rezepte" to arr(planRecipe()),
        "etappen" to arr(planStage()),
        "geheimnisse" to arr(obj("id" to str(), "titel" to str(), "schloss" to str())),
        "finale" to obj("ziel" to str(), "handlung" to str(), "zielObjekt" to nullable(str())),
        "start" to arr(str()),
    )

    /** Answer of the story synthesis at game start. */
    fun storySynthesis(): JSONObject = obj(
        "titel" to str(),
        "praemisse" to str(),
        "ton" to str(),
        "plan" to plan(),
        "zielItem" to item(),
        "zielUmschreibung" to str(),
        "spielerAussehen" to appearance(),
        "startInventar" to arr(item()),
        "startgebiet" to parcel(),
    )

    /** Answer of the room generation when passing through a door. */
    fun roomGeneration(): JSONObject = obj(
        "raum" to room(),
        "fakt" to str(),
        "musikNeu" to nullable(melody()),
    )

    /** Answer of the parcel generation when uncovering a fog edge. */
    fun parcelGeneration(): JSONObject = obj(
        "parzelle" to parcel(),
        "fakt" to str(),
        "musikNeu" to nullable(melody()),
    )

    /** Answer of an NPC dialogue turn. */
    fun dialog(): JSONObject = obj(
        "sag" to str(),
        "optionen" to arr(str()),
        "effekte" to arr(str()),
        "neues_item" to nullable(item()),
    )

    /** Verdict on an object interaction. */
    fun mutation(): JSONObject = obj(
        "text" to str(),
        "erfolg" to bool(),
        "effekte" to arr(str()),
    )

    /** Verdict on a crafting combination. */
    fun craft(): JSONObject = obj(
        "ergebnis" to enumStr(listOf("neu", "unmoeglich")),
        "text" to str(),
        "item" to nullable(item()),
    )
}
