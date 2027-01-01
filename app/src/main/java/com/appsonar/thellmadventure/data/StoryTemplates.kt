package com.appsonar.thellmadventure.data

import android.content.Context
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.world.Room
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * „Als neue Geschichte sichern": a snapshot of the currently manifested
 * world becomes a new, replayable starting template. The template keeps the
 * facts (the world's memory) and the layout so far, but discards dialogue
 * histories and play time – when starting from a template the game skips
 * the intake questions and story synthesis; undiscovered doors still
 * generate freshly, so that replays differ. The plot comes along with its
 * progress reset; elements bound in the discovered places stay bound,
 * unbound ones are placed anew.
 *
 * Templates are small and list-shaped – ONE file is enough here.
 */
object StoryTemplates {

    /** A stored template: name, timestamp and the cleaned save. */
    class Template(
        val id: String,
        val name: String,
        val savedAt: Long,
        val snapshot: JSONObject,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("name", name)
            put("savedAt", savedAt)
            put("snapshot", snapshot)
        }

        companion object {
            fun fromJson(json: JSONObject): Template? {
                val snapshot = json.optJSONObject("snapshot") ?: return null
                return Template(
                    id = json.optString("id", UUID.randomUUID().toString()),
                    name = json.optString("name", "Vorlage"),
                    savedAt = json.optLong("savedAt", System.currentTimeMillis()),
                    snapshot = snapshot,
                )
            }
        }
    }

    private var cache: MutableList<Template>? = null

    internal fun resetForTest() {
        cache = null
    }

    private fun file(context: Context): File = File(context.filesDir, "templates.json")

    private fun load(context: Context): MutableList<Template> {
        cache?.let { return it }
        val loaded = mutableListOf<Template>()
        val f = file(context)
        if (f.exists()) {
            runCatching {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { Template.fromJson(it)?.let(loaded::add) }
                }
            }
        }
        cache = loaded
        return loaded
    }

    private fun persist(context: Context) {
        val arr = JSONArray()
        load(context).forEach { arr.put(it.toJson()) }
        val target = file(context)
        val tmp = File(target.parentFile, "templates.json.tmp")
        tmp.writeText(arr.toString())
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    fun getAll(context: Context): List<Template> =
        load(context).sortedByDescending { it.savedAt }

    /**
     * A template can start a game only in the current save format: older
     * ones lack the outdoor map or the plot, or hold locks nothing opens.
     */
    fun isPlayable(template: Template): Boolean =
        template.snapshot.optJSONObject("world")?.optJSONObject("outdoor") != null &&
            template.snapshot.optInt("version", 1) >= GameSave.VERSION

    fun delete(context: Context, template: Template) {
        load(context).removeAll { it.id == template.id }
        persist(context)
    }

    /** Creates a cleaned template from the running save. */
    fun saveFrom(context: Context, save: GameSave, name: String): Template {
        val snapshot = cleanSnapshot(save)
        val template = Template(UUID.randomUUID().toString(), name, System.currentTimeMillis(), snapshot)
        load(context).add(template)
        persist(context)
        return template
    }

    /** Starts a new game from a template (fresh id, fresh play time). */
    fun newSaveFrom(template: Template, name: String): GameSave {
        val base = GameSave.fromJson(template.snapshot)
        return GameSave(
            id = UUID.randomUUID().toString(),
            name = name,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            playtimeMs = 0L,
            world = base.world,
            roomId = base.roomId,
            ptx = base.ptx,
            pty = base.pty,
            playerLook = base.playerLook,
            finished = false,
        )
    }

    /**
     * Deep copy via JSON, then cleaned: dialogue histories removed, play time
     * set to 0, not finished, player on a walkable start tile.
     */
    private fun cleanSnapshot(save: GameSave): JSONObject {
        val copy = GameSave.fromJson(save.toJson())
        PlotEngine.resetForReplay(copy)
        copy.dialogHistories.clear()
        copy.dialogCache.clear()
        copy.playtimeMs = 0L
        copy.finished = false
        val room = copy.world.room(copy.roomId)
        if (room != null) {
            val tile = startTile(room)
            copy.ptx = tile.first
            copy.pty = tile.second
        }
        return copy.toJson()
    }

    private fun startTile(room: Room): Pair<Int, Int> {
        for (ty in 0 until room.h) {
            for (tx in 0 until room.w) {
                if (room.walkable(tx, ty) && room.doorAt(tx, ty) == null) return tx to ty
            }
        }
        return room.w / 2 to room.h / 2
    }
}
