package com.appsonar.thellmadventure.api

import org.junit.Assert.assertEquals
import org.junit.Test

class PlannerTierTest {

    @Test
    fun `the tier follows the model family`() {
        assertEquals(PlannerTier.SMALL, PlannerTier.of("claude-haiku-5-5"))
        assertEquals(PlannerTier.SMALL, PlannerTier.of("gpt-6-luna"))
        assertEquals(PlannerTier.MEDIUM, PlannerTier.of("claude-sonnet-5-6"))
        assertEquals(PlannerTier.MEDIUM, PlannerTier.of("gpt-6.2-sol"))
        assertEquals(PlannerTier.LARGE, PlannerTier.of("claude-opus-5-6"))
        assertEquals(PlannerTier.LARGE, PlannerTier.of("claude-fable-6"))
        assertEquals(PlannerTier.LARGE, PlannerTier.of("gpt-6.3-astra"))
    }

    @Test
    fun `unknown models plan at medium size`() {
        assertEquals(PlannerTier.MEDIUM, PlannerTier.of("mystery-model"))
        assertEquals(PlannerTier.MEDIUM, PlannerTier.of(null))
    }

    @Test
    fun `scopes grow with the tier`() {
        assertEquals(3 to 1, PlannerTier.SMALL.stages to PlannerTier.SMALL.maxWays)
        assertEquals(4 to 2, PlannerTier.MEDIUM.stages to PlannerTier.MEDIUM.maxWays)
        assertEquals(5 to 3, PlannerTier.LARGE.stages to PlannerTier.LARGE.maxWays)
    }
}
