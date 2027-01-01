package com.appsonar.thellmadventure.game

/**
 * Compares names of plan elements with names in the world. While an element
 * is not bound to a world id, the [PlotEngine] recognises it by its name –
 * the place builders are asked to introduce plot elements under exactly
 * that name, so "Die alte Laterne" and "Alte Laterne" must be the same.
 */
object PlotNames {

    private val ARTICLES = setOf(
        "der", "die", "das", "den", "dem", "des",
        "ein", "eine", "einen", "einem", "einer", "eines",
    )

    /** Lower case, words only, without leading articles. */
    fun normalize(name: String): String {
        val words = name.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        return words.dropWhile { it in ARTICLES }.joinToString(" ")
    }

    /** Exact after [normalize], or one name contains the other as whole words (at least 4 letters). */
    fun matches(planName: String, worldName: String?): Boolean {
        if (worldName.isNullOrBlank()) return false
        val a = normalize(planName)
        val b = normalize(worldName)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 4 && " $long ".contains(" $short ")
    }
}
