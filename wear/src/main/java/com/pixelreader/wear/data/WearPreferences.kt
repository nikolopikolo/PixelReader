package com.pixelreader.wear.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pixelreader_wear_prefs")

class WearPreferences(private val context: Context) {
    private object Keys {
        val KEEP_SCREEN_AWAKE = booleanPreferencesKey("keep_screen_awake")
        val DARK_MODE_READER = booleanPreferencesKey("dark_mode_reader")
        val ROTARY_SPEED = floatPreferencesKey("rotary_speed")
    }

    // Default true: screen never turns off, dims, or shows clock while reading
    val keepScreenAwakeFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.KEEP_SCREEN_AWAKE] ?: true
    }

    val darkModeReaderFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DARK_MODE_READER] ?: false
    }

    val rotarySpeedFlow: Flow<Float> = context.dataStore.data.map { prefs ->
        prefs[Keys.ROTARY_SPEED] ?: 1.0f
    }

    suspend fun setKeepScreenAwake(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_AWAKE] = enabled }
    }

    suspend fun setDarkModeReader(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_MODE_READER] = enabled }
    }

    suspend fun setRotarySpeed(speed: Float) {
        context.dataStore.edit { it[Keys.ROTARY_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }
}
