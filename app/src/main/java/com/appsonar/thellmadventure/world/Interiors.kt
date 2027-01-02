package com.appsonar.thellmadventure.world

/**
 * The interior of a building is a small complex of rooms: all rooms reached
 * from its entrance, rooms behind rooms included. Its size is limited by the
 * building – a hut is not a labyrinth. Everything is derived from the room
 * graph, so saves need no extra data.
 */
object Interiors {

    /** How many rooms a building holds at most: by style, one more for a large footprint. */
    fun budget(building: Building): Int {
        val large = building.w * building.h >= 6
        return when (building.style) {
            BuildingStyle.HUETTE, BuildingStyle.SCHEUNE -> if (large) 2 else 1
            BuildingStyle.HAUS -> if (large) 3 else 2
            BuildingStyle.TURM -> 3
        }
    }

    /** The rooms of [building]'s interior, from its entrance on. */
    fun rooms(world: WorldState, building: Building): Set<String> {
        val start = building.targetRoomId?.takeIf { it in world.rooms } ?: return emptySet()
        val seen = linkedSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val room = world.rooms[queue.removeFirst()] ?: continue
            room.doors.mapNotNull { it.targetRoomId }.filter { it in world.rooms && seen.add(it) }.forEach(queue::addLast)
        }
        return seen
    }

    /** The building whose interior holds room [roomId]; null for rooms of no building (old worlds). */
    fun buildingOf(world: WorldState, roomId: String): Building? =
        world.outdoor?.buildings?.values?.firstOrNull { roomId in rooms(world, it) }

    /** Where the quick way back from room [roomId] leads: the map tile in front of its building's entrance. */
    fun exitTile(world: WorldState, roomId: String): Pair<Int, Int>? = buildingOf(world, roomId)?.doorTile()

    /**
     * How many new doors into the unknown a room generated now may have so the
     * complex stays within budget: the rooms it has, the new one, and every
     * other door that still leads into the unknown all count. [passing] is the
     * door being walked through (it leads to the new room); null when entering
     * from outside. Unlimited for rooms of no building.
     */
    fun newDoorsAllowed(world: WorldState, building: Building?, passing: Door?): Int {
        building ?: return Int.MAX_VALUE
        val rooms = rooms(world, building)
        val openElsewhere = rooms.mapNotNull(world.rooms::get).sumOf { room ->
            room.doors.count { it.targetRoomId == null && it !== passing }
        }
        return (budget(building) - rooms.size - 1 - openElsewhere).coerceAtLeast(0)
    }
}
