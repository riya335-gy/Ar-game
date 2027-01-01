package com.ardronewars.settings

import android.content.Context

/**
 * Persistent player preferences stored offline in SharedPreferences.
 */
data class GameSettings(
    val volume: Float = 0.70f,
    val soundEnabled: Boolean = true,
    val fireButtonScale: Float = 1.0f,
    val scopeButtonScale: Float = 1.0f,
    val reloadButtonScale: Float = 1.0f,
    val fovTrimDeg: Float = 0f,
) {
    fun clamped(): GameSettings = copy(
        volume = volume.coerceIn(0f, 1f),
        fireButtonScale = fireButtonScale.coerceIn(MIN_BTN_SCALE, MAX_BTN_SCALE),
        scopeButtonScale = scopeButtonScale.coerceIn(MIN_BTN_SCALE, MAX_BTN_SCALE),
        reloadButtonScale = reloadButtonScale.coerceIn(MIN_BTN_SCALE, MAX_BTN_SCALE),
        fovTrimDeg = fovTrimDeg.coerceIn(MIN_FOV_TRIM_DEG, MAX_FOV_TRIM_DEG),
    )

    companion object {
        const val MIN_BTN_SCALE = 0.7f
        const val MAX_BTN_SCALE = 1.6f
        const val MIN_FOV_TRIM_DEG = -15f
        const val MAX_FOV_TRIM_DEG = 15f
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): GameSettings = GameSettings(
        volume = prefs.getFloat(KEY_VOLUME, 0.70f),
        soundEnabled = prefs.getBoolean(KEY_SOUND, true),
        fireButtonScale = prefs.getFloat(KEY_FIRE_SCALE, 1.0f),
        scopeButtonScale = prefs.getFloat(KEY_SCOPE_SCALE, 1.0f),
        reloadButtonScale = prefs.getFloat(KEY_RELOAD_SCALE, 1.0f),
        fovTrimDeg = prefs.getFloat(KEY_FOV_TRIM, 0f),
    ).clamped()

    fun save(settings: GameSettings) {
        val clean = settings.clamped()
        prefs.edit()
            .putFloat(KEY_VOLUME, clean.volume)
            .putBoolean(KEY_SOUND, clean.soundEnabled)
            .putFloat(KEY_FIRE_SCALE, clean.fireButtonScale)
            .putFloat(KEY_SCOPE_SCALE, clean.scopeButtonScale)
            .putFloat(KEY_RELOAD_SCALE, clean.reloadButtonScale)
            .putFloat(KEY_FOV_TRIM, clean.fovTrimDeg)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "ar_drone_wars_prefs"
        private const val KEY_VOLUME = "volume"
        private const val KEY_SOUND = "sound_enabled"
        private const val KEY_FIRE_SCALE = "fire_button_scale"
        private const val KEY_SCOPE_SCALE = "scope_button_scale"
        private const val KEY_RELOAD_SCALE = "reload_button_scale"
        private const val KEY_FOV_TRIM = "fov_trim_deg"
    }
}
