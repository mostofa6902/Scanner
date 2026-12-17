package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "smart_scan_prefs")

enum class ThemeMode {
    SYSTEM, LIGHT, DARK
}

enum class AppLanguage(val code: String, val displayName: String) {
    ENGLISH("en", "English"),
    BENGALI("bn", "বাংলা")
}

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val vibrateOnScan: Boolean = true,
    val beepOnScan: Boolean = true,
    val autoZoomEnabled: Boolean = true,
    val autoSaveHistory: Boolean = true,
    val encryptAllHistory: Boolean = true,
    val saveNidHistoryByDefault: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val VIBRATE_ON_SCAN = booleanPreferencesKey("vibrate_on_scan")
        val BEEP_ON_SCAN = booleanPreferencesKey("beep_on_scan")
        val AUTO_ZOOM = booleanPreferencesKey("auto_zoom")
        val AUTO_SAVE_HISTORY = booleanPreferencesKey("auto_save_history")
        val ENCRYPT_ALL_HISTORY = booleanPreferencesKey("encrypt_all_history")
        val SAVE_NID_HISTORY = booleanPreferencesKey("save_nid_history")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            language = prefs[Keys.LANGUAGE]?.let { code -> AppLanguage.entries.firstOrNull { it.code == code } } ?: AppLanguage.ENGLISH,
            vibrateOnScan = prefs[Keys.VIBRATE_ON_SCAN] ?: true,
            beepOnScan = prefs[Keys.BEEP_ON_SCAN] ?: true,
            autoZoomEnabled = prefs[Keys.AUTO_ZOOM] ?: true,
            autoSaveHistory = prefs[Keys.AUTO_SAVE_HISTORY] ?: true,
            encryptAllHistory = prefs[Keys.ENCRYPT_ALL_HISTORY] ?: true,
            saveNidHistoryByDefault = prefs[Keys.SAVE_NID_HISTORY] ?: false
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.dataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setVibrateOnScan(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VIBRATE_ON_SCAN] = enabled }
    }

    suspend fun setBeepOnScan(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BEEP_ON_SCAN] = enabled }
    }

    suspend fun setAutoZoomEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_ZOOM] = enabled }
    }

    suspend fun setAutoSaveHistory(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SAVE_HISTORY] = enabled }
    }

    suspend fun setEncryptAllHistory(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENCRYPT_ALL_HISTORY] = enabled }
    }

    suspend fun setSaveNidHistoryByDefault(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SAVE_NID_HISTORY] = enabled }
    }

    suspend fun resetAll() {
        context.dataStore.edit { it.clear() }
    }
}
