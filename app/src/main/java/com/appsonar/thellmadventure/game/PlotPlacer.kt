package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.gen.PlanTags
import com.appsonar.thellmadventure.gen.Placement
import com.appsonar.thellmadventure.gen.Slot
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.BodyShape
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Headgear
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.SLOT_COLORS
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState

/**
 * Builds the plot into the world as places are generated. [nextBindings]
 * chooses which unbound elements the next room or parcel should realise –
 * the current stage first, then revealed places, the way to the finale,
 * later stages and secrets; behind an opened plot lock its content comes
 * first. Secrets are never forced. The
 * place builders ask the AI for them ("PLATZIERE HIER"), [settle] binds
 * what the answer realised and places forced elements the AI skipped
 * itself, so the current stage and the finale never wait for the AI.
 */
object PlotPlacer {

    enum class PlaceKind { ROOM, PARCEL }

    /** A generated place the engine can put things into. */
    sealed class Place {
        abstract val id: String
        abstract val props: MutableList<Prop>
        abstract val npcIds: MutableList<String>

        class InRoom(val room: Room) : Place() {
            override val id get() = room.id
            override val props get() = room.props
            override val npcIds get() = room.npcIds
        }

        class InParcel(val parcel: Parcel) : Place() {
            override val id get() = parcel.id
            override val props get() = parcel.props
            override val npcIds get() = parcel.npcIds
        }
    }

    /** Plot elements a place realises at most, besides the content behind a lock. */
    const val MAX_PER_PLACE = 3

    /**
     * The placements for the next [kind] of place; [behind] is the world id
     * of the door or building that leads there. The current stage and the
     * content behind an opened lock are forced. The goal's chain (the goal
     * and what gates it) is offered only while the last stage is open, once
     * all stages are done, or when few places are left before the limit –
     * otherwise a key, its door and the goal could all land in the first
     * place and end the game there.
     */
    fun nextBindings(save: GameSave, kind: PlaceKind, behind: String? = null, newDoorsAllowed: Int = Int.MAX_VALUE): List<Placement> {
        val plot = save.world.plot ?: return emptyList()
        val world = save.world
        val content = mutableListOf<Placement>()
        behind?.let { id -> plot.locks.firstOrNull { plot.bindings[it.id] == id } }?.let { lock ->
            lock.content.mapNotNull(plot::element).forEach { element ->
                when {
                    element.kind == ElementKind.ITEM && needsPlacement(world, plot, element.id) ->
                        content.add(placement(plot, element.id, Slot.ITEM, forced = true))
                    element.kind == ElementKind.PLACE && element.id !in plot.bindings && kind == PlaceKind.PARCEL ->
                        content.add(placement(plot, element.id, Slot.PLACE, forced = true))
                }
            }
        }

        val stage = plot.currentStage()
        val current = needs(world, plot, stage?.let { stageRoots(plot, it) }.orEmpty())
        val finale = needs(world, plot, listOfNotNull(plot.finale.goalId, plot.finale.targetId))
        val placesLeft = Limits.MAX_PLACES - 2 - world.placeCount()
        val finaleForced = stage == null || placesLeft <= finale.size
        val finaleOpen = finaleForced || plot.progress.stageIndex >= plot.stages.size - 1
        val chain = finale.toSet()
        val later = needs(world, plot, plot.stages.drop(plot.progress.stageIndex + 1).flatMap { stageRoots(plot, it) }) - chain
        // A revealed place should soon exist, even if no stage walks through it.
        val revealed = needs(world, plot, plot.progress.revealed.toList()) - chain
        val secrets = needs(world, plot, plot.secrets.map { it.lockId }) - chain

        val chosen = mutableListOf<Placement>()
        val lists = listOf(
            current to true,
            revealed to false,
            (if (finaleOpen) finale else emptyList()) to finaleForced,
            later to false,
            secrets to false,
        )
        lists.forEach { (ids, forced) ->
            ids.forEach { id ->
                if (chosen.size >= MAX_PER_PLACE) return@forEach
                if ((content + chosen).any { it.planId == id }) return@forEach
                val slot = slotFor(plot, id) ?: return@forEach
                // A plot place is an outdoor area; an entrance lock needs a room behind it within the budget.
                if (slot == Slot.PLACE && kind != PlaceKind.PARCEL) return@forEach
                if (slot == Slot.ENTRANCE_LOCK && kind == PlaceKind.ROOM && newDoorsAllowed <= 0) return@forEach
                val taken = (content + chosen).count { it.slot == slot }
                if (slot in SINGLE_SLOTS && taken > 0) return@forEach
                chosen.add(placement(plot, id, slot, forced))
            }
        }
        return content + chosen
    }

    /** The tags for the place builders: the placements plus the plot names no filler may take. */
    fun tags(save: GameSave, placements: List<Placement>): PlanTags {
        val plot = save.world.plot ?: return PlanTags(placements)
        val requested = placements.map { it.planId }.toSet()
        val reserved = plot.elements
            .filter { (it.kind == ElementKind.ITEM || it.kind == ElementKind.CHARACTER) && it.id !in requested }
            .map { PlotNames.normalize(it.name) }
            .toSet()
        return PlanTags(placements, reserved)
    }

    /**
     * The start area is built before the plot exists and often already shows
     * its figures, objects or items by name: those that are free become the
     * plot element they look like. Anything that would pass for the goal or
     * for a gated item (behind a lock, a reward, a recipe result) is removed –
     * a numbered copy would still match its name.
     */
    fun bindStartArea(save: GameSave, parcel: Parcel) {
        val plot = save.world.plot ?: return
        val world = save.world
        fun same(a: String, b: String) = PlotNames.normalize(a) == PlotNames.normalize(b)
        fun free(worldId: String) = worldId !in plot.bindings.values
        val gated = buildSet {
            add(plot.finale.goalId)
            plot.locks.forEach { addAll(it.content) }
            plot.stages.forEach { stage -> stage.rewards.filter { it !is Reward.OpenLock }.forEach { add(it.targetId) } }
            plot.recipes.forEach { add(it.outputId) }
        }
        val looseItems = parcel.props.mapNotNull { prop -> prop.itemId?.let { world.items[it] } } + world.inventory()
        plot.elements.filter { it.kind == ElementKind.ITEM && it.id in gated }.forEach { element ->
            looseItems.filter { free(it.id) && PlotNames.matches(element.name, it.name) }.forEach { item ->
                world.propHolding(item.id)?.itemId = null
                world.items.remove(item.id)
            }
        }
        plot.elements.forEach { element ->
            val unbound = element.id !in plot.bindings
            when (element.kind) {
                ElementKind.CHARACTER -> if (unbound) {
                    world.npcs.values.firstOrNull { it.roomId == parcel.id && same(it.name, element.name) && free(it.id) }
                        ?.let { plot.bindings[element.id] = it.id }
                }
                ElementKind.OBJECT -> if (unbound) {
                    parcel.props.firstOrNull { same(it.name, element.name) && free(it.id) }?.let { plot.bindings[element.id] = it.id }
                }
                ElementKind.PLACE -> if (unbound && element.id !in gated && plot.locks.none { element.id in it.content } &&
                    same(parcel.name, element.name) && free(parcel.id)
                ) {
                    plot.bindings[element.id] = parcel.id
                }
                ElementKind.ITEM -> if (element.id !in gated) {
                    looseItems.filter { it.id in world.items && same(it.name, element.name) && free(it.id) }.forEach { item ->
                        if (plot.bindings[element.id] == null) {
                            plot.bindings[element.id] = item.id
                        } else {
                            item.name = ContentValidator.distinctName(world.items.values.map { it.name }, item.name, 40)
                        }
                    }
                }
                else -> Unit
            }
        }
    }

    /** The "PLATZIERE HIER" block of the place prompt; empty without placements. */
    fun promptLines(placements: List<Placement>, kind: PlaceKind): String {
        if (placements.isEmpty()) return ""
        val place = if (kind == PlaceKind.ROOM) "raum" else "parzelle"
        return buildString {
            appendLine("PLATZIERE HIER (Elemente des roten Fadens – genau diese Namen, planId setzen):")
            placements.forEach { p ->
                val how = when (p.slot) {
                    Slot.ITEM -> "Gegenstand in einem Behälter (requisiten[].enthaeltItem mit planId \"${p.planId}\")"
                    Slot.FIGURE -> "Figur (figuren[].planId \"${p.planId}\"); ihr Wissen verrät sie erst im Gespräch"
                    Slot.OBJECT -> "Requisite, an der man etwas benutzt (requisiten[].planId \"${p.planId}\")"
                    Slot.CONTAINER_LOCK ->
                        "verschlossener Behälter (requisiten[].planId \"${p.planId}\", zustaende.verschlossen true, " +
                            "enthaeltItem null – den Inhalt legt das Spiel hinein)"
                    Slot.ENTRANCE_LOCK -> if (kind == PlaceKind.ROOM) {
                        "verschlossene Tür ins Ungewisse (tueren[].planId \"${p.planId}\", verschlossen true, " +
                            "hinweis: woran man sieht, was sie öffnen könnte – ohne die Lösung)"
                    } else {
                        "verschlossenes Gebäude (gebaeude[].planId \"${p.planId}\", verschlossen true, " +
                            "hinweis: woran man sieht, was es öffnen könnte – ohne die Lösung)"
                    }
                    Slot.PLACE -> "dieser Ort selbst ($place.planId \"${p.planId}\", $place.name = dieser Name)"
                }
                appendLine("- ${p.planId} „${p.name}“: $how. ${p.description.take(160)}")
            }
            append("Alle übrigen Türen, Gebäude und Behälter sind unverschlossen, planId sonst leer; nichts anderes trägt den Namen eines Fadenelements.")
        }
    }

    /** Binds what the answer realised and places forced elements the AI skipped. */
    fun settle(save: GameSave, place: Place, tags: PlanTags) {
        val plot = save.world.plot ?: return
        tags.placed.forEach { (planId, worldId) -> bindPlaced(save, plot, place, planId, worldId) }
        tags.placements.filter { it.forced && it.planId !in tags.placed }.forEach { forcePlace(save, plot, place, it) }
        uncoverPlotProps(save.world, plot, place)
    }

    /**
     * The tiles whose figure would hide the prop at (tx,ty): drawn later in
     * the isometric painter order (higher tx + ty) and overlapping on screen –
     * straight in front and the two diagonal neighbours in front.
     */
    fun coveringTiles(tx: Int, ty: Int): Set<Pair<Int, Int>> = setOf(tx + 1 to ty + 1, tx + 1 to ty, tx to ty + 1)

    /** Figures never stand in front of a plot object or plot lock; those that do step aside. */
    private fun uncoverPlotProps(world: WorldState, plot: Plot, place: Place) {
        val hidden = plotPropTiles(plot, place)
        if (hidden.isEmpty()) return
        place.npcIds.mapNotNull { world.npcs[it] }.filter { (it.tx to it.ty) in hidden }.forEach { npc ->
            val tile = freeTile(world, place, avoid = hidden) ?: return@forEach
            npc.tx = tile.first
            npc.ty = tile.second
        }
    }

    /** The tiles in front of the place's props that realise a plot object or lock. */
    private fun plotPropTiles(plot: Plot, place: Place): Set<Pair<Int, Int>> {
        val plotProps = plot.bindings.filter { (id, _) -> plot.element(id)?.kind == ElementKind.OBJECT || plot.lock(id) != null }.values.toSet()
        return place.props.filter { it.id in plotProps }.flatMap { coveringTiles(it.tx, it.ty) }.toSet()
    }

    // ---- What still needs a place -------------------------------------------------

    /** An element or lock that is not in the world yet (a hidden item counts as not placed). */
    fun needsPlacement(world: WorldState, plot: Plot, planId: String): Boolean {
        plot.lock(planId)?.let { return planId !in plot.bindings && planId !in plot.progress.opened }
        val element = plot.element(planId) ?: return false
        if (element.kind == ElementKind.KNOWLEDGE) return false
        val bound = plot.bindings[planId] ?: return true
        if (element.kind != ElementKind.ITEM) return false
        return world.items[bound]?.holder == Item.HOLDER_HIDDEN
    }

    /** What a stage refers to: the ids of its blocks and the locks its reward opens. */
    private fun stageRoots(plot: Plot, stage: Stage): List<String> =
        stage.ways.flatMap { way -> way.blocks.flatMap { refsOf(plot, it) } } +
            stage.rewards.filterIsInstance<Reward.OpenLock>().map { it.targetId }

    /** The plan ids a block needs; crafting needs the recipe's inputs and tool. */
    private fun refsOf(plot: Plot, block: Block): List<String> = when (block) {
        is Block.Craft -> plot.recipe(block.recipeId)?.let { it.inputs + listOfNotNull(it.toolId) }.orEmpty()
        else -> block.refs()
    }

    /**
     * Plan ids that must be placed for [roots]: free elements directly, gated
     * ones through what opens them – a lock and its opener, a recipe's
     * inputs, a knowledge piece's hint sources.
     */
    private fun needs(world: WorldState, plot: Plot, roots: List<String>): List<String> {
        val out = linkedSetOf<String>()
        val seen = hashSetOf<String>()
        val rewarded = plot.stages.flatMap { it.rewards }.filter { it !is Reward.OpenLock }.map { it.targetId }.toSet()

        fun visit(id: String) {
            if (!seen.add(id)) return
            plot.lock(id)?.let { lock ->
                if (id in plot.progress.opened) return
                if (needsPlacement(world, plot, id)) out.add(id)
                lock.opener.flatMap { refsOf(plot, it) }.forEach { visit(it) }
                return
            }
            val element = plot.element(id) ?: return
            val gate = plot.locks.firstOrNull { id in it.content }
            when {
                element.kind == ElementKind.KNOWLEDGE -> {
                    if (id in plot.progress.learned) return
                    gate?.let { visit(it.id) }
                    plot.stages.flatMap { it.hints }.filter { it.knowledgeId == id }.forEach { visit(it.sourceId) }
                }
                id in plot.start -> Unit
                gate != null && gate.id !in plot.progress.opened -> visit(gate.id)
                // Content of an opened entrance comes with the room behind – unless that room already exists.
                gate != null && isEntrance(world, plot, gate) && plot.bindings[gate.id]?.let { roomBehind(world, it) } == null -> Unit
                plot.recipes.any { it.outputId == id } ->
                    plot.recipes.filter { it.outputId == id }.forEach { recipe -> (recipe.inputs + listOfNotNull(recipe.toolId)).forEach { visit(it) } }
                id in rewarded && !(element.kind == ElementKind.PLACE && id in plot.progress.revealed) -> Unit
                needsPlacement(world, plot, id) -> out.add(id)
            }
        }

        roots.forEach(::visit)
        return out.toList()
    }

    /** The generated room behind door key or building [worldId], or null. */
    fun roomBehind(world: WorldState, worldId: String): Room? =
        (world.outdoor?.buildings?.get(worldId)?.targetRoomId ?: world.door(worldId)?.second?.targetRoomId)
            ?.let { world.rooms[it] }

    /** The content of a bound door or building lock lands in the room behind it. */
    private fun isEntrance(world: WorldState, plot: Plot, lock: Lock): Boolean {
        val bound = plot.bindings[lock.id] ?: return false
        return world.outdoor?.buildings?.containsKey(bound) == true || world.door(bound) != null
    }

    private fun slotFor(plot: Plot, planId: String): Slot? {
        plot.lock(planId)?.let { return if (it.kind == LockKind.CONTAINER) Slot.CONTAINER_LOCK else Slot.ENTRANCE_LOCK }
        return when (plot.element(planId)?.kind) {
            ElementKind.ITEM -> Slot.ITEM
            ElementKind.CHARACTER -> Slot.FIGURE
            ElementKind.OBJECT -> Slot.OBJECT
            ElementKind.PLACE -> Slot.PLACE
            else -> null
        }
    }

    private fun placement(plot: Plot, planId: String, slot: Slot, forced: Boolean): Placement {
        val element = plot.element(planId)
        return Placement(planId, plot.label(planId), element?.description.orEmpty(), slot, forced)
    }

    /** One place holds one entrance lock, one figure of the plot and is at most one plot place. */
    private val SINGLE_SLOTS = setOf(Slot.ENTRANCE_LOCK, Slot.PLACE, Slot.FIGURE)

    // ---- Binding what the AI realised ---------------------------------------------

    private fun bindPlaced(save: GameSave, plot: Plot, place: Place, planId: String, worldId: String) {
        val world = save.world
        val name = plot.label(planId)
        when (slotFor(plot, planId)) {
            Slot.ITEM -> {
                val created = world.items[worldId] ?: return
                val hidden = plot.bindings[planId]?.let { world.items[it] }?.takeIf { it.holder == Item.HOLDER_HIDDEN }
                if (hidden != null) {
                    // The item already exists (the goal): it takes the place of the AI's copy.
                    val prop = world.propHolding(created.id)
                    world.items.remove(created.id)
                    prop?.itemId = hidden.id
                    hidden.holder = prop?.let { Item.holderProp(it.id) } ?: Item.HOLDER_HIDDEN
                    return
                }
                created.name = name.take(40)
                if (created.description.isBlank()) created.description = plot.element(planId)?.description.orEmpty().take(160)
            }
            Slot.FIGURE -> world.npcs[worldId]?.name = name.take(30)
            Slot.OBJECT -> place.props.firstOrNull { it.id == worldId }?.name = name.take(40)
            Slot.CONTAINER_LOCK -> place.props.firstOrNull { it.id == worldId }?.let { prop ->
                prop.name = name.take(40)
                prop.states[LOCKED] = true
                prop.itemId?.let { world.items.remove(it) }
                prop.itemId = null
            }
            Slot.ENTRANCE_LOCK -> {
                world.outdoor?.buildings?.get(worldId)?.let { it.name = name.take(30); it.locked = true }
                world.door(worldId)?.second?.let { it.label = name.take(24); it.locked = true }
            }
            Slot.PLACE -> renamePlace(world, worldId, name)
            null -> return
        }
        if (plot.bindings.none { (id, bound) -> bound == worldId && id != planId }) plot.bindings[planId] = worldId
    }

    // ---- Placing what the AI skipped ------------------------------------------------

    private fun forcePlace(save: GameSave, plot: Plot, place: Place, placement: Placement) {
        val world = save.world
        val worldId: String = when (placement.slot) {
            Slot.ITEM -> {
                putItemIn(save, plot, placement.planId, place)
                return
            }
            Slot.FIGURE -> {
                val tile = freeTile(world, place, avoid = plotPropTiles(plot, place)) ?: return
                val hash = placement.name.hashCode()
                val npc = Npc(
                    id = world.nextId("n"),
                    name = placement.name.take(30),
                    roomId = place.id,
                    tx = tile.first,
                    ty = tile.second,
                    look = Look(
                        body = BodyShape.values()[Math.floorMod(hash, BodyShape.values().size)],
                        colorA = Math.floorMod(hash / 7, SLOT_COLORS.size),
                        colorB = Math.floorMod(hash / 49, SLOT_COLORS.size),
                        headgear = Headgear.values()[Math.floorMod(hash / 343, Headgear.values().size)],
                    ),
                    characterCard = ContentValidator.characterCard(placement.description, placement.name, "Bewohner"),
                    role = "Bewohner",
                )
                world.addNpc(npc)
                place.npcIds.add(npc.id)
                npc.id
            }
            Slot.OBJECT -> newProp(world, place, propTypeFor(placement.name), placement.name)?.id ?: return
            Slot.CONTAINER_LOCK -> newProp(world, place, PropType.TRUHE, placement.name)
                ?.also { it.states[LOCKED] = true }?.id ?: return
            Slot.ENTRANCE_LOCK -> when (place) {
                is Place.InRoom -> {
                    val door = place.room.doors.firstOrNull { it.targetRoomId == null && !it.locked } ?: addDoor(place.room) ?: return
                    door.locked = true
                    door.label = placement.name.take(24)
                    world.doorKey(place.room.id, door)
                }
                is Place.InParcel -> {
                    val building = place.parcel.buildingIds.mapNotNull { world.outdoor?.buildings?.get(it) }
                        .firstOrNull { it.targetRoomId == null && !it.locked } ?: addHut(world, place.parcel) ?: return
                    building.locked = true
                    building.name = placement.name.take(30)
                    building.id
                }
            }
            Slot.PLACE -> {
                if (plot.bindings.values.contains(place.id)) return
                renamePlace(world, place.id, placement.name)
                place.id
            }
        }
        plot.bindings[placement.planId] = worldId
    }

    /** Puts item element [elementId] into a container of [place]: the hidden bound item or a new one. */
    fun putItemIn(save: GameSave, plot: Plot, elementId: String, place: Place) {
        val world = save.world
        val container = place.props.firstOrNull {
            it.itemId == null && it.type in CONTAINERS && it.states[LOCKED] != true && it.id !in plot.bindings.values
        } ?: newProp(world, place, PropType.KISTE, "Unscheinbare Kiste") ?: return
        putItemInto(save, plot, elementId, container)
    }

    /** Puts item element [elementId] into [container]. */
    fun putItemInto(save: GameSave, plot: Plot, elementId: String, container: Prop) {
        val world = save.world
        val element = plot.element(elementId) ?: return
        val item = plot.bindings[elementId]?.let { world.items[it] } ?: Item(
            id = world.nextId("i"),
            name = element.name.take(40),
            description = element.description.take(160),
            icon = IconSpec.derived(element.name),
        ).also {
            world.addItem(it)
            plot.bindings[elementId] = it.id
        }
        world.propHolding(item.id)?.itemId = null
        item.holder = Item.holderProp(container.id)
        container.itemId = item.id
    }

    private fun renamePlace(world: WorldState, placeId: String, name: String) {
        world.rooms[placeId]?.name = name.take(40)
        world.outdoor?.parcels?.get(placeId)?.name = name.take(40)
    }

    /** A new prop on a free tile that blocks nothing, or null if the place is full. */
    private fun newProp(world: WorldState, place: Place, type: PropType, name: String): Prop? {
        val tile = freeTile(world, place) ?: return null
        val prop = Prop(world.nextId("p"), type, tile.first, tile.second, name.take(40), colorSlot = 6, blocksTile = false)
        place.props.add(prop)
        return prop
    }

    private fun freeTile(world: WorldState, place: Place, avoid: Set<Pair<Int, Int>> = emptySet()): Pair<Int, Int>? {
        val npcTiles = world.npcs.values.filter { it.roomId == place.id }.map { it.tx to it.ty }.toSet() + avoid
        return when (place) {
            is Place.InRoom -> {
                val room = place.room
                val doorTiles = room.doors.map { it.tile(room.w, room.h) }.toSet()
                (1 until room.h - 1).asSequence().flatMap { ty -> (1 until room.w - 1).asSequence().map { it to ty } }
                    .firstOrNull { it !in doorTiles && it !in npcTiles && room.propAt(it.first, it.second) == null }
            }
            is Place.InParcel -> {
                val parcel = place.parcel
                val outdoor = world.outdoor ?: return null
                val g = Limits.PARCEL
                (1 until g - 1).asSequence().flatMap { ly -> (1 until g - 1).asSequence().map { lx -> lx to ly } }
                    .map { (lx, ly) -> parcel.originTx() + lx to parcel.originTy() + ly }
                    .firstOrNull { (tx, ty) ->
                        outdoor.walkable(tx, ty) && outdoor.propAt(tx, ty) == null && (tx to ty) !in npcTiles &&
                            outdoor.buildings.values.none { it.doorTile() == tx to ty }
                    }
            }
        }
    }

    /** A new door into the unknown on a wall without doors, or null if the room has no room for it. */
    private fun addDoor(room: Room): Door? {
        if (room.doors.size >= Limits.MAX_DOORS) return null
        val wall = listOf(Wall.N, Wall.O, Wall.W, Wall.S).firstOrNull { w -> room.doors.none { it.wall == w } } ?: return null
        val length = if (wall == Wall.N || wall == Wall.S) room.w else room.h
        val pos = (1 until length - 1).firstOrNull { p ->
            val door = Door(wall, p)
            val (tx, ty) = door.tile(room.w, room.h)
            room.propAt(tx, ty) == null
        } ?: return null
        return Door(wall, pos, targetRoomId = null, label = "Tür").also(room.doors::add)
    }

    /** A small hut on free, walkable ground of [parcel], or null if there is none. */
    private fun addHut(world: WorldState, parcel: Parcel): Building? {
        val outdoor = world.outdoor ?: return null
        if (parcel.buildingIds.size >= Limits.MAX_BUILDINGS) return null
        val g = Limits.PARCEL
        for (ly in 1..g - 4) {
            for (lx in 1..g - 3) {
                val hut = Building(world.nextId("b"), "Hütte", parcel.originTx() + lx, parcel.originTy() + ly, 2, 2, BuildingStyle.HUETTE)
                val tiles = (hut.tx - 1..hut.tx + hut.w).flatMap { x -> (hut.ty - 1..hut.ty + hut.h + 1).map { y -> x to y } }
                val free = tiles.all { (x, y) ->
                    outdoor.parcelForTile(x, y) == parcel && outdoor.terrainAt(x, y)?.walkable == true &&
                        outdoor.propAt(x, y) == null && outdoor.buildings.values.none { it.covers(x, y) || it.doorTile() == x to y }
                }
                if (!free) continue
                outdoor.buildings[hut.id] = hut
                parcel.buildingIds.add(hut.id)
                return hut
            }
        }
        return null
    }

    /** A prop type that looks like the object's name. */
    private fun propTypeFor(name: String): PropType {
        val lower = name.lowercase()
        return PROP_WORDS.firstOrNull { (words, _) -> words.any { it in lower } }?.second ?: PropType.STATUE
    }

    private val PROP_WORDS = listOf(
        listOf("feuer", "kamin", "herd", "glut") to PropType.KAMIN,
        listOf("ofen") to PropType.OFEN,
        listOf("lampe", "laterne", "leuchte", "licht") to PropType.LAMPE,
        listOf("kessel") to PropType.KESSEL,
        listOf("brunnen", "quelle") to PropType.BRUNNEN,
        listOf("spiegel") to PropType.SPIEGEL,
        listOf("uhr") to PropType.UHR,
        listOf("hebel", "schalter") to PropType.HEBEL,
        listOf("terminal", "konsole", "funk", "computer") to PropType.TERMINAL,
        listOf("altar", "schrein") to PropType.ALTAR,
        listOf("kristall") to PropType.KRISTALL,
        listOf("anker") to PropType.ANKER,
        listOf("leiter") to PropType.LEITER,
        listOf("stein", "fels") to PropType.STEIN,
    )

    private const val LOCKED = "verschlossen"

    /** Props that can hold an item. */
    val CONTAINERS = setOf(
        PropType.KISTE, PropType.TRUHE, PropType.FASS, PropType.REGAL,
        PropType.KESSEL, PropType.ALTAR, PropType.BRUNNEN,
    )
}
