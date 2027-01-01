package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.PROP_STATES
import com.appsonar.thellmadventure.world.Wall

/**
 * Everything that changes the world state runs as an [Effect] through this
 * deterministic engine – AI responses, too, may only trigger filtered effects
 * (whitelist pattern from Kap-Krakenzahn). Every change leaves
 * a fact in the world memory. After each effect the [PlotEngine] checks the
 * plot; observations ([Effect.UseItemOn], [Effect.Contact]) exist only for it.
 */
sealed class Effect {

    /** Item from a prop into the inventory – disappears from the room. */
    class TakeItem(val itemId: String) : Effect()

    /** Remove an item from the inventory (consumed). */
    class ConsumeItem(val itemId: String) : Effect()

    /** A character hands an item to the player. */
    class GiveItemToPlayer(val itemId: String) : Effect()

    /** Set a state of a prop (only keys from PROP_STATES). */
    class SetPropState(val propId: String, val key: String, val value: Boolean) : Effect()

    /** Unlock a locked door. */
    class UnlockDoor(val roomId: String, val wall: Wall, val pos: Int) : Effect()

    /** Gain a skill (must already be in world.skills). */
    class TeachSkill(val skillId: String) : Effect()

    /** Free-form fact into the world memory. */
    class AddFact(val text: String) : Effect()

    /** Observation: item [itemId] was used on [targetId] with success; changes nothing itself. */
    class UseItemOn(val itemId: String, val targetId: String) : Effect()

    /** Observation: the player engaged figure or prop [entityId]; changes nothing itself. */
    class Contact(val entityId: String) : Effect()

    /** The secret goal is reached – end of the game. */
    object EndGame : Effect()
}

object GameEngine {

    /**
     * Applies effects in order. Unknown references are skipped silently
     * (defensive against AI response drift); everything applied
     * leaves a fact.
     */
    fun apply(save: GameSave, effects: List<Effect>) {
        val world = save.world
        effects.forEach { effect ->
            when (effect) {
                is Effect.TakeItem -> {
                    val item = world.items[effect.itemId] ?: return@forEach
                    val prop = world.propHolding(effect.itemId)
                    if (prop != null) {
                        prop.itemId = null
                        world.addFact("${item.id} aufgenommen aus ${prop.id}")
                    } else {
                        world.addFact("${item.id} aufgenommen")
                    }
                    item.holder = Item.HOLDER_INVENTORY
                }
                is Effect.ConsumeItem -> {
                    val item = world.items[effect.itemId] ?: return@forEach
                    if (item.holder != Item.HOLDER_INVENTORY) return@forEach
                    item.holder = Item.HOLDER_CONSUMED
                    world.addFact("${item.id} verbraucht")
                }
                is Effect.GiveItemToPlayer -> {
                    val item = world.items[effect.itemId] ?: return@forEach
                    val before = item.holder
                    item.holder = Item.HOLDER_INVENTORY
                    if (before.startsWith("npc:")) {
                        world.addFact("${before.removePrefix("npc:")} gab ${item.id} an Spieler")
                    } else {
                        world.addFact("Spieler erhielt ${item.id}")
                    }
                }
                is Effect.SetPropState -> {
                    if (effect.key !in PROP_STATES) return@forEach
                    val prop = world.allProps()
                        .firstOrNull { it.id == effect.propId } ?: return@forEach
                    prop.states[effect.key] = effect.value
                    world.addFact("${prop.id} ${effect.key}=${if (effect.value) "ja" else "nein"}")
                }
                is Effect.UnlockDoor -> {
                    val room = world.room(effect.roomId) ?: return@forEach
                    val door = room.doors.firstOrNull { it.wall == effect.wall && it.pos == effect.pos }
                        ?: return@forEach
                    if (!door.locked) return@forEach
                    door.locked = false
                    world.addFact("Tür ${room.id}.${door.wall.name} entriegelt")
                }
                is Effect.TeachSkill -> {
                    val skill = world.skills[effect.skillId] ?: return@forEach
                    world.addFact("Fähigkeit ${skill.id} (${skill.name}) erlangt")
                }
                is Effect.AddFact -> world.addFact(effect.text)
                is Effect.UseItemOn, is Effect.Contact -> Unit
                is Effect.EndGame -> {
                    save.finished = true
                    world.addFact("Das geheime Ziel wurde erreicht")
                }
            }
            PlotEngine.observe(save, observationOf(effect))
        }
    }

    private fun observationOf(effect: Effect): PlotEngine.Observation? = when (effect) {
        is Effect.UseItemOn -> PlotEngine.Observation.Used(effect.itemId, effect.targetId)
        is Effect.Contact -> PlotEngine.Observation.Met(effect.entityId)
        else -> null
    }
}
