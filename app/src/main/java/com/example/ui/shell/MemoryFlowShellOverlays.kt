package com.example.ui.shell

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.app.appContainer
import com.example.data.CaptureType
import com.example.ui.MemoryFlowViewModel
import com.example.ui.components.CaptureSheetContent
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.MemoryFlowModalSheet
import com.example.ui.navigation.ArchiveRoute
import com.example.ui.navigation.DiscoverRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.MoreRoute
import com.example.ui.navigation.ProjectDetailRoute
import com.example.ui.navigation.ProjectsRoute
import com.google.firebase.auth.FirebaseUser
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

internal data class TopLevelTab(
    val route: Any,
    val routeClass: KClass<*>,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

internal val TOP_LEVEL_TABS = listOf(
    TopLevelTab(HomeRoute, HomeRoute::class, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_tab_home"),
    TopLevelTab(ProjectsRoute, ProjectsRoute::class, R.string.nav_projects, Icons.Filled.Folder, Icons.Outlined.Folder, "nav_tab_projects"),
    TopLevelTab(DiscoverRoute, DiscoverRoute::class, R.string.nav_discover, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_tab_discover"),
    TopLevelTab(MoreRoute, MoreRoute::class, R.string.nav_more, Icons.Filled.MoreHoriz, Icons.Outlined.MoreHoriz, "nav_tab_more")
)

internal fun tabKeyForClass(routeClass: KClass<*>): String = when (routeClass) {
    ProjectsRoute::class -> "projects"
    DiscoverRoute::class -> "discover"
    MoreRoute::class -> "more"
    else -> "home"
}

internal fun tabClassForKey(key: String): KClass<*> = when (key) {
    "projects" -> ProjectsRoute::class
    "discover" -> DiscoverRoute::class
    "more" -> MoreRoute::class
    else -> HomeRoute::class
}

/**
 * Resolves which top-level tab should stay highlighted on any destination, including nested
 * detail/chat/archive routes, so users always retain spatial context in the persistent main menu.
 */
internal fun resolveSelectedTabClass(
    currentDestination: NavDestination?,
    fallbackTabClass: KClass<*>
): KClass<*> = when {
    currentDestination == null -> fallbackTabClass
    currentDestination.hasRoute<HomeRoute>() -> HomeRoute::class
    currentDestination.hasRoute<ProjectsRoute>() -> ProjectsRoute::class
    currentDestination.hasRoute<DiscoverRoute>() -> DiscoverRoute::class
    currentDestination.hasRoute<MoreRoute>() -> MoreRoute::class
    currentDestination.hasRoute<ProjectDetailRoute>() -> ProjectsRoute::class
    currentDestination.hasRoute<ArchiveRoute>() -> HomeRoute::class
    else -> fallbackTabClass
}

@Composable
internal fun MemoryFlowNavigationRail(
    selectedTabClass: KClass<*>,
    onSelectRoute: (Any) -> Unit
) {
    Row(modifier = Modifier.fillMaxHeight()) {
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxHeight()
                .testTag("memoryflow_nav_rail")
        ) {
            TOP_LEVEL_TABS.forEach { tab ->
                val selected = selectedTabClass == tab.routeClass
                val tabLabel = stringResource(tab.labelRes)
                NavigationRailItem(
                    selected = selected,
                    onClick = { onSelectRoute(tab.route) },
                    icon = {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = tabLabel
                        )
                    },
                    label = { Text(tabLabel) },
                    modifier = Modifier.testTag(tab.testTag)
                )
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
    }
}

@Composable
internal fun MemoryFlowNavigationBar(
    selectedTabClass: KClass<*>,
    onSelectRoute: (Any) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("memoryflow_bottom_nav_bar")
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            TOP_LEVEL_TABS.forEach { tab ->
                val selected = selectedTabClass == tab.routeClass
                val tabLabel = stringResource(tab.labelRes)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectRoute(tab.route) },
                    icon = {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = tabLabel
                        )
                    },
                    label = { Text(tabLabel) },
                    modifier = Modifier.testTag(tab.testTag)
                )
            }
        }
    }
}

@Composable
internal fun OfflineStatusBanner(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_status_banner")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.banner_offline_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemoryFlowCaptureModalSheet(
    isCapturing: Boolean,
    onDismiss: () -> Unit,
    onSaveLinkOrText: (mode: CaptureType, rawInput: String, whisper: String) -> Unit,
    onSaveImage: (uri: Uri, whisper: String, sourceLabel: String) -> Unit,
    onSaveVoiceMemo: (audioFile: File, whisper: String) -> Unit,
    onSaveDocument: (docUri: Uri, whisper: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    MemoryFlowModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        showDragHandle = false
    ) {
        CaptureSheetContent(
            initialMode = CaptureType.URL,
            isSaving = isCapturing,
            embeddedInModalSheet = true,
            onDismiss = onDismiss,
            onSaveLinkOrText = onSaveLinkOrText,
            onSaveImage = onSaveImage,
            onSaveVoiceMemo = onSaveVoiceMemo,
            onSaveDocument = onSaveDocument
        )
    }
}

@Composable
internal fun ReauthDeleteAccountDialog(
    onDismiss: () -> Unit,
    onConfirmReauth: () -> Unit,
    onCloseAndSignOut: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_reauth_title),
        icon = Icons.Outlined.Shield,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_close),
                onClick = onCloseAndSignOut
            )
        },
        confirmButton = {
            DialogPrimaryButton(
                text = stringResource(R.string.action_reauth_and_delete),
                onClick = onConfirmReauth,
                isDestructive = true
            )
        }
    ) {
        Text(
            text = stringResource(R.string.settings_reauth_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun rememberMemoryFlowViewModel(user: FirebaseUser): MemoryFlowViewModel = viewModel(
    key = user.uid,
    factory = viewModelFactory {
        initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            val container = app.appContainer
            MemoryFlowViewModel(
                appContext = container.appContext,
                repository = container.memoryRepository,
                aiService = container.memoryAiService,
                urlExtractor = container.urlMetadataExtractor,
                currentUserId = user.uid,
                chatAgent = container.worldChatAgent,
                themePreferences = container.themePreferences,
                semanticCacheDao = container.semanticCacheDao,
                embedder = container.textEmbedder,
                enrichmentOrchestrator = container.singleItemEnrichmentOrchestrator,
                thumbnailDiskCache = container.thumbnailDiskCache
            )
        }
    }
)

@Composable
internal fun MemoryFlowFeedbackSnackbarEffect(
    viewModel: MemoryFlowViewModel,
    snackbarHostState: SnackbarHostState
) {
    LaunchedEffect(viewModel) {
        viewModel.feedbackEvents.collect { current ->
            if (current.isUndoDelete) snackbarHostState.currentSnackbarData?.dismiss()
            val autoDismissJob = if (current.isUndoDelete) {
                launch {
                    delay(5_400L)
                    snackbarHostState.currentSnackbarData?.dismiss()
                }
            } else null
            val result = snackbarHostState.showSnackbar(
                message = current.message,
                actionLabel = current.actionLabel,
                duration = if (current.isUndoDelete) SnackbarDuration.Indefinite else SnackbarDuration.Short
            )
            autoDismissJob?.cancel()
            if (result == SnackbarResult.ActionPerformed && current.isUndoDelete) {
                viewModel.undoPendingDelete()
            }
        }
    }
}

