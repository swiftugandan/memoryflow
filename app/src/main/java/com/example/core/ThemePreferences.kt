package com.example.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.memoryFlowSettingsStore by preferencesDataStore(name = "memoryflow_prefs")

data class DailyDotDismissState(
    val dayKey: Int = 0,
    val dismissedIds: Set<String> = emptySet()
)

class ThemePreferences(private val context: Context) {
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val weeklyDigestKey = booleanPreferencesKey("weekly_collision_digest_enabled")
    private val autoRouteProjectsKey = booleanPreferencesKey("auto_route_projects_enabled")
    private val lastClusterRefreshMsKey = longPreferencesKey("last_cluster_refresh_ms")
    private val dailyDotDismissedDayKey = intPreferencesKey("daily_dot_dismissed_day")
    private val dailyDotDismissedIdsKey = stringSetPreferencesKey("daily_dot_dismissed_ids")
    private val lastBridgeBackfillFingerprintKey = stringPreferencesKey("last_bridge_backfill_fingerprint")
    private val chatThreadBackfilledUidKey = stringPreferencesKey("chat_thread_summary_backfilled_uid")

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

    val dailyDotDismissStateFlow: Flow<DailyDotDismissState> = context.memoryFlowSettingsStore.data.map { prefs ->
        DailyDotDismissState(
            dayKey = prefs[dailyDotDismissedDayKey] ?: 0,
            dismissedIds = prefs[dailyDotDismissedIdsKey] ?: emptySet()
        )
    }

    val lastBridgeBackfillFingerprintFlow: Flow<String> = context.memoryFlowSettingsStore.data.map { prefs ->
        prefs[lastBridgeBackfillFingerprintKey] ?: ""
    }

    val chatThreadBackfilledUidFlow: Flow<String> = context.memoryFlowSettingsStore.data.map { prefs ->
        prefs[chatThreadBackfilledUidKey] ?: ""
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

    suspend fun dismissDailyDotForDay(dayKey: Int, dotId: String) {
        context.memoryFlowSettingsStore.edit { prefs ->
            val currentDay = prefs[dailyDotDismissedDayKey] ?: 0
            val existing = if (currentDay == dayKey) {
                prefs[dailyDotDismissedIdsKey] ?: emptySet()
            } else {
                emptySet()
            }
            prefs[dailyDotDismissedDayKey] = dayKey
            prefs[dailyDotDismissedIdsKey] = existing + dotId
        }
    }

    suspend fun setLastBridgeBackfillFingerprint(fingerprint: String) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[lastBridgeBackfillFingerprintKey] = fingerprint
        }
    }

    suspend fun setChatThreadBackfilledUid(uid: String) {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs[chatThreadBackfilledUidKey] = uid
        }
    }

    suspend fun clearUserInsightState() {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs.remove(dailyDotDismissedDayKey)
            prefs.remove(dailyDotDismissedIdsKey)
            prefs.remove(lastBridgeBackfillFingerprintKey)
            prefs.remove(chatThreadBackfilledUidKey)
        }
    }

    suspend fun clearAll() {
        context.memoryFlowSettingsStore.edit { prefs ->
            prefs.clear()
        }
    }
}
