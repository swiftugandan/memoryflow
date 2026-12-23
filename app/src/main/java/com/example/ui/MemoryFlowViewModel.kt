package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.EmergentTaxonomyEngine
import com.example.ai.EntitySummary
import com.example.ai.HybridMemoryRetriever
import com.example.ai.HybridSearchHit
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.MemoryAiService
import com.example.ai.OnDeviceTextEmbedder
import com.example.ai.SemanticIndexManager
import com.example.ai.SemanticIndexStatus
import com.example.ai.WorldChatAgent
import com.example.core.ConnectivityMonitor
import com.example.core.FirestoreErrorHandler
import com.example.core.ThemePreferences
import com.example.data.ArchiveExportFormat
import com.example.data.AutoClassificationStatus
import com.example.data.CaptureType
import com.example.data.ChatThreadMeta
import com.example.data.ChatThreadSummary
import com.example.data.ClassificationState
import com.example.data.CoverStyle
import com.example.data.EnrichmentStatus
import com.example.data.ImageHelper
import com.example.data.MemoryCollision
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.ThumbnailDiskCache
import com.example.data.UiState
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.data.WorldChatMessage
import com.example.data.local.SemanticCacheDao
import com.example.domain.CrossClusterBridgeInsight
import com.example.domain.DailyDotCardModel
import com.example.domain.RecurringThemeInsight
import com.example.domain.SingleItemEnrichmentOrchestrator
import com.example.ui.coordinators.AccountDataCoordinator
import com.example.ui.coordinators.AutoClassificationCoordinator
import com.example.ui.coordinators.CaptureCoordinator
import com.example.ui.coordinators.ChatSessionCoordinator
import com.example.ui.coordinators.InsightsCoordinator
import com.example.ui.coordinators.PendingDeleteCoordinator
import com.example.ui.coordinators.ProjectsAndCollisionsCoordinator
import com.example.work.AutoClassifyWorkProgress
import com.example.work.EnrichmentScheduler
import com.example.work.KeepWorkProgress
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

@Immutable
data class FeedbackMessage(
    val message: String,
    val isError: Boolean = false,
    val actionLabel: String? = null,
    val isUndoDelete: Boolean = false
)

@Immutable
data class ChatStreamingState(
    val isStreaming: Boolean = false,
    val threadId: String? = null,
    val statusLabel: String? = null,
    val toolSteps: List<String> = emptyList(),
    val partialReply: String = "",
    val groundedCount: Int = 0,
    val totalArchiveCount: Int = 0,
    val errorMessage: String? = null,
    val canRetry: Boolean = false
)

class MemoryFlowViewModel(
    private val appContext: Context,
    private val repository: MemoryRepository,
    private val aiService: MemoryAiService,
    private val urlExtractor: UrlMetadataExtractor,
    private val currentUserId: String,
    private val chatAgent: WorldChatAgent,
    private val themePreferences: ThemePreferences,
    private val semanticCacheDao: SemanticCacheDao,
    embedder: OnDeviceTextEmbedder,
    private val enrichmentOrchestrator: SingleItemEnrichmentOrchestrator,
    private val thumbnailDiskCache: ThumbnailDiskCache = ThumbnailDiskCache(),
    semanticIndexManagerOverride: SemanticIndexManager? = null
) : ViewModel() {

    private val semanticIndexManager: SemanticIndexManager = semanticIndexManagerOverride
        ?: SemanticIndexManager(
            userId = currentUserId,
            repository = repository,
            dao = semanticCacheDao,
            embedder = embedder,
            scope = viewModelScope
        )

    private val _feedbackEvents = Channel<FeedbackMessage>(capacity = Channel.BUFFERED)
    val feedbackEvents: Flow<FeedbackMessage> = _feedbackEvents.receiveAsFlow()

    private val pendingDeleteCoordinator = PendingDeleteCoordinator(
        appContext = appContext,
        currentUserId = currentUserId,
        repository = repository,
        semanticCacheDao = semanticCacheDao,
        semanticIndexManager = semanticIndexManager,
        scope = viewModelScope,
        postFeedback = ::postFeedback,
        thumbnailDiskCache = thumbnailDiskCache
    )

    val semanticIndexStatus: StateFlow<SemanticIndexStatus> = semanticIndexManager.status

    val isOnline: StateFlow<Boolean> = ConnectivityMonitor.observeIsOnline(appContext)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val weeklyDigestEnabled: StateFlow<Boolean> = themePreferences.weeklyDigestEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val autoRouteProjectsEnabled: StateFlow<Boolean> = themePreferences.autoRouteProjectsEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val keepWorkProgress: StateFlow<KeepWorkProgress> = EnrichmentScheduler
        .observeKeepBatchProgress(appContext)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), KeepWorkProgress())

    val autoClassifyWorkProgress: StateFlow<AutoClassifyWorkProgress> = EnrichmentScheduler
        .observeAutoClassifyProgress(appContext)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoClassifyWorkProgress())

    private val autoResumedItemIds = mutableSetOf<String>()
    private var autoBackfillEnqueued = false

    private fun <T> Flow<UiState<T>>.safeUiState(tag: String): StateFlow<UiState<T>> =
        this.catch { err ->
            val firestoreErr = generateSequence(err) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreErr != null) {
                FirestoreErrorHandler.logError("observe", tag, firestoreErr)
                emit(UiState.Error(FirestoreErrorHandler.userMessage(firestoreErr)))
            } else if (err is CancellationException) {
                throw err
            } else {
                FirestoreErrorHandler.logError("observe", tag, err)
                emit(UiState.Error(FirestoreErrorHandler.userMessage(err)))
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val liveItemsState: StateFlow<UiState<List<MemoryItem>>> = repository
        .observeItemsWithDeltas(currentUserId)
        .onEach { state ->
            val snapshot = (state as? UiState.Success)?.data ?: return@onEach
            semanticIndexManager.onLiveItemsDelta(snapshot)
            maybeResumeOrphanedPendingItems(snapshot.items)
            maybeEnqueueAutoClassification(snapshot.items, currentSmartCategories())
        }
        .map { state ->
            when (state) {
                is UiState.Loading -> UiState.Loading
                is UiState.Error -> UiState.Error(state.message)
                is UiState.Success -> UiState.Success(state.data.items)
            }
        }
        .safeUiState("items")

    val itemsState: StateFlow<UiState<List<MemoryItem>>> = combine(
        liveItemsState,
        semanticIndexManager.fullCorpus,
        pendingDeleteCoordinator.hiddenItemIds
    ) { live, cachedFull, hiddenIds ->
        val rawState = when (live) {
            is UiState.Loading -> {
                if (cachedFull.isNotEmpty()) UiState.Success(cachedFull) else UiState.Loading
            }
            is UiState.Error -> {
                if (cachedFull.isNotEmpty()) UiState.Success(cachedFull) else live
            }
            is UiState.Success -> {
                val merged = if (cachedFull.size > live.data.size) {
                    val liveIds = live.data.map { it.id }.toSet()
                    val extras = cachedFull.filter { it.id !in liveIds }
                    (live.data + extras).sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                } else {
                    live.data
                }
                UiState.Success(merged)
            }
        }
        if (hiddenIds.isEmpty() || rawState !is UiState.Success) {
            rawState
        } else {
            UiState.Success(rawState.data.filterNot { it.id in hiddenIds })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val rawProjectsState: StateFlow<UiState<List<ProjectLens>>> = repository
        .observeProjects(currentUserId)
        .safeUiState("projects")

    val projectsState: StateFlow<UiState<List<ProjectLens>>> = combine(
        rawProjectsState,
        pendingDeleteCoordinator.hiddenProjectIds
    ) { state, hiddenProjectIds ->
        if (hiddenProjectIds.isEmpty() || state !is UiState.Success) {
            state
        } else {
            UiState.Success(state.data.filterNot { it.id in hiddenProjectIds })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val collisionsState: StateFlow<UiState<List<MemoryCollision>>> = repository
        .observeCollisions(currentUserId)
        .safeUiState("collisions")

    val smartCategoriesState: StateFlow<UiState<List<SmartCategory>>> = repository
        .observeSmartCategories(currentUserId)
        .onEach { state ->
            val cats = (state as? UiState.Success)?.data ?: return@onEach
            val liveItems = (liveItemsState.value as? UiState.Success)?.data ?: return@onEach
            maybeEnqueueAutoClassification(liveItems, cats)
        }
        .safeUiState("smart_categories")

    val reviewQueueItems: StateFlow<List<MemoryItem>> = itemsState
        .combine(projectsState) { itemsUi, projectsUi ->
            val items = (itemsUi as? UiState.Success)?.data.orEmpty()
            val projectIds = (projectsUi as? UiState.Success)?.data.orEmpty().map { it.id }.toSet()
            items.filter { item ->
                val hasValidSuggestion = !item.suggestedProjectId.isNullOrBlank() &&
                    (projectIds.isEmpty() || item.suggestedProjectId in projectIds)
                item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW || hasValidSuggestion
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val chatThreadMetasState: StateFlow<UiState<List<ChatThreadMeta>>> = repository
        .observeChatThreadMetas(currentUserId)
        .safeUiState("chat_threads")

    private fun currentItems(): List<MemoryItem> = (itemsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentProjects(): List<ProjectLens> = (projectsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentCollisions(): List<MemoryCollision> = (collisionsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentSmartCategories(): List<SmartCategory> =
        (smartCategoriesState.value as? UiState.Success)?.data.orEmpty()

    private val classificationCoordinator = AutoClassificationCoordinator(
        appContext = appContext,
        repository = repository,
        themePreferences = themePreferences,
        scope = viewModelScope,
        currentItems = ::currentItems,
        currentProjects = ::currentProjects,
        currentSmartCategories = ::currentSmartCategories,
        reviewQueueItems = reviewQueueItems,
        postFeedback = { msg, err -> postFeedback(msg, isError = err) }
    )

    private val chatCoordinator = ChatSessionCoordinator(
        currentUserId = currentUserId,
        repository = repository,
        chatAgent = chatAgent,
        themePreferences = themePreferences,
        scope = viewModelScope,
        itemsState = itemsState,
        projectsState = projectsState,
        chatThreadMetasState = chatThreadMetasState,
        currentItems = ::currentItems,
        currentProjects = ::currentProjects,
        currentSmartCategories = ::currentSmartCategories,
        vectorsSnapshot = { semanticIndexManager.currentVectorsSnapshot() },
        embedQuery = { q -> semanticIndexManager.embedQuery(q) },
        postFeedback = { msg, err -> postFeedback(msg, isError = err) }
    )

    private val captureCoordinator = CaptureCoordinator(
        appContext = appContext,
        currentUserId = currentUserId,
        repository = repository,
        enrichmentOrchestrator = enrichmentOrchestrator,
        scope = viewModelScope,
        currentItems = ::currentItems,
        currentProjects = ::currentProjects,
        currentSmartCategories = ::currentSmartCategories,
        autoRouteProjectsEnabled = { autoRouteProjectsEnabled.value },
        vectorsSnapshot = { semanticIndexManager.currentVectorsSnapshot() },
        embedQuery = { q -> semanticIndexManager.embedQuery(q) },
        postFeedback = { msg, err -> postFeedback(msg, isError = err) },
        thumbnailDiskCache = thumbnailDiskCache
    )

    private val insightsCoordinator = InsightsCoordinator(
        appContext = appContext,
        repository = repository,
        semanticIndexManager = semanticIndexManager,
        themePreferences = themePreferences,
        scope = viewModelScope,
        itemsState = itemsState,
        projectsState = projectsState,
        collisionsState = collisionsState,
        smartCategoriesState = smartCategoriesState,
        currentProjects = ::currentProjects,
        postFeedback = { msg, err -> postFeedback(msg, isError = err) }
    )

    private val projectsAndCollisionsCoordinator = ProjectsAndCollisionsCoordinator(
        repository = repository,
        aiService = aiService,
        semanticIndexManager = semanticIndexManager,
        scope = viewModelScope,
        currentItems = ::currentItems,
        currentCollisions = ::currentCollisions,
        postFeedback = { msg, err -> postFeedback(msg, isError = err) }
    )

    private val accountDataCoordinator = AccountDataCoordinator(
        appContext = appContext,
        currentUserId = currentUserId,
        repository = repository,
        semanticIndexManager = semanticIndexManager,
        themePreferences = themePreferences,
        scope = viewModelScope,
        currentItems = ::currentItems,
        currentProjects = ::currentProjects,
        recordAutoResumedIds = { autoResumedItemIds.addAll(it) },
        stopActiveChat = { chatCoordinator.stopChatGeneration(savePartial = false) },
        commitPendingDeletes = { pendingDeleteCoordinator.commitPendingDeletesImmediately() },
        clearPendingDeleteState = { pendingDeleteCoordinator.clearAllInMemoryState() },
        postFeedback = { msg, err -> postFeedback(msg, isError = err) },
        thumbnailDiskCache = thumbnailDiskCache
    )

    val autoClassificationStatus: StateFlow<AutoClassificationStatus> = combine(
        itemsState,
        reviewQueueItems,
        autoClassifyWorkProgress
    ) { itemsUi, reviewQueue, work ->
        val items = (itemsUi as? UiState.Success)?.data.orEmpty()
        classificationCoordinator.buildStatus(items, reviewQueue, work)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoClassificationStatus())

    val entityCatalog: StateFlow<List<EntitySummary>> = insightsCoordinator.entityCatalog
    val recurringThemes: StateFlow<List<RecurringThemeInsight>> = insightsCoordinator.recurringThemes
    val crossClusterBridges: StateFlow<List<CrossClusterBridgeInsight>> = insightsCoordinator.crossClusterBridges
    val activeDailyDot: StateFlow<DailyDotCardModel?> = insightsCoordinator.activeDailyDot
    val hasMoreDailyDots: StateFlow<Boolean> = insightsCoordinator.hasMoreDailyDots
    val isCapturing: StateFlow<Boolean> = captureCoordinator.isCapturing
    val enrichingItemIds: StateFlow<Set<String>> = captureCoordinator.enrichingItemIds
    val activeThreadId: StateFlow<String> = chatCoordinator.activeThreadId
    val activeChatState: StateFlow<UiState<List<WorldChatMessage>>> = chatCoordinator.activeChatState
    val chatThreads: StateFlow<List<ChatThreadSummary>> = chatCoordinator.chatThreads
    val chatStreamingState: StateFlow<ChatStreamingState> = chatCoordinator.chatStreamingState
    val synthesizingProjectId: StateFlow<String?> = projectsAndCollisionsCoordinator.synthesizingProjectId
    val isGeneratingCollision: StateFlow<Boolean> = projectsAndCollisionsCoordinator.isGeneratingCollision
    val isImportingKeep: StateFlow<Boolean> = accountDataCoordinator.isImportingKeep
    val isExporting: StateFlow<Boolean> = accountDataCoordinator.isExporting
    val isDeletingAccount: StateFlow<Boolean> = accountDataCoordinator.isDeletingAccount

    init {
        semanticIndexManager.bootstrap()
        viewModelScope.launch(Dispatchers.IO) {
            ImageHelper.cleanupStaleCaptures(appContext)
            VoiceMemoRecorder.cleanupStaleMemos(appContext)
        }
    }

    fun onForegroundEntered() {
        pendingDeleteCoordinator.flushStaleDeletesOnForeground()
        val liveItems = (liveItemsState.value as? UiState.Success)?.data ?: return
        maybeResumeOrphanedPendingItems(liveItems)
        val cats = (smartCategoriesState.value as? UiState.Success)?.data
        if (cats != null) {
            maybeEnqueueAutoClassification(liveItems, cats)
        }
    }

    private fun maybeResumeOrphanedPendingItems(items: List<MemoryItem>) {
        val stalePending = items.filter { item ->
            item.enrichmentStatusEnum() == EnrichmentStatus.PENDING &&
                item.captureTypeEnum() != CaptureType.KEEP &&
                item.id !in enrichingItemIds.value &&
                item.id !in autoResumedItemIds
        }.take(3)
        stalePending.forEach { item ->
            autoResumedItemIds.add(item.id)
            captureCoordinator.resumePendingItemIfNotInFlight(item)
        }
    }

    private fun maybeEnqueueAutoClassification(
        items: List<MemoryItem>,
        cats: List<SmartCategory>
    ) {
        if (autoBackfillEnqueued || items.isEmpty()) return
        val hasUnclassifiedReady = items.any { item ->
            !item.classificationLocked &&
                item.enrichmentStatusEnum() != EnrichmentStatus.PENDING &&
                item.classificationStateEnum() == ClassificationState.UNCLASSIFIED
        }
        val needsClusterBootstrap = cats.isEmpty() &&
            items.size >= EmergentTaxonomyEngine.MIN_ITEMS_FOR_CLUSTERING &&
            items.any { !it.classificationLocked }

        if (hasUnclassifiedReady || needsClusterBootstrap) {
            autoBackfillEnqueued = true
            EnrichmentScheduler.enqueueAutoClassification(appContext, forceRecluster = false)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pendingDeleteCoordinator.cancelForegroundTimer()
        insightsCoordinator.clearCaches()
        semanticIndexManager.close()
    }

    fun setWeeklyDigestEnabled(enabled: Boolean) {
        viewModelScope.launch {
            themePreferences.setWeeklyDigestEnabled(enabled)
            if (enabled) {
                EnrichmentScheduler.scheduleWeeklyCollisionDigest(appContext)
                postFeedback("Weekly Collision Digest enabled.")
            } else {
                EnrichmentScheduler.cancelWeeklyCollisionDigest(appContext)
                postFeedback("Weekly Collision Digest turned off.")
            }
        }
    }

    suspend fun searchArchiveHybrid(
        query: String,
        items: List<MemoryItem>
    ): List<HybridSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return items.map {
                HybridSearchHit(
                    item = it,
                    rrfScore = 0.0,
                    cosineSimilarity = null,
                    lexicalMatched = true,
                    isSemanticOnly = false
                )
            }
        }
        val ftsRankedIds = semanticIndexManager.searchFtsIds(trimmed)
        val vectors = semanticIndexManager.currentVectorsSnapshot()
        val qVec = if (vectors.isNotEmpty()) semanticIndexManager.embedQuery(trimmed) else null
        return HybridMemoryRetriever.hybridSearch(
            query = trimmed,
            archive = items,
            queryVector = qVec,
            itemVectors = vectors,
            maxResults = items.size.coerceAtLeast(100),
            ftsRankedIds = ftsRankedIds
        )
    }

    fun reindexSemanticArchive() {
        postFeedback("Re-indexing semantic archive on device...")
        semanticIndexManager.reindexAll()
    }

    fun syncProfile(user: FirebaseUser) {
        viewModelScope.launch { repository.syncUserProfile(user) }
    }

    fun toggleBookmark(item: MemoryItem) {
        viewModelScope.launch { repository.setItemBookmarked(item.id, !item.bookmarked) }
    }

    fun bulkBookmarkItems(itemIds: List<String>, bookmarked: Boolean) {
        if (itemIds.isEmpty()) return
        viewModelScope.launch {
            repository.bulkSetBookmark(itemIds, bookmarked)
                .onSuccess {
                    val verb = if (bookmarked) "Bookmarked" else "Unbookmarked"
                    postFeedback("$verb ${itemIds.size} memories.")
                }
                .onFailure { postFeedback("Could not update bookmarks.", isError = true) }
        }
    }

    private fun postFeedback(
        message: String,
        isError: Boolean = false,
        actionLabel: String? = null,
        isUndoDelete: Boolean = false
    ) {
        _feedbackEvents.trySend(
            FeedbackMessage(
                message = message,
                isError = isError,
                actionLabel = actionLabel,
                isUndoDelete = isUndoDelete
            )
        )
    }

    // --- Auto-Classification ---
    fun setAutoRouteProjectsEnabled(enabled: Boolean) = classificationCoordinator.setAutoRouteProjectsEnabled(enabled)
    fun triggerRediscoverSmartClusters() = classificationCoordinator.triggerRediscoverSmartClusters()
    fun acceptClassificationReview(item: MemoryItem) = classificationCoordinator.acceptClassificationReview(item)
    fun acceptAllReviewSuggestions() = classificationCoordinator.acceptAllReviewSuggestions()
    fun dismissClassificationReview(item: MemoryItem) = classificationCoordinator.dismissClassificationReview(item)
    fun updateItemClassificationManual(
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens? = null
    ) = classificationCoordinator.updateItemClassificationManual(item, category, newCategoryName, intent, linkProject)
    fun bulkAssignCategory(itemIds: List<String>, category: SmartCategory) = classificationCoordinator.bulkAssignCategory(itemIds, category)
    fun renameSmartCategory(categoryId: String, newName: String) = classificationCoordinator.renameSmartCategory(categoryId, newName)
    fun deleteSmartCategory(categoryId: String) = classificationCoordinator.deleteSmartCategory(categoryId)

    // --- Capture & Enrichment ---
    fun captureLinkOrText(type: CaptureType, rawInput: String, userWhisper: String, onSaved: () -> Unit = {}) =
        captureCoordinator.captureLinkOrText(type, rawInput, userWhisper, onSaved)
    fun captureImage(context: Context, imageUri: Uri, userWhisper: String, sourceLabel: String = "Gallery", onSaved: () -> Unit = {}) =
        captureCoordinator.captureImage(context, imageUri, userWhisper, sourceLabel, onSaved)
    fun captureVoiceMemo(audioFile: File, userWhisper: String, onSaved: () -> Unit = {}) =
        captureCoordinator.captureVoiceMemo(audioFile, userWhisper, onSaved)
    fun captureDocument(context: Context, documentUri: Uri, userWhisper: String, onSaved: () -> Unit = {}) =
        captureCoordinator.captureDocument(context, documentUri, userWhisper, onSaved)
    fun reEnrichItem(item: MemoryItem) = captureCoordinator.reEnrichItem(item, forceReEnrich = true)
    fun enrichPendingOrFailedItems() = captureCoordinator.enrichPendingOrFailedItems()
    fun updateWhisperAndReEnrich(item: MemoryItem, whisper: String) = captureCoordinator.updateWhisperAndReEnrich(item, whisper)
    fun updateMemoryDetails(
        item: MemoryItem,
        newTitle: String,
        newRawText: String,
        newRawUrl: String,
        newWhisper: String,
        newConcepts: List<String>,
        onSaved: () -> Unit = {}
    ) = captureCoordinator.updateMemoryDetails(item, newTitle, newRawText, newRawUrl, newWhisper, newConcepts, onSaved)

    // --- Chat ---
    fun startNewChatThread() = chatCoordinator.startNewChatThread()
    fun selectChatThread(threadId: String) = chatCoordinator.selectChatThread(threadId)
    fun askWorldAboutProject(project: ProjectLens) = chatCoordinator.askWorldAboutProject(project)
    fun askWorldWithSeed(prompt: String, seedItemIds: List<String>, threadTitle: String? = null) =
        chatCoordinator.askWorldWithSeed(prompt, seedItemIds, threadTitle)
    fun updateChatThreadMeta(threadId: String, customTitle: String?, pinned: Boolean) =
        chatCoordinator.updateChatThreadMeta(threadId, customTitle, pinned)
    fun askWorld(question: String, saveUserMessage: Boolean = true, attachedBitmap: Bitmap? = null) =
        chatCoordinator.askWorld(question, saveUserMessage, attachedBitmap)
    fun stopChatGeneration(savePartial: Boolean = true) = chatCoordinator.stopChatGeneration(savePartial)
    fun regenerateLastReply() = chatCoordinator.regenerateLastReply()
    fun retryLastChatPrompt() = chatCoordinator.retryLastChatPrompt()
    fun dismissChatError() = chatCoordinator.dismissChatError()
    fun clearActiveChatThread() = chatCoordinator.clearActiveChatThread()

    // --- Insights ---
    fun observeItemInsights(itemId: String): Flow<ItemDetailInsightsUiState> = insightsCoordinator.observeItemInsights(itemId)
    fun dismissDailyDot(dot: DailyDotCardModel) = insightsCoordinator.dismissDailyDot(dot)
    fun pinItemToProjectById(projectId: String, itemId: String) = insightsCoordinator.pinItemToProjectById(projectId, itemId)

    // --- Projects & Collisions ---
    fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle,
        onCreated: (String) -> Unit = {}
    ) = projectsAndCollisionsCoordinator.createProject(title, subtitle, brainDump, status, coverStyle, onCreated)
    fun createProjectFromMomentum(topic: String, itemIds: List<String>, onCreated: (String) -> Unit = {}) =
        projectsAndCollisionsCoordinator.createProjectFromMomentum(topic, itemIds, onCreated)
    fun addQuickNoteToProject(project: ProjectLens, note: String) =
        projectsAndCollisionsCoordinator.addQuickNoteToProject(project, note)
    fun removeQuickNoteFromProject(project: ProjectLens, noteIndex: Int) =
        projectsAndCollisionsCoordinator.removeQuickNoteFromProject(project, noteIndex)
    fun saveProjectEditsAndRefresh(
        project: ProjectLens,
        newTitle: String,
        newSubtitle: String,
        newBrainDump: String,
        newStatus: ProjectStatus,
        newCoverStyle: CoverStyle,
        newNotes: List<String>,
        triggerAiRefresh: Boolean
    ) = projectsAndCollisionsCoordinator.saveProjectEditsAndRefresh(
        project, newTitle, newSubtitle, newBrainDump, newStatus, newCoverStyle, newNotes, triggerAiRefresh
    )
    fun refreshProjectLens(project: ProjectLens) = projectsAndCollisionsCoordinator.refreshProjectLens(project)
    fun togglePinItemInProject(project: ProjectLens, itemId: String) =
        projectsAndCollisionsCoordinator.togglePinItemInProject(project, itemId)
    fun bulkPinItemsToProject(project: ProjectLens, itemIds: List<String>) =
        projectsAndCollisionsCoordinator.bulkPinItemsToProject(project, itemIds)
    fun generateNewCollision() = projectsAndCollisionsCoordinator.generateNewCollision()
    fun dismissCollision(collisionId: String) = projectsAndCollisionsCoordinator.dismissCollision(collisionId)

    // --- Durable Undoable Deletes ---
    fun undoPendingDelete() = pendingDeleteCoordinator.undoPendingDelete()
    fun requestDeleteItems(itemIds: List<String>, onHidden: () -> Unit = {}) =
        pendingDeleteCoordinator.requestDeleteItems(itemIds, onHidden)
    fun deleteItem(itemId: String, onDeleted: () -> Unit = {}) =
        pendingDeleteCoordinator.requestDeleteItems(listOf(itemId), onHidden = onDeleted)
    fun deleteProject(projectId: String, onDeleted: () -> Unit = {}) =
        pendingDeleteCoordinator.requestDeleteProject(projectId, onHidden = onDeleted)

    // --- Account, Keep Import & Export ---
    fun prepareForSignOut(onCleared: () -> Unit) = accountDataCoordinator.prepareForSignOut(onCleared)
    fun importGoogleKeep(context: Context, uri: Uri) = accountDataCoordinator.importGoogleKeep(context, uri)
    fun exportArchive(context: Context, outputUri: Uri, format: ArchiveExportFormat) =
        accountDataCoordinator.exportArchive(context, outputUri, format)
    fun deleteAccountAndAllData(user: FirebaseUser, onDeleted: () -> Unit, onRequiresRecentLogin: () -> Unit) =
        accountDataCoordinator.deleteAccountAndAllData(user, onDeleted, onRequiresRecentLogin)
}
