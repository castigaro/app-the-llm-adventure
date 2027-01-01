package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.game.PlotNames

/** Where a plot element can be realised in a generated place. */
enum class Slot {
    /** An item in a container prop. */
    ITEM,
    FIGURE,
    /** A prop something is used on. */
    OBJECT,
    /** A locked container prop. */
    CONTAINER_LOCK,
    /** A locked door (room) or building (parcel). */
    ENTRANCE_LOCK,
    /** The generated room or parcel itself. */
    PLACE,
}

/** One plot element the place being generated should realise. */
class Placement(
    val planId: String,
    val name: String,
    val description: String,
    val slot: Slot,
    /** If the AI skips it, the engine places it itself. */
    val forced: Boolean,
)

/**
 * What one generated place may realise of the plot: the requested
 * placements and the names reserved for plot items and figures that belong
 * elsewhere. [ContentValidator] records which world thing took which plan
 * id in [placed]; everything without a plan lock tag is built unlocked.
 */
class PlanTags(
    val placements: List<Placement> = emptyList(),
    /** Plot names no filler item or figure may carry, not even inside a longer name. */
    val reserved: Set<String> = emptySet(),
) {
    /** Plan id → world id of what the response realised. */
    val placed = linkedMapOf<String, String>()

    /**
     * The plan id a generated thing of [slot] realises: its [tag] if that was
     * requested for this slot, else a requested element of the same name.
     */
    fun claim(tag: String?, name: String, slot: Slot, worldId: String): String? {
        val open = placements.filter { it.slot == slot && it.planId !in placed }
        val wanted = tag?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val hit = open.firstOrNull { it.planId == wanted }
            ?: open.firstOrNull { PlotNames.normalize(it.name) == PlotNames.normalize(name) }
            ?: return null
        placed[hit.planId] = worldId
        return hit.planId
    }

    fun placement(planId: String): Placement? = placements.firstOrNull { it.planId == planId }

    /** true if [name] would pass for a reserved plot name under the engine's matching rule. */
    fun isReserved(name: String): Boolean = reserved.any { PlotNames.matches(it, name) }
}
