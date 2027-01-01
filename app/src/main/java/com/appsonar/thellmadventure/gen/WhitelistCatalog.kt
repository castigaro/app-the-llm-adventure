package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.PROP_STATES
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.Wall

/**
 * Builds the list of allowed effect IDs from the world state for the current
 * situation and resolves AI-reported IDs to real [Effect]s – the core of the
 * security model (whitelist pattern from Kap-Krakenzahn). The AI may only
 * trigger what is listed here as valid in advance; everything else is
 * discarded. This way no prompt can break the game.
 *
 * Effect IDs (text form for the prompt and the response):
 *   gib:iX                 – figure hands over item iX
 *   zustand:pX.key=an/aus  – prop pX gets state key
 *   oeffne:rX.WALL.pos     – unlock a locked door
 *   nimm:iX                – item iX from a prop into the inventory
 *   verbrauche:iX          – remove item iX from the inventory
 *   erhalte:iX             – hidden/NPC item iX into the inventory
 *   fakt:<text>            – free fact
 *   ende                   – secret goal reached (only if actually fulfilled)
 */
object WhitelistCatalog {

    /** Allowed effect IDs for a conversation with [npc]. */
    fun forDialog(save: GameSave, npc: Npc): List<String> {
        val ids = mutableListOf<String>()
        val world = save.world
        // Items this figure owns
        world.items.values.filter { it.holder == Item.holderNpc(npc.id) }
            .forEach { ids.add("gib:${it.id}") }
        // Unlock doors in the figure's room (the figure "knows the code").
        // Outdoors (npc.roomId = parcel id) there are no doors.
        world.room(npc.roomId)?.doors?.filter { it.locked }?.forEach { door ->
            ids.add("oeffne:${npc.roomId}.${door.wall.name}.${door.pos}")
        }
        // Prop states at the figure's place (room or parcel)
        world.placeProps(npc.roomId).forEach { prop ->
            PROP_STATES.forEach { key -> ids.add("zustand:${prop.id}.$key=an"); ids.add("zustand:${prop.id}.$key=aus") }
        }
        ids.add("fakt")
        return ids
    }

    /** Allowed effect IDs for an interaction with [prop] at place [placeId]. */
    fun forMutation(save: GameSave, placeId: String, prop: Prop, withItem: Item?): List<String> {
        val ids = mutableListOf<String>()
        // States of exactly THIS prop
        PROP_STATES.forEach { key -> ids.add("zustand:${prop.id}.$key=an"); ids.add("zustand:${prop.id}.$key=aus") }
        // An item lying in this prop can be picked up
        prop.itemId?.let { ids.add("nimm:$it") }
        // The used item can be consumed
        withItem?.let { ids.add("verbrauche:${it.id}") }
        // Unlock doors of this room (there are none outdoors)
        save.world.room(placeId)?.doors?.filter { it.locked }?.forEach { door ->
            ids.add("oeffne:$placeId.${door.wall.name}.${door.pos}")
        }
        ids.add("fakt")
        return ids
    }

    /**
     * Resolves a list of AI-reported effect IDs against the [allowed]
     * whitelist. Unlisted or unreadable IDs are discarded. [newItemId] is,
     * if present, the ID of a separately validated item for `erhalte`.
     */
    fun resolve(
        save: GameSave,
        reported: List<String>,
        allowed: Set<String>,
        newItemId: String? = null,
    ): List<Effect> {
        val world = save.world
        val effects = mutableListOf<Effect>()
        reported.forEach { raw ->
            val id = raw.trim()
            when {
                id.startsWith("fakt:") -> effects.add(Effect.AddFact(id.removePrefix("fakt:").trim().take(140)))
                id == "fakt" -> {} // ignore without content
                id !in allowed && !id.startsWith("erhalte:") -> {} // not whitelisted → discard
                id.startsWith("gib:") -> world.items[id.removePrefix("gib:")]?.let {
                    effects.add(Effect.GiveItemToPlayer(it.id))
                }
                id.startsWith("nimm:") -> world.items[id.removePrefix("nimm:")]?.let {
                    effects.add(Effect.TakeItem(it.id))
                }
                id.startsWith("verbrauche:") -> world.items[id.removePrefix("verbrauche:")]?.let {
                    effects.add(Effect.ConsumeItem(it.id))
                }
                id.startsWith("erhalte:") -> {
                    // Only the separately validated new item is allowed.
                    val itemId = id.removePrefix("erhalte:")
                    if (itemId == newItemId) world.items[itemId]?.let {
                        effects.add(Effect.GiveItemToPlayer(it.id))
                    }
                }
                id.startsWith("zustand:") -> parseState(id)?.let { (propId, key, value) ->
                    effects.add(Effect.SetPropState(propId, key, value))
                }
                id.startsWith("oeffne:") -> parseDoor(id)?.let { (roomId, wall, pos) ->
                    effects.add(Effect.UnlockDoor(roomId, wall, pos))
                }
            }
        }
        return effects
    }

    private fun parseState(id: String): Triple<String, String, Boolean>? {
        // zustand:pX.key=an  |  zustand:pX.key=aus
        val body = id.removePrefix("zustand:")
        val eq = body.indexOf('=')
        if (eq < 0) return null
        val left = body.substring(0, eq)
        val value = body.substring(eq + 1) == "an"
        val dot = left.indexOf('.')
        if (dot < 0) return null
        val propId = left.substring(0, dot)
        val key = left.substring(dot + 1)
        if (key !in PROP_STATES) return null
        return Triple(propId, key, value)
    }

    private fun parseDoor(id: String): Triple<String, Wall, Int>? {
        // oeffne:rX.WALL.pos
        val parts = id.removePrefix("oeffne:").split('.')
        if (parts.size != 3) return null
        val wall = runCatching { Wall.valueOf(parts[1].uppercase()) }.getOrNull() ?: return null
        val pos = parts[2].toIntOrNull() ?: return null
        return Triple(parts[0], wall, pos)
    }
}
