package com.appsonar.thellmadventure.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Turns a save into a readable JSON file for the player to keep or share. */
object SaveExport {

    private val UNSAFE = Regex("""[^\p{L}\p{N}_-]+""")

    /** File name like "the-llm-adventure-Die-Pirateninsel-20270101-1830.json". */
    fun fileName(saveName: String, atMillis: Long): String {
        val name = saveName.replace(UNSAFE, "-").trim('-').take(40).ifEmpty { "spielstand" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date(atMillis))
        return "the-llm-adventure-$name-$stamp.json"
    }

    /** The complete save in the storage format, indented for reading. */
    fun json(save: GameSave): String = save.toJson().toString(2)
}
