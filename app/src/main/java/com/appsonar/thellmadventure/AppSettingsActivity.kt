package com.appsonar.thellmadventure

import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import androidx.appcompat.app.AppCompatActivity
import com.appsonar.common.llm.ModelSet
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.common.llm.ProviderSettingsController
import com.appsonar.thellmadventure.api.ModelRoles
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.databinding.ActivityAppSettingsBinding

/**
 * App settings: AI connection (provider, API key, model, costs) via
 * the ProviderSettingsController from the common lib, plus the model for
 * conversations (the narrator). DELIBERATELY separate from the game
 * settings (audio/fullscreen) – reachable only via the app menu on the main
 * screen, never from the running game.
 */
class AppSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        ProviderSettingsController(this, binding.providerSettings, ModelSet.CURRENT)
        // The narrator list follows the provider shown above; each provider keeps its own choice.
        binding.providerSettings.providerToggle.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked) renderNarratorChoices()
        }
        renderNarratorChoices()
    }

    private fun shownProvider(): String =
        if (binding.providerSettings.providerToggle.checkedButtonId == binding.providerSettings.toggleOpenai.id) {
            ProviderSettings.PROVIDER_OPENAI
        } else {
            ProviderSettings.PROVIDER_ANTHROPIC
        }

    private fun renderNarratorChoices() {
        val provider = shownProvider()
        val group = binding.narratorChoices
        group.setOnCheckedChangeListener(null)
        group.removeAllViews()
        val chosen = ModelRoles.narratorChoice(this, provider)
        ModelRoles.narratorChoices(provider).forEach { choice ->
            val button = RadioButton(this).apply {
                id = View.generateViewId()
                tag = choice
                text = when (choice) {
                    ModelRoles.SAME_AS_PLANNER -> getString(R.string.narrator_same_as_planner)
                    ModelRoles.defaultNarrator(provider) -> getString(R.string.narrator_default, choice)
                    else -> choice
                }
            }
            group.addView(button)
            if (choice == chosen) group.check(button.id)
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            val choice = group.findViewById<RadioButton>(checkedId)?.tag as? String ?: return@setOnCheckedChangeListener
            AppSettings.setNarratorModel(this, provider, choice)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
