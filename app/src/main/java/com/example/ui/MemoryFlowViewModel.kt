package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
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
import com.example.data.ArchiveExporter
import com.example.data.AutoClassificationStatus
import com.example.data.CaptureType
import com.example.data.ChatThreadMeta
import com.example.data.ChatThreadSummary
import com.example.data.ClassificationState
import com.example.data.CoverStyle
import com.example.data.EnrichmentStatus
import com.example.data.GoogleKeepImporter
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryCollision
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.data.WorldChatMessage
import com.example.data.local.SemanticCacheDatabase
import com.example.domain.DailyDotCardModel
import com.example.domain.SingleItemEnrichmentOrchestrator
import com.example.ui.coordinators.AutoClassificationCoordinator
import com.example.ui.coordinators.CaptureCoordinator
import com.example.ui.coordinators.ChatSessionCoordinator
import com.example.ui.coordinators.InsightsCoordinator
import com.example.work.AutoClassifyWorkProgress
import com.example.work.EnrichmentScheduler
import com.example.work.KeepWorkProgress
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "MemoryFlowViewModel"

data class FeedbackMessage(
    val message: String,
    val isError: Boolean = false,
    val actionLabel: String? = null,
    val isUndoDelete: Boolean = false
)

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
    private val chatAgent: WorldChatAgent = WorldChatAgent(),
    private val themePreferences: ThemePreferences = ThemePreferences(appContext),
    semanticIndexManagerOverride: SemanticIndexManager? = null,
    enrichmentOrchestratorOverride: SingleItemEnrichmentOrchestrator? = null
) : ViewModel() {

    private val semanticCacheDao = SemanticCacheDatabase.getInstance(appContext).semanticCacheDao()

    private val semanticIndexManager: SemanticIndexManager = semanticIndexManagerOverride
        ?: SemanticIndexManager(
            userId = currentUserId,
            repository = repository,
            dao = semanticCacheDao,
            embedder = OnDeviceTextEmbedder(appContext),
            scope = viewModelScope
        )

    private val enrichmentOrchestrator: SingleItemEnrichmentOrchestrator = enrichmentOrchestratorOverride
        ?: SingleItemEnrichmentOrchestrator(
            repository = repository,
            aiService = aiService,
            urlExtractor = urlExtractor,
            dao = semanticCacheDao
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

    private val _pendingDeletedItemIds = MutableStateFlow<Set<String>>(emptySet())
    private val _pendingDeletedProjectIds = MutableStateFlow<Set<String>>(emptySet())
    private var pendingDeleteJob: Job? = null
    private var pendingDeleteItemBatch: List<String> = emptyList()
    private var pendingDeleteProjectId: String? = null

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
        .observeItems(currentUserId)
        .safeUiState("items")

    val itemsState: StateFlow<UiState<List<MemoryItem>>> = combine(
        liveItemsState,
        semanticIndexManager.fullCorpus,
        _pendingDeletedItemIds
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
        _pendingDeletedProjectIds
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

    val chatState: StateFlow<UiState<List<WorldChatMessage>>> = repository
        .observeChatMessages(currentUserId)
        .safeUiState("chat_messages")

    private val chatThreadMetasState: StateFlow<UiState<List<ChatThreadMeta>>> = repository
        .observeChatThreadMetas(currentUserId)
        .safeUiState("chat_threads")

    private val _synthesizingProjectId = MutableStateFlow<String?>(null)
    val synthesizingProjectId: StateFlow<String?> = _synthesizingProjectId.asStateFlow()

    private val _isGeneratingCollision = MutableStateFlow(false)
    val isGeneratingCollision: StateFlow<Boolean> = _isGeneratingCollision.asStateFlow()

    private val _isImportingKeep = MutableStateFlow(false)
    val isImportingKeep: StateFlow<Boolean> = _isImportingKeep.asStateFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _isDeletingAccount = MutableStateFlow(false)
    val isDeletingAccount: StateFlow<Boolean> = _isDeletingAccount.asStateFlow()

    private val _feedback = MutableStateFlow<FeedbackMessage?>(null)
    val feedback: StateFlow<FeedbackMessage?> = _feedback.asStateFlow()

    private val autoResumedItemIds = mutableSetOf<String>()
    private var autoBackfillEnqueued = false

    private fun currentItems(): List<MemoryItem> = (itemsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentProjects(): List<ProjectLens> = (projectsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentCollisions(): List<MemoryCollision> = (collisionsState.value as? UiState.Success)?.data.orEmpty()
    private fun currentChat(): List<WorldChatMessage> = (chatState.value as? UiState.Success)?.data.orEmpty()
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
        scope = viewModelScope,
        itemsState = itemsState,
        projectsState = projectsState,
        chatState = chatState,
        chatThreadMetasState = chatThreadMetasState,
        currentItems = ::currentItems,
        currentProjects = ::currentProjects,
        currentSmartCategories = ::currentSmartCategories,
        currentChat = ::currentChat,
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
        postFeedback = { msg, err -> postFeedback(msg, isError = err) }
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

    val autoClassificationStatus: StateFlow<AutoClassificationStatus> = combine(
        itemsState,
        reviewQueueItems,
        autoClassifyWorkProgress
    ) { itemsUi, reviewQueue, work ->
        val items = (itemsUi as? UiState.Success)?.data.orEmpty()
        classificationCoordinator.buildStatus(items, reviewQueue, work)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoClassificationStatus())

    val entityCatalog: StateFlow<List<EntitySummary>> = insightsCoordinator.entityCatalog
    val activeDailyDot: StateFlow<DailyDotCardModel?> = insightsCoordinator.activeDailyDot
    val hasMoreDailyDots: StateFlow<Boolean> = insightsCoordinator.hasMoreDailyDots

    val isCapturing: StateFlow<Boolean> = captureCoordinator.isCapturing
    val enrichingItemIds: StateFlow<Set<String>> = captureCoordinator.enrichingItemIds

    val activeThreadId: StateFlow<String> = chatCoordinator.activeThreadId
    val activeChatState: StateFlow<UiState<List<WorldChatMessage>>> = chatCoordinator.activeChatState
    val chatThreads: StateFlow<List<ChatThreadSummary>> = chatCoordinator.chatThreads
    val chatStreamingState: StateFlow<ChatStreamingState> = chatCoordinator.chatStreamingState

    init {
        semanticIndexManager.bootstrap()
        viewModelScope.launch(Dispatchers.IO) {
            ImageHelper.cleanupStaleCaptures(appContext)
            VoiceMemoRecorder.cleanupStaleMemos(appContext)
        }

        viewModelScope.launch {
            liveItemsState.collect { state ->
                val items = (state as? UiState.Success)?.data ?: return@collect
                semanticIndexManager.onLiveItemsSnapshot(items)

                // Resume orphaned PENDING captures only when not already in-flight in WorkManager or foreground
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
        }

        viewModelScope.launch {
            combine(liveItemsState, smartCategoriesState) { itemsUi, catsUi ->
                itemsUi to catsUi
            }.collect { (itemsUi, catsUi) ->
                if (autoBackfillEnqueued) return@collect
                val items = (itemsUi as? UiState.Success)?.data ?: return@collect
                val cats = (catsUi as? UiState.Success)?.data ?: return@collect
                if (items.isEmpty()) return@collect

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
        }
    }

    override fun onCleared() {
        super.onCleared()
        val itemsToFlush = pendingDeleteItemBatch.toList()
        val projectToFlush = pendingDeleteProjectId
        pendingDeleteJob?.cancel()
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        if (itemsToFlush.isNotEmpty() || projectToFlush != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                itemsToFlush.forEach { id ->
                    repository.deleteItem(id)
                    HighResImageStore.deleteImage(appContext, currentUserId, id)
                }
                if (projectToFlush != null) {
                    repository.deleteProject(projectToFlush)
                }
            }
        }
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
        val vectors = semanticIndexManager.currentVectorsSnapshot()
        val qVec = if (vectors.isNotEmpty()) semanticIndexManager.embedQuery(trimmed) else null
        return HybridMemoryRetriever.hybridSearch(
            query = trimmed,
            archive = items,
            queryVector = qVec,
            itemVectors = vectors,
            maxResults = items.size.coerceAtLeast(100)
        )
    }

    fun reindexSemanticArchive() {
        postFeedback("Re-indexing semantic archive on device...")
        semanticIndexManager.reindexAll()
    }

    fun prepareForSignOut(onCleared: () -> Unit) {
        chatCoordinator.stopChatGeneration(savePartial = false)
        viewModelScope.launch {
            commitPendingDeletesImmediately()
            semanticIndexManager.clearLocalCacheForUser()
            themePreferences.clearUserInsightState()
            withContext(Dispatchers.IO) {
                HighResImageStore.clearForUser(appContext, currentUserId)
            }
            onCleared()
        }
    }

    // --- Auto-Classification delegations ---

    fun setAutoRouteProjectsEnabled(enabled: Boolean) =
        classificationCoordinator.setAutoRouteProjectsEnabled(enabled)

    fun triggerRediscoverSmartClusters() =
        classificationCoordinator.triggerRediscoverSmartClusters()

    fun acceptClassificationReview(item: MemoryItem) =
        classificationCoordinator.acceptClassificationReview(item)

    fun acceptAllReviewSuggestions() =
        classificationCoordinator.acceptAllReviewSuggestions()

    fun dismissClassificationReview(item: MemoryItem) =
        classificationCoordinator.dismissClassificationReview(item)

    fun updateItemClassificationManual(
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens? = null
    ) = classificationCoordinator.updateItemClassificationManual(
        item = item,
        category = category,
        newCategoryName = newCategoryName,
        intent = intent,
        linkProject = linkProject
    )

    fun bulkAssignCategory(itemIds: List<String>, category: SmartCategory) =
        classificationCoordinator.bulkAssignCategory(itemIds, category)

    fun renameSmartCategory(categoryId: String, newName: String) =
        classificationCoordinator.renameSmartCategory(categoryId, newName)

    fun deleteSmartCategory(categoryId: String) =
        classificationCoordinator.deleteSmartCategory(categoryId)

    // --- Capture & Enrichment delegations ---

    fun captureLinkOrText(
        type: CaptureType,
        rawInput: String,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) = captureCoordinator.captureLinkOrText(type, rawInput, userWhisper, onSaved)

    fun captureImage(
        context: Context,
        imageUri: Uri,
        userWhisper: String,
        sourceLabel: String = "Gallery",
        onSaved: () -> Unit = {}
    ) = captureCoordinator.captureImage(context, imageUri, userWhisper, sourceLabel, onSaved)

    fun captureVoiceMemo(
        audioFile: File,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) = captureCoordinator.captureVoiceMemo(audioFile, userWhisper, onSaved)

    fun captureDocument(
        context: Context,
        documentUri: Uri,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) = captureCoordinator.captureDocument(context, documentUri, userWhisper, onSaved)

    fun reEnrichItem(item: MemoryItem) =
        captureCoordinator.reEnrichItem(item, forceReEnrich = true)

    fun enrichPendingOrFailedItems() =
        captureCoordinator.enrichPendingOrFailedItems()

    fun updateWhisperAndReEnrich(item: MemoryItem, whisper: String) =
        captureCoordinator.updateWhisperAndReEnrich(item, whisper)

    fun updateMemoryDetails(
        item: MemoryItem,
        newTitle: String,
        newRawText: String,
        newRawUrl: String,
        newWhisper: String,
        newConcepts: List<String>,
        onSaved: () -> Unit = {}
    ) = captureCoordinator.updateMemoryDetails(
        item = item,
        newTitle = newTitle,
        newRawText = newRawText,
        newRawUrl = newRawUrl,
        newWhisper = newWhisper,
        newConcepts = newConcepts,
        onSaved = onSaved
    )

    // --- Chat delegations ---

    fun startNewChatThread() = chatCoordinator.startNewChatThread()

    fun selectChatThread(threadId: String) = chatCoordinator.selectChatThread(threadId)

    fun askWorldAboutProject(project: ProjectLens) = chatCoordinator.askWorldAboutProject(project)

    fun askWorldWithSeed(
        prompt: String,
        seedItemIds: List<String>,
        threadTitle: String? = null
    ) = chatCoordinator.askWorldWithSeed(prompt, seedItemIds, threadTitle)

    fun updateChatThreadMeta(threadId: String, customTitle: String?, pinned: Boolean) =
        chatCoordinator.updateChatThreadMeta(threadId, customTitle, pinned)

    fun askWorld(
        question: String,
        saveUserMessage: Boolean = true,
        attachedBitmap: Bitmap? = null
    ) = chatCoordinator.askWorld(question, saveUserMessage, attachedBitmap)

    fun stopChatGeneration(savePartial: Boolean = true) =
        chatCoordinator.stopChatGeneration(savePartial)

    fun regenerateLastReply() = chatCoordinator.regenerateLastReply()

    fun retryLastChatPrompt() = chatCoordinator.retryLastChatPrompt()

    fun dismissChatError() = chatCoordinator.dismissChatError()

    fun clearActiveChatThread() = chatCoordinator.clearActiveChatThread()

    // --- On-Device Insights delegations ---

    fun observeItemInsights(itemId: String): Flow<ItemDetailInsightsUiState> =
        insightsCoordinator.observeItemInsights(itemId)

    fun dismissDailyDot(dot: DailyDotCardModel) =
        insightsCoordinator.dismissDailyDot(dot)

    fun pinItemToProjectById(projectId: String, itemId: String) =
        insightsCoordinator.pinItemToProjectById(projectId, itemId)

    fun createProjectFromMomentum(
        topic: String,
        itemIds: List<String>,
        onCreated: (String) -> Unit = {}
    ) {
        val cleanTitle = topic.trim()
        if (cleanTitle.isEmpty()) return
        val distinctIds = itemIds.distinct()
        viewModelScope.launch {
            repository.createProject(
                title = cleanTitle,
                subtitle = "Emerging theme from recent captures",
                brainDump = "Auto-seeded from recent memories exploring $cleanTitle.",
                status = ProjectStatus.IDEA,
                coverStyle = CoverStyle.FOREST
            ).onSuccess { projectId ->
                if (distinctIds.isNotEmpty()) {
                    repository.updateProjectPinnedItems(projectId, distinctIds)
                }
                onCreated(projectId)
                val newLens = ProjectLens(
                    id = projectId,
                    title = cleanTitle,
                    subtitle = "Emerging theme from recent captures",
                    brainDump = "Auto-seeded from recent memories exploring $cleanTitle.",
                    status = ProjectStatus.IDEA.value,
                    coverStyle = CoverStyle.FOREST.value,
                    pinnedItemIds = distinctIds
                )
                if (currentItems().isNotEmpty()) {
                    refreshProjectLens(newLens)
                }
            }.onFailure { err ->
                postFeedback(err.message ?: "Could not create project lens.", isError = true)
            }
        }
    }

    // --- Feedback & Profile ---

    private fun postFeedback(
        message: String,
        isError: Boolean = false,
        actionLabel: String? = null,
        isUndoDelete: Boolean = false
    ) {
        _feedback.value = FeedbackMessage(
            message = message,
            isError = isError,
            actionLabel = actionLabel,
            isUndoDelete = isUndoDelete
        )
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun syncProfile(user: FirebaseUser) {
        viewModelScope.launch {
            repository.syncUserProfile(user)
        }
    }

    // --- Bookmarks & Undoable Deletes ---

    fun toggleBookmark(item: MemoryItem) {
        viewModelScope.launch {
            repository.setItemBookmarked(item.id, !item.bookmarked)
        }
    }

    fun bulkBookmarkItems(itemIds: List<String>, bookmarked: Boolean) {
        if (itemIds.isEmpty()) return
        viewModelScope.launch {
            repository.bulkSetBookmark(itemIds, bookmarked)
                .onSuccess {
                    val verb = if (bookmarked) "Bookmarked" else "Unbookmarked"
                    postFeedback("$verb ${itemIds.size} memories.")
                }
                .onFailure {
                    postFeedback("Could not update bookmarks.", isError = true)
                }
        }
    }

    fun bulkPinItemsToProject(project: ProjectLens, itemIds: List<String>) {
        if (itemIds.isEmpty()) return
        val merged = (project.pinnedItemIds + itemIds).distinct()
        viewModelScope.launch {
            repository.updateProjectPinnedItems(project.id, merged)
                .onSuccess {
                    postFeedback("Pinned ${itemIds.size} memories to ${project.title}.")
                }
                .onFailure {
                    postFeedback("Could not pin memories to project.", isError = true)
                }
        }
    }

    private suspend fun commitPendingDeletesImmediately() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val itemsToCommit = pendingDeleteItemBatch.toList()
        val projectToCommit = pendingDeleteProjectId
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        _pendingDeletedItemIds.value = emptySet()
        _pendingDeletedProjectIds.value = emptySet()

        itemsToCommit.forEach { id ->
            repository.deleteItem(id).onSuccess {
                semanticIndexManager.onItemDeleted(id)
                HighResImageStore.deleteImage(appContext, currentUserId, id)
            }
        }
        if (projectToCommit != null) {
            repository.deleteProject(projectToCommit)
        }
    }

    fun undoPendingDelete() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val restoredCount = pendingDeleteItemBatch.size + if (pendingDeleteProjectId != null) 1 else 0
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        _pendingDeletedItemIds.value = emptySet()
        _pendingDeletedProjectIds.value = emptySet()
        if (restoredCount > 0) {
            postFeedback("Restored.")
        }
    }

    fun requestDeleteItem(itemId: String, onHidden: () -> Unit = {}) {
        requestDeleteItems(listOf(itemId), onHidden)
    }

    fun requestDeleteItems(itemIds: List<String>, onHidden: () -> Unit = {}) {
        val unique = itemIds.distinct()
        if (unique.isEmpty()) return
        viewModelScope.launch {
            commitPendingDeletesImmediately()
            pendingDeleteItemBatch = unique
            _pendingDeletedItemIds.value = unique.toSet()
            onHidden()
            val label = if (unique.size == 1) "Memory deleted." else "${unique.size} memories deleted."
            postFeedback(label, actionLabel = "Undo", isUndoDelete = true)
            pendingDeleteJob = launch {
                delay(5_500L)
                val toDelete = pendingDeleteItemBatch.toList()
                pendingDeleteItemBatch = emptyList()
                var failures = 0
                toDelete.forEach { id ->
                    val res = repository.deleteItem(id)
                    if (res.isSuccess) {
                        semanticIndexManager.onItemDeleted(id)
                        HighResImageStore.deleteImage(appContext, currentUserId, id)
                    } else {
                        failures++
                    }
                }
                _pendingDeletedItemIds.value = emptySet()
                if (failures > 0) {
                    postFeedback("Could not delete $failures item(s).", isError = true)
                }
            }
        }
    }

    fun deleteItem(itemId: String, onDeleted: () -> Unit = {}) {
        requestDeleteItem(itemId, onHidden = onDeleted)
    }

    // --- Projects ---

    fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle,
        onCreated: (String) -> Unit = {}
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            repository.createProject(title, subtitle, brainDump, status, coverStyle)
                .onSuccess { projectId ->
                    onCreated(projectId)
                    val newLens = ProjectLens(
                        id = projectId,
                        title = title.trim(),
                        subtitle = subtitle.trim(),
                        brainDump = brainDump.trim(),
                        status = status.value,
                        coverStyle = coverStyle.value
                    )
                    if (currentItems().isNotEmpty()) {
                        refreshProjectLens(newLens)
                    }
                }
                .onFailure { err ->
                    postFeedback(err.message ?: "Could not create project.", isError = true)
                }
        }
    }

    fun addQuickNoteToProject(project: ProjectLens, note: String) {
        val cleaned = note.trim()
        if (cleaned.isEmpty()) return
        val updatedNotes = project.notes + cleaned
        saveProjectEditsAndRefresh(
            project = project,
            newTitle = project.title,
            newSubtitle = project.subtitle,
            newBrainDump = project.brainDump,
            newStatus = project.statusEnum(),
            newCoverStyle = project.coverStyleEnum(),
            newNotes = updatedNotes,
            triggerAiRefresh = true
        )
    }

    fun removeQuickNoteFromProject(project: ProjectLens, noteIndex: Int) {
        if (noteIndex !in project.notes.indices) return
        val updatedNotes = project.notes.toMutableList().apply { removeAt(noteIndex) }
        saveProjectEditsAndRefresh(
            project = project,
            newTitle = project.title,
            newSubtitle = project.subtitle,
            newBrainDump = project.brainDump,
            newStatus = project.statusEnum(),
            newCoverStyle = project.coverStyleEnum(),
            newNotes = updatedNotes,
            triggerAiRefresh = false
        )
    }

    fun saveProjectEditsAndRefresh(
        project: ProjectLens,
        newTitle: String,
        newSubtitle: String,
        newBrainDump: String,
        newStatus: ProjectStatus,
        newCoverStyle: CoverStyle,
        newNotes: List<String>,
        triggerAiRefresh: Boolean
    ) {
        viewModelScope.launch {
            repository.updateProjectDetails(
                projectId = project.id,
                title = newTitle,
                subtitle = newSubtitle,
                brainDump = newBrainDump,
                status = newStatus,
                coverStyle = newCoverStyle,
                notes = newNotes
            ).onSuccess {
                if (triggerAiRefresh) {
                    val refreshed = project.copy(
                        title = newTitle,
                        subtitle = newSubtitle,
                        brainDump = newBrainDump,
                        status = newStatus.value,
                        coverStyle = newCoverStyle.value,
                        notes = newNotes
                    )
                    refreshProjectLens(refreshed)
                } else {
                    postFeedback("Project saved.")
                }
            }.onFailure {
                postFeedback("Unable to update project.", isError = true)
            }
        }
    }

    fun refreshProjectLens(project: ProjectLens) {
        val archive = currentItems()
        if (archive.isEmpty()) {
            postFeedback("Capture a few items first so this lens can bridge them.")
            return
        }
        viewModelScope.launch {
            _synthesizingProjectId.value = project.id
            try {
                val vectors = semanticIndexManager.currentVectorsSnapshot()
                val projectQuery = HybridMemoryRetriever.buildProjectQueryText(project)
                val projectVec = if (vectors.isNotEmpty() && projectQuery.isNotBlank()) {
                    semanticIndexManager.embedQuery(projectQuery)
                } else null
                val result = aiService.synthesizeProjectLens(
                    project = project,
                    archive = archive,
                    projectVector = projectVec,
                    itemVectors = vectors
                )
                repository.updateProjectLensSynthesis(
                    projectId = project.id,
                    aiSynthesis = result.synthesis,
                    matchedItemIds = result.matchedItemIds,
                    matchedBridges = result.matchedBridges
                )
            } catch (err: TimeoutCancellationException) {
                Log.e(TAG, "Project lens synthesis timed out", err)
                postFeedback("Lens synthesis timed out. Please try again.", isError = true)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                Log.e(TAG, "Project lens synthesis failed", err)
                postFeedback("Lens synthesis failed: ${err.message ?: "try again"}", isError = true)
            } finally {
                _synthesizingProjectId.value = null
            }
        }
    }

    fun togglePinItemInProject(project: ProjectLens, itemId: String) {
        val updated = if (itemId in project.pinnedItemIds) {
            project.pinnedItemIds - itemId
        } else {
            project.pinnedItemIds + itemId
        }
        viewModelScope.launch {
            repository.updateProjectPinnedItems(project.id, updated)
                .onSuccess {
                    val label = if (itemId in updated) "Pinned to ${project.title}" else "Unpinned from ${project.title}"
                    postFeedback(label)
                }
        }
    }

    fun requestDeleteProject(projectId: String, onHidden: () -> Unit = {}) {
        viewModelScope.launch {
            commitPendingDeletesImmediately()
            pendingDeleteProjectId = projectId
            _pendingDeletedProjectIds.value = setOf(projectId)
            onHidden()
            postFeedback("Project removed.", actionLabel = "Undo", isUndoDelete = true)
            pendingDeleteJob = launch {
                delay(5_500L)
                val toDelete = pendingDeleteProjectId
                pendingDeleteProjectId = null
                if (toDelete != null) {
                    val res = repository.deleteProject(toDelete)
                    _pendingDeletedProjectIds.value = emptySet()
                    if (res.isFailure) {
                        postFeedback("Could not delete project.", isError = true)
                    }
                }
            }
        }
    }

    fun deleteProject(projectId: String, onDeleted: () -> Unit = {}) {
        requestDeleteProject(projectId, onHidden = onDeleted)
    }

    // --- Collisions ---

    fun generateNewCollision() {
        val archive = currentItems()
        if (archive.size < 2) {
            postFeedback("Save at least 2 memories to spark a collision.")
            return
        }
        viewModelScope.launch {
            _isGeneratingCollision.value = true
            try {
                val allCollisions = currentCollisions()
                val existingPairs = allCollisions.map { c ->
                    listOf(c.itemAId, c.itemBId).sorted().joinToString(":")
                }.toSet()
                val itemUsageCounts = HybridMemoryRetriever.buildItemUsageCounts(allCollisions)

                val vectors = semanticIndexManager.currentVectorsSnapshot()
                val proposal = aiService.generateCollision(
                    archive = archive,
                    existingPairKeys = existingPairs,
                    itemVectors = vectors,
                    itemUsageCounts = itemUsageCounts
                )
                if (proposal != null) {
                    val itemA = archive.firstOrNull { it.id == proposal.itemAId }
                    val itemB = archive.firstOrNull { it.id == proposal.itemBId }
                    repository.createCollision(
                        itemAId = proposal.itemAId,
                        itemATitle = itemA?.title ?: "Saved Memory",
                        itemBId = proposal.itemBId,
                        itemBTitle = itemB?.title ?: "Saved Memory",
                        headline = proposal.headline,
                        synthesis = proposal.synthesis,
                        conceptTags = proposal.conceptTags
                    )
                }
            } catch (err: TimeoutCancellationException) {
                Log.e(TAG, "Collision generation timed out", err)
                postFeedback("Collision spark timed out. Please try again.", isError = true)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                Log.e(TAG, "Collision generation failed", err)
                postFeedback("Could not spark collision: ${err.message ?: "try again"}", isError = true)
            } finally {
                _isGeneratingCollision.value = false
            }
        }
    }

    fun dismissCollision(collisionId: String) {
        viewModelScope.launch {
            repository.dismissCollision(collisionId)
        }
    }

    // --- Keep Import, Export & Account Deletion ---

    fun importGoogleKeep(context: Context, uri: Uri) {
        if (_isImportingKeep.value) return
        viewModelScope.launch {
            _isImportingKeep.value = true
            try {
                val parsedNotes = GoogleKeepImporter.parseFromUri(context, uri, maxNotes = 2500)
                if (parsedNotes.isEmpty()) {
                    postFeedback("No readable Keep notes found in that file.", isError = true)
                    return@launch
                }

                val existingIds = currentItems().map { it.id }.toSet()
                val freshNotes = parsedNotes.filter { it.stableId !in existingIds }
                val skippedCount = parsedNotes.size - freshNotes.size

                if (freshNotes.isEmpty()) {
                    postFeedback("All ${parsedNotes.size} Keep notes are already in MemoryFlow.")
                    return@launch
                }

                val thumbnailsByNoteId = mutableMapOf<String, String>()
                withContext(Dispatchers.IO) {
                    freshNotes.forEach { note ->
                        val imgBytes = note.imageAttachmentBytes
                        if (imgBytes != null && imgBytes.isNotEmpty()) {
                            ImageHelper.encodeThumbnailFromBytes(imgBytes)?.let { b64 ->
                                thumbnailsByNoteId[note.stableId] = b64
                            }
                            HighResImageStore.saveFromBytes(appContext, currentUserId, note.stableId, imgBytes)
                        }
                    }
                }

                val pendingIds = freshNotes.filter { it.isSubstantive }.map { it.stableId }.toSet()
                autoResumedItemIds.addAll(pendingIds)

                val written = repository.batchImportKeepNotes(freshNotes, pendingIds, thumbnailsByNoteId).getOrThrow()
                val dupSuffix = if (skippedCount > 0) " ($skippedCount duplicates skipped)" else ""
                if (pendingIds.isNotEmpty()) {
                    EnrichmentScheduler.enqueueKeepBatchEnrichment(appContext)
                    postFeedback("Imported $written Keep notes$dupSuffix! Enriching ${pendingIds.size} in background...")
                } else {
                    postFeedback("Imported $written Keep notes$dupSuffix!")
                }
            } catch (err: Exception) {
                postFeedback("Keep import failed: ${err.message ?: "invalid archive"}", isError = true)
            } finally {
                _isImportingKeep.value = false
            }
        }
    }

    fun exportArchive(
        context: Context,
        outputUri: Uri,
        format: ArchiveExportFormat
    ) {
        if (_isExporting.value) return
        viewModelScope.launch {
            _isExporting.value = true
            try {
                val res = ArchiveExporter.exportToUri(
                    context = context,
                    outputUri = outputUri,
                    format = format,
                    items = currentItems(),
                    projects = currentProjects()
                )
                res.onSuccess { summary ->
                    postFeedback("Exported ${summary.memoriesCount} memories & ${summary.projectsCount} projects.")
                }.onFailure { err ->
                    postFeedback("Export failed: ${err.message ?: "unable to write file"}", isError = true)
                }
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun deleteAccountAndAllData(
        user: FirebaseUser,
        onDeleted: () -> Unit,
        onRequiresRecentLogin: () -> Unit
    ) {
        if (_isDeletingAccount.value) return
        chatCoordinator.stopChatGeneration(savePartial = false)
        viewModelScope.launch {
            _isDeletingAccount.value = true
            try {
                pendingDeleteJob?.cancel()
                pendingDeleteJob = null
                pendingDeleteItemBatch = emptyList()
                pendingDeleteProjectId = null
                _pendingDeletedItemIds.value = emptySet()
                _pendingDeletedProjectIds.value = emptySet()

                EnrichmentScheduler.cancelAllUserWork(appContext)
                repository.deleteAllUserData(user.uid).getOrThrow()
                semanticIndexManager.clearLocalCacheForUser()
                withContext(Dispatchers.IO) {
                    HighResImageStore.clearForUser(appContext, user.uid)
                    ImageHelper.cleanupStaleCaptures(appContext, maxAgeMs = 0L)
                    VoiceMemoRecorder.cleanupStaleMemos(appContext, maxAgeMs = 0L)
                }
                themePreferences.clearAll()

                try {
                    user.delete().await()
                    onDeleted()
                } catch (_: FirebaseAuthRecentLoginRequiredException) {
                    postFeedback(
                        "All cloud & local data was deleted. Please sign in once more to complete account removal.",
                        isError = true
                    )
                    onRequiresRecentLogin()
                }
            } catch (err: Exception) {
                Log.e(TAG, "Account deletion failed", err)
                postFeedback(
                    "Could not delete account: ${err.localizedMessage ?: "please try again"}",
                    isError = true
                )
            } finally {
                _isDeletingAccount.value = false
            }
        }
    }
}
