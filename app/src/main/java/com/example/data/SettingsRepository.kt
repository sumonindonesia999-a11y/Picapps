package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ChatSettings
import com.example.model.DEFAULT_SYSTEM_PROMPT
import com.example.model.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "prismchat_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
    }

    val settingsFlow: Flow<ChatSettings> = context.settingsDataStore.data.map { prefs ->
        val rawTheme = prefs[Keys.THEME_PREFERENCE]
        val theme = ThemePreference.entries.firstOrNull { it.name == rawTheme }
            ?: ThemePreference.SYSTEM

        ChatSettings(
            temperature = (prefs[Keys.TEMPERATURE] ?: 0.7f).coerceIn(0.0f, 1.0f),
            maxTokens = (prefs[Keys.MAX_TOKENS] ?: 2048).coerceIn(128, 32768),
            systemPrompt = prefs[Keys.SYSTEM_PROMPT]?.takeIf { it.isNotBlank() }
                ?: DEFAULT_SYSTEM_PROMPT,
            themePreference = theme
        )
    }

    suspend fun updateSettings(settings: ChatSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TEMPERATURE] = settings.temperature.coerceIn(0.0f, 1.0f)
            prefs[Keys.MAX_TOKENS] = settings.maxTokens.coerceIn(128, 32768)
            prefs[Keys.SYSTEM_PROMPT] = settings.systemPrompt.ifBlank { DEFAULT_SYSTEM_PROMPT }
            prefs[Keys.THEME_PREFERENCE] = settings.themePreference.name
        }
    }
}
