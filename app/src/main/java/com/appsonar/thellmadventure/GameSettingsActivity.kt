package com.appsonar.thellmadventure

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.appsonar.thellmadventure.audio.Sfx
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.databinding.ActivityGameSettingsBinding
import kotlin.math.roundToInt

/**
 * Spiel-Einstellungen: Musik, Geräusche, Lautstärken, Grafik und Vollbild-Standard.
 * BEWUSST getrennt von den App-Einstellungen (Provider/API-Key) — erreichbar
 * nur aus dem In-Game-Menü.
 */
class GameSettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityGameSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.switchMusic.isChecked = AppSettings.isMusicEnabled(this)
        binding.switchSfx.isChecked = AppSettings.isSfxEnabled(this)
        binding.switchTts.isChecked = AppSettings.isTtsEnabled(this)
        binding.switchFullscreen.isChecked = AppSettings.isFullscreen(this)
        binding.switchSimpleGraphics.isChecked = AppSettings.isSimpleGraphics(this)

        binding.switchMusic.setOnCheckedChangeListener { _, v -> AppSettings.setMusicEnabled(this, v) }
        binding.switchSfx.setOnCheckedChangeListener { _, v -> AppSettings.setSfxEnabled(this, v) }
        binding.switchTts.setOnCheckedChangeListener { _, v -> AppSettings.setTtsEnabled(this, v) }
        binding.switchFullscreen.setOnCheckedChangeListener { _, v -> AppSettings.setFullscreen(this, v) }
        binding.switchSimpleGraphics.setOnCheckedChangeListener { _, v -> AppSettings.setSimpleGraphics(this, v) }

        binding.sliderMusicVolume.value = sliderValue(AppSettings.musicVolume(this))
        binding.sliderMusicVolume.addOnChangeListener { _, value, _ ->
            AppSettings.setMusicVolume(this, value / 100f)
        }
        binding.sliderSfxVolume.value = sliderValue(AppSettings.sfxVolume(this))
        binding.sliderSfxVolume.addOnChangeListener { _, value, _ ->
            AppSettings.setSfxVolume(this, value / 100f)
            Sfx.play(this, Sfx.TIPP) // gleich hören, wie laut es wird
        }
    }

    private fun sliderValue(volume: Float): Float =
        ((volume * 100 / 5).roundToInt() * 5).coerceIn(0, 100).toFloat()

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
