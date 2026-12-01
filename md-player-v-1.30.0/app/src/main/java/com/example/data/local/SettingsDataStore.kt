package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "aura_player_settings")

data class PlayerSettings(
    val themeMode: String = THEME_SYSTEM,
    val autoPlayNext: Boolean = true,
    val resumePosition: Boolean = true,
    val backgroundPlay: Boolean = true,
    val autoPip: Boolean = true,
    val seekDurationSeconds: Int = 10,
    val subtitleSize: String = SUBTITLE_MEDIUM,
    val subtitleColor: String = SUBTITLE_COLOR_WHITE,
    val languageCode: String = LANGUAGE_ARABIC,
    val enableGestures: Boolean = true,
    val enableVolumeGesture: Boolean = true,
    val enableBrightnessGesture: Boolean = true,
    val enableDoubleTapSeek: Boolean = true
) {
    companion object {
        const val THEME_SYSTEM = "system"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"

        const val SUBTITLE_SMALL = "small"
        const val SUBTITLE_MEDIUM = "medium"
        const val SUBTITLE_LARGE = "large"

        const val SUBTITLE_COLOR_WHITE = "white"
        const val SUBTITLE_COLOR_YELLOW = "yellow"
        const val SUBTITLE_COLOR_CYAN = "cyan"

        const val LANGUAGE_ARABIC = "ar"
        const val LANGUAGE_ENGLISH = "en"
        const val LANGUAGE_SYSTEM = "system"
    }
}

class SettingsDataStore(private val context: Context) {

    private object PreferencesKeys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val RESUME_POSITION = booleanPreferencesKey("resume_position")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")
        val AUTO_PIP = booleanPreferencesKey("auto_pip")
        val SEEK_DURATION = intPreferencesKey("seek_duration")
        val SUBTITLE_SIZE = stringPreferencesKey("subtitle_size")
        val SUBTITLE_COLOR = stringPreferencesKey("subtitle_color")
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val ENABLE_GESTURES = booleanPreferencesKey("enable_gestures")
        val ENABLE_VOLUME_GESTURE = booleanPreferencesKey("enable_volume_gesture")
        val ENABLE_BRIGHTNESS_GESTURE = booleanPreferencesKey("enable_brightness_gesture")
        val ENABLE_DOUBLE_TAP_SEEK = booleanPreferencesKey("enable_double_tap_seek")
    }

    val settingsFlow: Flow<PlayerSettings> = context.dataStore.data.map { preferences ->
        PlayerSettings(
            themeMode = preferences[PreferencesKeys.THEME_MODE] ?: PlayerSettings.THEME_SYSTEM,
            autoPlayNext = preferences[PreferencesKeys.AUTO_PLAY_NEXT] ?: true,
            resumePosition = preferences[PreferencesKeys.RESUME_POSITION] ?: true,
            backgroundPlay = preferences[PreferencesKeys.BACKGROUND_PLAY] ?: true,
            autoPip = preferences[PreferencesKeys.AUTO_PIP] ?: true,
            seekDurationSeconds = preferences[PreferencesKeys.SEEK_DURATION] ?: 10,
            subtitleSize = preferences[PreferencesKeys.SUBTITLE_SIZE] ?: PlayerSettings.SUBTITLE_MEDIUM,
            subtitleColor = preferences[PreferencesKeys.SUBTITLE_COLOR] ?: PlayerSettings.SUBTITLE_COLOR_WHITE,
            languageCode = preferences[PreferencesKeys.LANGUAGE_CODE] ?: PlayerSettings.LANGUAGE_ARABIC,
            enableGestures = preferences[PreferencesKeys.ENABLE_GESTURES] ?: true,
            enableVolumeGesture = preferences[PreferencesKeys.ENABLE_VOLUME_GESTURE] ?: true,
            enableBrightnessGesture = preferences[PreferencesKeys.ENABLE_BRIGHTNESS_GESTURE] ?: true,
            enableDoubleTapSeek = preferences[PreferencesKeys.ENABLE_DOUBLE_TAP_SEEK] ?: true
        )
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[PreferencesKeys.THEME_MODE] = mode }
    }

    suspend fun setLanguageCode(code: String) {
        context.dataStore.edit { it[PreferencesKeys.LANGUAGE_CODE] = code }
    }

    suspend fun setAutoPlayNext(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.AUTO_PLAY_NEXT] = enabled }
    }

    suspend fun setResumePosition(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.RESUME_POSITION] = enabled }
    }

    suspend fun setBackgroundPlay(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.BACKGROUND_PLAY] = enabled }
    }

    suspend fun setAutoPip(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.AUTO_PIP] = enabled }
    }

    suspend fun setSeekDuration(seconds: Int) {
        context.dataStore.edit { it[PreferencesKeys.SEEK_DURATION] = seconds }
    }

    suspend fun setSubtitleSize(size: String) {
        context.dataStore.edit { it[PreferencesKeys.SUBTITLE_SIZE] = size }
    }

    suspend fun setSubtitleColor(color: String) {
        context.dataStore.edit { it[PreferencesKeys.SUBTITLE_COLOR] = color }
    }

    suspend fun setEnableGestures(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.ENABLE_GESTURES] = enabled }
    }

    suspend fun setEnableVolumeGesture(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.ENABLE_VOLUME_GESTURE] = enabled }
    }

    suspend fun setEnableBrightnessGesture(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.ENABLE_BRIGHTNESS_GESTURE] = enabled }
    }

    suspend fun setEnableDoubleTapSeek(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.ENABLE_DOUBLE_TAP_SEEK] = enabled }
    }

    suspend fun resetDefaults() {
        context.dataStore.edit { preferences ->
            preferences.clear()
        }
    }
}
