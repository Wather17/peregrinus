package org.peregrinus.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showEstimatedTime: Boolean = true,
)

private val Context.peregrinusPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "peregrinus_preferences",
)

class UserPreferencesStore(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.peregrinusPreferencesDataStore)

    val preferences: Flow<UserPreferences> = dataStore.data.map { prefs ->
        val rawTheme = prefs[KEY_THEME_MODE]
        val theme = ThemeMode.entries.firstOrNull { it.name == rawTheme } ?: ThemeMode.SYSTEM
        val showTime = prefs[KEY_SHOW_ESTIMATED_TIME] ?: true
        UserPreferences(
            themeMode = theme,
            showEstimatedTime = showTime,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setShowEstimatedTime(show: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SHOW_ESTIMATED_TIME] = show
        }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_SHOW_ESTIMATED_TIME = booleanPreferencesKey("show_estimated_time")
    }
}
