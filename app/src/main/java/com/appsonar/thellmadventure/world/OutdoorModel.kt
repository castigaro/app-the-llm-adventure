package com.appsonar.thellmadventure.world

import org.json.JSONArray
import org.json.JSONObject

/**
 * The contiguous outdoor world: a global tile grid of 12×12 [Parcel]
 * parcels that grows when fog edges are uncovered. All positions
 * (player, props, figures, buildings) are GLOBAL tiles – the start
 * parcel (0,0) occupies tiles 0..11, its western neighbor −12..−1.
 * As a result there are no seam special cases at all: one walkable(tx,ty)
 * lambda over the whole map suffices for pathfinding, hit tests and paint order.
 *
 * Buildings lead via [Building.targetRoomId] into normal [Room] interiors –
 * the existing room flow stays unchanged there.
 */

/** A 12×12 parcel of the outdoor world. Props/figures in GLOBAL tiles. */
class Parcel(
    val id: String,
    val gx: Int,
    val gy: Int,
    var name: String,
    var palette: Palette = Palette.MOOS,
    /** Terrain symbols (see [Terrain.symbol]), index = ly * PARCEL + lx. */
    val terrain: CharArray = CharArray(Limits.PARCEL * Limits.PARCEL) { Terrain.GRAS.symbol },
    val props: MutableList<Prop> = mutableListOf(),
    val buildingIds: MutableList<String> = mutableListOf(),
    val npcIds: MutableList<String> = mutableListOf(),
    var melodyId: String? = null,
) {

    /** Terrain at a LOCAL tile (0..11); GRAS outside of it (defensive). */
    fun terrainLocal(lx: Int, ly: Int): Terrain {
        if (lx !in 0 until Limits.PARCEL || ly !in 0 until Limits.PARCEL) return Terrain.GRAS
        return Terrain.fromSymbol(terrain[ly * Limits.PARCEL + lx]) ?: Terrain.GRAS
    }

    fun setTerrainLocal(lx: Int, ly: Int, t: Terrain) {
        if (lx !in 0 until Limits.PARCEL || ly !in 0 until Limits.PARCEL) return
        terrain[ly * Limits.PARCEL + lx] = t.symbol
    }

    /** Global tile of the top left parcel corner. */
    fun originTx(): Int = gx * Limits.PARCEL
    fun originTy(): Int = gy * Limits.PARCEL

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("gx", gx)
        put("gy", gy)
        put("name", name)
        put("palette", palette.name)
        put("terrain", JSONArray().also { arr ->
            for (ly in 0 until Limits.PARCEL) {
                arr.put(String(terrain, ly * Limits.PARCEL, Limits.PARCEL))
            }
        })
        put("props", JSONArray().also { arr -> props.forEach { arr.put(it.toJson()) } })
        put("buildingIds", JSONArray().also { arr -> buildingIds.forEach { arr.put(it) } })
        put("npcIds", JSONArray().also { arr -> npcIds.forEach { arr.put(it) } })
        put("melodyId", melodyId ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject): Parcel? {
            val id = json.optString("id")
            if (id.isBlank()) return null
            val parcel = Parcel(
                id = id,
                gx = json.optInt("gx", 0),
                gy = json.optInt("gy", 0),
                name = json.optString("name", "Gebiet"),
                palette = com.appsonar.thellmadventure.data.enumOrNull<Palette>(json.optString("palette"))
                    ?: Palette.MOOS,
                melodyId = json.optString("melodyId").takeIf { it.isNotBlank() && it != "null" },
            )
            json.optJSONArray("terrain")?.let { arr ->
                for (ly in 0 until Limits.PARCEL) {
                    val row = arr.optString(ly)
                    for (lx in 0 until Limits.PARCEL) {
                        val t = Terrain.fromSymbol(row.getOrNull(lx)) ?: Terrain.GRAS
                        parcel.terrain[ly * Limits.PARCEL + lx] = t.symbol
                    }
                }
            }
            json.optJSONArray("props")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Prop.fromJson(it)?.let(parcel.props::add) }
                }
            }
            json.optJSONArray("buildingIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(parcel.buildingIds::add)
                }
            }
            json.optJSONArray("npcIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(parcel.npcIds::add)
                }
            }
            return parcel
        }
    }
}

/**
 * A building on the map. [targetRoomId] null = the interior has not been
 * generated yet (the AI creates it on first entry). The door sits centered on
 * the south front; [doorTile] is the walkable tile IN FRONT of it.
 */
class Building(
    val id: String,
    var name: String,
    val tx: Int,
    val ty: Int,
    val w: Int,
    val h: Int,
    var style: BuildingStyle = BuildingStyle.HAUS,
    var colorSlot: Int = 6,
    var targetRoomId: String? = null,
    var locked: Boolean = false,
    var lockHint: String? = null,
) {

    /** The walkable entrance tile in front of the south front. */
    fun doorTile(): Pair<Int, Int> = tx + w / 2 to ty + h

    /** true if the global tile is occupied by the footprint. */
    fun covers(x: Int, y: Int): Boolean = x in tx until tx + w && y in ty until ty + h

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("tx", tx)
        put("ty", ty)
        put("w", w)
        put("h", h)
        put("stil", style.name)
        put("colorSlot", colorSlot)
        put("target", targetRoomId ?: JSONObject.NULL)
        put("locked", locked)
        put("lockHint", lockHint ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject): Building? {
            val id = json.optString("id")
            if (id.isBlank()) return null
            return Building(
                id = id,
                name = json.optString("name", "Gebäude"),
                tx = json.optInt("tx", 0),
                ty = json.optInt("ty", 0),
                w = json.optInt("w", 2).coerceIn(2, 3),
                h = json.optInt("h", 2).coerceIn(2, 3),
                style = com.appsonar.thellmadventure.data.enumOrNull<BuildingStyle>(json.optString("stil"))
                    ?: BuildingStyle.HAUS,
                colorSlot = json.optInt("colorSlot", 6).coerceIn(0, SLOT_COLORS.size - 1),
                targetRoomId = json.optString("target").takeIf { it.isNotBlank() && it != "null" },
                locked = json.optBoolean("locked", false),
                lockHint = json.optString("lockHint").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

/** The growing outdoor map: parcels in the grid plus all buildings. */
class OutdoorMap {

    val parcels = LinkedHashMap<String, Parcel>()
    val buildings = LinkedHashMap<String, Building>()

    private val byGrid = HashMap<Pair<Int, Int>, Parcel>()

    fun addParcel(parcel: Parcel) {
        parcels[parcel.id] = parcel
        byGrid[parcel.gx to parcel.gy] = parcel
    }

    fun parcelAt(gx: Int, gy: Int): Parcel? = byGrid[gx to gy]

    fun parcelForTile(tx: Int, ty: Int): Parcel? =
        parcelAt(Math.floorDiv(tx, Limits.PARCEL), Math.floorDiv(ty, Limits.PARCEL))

    /** Terrain at a GLOBAL tile; null = fog (the parcel does not exist). */
    fun terrainAt(tx: Int, ty: Int): Terrain? {
        val parcel = parcelForTile(tx, ty) ?: return null
        return parcel.terrainLocal(
            Math.floorMod(tx, Limits.PARCEL),
            Math.floorMod(ty, Limits.PARCEL),
        )
    }

    /** Walkable: walkable terrain, no building body, no blocking prop. */
    fun walkable(tx: Int, ty: Int): Boolean {
        val terrain = terrainAt(tx, ty) ?: return false
        if (!terrain.walkable) return false
        if (buildings.values.any { it.covers(tx, ty) }) return false
        val prop = propAt(tx, ty)
        return prop == null || !prop.blocksTile
    }

    /** Building whose footprint occupies the tile (for tapping). */
    fun buildingAt(tx: Int, ty: Int): Building? =
        buildings.values.firstOrNull { it.covers(tx, ty) }

    /** Building whose entrance tile this is (entered when standing on it). */
    fun buildingDoorAt(tx: Int, ty: Int): Building? =
        buildings.values.firstOrNull { it.doorTile() == tx to ty }

    fun propAt(tx: Int, ty: Int): Prop? =
        parcelForTile(tx, ty)?.props?.firstOrNull { it.tx == tx && it.ty == ty }

    /**
     * Fog edge check: if (tx,ty) is a walkable edge tile with NO parcel
     * behind it, the missing neighbor grid cell (gx,gy) is returned.
     */
    fun frontierAt(tx: Int, ty: Int): Pair<Int, Int>? {
        val parcel = parcelForTile(tx, ty) ?: return null
        if (!walkable(tx, ty)) return null
        val lx = Math.floorMod(tx, Limits.PARCEL)
        val ly = Math.floorMod(ty, Limits.PARCEL)
        val candidates = listOfNotNull(
            if (lx == 0) parcel.gx - 1 to parcel.gy else null,
            if (lx == Limits.PARCEL - 1) parcel.gx + 1 to parcel.gy else null,
            if (ly == 0) parcel.gx to parcel.gy - 1 else null,
            if (ly == Limits.PARCEL - 1) parcel.gx to parcel.gy + 1 else null,
        )
        return candidates.firstOrNull { (gx, gy) -> parcelAt(gx, gy) == null }
    }

    /** Tile bounds of all parcels: [minTx, minTy, maxTxExcl, maxTyExcl]. */
    fun bounds(): IntArray {
        if (parcels.isEmpty()) return intArrayOf(0, 0, Limits.PARCEL, Limits.PARCEL)
        val minGx = parcels.values.minOf { it.gx }
        val maxGx = parcels.values.maxOf { it.gx }
        val minGy = parcels.values.minOf { it.gy }
        val maxGy = parcels.values.maxOf { it.gy }
        return intArrayOf(
            minGx * Limits.PARCEL,
            minGy * Limits.PARCEL,
            (maxGx + 1) * Limits.PARCEL,
            (maxGy + 1) * Limits.PARCEL,
        )
    }

    fun allProps(): Sequence<Prop> = parcels.values.asSequence().flatMap { it.props.asSequence() }

    fun toJson(): JSONObject = JSONObject().apply {
        put("parcels", JSONArray().also { arr -> parcels.values.forEach { arr.put(it.toJson()) } })
        put("buildings", JSONArray().also { arr -> buildings.values.forEach { arr.put(it.toJson()) } })
    }

    companion object {
        fun fromJson(json: JSONObject?): OutdoorMap? {
            if (json == null) return null
            val map = OutdoorMap()
            json.optJSONArray("parcels")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Parcel.fromJson(it)?.let(map::addParcel) }
                }
            }
            json.optJSONArray("buildings")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj ->
                        Building.fromJson(obj)?.let { map.buildings[it.id] = it }
                    }
                }
            }
            return map
        }
    }
}
