package com.appsonar.thellmadventure

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.appsonar.thellmadventure.databinding.ActivitySetupBinding

/**
 * Friendly setup screen shown when no API key is stored yet.
 * This game LIVES on AI generation – without a key there is deliberately no
 * offline content. From here the player gets to the key portals and to the
 * app settings.
 */
class SetupActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.buttonAnthropic.setOnClickListener { open("https://console.anthropic.com/settings/keys") }
        binding.buttonOpenai.setOnClickListener { open("https://platform.openai.com/api-keys") }
        binding.buttonOpenSettings.setOnClickListener {
            startActivity(Intent(this, AppSettingsActivity::class.java))
        }
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
