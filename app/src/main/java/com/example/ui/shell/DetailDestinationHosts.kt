package com.example.ui.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.SemanticIndexStatus
import com.example.domain.DailyDotCardModel
import com.example.auth.signOut
import com.example.data.AutoClassificationStatus
import com.example.data.ChatThreadSummary
import com.example.data.CoverStyle
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.data.WorldChatMessage
import com.example.ui.ChatStreamingState
import com.example.ui.MemoryFlowViewModel
import com.example.ui.screens.ChatWorldScreen
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ItemDetailScreen
import com.example.ui.screens.ProjectDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ThemeMode
import com.example.work.KeepWorkProgress
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun ProjectDetailDestinationHost(
    projectId: String,
    allProjects: List<ProjectLens>,
    allItems: List<MemoryItem>,
    synthesizingProjectId: String?,
    semanticIndexStatus: SemanticIndexStatus,
    viewModel: MemoryFlowViewModel,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onExploreInChat: (ProjectLens) -> Unit
) {
    val project = allProjects.firstOrNull { it.id == projectId }
    ProjectDetailScreen(
        project = project,
        allItems = allItems,
        isSynthesizing = synthesizingProjectId == projectId,
        onBack = onBack,
        onOpenItem = onOpenItem,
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
        onDeleteProject = { id -> viewModel.deleteProject(id, onDeleted = onBack) },
        onExploreInChat = onExploreInChat,
        onHybridSearch = { q, pool -> viewModel.searchArchiveHybrid(q, pool) },
        semanticIndexReady = semanticIndexStatus.isVectorSearchReady
    )
}

@Composable
internal fun ItemDetailDestinationHost(
    itemId: String,
    useNavRail: Boolean,
    allItems: List<MemoryItem>,
    allProjects: List<ProjectLens>,
    allSmartCategories: List<SmartCategory>,
    enrichingIds: Set<String>,
    viewModel: MemoryFlowViewModel,
    onBack: () -> Unit,
    onOpenRelatedItem: (String) -> Unit,
    onOpenProject: (String, Boolean) -> Unit,
    onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
    onOpenArchiveForConcept: (String) -> Unit,
    onOpenArchiveForCategory: (String) -> Unit,
    onOpenArchiveForEntity: (String) -> Unit,
    onCompareInChat: (MemoryItem, MemoryItem) -> Unit
) {
    val item = allItems.firstOrNull { it.id == itemId }
    val itemInsights by remember(itemId) {
        viewModel.observeItemInsights(itemId)
    }.collectAsStateWithLifecycle(ItemDetailInsightsUiState())

    ItemDetailScreen(
        item = item,
        allItems = allItems,
        allProjects = allProjects,
        isEnriching = itemId in enrichingIds,
        onBack = onBack,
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
        onDeleteItem = { id -> viewModel.deleteItem(id, onDeleted = onBack) },
        onOpenRelatedItem = onOpenRelatedItem,
        onOpenProject = { projId -> onOpenProject(projId, useNavRail) },
        onPinToProject = { proj, targetId -> viewModel.togglePinItemInProject(proj, targetId) },
        onAskAboutItem = { target ->
            onOpenSeededChat(
                "Looking at \"${target.title}\" and everything else in my archive, what unexpected connections, next steps, or creative builds does it spark?",
                listOf(target.id),
                target.title.take(36)
            )
        },
        onConceptClick = onOpenArchiveForConcept,
        smartCategories = allSmartCategories,
        onCategoryClick = onOpenArchiveForCategory,
        onAcceptClassification = { target -> viewModel.acceptClassificationReview(target) },
        onDismissClassification = { target -> viewModel.dismissClassificationReview(target) },
        onUpdateClassification = { target, cat, newName, intent, proj ->
            viewModel.updateItemClassificationManual(target, cat, newName, intent, proj)
        },
        insightsState = itemInsights,
        onEntityClick = onOpenArchiveForEntity,
        onCompareInChat = onCompareInChat
    )
}

@Composable
internal fun ChatDestinationHost(
    useNavRail: Boolean,
    activeChatState: UiState<List<WorldChatMessage>>,
    chatThreads: List<ChatThreadSummary>,
    activeThreadId: String,
    allItems: List<MemoryItem>,
    chatStreamingState: ChatStreamingState,
    semanticIndexStatus: SemanticIndexStatus,
    isOnline: Boolean,
    viewModel: MemoryFlowViewModel,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenProject: (String, Boolean) -> Unit
) {
    ChatWorldScreen(
        chatState = activeChatState,
        threads = chatThreads,
        activeThreadId = activeThreadId,
        allItems = allItems,
        streamingState = chatStreamingState,
        semanticIndexStatus = semanticIndexStatus,
        onBack = onBack,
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
        onOpenItem = onOpenItem,
        onStartProjectFromIdea = { title, body ->
            viewModel.createProject(
                title = title,
                subtitle = "Synthesized from Talk to Your World",
                brainDump = body,
                status = ProjectStatus.IN_PROGRESS,
                coverStyle = CoverStyle.SUNSET,
                onCreated = { id -> onOpenProject(id, useNavRail) }
            )
        },
        isOnline = isOnline
    )
}

@Composable
internal fun DiscoverDestinationHost(
    useNavRail: Boolean,
    collisionsState: UiState<List<MemoryCollision>>,
    allItems: List<MemoryItem>,
    isGeneratingCollision: Boolean,
    viewModel: MemoryFlowViewModel,
    onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
    onOpenProject: (String, Boolean) -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenArchiveForConcept: (String) -> Unit
) {
    val recurringThemes by viewModel.recurringThemes.collectAsStateWithLifecycle()
    val crossClusterBridges by viewModel.crossClusterBridges.collectAsStateWithLifecycle()

    DiscoverScreen(
        collisionsState = collisionsState,
        allItems = allItems,
        isGenerating = isGeneratingCollision,
        onSparkCollision = { viewModel.generateNewCollision() },
        onDismissCollision = { id -> viewModel.dismissCollision(id) },
        onExploreInChat = { collision ->
            onOpenSeededChat(
                "Let's explore this collision between \"${collision.itemATitle}\" and \"${collision.itemBTitle}\": ${collision.headline}. ${collision.synthesis} How can I turn this into something tangible?",
                listOf(collision.itemAId, collision.itemBId),
                collision.headline.take(36)
            )
        },
        onCreateProjectFromCollision = { collision ->
            viewModel.createProject(
                title = collision.headline.removeSuffix("?"),
                subtitle = "Collision: ${collision.itemATitle} + ${collision.itemBTitle}",
                brainDump = collision.synthesis,
                status = ProjectStatus.IDEA,
                coverStyle = CoverStyle.FOREST,
                onCreated = { id -> onOpenProject(id, useNavRail) }
            )
        },
        onOpenItem = onOpenItem,
        onConceptClick = onOpenArchiveForConcept,
        recurringThemes = recurringThemes,
        crossClusterBridges = crossClusterBridges,
        onExploreBridge = { bridge ->
            val viaNote = when {
                bridge.sharedEntities.isNotEmpty() -> " via ${bridge.sharedEntities.joinToString(", ")}"
                bridge.sharedConcepts.isNotEmpty() -> " via ${bridge.sharedConcepts.joinToString(", ")}"
                else -> ""
            }
            onOpenSeededChat(
                "Explore how my \"${bridge.clusterAName}\" and \"${bridge.clusterBName}\" themes connect$viaNote. What surprising ideas or projects sit at their intersection?",
                bridge.sampleItemIds,
                "${bridge.clusterAName} ↔ ${bridge.clusterBName}".take(36)
            )
        }
    )
}

@Composable
internal fun SettingsDestinationHost(
    context: Context,
    scope: CoroutineScope,
    credentialManager: CredentialManager,
    user: FirebaseUser,
    savedItemsCount: Int,
    pendingItemsCount: Int,
    projectsCount: Int,
    semanticIndexStatus: SemanticIndexStatus,
    allSmartCategories: List<SmartCategory>,
    autoClassificationStatus: AutoClassificationStatus,
    autoRouteProjectsEnabled: Boolean,
    themeMode: ThemeMode,
    weeklyDigestEnabled: Boolean,
    isImportingKeep: Boolean,
    isExporting: Boolean,
    isDeletingAccount: Boolean,
    keepWorkProgress: KeepWorkProgress,
    viewModel: MemoryFlowViewModel,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onRequireReauthDelete: () -> Unit
) {
    SettingsScreen(
        displayName = user.displayName ?: "MemoryFlow User",
        email = user.email ?: "Signed in with Google",
        photoUrl = user.photoUrl?.toString(),
        savedItemsCount = savedItemsCount,
        pendingItemsCount = pendingItemsCount,
        projectsCount = projectsCount,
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
        onImportGoogleKeepUri = { uri -> viewModel.importGoogleKeep(context, uri) },
        onExportArchive = { uri, format -> viewModel.exportArchive(context, uri, format) },
        onDeleteAccount = {
            viewModel.deleteAccountAndAllData(
                user = user,
                onDeleted = { signOut(credentialManager = credentialManager, scope = scope) },
                onRequiresRecentLogin = onRequireReauthDelete
            )
        },
        onSignOut = {
            viewModel.prepareForSignOut {
                signOut(credentialManager = credentialManager, scope = scope)
            }
        }
    )
}

@Composable
internal fun HomeDestinationHost(
    user: FirebaseUser,
    useNavRail: Boolean,
    itemsState: UiState<List<MemoryItem>>,
    projectsState: UiState<List<ProjectLens>>,
    activeCollisionsCount: Int,
    enrichingIds: Set<String>,
    allSmartCategories: List<SmartCategory>,
    reviewQueueCount: Int,
    activeDailyDot: DailyDotCardModel?,
    hasMoreDailyDots: Boolean,
    viewModel: MemoryFlowViewModel,
    onNavigateProjects: () -> Unit,
    onNavigateDiscover: () -> Unit,
    onNavigateSettings: () -> Unit,
    onOpenChat: (String?) -> Unit,
    onOpenCapture: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenArchiveForConcept: (String) -> Unit,
    onOpenArchiveForCategory: (String) -> Unit,
    onOpenArchiveForEntity: (String) -> Unit,
    onOpenArchiveForReview: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenProject: (String, Boolean) -> Unit,
    onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
    onOpenEntityInChat: (String, List<String>) -> Unit
) {
    HomeScreen(
        userDisplayName = user.displayName ?: "MemoryFlow User",
        userPhotoUrl = user.photoUrl?.toString(),
        itemsState = itemsState,
        projectsState = projectsState,
        activeCollisionsCount = activeCollisionsCount,
        enrichingItemIds = enrichingIds,
        smartCategories = allSmartCategories,
        reviewQueueCount = reviewQueueCount,
        dailyDot = activeDailyDot,
        hasMoreDailyDots = hasMoreDailyDots,
        onDailyDotPrimaryAction = { dot ->
            DailyDotActionRouter.handlePrimary(
                dot = dot,
                useNavRail = useNavRail,
                viewModel = viewModel,
                onNavigateDiscover = onNavigateDiscover,
                onOpenProject = onOpenProject,
                onOpenSeededChat = onOpenSeededChat,
                onOpenArchiveForEntity = onOpenArchiveForEntity
            )
        },
        onDailyDotSecondaryAction = { dot ->
            DailyDotActionRouter.handleSecondary(
                dot = dot,
                onOpenSeededChat = onOpenSeededChat,
                onOpenArchiveForConcept = onOpenArchiveForConcept,
                onOpenItemDetail = onOpenItem,
                onOpenEntityInChat = onOpenEntityInChat
            )
        },
        onDismissDailyDot = { dot -> viewModel.dismissDailyDot(dot) },
        onOpenProjects = onNavigateProjects,
        onOpenDiscover = onNavigateDiscover,
        onOpenChat = onOpenChat,
        onOpenCapture = onOpenCapture,
        onOpenArchive = onOpenArchive,
        onOpenArchiveCategory = onOpenArchiveForCategory,
        onOpenArchiveReview = onOpenArchiveForReview,
        onOpenItem = onOpenItem,
        onOpenSettings = onNavigateSettings
    )
}

