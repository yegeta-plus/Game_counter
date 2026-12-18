package com.pluszone.gamecounter.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.plusZoneDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pluszone_preferences"
)

data class OverlayPreferences(
    val bubbleX: Int = 24,
    val bubbleY: Int = 260,
    val isExpanded: Boolean = false
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val BUBBLE_X = intPreferencesKey("bubble_x")
        val BUBBLE_Y = intPreferencesKey("bubble_y")
        val BUBBLE_EXPANDED = booleanPreferencesKey("bubble_expanded")
        val MAIN_UI_VISIBLE = booleanPreferencesKey("main_ui_visible")
        val ERP_API_KEY = stringPreferencesKey("erp_api_key_runtime")
        val ERP_DEVICE_ID = stringPreferencesKey("erp_device_id")
    }

    val overlayPreferences: Flow<OverlayPreferences> = context.plusZoneDataStore.data.map { prefs ->
        OverlayPreferences(
            bubbleX = prefs[Keys.BUBBLE_X] ?: 24,
            bubbleY = prefs[Keys.BUBBLE_Y] ?: 260,
            isExpanded = prefs[Keys.BUBBLE_EXPANDED] ?: false
        )
    }

    val mainUiVisible: Flow<Boolean> = context.plusZoneDataStore.data.map { prefs ->
        prefs[Keys.MAIN_UI_VISIBLE] ?: false
    }

    val erpApiKey: Flow<String> = context.plusZoneDataStore.data.map { prefs ->
        prefs[Keys.ERP_API_KEY] ?: ""
    }

    suspend fun saveBubblePosition(x: Int, y: Int) {
        context.plusZoneDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_X] = x
            prefs[Keys.BUBBLE_Y] = y
        }
    }

    suspend fun saveBubbleExpanded(expanded: Boolean) {
        context.plusZoneDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_EXPANDED] = expanded
        }
    }

    suspend fun setMainUiVisible(visible: Boolean) {
        context.plusZoneDataStore.edit { prefs ->
            prefs[Keys.MAIN_UI_VISIBLE] = visible
        }
    }

    suspend fun saveErpApiKey(apiKey: String) {
        context.plusZoneDataStore.edit { prefs ->
            prefs[Keys.ERP_API_KEY] = apiKey.trim()
        }
    }
}
