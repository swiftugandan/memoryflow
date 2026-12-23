package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.MemoryAiService
import com.example.auth.authStateFlow
import com.example.auth.onGoogleSignInClicked
import com.example.auth.signOut
import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotKind
import com.example.core.ThemePreferences
import com.example.core.configureAppCheck
import com.example.data.CaptureType
import com.example.data.CoverStyle
import com.example.data.EnrichmentStatus
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.UiState
import com.example.data.UrlMetadataExtractor
import com.example.ui.MemoryFlowViewModel
import com.example.ui.components.CaptureSheetContent
import com.example.ui.navigation.ArchiveRoute
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.DiscoverRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.ItemDetailRoute
import com.example.ui.navigation.MoreRoute
import com.example.ui.navigation.ProjectDetailRoute
import com.example.ui.navigation.ProjectsRoute
import com.example.ui.screens.ArchiveScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatWorldScreen
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ItemDetailScreen
import com.example.ui.screens.ProjectDetailScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import com.example.work.WeeklyCollisionWorker
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

private data class TopLevelTab(
    val route: Any,
    val routeClass: KClass<*>,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_LEVEL_TABS = listOf(
    TopLevelTab(HomeRoute, HomeRoute::class, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_tab_home"),
    TopLevelTab(ProjectsRoute, ProjectsRoute::class, R.string.nav_projects, Icons.Filled.Folder, Icons.Outlined.Folder, "nav_tab_projects"),
    TopLevelTab(DiscoverRoute, DiscoverRoute::class, R.string.nav_discover, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_tab_discover"),
    TopLevelTab(MoreRoute, MoreRoute::class, R.string.nav_more, Icons.Filled.MoreHoriz, Icons.Outlined.MoreHoriz, "nav_tab_more")
)

class MainActivity : ComponentActivity() {
    private val pendingOpenTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        captureRequestedTab(intent)

        val themePrefs = ThemePreferences(applicationContext)

        setContent {
            val themeMode by themePrefs.themeModeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val scope = rememberCoroutineScope()

            MemoryFlowTheme(themeMode = themeMode) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemoryFlowAuthenticatedShell(
    user: FirebaseUser,
    themeMode: ThemeMode,
    requestedTab: String?,
    onConsumeRequestedTab: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: MemoryFlowViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MemoryFlowViewModel(
                    appContext = app.applicationContext,
                    repository = MemoryRepository(db),
                    aiService = MemoryAiService(),
                    urlExtractor = UrlMetadataExtractor(),
                    currentUserId = user.uid
                )
            }
        }
    )

    LaunchedEffect(user.uid) {
        viewModel.syncProfile(user)
    }

    val itemsState by viewModel.itemsState.collectAsStateWithLifecycle()
    val projectsState by viewModel.projectsState.collectAsStateWithLifecycle()
    val collisionsState by viewModel.collisionsState.collectAsStateWithLifecycle()
    val smartCategoriesState by viewModel.smartCategoriesState.collectAsStateWithLifecycle()
    val reviewQueueItems by viewModel.reviewQueueItems.collectAsStateWithLifecycle()
    val autoClassificationStatus by viewModel.autoClassificationStatus.collectAsStateWithLifecycle()
    val autoRouteProjectsEnabled by viewModel.autoRouteProjectsEnabled.collectAsStateWithLifecycle()
    val activeChatState by viewModel.activeChatState.collectAsStateWithLifecycle()
    val chatThreads by viewModel.chatThreads.collectAsStateWithLifecycle()
    val activeThreadId by viewModel.activeThreadId.collectAsStateWithLifecycle()
    val chatStreamingState by viewModel.chatStreamingState.collectAsStateWithLifecycle()
    val semanticIndexStatus by viewModel.semanticIndexStatus.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val weeklyDigestEnabled by viewModel.weeklyDigestEnabled.collectAsStateWithLifecycle()
    val keepWorkProgress by viewModel.keepWorkProgress.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val enrichingIds by viewModel.enrichingItemIds.collectAsStateWithLifecycle()
    val synthesizingProjectId by viewModel.synthesizingProjectId.collectAsStateWithLifecycle()
    val isGeneratingCollision by viewModel.isGeneratingCollision.collectAsStateWithLifecycle()
    val isImportingKeep by viewModel.isImportingKeep.collectAsStateWithLifecycle()
    val isExporting by viewModel.isExporting.collectAsStateWithLifecycle()
    val isDeletingAccount by viewModel.isDeletingAccount.collectAsStateWithLifecycle()
    val entityCatalog by viewModel.entityCatalog.collectAsStateWithLifecycle()
    val activeDailyDot by viewModel.activeDailyDot.collectAsStateWithLifecycle()
    val hasMoreDailyDots by viewModel.hasMoreDailyDots.collectAsStateWithLifecycle()
    val feedback by viewModel.feedback.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        val current = feedback
        if (current != null) {
            val result = snackbarHostState.showSnackbar(
                message = current.message,
                actionLabel = current.actionLabel,
                duration = if (current.isUndoDelete) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed && current.isUndoDelete) {
                viewModel.undoPendingDelete()
            } else {
                viewModel.clearFeedback()
            }
        }
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val showTopLevelNav = TOP_LEVEL_TABS.any { tab ->
        currentDestination?.hasRoute(tab.routeClass) == true
    }

    var showCaptureSheet by remember { mutableStateOf(false) }
    var showReauthDeleteDialog by remember { mutableStateOf(false) }
    var pendingArchiveQuery by remember { mutableStateOf("") }
    var pendingArchiveCategoryId by remember { mutableStateOf<String?>(null) }
    var pendingArchiveEntity by remember { mutableStateOf<String?>(null) }
    var pendingArchiveOpenReview by remember { mutableStateOf(false) }
    var selectedTabletProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTabletItemId by rememberSaveable { mutableStateOf<String?>(null) }

    val allItems = (itemsState as? UiState.Success)?.data.orEmpty()
    val allProjects = (projectsState as? UiState.Success)?.data.orEmpty()
    val allSmartCategories = (smartCategoriesState as? UiState.Success)?.data.orEmpty()
    val activeCollisionsCount = ((collisionsState as? UiState.Success)?.data.orEmpty()).count { !it.dismissed }
    val pendingItemsCount = allItems.count {
        it.enrichmentStatusEnum() == EnrichmentStatus.PENDING ||
            it.enrichmentStatusEnum() == EnrichmentStatus.FAILED
    }

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigateToArchiveFlat() {
        if (!navController.popBackStack(ArchiveRoute, inclusive = false)) {
            navController.navigate(ArchiveRoute) {
                launchSingleTop = true
            }
        }
    }

    fun openArchiveForConcept(concept: String) {
        pendingArchiveCategoryId = null
        pendingArchiveEntity = null
        pendingArchiveQuery = concept.trim()
        navigateToArchiveFlat()
    }

    fun openArchiveForCategory(categoryId: String) {
        pendingArchiveQuery = ""
        pendingArchiveEntity = null
        pendingArchiveCategoryId = categoryId
        navigateToArchiveFlat()
    }

    fun openArchiveForEntity(entityName: String) {
        pendingArchiveQuery = ""
        pendingArchiveCategoryId = null
        pendingArchiveEntity = entityName.trim()
        navigateToArchiveFlat()
    }

    fun openArchiveForReview() {
        pendingArchiveOpenReview = true
        navigateToArchiveFlat()
    }

    fun openProjectInChat(project: ProjectLens) {
        viewModel.askWorldAboutProject(project)
        navController.navigate(ChatRoute) {
            launchSingleTop = true
        }
    }

    fun openSeededChat(prompt: String, seedItemIds: List<String>, threadTitle: String? = null) {
        viewModel.askWorldWithSeed(
            prompt = prompt,
            seedItemIds = seedItemIds,
            threadTitle = threadTitle
        )
        navController.navigate(ChatRoute) {
            launchSingleTop = true
        }
    }

    fun openCompareMemoriesInChat(source: com.example.data.MemoryItem, neighbor: com.example.data.MemoryItem) {
        openSeededChat(
            prompt = "Compare \"${source.title}\" and \"${neighbor.title}\" from my archive. What surprising thread connects them, and what concrete idea or next step could I synthesize from both?",
            seedItemIds = listOf(source.id, neighbor.id),
            threadTitle = "Echo: ${source.title.take(28)}"
        )
    }

    fun openEntityInChat(entityName: String, seedIds: List<String>) {
        openSeededChat(
            prompt = "Trace everything I've saved mentioning $entityName across my archive. What patterns, contrasting perspectives, or open threads connect these memories?",
            seedItemIds = seedIds,
            threadTitle = entityName.take(36)
        )
    }

    fun handleDailyDotPrimary(dot: DailyDotCardModel, useNavRail: Boolean) {
        when (dot.kind) {
            DailyDotKind.COLLISION_SPARK -> navigateTopLevel(DiscoverRoute)
            DailyDotKind.TOPIC_MOMENTUM -> {
                val topic = dot.topicLabel ?: dot.headline
                viewModel.createProjectFromMomentum(
                    topic = topic,
                    itemIds = dot.relatedItemIds,
                    onCreated = { id ->
                        if (useNavRail) {
                            selectedTabletProjectId = id
                            navigateTopLevel(ProjectsRoute)
                        } else {
                            navController.navigate(ProjectDetailRoute(id))
                        }
                    }
                )
            }
            DailyDotKind.TIME_CAPSULE_ECHO -> {
                openSeededChat(
                    prompt = dot.chatSeedPrompt
                        ?: "Compare these two memories from different eras in my archive and highlight the hidden thread connecting them.",
                    seedItemIds = dot.relatedItemIds,
                    threadTitle = dot.chatThreadTitle
                )
            }
            DailyDotKind.PROJECT_BRIDGE -> {
                val pid = dot.projectId
                val iid = dot.primaryItemId
                if (!pid.isNullOrBlank() && !iid.isNullOrBlank()) {
                    viewModel.pinItemToProjectById(pid, iid)
                    viewModel.dismissDailyDot(dot)
                }
            }
            DailyDotKind.BRIDGE_ENTITY -> {
                val entity = dot.entityName
                if (!entity.isNullOrBlank()) {
                    openArchiveForEntity(entity)
                }
            }
        }
    }

    fun handleDailyDotSecondary(dot: DailyDotCardModel) {
        when (dot.kind) {
            DailyDotKind.COLLISION_SPARK -> {
                openSeededChat(
                    prompt = dot.chatSeedPrompt ?: dot.headline,
                    seedItemIds = dot.relatedItemIds,
                    threadTitle = dot.chatThreadTitle
                )
            }
            DailyDotKind.TOPIC_MOMENTUM -> {
                val topic = dot.topicLabel
                if (!topic.isNullOrBlank()) {
                    openArchiveForConcept(topic)
                }
            }
            DailyDotKind.TIME_CAPSULE_ECHO -> {
                dot.secondaryItemId?.let { navController.navigate(ItemDetailRoute(it)) }
            }
            DailyDotKind.PROJECT_BRIDGE -> {
                dot.primaryItemId?.let { navController.navigate(ItemDetailRoute(it)) }
            }
            DailyDotKind.BRIDGE_ENTITY -> {
                val entity = dot.entityName
                if (!entity.isNullOrBlank()) {
                    openEntityInChat(entity, dot.relatedItemIds)
                }
            }
        }
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab == WeeklyCollisionWorker.TAB_DISCOVER) {
            navigateTopLevel(DiscoverRoute)
            onConsumeRequestedTab()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail && showTopLevelNav) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    TOP_LEVEL_TABS.forEach { tab ->
                        val selected = currentDestination?.hasRoute(tab.routeClass) == true
                        val tabLabel = stringResource(tab.labelRes)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(tab.route) },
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

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = if (showTopLevelNav) {
                    ScaffoldDefaults.contentWindowInsets
                } else {
                    WindowInsets(0, 0, 0, 0)
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useNavRail && showTopLevelNav) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp
                        ) {
                            TOP_LEVEL_TABS.forEach { tab ->
                                val selected = currentDestination?.hasRoute(tab.routeClass) == true
                                val tabLabel = stringResource(tab.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(tab.route) },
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
            ) { innerPadding ->
                val bottomInset = PaddingValues(bottom = innerPadding.calculateBottomPadding())
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottomInset)
                        .consumeWindowInsets(bottomInset)
                ) {
                    AnimatedVisibility(
                        visible = !isOnline,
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

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute
                        ) {
                            composable<HomeRoute> {
                                HomeScreen(
                                    userDisplayName = user.displayName ?: "MemoryFlow User",
                                    userPhotoUrl = user.photoUrl?.toString(),
                                    itemsState = itemsState,
                                    projectsState = projectsState,
                                    activeCollisionsCount = activeCollisionsCount,
                                    enrichingItemIds = enrichingIds,
                                    smartCategories = allSmartCategories,
                                    reviewQueueCount = reviewQueueItems.size,
                                    dailyDot = activeDailyDot,
                                    hasMoreDailyDots = hasMoreDailyDots,
                                    onDailyDotPrimaryAction = { dot -> handleDailyDotPrimary(dot, useNavRail) },
                                    onDailyDotSecondaryAction = ::handleDailyDotSecondary,
                                    onDismissDailyDot = { dot -> viewModel.dismissDailyDot(dot) },
                                    onOpenProjects = { navigateTopLevel(ProjectsRoute) },
                                    onOpenDiscover = { navigateTopLevel(DiscoverRoute) },
                                    onOpenChat = { prompt ->
                                        val cleanPrompt = prompt?.trim()
                                        if (!cleanPrompt.isNullOrEmpty()) {
                                            viewModel.askWorld(cleanPrompt)
                                        }
                                        navController.navigate(ChatRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenCapture = { showCaptureSheet = true },
                                    onOpenArchive = { navController.navigate(ArchiveRoute) },
                                    onOpenArchiveCategory = ::openArchiveForCategory,
                                    onOpenArchiveReview = ::openArchiveForReview,
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenSettings = { navigateTopLevel(MoreRoute) }
                                )
                            }

                            composable<ProjectsRoute> {
                                val existingIds = remember(allItems) { allItems.map { it.id }.toSet() }
                                if (useNavRail) {
                                    BackHandler(enabled = selectedTabletProjectId != null) {
                                        selectedTabletProjectId = null
                                    }
                                    val effectiveProjectId = selectedTabletProjectId?.takeIf { id ->
                                        allProjects.any { it.id == id }
                                    } ?: allProjects.firstOrNull()?.id
                                    val selectedProject = allProjects.firstOrNull { it.id == effectiveProjectId }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("projects_two_pane")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(0.42f)
                                                .fillMaxHeight()
                                        ) {
                                            ProjectsScreen(
                                                projectsState = projectsState,
                                                existingItemIds = existingIds,
                                                selectedProjectId = effectiveProjectId,
                                                onOpenProject = { projectId -> selectedTabletProjectId = projectId },
                                                onCreateProject = { title, subtitle, brainDump, status, coverStyle ->
                                                    viewModel.createProject(
                                                        title = title,
                                                        subtitle = subtitle,
                                                        brainDump = brainDump,
                                                        status = status,
                                                        coverStyle = coverStyle,
                                                        onCreated = { id -> selectedTabletProjectId = id }
                                                    )
                                                }
                                            )
                                        }
                                        VerticalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(0.58f)
                                                .fillMaxHeight()
                                        ) {
                                            if (selectedProject != null) {
                                                ProjectDetailScreen(
                                                    project = selectedProject,
                                                    allItems = allItems,
                                                    isSynthesizing = synthesizingProjectId == selectedProject.id,
                                                    onBack = { selectedTabletProjectId = null },
                                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                                    onRefreshLens = { p -> viewModel.refreshProjectLens(p) },
                                                    onAddQuickNote = { p, note -> viewModel.addQuickNoteToProject(p, note) },
                                                    onRemoveQuickNote = { p, idx -> viewModel.removeQuickNoteFromProject(p, idx) },
                                                    onEditProjectMeta = { p, newTitle, newSubtitle, newCover ->
                                                        viewModel.saveProjectEditsAndRefresh(
                                                            project = p,
                                                            newTitle = newTitle,
                                                            newSubtitle = newSubtitle,
                                                            newBrainDump = p.brainDump,
                                                            newStatus = p.statusEnum(),
                                                            newCoverStyle = newCover,
                                                            newNotes = p.notes,
                                                            triggerAiRefresh = false
                                                        )
                                                    },
                                                    onSaveBrainDump = { p, dump, st ->
                                                        viewModel.saveProjectEditsAndRefresh(
                                                            project = p,
                                                            newTitle = p.title,
                                                            newSubtitle = p.subtitle,
                                                            newBrainDump = dump,
                                                            newStatus = st,
                                                            newCoverStyle = p.coverStyleEnum(),
                                                            newNotes = p.notes,
                                                            triggerAiRefresh = true
                                                        )
                                                    },
                                                    onTogglePinItem = { p, itemId -> viewModel.togglePinItemInProject(p, itemId) },
                                                    onDeleteProject = { id ->
                                                        viewModel.deleteProject(id) {
                                                            if (selectedTabletProjectId == id) {
                                                                selectedTabletProjectId = null
                                                            }
                                                        }
                                                    },
                                                    onExploreInChat = ::openProjectInChat,
                                                    onHybridSearch = { q, pool -> viewModel.searchArchiveHybrid(q, pool) },
                                                    semanticIndexReady = semanticIndexStatus.isVectorSearchReady,
                                                    showBackButton = false
                                                )
                                            } else {
                                                TwoPaneEmptyPlaceholder(
                                                    icon = Icons.Outlined.Folder,
                                                    title = stringResource(R.string.two_pane_select_project_title),
                                                    subtitle = stringResource(R.string.two_pane_select_project_subtitle)
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    ProjectsScreen(
                                        projectsState = projectsState,
                                        existingItemIds = existingIds,
                                        onOpenProject = { projectId -> navController.navigate(ProjectDetailRoute(projectId)) },
                                        onCreateProject = { title, subtitle, brainDump, status, coverStyle ->
                                            viewModel.createProject(
                                                title = title,
                                                subtitle = subtitle,
                                                brainDump = brainDump,
                                                status = status,
                                                coverStyle = coverStyle,
                                                onCreated = { id -> navController.navigate(ProjectDetailRoute(id)) }
                                            )
                                        }
                                    )
                                }
                            }

                            composable<DiscoverRoute> {
                                DiscoverScreen(
                                    collisionsState = collisionsState,
                                    allItems = allItems,
                                    isGenerating = isGeneratingCollision,
                                    onSparkCollision = { viewModel.generateNewCollision() },
                                    onDismissCollision = { id -> viewModel.dismissCollision(id) },
                                    onExploreInChat = { collision ->
                                        openSeededChat(
                                            prompt = "Let's explore this collision between \"${collision.itemATitle}\" and \"${collision.itemBTitle}\": ${collision.headline}. ${collision.synthesis} How can I turn this into something tangible?",
                                            seedItemIds = listOf(collision.itemAId, collision.itemBId),
                                            threadTitle = collision.headline.take(36)
                                        )
                                    },
                                    onCreateProjectFromCollision = { collision ->
                                        viewModel.createProject(
                                            title = collision.headline.removeSuffix("?"),
                                            subtitle = "Collision: ${collision.itemATitle} + ${collision.itemBTitle}",
                                            brainDump = collision.synthesis,
                                            status = ProjectStatus.IDEA,
                                            coverStyle = CoverStyle.FOREST,
                                            onCreated = { id ->
                                                if (useNavRail) {
                                                    selectedTabletProjectId = id
                                                    navigateTopLevel(ProjectsRoute)
                                                } else {
                                                    navController.navigate(ProjectDetailRoute(id))
                                                }
                                            }
                                        )
                                    },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onConceptClick = ::openArchiveForConcept
                                )
                            }

                            composable<MoreRoute> {
                                SettingsScreen(
                                    displayName = user.displayName ?: "MemoryFlow User",
                                    email = user.email ?: "Signed in with Google",
                                    photoUrl = user.photoUrl?.toString(),
                                    savedItemsCount = allItems.size,
                                    pendingItemsCount = pendingItemsCount,
                                    projectsCount = allProjects.size,
                                    semanticIndexStatus = semanticIndexStatus,
                                    smartCategories = allSmartCategories,
                                    autoClassificationStatus = autoClassificationStatus,
                                    autoRouteProjectsEnabled = autoRouteProjectsEnabled,
                                    themeMode = themeMode,
                                    weeklyDigestEnabled = weeklyDigestEnabled,
                                    isImportingKeep = isImportingKeep,
                                    isExporting = isExporting,
                                    isDeletingAccount = isDeletingAccount,
                                    keepWorkProgress = keepWorkProgress,
                                    onSelectThemeMode = onSelectThemeMode,
                                    onToggleWeeklyDigest = { enabled -> viewModel.setWeeklyDigestEnabled(enabled) },
                                    onToggleAutoRouteProjects = { enabled -> viewModel.setAutoRouteProjectsEnabled(enabled) },
                                    onRediscoverSmartClusters = { viewModel.triggerRediscoverSmartClusters() },
                                    onRenameSmartCategory = { cid, name -> viewModel.renameSmartCategory(cid, name) },
                                    onDeleteSmartCategory = { cid -> viewModel.deleteSmartCategory(cid) },
                                    onEnrichPendingItems = { viewModel.enrichPendingOrFailedItems() },
                                    onReindexSemantic = { viewModel.reindexSemanticArchive() },
                                    onImportGoogleKeepUri = { uri ->
                                        viewModel.importGoogleKeep(context, uri)
                                    },
                                    onExportArchive = { uri, format ->
                                        viewModel.exportArchive(context, uri, format)
                                    },
                                    onDeleteAccount = {
                                        viewModel.deleteAccountAndAllData(
                                            user = user,
                                            onDeleted = {
                                                signOut(credentialManager = credentialManager, scope = scope)
                                            },
                                            onRequiresRecentLogin = {
                                                showReauthDeleteDialog = true
                                            }
                                        )
                                    },
                                    onSignOut = {
                                        viewModel.prepareForSignOut {
                                            signOut(credentialManager = credentialManager, scope = scope)
                                        }
                                    }
                                )
                            }

                            composable<ArchiveRoute> {
                                if (useNavRail) {
                                    BackHandler(enabled = selectedTabletItemId != null) {
                                        selectedTabletItemId = null
                                    }
                                    val effectiveItemId = selectedTabletItemId?.takeIf { id ->
                                        allItems.any { it.id == id }
                                    } ?: allItems.firstOrNull()?.id
                                    val selectedItem = allItems.firstOrNull { it.id == effectiveItemId }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("archive_two_pane")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(0.42f)
                                                .fillMaxHeight()
                                        ) {
                                            ArchiveScreen(
                                                itemsState = itemsState,
                                                enrichingItemIds = enrichingIds,
                                                semanticIndexStatus = semanticIndexStatus,
                                                onHybridSearch = { q, list -> viewModel.searchArchiveHybrid(q, list) },
                                                onBack = { navController.popBackStack() },
                                                onOpenItem = { itemId -> selectedTabletItemId = itemId },
                                                onOpenCapture = { showCaptureSheet = true },
                                                allProjects = allProjects,
                                                smartCategories = allSmartCategories,
                                                reviewQueueItems = reviewQueueItems,
                                                autoClassificationStatus = autoClassificationStatus,
                                                onBulkBookmark = { ids, bookmarked -> viewModel.bulkBookmarkItems(ids, bookmarked) },
                                                onBulkPinToProject = { proj, ids -> viewModel.bulkPinItemsToProject(proj, ids) },
                                                onBulkAssignCategory = { ids, cat -> viewModel.bulkAssignCategory(ids, cat) },
                                                onBulkDelete = { ids ->
                                                    viewModel.requestDeleteItems(ids) {
                                                        if (selectedTabletItemId in ids) selectedTabletItemId = null
                                                    }
                                                },
                                                onAcceptReview = { item -> viewModel.acceptClassificationReview(item) },
                                                onAcceptAllReviews = { viewModel.acceptAllReviewSuggestions() },
                                                onDismissReview = { item -> viewModel.dismissClassificationReview(item) },
                                                onUpdateItemClassification = { item, cat, newName, intent, proj ->
                                                    viewModel.updateItemClassificationManual(item, cat, newName, intent, proj)
                                                },
                                                initialQuery = pendingArchiveQuery,
                                                onConsumeInitialQuery = { pendingArchiveQuery = "" },
                                                initialCategoryId = pendingArchiveCategoryId,
                                                onConsumeInitialCategoryId = { pendingArchiveCategoryId = null },
                                                initialEntity = pendingArchiveEntity,
                                                onConsumeInitialEntity = { pendingArchiveEntity = null },
                                                entityCatalog = entityCatalog,
                                                onAskWorldAboutEntity = ::openEntityInChat,
                                                initialOpenReview = pendingArchiveOpenReview,
                                                onConsumeInitialOpenReview = { pendingArchiveOpenReview = false },
                                                selectedItemId = effectiveItemId,
                                                showBackButton = true
                                            )
                                        }
                                        VerticalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(0.58f)
                                                .fillMaxHeight()
                                        ) {
                                            if (selectedItem != null) {
                                                val selectedInsights by remember(selectedItem.id) {
                                                    viewModel.observeItemInsights(selectedItem.id)
                                                }.collectAsStateWithLifecycle(ItemDetailInsightsUiState())
                                                ItemDetailScreen(
                                                    item = selectedItem,
                                                    allItems = allItems,
                                                    allProjects = allProjects,
                                                    isEnriching = selectedItem.id in enrichingIds,
                                                    onBack = { selectedTabletItemId = null },
                                                    onToggleBookmark = { viewModel.toggleBookmark(it) },
                                                    onReEnrich = { viewModel.reEnrichItem(it) },
                                                    onUpdateWhisper = { target, w -> viewModel.updateWhisperAndReEnrich(target, w) },
                                                    onUpdateMemoryDetails = { target, title, rawText, rawUrl, whisper, concepts ->
                                                        viewModel.updateMemoryDetails(
                                                            item = target,
                                                            newTitle = title,
                                                            newRawText = rawText,
                                                            newRawUrl = rawUrl,
                                                            newWhisper = whisper,
                                                            newConcepts = concepts
                                                        )
                                                    },
                                                    onDeleteItem = { id ->
                                                        viewModel.deleteItem(id) {
                                                            if (selectedTabletItemId == id) {
                                                                selectedTabletItemId = null
                                                            }
                                                        }
                                                    },
                                                    onOpenRelatedItem = { relId -> selectedTabletItemId = relId },
                                                    onOpenProject = { projId ->
                                                        selectedTabletProjectId = projId
                                                        navigateTopLevel(ProjectsRoute)
                                                    },
                                                    onPinToProject = { proj, targetId -> viewModel.togglePinItemInProject(proj, targetId) },
                                                    onAskAboutItem = { target ->
                                                        openSeededChat(
                                                            prompt = "Looking at \"${target.title}\" and everything else in my archive, what unexpected connections, next steps, or creative builds does it spark?",
                                                            seedItemIds = listOf(target.id),
                                                            threadTitle = target.title.take(36)
                                                        )
                                                    },
                                                    onConceptClick = { concept -> pendingArchiveQuery = concept.trim() },
                                                    smartCategories = allSmartCategories,
                                                    onCategoryClick = { cid -> pendingArchiveCategoryId = cid },
                                                    onAcceptClassification = { target -> viewModel.acceptClassificationReview(target) },
                                                    onDismissClassification = { target -> viewModel.dismissClassificationReview(target) },
                                                    onUpdateClassification = { target, cat, newName, intent, proj ->
                                                        viewModel.updateItemClassificationManual(target, cat, newName, intent, proj)
                                                    },
                                                    insightsState = selectedInsights,
                                                    onEntityClick = { entity -> pendingArchiveEntity = entity.trim() },
                                                    onCompareInChat = ::openCompareMemoriesInChat,
                                                    showBackButton = false
                                                )
                                            } else {
                                                TwoPaneEmptyPlaceholder(
                                                    icon = Icons.Outlined.AutoAwesome,
                                                    title = stringResource(R.string.two_pane_select_memory_title),
                                                    subtitle = stringResource(R.string.two_pane_select_memory_subtitle)
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    ArchiveScreen(
                                        itemsState = itemsState,
                                        enrichingItemIds = enrichingIds,
                                        semanticIndexStatus = semanticIndexStatus,
                                        onHybridSearch = { q, list -> viewModel.searchArchiveHybrid(q, list) },
                                        onBack = { navController.popBackStack() },
                                        onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                        onOpenCapture = { showCaptureSheet = true },
                                        allProjects = allProjects,
                                        smartCategories = allSmartCategories,
                                        reviewQueueItems = reviewQueueItems,
                                        autoClassificationStatus = autoClassificationStatus,
                                        onBulkBookmark = { ids, bookmarked -> viewModel.bulkBookmarkItems(ids, bookmarked) },
                                        onBulkPinToProject = { proj, ids -> viewModel.bulkPinItemsToProject(proj, ids) },
                                        onBulkAssignCategory = { ids, cat -> viewModel.bulkAssignCategory(ids, cat) },
                                        onBulkDelete = { ids -> viewModel.requestDeleteItems(ids) },
                                        onAcceptReview = { item -> viewModel.acceptClassificationReview(item) },
                                        onAcceptAllReviews = { viewModel.acceptAllReviewSuggestions() },
                                        onDismissReview = { item -> viewModel.dismissClassificationReview(item) },
                                        onUpdateItemClassification = { item, cat, newName, intent, proj ->
                                            viewModel.updateItemClassificationManual(item, cat, newName, intent, proj)
                                        },
                                        initialQuery = pendingArchiveQuery,
                                        onConsumeInitialQuery = { pendingArchiveQuery = "" },
                                        initialCategoryId = pendingArchiveCategoryId,
                                        onConsumeInitialCategoryId = { pendingArchiveCategoryId = null },
                                        initialEntity = pendingArchiveEntity,
                                        onConsumeInitialEntity = { pendingArchiveEntity = null },
                                        entityCatalog = entityCatalog,
                                        onAskWorldAboutEntity = ::openEntityInChat,
                                        initialOpenReview = pendingArchiveOpenReview,
                                        onConsumeInitialOpenReview = { pendingArchiveOpenReview = false }
                                    )
                                }
                            }

                            composable<ChatRoute> {
                                ChatWorldScreen(
                                    chatState = activeChatState,
                                    threads = chatThreads,
                                    activeThreadId = activeThreadId,
                                    allItems = allItems,
                                    streamingState = chatStreamingState,
                                    semanticIndexStatus = semanticIndexStatus,
                                    onBack = { navController.popBackStack() },
                                    onSendPrompt = { q, bmp -> viewModel.askWorld(q, attachedBitmap = bmp) },
                                    onStopGenerating = { viewModel.stopChatGeneration() },
                                    onRegenerateLast = { viewModel.regenerateLastReply() },
                                    onRetryLastPrompt = { viewModel.retryLastChatPrompt() },
                                    onDismissChatError = { viewModel.dismissChatError() },
                                    onNewThread = { viewModel.startNewChatThread() },
                                    onSelectThread = { tid -> viewModel.selectChatThread(tid) },
                                    onUpdateThreadMeta = { tid, title, pinned ->
                                        viewModel.updateChatThreadMeta(tid, title, pinned)
                                    },
                                    onClearChat = { viewModel.clearActiveChatThread() },
                                    onReindexSemantic = { viewModel.reindexSemanticArchive() },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onStartProjectFromIdea = { title, body ->
                                        viewModel.createProject(
                                            title = title,
                                            subtitle = "Synthesized from Talk to Your World",
                                            brainDump = body,
                                            status = ProjectStatus.IN_PROGRESS,
                                            coverStyle = CoverStyle.SUNSET,
                                            onCreated = { id ->
                                                if (useNavRail) {
                                                    selectedTabletProjectId = id
                                                    navigateTopLevel(ProjectsRoute)
                                                } else {
                                                    navController.navigate(ProjectDetailRoute(id))
                                                }
                                            }
                                        )
                                    },
                                    isOnline = isOnline
                                )
                            }

                            composable<ProjectDetailRoute> { entry ->
                                val route = entry.toRoute<ProjectDetailRoute>()
                                val projectId = route.projectId
                                val project = allProjects.firstOrNull { it.id == projectId }
                                ProjectDetailScreen(
                                    project = project,
                                    allItems = allItems,
                                    isSynthesizing = synthesizingProjectId == projectId,
                                    onBack = { navController.popBackStack() },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onRefreshLens = { p -> viewModel.refreshProjectLens(p) },
                                    onAddQuickNote = { p, note -> viewModel.addQuickNoteToProject(p, note) },
                                    onRemoveQuickNote = { p, idx -> viewModel.removeQuickNoteFromProject(p, idx) },
                                    onEditProjectMeta = { p, newTitle, newSubtitle, newCover ->
                                        viewModel.saveProjectEditsAndRefresh(
                                            project = p,
                                            newTitle = newTitle,
                                            newSubtitle = newSubtitle,
                                            newBrainDump = p.brainDump,
                                            newStatus = p.statusEnum(),
                                            newCoverStyle = newCover,
                                            newNotes = p.notes,
                                            triggerAiRefresh = false
                                        )
                                    },
                                    onSaveBrainDump = { p, dump, st ->
                                        viewModel.saveProjectEditsAndRefresh(
                                            project = p,
                                            newTitle = p.title,
                                            newSubtitle = p.subtitle,
                                            newBrainDump = dump,
                                            newStatus = st,
                                            newCoverStyle = p.coverStyleEnum(),
                                            newNotes = p.notes,
                                            triggerAiRefresh = true
                                        )
                                    },
                                    onTogglePinItem = { p, itemId -> viewModel.togglePinItemInProject(p, itemId) },
                                    onDeleteProject = { id ->
                                        viewModel.deleteProject(id) { navController.popBackStack() }
                                    },
                                    onExploreInChat = ::openProjectInChat,
                                    onHybridSearch = { q, pool -> viewModel.searchArchiveHybrid(q, pool) },
                                    semanticIndexReady = semanticIndexStatus.isVectorSearchReady
                                )
                            }

                            composable<ItemDetailRoute> { entry ->
                                val route = entry.toRoute<ItemDetailRoute>()
                                val itemId = route.itemId
                                val item = allItems.firstOrNull { it.id == itemId }
                                val itemInsights by remember(itemId) {
                                    viewModel.observeItemInsights(itemId)
                                }.collectAsStateWithLifecycle(ItemDetailInsightsUiState())
                                ItemDetailScreen(
                                    item = item,
                                    allItems = allItems,
                                    allProjects = allProjects,
                                    isEnriching = itemId in enrichingIds,
                                    onBack = { navController.popBackStack() },
                                    onToggleBookmark = { viewModel.toggleBookmark(it) },
                                    onReEnrich = { viewModel.reEnrichItem(it) },
                                    onUpdateWhisper = { target, w -> viewModel.updateWhisperAndReEnrich(target, w) },
                                    onUpdateMemoryDetails = { target, title, rawText, rawUrl, whisper, concepts ->
                                        viewModel.updateMemoryDetails(
                                            item = target,
                                            newTitle = title,
                                            newRawText = rawText,
                                            newRawUrl = rawUrl,
                                            newWhisper = whisper,
                                            newConcepts = concepts
                                        )
                                    },
                                    onDeleteItem = { id ->
                                        viewModel.deleteItem(id) { navController.popBackStack() }
                                    },
                                    onOpenRelatedItem = { relId -> navController.navigate(ItemDetailRoute(relId)) },
                                    onOpenProject = { projId ->
                                        if (useNavRail) {
                                            selectedTabletProjectId = projId
                                            navigateTopLevel(ProjectsRoute)
                                        } else {
                                            navController.navigate(ProjectDetailRoute(projId))
                                        }
                                    },
                                    onPinToProject = { proj, targetId -> viewModel.togglePinItemInProject(proj, targetId) },
                                    onAskAboutItem = { target ->
                                        openSeededChat(
                                            prompt = "Looking at \"${target.title}\" and everything else in my archive, what unexpected connections, next steps, or creative builds does it spark?",
                                            seedItemIds = listOf(target.id),
                                            threadTitle = target.title.take(36)
                                        )
                                    },
                                    onConceptClick = ::openArchiveForConcept,
                                    smartCategories = allSmartCategories,
                                    onCategoryClick = ::openArchiveForCategory,
                                    onAcceptClassification = { target -> viewModel.acceptClassificationReview(target) },
                                    onDismissClassification = { target -> viewModel.dismissClassificationReview(target) },
                                    onUpdateClassification = { target, cat, newName, intent, proj ->
                                        viewModel.updateItemClassificationManual(target, cat, newName, intent, proj)
                                    },
                                    insightsState = itemInsights,
                                    onEntityClick = ::openArchiveForEntity,
                                    onCompareInChat = ::openCompareMemoriesInChat
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCaptureSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCaptureSheet = false },
            sheetState = sheetState,
            dragHandle = null,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            CaptureSheetContent(
                initialMode = CaptureType.URL,
                isSaving = isCapturing,
                onDismiss = { showCaptureSheet = false },
                onSaveLinkOrText = { mode, rawInput, whisper ->
                    viewModel.captureLinkOrText(
                        type = mode,
                        rawInput = rawInput,
                        userWhisper = whisper,
                        onSaved = { showCaptureSheet = false }
                    )
                },
                onSaveImage = { uri, whisper, sourceLabel ->
                    viewModel.captureImage(
                        context = context,
                        imageUri = uri,
                        userWhisper = whisper,
                        sourceLabel = sourceLabel,
                        onSaved = { showCaptureSheet = false }
                    )
                },
                onSaveVoiceMemo = { audioFile, whisper ->
                    viewModel.captureVoiceMemo(
                        audioFile = audioFile,
                        userWhisper = whisper,
                        onSaved = { showCaptureSheet = false }
                    )
                },
                onSaveDocument = { docUri, whisper ->
                    viewModel.captureDocument(
                        context = context,
                        documentUri = docUri,
                        userWhisper = whisper,
                        onSaved = { showCaptureSheet = false }
                    )
                }
            )
        }
    }

    if (showReauthDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showReauthDeleteDialog = false },
            title = { Text(stringResource(R.string.settings_reauth_title)) },
            text = { Text(stringResource(R.string.settings_reauth_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showReauthDeleteDialog = false
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                val refreshedUser = Firebase.auth.currentUser
                                if (refreshedUser != null) {
                                    viewModel.deleteAccountAndAllData(
                                        user = refreshedUser,
                                        onDeleted = {
                                            signOut(credentialManager = credentialManager, scope = scope)
                                        },
                                        onRequiresRecentLogin = {
                                            signOut(credentialManager = credentialManager, scope = scope)
                                        }
                                    )
                                }
                            },
                            onAuthError = {},
                            scope = scope
                        )
                    }
                ) {
                    Text(stringResource(R.string.action_reauth_and_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showReauthDeleteDialog = false
                        signOut(credentialManager = credentialManager, scope = scope)
                    }
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
}

@Composable
private fun TwoPaneEmptyPlaceholder(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
