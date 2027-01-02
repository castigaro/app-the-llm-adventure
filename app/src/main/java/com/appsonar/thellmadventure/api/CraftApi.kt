package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.R
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.game.StateDigest
import com.appsonar.thellmadventure.gen.PlayerText
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.PlotRecipe
import com.appsonar.thellmadventure.world.Recipe

/**
 * The workbench: exactly two items. Only planned recipes succeed, and the
 * engine makes them without an AI call – the planned result appears, the
 * inputs are used up except tools, the recipe's step counts for the plot.
 * Any other pair creates and consumes nothing; the AI gives a one-sentence
 * reason once, which is cached for that pair.
 */
object CraftApi {

    class Result(
        val success: Boolean,
        val text: String,
        /** The crafted item (only on success), already in the inventory. */
        val newItem: Item?,
    )

    fun craft(context: Context, save: GameSave, inputIds: List<String>): Result {
        val world = save.world
        val inputs = inputIds.mapNotNull { world.items[it] }.filter { it.holder == Item.HOLDER_INVENTORY }.distinctBy { it.id }
        if (inputs.size != 2) return Result(false, context.getString(R.string.craft_need_two), null)

        PlotEngine.plannedRecipe(save, inputs[0].id, inputs[1].id)?.let { recipe ->
            return makePlanned(context, save, recipe, inputs)
        }

        // Known pair: the reason given once stays the answer (results of older versions do not count).
        val key = Recipe.key(inputs.map { it.id })
        world.recipes.firstOrNull { it.outputItemId == null && Recipe.key(it.inputs) == key }?.let { known ->
            return Result(false, known.text.ifBlank { context.getString(R.string.craft_impossible) }, null)
        }

        val stable = buildString {
            appendLine(
                "Du bist der Erzähler eines deutschsprachigen Adventures. Der Spieler versucht an der Werkbank, " +
                    "zwei Gegenstände zu verbinden, doch das ergibt nichts. Antworte NUR mit JSON: {\"text\": \"…\"}."
            )
            appendLine("REGELN:")
            appendLine("- text: EIN kurzer, stimmiger Satz, warum diese beiden Dinge nicht zusammenpassen.")
            appendLine("- Kein neuer Gegenstand, keine Wirkung, kein Hinweis auf die Lösung eines Rätsels.")
            appendLine("- Nenne Dinge beim Namen, nie mit ihrer ID.")
            appendLine()
            append(StateDigest.header(save))
        }
        val turns = listOf(
            LlmClient.Turn(LlmClient.Turn.ROLE_USER, "Der Spieler verbindet: ${inputs.joinToString(" und ") { "„${it.name}“" }}."),
        )
        val raw = LlmClient.chat(
            context, ModelRoles.Role.NARRATOR, LlmClient.Prompt(stable, StateDigest.body(save)), turns,
            maxTokens = 512, schema = Schemas.craftRefusal(),
        )
        val text = PlayerText.withoutIds(LlmClient.extractJson(raw).optString("text")).take(200)
            .ifBlank { context.getString(R.string.craft_impossible) }
        // Cached as a recipe without result – from now on without an API call.
        world.recipes.add(Recipe(world.nextId("c"), inputs.map { it.id }.sorted(), null, text))
        return Result(false, text, null)
    }

    /**
     * A planned recipe: the needed tool must be carried; inputs that are
     * tools stay, the others are used up; the result is the bound item if
     * it already waits hidden, otherwise a new one after the plan.
     */
    private fun makePlanned(context: Context, save: GameSave, recipe: PlotRecipe, inputs: List<Item>): Result {
        val world = save.world
        val plot = world.plot!!
        val output = plot.element(recipe.outputId) ?: return Result(false, context.getString(R.string.craft_impossible), null)
        if (recipe.toolId != null && !PlotEngine.carries(save, recipe.toolId)) {
            return Result(false, context.getString(R.string.craft_missing_tool), null)
        }
        inputs.filter { PlotEngine.roleOf(save, it.id) != ItemRole.TOOL }.forEach { it.holder = Item.HOLDER_CONSUMED }
        val waiting = plot.bindings[output.id]?.let { world.items[it] }?.takeIf { it.holder == Item.HOLDER_HIDDEN }
        val result = waiting ?: Item(
            id = world.nextId("i"),
            name = output.name.take(40),
            description = output.description.take(160),
            icon = IconSpec.derived(output.name),
        ).also {
            world.addItem(it)
            if (output.id !in plot.bindings) plot.bindings[output.id] = it.id
        }
        result.holder = Item.HOLDER_INVENTORY
        val text = context.getString(R.string.craft_planned, inputs[0].name, inputs[1].name, result.name)
        world.recipes.add(Recipe(world.nextId("c"), inputs.map { it.id }.sorted(), result.id, text))
        world.addFact("${result.id} gefertigt aus ${inputs.joinToString("+") { it.id }} nach dem roten Faden")
        PlotEngine.observe(save, PlotEngine.Observation.Crafted(result.id))
        return Result(true, text, result)
    }
}
