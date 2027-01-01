package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * Liest KI-Antworten nachsichtig. Ohne erzwungenes Schema (siehe
 * `LlmClient.chat`) weicht die Form gelegentlich ab: ein Gegenstand kommt als
 * bloßer Text, ein Feld heißt `ziel_objekt` statt `zielItem`, oder alles steckt
 * in einem Umschlag wie `{"geschichte": {…}}`. Der Inhalt ist dann brauchbar
 * und bezahlt — ihn wegzuwerfen wäre schade.
 */
object AntwortLeser {

    /** Vergleichsform eines Feldnamens: nur Kleinbuchstaben und Ziffern. */
    private fun norm(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    /** Wert des ersten passenden Felds; [namen] sind gleichwertige Schreibweisen. */
    fun feld(json: JSONObject, vararg namen: String): Any? {
        val gesucht = namen.map(::norm)
        val schluessel = json.keys().asSequence().toList()
        return gesucht.firstNotNullOfOrNull { name ->
            schluessel.firstOrNull { norm(it) == name }?.let(json::opt)?.takeIf { it != JSONObject.NULL }
        }
    }

    /**
     * Das Objekt, in dem eines der Felder [namen] steht: [json] selbst oder ein
     * Umschlag direkt darunter. Fehlen alle, bleibt es bei [json].
     */
    fun auspacken(json: JSONObject, vararg namen: String): JSONObject {
        if (feld(json, *namen) != null) return json
        return json.keys().asSequence().toList()
            .mapNotNull(json::optJSONObject)
            .firstOrNull { feld(it, *namen) != null } ?: json
    }

    /** Ein Gegenstand als Objekt oder bloßer Text („Name – Beschreibung"); sonst null. */
    fun item(wert: Any?, world: WorldState): Item? = when (wert) {
        is JSONObject -> ContentValidator.buildItem(wert, world)
        is String -> {
            val text = wert.trim()
            val name = text.split(NAME_ENDE, limit = 2).first().trim()
            if (name.isEmpty() || name == "null") null
            else ContentValidator.buildItem(JSONObject().put("name", name).put("beschreibung", text), world)
        }
        else -> null
    }

    /** Kurzfassung der gelieferten Felder für Fehlermeldungen. */
    fun felder(json: JSONObject): String =
        json.keys().asSequence().toList().ifEmpty { listOf("nichts") }.joinToString(", ").take(100)

    private val NAME_ENDE = Regex("""\s[–—-]\s|[:,(]""")
}
