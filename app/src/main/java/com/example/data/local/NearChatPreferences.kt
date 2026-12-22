package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nearChatDataStore: DataStore<Preferences> by preferencesDataStore(name = "nearchat_prefs")

data class LocalPrefs(
    val selectedRadiusKm: Int = 5,
    val ghostMode: Boolean = false,
    val profanityFilterEnabled: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val lastAreaLabel: String = "Metro Area"
)

class NearChatPreferences(private val context: Context) {
    private val keyRadius = intPreferencesKey("selected_radius_km")
    private val keyGhost = booleanPreferencesKey("ghost_mode")
    private val keyProfanity = booleanPreferencesKey("profanity_filter")
    private val keyNotifs = booleanPreferencesKey("notifications_enabled")
    private val keyAreaLabel = stringPreferencesKey("last_area_label")

    val prefsFlow: Flow<LocalPrefs> = context.applicationContext.nearChatDataStore.data.map { prefs ->
        LocalPrefs(
            selectedRadiusKm = prefs[keyRadius] ?: 5,
            ghostMode = prefs[keyGhost] ?: false,
            profanityFilterEnabled = prefs[keyProfanity] ?: true,
            notificationsEnabled = prefs[keyNotifs] ?: true,
            lastAreaLabel = prefs[keyAreaLabel] ?: "Metro Area"
        )
    }

    suspend fun setRadiusKm(km: Int) {
        context.applicationContext.nearChatDataStore.edit { it[keyRadius] = km }
    }

    suspend fun setGhostMode(enabled: Boolean) {
        context.applicationContext.nearChatDataStore.edit { it[keyGhost] = enabled }
    }

    suspend fun setProfanityFilter(enabled: Boolean) {
        context.applicationContext.nearChatDataStore.edit { it[keyProfanity] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.applicationContext.nearChatDataStore.edit { it[keyNotifs] = enabled }
    }

    suspend fun setAreaLabel(label: String) {
        context.applicationContext.nearChatDataStore.edit { it[keyAreaLabel] = label }
    }
}
