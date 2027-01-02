package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ModelSet
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModelRolesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun activate(provider: String, model: String): ProviderSettings.ActiveConfig {
        ProviderSettings.save(
            context,
            primaryProvider = provider,
            anthropicKey = "sk-a", anthropicModel = if (provider == ProviderSettings.PROVIDER_ANTHROPIC) model else "claude-sonnet-5-6",
            anthropicEnabled = true,
            openaiKey = "sk-o", openaiModel = if (provider == ProviderSettings.PROVIDER_OPENAI) model else "gpt-6.2-sol",
            openaiEnabled = true,
        )
        return ProviderSettings.activeConfig(context, ModelSet.CURRENT)!!
    }

    @Before
    fun clean() {
        listOf(ProviderSettings.PROVIDER_ANTHROPIC, ProviderSettings.PROVIDER_OPENAI).forEach { AppSettings.setNarratorModel(context, it, "") }
    }

    @Test
    fun `the planner is the chosen model, the narrator a cheap one by default`() {
        val anthropic = activate(ProviderSettings.PROVIDER_ANTHROPIC, "claude-opus-5-6")
        assertEquals("claude-opus-5-6", ModelRoles.model(context, anthropic, ModelRoles.Role.PLANNER))
        assertEquals("claude-haiku-5-5", ModelRoles.model(context, anthropic, ModelRoles.Role.NARRATOR))

        val openAi = activate(ProviderSettings.PROVIDER_OPENAI, "gpt-6.2-sol")
        assertEquals("gpt-6-luna", ModelRoles.model(context, openAi, ModelRoles.Role.NARRATOR))
    }

    @Test
    fun `wie Planer makes the narrator the planner model`() {
        val config = activate(ProviderSettings.PROVIDER_ANTHROPIC, "claude-sonnet-5-6")
        AppSettings.setNarratorModel(context, ProviderSettings.PROVIDER_ANTHROPIC, ModelRoles.SAME_AS_PLANNER)

        assertEquals("claude-sonnet-5-6", ModelRoles.model(context, config, ModelRoles.Role.NARRATOR))
    }

    @Test
    fun `each provider keeps its own narrator choice`() {
        AppSettings.setNarratorModel(context, ProviderSettings.PROVIDER_ANTHROPIC, "claude-sonnet-5-6")

        val openAi = activate(ProviderSettings.PROVIDER_OPENAI, "gpt-6.2-sol")
        assertEquals("a switch keeps the sensible default", "gpt-6-luna", ModelRoles.model(context, openAi, ModelRoles.Role.NARRATOR))
        val anthropic = activate(ProviderSettings.PROVIDER_ANTHROPIC, "claude-opus-5-6")
        assertEquals("claude-sonnet-5-6", ModelRoles.model(context, anthropic, ModelRoles.Role.NARRATOR))
    }

    @Test
    fun `the choices are wie Planer and the provider's current models`() {
        val choices = ModelRoles.narratorChoices(ProviderSettings.PROVIDER_OPENAI)

        assertEquals(ModelRoles.SAME_AS_PLANNER, choices.first())
        assertTrue(choices.containsAll(ModelSet.CURRENT.suggestions(ProviderSettings.PROVIDER_OPENAI)))
        assertTrue("gpt-6-luna" in choices)
    }

    @Test
    fun `a retired narrator model is replaced by its successor`() {
        val config = activate(ProviderSettings.PROVIDER_OPENAI, "gpt-6.2-sol")
        AppSettings.setNarratorModel(context, ProviderSettings.PROVIDER_OPENAI, "gpt-4o-mini")

        assertEquals("gpt-6-luna", ModelRoles.model(context, config, ModelRoles.Role.NARRATOR))
        assertEquals("the settings list checks the successor", "gpt-6-luna", ModelRoles.narratorChoice(context, ProviderSettings.PROVIDER_OPENAI))
    }
}
