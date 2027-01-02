package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Room

/**
 * Condenses the complete world state into a brief German status
 * report for the AI prompts – one line per entity, short ids,
 * distant rooms by name only, facts capped. This is the
 * token-saving "memory" through which the AI knows what already exists
 * and what it can reuse.
 */
object StateDigest {

    /** The whole digest: [header] and [body]. */
    fun build(save: GameSave): String = header(save) + "\n" + body(save)

    /**
     * The part that stays the same for the whole run (frame and story) – it
     * belongs to the cached, stable part of a prompt.
     */
    fun header(save: GameSave): String = buildString {
        append(
            "RAHMEN: Requisiten/Farben/Icons nur aus dem Katalog. " +
                "Effekte nur aus der Whitelist."
        )
        save.world.story?.let { story ->
            append(
                "\nSTORY „${story.title}“: ${story.premise} " +
                    "GEHEIMES ZIEL: ${story.secretGoal.type.name.lowercase()} ${story.secretGoal.goalId}" +
                    (story.secretGoal.stateKey?.let { ".$it" } ?: "") +
                    " (${story.secretGoal.paraphrase})"
            )
        }
    }

    /** The part that changes with every step: the plot, places, figures, inventory, facts, player. */
    fun body(save: GameSave): String {
        val world = save.world
        val sb = StringBuilder()
        plotSection(save)?.let { sb.appendLine(it) }

        // Outdoor map: current parcel + neighbors as a full line, the rest by name
        val outdoor = world.outdoor
        val currentParcel = if (save.roomId == GameSave.PLACE_OUTDOORS) {
            outdoor?.parcelForTile(save.ptx, save.pty)
        } else null
        if (outdoor != null && outdoor.parcels.isNotEmpty()) {
            val nearIds = buildSet {
                currentParcel?.let { p ->
                    add(p.id)
                    listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).forEach { (dx, dy) ->
                        outdoor.parcelAt(p.gx + dx, p.gy + dy)?.let { add(it.id) }
                    }
                }
            }
            sb.appendLine("GEBIET (Außenkarte, 12×12-Parzellen):")
            outdoor.parcels.values.filter { it.id in nearIds || nearIds.isEmpty() }
                .forEach { sb.appendLine(parcelLine(it, outdoor)) }
            val distantParcels = outdoor.parcels.values.filter { it.id !in nearIds && nearIds.isNotEmpty() }
            if (distantParcels.isNotEmpty()) {
                sb.appendLine("(weitere: ${distantParcels.joinToString(", ") { "${it.id} ${it.name}" }})")
            }
        }

        // Rooms: current + adjacent ones as a full line, the rest by name only.
        // Outdoors, the interior rooms behind the buildings of the current
        // parcel count as adjacent.
        val currentRoom = world.room(save.roomId)
        val detailIds = buildSet {
            currentRoom?.let { room ->
                add(room.id)
                room.doors.mapNotNull { it.targetRoomId }.forEach { add(it) }
            }
            currentParcel?.buildingIds
                ?.mapNotNull { outdoor?.buildings?.get(it)?.targetRoomId }
                ?.forEach { add(it) }
        }
        if (world.rooms.isNotEmpty()) {
            sb.appendLine("RÄUME:")
            world.rooms.values.filter { it.id in detailIds }.forEach { sb.appendLine(roomLine(it)) }
            val distant = world.rooms.values.filter { it.id !in detailIds }
            if (distant.isNotEmpty()) {
                sb.appendLine("(weitere: ${distant.joinToString(", ") { "${it.id} ${it.name}" }})")
            }
        }

        if (world.npcs.isNotEmpty()) {
            sb.appendLine("FIGUREN: " + world.npcs.values.joinToString("; ") { npc ->
                "${npc.id} ${npc.name}@${npc.roomId} (${npc.role})"
            })
        }

        val inventory = world.inventory()
        sb.appendLine(
            if (inventory.isEmpty()) "INVENTAR: leer"
            else "INVENTAR: " + inventory.joinToString("; ") { "${it.id} ${it.name}" }
        )

        if (world.skills.isNotEmpty()) {
            sb.appendLine("SKILLS: " + world.skills.values.joinToString("; ") { "${it.id} ${it.name}" })
        }

        if (world.recipes.isNotEmpty()) {
            sb.appendLine("REZEPTE: " + world.recipes.joinToString("; ") { recipe ->
                "${recipe.id} ${recipe.inputs.joinToString("+")}→${recipe.outputItemId ?: "unmöglich"}"
            })
        }

        val facts = world.facts.takeLast(Limits.MAX_FACTS_DIGEST).reversed()
        if (facts.isNotEmpty()) {
            sb.appendLine("FAKTEN(neueste zuerst, max ${Limits.MAX_FACTS_DIGEST}): " + facts.joinToString("; "))
        }

        if (save.roomId == GameSave.PLACE_OUTDOORS) {
            val where = currentParcel?.let { " in ${it.id} ${it.name}" }.orEmpty()
            sb.append("SPIELER: draußen$where, Kachel(${save.ptx},${save.pty})")
        } else {
            sb.append("SPIELER: ${save.roomId} Kachel(${save.ptx},${save.pty})")
        }
        return sb.toString()
    }

    /**
     * The fixed ROTER FADEN section: only the current stage with its ways
     * (fulfilled blocks marked), hints reached so far and what the player
     * already knows – never later stages, so the AI cannot spoil them.
     */
    fun plotSection(save: GameSave): String? {
        val plot = save.world.plot ?: return null
        val view = PlotEngine.view(save) ?: return null
        val lines = mutableListOf(
            "ROTER FADEN (fest, vom Spiel geführt; verrate nie die Lösung, führe behutsam hin; " +
                "Fadenelemente entstehen nur, wo das Spiel sie platziert – erfinde keine mit ihrem Namen):"
        )
        val stage = view.stage
        if (stage != null) {
            val ways = view.ways.joinToString(" | ") { way ->
                way.blocks.joinToString(" + ") { (block, done) -> describe(plot, block) + if (done) " ✓" else "" }
            }
            lines.add("ETAPPE ${view.stageNumber}/${view.stageCount} „${stage.title}“: ${stage.goal} WEGE: $ways")
        } else {
            lines.add("FINALE: ${view.finale.action} (Ziel ${name(plot, view.finale.goalId)})")
        }
        if (view.openHints.isNotEmpty()) {
            lines.add("HINWEISE: " + view.openHints.joinToString("; ") { "${name(plot, it.sourceId)} kennt ${name(plot, it.knowledgeId)}" })
        }
        if (view.learned.isNotEmpty()) {
            lines.add(
                "ERFAHREN: " + view.learned.joinToString("; ") { element ->
                    "„${element.name}“ (${element.description.take(120)})" +
                        (plot.progress.sources[element.id]?.let { " – von $it" } ?: "")
                }
            )
        }
        return lines.joinToString("\n")
    }

    /** A block in words, with the world id where the element is already bound. */
    private fun describe(plot: Plot, block: Block): String = when (block) {
        is Block.Own -> "besitze ${name(plot, block.itemId)}${gate(plot, block.itemId)}"
        is Block.Use -> "benutze ${name(plot, block.itemId)}${gate(plot, block.itemId)} an ${name(plot, block.targetId)}"
        is Block.Learn -> "erfahre ${name(plot, block.knowledgeId)}"
        is Block.Craft -> plot.recipe(block.recipeId)?.let { recipe ->
            "werke ${recipe.inputs.joinToString(" + ") { name(plot, it) }} → ${name(plot, recipe.outputId)}" +
                (recipe.toolId?.let { " (mit ${name(plot, it)})" } ?: "")
        } ?: "werke ${block.recipeId}"
    }

    private fun name(plot: Plot, planId: String): String =
        "„${plot.label(planId)}“" + (plot.bindings[planId]?.let { "=$it" } ?: "")

    /** Where an unbound gated item comes from, so the places do not simply lay it out. */
    private fun gate(plot: Plot, planId: String): String {
        if (planId in plot.bindings) return ""
        return when {
            plot.recipes.any { it.outputId == planId } -> " (wird gewerkt)"
            plot.stages.any { stage -> stage.rewards.any { it.targetId == planId && it !is Reward.OpenLock } } -> " (Belohnung)"
            else -> plot.locks.firstOrNull { planId in it.content }?.let { " (hinter „${it.name}“)" } ?: ""
        }
    }

    /** One brief line per parcel: grid, buildings (target/lock), props, characters. */
    fun parcelLine(parcel: Parcel, outdoor: OutdoorMap): String {
        val building = parcel.buildingIds.mapNotNull { outdoor.buildings[it] }.joinToString("; ") { b ->
            val lock = if (b.locked) ":zu" + (b.lockHint?.let { "(\"$it\")" } ?: "") else ""
            "${b.id} ${b.name}$lock→${b.targetRoomId ?: "?"}"
        }
        val props = parcel.props.joinToString(" ") { prop ->
            val states = prop.states.filterValues { it }.keys.map { if (it == "verschlossen") "zu" else it }
            val content = prop.itemId?.let { "enthält $it" }
            val details = (states + listOfNotNull(content)).joinToString(",")
            "${prop.id} ${prop.name}" + (if (details.isBlank()) "" else "($details)")
        }
        val npcs = if (parcel.npcIds.isEmpty()) "" else " N[${parcel.npcIds.joinToString(" ")}]"
        return "${parcel.id} ${parcel.name} (${parcel.gx},${parcel.gy}) ${parcel.palette.name.lowercase()}" +
            (if (building.isBlank()) "" else " G[$building]") +
            (if (props.isBlank()) "" else " P[$props]") +
            npcs
    }

    /** One brief line per room: doors, props (state, content), characters. */
    fun roomLine(room: Room): String {
        val doors = room.doors.joinToString("; ") { door ->
            val lock = if (door.locked) ":zu" + (door.lockHint?.let { "(\"$it\")" } ?: "") else ""
            "${door.wall.name}$lock→${door.targetRoomId ?: "?"}"
        }
        val props = room.props.joinToString(" ") { prop ->
            val states = prop.states.filterValues { it }.keys.map { if (it == "verschlossen") "zu" else it }
            val content = prop.itemId?.let { "enthält $it" }
            val details = (states + listOfNotNull(content)).joinToString(",")
            "${prop.id} ${prop.name}" + (if (details.isBlank()) "" else "($details)")
        }
        val npcs = if (room.npcIds.isEmpty()) "" else " N[${room.npcIds.joinToString(" ")}]"
        return "${room.id} ${room.name} ${room.w}x${room.h} ${room.palette.name.lowercase()}" +
            " T[$doors]" +
            (if (props.isBlank()) "" else " P[$props]") +
            npcs
    }
}
