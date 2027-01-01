package com.appsonar.thellmadventure

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.appsonar.common.llm.ModelSet
import com.appsonar.common.llm.ProviderSettingsController
import com.appsonar.thellmadventure.databinding.ActivityAppSettingsBinding

/**
 * App settings: AI connection (provider, API key, model, costs) via
 * the ProviderSettingsController from the common lib. DELIBERATELY separate from
 * the game settings (audio/fullscreen) – reachable only via the app menu
 * on the main screen, never from the running game.
 */
class AppSettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityAppSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        ProviderSettingsController(this, binding.providerSettings, ModelSet.CURRENT)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
