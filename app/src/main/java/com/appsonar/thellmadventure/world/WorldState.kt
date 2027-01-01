package com.appsonar.thellmadventure.world

import org.json.JSONArray
import org.json.JSONObject

/**
 * The growing, manifested world state of a run: everything the AI has ever
 * created, plus the fact list as memory. Whatever has been created once
 * persists until the end of the game (manifestation) – only individual
 * properties (states, locations) change.
 *
 * IDs are assigned through counters per prefix (r=room, p=prop, n=figure,
 * i=item, c=recipe, s=skill, m=melody, f=fact), so that IDs stay unique
 * even after loading.
 */
class WorldState {

    val rooms = LinkedHashMap<String, Room>()
    val npcs = LinkedHashMap<String, Npc>()
    val items = LinkedHashMap<String, Item>()
    val recipes = mutableListOf<Recipe>()
    val skills = LinkedHashMap<String, Skill>()
    val melodies = LinkedHashMap<String, MelodySpec>()

    /** The outdoor map; null only for save games from before the outdoor world. */
    var outdoor: OutdoorMap? = null

    /** Short fact strings incl. ID, e.g. "f13 p2 aktiviert". Append-only. */
    val facts = mutableListOf<String>()

    /**
     * Cached results of object interactions: key "propId|itemId"
     * → result text. Once judged, the interaction is repeated
     * deterministically (no further AI call, no repeated effects).
     */
    val mutationCache = LinkedHashMap<String, String>()

    var story: Story? = null

    /** The fixed plot of the run; null for worlds from before the plot. */
    var plot: Plot? = null

    private val counters = HashMap<String, Int>()

    /** Next free short ID for a prefix, e.g. nextId("r") → "r5". */
    fun nextId(prefix: String): String {
        val next = (counters[prefix] ?: 0) + 1
        counters[prefix] = next
        return "$prefix$next"
    }

    /** Appends a fact and returns it including the assigned ID; an exact repeat returns the old one. */
    fun addFact(text: String): String {
        facts.firstOrNull { it.substringAfter(' ') == text }?.let { return it }
        val fact = "${nextId("f")} $text"
        facts.add(fact)
        return fact
    }

    fun room(id: String): Room? = rooms[id]

    fun addRoom(room: Room) {
        rooms[room.id] = room
    }

    fun addItem(item: Item) {
        items[item.id] = item
    }

    fun addNpc(npc: Npc) {
        npcs[npc.id] = npc
    }

    fun recipeFor(inputs: Collection<String>): Recipe? {
        val key = Recipe.key(inputs)
        return recipes.firstOrNull { Recipe.key(it.inputs) == key }
    }

    /** Items in the player's inventory, in order of acquisition. */
    fun inventory(): List<Item> = items.values.filter { it.holder == Item.HOLDER_INVENTORY }

    /** All props of the world: interiors AND outdoor parcels. */
    fun allProps(): Sequence<Prop> =
        rooms.values.asSequence().flatMap { it.props.asSequence() } +
            (outdoor?.allProps() ?: emptySequence())

    /** Props of a place (room id or parcel id). */
    fun placeProps(placeId: String): List<Prop> =
        rooms[placeId]?.props ?: outdoor?.parcels?.get(placeId)?.props ?: emptyList()

    /** Display name of a place (room or parcel), null if unknown. */
    fun placeName(placeId: String): String? =
        rooms[placeId]?.name ?: outdoor?.parcels?.get(placeId)?.name

    /** Number of all places (interiors + parcels) – basis for goal pacing. */
    fun placeCount(): Int = rooms.size + (outdoor?.parcels?.size ?: 0)

    /** World id of a door: doors have no id of their own, so room, wall and position name it. */
    fun doorKey(roomId: String, door: Door): String = "$roomId.${door.wall.name}.${door.pos}"

    /** The room and door behind a [doorKey], or null. */
    fun door(key: String): Pair<Room, Door>? {
        val parts = key.split('.')
        if (parts.size != 3) return null
        val room = rooms[parts[0]] ?: return null
        val pos = parts[2].toIntOrNull() ?: return null
        val door = room.doors.firstOrNull { it.wall.name == parts[1] && it.pos == pos } ?: return null
        return room to door
    }

    /** true if [id] names anything in this world: item, figure, prop, building, door, room or parcel. */
    fun exists(id: String): Boolean =
        id in items || id in npcs || id in rooms || outdoor?.parcels?.containsKey(id) == true ||
            outdoor?.buildings?.containsKey(id) == true || allProps().any { it.id == id } || door(id) != null

    /** The prop that holds an item (or null). */
    fun propHolding(itemId: String): Prop? {
        val item = items[itemId] ?: return null
        if (!item.holder.startsWith("prop:")) return null
        val propId = item.holder.removePrefix("prop:")
        return allProps().firstOrNull { it.id == propId }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("rooms", JSONArray().also { arr -> rooms.values.forEach { arr.put(it.toJson()) } })
        put("npcs", JSONArray().also { arr -> npcs.values.forEach { arr.put(it.toJson()) } })
        put("items", JSONArray().also { arr -> items.values.forEach { arr.put(it.toJson()) } })
        put("recipes", JSONArray().also { arr -> recipes.forEach { arr.put(it.toJson()) } })
        put("skills", JSONArray().also { arr -> skills.values.forEach { arr.put(it.toJson()) } })
        put("melodies", JSONArray().also { arr -> melodies.values.forEach { arr.put(it.toJson()) } })
        put("facts", JSONArray().also { arr -> facts.forEach { arr.put(it) } })
        put("mutationCache", JSONObject().also { obj -> mutationCache.forEach { (k, v) -> obj.put(k, v) } })
        put("story", story?.toJson() ?: JSONObject.NULL)
        put("plot", plot?.toJson() ?: JSONObject.NULL)
        put("outdoor", outdoor?.toJson() ?: JSONObject.NULL)
        put("counters", JSONObject().also { obj -> counters.forEach { (k, v) -> obj.put(k, v) } })
    }

    companion object {
        fun fromJson(json: JSONObject): WorldState {
            val world = WorldState()
            json.optJSONArray("rooms")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Room.fromJson(it)?.let(world::addRoom) }
                }
            }
            json.optJSONArray("npcs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Npc.fromJson(it)?.let(world::addNpc) }
                }
            }
            json.optJSONArray("items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Item.fromJson(it)?.let(world::addItem) }
                }
            }
            json.optJSONArray("recipes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Recipe.fromJson(it)?.let(world.recipes::add) }
                }
            }
            json.optJSONArray("skills")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj -> Skill.fromJson(obj)?.let { world.skills[it.id] = it } }
                }
            }
            json.optJSONArray("melodies")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj -> MelodySpec.fromJson(obj)?.let { world.melodies[it.id] = it } }
                }
            }
            json.optJSONArray("facts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(world.facts::add)
                }
            }
            json.optJSONObject("mutationCache")?.let { obj ->
                obj.keys().forEach { key -> world.mutationCache[key] = obj.optString(key) }
            }
            world.story = Story.fromJson(json.optJSONObject("story"))
            world.plot = Plot.fromJson(json.optJSONObject("plot"))
            world.outdoor = OutdoorMap.fromJson(json.optJSONObject("outdoor"))
            json.optJSONObject("counters")?.let { obj ->
                obj.keys().forEach { key -> world.counters[key] = obj.optInt(key, 0) }
            }
            return world
        }
    }
}
