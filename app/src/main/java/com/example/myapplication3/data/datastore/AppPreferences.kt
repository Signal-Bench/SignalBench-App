package com.example.myapplication3.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class AppTheme {
    SYSTEM, LIGHT, DARK
}

enum class TranslationMode {
    NORMAL, ASCII, MODBUS, BINARY_MSB, BINARY_LSB
}

class AppPreferences(private val context: Context) {
    companion object {
        val THEME_KEY = stringPreferencesKey("app_theme")
        val DEV_MODE_UNLOCKED_KEY = booleanPreferencesKey("dev_mode_unlocked")
        val MOCK_MODE_ENABLED_KEY = booleanPreferencesKey("mock_mode_enabled")
        val BLE_BYPASS_ENABLED_KEY = booleanPreferencesKey("ble_bypass_enabled")
        
        val PREAMBLE_MODE_ENABLED_KEY = booleanPreferencesKey("preamble_mode_enabled")
        val PREAMBLE_ENCODING_KEY = stringPreferencesKey("preamble_encoding")
        
        val EXPORT_PATH_KEY = stringPreferencesKey("export_path")
        val FILENAME_FORMAT_KEY = stringPreferencesKey("filename_format")

        val LAST_DEVICE_ADDRESS_KEY = stringPreferencesKey("last_device_address")
        
        val RUN_IN_BACKGROUND_KEY = booleanPreferencesKey("run_in_background")
        
        val ANIMATIONS_ENABLED_KEY = booleanPreferencesKey("animations_enabled")
        val ADAPTIVE_ANIMATIONS_ENABLED_KEY = booleanPreferencesKey("adaptive_animations_enabled")
        
        // Protocol specific translation modes
        fun translationModeKey(protocol: String) = stringPreferencesKey("${protocol}_translation_mode")
        // Protocol specific trigger conditions
        fun triggerKey(protocol: String) = stringPreferencesKey("${protocol}_trigger_pattern")
    }

    val themeFlow: Flow<AppTheme> = context.dataStore.data.map { preferences ->
        val themeName = preferences[THEME_KEY] ?: AppTheme.SYSTEM.name
        AppTheme.valueOf(themeName)
    }

    val isDevModeUnlocked: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[DEV_MODE_UNLOCKED_KEY] ?: false
    }

    val isMockModeEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[MOCK_MODE_ENABLED_KEY] ?: false
    }

    val isBleBypassEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[BLE_BYPASS_ENABLED_KEY] ?: false
    }

    val isPreambleModeEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PREAMBLE_MODE_ENABLED_KEY] ?: false
    }

    val preambleEncoding: Flow<TranslationMode> = context.dataStore.data.map { preferences ->
        val mode = preferences[PREAMBLE_ENCODING_KEY] ?: TranslationMode.ASCII.name
        TranslationMode.valueOf(mode)
    }

    val exportPath: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[EXPORT_PATH_KEY]
    }

    val filenameFormat: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[FILENAME_FORMAT_KEY] ?: "SignalBench_{protocol}_{timestamp}"
    }

    val lastDeviceAddress: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[LAST_DEVICE_ADDRESS_KEY]
    }
    
    val runInBackground: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[RUN_IN_BACKGROUND_KEY] ?: false
    }

    val animationsEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[ANIMATIONS_ENABLED_KEY] ?: true
    }

    val adaptiveAnimationsEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[ADAPTIVE_ANIMATIONS_ENABLED_KEY] ?: true
    }

    fun getTranslationMode(protocol: String): Flow<TranslationMode> = context.dataStore.data.map { preferences ->
        val mode = preferences[translationModeKey(protocol)] ?: TranslationMode.NORMAL.name
        TranslationMode.valueOf(mode)
    }

    fun getTriggerPattern(protocol: String): Flow<String> = context.dataStore.data.map { preferences ->
        preferences[triggerKey(protocol)] ?: ""
    }

    suspend fun saveTheme(theme: AppTheme) {
        context.dataStore.edit { preferences ->
            preferences[THEME_KEY] = theme.name
        }
    }

    suspend fun setDevModeUnlocked(unlocked: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[DEV_MODE_UNLOCKED_KEY] = unlocked
        }
    }

    suspend fun setMockModeEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[MOCK_MODE_ENABLED_KEY] = enabled
        }
    }

    suspend fun setBleBypassEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[BLE_BYPASS_ENABLED_KEY] = enabled
        }
    }

    suspend fun setPreambleModeEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PREAMBLE_MODE_ENABLED_KEY] = enabled
        }
    }

    suspend fun setPreambleEncoding(mode: TranslationMode) {
        context.dataStore.edit { preferences ->
            preferences[PREAMBLE_ENCODING_KEY] = mode.name
        }
    }

    suspend fun setExportPath(path: String?) {
        context.dataStore.edit { preferences ->
            if (path == null) preferences.remove(EXPORT_PATH_KEY)
            else preferences[EXPORT_PATH_KEY] = path
        }
    }

    suspend fun setFilenameFormat(format: String) {
        context.dataStore.edit { preferences ->
            preferences[FILENAME_FORMAT_KEY] = format
        }
    }

    suspend fun setLastDeviceAddress(address: String?) {
        context.dataStore.edit { preferences ->
            if (address == null) preferences.remove(LAST_DEVICE_ADDRESS_KEY)
            else preferences[LAST_DEVICE_ADDRESS_KEY] = address
        }
    }

    suspend fun setRunInBackground(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[RUN_IN_BACKGROUND_KEY] = enabled
        }
    }

    suspend fun setAnimationsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[ANIMATIONS_ENABLED_KEY] = enabled
        }
    }

    suspend fun setAdaptiveAnimationsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[ADAPTIVE_ANIMATIONS_ENABLED_KEY] = enabled
        }
    }

    suspend fun setTranslationMode(protocol: String, mode: TranslationMode) {
        context.dataStore.edit { preferences ->
            preferences[translationModeKey(protocol)] = mode.name
        }
    }

    suspend fun setTriggerPattern(protocol: String, pattern: String) {
        context.dataStore.edit { preferences ->
            preferences[triggerKey(protocol)] = pattern
        }
    }
}
