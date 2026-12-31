package com.reticle.app.preferences

import android.content.Context
import android.content.SharedPreferences
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight preference store strictly limited to appearance, motion, and haptics.
 *
 * Never stores camera Wi-Fi credentials or capture journal truth.
 */
class ReticlePreferencesRepository(
    private val prefs: SharedPreferences? = null,
) {
    private val _preferences = MutableStateFlow(loadInitial())
    val preferences: StateFlow<AppearancePreferences> = _preferences.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        update { it.copy(themeMode = mode) }
    }

    fun setAccentMode(mode: AccentMode) {
        update { it.copy(accentMode = mode) }
    }

    fun setCustomAccentArgb(argb: Int) {
        val opaque = argb or (0xFF shl 24)
        update { it.copy(accentMode = AccentMode.CUSTOM, customAccentArgb = opaque) }
    }

    fun setMotionEnabled(enabled: Boolean) {
        update { it.copy(motionEnabled = enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        update { it.copy(hapticsEnabled = enabled) }
    }

    private fun update(transform: (AppearancePreferences) -> AppearancePreferences) {
        val next = transform(_preferences.value)
        _preferences.value = next
        prefs?.edit()?.apply {
            putString(KEY_THEME_MODE, next.themeMode.name)
            putString(KEY_ACCENT_MODE, next.accentMode.name)
            putInt(KEY_CUSTOM_ACCENT, next.customAccentArgb)
            putBoolean(KEY_MOTION_ENABLED, next.motionEnabled)
            putBoolean(KEY_HAPTICS_ENABLED, next.hapticsEnabled)
            apply()
        }
    }

    private fun loadInitial(): AppearancePreferences {
        if (prefs == null) return AppearancePreferences()
        val theme = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        val accent = prefs.getString(KEY_ACCENT_MODE, AccentMode.DEFAULT.name)
            ?.let { runCatching { AccentMode.valueOf(it) }.getOrNull() }
            ?: AccentMode.DEFAULT
        val customColor = prefs.getInt(KEY_CUSTOM_ACCENT, AppearancePreferences.DEFAULT_ACCENT_ARGB)
        val motion = prefs.getBoolean(KEY_MOTION_ENABLED, true)
        val haptics = prefs.getBoolean(KEY_HAPTICS_ENABLED, true)
        return AppearancePreferences(
            themeMode = theme,
            accentMode = accent,
            customAccentArgb = customColor or (0xFF shl 24),
            motionEnabled = motion,
            hapticsEnabled = haptics,
        )
    }

    companion object {
        private const val PREFS_NAME = "reticle_ui_preferences"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ACCENT_MODE = "accent_mode"
        private const val KEY_CUSTOM_ACCENT = "custom_accent_argb"
        private const val KEY_MOTION_ENABLED = "motion_enabled"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"

        fun create(context: Context): ReticlePreferencesRepository {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return ReticlePreferencesRepository(sp)
        }
    }
}
