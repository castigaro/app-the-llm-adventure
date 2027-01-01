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

    /**
     * Exact after [normalize], or the world name contains the whole plan name
     * (at least 4 letters): "Alte Laterne" realises "Laterne", but a bare
     * "Laterne" never realises "Leere Laterne".
     */
    fun matches(planName: String, worldName: String?): Boolean {
        if (worldName.isNullOrBlank()) return false
        val plan = normalize(planName)
        val world = normalize(worldName)
        if (plan.isEmpty() || world.isEmpty()) return false
        if (plan == world) return true
        return plan.length >= 4 && " $world ".contains(" $plan ")
    }
}
