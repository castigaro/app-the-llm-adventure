package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.game.PlotPlacer
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.gen.PlayerText
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Recipe
import org.json.JSONObject

/**
 * Crafting referee: 2–3 items → 1 new one. The AI judges a combination
 * ONCE; the result (new item or "impossible") is cached as a recipe fact
 * and stays fixed from then on – a cache hit runs without any API call.
 * The ingredients are consumed only on success.
 */
object CraftApi {

    class Result(
        val success: Boolean,
        val text: String,
        /** The crafted item (only on success), already in the inventory. */
        val newItem: Item?,
    )

    /**
     * Combines the items with the [inputIds] (2–3, from the inventory).
     * A cache hit returns immediately; otherwise one AI call. On success the
     * ingredients are consumed and the new item is put into the inventory.
     */
    fun craft(context: Context, save: GameSave, inputIds: List<String>): Result {
        val world = save.world
        val inputs = inputIds.mapNotNull { world.items[it] }
            .filter { it.holder == Item.HOLDER_INVENTORY }
        if (inputs.size < 2) {
            return Result(false, "Dafür brauchst du mindestens zwei Gegenstände.", null)
        }

        // Cache hit?
        world.recipeFor(inputs.map { it.id })?.let { recipe ->
            return replay(save, recipe, inputs)
        }

        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen Adventures und beurteilst, ob sich " +
                    "Gegenstände sinnvoll VERBINDEN lassen. Antworte NUR mit JSON: " +
                    "{\"ergebnis\": \"neu\"|\"unmoeglich\", \"text\": \"…\", \"item\": {…}}. " +
                    "Das Feld item nur bei ergebnis=neu."
            )
            appendLine(com.appsonar.thellmadventure.game.StateDigest.build(save))
            appendLine()
            appendLine("REGELN:")
            appendLine("- Nur verbinden, was in DIESER Welt plausibel ein neues, nützliches Ding ergibt.")
            appendLine("- item: der neue Gegenstand (name, beschreibung, icon aus dem Katalog).")
            appendLine("- text nennt Dinge beim Namen, nie mit ihrer ID.")
            append("- Im Zweifel ergebnis=unmoeglich mit einem kurzen, atmosphärischen text.")
        }
        val ingredients = inputs.joinToString(", ") { "${it.name} (${it.id})" }
        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, "Der Spieler verbindet: $ingredients."))
        val raw = LlmClient.chat(context, system, turns, maxTokens = 1024, schema = Schemas.craft())
        val json = LlmClient.extractJson(raw)

        val success = json.optString("ergebnis").equals("neu", ignoreCase = true)
        val text = PlayerText.withoutIds(json.optString("text")).ifBlank {
            if (success) "Die Teile fügen sich zusammen." else "Das passt nicht zusammen."
        }.take(200)

        if (!success) {
            // Cache "impossible" as a recipe – from now on without an API call. No fact:
            // the digest lists the recipe anyway, and failures are not worth remembering.
            world.recipes.add(Recipe(world.nextId("c"), inputs.map { it.id }.sorted(), null, text))
            return Result(false, text, null)
        }

        val created = json.optJSONObject("item")?.let { ContentValidator.buildItem(it, world) }
            ?: return Result(false, "Das passt nicht zusammen.", null)
        // The goal and the other plot items come from the plot, never from the workbench.
        if (PlotPlacer.reservedForCrafting(save, created.name)) {
            world.recipes.add(Recipe(world.nextId("c"), inputs.map { it.id }.sorted(), null, NO_MATCH))
            return Result(false, NO_MATCH, null)
        }
        world.addItem(created)
        world.recipes.add(Recipe(world.nextId("c"), inputs.map { it.id }.sorted(), created.id, text))

        applyCraft(save, inputs, created)
        return Result(true, text, created)
    }

    /** Repeated known combination: no API call. */
    private fun replay(save: GameSave, recipe: Recipe, inputs: List<Item>): Result {
        if (recipe.outputItemId == null) {
            return Result(false, recipe.text.ifBlank { "Das passt nicht zusammen." }, null)
        }
        // Create a fresh result item for a known recipe.
        val template = save.world.items[recipe.outputItemId]
            ?: return Result(false, "Das passt nicht zusammen.", null)
        val created = Item(
            id = save.world.nextId("i"),
            name = template.name,
            description = template.description,
            icon = template.icon,
        )
        save.world.addItem(created)
        applyCraft(save, inputs, created)
        return Result(true, recipe.text.ifBlank { "Vertraute Teile, vertrautes Ergebnis." }, created)
    }

    /** Consume the ingredients, put the result into the inventory, write a fact, tell the plot. */
    private fun applyCraft(save: GameSave, inputs: List<Item>, result: Item) {
        inputs.forEach { it.holder = Item.HOLDER_CONSUMED }
        result.holder = Item.HOLDER_INVENTORY
        save.world.addFact("${result.id} gecraftet aus ${inputs.joinToString("+") { it.id }}")
        PlotEngine.observe(save, PlotEngine.Observation.Crafted(result.id))
    }

    private const val NO_MATCH = "Das passt nicht zusammen."
}
