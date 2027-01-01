package com.appsonar.thellmadventure.gen

/**
 * Cleans AI text shown to the player of internal world IDs such as "n6" or
 * "b9", which the model sometimes copies from the state digest.
 */
object PlayerText {

    /** World IDs: one prefix letter from `WorldState.nextId` plus a counter. */
    private const val ID = """[bcfgimnprs]\d{1,4}"""
    private const val EDGE = """[\p{L}\p{N}_-]"""

    private val ID_LIST_IN_PARENS = Regex("""\s*\(\s*$ID(?:\s*,\s*$ID)*\s*\)""")
    private val LONE_ID = Regex("""\s*(?<!$EDGE)$ID(?!$EDGE)""")
    private val SPACE_BEFORE_PUNCTUATION = Regex("""\s+([,.!?;:])""")
    private val SPACES = Regex(""" {2,}""")

    fun withoutIds(text: String): String = text
        .replace(ID_LIST_IN_PARENS, "")
        .replace(LONE_ID, "")
        .replace(SPACE_BEFORE_PUNCTUATION, "$1")
        .replace(SPACES, " ")
        .trim()
}
