package com.appsonar.thellmadventure.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * JSON file store for the saves – same philosophy as in the other AppSonar
 * apps (leaner than a database), but ONE FILE PER SAVE: the AI-generated
 * worlds grow to hundreds of kilobytes, and the autosave after every action
 * should write only its own save. Writes are atomic (temp file + rename).
 * All access is synchronized: the StoryWeaver creates saves from a
 * background thread.
 */
object SaveStore {

    private var cache: MutableMap<String, GameSave>? = null

    /** Tests only: discards the in-memory cache, forces a reload. */
    internal fun resetForTest() {
        cache = null
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "saves").apply { mkdirs() }

    internal fun fileFor(context: Context, id: String): File =
        File(dir(context), "$id.json")

    private fun load(context: Context): MutableMap<String, GameSave> {
        cache?.let { return it }
        val loaded = LinkedHashMap<String, GameSave>()
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { f ->
            runCatching {
                val save = GameSave.fromJson(JSONObject(f.readText()))
                loaded[save.id] = save
            }
        }
        cache = loaded
        return loaded
    }

    private fun write(context: Context, save: GameSave) {
        val target = fileFor(context, save.id)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(save.toJson().toString())
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    @Synchronized
    fun getAll(context: Context): List<GameSave> =
        load(context).values.sortedByDescending { it.updatedAt }

    @Synchronized
    fun get(context: Context, id: String): GameSave? = load(context)[id]

    @Synchronized
    fun add(context: Context, save: GameSave) {
        load(context)[save.id] = save
        write(context, save)
    }

    /** Writes the save with a fresh timestamp – only its own file. */
    @Synchronized
    fun update(context: Context, save: GameSave) {
        save.updatedAt = System.currentTimeMillis()
        load(context)[save.id] = save
        write(context, save)
    }

    @Synchronized
    fun delete(context: Context, save: GameSave) {
        load(context).remove(save.id)
        fileFor(context, save.id).delete()
    }

    /** The newest save – for „Weiterspielen". */
    fun newest(context: Context): GameSave? = getAll(context).firstOrNull()
}
