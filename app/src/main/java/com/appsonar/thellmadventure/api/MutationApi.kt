package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.game.StateDigest
import com.appsonar.thellmadventure.gen.PlayerText
import com.appsonar.thellmadventure.gen.WhitelistCatalog
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Prop
import org.json.JSONObject

/**
 * Object interaction referee: "Use [item] with [prop]" or "Use [prop]".
 * The engine decides what belongs to the plot: a planned use (a `benutze:`
 * step or a lock opener) succeeds, a hint-source object reveals its
 * knowledge – the AI only narrates that outcome. Everything else the AI may
 * describe freely, but it changes at most harmless states. A judged result
 * is cached and repeated without an API call, unless the engine has
 * something new to say.
 */
object MutationApi {

    class Result(
        val text: String,
        val success: Boolean,
        val effects: List<Effect>,
        /** true if the result came from the cache; it has no effects then. */
        val cached: Boolean,
    )

    private fun cacheKey(prop: Prop, withItem: Item?): String = "${prop.id}|${withItem?.id ?: "-"}"

    /**
     * Runs the interaction. [placeId] is the place of the prop (room id
     * or [com.appsonar.thellmadventure.data.GameSave.PLACE_OUTDOORS]).
     * Locked plot containers never come here – the engine opens them
     * (`PlotEngine.tapLock`).
     */
    fun interact(context: Context, save: GameSave, placeId: String, prop: Prop, withItem: Item?): Result {
        val key = cacheKey(prop, withItem)
        val planned = withItem?.let { PlotEngine.plannedUse(save, it.id, prop.id) }
        val reveals = PlotEngine.revealsAt(save, prop.id)
        val engineDecides = planned != null || reveals.isNotEmpty()
        if (!engineDecides) {
            save.world.mutationCache[key]?.let { cached -> return Result(cached, success = true, effects = emptyList(), cached = true) }
        }

        val allowed = WhitelistCatalog.forMutation(save, placeId, prop, withItem)
        // Stable first (cached across all interactions of the run), the state and this case after it.
        val stable = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen Adventures und beurteilst EINE " +
                    "Objekt-Interaktion. Antworte NUR mit JSON: " +
                    "{\"text\": \"…\", \"erfolg\": true/false, \"effekte\": [\"…\"]}."
            )
            appendLine("REGELN:")
            appendLine("- text: 1-2 Sätze, was geschieht (auch bei Misserfolg atmosphärisch).")
            appendLine("- text nennt Figuren, Orte und Dinge beim Namen, nie mit ihrer ID.")
            appendLine("- effekte: nur IDs aus der Liste unten (leer erlaubt); fakt:<text> für einen Merksatz ist immer erlaubt.")
            appendLine("Bleib im Rahmen der Story.")
            appendLine()
            append(StateDigest.header(save))
        }
        val dynamic = buildString {
            appendLine(StateDigest.body(save))
            appendLine()
            appendLine("ERLAUBTE EFFEKTE: ${allowed.joinToString(", ")}")
            if (planned != null) {
                appendLine(
                    "- AUSGANG (vom Spiel entschieden): Diese Verwendung gelingt – sie ist ein geplanter Schritt " +
                        "des roten Fadens. erfolg ist true. Erzähle, wie sie gelingt; erfinde keine weiteren Folgen."
                )
            }
            reveals.forEach { element ->
                appendLine(
                    "- DABEI ERFÄHRT DER SPIELER (genau das, ohne mehr zu verraten): „${element.name}“ – " +
                        element.description.take(200)
                )
            }
            if (!engineDecides) {
                append(
                    "- Dies ist kein Schritt des roten Fadens: erzähle frei, aber ohne Fortschritt – nichts öffnet " +
                        "sich, niemand verrät etwas Neues, kein Gegenstand entsteht oder verschwindet."
                )
            }
        }.trimEnd()
        val action = if (withItem != null) {
            "Der Spieler benutzt „${withItem.name}“ (${withItem.id}) mit „${prop.name}“ (${prop.id})."
        } else {
            "Der Spieler benutzt „${prop.name}“ (${prop.id})."
        }
        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, action))
        val raw = LlmClient.chat(
            context, ModelRoles.Role.NARRATOR, LlmClient.Prompt(stable, dynamic), turns,
            maxTokens = 1024, schema = Schemas.mutation(),
        )
        val json = LlmClient.extractJson(raw)

        val text = PlayerText.withoutIds(json.optString("text")).ifBlank { "Nichts geschieht." }.take(300)
        // The engine's outcome stands, whatever the AI says about success.
        val success = engineDecides || json.optBoolean("erfolg", false)
        val reported = mutableListOf<String>()
        json.optJSONArray("effekte")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(reported::add)
        }
        val resolved = WhitelistCatalog.resolve(save, reported, allowed.toSet())
        val observations = listOfNotNull(
            planned?.let { Effect.UseItemOn(withItem!!.id, prop.id) },
            Effect.Contact(prop.id).takeIf { reveals.isNotEmpty() },
        )

        // Manifest successful interactions (cache + fact); a failure is not worth remembering.
        val effects = if (success) {
            save.world.mutationCache[key] = text
            save.world.addFact("Interaktion $key: ${text.take(80)}")
            resolved + observations
        } else {
            resolved.filterNot { it is Effect.AddFact }
        }
        return Result(text, success, effects, cached = false)
    }
}
