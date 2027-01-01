package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotRecipe
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Way

/**
 * Proves a plot solvable before the run begins – as a graph check, without
 * any AI judgement. Returns readable German errors (empty = valid); the
 * synthesis sends them back to the model once, then falls back to
 * [MinimalPlot].
 *
 * Reachability: an element is free (placed anywhere in the world later)
 * unless something gates it – the content of a lock, a stage reward or a
 * recipe output. Knowledge is never free: it needs a hint source, a reward,
 * a lock content or the start. Stage i may use the start, free elements,
 * rewards of the stages before it, hints up to it and whatever locks and
 * recipes open up from there.
 *
 * Consumption: a recipe uses up its inputs unless they are tools. An item
 * that a stage must use up (every way crafts it away) cannot serve a later
 * stage that needs it on every way, nor a lock opener needed after that.
 * Steps stay done once done, so a step repeated from an earlier stage and
 * owning the item never count as such a need.
 */
object PlotValidator {

    const val MIN_STAGES = 3
    const val MAX_STAGES = 5
    const val MAX_WAYS = 3
    const val MAX_SECRETS = 3

    /** What the player can engage in the game: talk to, handle, own. Places teach nothing by themselves. */
    private val HINT_SOURCES = setOf(ElementKind.CHARACTER, ElementKind.OBJECT, ElementKind.ITEM)

    fun validate(plot: Plot): List<String> {
        val errors = mutableListOf<String>()
        checkIntegrity(plot, errors)
        checkSolvability(plot, errors)
        checkConsumption(plot, errors)
        return errors.distinct()
    }

    // ---- Integrity -----------------------------------------------------------

    private fun checkIntegrity(plot: Plot, errors: MutableList<String>) {
        val ids = plot.elements.map { it.id } + plot.locks.map { it.id } +
            plot.recipes.map { it.id } + plot.secrets.map { it.id }
        ids.groupBy { it }.filterValues { it.size > 1 }.keys
            .forEach { errors.add("Die ID $it ist mehrfach vergeben") }

        val named = plot.elements.map { it.id to it.name } + plot.locks.map { it.id to it.name }
        named.filter { it.second.isBlank() }.forEach { errors.add("Element ${it.first} hat keinen Namen") }
        named.filter { it.second.isNotBlank() }.groupBy { PlotNames.normalize(it.second) }
            .filterValues { it.size > 1 }.values
            .forEach { errors.add("Der Name „${it.first().second}“ ist mehrfach vergeben") }

        if (plot.stages.size !in MIN_STAGES..MAX_STAGES) {
            errors.add("Der Plan braucht $MIN_STAGES bis $MAX_STAGES Etappen, erhalten: ${plot.stages.size}")
        }
        plot.stages.forEachIndexed { index, stage ->
            val label = "Etappe ${index + 1}"
            if (stage.title.isBlank() || stage.goal.isBlank()) errors.add("$label braucht einen Titel und ein Ziel")
            if (stage.ways.isEmpty()) errors.add("$label hat keinen Lösungsweg")
            if (stage.ways.size > MAX_WAYS) errors.add("$label hat mehr als $MAX_WAYS Lösungswege")
            stage.ways.flatMap { it.blocks }.forEach { checkBlock(plot, it, label, errors) }
            stage.rewards.forEach { checkReward(plot, it, label, errors) }
            stage.hints.forEach { hint ->
                if (plot.element(hint.knowledgeId)?.kind != ElementKind.KNOWLEDGE) {
                    errors.add("$label: Hinweis nennt ${hint.knowledgeId}, das ist kein Wissen")
                }
                if (plot.element(hint.sourceId)?.kind !in HINT_SOURCES) {
                    errors.add("$label: Hinweisquelle ${hint.sourceId} ist keine Figur, kein Objekt und kein Gegenstand")
                }
            }
        }

        plot.locks.forEach { lock ->
            val label = "Schloss „${lock.name.ifBlank { lock.id }}“"
            if (lock.opener.isEmpty()) errors.add("$label hat keinen Öffner")
            if (lock.content.isEmpty()) errors.add("$label ist leer – es braucht einen Inhalt")
            lock.opener.forEach { checkBlock(plot, it, label, errors) }
            lock.content.forEach { id ->
                val kind = plot.element(id)?.kind
                if (kind != ElementKind.ITEM && kind != ElementKind.KNOWLEDGE && kind != ElementKind.PLACE) {
                    errors.add("$label: Inhalt $id ist kein Gegenstand, Wissen oder Ort")
                }
            }
        }

        plot.recipes.forEach { recipe ->
            val label = "Rezept ${recipe.id}"
            if (recipe.inputs.size != 2 || recipe.inputs[0] == recipe.inputs[1]) {
                errors.add("$label braucht genau zwei verschiedene Zutaten")
            }
            (recipe.inputs + listOfNotNull(recipe.toolId)).forEach { id ->
                if (!isItem(plot, id)) errors.add("$label: Zutat $id ist kein Gegenstand")
            }
            if (recipe.toolId != null && recipe.toolId in recipe.inputs) {
                errors.add("$label: Das Werkzeug darf keine Zutat sein")
            }
            if (!isItem(plot, recipe.outputId)) errors.add("$label: Das Ergebnis ${recipe.outputId} ist kein Gegenstand")
            if (recipe.outputId in recipe.inputs) errors.add("$label: Das Ergebnis darf keine Zutat sein")
        }

        if (plot.secrets.size > MAX_SECRETS) errors.add("Höchstens $MAX_SECRETS Geheimnisse")
        plot.secrets.forEach { secret ->
            if (plot.lock(secret.lockId) == null) errors.add("Geheimnis ${secret.id} nennt kein bekanntes Schloss")
        }

        if (!isItem(plot, plot.finale.goalId)) {
            errors.add("Das Finale nennt keinen Zielgegenstand (${plot.finale.goalId} ist kein Gegenstand)")
        }
        // The goal is one hidden thing in the world: never crafted, never carried from the start.
        if (plot.recipes.any { it.outputId == plot.finale.goalId }) {
            errors.add("Der Zielgegenstand darf kein Rezeptergebnis sein")
        }
        if (plot.finale.goalId in plot.start) errors.add("Der Zielgegenstand darf nicht im Start liegen")
        plot.finale.targetId?.let { target ->
            if (plot.element(target) == null && plot.lock(target) == null) {
                errors.add("Das Finale nennt ein unbekanntes Zielobjekt $target")
            }
        }
        plot.start.filter { plot.element(it) == null }.forEach { errors.add("Start nennt unbekanntes Element $it") }
    }

    private fun checkBlock(plot: Plot, block: Block, where: String, errors: MutableList<String>) {
        when (block) {
            is Block.Own -> if (!isItem(plot, block.itemId)) errors.add("$where: ${block.itemId} ist kein Gegenstand")
            is Block.Use -> {
                if (!isItem(plot, block.itemId)) errors.add("$where: ${block.itemId} ist kein Gegenstand")
                if (plot.element(block.targetId)?.kind != ElementKind.OBJECT && plot.lock(block.targetId) == null) {
                    errors.add("$where: ${block.targetId} ist kein Objekt und kein Schloss zum Benutzen")
                }
            }
            is Block.Learn -> if (plot.element(block.knowledgeId)?.kind != ElementKind.KNOWLEDGE) {
                errors.add("$where: ${block.knowledgeId} ist kein Wissen")
            }
            is Block.Craft -> if (plot.recipe(block.recipeId) == null) {
                errors.add("$where: Rezept ${block.recipeId} gibt es nicht")
            }
        }
    }

    private fun checkReward(plot: Plot, reward: Reward, where: String, errors: MutableList<String>) {
        val ok = when (reward) {
            is Reward.OpenLock -> plot.lock(reward.targetId) != null
            is Reward.GiveItem -> isItem(plot, reward.targetId)
            is Reward.RevealPlace -> plot.element(reward.targetId)?.kind == ElementKind.PLACE
            is Reward.TeachKnowledge -> plot.element(reward.targetId)?.kind == ElementKind.KNOWLEDGE
        }
        if (!ok) errors.add("$where: Belohnung ${reward.key} passt zu keinem Element")
    }

    private fun isItem(plot: Plot, id: String): Boolean = plot.element(id)?.kind == ElementKind.ITEM

    // ---- Solvability ---------------------------------------------------------

    private fun checkSolvability(plot: Plot, errors: MutableList<String>) {
        plot.stages.forEachIndexed { index, stage ->
            if (stage.ways.isEmpty()) return@forEachIndexed
            val reachable = reachable(plot, rewardsBefore = index, hintsUpTo = index)
            if (stage.ways.none { way -> way.blocks.all { satisfiable(plot, it, reachable) } }) {
                val missing = stage.ways.first().blocks.flatMap { missingFor(plot, it, reachable) }.distinct()
                errors.add(
                    "Etappe ${index + 1} („${stage.title}“) ist nicht lösbar: kein Weg ist aus Start, freien " +
                        "Elementen und früheren Belohnungen erreichbar" +
                        (if (missing.isEmpty()) "" else " (unerreichbar: ${missing.joinToString(", ") { "„${plot.label(it)}“" }})")
                )
            }
        }
        val all = reachable(plot, rewardsBefore = plot.stages.size, hintsUpTo = plot.stages.size)
        plot.locks.filter { it.opener.isNotEmpty() }.forEach { lock ->
            if (!lock.opener.all { satisfiable(plot, it, all) }) {
                val missing = lock.opener.flatMap { missingFor(plot, it, all) }.distinct()
                errors.add(
                    "Schloss „${lock.name.ifBlank { lock.id }}“ lässt sich nie öffnen" +
                        (if (missing.isEmpty()) "" else " (unerreichbar: ${missing.joinToString(", ") { "„${plot.label(it)}“" }})")
                )
            }
        }
        if (isItem(plot, plot.finale.goalId) && plot.finale.goalId !in all) {
            errors.add("Der Zielgegenstand „${plot.label(plot.finale.goalId)}“ ist nie erreichbar")
        }
    }

    /**
     * Everything the player can reach with the rewards of the first
     * [rewardsBefore] stages and the hints of stages 0..[hintsUpTo]. Lock ids
     * count as reachable (a lock is visible, only its content is gated).
     */
    fun reachable(plot: Plot, rewardsBefore: Int, hintsUpTo: Int): Set<String> {
        val gated = buildSet {
            plot.locks.forEach { addAll(it.content) }
            plot.stages.forEach { stage -> stage.rewards.filter { it !is Reward.OpenLock }.forEach { add(it.targetId) } }
            plot.recipes.forEach { add(it.outputId) }
        }
        val reached = mutableSetOf<String>()
        plot.elements.filter { it.kind != ElementKind.KNOWLEDGE && it.id !in gated }.forEach { reached.add(it.id) }
        reached.addAll(plot.start)
        plot.locks.forEach { reached.add(it.id) }

        val openedByReward = mutableSetOf<String>()
        plot.stages.take(rewardsBefore).forEach { stage ->
            stage.rewards.forEach { reward ->
                if (reward is Reward.OpenLock) openedByReward.add(reward.targetId) else reached.add(reward.targetId)
            }
        }
        val hints = plot.stages.take(hintsUpTo + 1).flatMap { it.hints }

        var changed = true
        while (changed) {
            changed = false
            hints.forEach { hint ->
                if (hint.sourceId in reached && reached.add(hint.knowledgeId)) changed = true
            }
            plot.recipes.forEach { recipe ->
                val inputs = recipe.inputs + listOfNotNull(recipe.toolId)
                if (recipe.outputId !in reached && inputs.all { it in reached }) {
                    reached.add(recipe.outputId)
                    changed = true
                }
            }
            plot.locks.forEach { lock ->
                val open = lock.id in openedByReward ||
                    (lock.opener.isNotEmpty() && lock.opener.all { satisfiable(plot, it, reached) })
                if (open && lock.content.any { reached.add(it) }) changed = true
            }
        }
        return reached
    }

    // ---- Consumption ----------------------------------------------------------

    private fun checkConsumption(plot: Plot, errors: MutableList<String>) {
        fun usedUp(recipe: PlotRecipe) = recipe.inputs.filter { plot.element(it)?.role != ItemRole.TOOL }
        fun crafts(way: Way) = way.blocks.filterIsInstance<Block.Craft>().mapNotNull { plot.recipe(it.recipeId) }

        // Where an item is used up for sure, and the blocks done for sure before each stage.
        val usedUpAt = linkedMapOf<String, Int>()
        val doneBefore = mutableListOf<Set<String>>()
        var done = emptySet<String>()
        plot.stages.forEachIndexed { index, stage ->
            doneBefore.add(done)
            if (stage.ways.isEmpty()) return@forEachIndexed
            stage.ways.forEach { way ->
                crafts(way).flatMap(::usedUp).groupBy { it }.filterValues { it.size > 1 }.keys.forEach { id ->
                    errors.add("Etappe ${index + 1}: „${plot.label(id)}“ kann nur einmal verbraucht werden")
                }
            }
            stage.ways.map { way -> crafts(way).flatMap(::usedUp).toSet() }.reduce { a, b -> a intersect b }
                .forEach { usedUpAt.putIfAbsent(it, index) }
            done = done + stage.ways.map { way -> way.blocks.map { it.key }.toSet() }.reduce { a, b -> a intersect b }
        }

        fun needs(block: Block, item: String, doneKeys: Set<String>): Boolean {
            if (block.key in doneKeys) return false
            return when (block) {
                is Block.Use -> block.itemId == item
                is Block.Craft -> plot.recipe(block.recipeId)?.let { item in it.inputs || it.toolId == item } == true
                else -> false
            }
        }

        plot.stages.forEachIndexed { index, stage ->
            if (stage.ways.isEmpty()) return@forEachIndexed
            usedUpAt.filterValues { it < index }.forEach { (item, at) ->
                if (stage.ways.all { way -> way.blocks.any { needs(it, item, doneBefore[index]) } }) {
                    errors.add(
                        "„${plot.label(item)}“ wird in Etappe ${at + 1} verbraucht, Etappe ${index + 1} braucht es danach noch"
                    )
                }
            }
        }

        plot.locks.forEach { lock ->
            if (plot.stages.any { stage -> stage.rewards.any { it is Reward.OpenLock && it.targetId == lock.id } }) return@forEach
            val first = plot.stages.indexOfFirst { stage ->
                stage.ways.any { way -> way.blocks.any { block -> refsOf(plot, block).any { it == lock.id || it in lock.content } } }
            }
            if (first < 0) return@forEach
            usedUpAt.filterValues { it < first }.forEach { (item, at) ->
                if (lock.opener.any { needs(it, item, doneBefore[first]) }) {
                    errors.add("Schloss „${lock.name.ifBlank { lock.id }}“ braucht „${plot.label(item)}“, das in Etappe ${at + 1} verbraucht wird")
                }
            }
        }
    }

    /** The plan ids a block refers to; crafting refers to the recipe's inputs, tool and result. */
    private fun refsOf(plot: Plot, block: Block): List<String> = when (block) {
        is Block.Craft -> plot.recipe(block.recipeId)?.let { it.inputs + listOfNotNull(it.toolId, it.outputId) }.orEmpty()
        else -> block.refs()
    }

    private fun satisfiable(plot: Plot, block: Block, reached: Set<String>): Boolean = missingFor(plot, block, reached).isEmpty()

    /** The plan ids [block] needs that are not in [reached]. */
    private fun missingFor(plot: Plot, block: Block, reached: Set<String>): List<String> = when (block) {
        is Block.Craft -> {
            val recipe = plot.recipe(block.recipeId)
            if (recipe == null) listOf(block.recipeId)
            else (recipe.inputs + listOfNotNull(recipe.toolId)).filter { it !in reached }
        }
        else -> block.refs().filter { it !in reached }
    }
}
