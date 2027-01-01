package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * Reads AI responses leniently. Without an enforced schema (see
 * `LlmClient.chat`) the shape occasionally deviates: an item arrives as
 * plain text, a field is called `ziel_objekt` instead of `zielItem`, or
 * everything sits in an envelope like `{"geschichte": {…}}`. The content is
 * still usable and paid for – throwing it away would be a waste.
 */
object ResponseReader {

    /** Comparison form of a field name: only lowercase letters and digits. */
    private fun norm(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    /** Value of the first matching field; [names] are equivalent spellings. */
    fun field(json: JSONObject, vararg names: String): Any? {
        val wanted = names.map(::norm)
        val keys = json.keys().asSequence().toList()
        return wanted.firstNotNullOfOrNull { name ->
            keys.firstOrNull { norm(it) == name }?.let(json::opt)?.takeIf { it != JSONObject.NULL }
        }
    }

    /**
     * The object that holds one of the fields [names]: [json] itself or an
     * envelope directly below it. If all are missing, it stays [json].
     */
    fun unwrap(json: JSONObject, vararg names: String): JSONObject {
        if (field(json, *names) != null) return json
        return json.keys().asSequence().toList()
            .mapNotNull(json::optJSONObject)
            .firstOrNull { field(it, *names) != null } ?: json
    }

    /** An item as an object or plain text ("name – description"); otherwise null. */
    fun item(value: Any?, world: WorldState): Item? = when (value) {
        is JSONObject -> ContentValidator.buildItem(value, world)
        is String -> {
            val text = value.trim()
            val name = text.split(NAME_END, limit = 2).first().trim()
            if (name.isEmpty() || name == "null") null
            else ContentValidator.buildItem(JSONObject().put("name", name).put("beschreibung", text), world)
        }
        else -> null
    }

    /** Short summary of the delivered fields for error messages. */
    fun fields(json: JSONObject): String =
        json.keys().asSequence().toList().ifEmpty { listOf("nichts") }.joinToString(", ").take(100)

    private val NAME_END = Regex("""\s[–—-]\s|[:,(]""")
}
