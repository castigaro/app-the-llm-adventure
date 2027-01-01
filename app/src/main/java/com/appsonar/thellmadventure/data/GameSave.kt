package com.appsonar.thellmadventure.data

import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One message in the dialogue history with a character. */
class DialogMessage(
    val role: String, // ROLE_PLAYER or ROLE_NPC
    val text: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("role", role)
        put("text", text)
    }

    companion object {
        const val ROLE_PLAYER = "player"
        const val ROLE_NPC = "npc"

        fun fromJson(json: JSONObject) = DialogMessage(
            role = json.optString("role", ROLE_PLAYER),
            text = json.optString("text"),
        )
    }
}

/**
 * A figure's answer to one choice, kept so that the same choice in the same
 * stage gets the same answer. [knowledge] are the plot knowledge ids it
 * revealed – repeating them is harmless.
 */
class CachedTurn(val say: String, val options: List<String>, val knowledge: List<String>) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("say", say)
        put("options", JSONArray(options))
        put("knowledge", JSONArray(knowledge))
    }

    companion object {
        fun fromJson(json: JSONObject): CachedTurn {
            fun strings(name: String) = json.optJSONArray(name)?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
            return CachedTurn(json.optString("say"), strings("options"), strings("knowledge"))
        }
    }
}

/**
 * A complete save: the manifested world plus player position, appearance,
 * dialogue histories and metadata. Unlike Kap-Krakenzahn there is no seed –
 * the world created by the AI is itself saved, because it cannot be
 * reconstructed from anything.
 *
 * [roomId] == [PLACE_OUTDOORS] means: the player stands on the outdoor map,
 * and [ptx]/[pty] are then GLOBAL map tiles. In interiors they are local
 * room tiles as before.
 */
class GameSave(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var playtimeMs: Long = 0L,
    val world: WorldState = WorldState(),
    var roomId: String = "",
    var ptx: Int = 1,
    var pty: Int = 1,
    val playerLook: Look = Look(),
    val dialogHistories: MutableMap<String, MutableList<DialogMessage>> = mutableMapOf(),
    /** Figure turns by "figure|stage|choice" – the same choice gets the same answer. */
    val dialogCache: MutableMap<String, CachedTurn> = mutableMapOf(),
    var finished: Boolean = false,
    // One-time hint as soon as the world gets large (requests grow with it).
    var growthHintShown: Boolean = false,
    /** Save format; saves < [VERSION] are shown as the old format and cannot be continued. */
    var version: Int = VERSION,
) {

    fun historyFor(npcId: String): MutableList<DialogMessage> =
        dialogHistories.getOrPut(npcId) { mutableListOf() }

    /** Deep copy with a new id – basis for manual save clones. */
    fun cloneAs(newName: String): GameSave {
        val copy = fromJson(toJson())
        return GameSave(
            id = UUID.randomUUID().toString(),
            name = newName,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            playtimeMs = copy.playtimeMs,
            world = copy.world,
            roomId = copy.roomId,
            ptx = copy.ptx,
            pty = copy.pty,
            playerLook = copy.playerLook,
            dialogHistories = copy.dialogHistories,
            dialogCache = copy.dialogCache,
            finished = copy.finished,
            growthHintShown = copy.growthHintShown,
            version = copy.version,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("playtimeMs", playtimeMs)
        put("world", world.toJson())
        put("roomId", roomId)
        put("ptx", ptx)
        put("pty", pty)
        put("playerLook", playerLook.toJson())
        put("dialogHistories", JSONObject().also { obj ->
            dialogHistories.forEach { (npcId, messages) ->
                obj.put(npcId, JSONArray().also { arr -> messages.forEach { arr.put(it.toJson()) } })
            }
        })
        put("dialogCache", JSONObject().also { obj -> dialogCache.forEach { (key, turn) -> obj.put(key, turn.toJson()) } })
        put("finished", finished)
        put("growthHintShown", growthHintShown)
        put("version", version)
    }

    companion object {
        /**
         * Current format. 1 = rooms only, 2 = outdoor map, 3 = plot ("roter
         * Faden"), 4 = locks only as plot locks (AI locks of 3 can never open).
         */
        const val VERSION = 4

        /** roomId value when the player stands on the outdoor map. */
        const val PLACE_OUTDOORS = "draussen"

        fun fromJson(json: JSONObject): GameSave {
            val save = GameSave(
                id = json.optString("id", UUID.randomUUID().toString()),
                name = json.optString("name"),
                createdAt = json.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = json.optLong("updatedAt", System.currentTimeMillis()),
                playtimeMs = json.optLong("playtimeMs", 0L),
                world = json.optJSONObject("world")?.let { WorldState.fromJson(it) } ?: WorldState(),
                roomId = json.optString("roomId"),
                ptx = json.optInt("ptx", 1),
                pty = json.optInt("pty", 1),
                playerLook = Look.fromJson(json.optJSONObject("playerLook")),
                finished = json.optBoolean("finished", false),
                growthHintShown = json.optBoolean("growthHintShown", false),
                // Missing version = save from before the outdoor world.
                version = json.optInt("version", 1),
            )
            json.optJSONObject("dialogCache")?.let { obj ->
                obj.keys().forEach { key -> obj.optJSONObject(key)?.let { save.dialogCache[key] = CachedTurn.fromJson(it) } }
            }
            json.optJSONObject("dialogHistories")?.let { obj ->
                obj.keys().forEach { npcId ->
                    val arr = obj.optJSONArray(npcId) ?: return@forEach
                    val messages = save.historyFor(npcId)
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { messages.add(DialogMessage.fromJson(it)) }
                    }
                }
            }
            return save
        }
    }
}
