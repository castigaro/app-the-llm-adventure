package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.data.enumOrNull
import com.appsonar.thellmadventure.game.Pathfinder
import com.appsonar.thellmadventure.game.PlotNames
import com.appsonar.thellmadventure.world.BodyShape
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Headgear
import com.appsonar.thellmadventure.world.IconArchetype
import com.appsonar.thellmadventure.world.IconMaterial
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.MelodySpec
import com.appsonar.thellmadventure.world.Note
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.PROP_STATES
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Chord
import com.appsonar.thellmadventure.world.SLOT_COLORS
import com.appsonar.thellmadventure.world.Terrain
import com.appsonar.thellmadventure.world.Timbre
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * The gatekeeper between AI response and world state: checks against the fixed
 * vocabulary, clamps all sizes into the frame, enforces the back door to the
 * room of origin and ensures walkability. Unknown content is discarded,
 * invalid content set to defaults – the AI can create, but cannot break
 * anything.
 *
 * Hard errors (missing required parts) throw [ValidationException] BEFORE
 * the world state is touched – the caller uses the message for the
 * single retry with error feedback.
 */
object ContentValidator {

    class ValidationException(message: String) : Exception(message)

    // ---- Room ----------------------------------------------------------------

    /**
     * Builds a manifested room from an AI room response, including the
     * items and figures it contains, and enters everything into [world].
     * [origin] (room of origin + door passed through) enforces the back door.
     * [outsideId]/[outsideLabel] instead enforce a back door to the
     * outside (south wall) – for building interiors of the outdoor map.
     * [tags] say which plot elements this room may realise; doors and
     * containers are locked only as plot locks. [maxNewDoors] caps the doors
     * into the unknown (the building's room budget); the way back always stays.
     */
    fun buildRoom(
        json: JSONObject,
        world: WorldState,
        origin: Pair<Room, Door>? = null,
        outsideId: String? = null,
        outsideLabel: String = "Nach draußen",
        tags: PlanTags = PlanTags(),
        maxNewDoors: Int = Int.MAX_VALUE,
    ): Room {
        val w = json.optInt("breite", Limits.MIN_ROOM_W).coerceIn(Limits.MIN_ROOM_W, Limits.MAX_ROOM_W)
        val h = json.optInt("hoehe", Limits.MIN_ROOM_H).coerceIn(Limits.MIN_ROOM_H, Limits.MAX_ROOM_H)
        val room = Room(
            id = world.nextId("r"),
            name = json.optString("name").ifBlank { "Namenloser Raum" }.take(40),
            w = w,
            h = h,
            palette = enumOrNull<Palette>(json.optString("palette")) ?: Palette.STAHL,
        )
        tags.claim(json.optString("planId"), room.name, Slot.PLACE, room.id)

        // Doors: clamp, deduplicate, cap; their plan tags are claimed once the back door is fixed.
        val doorTags = HashMap<Door, String>()
        json.optJSONArray("tueren")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (room.doors.size >= Limits.MAX_DOORS) break
                val wall = enumOrNull<Wall>(t.optString("wand")) ?: continue
                val maxPos = if (wall == Wall.N || wall == Wall.S) w - 1 else h - 1
                val pos = t.optInt("pos", maxPos / 2).coerceIn(0, maxPos)
                if (room.doors.any { it.wall == wall && it.pos == pos }) continue
                val door = Door(
                    wall = wall,
                    pos = pos,
                    targetRoomId = null,
                    lockHint = t.optString("hinweis").takeIf { it.isNotBlank() && it != "null" }?.take(120),
                    label = t.optString("name").ifBlank { "Tür" }.take(24),
                )
                room.doors.add(door)
                doorTags[door] = t.optString("planId")
            }
        }

        // Enforce the back door (never locked – no trap): to the room of
        // origin on the opposite wall, or to the outside on the south wall.
        val back: Triple<Wall, String, String>? = when {
            origin != null -> Triple(opposite(origin.second.wall), origin.first.id, origin.first.name.take(24))
            outsideId != null -> Triple(Wall.S, outsideId, outsideLabel.take(24))
            else -> null
        }
        if (back != null) {
            val (backWall, backTarget, backLabel) = back
            val existing = room.doors.firstOrNull { it.wall == backWall }
            if (existing != null) {
                existing.targetRoomId = backTarget
                existing.locked = false
                existing.label = backLabel
            } else {
                if (room.doors.size >= Limits.MAX_DOORS) {
                    room.doors.removeAt(room.doors.size - 1)
                }
                val maxPos = if (backWall == Wall.N || backWall == Wall.S) w - 1 else h - 1
                room.doors.add(
                    Door(backWall, maxPos / 2, targetRoomId = backTarget, label = backLabel)
                )
            }
        }
        if (room.doors.isEmpty() && maxNewDoors > 0) {
            room.doors.add(Door(Wall.N, w / 2, targetRoomId = null, label = "Tür"))
        }
        // The building has room for only so many more rooms: doors tagged for the plot go first.
        val unexplored = room.doors.filter { it.targetRoomId == null }
        if (unexplored.size > maxNewDoors) {
            val keep = unexplored.sortedByDescending { !doorTags[it].isNullOrBlank() }.take(maxNewDoors).toSet()
            room.doors.removeAll { it.targetRoomId == null && it !in keep }
        }
        // Only a plot lock stays locked, and never the way back.
        room.doors.forEach { door ->
            val isBack = back != null && door.wall == back.first && door.targetRoomId == back.second
            door.locked = !isBack && door.targetRoomId == null &&
                tags.claim(doorTags[door], door.label, Slot.ENTRANCE_LOCK, world.doorKey(room.id, door)) != null
            if (!door.locked) door.lockHint = null
        }

        val doorTiles = room.doors.map { it.tile(room.w, room.h) }.toSet()

        // Props: vocabulary filter, tile clamping, discard collisions
        json.optJSONArray("requisiten")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (room.props.size >= Limits.MAX_PROPS) break
                val type = enumOrNull<PropType>(p.optString("typ")) ?: continue
                val tx = p.optInt("tx", 1).coerceIn(0, w - 1)
                val ty = p.optInt("ty", 1).coerceIn(0, h - 1)
                if (tx to ty in doorTiles) continue
                if (room.props.any { it.tx == tx && it.ty == ty }) continue
                val prop = Prop(
                    id = world.nextId("p"),
                    type = type,
                    tx = tx,
                    ty = ty,
                    name = p.optString("name").ifBlank { type.name.lowercase() }.take(40),
                    colorSlot = p.optInt("farbe", 0).coerceIn(0, SLOT_COLORS.size - 1),
                    blocksTile = p.optBoolean("blockiert", true),
                )
                fillProp(prop, p, world, tags)
                room.props.add(prop)
            }
        }

        // Figures
        json.optJSONArray("figuren")?.let { arr ->
            for (i in 0 until arr.length()) {
                if (room.npcIds.size >= Limits.MAX_NPCS) break
                val f = arr.optJSONObject(i) ?: continue
                val name = figureName(f, world, tags) ?: continue
                var tx = f.optInt("tx", w / 2).coerceIn(0, w - 1)
                var ty = f.optInt("ty", h / 2).coerceIn(0, h - 1)
                // Do not stand on doors or blocking props
                if (tx to ty in doorTiles || room.props.any { it.blocksTile && it.tx == tx && it.ty == ty }) {
                    val free = freeTile(room, doorTiles) ?: continue
                    tx = free.first
                    ty = free.second
                }
                val npc = buildNpc(f, name, room.id, tx, ty, world, tags)
                world.addNpc(npc)
                room.npcIds.add(npc.id)
            }
        }

        ensureConnectivity(room)
        return room
    }

    /**
     * All door tiles must be able to reach each other – the player must
     * never wall themselves in. If necessary, blocking props are made
     * walkable (starting from the back).
     */
    private fun ensureConnectivity(room: Room) {
        val doorTiles = room.doors.map { it.tile(room.w, room.h) }
        val start = doorTiles.firstOrNull() ?: return
        while (true) {
            val allReachable = doorTiles.drop(1).all { target ->
                target == start ||
                    Pathfinder.findPath(room.w, room.h, room::walkable, start, target).isNotEmpty()
            }
            if (allReachable) return
            val blocker = room.props.lastOrNull { it.blocksTile } ?: return
            blocker.blocksTile = false
        }
    }

    private fun freeTile(room: Room, doorTiles: Set<Pair<Int, Int>>): Pair<Int, Int>? {
        for (ty in 1 until room.h - 1) {
            for (tx in 1 until room.w - 1) {
                if (tx to ty !in doorTiles && room.walkable(tx, ty)) return tx to ty
            }
        }
        return null
    }

    private fun opposite(wall: Wall): Wall = when (wall) {
        Wall.N -> Wall.S
        Wall.S -> Wall.N
        Wall.W -> Wall.O
        Wall.O -> Wall.W
    }

    // ---- Outdoor parcel --------------------------------------------------------

    /**
     * Builds a manifested parcel at grid (gx,gy) from an AI parcel response
     * and enters it together with buildings/NPCs/items into world/outdoor:
     * clamp the terrain, repair seams to neighbors deterministically
     * (playability never depends on the AI) and ensure connectivity.
     */
    fun buildParcel(json: JSONObject, world: WorldState, gx: Int, gy: Int, tags: PlanTags = PlanTags()): Parcel {
        val outdoor = world.outdoor
            ?: throw ValidationException("Keine Außenkarte im Weltzustand")
        if (outdoor.parcelAt(gx, gy) != null) {
            throw ValidationException("Parzelle ($gx,$gy) existiert bereits")
        }
        val g = Limits.PARCEL
        val parcel = Parcel(
            id = world.nextId("g"),
            gx = gx,
            gy = gy,
            name = json.optString("name").ifBlank { "Unbenanntes Gebiet" }.take(40),
            palette = enumOrNull<Palette>(json.optString("palette")) ?: Palette.MOOS,
        )
        tags.claim(json.optString("planId"), parcel.name, Slot.PLACE, parcel.id)
        // Register early: seam repair and the connectivity check query the
        // map (outdoor.terrainAt/walkable) – for that the parcel must be in it.
        // From here on nothing throws; the parcel is never left half built.
        outdoor.addParcel(parcel)

        // 1. Terrain: pad/truncate rows, unknown symbols become grass.
        val rows = json.optJSONArray("gelaende")
        for (ly in 0 until g) {
            val row = rows?.optString(ly).orEmpty()
            for (lx in 0 until g) {
                val terrain = Terrain.fromSymbol(row.getOrNull(lx)) ?: Terrain.GRAS
                parcel.setTerrainLocal(lx, ly, terrain)
            }
        }

        // 2. Repair seams to existing neighbors (guarantee gates).
        repairSeams(parcel, outdoor)

        // 3. Enforce the minimum share of walkable terrain.
        enforceWalkableShare(parcel)

        // 4. Buildings: clamp the footprint (1 tile margin), discard overlaps.
        val doorTiles = mutableSetOf<Pair<Int, Int>>()
        json.optJSONArray("gebaeude")?.let { arr ->
            for (i in 0 until arr.length()) {
                if (parcel.buildingIds.size >= Limits.MAX_BUILDINGS) break
                val b = arr.optJSONObject(i) ?: continue
                val bw = b.optInt("breite", 2).coerceIn(2, 3)
                val bh = b.optInt("tiefe", 2).coerceIn(2, 3)
                // 1 tile margin, 2 at the bottom (door tile + margin) – blocks no gates.
                val lx = b.optInt("tx", 2).coerceIn(1, g - bw - 1)
                val ly = b.optInt("ty", 2).coerceIn(1, g - bh - 2)
                val created = Building(
                    id = world.nextId("b"),
                    name = b.optString("name").ifBlank { "Gebäude" }.take(30),
                    tx = parcel.originTx() + lx,
                    ty = parcel.originTy() + ly,
                    w = bw,
                    h = bh,
                    style = enumOrNull<BuildingStyle>(b.optString("stil")) ?: BuildingStyle.HAUS,
                    colorSlot = b.optInt("farbe", 6).coerceIn(0, SLOT_COLORS.size - 1),
                    lockHint = b.optString("hinweis").takeIf { it.isNotBlank() && it != "null" }?.take(120),
                )
                // Overlap with already placed buildings (incl. door tiles)?
                val occupied = outdoor.buildings.values.any { old ->
                    (created.tx until created.tx + created.w).any { x ->
                        (created.ty until created.ty + created.h + 1).any { y -> old.covers(x, y) || old.doorTile() == x to y }
                    }
                } || doorTiles.any { created.covers(it.first, it.second) }
                if (occupied) continue
                // Only a plot lock stays locked.
                created.locked = tags.claim(b.optString("planId"), created.name, Slot.ENTRANCE_LOCK, created.id) != null
                if (!created.locked) created.lockHint = null
                // Clear the entrance tile if the terrain blocks there.
                val dt = created.doorTile()
                if (outdoor.terrainAt(dt.first, dt.second)?.walkable != true) {
                    parcel.setTerrainLocal(dt.first - parcel.originTx(), dt.second - parcel.originTy(), Terrain.GRAS)
                }
                outdoor.buildings[created.id] = created
                parcel.buildingIds.add(created.id)
                doorTiles.add(dt)
            }
        }

        // 5. Props: vocabulary filter, local→global, discard collisions.
        json.optJSONArray("requisiten")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (parcel.props.size >= Limits.MAX_PROPS_PARCEL) break
                val type = enumOrNull<PropType>(p.optString("typ")) ?: continue
                val lx = p.optInt("tx", 1).coerceIn(0, g - 1)
                val ly = p.optInt("ty", 1).coerceIn(0, g - 1)
                val tx = parcel.originTx() + lx
                val ty = parcel.originTy() + ly
                if (parcel.terrainLocal(lx, ly).let { !it.walkable }) continue
                if (outdoor.buildings.values.any { it.covers(tx, ty) }) continue
                if (tx to ty in doorTiles) continue
                if (parcel.props.any { it.tx == tx && it.ty == ty }) continue
                val prop = Prop(
                    id = world.nextId("p"),
                    type = type,
                    tx = tx,
                    ty = ty,
                    name = p.optString("name").ifBlank { type.name.lowercase() }.take(40),
                    colorSlot = p.optInt("farbe", 0).coerceIn(0, SLOT_COLORS.size - 1),
                    blocksTile = p.optBoolean("blockiert", true),
                )
                fillProp(prop, p, world, tags)
                parcel.props.add(prop)
            }
        }

        // 6. Figures: on free walkable tiles, roomId = parcel id.
        json.optJSONArray("figuren")?.let { arr ->
            for (i in 0 until arr.length()) {
                if (parcel.npcIds.size >= Limits.MAX_NPCS_PARCEL) break
                val f = arr.optJSONObject(i) ?: continue
                val name = figureName(f, world, tags) ?: continue
                var tx = parcel.originTx() + f.optInt("tx", g / 2).coerceIn(0, g - 1)
                var ty = parcel.originTy() + f.optInt("ty", g / 2).coerceIn(0, g - 1)
                if (!tileFreeForNpc(parcel, outdoor, tx, ty, doorTiles)) {
                    val free = freeParcelTile(parcel, outdoor, doorTiles) ?: continue
                    tx = free.first
                    ty = free.second
                }
                val npc = buildNpc(f, name, parcel.id, tx, ty, world, tags)
                world.addNpc(npc)
                parcel.npcIds.add(npc.id)
            }
        }

        ensureParcelConnectivity(parcel, outdoor)
        return parcel
    }

    /**
     * Seam repair: where the neighbor is walkable along the shared edge, a
     * window of at least [GATE_WIDTH] contiguous tiles guarantees the
     * passage – if necessary, grass is cut on OUR side (existing parcels
     * are never changed; the player could be standing there). If the
     * neighbor's side is completely unwalkable, the seam stays closed.
     */
    private fun repairSeams(parcel: Parcel, outdoor: OutdoorMap) {
        val g = Limits.PARCEL
        // Direction: (dgx, dgy) → edge cells as (local cell, global neighbor cell)
        val directions = listOf(
            Triple(-1, 0) { k: Int -> (0 to k) to (parcel.originTx() - 1 to parcel.originTy() + k) },
            Triple(1, 0) { k: Int -> (g - 1 to k) to (parcel.originTx() + g to parcel.originTy() + k) },
            Triple(0, -1) { k: Int -> (k to 0) to (parcel.originTx() + k to parcel.originTy() - 1) },
            Triple(0, 1) { k: Int -> (k to g - 1) to (parcel.originTx() + k to parcel.originTy() + g) },
        )
        directions.forEach { (dgx, dgy, cell) ->
            outdoor.parcelAt(parcel.gx + dgx, parcel.gy + dgy) ?: return@forEach
            val neighborWalkable = BooleanArray(g) { k ->
                val (_, neighbor) = cell(k)
                outdoor.terrainAt(neighbor.first, neighbor.second)?.walkable == true &&
                    outdoor.buildings.values.none { it.covers(neighbor.first, neighbor.second) }
            }
            val ourWalkable = BooleanArray(g) { k ->
                val (local, _) = cell(k)
                parcel.terrainLocal(local.first, local.second).walkable
            }
            // Is there already a shared gate of sufficient width?
            if (maxRun(BooleanArray(g) { neighborWalkable[it] && ourWalkable[it] }) >= GATE_WIDTH) return@forEach
            // Best window: GATE_WIDTH contiguous walkable neighbor cells,
            // as central as possible. No such window → neighbor side closed, seam stays closed.
            val window = (0..g - GATE_WIDTH)
                .filter { start -> (start until start + GATE_WIDTH).all { neighborWalkable[it] } }
                .minByOrNull { Math.abs(it + GATE_WIDTH / 2 - g / 2) }
                ?: return@forEach
            for (k in window until window + GATE_WIDTH) {
                val (local, _) = cell(k)
                if (!parcel.terrainLocal(local.first, local.second).walkable) {
                    parcel.setTerrainLocal(local.first, local.second, Terrain.GRAS)
                }
            }
        }
    }

    private fun maxRun(values: BooleanArray): Int {
        var best = 0
        var runLength = 0
        values.forEach { value ->
            runLength = if (value) runLength + 1 else 0
            if (runLength > best) best = runLength
        }
        return best
    }

    /** Turns unwalkable terrain into grass (starting from the back) until the minimum share is met. */
    private fun enforceWalkableShare(parcel: Parcel) {
        val g = Limits.PARCEL
        val total = g * g
        val minimum = (total * Limits.MIN_WALKABLE_SHARE).toInt()
        var walkable = (0 until total).count {
            Terrain.fromSymbol(parcel.terrain[it])?.walkable == true
        }
        var index = total - 1
        while (walkable < minimum && index >= 0) {
            if (Terrain.fromSymbol(parcel.terrain[index])?.walkable != true) {
                parcel.terrain[index] = Terrain.GRAS.symbol
                walkable++
            }
            index--
        }
    }

    private fun tileFreeForNpc(
        parcel: Parcel,
        outdoor: OutdoorMap,
        tx: Int,
        ty: Int,
        doorTiles: Set<Pair<Int, Int>>,
    ): Boolean {
        val lx = tx - parcel.originTx()
        val ly = ty - parcel.originTy()
        if (!parcel.terrainLocal(lx, ly).walkable) return false
        if (outdoor.buildings.values.any { it.covers(tx, ty) }) return false
        if (tx to ty in doorTiles) return false
        return parcel.props.none { it.blocksTile && it.tx == tx && it.ty == ty }
    }

    private fun freeParcelTile(
        parcel: Parcel,
        outdoor: OutdoorMap,
        doorTiles: Set<Pair<Int, Int>>,
    ): Pair<Int, Int>? {
        val g = Limits.PARCEL
        for (ly in 1 until g - 1) {
            for (lx in 1 until g - 1) {
                val tx = parcel.originTx() + lx
                val ty = parcel.originTy() + ly
                if (tileFreeForNpc(parcel, outdoor, tx, ty, doorTiles)) return tx to ty
            }
        }
        return null
    }

    /**
     * Parcel connectivity: all anchors (seam gates + building doors + the
     * walkable parcel center) must be able to reach each other. The center
     * counts too, so that the interior (where props and, if necessary, the
     * goal object end up) is never isolated behind a water or rock wall.
     * First, terrain is cut to grass if necessary (L-path), then, as in
     * rooms, blocking props are made walkable.
     */
    private fun ensureParcelConnectivity(parcel: Parcel, outdoor: OutdoorMap) {
        val anchors = (anchorTiles(parcel, outdoor) + listOfNotNull(centerTile(parcel))).distinct()
        if (anchors.size < 2) return
        val start = anchors.first()

        // Phase 1: terrain. Walkability without props (those get degraded).
        fun terrainWalkable(tx: Int, ty: Int): Boolean {
            val terrain = outdoor.terrainAt(tx, ty) ?: return false
            return terrain.walkable && outdoor.buildings.values.none { it.covers(tx, ty) }
        }
        val b = outdoor.bounds()
        anchors.drop(1).forEach { goalTile ->
            if (Pathfinder.findPath(b[0], b[1], b[2], b[3], ::terrainWalkable, start, goalTile).isEmpty()) {
                carvePath(parcel, outdoor, start, goalTile)
            }
        }

        // Phase 2: degrade the blocking props of this parcel.
        while (true) {
            val allReachable = anchors.drop(1).all { goalTile ->
                goalTile == start ||
                    Pathfinder.findPath(b[0], b[1], b[2], b[3], outdoor::walkable, start, goalTile).isNotEmpty()
            }
            if (allReachable) return
            val blocker = parcel.props.lastOrNull { it.blocksTile } ?: return
            blocker.blocksTile = false
        }
    }

    /** Seam gates (edge tiles walkable on both sides) + building doors of the parcel. */
    private fun anchorTiles(parcel: Parcel, outdoor: OutdoorMap): List<Pair<Int, Int>> {
        val g = Limits.PARCEL
        val anchors = mutableListOf<Pair<Int, Int>>()
        parcel.buildingIds.mapNotNull { outdoor.buildings[it] }.forEach { anchors.add(it.doorTile()) }
        for (ly in 0 until g) {
            for (lx in 0 until g) {
                if (lx != 0 && lx != g - 1 && ly != 0 && ly != g - 1) continue
                val tx = parcel.originTx() + lx
                val ty = parcel.originTy() + ly
                if (!parcel.terrainLocal(lx, ly).walkable) continue
                val neighbors = listOf(tx - 1 to ty, tx + 1 to ty, tx to ty - 1, tx to ty + 1)
                val gate = neighbors.any { (nx, ny) ->
                    outdoor.parcelForTile(nx, ny) != null &&
                        outdoor.parcelForTile(nx, ny) !== parcel &&
                        outdoor.terrainAt(nx, ny)?.walkable == true
                }
                if (gate) anchors.add(tx to ty)
            }
        }
        return anchors
    }

    /** The walkable tile closest to the parcel center (global). */
    private fun centerTile(parcel: Parcel): Pair<Int, Int>? {
        val g = Limits.PARCEL
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (ly in 0 until g) {
            for (lx in 0 until g) {
                if (!parcel.terrainLocal(lx, ly).walkable) continue
                val dist = Math.abs(lx - g / 2) + Math.abs(ly - g / 2)
                if (dist < bestDist) {
                    bestDist = dist
                    best = parcel.originTx() + lx to parcel.originTy() + ly
                }
            }
        }
        return best
    }

    /** Cuts an L-path of grass through THIS parcel (x first, then y). */
    private fun carvePath(parcel: Parcel, outdoor: OutdoorMap, from: Pair<Int, Int>, dest: Pair<Int, Int>) {
        fun carve(tx: Int, ty: Int) {
            val lx = tx - parcel.originTx()
            val ly = ty - parcel.originTy()
            if (lx !in 0 until Limits.PARCEL || ly !in 0 until Limits.PARCEL) return
            if (outdoor.buildings.values.any { it.covers(tx, ty) }) return
            if (!parcel.terrainLocal(lx, ly).walkable) parcel.setTerrainLocal(lx, ly, Terrain.GRAS)
        }
        var x = from.first
        var y = from.second
        while (x != dest.first) {
            x += if (dest.first > x) 1 else -1
            carve(x, y)
        }
        while (y != dest.second) {
            y += if (dest.second > y) 1 else -1
            carve(x, y)
        }
    }

    /** Minimum width of a seam gate in tiles. */
    private const val GATE_WIDTH = 3

    // ---- Props, figures and plot tags --------------------------------------------

    /**
     * States, contents and plot tags of a new prop. A container tagged as a
     * plot lock is locked and empty – the engine puts its content in; every
     * other prop is open, whatever the AI said.
     */
    private fun fillProp(prop: Prop, json: JSONObject, world: WorldState, tags: PlanTags) {
        json.optJSONObject("zustaende")?.let { z ->
            z.keys().forEach { key ->
                if (key in PROP_STATES && key != LOCKED && z.optBoolean(key, false)) prop.states[key] = true
            }
        }
        val tag = json.optString("planId")
        if (tags.claim(tag, prop.name, Slot.CONTAINER_LOCK, prop.id) != null) {
            prop.states[LOCKED] = true
            return
        }
        tags.claim(tag, prop.name, Slot.OBJECT, prop.id)
        val itemJson = json.opt("enthaeltItem")
        val item = ResponseReader.item(itemJson, world) ?: return
        val planId = tags.claim((itemJson as? JSONObject)?.optString("planId"), item.name, Slot.ITEM, item.id)
        if (planId != null) {
            item.name = tags.placement(planId)?.name?.take(40) ?: item.name
        } else {
            if (tags.isReserved(item.name)) return
            item.name = distinctName(world.items.values.map { it.name }, item.name, 40)
        }
        item.holder = Item.holderProp(prop.id)
        prop.itemId = item.id
        world.addItem(item)
    }

    /** The name of a new figure, null if a filler would take a plot name; a repeated name gets a numeral. */
    private fun figureName(json: JSONObject, world: WorldState, tags: PlanTags): String? {
        val name = json.optString("name").ifBlank { "Fremde" }.take(30)
        val tag = json.optString("planId").trim().uppercase()
        val requested = tags.placements.any {
            it.slot == Slot.FIGURE && it.planId !in tags.placed &&
                (it.planId == tag || PlotNames.normalize(it.name) == PlotNames.normalize(name))
        }
        if (requested) return name
        if (tags.isReserved(name)) return null
        return distinctName(world.npcs.values.map { it.name }, name, 30)
    }

    private fun buildNpc(
        json: JSONObject,
        name: String,
        placeId: String,
        tx: Int,
        ty: Int,
        world: WorldState,
        tags: PlanTags,
    ): Npc {
        val id = world.nextId("n")
        val planName = tags.claim(json.optString("planId"), name, Slot.FIGURE, id)?.let { tags.placement(it)?.name }
        val role = json.optString("rolle").ifBlank { "Bewohner" }.take(40)
        val finalName = (planName ?: name).take(30)
        return Npc(
            id = id,
            name = finalName,
            roomId = placeId,
            tx = tx,
            ty = ty,
            look = buildLook(json.optJSONObject("aussehen")),
            characterCard = characterCard(json.optString("charakterkarte"), finalName, role),
            role = role,
        )
    }

    /** [name], or – if [existing] already has it – the name with the next free numeral ("Kerze II"). */
    fun distinctName(existing: Collection<String>, name: String, maxLength: Int): String {
        val taken = existing.map { PlotNames.normalize(it) }.toSet()
        if (PlotNames.normalize(name) !in taken) return name
        return NUMERALS.asSequence()
            .map { "${name.take(maxLength - it.length - 1)} $it" }
            .firstOrNull { PlotNames.normalize(it) !in taken } ?: name
    }

    /** The AI's character card, or a plain fallback if it is too short or only an id. */
    fun characterCard(card: String, name: String, role: String): String {
        val text = card.trim()
        if (text.length >= MIN_CARD_LENGTH && !ID_ONLY.matches(text.trimEnd('.'))) return text.take(400)
        return "$name, $role. Wortkarg, aber freundlich; erzählt nur, was zu dieser Welt und ihrer Geschichte passt."
    }

    private const val LOCKED = "verschlossen"
    private val NUMERALS = listOf("II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X") + (11..99).map { it.toString() }
    private const val MIN_CARD_LENGTH = 20
    private val ID_ONLY = Regex("""[A-Za-z]{1,2}\d{1,4}""")

    // ---- Items, looks, melodies -----------------------------------------------

    /** Builds an item (without holder assignment). Null if the name is missing. */
    fun buildItem(json: JSONObject, world: WorldState): Item? {
        val name = json.optString("name").takeIf { it.isNotBlank() } ?: return null
        return Item(
            id = world.nextId("i"),
            name = name.take(40),
            description = json.optString("beschreibung").take(160),
            icon = buildIcon(json.optJSONObject("icon"), name),
        )
    }

    fun buildIcon(json: JSONObject?, fallbackName: String): IconSpec {
        if (json == null) return IconSpec.derived(fallbackName)
        val motif = enumOrNull<IconArchetype>(json.optString("motiv"))
            ?: return IconSpec.derived(fallbackName)
        return IconSpec(
            colorIdx = json.optInt("farbe", 0).coerceIn(0, SLOT_COLORS.size - 1),
            motif = motif,
            material = enumOrNull<IconMaterial>(json.optString("material")) ?: IconMaterial.EISEN,
            glows = json.optBoolean("leuchtet", false),
            worn = json.optBoolean("abgenutzt", false),
        )
    }

    fun buildLook(json: JSONObject?): Look {
        if (json == null) return Look()
        return Look(
            body = enumOrNull<BodyShape>(json.optString("koerper")) ?: BodyShape.TRAPEZ,
            colorA = json.optInt("farbeA", 0).coerceIn(0, SLOT_COLORS.size - 1),
            colorB = json.optInt("farbeB", 3).coerceIn(0, SLOT_COLORS.size - 1),
            headgear = enumOrNull<Headgear>(json.optString("kopf")) ?: Headgear.KEINE,
        )
    }

    /** Clamps an AI melody into the frame; null if the structure is unusable. */
    fun buildMelody(json: JSONObject?, world: WorldState): MelodySpec? {
        if (json == null) return null
        val chords = mutableListOf<Chord>()
        json.optJSONArray("akkorde")?.let { arr ->
            for (i in 0 until arr.length()) {
                enumOrNull<Chord>(arr.optString(i))?.let(chords::add)
            }
        }
        if (chords.isEmpty()) return null
        val bass = mutableListOf<Int>()
        json.optJSONArray("bass")?.let { arr ->
            for (i in 0 until arr.length()) bass.add(arr.optInt(i, 48).coerceIn(36, 72))
        }
        val melody = mutableListOf<Note>()
        json.optJSONArray("melodie")?.let { arr ->
            for (i in 0 until arr.length()) {
                if (melody.size >= 64) break
                val note = Note.fromJson(arr.optJSONArray(i)) ?: continue
                val midi = if (note.midi == 0) 0 else note.midi.coerceIn(48, 84)
                melody.add(Note(midi, note.duration))
            }
        }
        return MelodySpec(
            id = world.nextId("m"),
            tempoBpm = json.optInt("tempo", 84).coerceIn(60, 120),
            timbre = enumOrNull<Timbre>(json.optString("klang")) ?: Timbre.WEICH,
            chords = chords.take(8),
            bass = bass.take(8),
            melody = melody,
        )
    }
}
