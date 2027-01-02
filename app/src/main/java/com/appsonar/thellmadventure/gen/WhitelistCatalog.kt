package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.PROP_STATES
import com.appsonar.thellmadventure.world.Prop

/**
 * Builds the list of allowed effect IDs from the world state for the current
 * situation and resolves AI-reported IDs to real [Effect]s – the core of the
 * security model (whitelist pattern from Kap-Krakenzahn). The AI may only
 * trigger what is listed here as valid in advance; everything else is
 * discarded. This way no prompt can break the game.
 *
 * Effect IDs (text form for the prompt and the response):
 *   gib:iX                 – figure hands over item iX
 *   zustand:pX.key=an/aus  – prop pX gets state key (never "verschlossen")
 *   nimm:iX                – item iX from a prop into the inventory
 *   verbrauche:iX          – remove item iX from the inventory
 *   erhalte:iX             – hidden/NPC item iX into the inventory
 *   fakt:<text>            – free fact
 *   wissen:W1              – a plot figure reveals knowledge it may reveal now
 *   benutze:iX@pY          – the player uses carried item iX on prop pY here (an open planned use)
 *   ende                   – secret goal reached (only if actually fulfilled)
 *
 * Locks belong to the plot: only the plot engine opens them, when their
 * opener is applied – so the AI can neither unlock nor lock anything. An
 * interaction may only change harmless states: moving, consuming or
 * creating items and every step of the plot belong to the engine.
 */
object WhitelistCatalog {

    /** Allowed effect IDs for a conversation with [npc]. */
    fun forDialog(save: GameSave, npc: Npc): List<String> {
        val ids = mutableListOf<String>()
        val world = save.world
        // Items this figure owns
        world.items.values.filter { it.holder == Item.holderNpc(npc.id) }
            .forEach { ids.add("gib:${it.id}") }
        // Prop states at the figure's place (room or parcel)
        world.placeProps(npc.roomId).forEach { prop ->
            AI_STATES.forEach { key -> ids.add("zustand:${prop.id}.$key=an"); ids.add("zustand:${prop.id}.$key=aus") }
        }
        // Plot knowledge this figure may reveal now
        PlotEngine.figureKnowledge(save, npc.id)?.revealable?.forEach { ids.add("wissen:${it.id}") }
        // Open planned uses at the figure's place that the player can do right now
        PlotEngine.openUsesAt(save, npc.roomId).forEach { (item, propId) -> ids.add("benutze:${item.id}@$propId") }
        ids.add("fakt")
        return ids
    }

    /** Allowed effect IDs for an interaction with [prop] at place [placeId]. */
    fun forMutation(save: GameSave, placeId: String, prop: Prop, withItem: Item?): List<String> {
        val ids = mutableListOf<String>()
        // States of exactly THIS prop – nothing else: items and plot steps are the engine's.
        AI_STATES.forEach { key -> ids.add("zustand:${prop.id}.$key=an"); ids.add("zustand:${prop.id}.$key=aus") }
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
        source: String = "",
        sourceId: String? = null,
    ): List<Effect> {
        val world = save.world
        val effects = mutableListOf<Effect>()
        reported.forEach { raw ->
            // Plan ids are upper case; the AI sometimes writes them in lower case.
            val id = raw.trim().let { if (it.startsWith("wissen:", ignoreCase = true)) "wissen:" + it.substringAfter(':').trim().uppercase() else it }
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
                id.startsWith("wissen:") -> effects.add(Effect.LearnKnowledge(id.removePrefix("wissen:"), source, sourceId))
                id.startsWith("benutze:") -> id.removePrefix("benutze:").split('@').takeIf { it.size == 2 }?.let { (itemId, propId) ->
                    effects.add(Effect.UseItemOn(itemId, propId))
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
        if (key !in AI_STATES) return null
        return Triple(propId, key, value)
    }

    /** Prop states the AI may set; "verschlossen" belongs to the plot. */
    private val AI_STATES = PROP_STATES - "verschlossen"
}
