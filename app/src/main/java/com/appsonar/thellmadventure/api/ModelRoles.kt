package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.common.llm.ModelSet
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.data.AppSettings

/**
 * Two model roles of the same provider: the planner is the model chosen in
 * the provider settings and weaves the story and builds the places; the
 * narrator speaks for figures, judges interactions and gives the workbench's
 * refusals – a cheaper model by default, or the planner itself.
 */
object ModelRoles {

    enum class Role { PLANNER, NARRATOR }

    /** Stored choice meaning "the narrator is the planner model". */
    const val SAME_AS_PLANNER = "planner"

    fun defaultNarrator(provider: String): String =
        if (provider == ProviderSettings.PROVIDER_OPENAI) "gpt-6-luna" else "claude-haiku-5-5"

    /** What the settings offer for [provider]: "wie Planer" first, then the current models. */
    fun narratorChoices(provider: String): List<String> =
        listOf(SAME_AS_PLANNER) + (ModelSet.CURRENT.suggestions(provider) + defaultNarrator(provider)).distinct()

    /** The narrator choice for [provider]: stored (a retired id as its successor), its default if none was made. */
    fun narratorChoice(context: Context, provider: String): String {
        val stored = AppSettings.narratorModel(context, provider).ifBlank { return defaultNarrator(provider) }
        return if (stored == SAME_AS_PLANNER) stored else ModelSet.CURRENT.resolve(provider, stored)
    }

    /** The model id [role] uses with the active [config]. */
    fun model(context: Context, config: ProviderSettings.ActiveConfig, role: Role): String = when (role) {
        Role.PLANNER -> config.model
        Role.NARRATOR -> narratorChoice(context, config.provider).let { if (it == SAME_AS_PLANNER) config.model else it }
    }
}
