package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.appContainer
import com.example.auth.authStateFlow
import com.example.core.configureAppCheck
import com.example.ui.components.LazyMemoryThumbnailLoader
import com.example.ui.components.LocalMemoryThumbnailLoader
import com.example.ui.screens.AuthScreen
import com.example.ui.shell.MemoryFlowAuthenticatedShell
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import com.example.work.WeeklyCollisionWorker
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingOpenTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        captureRequestedTab(intent)

        val container = applicationContext.appContainer
        val themePrefs = container.themePreferences

        setContent {
            val themeMode by themePrefs.themeModeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val scope = rememberCoroutineScope()
            val thumbnailLoader = remember(container) {
                LazyMemoryThumbnailLoader(
                    thumbnailDiskCacheProvider = { container.thumbnailDiskCache },
                    fetchRemoteMedia = { itemId -> container.memoryRepository.fetchItemMediaThumbnail(itemId) }
                )
            }

            MemoryFlowTheme(themeMode = themeMode) {
                CompositionLocalProvider(LocalMemoryThumbnailLoader provides thumbnailLoader) {
                    MemoryFlowRoot(
                        themeMode = themeMode,
                        requestedTab = pendingOpenTab.value,
                        onConsumeRequestedTab = { pendingOpenTab.value = null },
                        onSelectThemeMode = { mode ->
                            scope.launch { themePrefs.setThemeMode(mode) }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureRequestedTab(intent)
    }

    private fun captureRequestedTab(launchIntent: Intent?) {
        val tab = launchIntent?.getStringExtra(WeeklyCollisionWorker.EXTRA_OPEN_TAB)
        if (!tab.isNullOrBlank()) {
            pendingOpenTab.value = tab
        }
    }
}

@Composable
private fun MemoryFlowRoot(
    themeMode: ThemeMode,
    requestedTab: String?,
    onConsumeRequestedTab: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit
) {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            MemoryFlowAuthenticatedShell(
                user = user,
                themeMode = themeMode,
                requestedTab = requestedTab,
                onConsumeRequestedTab = onConsumeRequestedTab,
                onSelectThemeMode = onSelectThemeMode
            )
        }
    }
}
