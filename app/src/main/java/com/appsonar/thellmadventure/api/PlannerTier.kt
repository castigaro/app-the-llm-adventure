package com.appsonar.thellmadventure.api

/**
 * How large a plot the planner model is asked for: small models get a short,
 * straight thread, large ones more stages with alternative ways.
 */
enum class PlannerTier(val stages: Int, val maxWays: Int) {
    SMALL(3, 1),
    MEDIUM(4, 2),
    LARGE(5, 3);

    companion object {
        private val SMALL_MODELS = Regex("""haiku|luna""")
        private val LARGE_MODELS = Regex("""opus|fable|astra""")

        /** Tier from the model id; unknown models count as medium. */
        fun of(model: String?): PlannerTier {
            val id = model.orEmpty().lowercase()
            return when {
                SMALL_MODELS.containsMatchIn(id) -> SMALL
                LARGE_MODELS.containsMatchIn(id) -> LARGE
                else -> MEDIUM
            }
        }
    }
}
