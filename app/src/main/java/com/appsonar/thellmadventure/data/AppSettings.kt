package com.appsonar.thellmadventure.data

import android.content.Context

/**
 * Game settings in SharedPreferences (file "settings" – the same one in
 * which the :common module keeps the provider/API key data; the keys do
 * not collide). App settings (provider, update) and game settings
 * (audio, fullscreen) are deliberately separate screens.
 */
object AppSettings {

    private fun prefs(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun isMusicEnabled(context: Context): Boolean =
        prefs(context).getBoolean("musicEnabled", true)

    fun setMusicEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("musicEnabled", enabled).apply()
    }

    fun musicVolume(context: Context): Float =
        prefs(context).getFloat("musicVolume", 0.10f)

    fun setMusicVolume(context: Context, volume: Float) {
        prefs(context).edit().putFloat("musicVolume", volume.coerceIn(0f, 1f)).apply()
    }

    fun isSfxEnabled(context: Context): Boolean =
        prefs(context).getBoolean("sfxEnabled", true)

    fun setSfxEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("sfxEnabled", enabled).apply()
    }

    /** Volume of effects, footsteps and ambience. */
    fun sfxVolume(context: Context): Float =
        prefs(context).getFloat("sfxVolume", 0.60f)

    fun setSfxVolume(context: Context, volume: Float) {
        prefs(context).edit().putFloat("sfxVolume", volume.coerceIn(0f, 1f)).apply()
    }

    /** Economical rendering without lighting mood, particles and idle motion. */
    fun isSimpleGraphics(context: Context): Boolean =
        prefs(context).getBoolean("simpleGraphics", false)

    fun setSimpleGraphics(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("simpleGraphics", enabled).apply()
    }

    /** Reading aloud (TTS) of dialogues, comments and game start texts. */
    fun isTtsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("ttsEnabled", true)

    fun setTtsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("ttsEnabled", enabled).apply()
    }

    /**
     * The narrator model chosen for [provider] ("" = default, see
     * `ModelRoles`); kept per provider, so switching keeps each choice.
     */
    fun narratorModel(context: Context, provider: String): String =
        prefs(context).getString("narratorModel.$provider", "").orEmpty()

    fun setNarratorModel(context: Context, provider: String, model: String) {
        prefs(context).edit().putString("narratorModel.$provider", model).apply()
    }

    /** Default for the fullscreen mode of the game screen. */
    fun isFullscreen(context: Context): Boolean =
        prefs(context).getBoolean("fullscreen", false)

    fun setFullscreen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("fullscreen", enabled).apply()
    }
}
