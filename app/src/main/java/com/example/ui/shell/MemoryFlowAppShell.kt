package com.example.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.auth.onGoogleSignInClicked
import com.example.auth.signOut
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.UiState
import com.example.ui.navigation.ArchiveRoute
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.DiscoverRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.ItemDetailRoute
import com.example.ui.navigation.MoreRoute
import com.example.ui.navigation.ProjectDetailRoute
import com.example.ui.navigation.ProjectsRoute
import com.example.ui.theme.ThemeMode
import com.example.work.WeeklyCollisionWorker
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth

@Composable
fun MemoryFlowAuthenticatedShell(
    user: FirebaseUser,
    themeMode: ThemeMode,
    requestedTab: String?,
    onConsumeRequestedTab: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel = rememberMemoryFlowViewModel(user)

    LaunchedEffect(user.uid) { viewModel.syncProfile(user) }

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

    LifecycleStartEffect(viewModel) {
        viewModel.onForegroundEntered()
        onStopOrDispose {}
    }

    val snackbarHostState = remember { SnackbarHostState() }
    MemoryFlowFeedbackSnackbarEffect(viewModel = viewModel, snackbarHostState = snackbarHostState)

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    var lastTopLevelTabKey by rememberSaveable { mutableStateOf("home") }
    val selectedTabClass = resolveSelectedTabClass(
        currentDestination = currentDestination,
        fallbackTabClass = tabClassForKey(lastTopLevelTabKey)
    )
    LaunchedEffect(selectedTabClass) {
        lastTopLevelTabKey = tabKeyForClass(selectedTabClass)
    }

    var showCaptureSheet by remember { mutableStateOf(false) }
    var showReauthDeleteDialog by remember { mutableStateOf(false) }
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
        val poppedToExisting = navController.popBackStack(route, inclusive = false)
        if (!poppedToExisting) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = false }
                launchSingleTop = true
                restoreState = false
            }
        }
    }

    fun navigateToArchive(route: ArchiveRoute = ArchiveRoute()) {
        navController.navigate(route) {
            popUpTo<ArchiveRoute> { inclusive = true }
            launchSingleTop = true
        }
    }

    fun openArchiveForConcept(concept: String) = navigateToArchive(ArchiveRoute(initialQuery = concept.trim()))
    fun openArchiveForCategory(categoryId: String) = navigateToArchive(ArchiveRoute(initialCategoryId = categoryId))
    fun openArchiveForEntity(entityName: String) = navigateToArchive(ArchiveRoute(initialEntity = entityName.trim()))
    fun openArchiveForReview() = navigateToArchive(ArchiveRoute(openReviewQueue = true))

    fun openProjectForFormFactor(projectId: String, useNavRail: Boolean) {
        if (useNavRail) {
            selectedTabletProjectId = projectId
            navigateTopLevel(ProjectsRoute)
        } else {
            navController.navigate(ProjectDetailRoute(projectId))
        }
    }

    fun openProjectInChat(project: ProjectLens) {
        viewModel.askWorldAboutProject(project)
        navController.navigate(ChatRoute) { launchSingleTop = true }
    }

    fun openSeededChat(prompt: String, seedItemIds: List<String>, threadTitle: String? = null) {
        viewModel.askWorldWithSeed(prompt = prompt, seedItemIds = seedItemIds, threadTitle = threadTitle)
        navController.navigate(ChatRoute) { launchSingleTop = true }
    }

    fun openCompareMemoriesInChat(source: MemoryItem, neighbor: MemoryItem) {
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

    LaunchedEffect(requestedTab) {
        if (requestedTab == WeeklyCollisionWorker.TAB_DISCOVER) {
            navigateTopLevel(DiscoverRoute)
            onConsumeRequestedTab()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail) {
                MemoryFlowNavigationRail(
                    selectedTabClass = selectedTabClass,
                    onSelectRoute = ::navigateTopLevel
                )
            }

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useNavRail) {
                        MemoryFlowNavigationBar(
                            selectedTabClass = selectedTabClass,
                            onSelectRoute = ::navigateTopLevel
                        )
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
                    OfflineStatusBanner(visible = !isOnline)

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute
                        ) {
                            composable<HomeRoute> {
                                HomeDestinationHost(
                                    user = user,
                                    useNavRail = useNavRail,
                                    itemsState = itemsState,
                                    projectsState = projectsState,
                                    activeCollisionsCount = activeCollisionsCount,
                                    enrichingIds = enrichingIds,
                                    allSmartCategories = allSmartCategories,
                                    reviewQueueCount = reviewQueueItems.size,
                                    activeDailyDot = activeDailyDot,
                                    hasMoreDailyDots = hasMoreDailyDots,
                                    viewModel = viewModel,
                                    onNavigateProjects = { navigateTopLevel(ProjectsRoute) },
                                    onNavigateDiscover = { navigateTopLevel(DiscoverRoute) },
                                    onNavigateSettings = { navigateTopLevel(MoreRoute) },
                                    onOpenChat = { prompt ->
                                        val cleanPrompt = prompt?.trim()
                                        if (!cleanPrompt.isNullOrEmpty()) viewModel.askWorld(cleanPrompt)
                                        navController.navigate(ChatRoute) { launchSingleTop = true }
                                    },
                                    onOpenCapture = { showCaptureSheet = true },
                                    onOpenArchive = { navigateToArchive() },
                                    onOpenArchiveForConcept = ::openArchiveForConcept,
                                    onOpenArchiveForCategory = ::openArchiveForCategory,
                                    onOpenArchiveForEntity = ::openArchiveForEntity,
                                    onOpenArchiveForReview = ::openArchiveForReview,
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenProject = ::openProjectForFormFactor,
                                    onOpenSeededChat = ::openSeededChat,
                                    onOpenEntityInChat = ::openEntityInChat
                                )
                            }

                            composable<ProjectsRoute> {
                                ProjectsDestinationHost(
                                    useNavRail = useNavRail,
                                    viewModel = viewModel,
                                    projectsState = projectsState,
                                    allProjects = allProjects,
                                    allItems = allItems,
                                    synthesizingProjectId = synthesizingProjectId,
                                    semanticIndexStatus = semanticIndexStatus,
                                    selectedTabletProjectId = selectedTabletProjectId,
                                    onSelectTabletProjectId = { selectedTabletProjectId = it },
                                    onNavigateProjectDetail = { id -> navController.navigate(ProjectDetailRoute(id)) },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenProjectInChat = ::openProjectInChat
                                )
                            }

                            composable<DiscoverRoute> {
                                DiscoverDestinationHost(
                                    useNavRail = useNavRail,
                                    collisionsState = collisionsState,
                                    allItems = allItems,
                                    isGeneratingCollision = isGeneratingCollision,
                                    viewModel = viewModel,
                                    onOpenSeededChat = ::openSeededChat,
                                    onOpenProject = ::openProjectForFormFactor,
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenArchiveForConcept = ::openArchiveForConcept
                                )
                            }

                            composable<MoreRoute> {
                                SettingsDestinationHost(
                                    context = context,
                                    scope = scope,
                                    credentialManager = credentialManager,
                                    user = user,
                                    savedItemsCount = allItems.size,
                                    pendingItemsCount = pendingItemsCount,
                                    projectsCount = allProjects.size,
                                    semanticIndexStatus = semanticIndexStatus,
                                    allSmartCategories = allSmartCategories,
                                    autoClassificationStatus = autoClassificationStatus,
                                    autoRouteProjectsEnabled = autoRouteProjectsEnabled,
                                    themeMode = themeMode,
                                    weeklyDigestEnabled = weeklyDigestEnabled,
                                    isImportingKeep = isImportingKeep,
                                    isExporting = isExporting,
                                    isDeletingAccount = isDeletingAccount,
                                    keepWorkProgress = keepWorkProgress,
                                    viewModel = viewModel,
                                    onSelectThemeMode = onSelectThemeMode,
                                    onRequireReauthDelete = { showReauthDeleteDialog = true }
                                )
                            }

                            composable<ArchiveRoute> { entry ->
                                val archiveArgs = entry.toRoute<ArchiveRoute>()
                                var routeQuery by remember(entry.id) { mutableStateOf(archiveArgs.initialQuery) }
                                var routeCategoryId by remember(entry.id) { mutableStateOf(archiveArgs.initialCategoryId) }
                                var routeEntity by remember(entry.id) { mutableStateOf(archiveArgs.initialEntity) }
                                var routeOpenReview by remember(entry.id) { mutableStateOf(archiveArgs.openReviewQueue) }

                                ArchiveDestinationHost(
                                    useNavRail = useNavRail,
                                    viewModel = viewModel,
                                    itemsState = itemsState,
                                    allItems = allItems,
                                    allProjects = allProjects,
                                    allSmartCategories = allSmartCategories,
                                    reviewQueueItems = reviewQueueItems,
                                    enrichingIds = enrichingIds,
                                    semanticIndexStatus = semanticIndexStatus,
                                    autoClassificationStatus = autoClassificationStatus,
                                    entityCatalog = entityCatalog,
                                    routeQuery = routeQuery,
                                    onUpdateRouteQuery = { routeQuery = it },
                                    routeCategoryId = routeCategoryId,
                                    onUpdateRouteCategoryId = { routeCategoryId = it },
                                    routeEntity = routeEntity,
                                    onUpdateRouteEntity = { routeEntity = it },
                                    routeOpenReview = routeOpenReview,
                                    onConsumeRouteOpenReview = { routeOpenReview = false },
                                    selectedTabletItemId = selectedTabletItemId,
                                    onSelectTabletItemId = { selectedTabletItemId = it },
                                    onBack = { navController.popBackStack() },
                                    onOpenItemPhone = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenCapture = { showCaptureSheet = true },
                                    onOpenProjectInTwoPane = { projId ->
                                        selectedTabletProjectId = projId
                                        navigateTopLevel(ProjectsRoute)
                                    },
                                    onOpenSeededChat = ::openSeededChat,
                                    onOpenEntityInChat = ::openEntityInChat,
                                    onCompareInChat = ::openCompareMemoriesInChat
                                )
                            }

                            composable<ChatRoute> {
                                ChatDestinationHost(
                                    useNavRail = useNavRail,
                                    activeChatState = activeChatState,
                                    chatThreads = chatThreads,
                                    activeThreadId = activeThreadId,
                                    allItems = allItems,
                                    chatStreamingState = chatStreamingState,
                                    semanticIndexStatus = semanticIndexStatus,
                                    isOnline = isOnline,
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onOpenProject = ::openProjectForFormFactor
                                )
                            }

                            composable<ProjectDetailRoute> { entry ->
                                ProjectDetailDestinationHost(
                                    projectId = entry.toRoute<ProjectDetailRoute>().projectId,
                                    allProjects = allProjects,
                                    allItems = allItems,
                                    synthesizingProjectId = synthesizingProjectId,
                                    semanticIndexStatus = semanticIndexStatus,
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                    onOpenItem = { itemId -> navController.navigate(ItemDetailRoute(itemId)) },
                                    onExploreInChat = ::openProjectInChat
                                )
                            }

                            composable<ItemDetailRoute> { entry ->
                                ItemDetailDestinationHost(
                                    itemId = entry.toRoute<ItemDetailRoute>().itemId,
                                    useNavRail = useNavRail,
                                    allItems = allItems,
                                    allProjects = allProjects,
                                    allSmartCategories = allSmartCategories,
                                    enrichingIds = enrichingIds,
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                    onOpenRelatedItem = { relId -> navController.navigate(ItemDetailRoute(relId)) },
                                    onOpenProject = ::openProjectForFormFactor,
                                    onOpenSeededChat = ::openSeededChat,
                                    onOpenArchiveForConcept = ::openArchiveForConcept,
                                    onOpenArchiveForCategory = ::openArchiveForCategory,
                                    onOpenArchiveForEntity = ::openArchiveForEntity,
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
        MemoryFlowCaptureModalSheet(
            isCapturing = isCapturing,
            onDismiss = { showCaptureSheet = false },
            onSaveLinkOrText = { mode, rawInput, whisper ->
                viewModel.captureLinkOrText(mode, rawInput, whisper) { showCaptureSheet = false }
            },
            onSaveImage = { uri, whisper, sourceLabel ->
                viewModel.captureImage(context, uri, whisper, sourceLabel) { showCaptureSheet = false }
            },
            onSaveVoiceMemo = { audioFile, whisper ->
                viewModel.captureVoiceMemo(audioFile, whisper) { showCaptureSheet = false }
            },
            onSaveDocument = { docUri, whisper ->
                viewModel.captureDocument(context, docUri, whisper) { showCaptureSheet = false }
            }
        )
    }

    if (showReauthDeleteDialog) {
        ReauthDeleteAccountDialog(
            onDismiss = { showReauthDeleteDialog = false },
            onConfirmReauth = {
                showReauthDeleteDialog = false
                onGoogleSignInClicked(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = {
                        val refreshedUser = Firebase.auth.currentUser
                        if (refreshedUser != null) {
                            viewModel.deleteAccountAndAllData(
                                user = refreshedUser,
                                onDeleted = { signOut(credentialManager = credentialManager, scope = scope) },
                                onRequiresRecentLogin = { signOut(credentialManager = credentialManager, scope = scope) }
                            )
                        }
                    },
                    onAuthError = {},
                    scope = scope
                )
            },
            onCloseAndSignOut = {
                showReauthDeleteDialog = false
                signOut(credentialManager = credentialManager, scope = scope)
            }
        )
    }
}
