package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.StateDigest
import com.appsonar.thellmadventure.gen.PlayerText
import com.appsonar.thellmadventure.gen.WhitelistCatalog
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Prop
import org.json.JSONObject

/**
 * Object interaction referee: "Use [item] with [prop]" or "Use [prop]".
 * If the interaction is new, the AI judges ONCE, and the result manifests as
 * a fact and in the mutationCache – every repetition then runs
 * deterministically without an API call.
 */
object MutationApi {

    class Result(
        val text: String,
        val success: Boolean,
        val effects: List<Effect>,
        /** true if the result came from the cache; its effects are then only observations. */
        val cached: Boolean,
    )

    private fun cacheKey(prop: Prop, withItem: Item?): String = "${prop.id}|${withItem?.id ?: "-"}"

    /**
     * Runs the interaction. [placeId] is the place of the prop (room id
     * or [com.appsonar.thellmadventure.data.GameSave.PLACE_OUTDOORS]).
     * Cache hit → immediate result whose effects only tell the plot what the
     * player did again (the world effects have already manifested); a prop
     * may be a hint source only from a later stage on. Otherwise one AI call;
     * the result is cached.
     */
    fun interact(context: Context, save: GameSave, placeId: String, prop: Prop, withItem: Item?): Result {
        val key = cacheKey(prop, withItem)
        save.world.mutationCache[key]?.let { cached ->
            return Result(cached, success = true, effects = listOf(observation(prop, withItem)), cached = true)
        }

        val allowed = WhitelistCatalog.forMutation(save, placeId, prop, withItem)
        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen Adventures und beurteilst EINE " +
                    "Objekt-Interaktion. Antworte NUR mit JSON: " +
                    "{\"text\": \"…\", \"erfolg\": true/false, \"effekte\": [\"…\"]}."
            )
            appendLine(StateDigest.build(save))
            appendLine()
            appendLine("REGELN:")
            appendLine("- text: 1-2 Sätze, was geschieht (auch bei Misserfolg atmosphärisch).")
            appendLine("- text nennt Figuren, Orte und Dinge beim Namen, nie mit ihrer ID.")
            appendLine("- effekte: nur IDs aus dieser Liste (leer erlaubt): ${allowed.joinToString(", ")}")
            append("  fakt:<text> für einen Merksatz ist immer erlaubt. Bleib im Rahmen der Story.")
        }
        val action = if (withItem != null) {
            "Der Spieler benutzt „${withItem.name}“ (${withItem.id}) mit „${prop.name}“ (${prop.id})."
        } else {
            "Der Spieler benutzt „${prop.name}“ (${prop.id})."
        }
        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, action))
        val raw = LlmClient.chat(context, system, turns, maxTokens = 1024, schema = Schemas.mutation())
        val json = LlmClient.extractJson(raw)

        val text = PlayerText.withoutIds(json.optString("text")).ifBlank { "Nichts geschieht." }.take(300)
        val success = json.optBoolean("erfolg", false)
        val reported = mutableListOf<String>()
        json.optJSONArray("effekte")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(reported::add)
        }
        val resolved = WhitelistCatalog.resolve(save, reported, allowed.toSet())

        // Manifest successful interactions (cache + fact) and let the plot see them;
        // a failure is not worth remembering, so its facts are dropped.
        val effects = if (success) {
            save.world.mutationCache[key] = text
            save.world.addFact("Interaktion $key: ${text.take(80)}")
            resolved + observation(prop, withItem)
        } else {
            resolved.filterNot { it is Effect.AddFact }
        }
        return Result(text, success, effects, cached = false)
    }

    /** What the plot learns from a successful interaction; it changes no world state. */
    private fun observation(prop: Prop, withItem: Item?): Effect =
        withItem?.let { Effect.UseItemOn(it.id, prop.id) } ?: Effect.Contact(prop.id)
}
