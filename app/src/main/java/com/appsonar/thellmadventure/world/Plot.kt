package com.appsonar.thellmadventure.world

import com.appsonar.thellmadventure.data.enumOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * The plot of a run ("roter Faden"): woven once at the start by the story
 * synthesis and fixed from then on. The game leads it, not the model – the
 * `PlotEngine` advances stages after effects, the `PlotValidator` proves it
 * solvable before the run begins.
 *
 * Plan elements are abstract roles with stable plan ids ("G1" a key, "F1" a
 * knowledge holder, "L1" a locked building), not yet concrete world ids.
 * [bindings] maps a plan id to the world id that realises it (item, figure,
 * prop, building, room or parcel); the place builders fill it, the engine
 * falls back to matching names while an element is unbound.
 *
 * Plan ids are upper case so they never collide with world ids (i1, g1, …).
 */

/** What a plan element stands for in the world. */
enum class ElementKind { ITEM, CHARACTER, KNOWLEDGE, PLACE, OBJECT }

/** The purpose of an item element in the plot. */
enum class ItemRole { GOAL, KEY, TOOL, INGREDIENT, JUNK }

/** What a lock closes. */
enum class LockKind { BUILDING, DOOR, CONTAINER }

/** One role of the plot; [role] is set for items only. */
class PlotElement(
    val id: String,
    val kind: ElementKind,
    var name: String,
    var description: String = "",
    val role: ItemRole? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind.name)
        put("name", name)
        put("description", description)
        put("role", role?.name ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject): PlotElement? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            val kind = enumOrNull<ElementKind>(json.optString("kind")) ?: return null
            return PlotElement(
                id = id,
                kind = kind,
                name = json.optString("name", id),
                description = json.optString("description"),
                role = enumOrNull<ItemRole>(json.optString("role")),
            )
        }
    }
}

/**
 * A building block of a way or a lock opener. [key] is its stable text form,
 * used in the save and as the fulfilment key of the progress.
 */
sealed class Block {
    abstract val key: String

    /** Plan ids this block refers to. */
    abstract fun refs(): List<String>

    /** The player owns item [itemId]. */
    data class Own(val itemId: String) : Block() {
        override val key get() = "own:$itemId"
        override fun refs() = listOf(itemId)
    }

    /** The player uses item [itemId] on [targetId], an object or a lock. */
    data class Use(val itemId: String, val targetId: String) : Block() {
        override val key get() = "use:$itemId@$targetId"
        override fun refs() = listOf(itemId, targetId)
    }

    /** The player learns knowledge [knowledgeId]. */
    data class Learn(val knowledgeId: String) : Block() {
        override val key get() = "learn:$knowledgeId"
        override fun refs() = listOf(knowledgeId)
    }

    /** The player crafts recipe [recipeId]. */
    data class Craft(val recipeId: String) : Block() {
        override val key get() = "craft:$recipeId"
        override fun refs() = listOf(recipeId)
    }

    companion object {
        fun parse(key: String): Block? {
            val verb = key.substringBefore(':', "")
            val body = key.substringAfter(':', "").trim()
            if (body.isEmpty()) return null
            return when (verb) {
                "own" -> Own(body)
                "use" -> {
                    val item = body.substringBefore('@', "").trim()
                    val target = body.substringAfter('@', "").trim()
                    if (item.isEmpty() || target.isEmpty()) null else Use(item, target)
                }
                "learn" -> Learn(body)
                "craft" -> Craft(body)
                else -> null
            }
        }
    }
}

/** One alternative solution of a stage: all blocks are needed. */
class Way(val blocks: List<Block>)

/** What completing a stage grants. */
sealed class Reward {
    abstract val key: String
    abstract val targetId: String

    data class OpenLock(override val targetId: String) : Reward() {
        override val key get() = "open:$targetId"
    }

    data class GiveItem(override val targetId: String) : Reward() {
        override val key get() = "give:$targetId"
    }

    data class RevealPlace(override val targetId: String) : Reward() {
        override val key get() = "reveal:$targetId"
    }

    data class TeachKnowledge(override val targetId: String) : Reward() {
        override val key get() = "teach:$targetId"
    }

    companion object {
        fun parse(key: String): Reward? {
            val body = key.substringAfter(':', "").trim()
            if (body.isEmpty()) return null
            return when (key.substringBefore(':', "")) {
                "open" -> OpenLock(body)
                "give" -> GiveItem(body)
                "reveal" -> RevealPlace(body)
                "teach" -> TeachKnowledge(body)
                else -> null
            }
        }
    }
}

/** Source [sourceId] (figure, object, item or place) reveals knowledge [knowledgeId]. */
class Hint(val knowledgeId: String, val sourceId: String) {
    fun toJson(): JSONObject = JSONObject().put("knowledge", knowledgeId).put("source", sourceId)

    companion object {
        fun fromJson(json: JSONObject): Hint? {
            val knowledge = json.optString("knowledge").takeIf { it.isNotBlank() } ?: return null
            val source = json.optString("source").takeIf { it.isNotBlank() } ?: return null
            return Hint(knowledge, source)
        }
    }
}

/** One step of the plot; its [hints] become available from this stage on. */
class Stage(
    val id: String,
    val title: String,
    val goal: String,
    val ways: List<Way>,
    val rewards: List<Reward>,
    val hints: List<Hint>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("goal", goal)
        put("ways", JSONArray().also { arr ->
            ways.forEach { way -> arr.put(JSONArray().also { b -> way.blocks.forEach { b.put(it.key) } }) }
        })
        put("rewards", JSONArray().also { arr -> rewards.forEach { arr.put(it.key) } })
        put("hints", JSONArray().also { arr -> hints.forEach { arr.put(it.toJson()) } })
    }

    companion object {
        fun fromJson(json: JSONObject): Stage? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            val ways = mutableListOf<Way>()
            json.optJSONArray("ways")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val blocks = arr.optJSONArray(i)?.let { b ->
                        (0 until b.length()).mapNotNull { Block.parse(b.optString(it)) }
                    }.orEmpty()
                    if (blocks.isNotEmpty()) ways.add(Way(blocks))
                }
            }
            return Stage(
                id = id,
                title = json.optString("title"),
                goal = json.optString("goal"),
                ways = ways,
                rewards = strings(json.optJSONArray("rewards")).mapNotNull(Reward::parse),
                hints = objects(json.optJSONArray("hints")).mapNotNull(Hint::fromJson),
            )
        }
    }
}

/**
 * A lock on a building, door or container. [opener] blocks are all needed;
 * [content] (items, knowledge, places) is what lies behind it – never empty.
 */
class Lock(
    val id: String,
    val kind: LockKind,
    val name: String,
    val opener: List<Block>,
    val content: List<String>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind.name)
        put("name", name)
        put("opener", JSONArray().also { arr -> opener.forEach { arr.put(it.key) } })
        put("content", JSONArray().also { arr -> content.forEach { arr.put(it) } })
    }

    companion object {
        fun fromJson(json: JSONObject): Lock? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            return Lock(
                id = id,
                kind = enumOrNull<LockKind>(json.optString("kind")) ?: LockKind.CONTAINER,
                name = json.optString("name", id),
                opener = strings(json.optJSONArray("opener")).mapNotNull(Block::parse),
                content = strings(json.optJSONArray("content")),
            )
        }
    }
}

/** A planned recipe: two distinct inputs become [outputId]; [toolId] is needed but stays. */
class PlotRecipe(
    val id: String,
    val inputs: List<String>,
    val toolId: String?,
    val outputId: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("inputs", JSONArray().also { arr -> inputs.forEach { arr.put(it) } })
        put("tool", toolId ?: JSONObject.NULL)
        put("output", outputId)
    }

    companion object {
        fun fromJson(json: JSONObject): PlotRecipe? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            return PlotRecipe(
                id = id,
                inputs = strings(json.optJSONArray("inputs")),
                toolId = json.optString("tool").takeIf { it.isNotBlank() && it != "null" },
                outputId = json.optString("output"),
            )
        }
    }
}

/** An optional side puzzle; its reward is the content of its own lock [lockId]. */
class Secret(val id: String, val title: String, val lockId: String) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("lock", lockId)

    companion object {
        fun fromJson(json: JSONObject): Secret? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            return Secret(id, json.optString("title"), json.optString("lock"))
        }
    }
}

/** The end of the plot: goal item [goalId], the last [action], optionally used on [targetId]. */
class Finale(val goalId: String, val action: String, val targetId: String? = null) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("goal", goalId)
        put("action", action)
        put("target", targetId ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject?): Finale? {
            val goal = json?.optString("goal")?.takeIf { it.isNotBlank() } ?: return null
            return Finale(
                goalId = goal,
                action = json.optString("action"),
                targetId = json.optString("target").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

/**
 * Where the player stands in the plot. [stageIndex] == stage count means all
 * stages are done and the finale is open. [fulfilled] holds block keys,
 * [granted] the element ids the engine already handed out, [sources] who or
 * what taught each learned knowledge (player-readable, for the diary),
 * [talks] how often the player spoke with a figure that had something to
 * reveal without revealing it.
 */
class PlotProgress(
    var stageIndex: Int = 0,
    val completed: MutableList<String> = mutableListOf(),
    val fulfilled: MutableSet<String> = linkedSetOf(),
    val learned: MutableSet<String> = linkedSetOf(),
    val opened: MutableSet<String> = linkedSetOf(),
    val revealed: MutableSet<String> = linkedSetOf(),
    val granted: MutableSet<String> = linkedSetOf(),
    val sources: MutableMap<String, String> = linkedMapOf(),
    val talks: MutableMap<String, Int> = linkedMapOf(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("stage", stageIndex)
        put("completed", JSONArray(completed))
        put("fulfilled", JSONArray(fulfilled.toList()))
        put("learned", JSONArray(learned.toList()))
        put("opened", JSONArray(opened.toList()))
        put("revealed", JSONArray(revealed.toList()))
        put("granted", JSONArray(granted.toList()))
        put("sources", JSONObject().also { obj -> sources.forEach { (k, v) -> obj.put(k, v) } })
        put("talks", JSONObject().also { obj -> talks.forEach { (k, v) -> obj.put(k, v) } })
    }

    companion object {
        fun fromJson(json: JSONObject?): PlotProgress {
            if (json == null) return PlotProgress()
            return PlotProgress(
                stageIndex = json.optInt("stage", 0).coerceAtLeast(0),
                completed = strings(json.optJSONArray("completed")).toMutableList(),
                fulfilled = strings(json.optJSONArray("fulfilled")).toCollection(linkedSetOf()),
                learned = strings(json.optJSONArray("learned")).toCollection(linkedSetOf()),
                opened = strings(json.optJSONArray("opened")).toCollection(linkedSetOf()),
                revealed = strings(json.optJSONArray("revealed")).toCollection(linkedSetOf()),
                granted = strings(json.optJSONArray("granted")).toCollection(linkedSetOf()),
                sources = linkedMapOf<String, String>().also { map ->
                    json.optJSONObject("sources")?.let { obj -> obj.keys().forEach { map[it] = obj.optString(it) } }
                },
                talks = linkedMapOf<String, Int>().also { map ->
                    json.optJSONObject("talks")?.let { obj -> obj.keys().forEach { map[it] = obj.optInt(it, 0) } }
                },
            )
        }
    }
}

/** Where a stage reward comes from in the story: who handed it over or where it was found. */
sealed class RewardSource {
    /** A figure of the world, [npcId] for its dialogue history. */
    class Figure(val npcId: String, val name: String) : RewardSource()

    /** An object, lock or place the player used or handled. */
    class Thing(val name: String) : RewardSource()

    /** Anything else (crafting, picking up): the stage itself. */
    class Stage(val title: String) : RewardSource()
}

/** What the engine tells the player about the plot; never saved. [source] is set for stage rewards. */
sealed class PlotNotice {
    class StageCompleted(val title: String) : PlotNotice()
    class ItemGranted(val itemId: String, val source: RewardSource? = null) : PlotNotice()
    class KnowledgeLearned(val name: String, val source: RewardSource? = null) : PlotNotice()
    class PlaceRevealed(val name: String, val source: RewardSource) : PlotNotice()
    class LockOpened(val name: String) : PlotNotice()
}

/** The complete plot of a run plus its progress and bindings. */
class Plot(
    val elements: List<PlotElement>,
    val locks: List<Lock>,
    val recipes: List<PlotRecipe>,
    val stages: List<Stage>,
    val secrets: List<Secret>,
    val finale: Finale,
    /** Elements the player has or knows from the start. */
    val start: List<String>,
    val progress: PlotProgress = PlotProgress(),
    val bindings: MutableMap<String, String> = linkedMapOf(),
) {
    /** Messages for the player since the last drain; not saved. */
    val notices = mutableListOf<PlotNotice>()

    fun element(id: String): PlotElement? = elements.firstOrNull { it.id == id }

    fun lock(id: String): Lock? = locks.firstOrNull { it.id == id }

    fun recipe(id: String): PlotRecipe? = recipes.firstOrNull { it.id == id }

    /** Display name of an element or lock, the id itself if unknown. */
    fun label(id: String): String = element(id)?.name ?: lock(id)?.name ?: id

    /** The stage the player works on; null once all stages are done. */
    fun currentStage(): Stage? = stages.getOrNull(progress.stageIndex)

    val allStagesDone: Boolean get() = progress.stageIndex >= stages.size

    fun toJson(): JSONObject = JSONObject().apply {
        put("elements", JSONArray().also { arr -> elements.forEach { arr.put(it.toJson()) } })
        put("locks", JSONArray().also { arr -> locks.forEach { arr.put(it.toJson()) } })
        put("recipes", JSONArray().also { arr -> recipes.forEach { arr.put(it.toJson()) } })
        put("stages", JSONArray().also { arr -> stages.forEach { arr.put(it.toJson()) } })
        put("secrets", JSONArray().also { arr -> secrets.forEach { arr.put(it.toJson()) } })
        put("finale", finale.toJson())
        put("start", JSONArray(start))
        put("progress", progress.toJson())
        put("bindings", JSONObject().also { obj -> bindings.forEach { (k, v) -> obj.put(k, v) } })
    }

    companion object {
        /** Tolerant: unreadable parts are dropped; null without a finale. */
        fun fromJson(json: JSONObject?): Plot? {
            if (json == null) return null
            val finale = Finale.fromJson(json.optJSONObject("finale")) ?: return null
            val bindings = linkedMapOf<String, String>()
            json.optJSONObject("bindings")?.let { obj ->
                obj.keys().forEach { key -> obj.optString(key).takeIf { it.isNotBlank() }?.let { bindings[key] = it } }
            }
            return Plot(
                elements = objects(json.optJSONArray("elements")).mapNotNull(PlotElement::fromJson),
                locks = objects(json.optJSONArray("locks")).mapNotNull(Lock::fromJson),
                recipes = objects(json.optJSONArray("recipes")).mapNotNull(PlotRecipe::fromJson),
                stages = objects(json.optJSONArray("stages")).mapNotNull(Stage::fromJson),
                secrets = objects(json.optJSONArray("secrets")).mapNotNull(Secret::fromJson),
                finale = finale,
                start = strings(json.optJSONArray("start")),
                progress = PlotProgress.fromJson(json.optJSONObject("progress")),
                bindings = bindings,
            )
        }
    }
}

private fun strings(arr: JSONArray?): List<String> =
    if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }

private fun objects(arr: JSONArray?): List<JSONObject> =
    if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
