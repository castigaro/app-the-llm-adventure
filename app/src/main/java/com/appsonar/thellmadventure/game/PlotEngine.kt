package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Finale
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotNotice
import com.appsonar.thellmadventure.world.PlotRecipe
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.RewardSource
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.WorldState

/**
 * Leads the plot – the game, not the model, decides when a stage is done.
 * Pure logic without Android: [GameEngine.apply] calls [observe] after every
 * effect, crafting calls it with the new item. Each call records fulfilled
 * blocks, opens locks whose opener is complete, completes the current stage
 * when one of its ways is complete, hands out its rewards and moves on –
 * repeatedly, since one step can fulfil the next.
 *
 * Blocks are fulfilled once and stay fulfilled, also ahead of their stage.
 * A block matches a world thing by its binding; while an element is unbound
 * its name is compared (see [PlotNames]) and a match binds it.
 *
 * Knowledge comes only from sources whose hint stage has been reached: a
 * figure reveals it in dialogue through the `wissen:<id>` effect
 * ([Observation.Learned]), an object when the player handles it, an item
 * when the player owns it. Who or what taught it is kept for the diary.
 */
object PlotEngine {

    /** Something the player did that a block or a hint may refer to. */
    sealed class Observation {
        /** Item [itemId] was used on prop [targetId] with success. */
        class Used(val itemId: String, val targetId: String) : Observation()

        /** Item [itemId] was just crafted. */
        class Crafted(val itemId: String) : Observation()

        /** The player engaged figure or prop [entityId]. */
        class Met(val entityId: String) : Observation()

        /** The player learned plan knowledge [knowledgeId] from [source] (a name for the diary), npc [sourceId] if a figure. */
        class Learned(val knowledgeId: String, val source: String = "", val sourceId: String? = null) : Observation()
    }

    /** A way of the current stage with the fulfilment of each block. */
    class WayState(val blocks: List<Pair<Block, Boolean>>)

    /** What the digest and a diary need – never more than the current stage. */
    class View(
        /** 1-based; stage count + 1 while the finale is open. */
        val stageNumber: Int,
        val stageCount: Int,
        /** null once all stages are done. */
        val stage: Stage?,
        val ways: List<WayState>,
        /** Hints reached so far whose knowledge is still unknown. */
        val openHints: List<Hint>,
        val learned: List<PlotElement>,
        val completed: List<Stage>,
        val finale: Finale,
    )

    private const val MAX_ROUNDS = 16

    fun observe(save: GameSave, observation: Observation? = null) {
        val plot = save.world.plot ?: return
        val world = save.world
        when (observation) {
            is Observation.Used -> {
                plot.allBlocks().filterIsInstance<Block.Use>().forEach { block ->
                    if (matchesItem(world, plot, block.itemId, observation.itemId) &&
                        matchesTarget(world, plot, block.targetId, observation.targetId)
                    ) {
                        plot.progress.fulfilled.add(block.key)
                    }
                }
                contact(save, plot, observation.targetId)
            }
            is Observation.Crafted -> {
                plot.allBlocks().filterIsInstance<Block.Craft>().forEach { block ->
                    val output = plot.recipe(block.recipeId)?.outputId ?: return@forEach
                    if (matchesItem(world, plot, output, observation.itemId)) plot.progress.fulfilled.add(block.key)
                }
            }
            is Observation.Met -> contact(save, plot, observation.entityId)
            is Observation.Learned -> learn(save, plot, observation.knowledgeId, observation.source)
            null -> Unit
        }
        settle(save, plot, originOf(world, observation))
    }

    /** Who or what the player dealt with: the source of a reward this step earns. */
    private fun originOf(world: WorldState, observation: Observation?): RewardSource? = when (observation) {
        is Observation.Used -> worldName(world, observation.targetId)?.let { RewardSource.Thing(it) }
        is Observation.Met -> world.npcs[observation.entityId]?.let { RewardSource.Figure(it.id, it.name) }
            ?: worldName(world, observation.entityId)?.let { RewardSource.Thing(it) }
        is Observation.Learned -> observation.sourceId?.let { id -> world.npcs[id]?.let { RewardSource.Figure(id, it.name) } }
            ?: observation.source.takeIf { it.isNotBlank() }?.let { RewardSource.Thing(it) }
        is Observation.Crafted, null -> null
    }

    /** What using an item on a locked world thing did. */
    enum class LockUse { NOT_A_LOCK, OPENED, STAYS_SHUT }

    /** The plot lock bound to world thing [worldId] (prop, building or door key). */
    fun lockAt(save: GameSave, worldId: String): Lock? {
        val plot = save.world.plot ?: return null
        return plot.locks.firstOrNull { plot.bindings[it.id] == worldId }
    }

    /**
     * The player uses item [itemId] on the locked thing [worldId] – the engine,
     * not the AI, decides whether it opens.
     */
    fun useOnLock(save: GameSave, itemId: String, worldId: String): LockUse {
        val lock = lockAt(save, worldId) ?: return LockUse.NOT_A_LOCK
        if (lock.id in save.world.plot!!.progress.opened) return LockUse.OPENED
        GameEngine.apply(save, listOf(Effect.UseItemOn(itemId, worldId)))
        return if (lock.id in save.world.plot!!.progress.opened) LockUse.OPENED else LockUse.STAYS_SHUT
    }

    /** What tapping a locked door, building or container leads to. */
    sealed class LockTap {
        object Opened : LockTap()
        class StaysShut(val itemName: String) : LockTap()
        object ShowHint : LockTap()
    }

    /**
     * The player taps locked thing [worldId]: with an active item from the
     * inventory the engine tries it as the opener, without one only the
     * lock's hint is shown.
     */
    fun tapLock(save: GameSave, activeItemId: String?, worldId: String): LockTap {
        val active = activeItemId?.let { save.world.items[it] }?.takeIf { it.holder == Item.HOLDER_INVENTORY }
            ?: return LockTap.ShowHint
        return when (useOnLock(save, active.id, worldId)) {
            LockUse.OPENED -> LockTap.Opened
            LockUse.STAYS_SHUT -> LockTap.StaysShut(active.name)
            LockUse.NOT_A_LOCK -> LockTap.ShowHint
        }
    }

    /**
     * Starts the plot again for a saved story. The goal goes back into
     * hiding; other plot items the player carried or used up leave the world
     * and their bindings, so they are placed or granted anew, while used-up
     * start items return to the inventory. Containers and entrances without
     * a generated room behind them are locked again (what lies in them
     * stays). An entrance whose room behind exists stays open – that room may
     * hold what earlier stages need: it counts as opened, its content items
     * go back into that room, only the goal is placed anew with the finale.
     * Progress returns to the start, bindings stay only where the copied
     * world still has the thing.
     */
    fun resetForReplay(save: GameSave) {
        val plot = save.world.plot ?: return
        val world = save.world
        val taken = setOf(Item.HOLDER_INVENTORY, Item.HOLDER_CONSUMED)
        val removed = mutableSetOf<String>()
        plot.elements.filter { it.kind == ElementKind.ITEM }.forEach { element ->
            val item = plot.bindings[element.id]?.let { world.items[it] } ?: return@forEach
            when {
                element.id in plot.start -> if (item.holder == Item.HOLDER_CONSUMED) item.holder = Item.HOLDER_INVENTORY
                // The goal always hides again, wherever it lies, and returns with the finale timing.
                element.id == plot.finale.goalId -> {
                    world.propHolding(item.id)?.itemId = null
                    item.holder = Item.HOLDER_HIDDEN
                }
                item.holder !in taken -> Unit
                else -> {
                    world.items.remove(item.id)
                    plot.bindings.remove(element.id)
                    removed.add(item.id)
                }
            }
        }
        // A recipe whose result left the world would only answer "passt nicht".
        world.recipes.removeAll { it.outputItemId in removed }
        with(plot.progress) {
            stageIndex = 0
            completed.clear()
            fulfilled.clear()
            learned.clear()
            opened.clear()
            revealed.clear()
            granted.clear()
            sources.clear()
            talks.clear()
        }
        plot.notices.clear()
        plot.bindings.entries.removeAll { !save.world.exists(it.value) }
        plot.start.filter { plot.element(it)?.kind == ElementKind.KNOWLEDGE }.forEach {
            plot.progress.learned.add(it)
            plot.progress.sources[it] = START_SOURCE
        }
        plot.locks.forEach { lock ->
            val bound = plot.bindings[lock.id] ?: return@forEach
            val behind = PlotPlacer.roomBehind(world, bound)
            if (behind != null) {
                keepOpen(save, plot, lock, behind)
                return@forEach
            }
            world.allProps().firstOrNull { it.id == bound }?.let { it.states["verschlossen"] = true; it.states.remove("offen") }
            world.outdoor?.buildings?.get(bound)?.locked = true
            world.door(bound)?.second?.locked = true
        }
    }

    /** An entrance lock that stays open in a replay: opened, its opener done, its content back in place. */
    private fun keepOpen(save: GameSave, plot: Plot, lock: Lock, behind: com.appsonar.thellmadventure.world.Room) {
        plot.progress.opened.add(lock.id)
        lock.opener.forEach { plot.progress.fulfilled.add(it.key) }
        plot.allBlocks().filterIsInstance<Block.Use>().filter { it.targetId == lock.id }.forEach { plot.progress.fulfilled.add(it.key) }
        lock.content.forEach { id ->
            when (plot.element(id)?.kind) {
                ElementKind.KNOWLEDGE -> {
                    plot.progress.learned.add(id)
                    plot.progress.sources[id] = lock.name
                }
                ElementKind.PLACE -> plot.progress.revealed.add(id)
                ElementKind.ITEM -> if (id != plot.finale.goalId && PlotPlacer.needsPlacement(save.world, plot, id)) {
                    PlotPlacer.putItemIn(save, plot, id, PlotPlacer.Place.InRoom(behind))
                }
                else -> Unit
            }
        }
    }

    /** What plot figure [figure] may say now: knowledge it can reveal, and what the player already knows from it. */
    class FigureKnowledge(
        val figure: PlotElement,
        val revealable: List<PlotElement>,
        val revealed: List<PlotElement>,
        /** It knows more, but not for this stage yet. */
        val holdsMore: Boolean,
    )

    /** The plot knowledge of the figure bound to npc [npcId], or null if it is no plot figure. */
    fun figureKnowledge(save: GameSave, npcId: String): FigureKnowledge? {
        val plot = save.world.plot ?: return null
        val figure = plot.elements.firstOrNull { it.kind == ElementKind.CHARACTER && plot.bindings[it.id] == npcId } ?: return null
        val own = plot.stages.flatMap { it.hints }.filter { it.sourceId == figure.id }
        val active = activeHints(plot).filter { it.sourceId == figure.id }.map { it.knowledgeId }.toSet()
        val learned = plot.progress.learned
        return FigureKnowledge(
            figure = figure,
            revealable = active.filter { it !in learned }.mapNotNull(plot::element),
            revealed = own.map { it.knowledgeId }.distinct().filter { it in learned }.mapNotNull(plot::element),
            holdsMore = own.any { it.knowledgeId !in active && it.knowledgeId !in learned },
        )
    }

    /** Knowledge that handling prop [propId] reveals now (a bound object hint source of a reached stage). */
    fun revealsAt(save: GameSave, propId: String): List<PlotElement> {
        val plot = save.world.plot ?: return emptyList()
        return activeHints(plot)
            .filter { plot.element(it.sourceId)?.kind == ElementKind.OBJECT && plot.bindings[it.sourceId] == propId }
            .map { it.knowledgeId }.distinct()
            .filter { it !in plot.progress.learned }
            .mapNotNull(plot::element)
    }

    /**
     * The planned use of item [itemId] on prop [propId]: an open `benutze:`
     * step of the current or a later stage, or of a lock's opener – the
     * engine decides its success, the AI only narrates it. Null if unplanned.
     */
    fun plannedUse(save: GameSave, itemId: String, propId: String): Block.Use? {
        val plot = save.world.plot ?: return null
        val world = save.world
        return openUses(plot)
            .firstOrNull { matchesItem(world, plot, it.itemId, itemId) && matchesTarget(world, plot, it.targetId, propId) }
    }

    /** The unfulfilled `benutze:` steps of the current and later stages and of unopened locks' openers. */
    private fun openUses(plot: Plot): List<Block.Use> {
        val stageBlocks = plot.stages.drop(plot.progress.stageIndex).flatMap { stage -> stage.ways.flatMap { it.blocks } }
        val openerBlocks = plot.locks.filter { it.id !in plot.progress.opened }.flatMap { it.opener }
        return (stageBlocks + openerBlocks).filterIsInstance<Block.Use>().filter { it.key !in plot.progress.fulfilled }
    }

    /** The planned recipe whose two inputs items [first] and [second] are, in any order; null if unplanned. */
    fun plannedRecipe(save: GameSave, first: String, second: String): PlotRecipe? {
        val plot = save.world.plot ?: return null
        val world = save.world
        return plot.recipes.firstOrNull { recipe ->
            val (a, b) = recipe.inputs.takeIf { it.size == 2 } ?: return@firstOrNull false
            (matchesItem(world, plot, a, first) && matchesItem(world, plot, b, second)) ||
                (matchesItem(world, plot, a, second) && matchesItem(world, plot, b, first))
        }
    }

    /** true if the player carries something that realises item element [elementId]. */
    fun carries(save: GameSave, elementId: String): Boolean {
        val plot = save.world.plot ?: return false
        return save.world.inventory().any { matchesItem(save.world, plot, elementId, it.id) }
    }

    /** The plot role of world item [itemId] through its binding; null for things outside the plot. */
    fun roleOf(save: GameSave, itemId: String): ItemRole? {
        val plot = save.world.plot ?: return null
        return plot.elements.firstOrNull { it.kind == ElementKind.ITEM && plot.bindings[it.id] == itemId }?.role
    }

    /**
     * The carried item that would perform an open planned use on world thing
     * [worldId] (prop, building or door key; a `benutze:` step of this or a
     * later stage, or a lock opener); null if the player carries none – then
     * nothing is offered, nothing spoiled.
     */
    fun offeredUse(save: GameSave, worldId: String): Item? {
        val plot = save.world.plot ?: return null
        val world = save.world
        return openUses(plot).firstNotNullOfOrNull { block ->
            world.inventory().firstOrNull { matchesItem(world, plot, block.itemId, it.id) }
                ?.takeIf { matchesTarget(world, plot, block.targetId, worldId) }
        }
    }

    /** The planned uses the player could perform at place [placeId] right now: carried item and target prop. */
    fun openUsesAt(save: GameSave, placeId: String): List<Pair<Item, String>> =
        save.world.placeProps(placeId).mapNotNull { prop -> offeredUse(save, prop.id)?.let { it to prop.id } }

    /**
     * Counts a player turn with a figure that had knowledge to reveal but did
     * not reveal it; true once the player asked often enough that the engine
     * lets the figure's knowledge through itself. A revealing turn resets it.
     */
    fun noteTalk(save: GameSave, npcId: String, revealed: Boolean): Boolean {
        val plot = save.world.plot ?: return false
        // Counted per figure and per set of knowledge it may reveal: new knowledge starts from zero.
        val pending = figureKnowledge(save, npcId)?.revealable?.joinToString(",") { it.id }.orEmpty()
        val key = "$npcId|$pending"
        plot.progress.talks.keys.removeAll { it.startsWith("$npcId|") && it != key }
        if (revealed) {
            plot.progress.talks.remove(key)
            return false
        }
        val count = (plot.progress.talks[key] ?: 0) + 1
        if (count >= TALKS_BEFORE_FALLBACK) {
            plot.progress.talks.remove(key)
            return true
        }
        plot.progress.talks[key] = count
        return false
    }

    /** Player turns with a silent knowledge holder before the engine reveals its knowledge. */
    const val TALKS_BEFORE_FALLBACK = 3

    /** Source name of knowledge the player had from the start. */
    const val START_SOURCE = "Von Anfang an"

    /** Messages for the player since the last call. */
    fun drainNotices(save: GameSave): List<PlotNotice> {
        val plot = save.world.plot ?: return emptyList()
        return plot.notices.toList().also { plot.notices.clear() }
    }

    fun view(save: GameSave): View? {
        val plot = save.world.plot ?: return null
        val progress = plot.progress
        val stage = plot.currentStage()
        return View(
            stageNumber = minOf(progress.stageIndex, plot.stages.size) + 1,
            stageCount = plot.stages.size,
            stage = stage,
            ways = stage?.ways?.map { way -> WayState(way.blocks.map { it to (it.key in progress.fulfilled) }) }.orEmpty(),
            openHints = activeHints(plot).filter { it.knowledgeId !in progress.learned }.distinctBy { it.knowledgeId to it.sourceId },
            learned = progress.learned.mapNotNull(plot::element),
            completed = progress.completed.mapNotNull { id -> plot.stages.firstOrNull { it.id == id } },
            finale = plot.finale,
        )
    }

    // ---- Settling ------------------------------------------------------------

    private fun settle(save: GameSave, plot: Plot, origin: RewardSource? = null) {
        repeat(MAX_ROUNDS) {
            val before = signature(plot)
            checkInventory(save, plot)
            plot.allBlocks().filterIsInstance<Block.Learn>().forEach { block ->
                if (block.knowledgeId in plot.progress.learned) plot.progress.fulfilled.add(block.key)
            }
            plot.locks.filter { it.id !in plot.progress.opened && it.opener.isNotEmpty() }.forEach { lock ->
                if (lock.opener.all { it.key in plot.progress.fulfilled }) open(save, plot, lock)
            }
            completeStage(save, plot, origin)
            if (signature(plot) == before) return
        }
    }

    /** Sets only grow, so their sizes show whether a round changed anything. */
    private fun signature(plot: Plot): Int = with(plot.progress) {
        stageIndex + fulfilled.size + learned.size + opened.size + revealed.size + granted.size
    }

    /** Own blocks and item hint sources are checked against the inventory. */
    private fun checkInventory(save: GameSave, plot: Plot) {
        val world = save.world
        val inventory = world.inventory()
        plot.allBlocks().filterIsInstance<Block.Own>().forEach { block ->
            if (inventory.any { matchesItem(world, plot, block.itemId, it.id) }) plot.progress.fulfilled.add(block.key)
        }
        activeHints(plot).forEach { hint ->
            if (hint.knowledgeId in plot.progress.learned) return@forEach
            if (plot.element(hint.sourceId)?.kind != ElementKind.ITEM) return@forEach
            inventory.firstOrNull { matchesItem(world, plot, hint.sourceId, it.id) }?.let { learn(save, plot, hint.knowledgeId, it.name) }
        }
    }

    private fun completeStage(save: GameSave, plot: Plot, origin: RewardSource?) {
        val stage = plot.currentStage() ?: return
        val done = stage.ways.any { way -> way.blocks.all { it.key in plot.progress.fulfilled } }
        if (!done) return
        plot.progress.completed.add(stage.id)
        plot.progress.stageIndex++
        save.world.addFact("Etappe „${stage.title}“ des roten Fadens erfüllt")
        plot.notices.add(PlotNotice.StageCompleted(stage.title))
        // A reward comes from somewhere in the story: the figure, the thing, or the stage itself.
        val source = origin ?: RewardSource.Stage(stage.title)
        val label = when (source) {
            is RewardSource.Figure -> source.name
            is RewardSource.Thing -> source.name
            is RewardSource.Stage -> source.title
        }
        stage.rewards.forEach { reward ->
            when (reward) {
                is Reward.OpenLock -> plot.lock(reward.targetId)?.let { open(save, plot, it) }
                is Reward.GiveItem -> grant(save, plot, reward.targetId, source)
                is Reward.RevealPlace -> reveal(save, plot, reward.targetId, source)
                is Reward.TeachKnowledge -> learn(save, plot, reward.targetId, label, source)
            }
        }
    }

    // ---- Effects of the plot ---------------------------------------------------

    /**
     * Opens [lock] in the world and releases its content there: into the
     * bound container, or into the room behind a bound door or building – at
     * once if that room exists, else when it is generated. Knowledge is
     * learned and places revealed right away. A lock that was never bound to
     * a world thing hands its items straight to the player.
     */
    private fun open(save: GameSave, plot: Plot, lock: Lock) {
        if (!plot.progress.opened.add(lock.id)) return
        val world = save.world
        // However it opened: a step "use something on this lock" is done now.
        plot.allBlocks().filterIsInstance<Block.Use>().filter { it.targetId == lock.id }.forEach { plot.progress.fulfilled.add(it.key) }
        world.addFact("„${lock.name}“ ist geöffnet")
        plot.notices.add(PlotNotice.LockOpened(lock.name))
        val bound = plot.bindings[lock.id]
        val container = bound?.let { id -> world.allProps().firstOrNull { it.id == id } }
        val building = bound?.let { world.outdoor?.buildings?.get(it) }
        val door = bound?.let(world::door)?.second
        container?.let { it.states.remove("verschlossen"); it.states["offen"] = true }
        building?.let { it.locked = false; it.lockHint = null }
        door?.let { it.locked = false; it.lockHint = null }
        val behind = (building?.targetRoomId ?: door?.targetRoomId)?.let(world::room)
        lock.content.forEach { id ->
            when (plot.element(id)?.kind) {
                ElementKind.KNOWLEDGE -> learn(save, plot, id, lock.name)
                // A place is an outdoor area: it is bound when a parcel is generated.
                ElementKind.PLACE -> reveal(save, plot, id)
                ElementKind.ITEM -> when {
                    !PlotPlacer.needsPlacement(world, plot, id) -> Unit
                    container != null && container.itemId == null -> PlotPlacer.putItemInto(save, plot, id, container)
                    behind != null -> PlotPlacer.putItemIn(save, plot, id, PlotPlacer.Place.InRoom(behind))
                    building != null || door != null -> Unit
                    else -> grant(save, plot, id)
                }
                else -> Unit
            }
        }
    }

    /** Hands an item element to the player: the bound world item, or a new one made from the plan. */
    private fun grant(save: GameSave, plot: Plot, elementId: String, source: RewardSource? = null) {
        val element = plot.element(elementId)?.takeIf { it.kind == ElementKind.ITEM } ?: return
        if (elementId in plot.progress.granted) return
        val world = save.world
        val bound = plot.bindings[elementId]?.let { world.items[it] }
        plot.progress.granted.add(elementId)
        if (bound?.holder == Item.HOLDER_INVENTORY) return
        val item = if (bound != null) {
            world.propHolding(bound.id)?.itemId = null
            bound.holder = Item.HOLDER_INVENTORY
            bound
        } else {
            Item(
                id = world.nextId("i"),
                name = element.name.take(40),
                description = element.description.take(160),
                icon = IconSpec.derived(element.name),
                holder = Item.HOLDER_INVENTORY,
            ).also {
                world.addItem(it)
                plot.bindings[elementId] = it.id
            }
        }
        val from = when (source) {
            is RewardSource.Figure -> " von ${source.name}"
            is RewardSource.Thing -> " bei ${source.name}"
            is RewardSource.Stage -> " mit der Etappe „${source.title}“"
            null -> " durch den roten Faden"
        }
        world.addFact("Spieler erhielt ${item.id} (${item.name})$from")
        plot.notices.add(PlotNotice.ItemGranted(item.id, source))
    }

    private fun learn(save: GameSave, plot: Plot, knowledgeId: String, source: String, reward: RewardSource? = null) {
        val element = plot.element(knowledgeId)?.takeIf { it.kind == ElementKind.KNOWLEDGE } ?: return
        if (!plot.progress.learned.add(knowledgeId)) return
        if (source.isNotBlank()) plot.progress.sources[knowledgeId] = source
        save.world.addFact("Spieler weiß nun: ${element.name}")
        plot.notices.add(PlotNotice.KnowledgeLearned(element.name, reward))
    }

    private fun reveal(save: GameSave, plot: Plot, placeId: String, reward: RewardSource? = null) {
        val element = plot.element(placeId)?.takeIf { it.kind == ElementKind.PLACE } ?: return
        if (!plot.progress.revealed.add(placeId)) return
        save.world.addFact("Der Ort „${element.name}“ ist nun bekannt")
        reward?.let { plot.notices.add(PlotNotice.PlaceRevealed(element.name, it)) }
    }

    /** An object the player engaged reveals its knowledge; figures speak through `wissen:` instead. */
    private fun contact(save: GameSave, plot: Plot, entityId: String) {
        activeHints(plot).forEach { hint ->
            if (plot.element(hint.sourceId)?.kind == ElementKind.CHARACTER) return@forEach
            if (hint.knowledgeId !in plot.progress.learned && matchesTarget(save.world, plot, hint.sourceId, entityId)) {
                learn(save, plot, hint.knowledgeId, worldName(save.world, entityId).orEmpty())
            }
        }
    }

    /** Hints of the stages reached so far (all of them once the finale is open). */
    private fun activeHints(plot: Plot): List<Hint> =
        plot.stages.take(plot.progress.stageIndex + 1).flatMap { it.hints }

    // ---- Matching --------------------------------------------------------------

    private fun Plot.allBlocks(): List<Block> =
        stages.flatMap { stage -> stage.ways.flatMap { it.blocks } } + locks.flatMap { it.opener }

    /**
     * World item [itemId] realises item element [elementId]: bound to it, a
     * same-named copy of it (a recipe made twice), or – while unbound – a name
     * match, which binds it. The goal counts only as its one bound item, so a
     * namesake never wins in its place.
     */
    private fun matchesItem(world: WorldState, plot: Plot, elementId: String, itemId: String): Boolean {
        val element = plot.element(elementId) ?: return false
        val item = world.items[itemId] ?: return false
        val bound = plot.bindings[elementId]
        if (elementId == plot.finale.goalId) return bound == itemId
        if (realisesOther(plot, elementId, itemId)) return false
        if (bound != null) return bound == itemId || PlotNames.normalize(element.name) == PlotNames.normalize(item.name)
        val match = PlotNames.matches(element.name, item.name) && bestItemFor(plot, item.name) == elementId
        return match.also { if (it) plot.bindings[elementId] = itemId }
    }

    /**
     * Of the unbound plan items a world name matches, the one it names best:
     * an exact name, else the longest contained one – "Rostiger Schlüssel"
     * is the rusty key even if a plain "Schlüssel" is asked for first.
     */
    private fun bestItemFor(plot: Plot, worldName: String): String? {
        val wanted = PlotNames.normalize(worldName)
        return plot.elements
            .filter { it.kind == ElementKind.ITEM && it.id != plot.finale.goalId && it.id !in plot.bindings }
            .filter { PlotNames.matches(it.name, worldName) }
            .maxByOrNull { PlotNames.normalize(it.name).let { name -> if (name == wanted) Int.MAX_VALUE else name.length } }
            ?.id
    }

    /** World thing [worldId] realises element or lock [planId]; a name match binds it. */
    private fun matchesTarget(world: WorldState, plot: Plot, planId: String, worldId: String): Boolean {
        val bound = plot.bindings[planId]
        if (bound != null) return bound == worldId
        if (plot.element(planId)?.kind == ElementKind.ITEM) return matchesItem(world, plot, planId, worldId)
        if (realisesOther(plot, planId, worldId)) return false
        val name = plot.element(planId)?.name ?: plot.lock(planId)?.name ?: return false
        return PlotNames.matches(name, worldName(world, worldId)).also { if (it) plot.bindings[planId] = worldId }
    }

    /** One world thing realises one element only. */
    private fun realisesOther(plot: Plot, planId: String, worldId: String): Boolean =
        plot.bindings.any { (id, bound) -> bound == worldId && id != planId }

    private fun worldName(world: WorldState, id: String): String? =
        world.items[id]?.name
            ?: world.npcs[id]?.name
            ?: world.allProps().firstOrNull { it.id == id }?.name
            ?: world.outdoor?.buildings?.get(id)?.name
            ?: world.door(id)?.second?.label
            ?: world.placeName(id)
}
