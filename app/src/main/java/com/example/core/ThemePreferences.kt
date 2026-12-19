package com.example.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.memoryFlowSettingsStore by preferencesDataStore(name = "memoryflow_prefs")

class ThemePreferences(private val context: Context) {
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val weeklyDigestKey = booleanPreferencesKey("weekly_collision_digest_enabled")
    private val autoRouteProjectsKey = booleanPreferencesKey("auto_route_projects_enabled")
    private val lastClusterRefreshMsKey = longPreferencesKey("last_cluster_refresh_ms")

    val themeModeFlow: Flow<ThemeMode> = context.memoryFlowSettingsStore.data.map { prefs ->
        val raw = prefs[themeModeKey]
        ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    val weeklyDigestEnabledFlow: Flow<Boolean> = context.memoryFlowSettingsStore.data.map { prefs ->
        prefs[weeklyDigestKey] ?: false
    }

    val autoRouteProjectsEnabledFlow: Flow<Boolean> = context.memoryFlowSettingsStore.data.map { prefs ->
        prefs[autoRouteProjectsKey] ?: true
    }

    val lastClusterRefreshMsFlow: Flow<Long> = context.memoryFlowSettingsStore.data.map { prefs ->
        prefs[lastClusterRefreshMsKey] ?: 0L
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[themeModeKey] = mode.name
        }
    }

    suspend fun setWeeklyDigestEnabled(enabled: Boolean) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[weeklyDigestKey] = enabled
        }
    }

    suspend fun setAutoRouteProjectsEnabled(enabled: Boolean) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[autoRouteProjectsKey] = enabled
        }
    }

    suspend fun setLastClusterRefreshMs(epochMs: Long) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[lastClusterRefreshMsKey] = epochMs
        }
    }

    suspend fun clearAll() {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs.clear()
        }
    }
}
