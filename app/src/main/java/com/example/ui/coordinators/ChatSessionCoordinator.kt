package com.example.ui.coordinators

import android.graphics.Bitmap
import android.util.Log
import com.example.ai.WorldChatAgent
import com.example.ai.WorldChatEvent
import com.example.ai.WorldChatReply
import com.example.core.FirestoreErrorHandler
import com.example.core.ThemePreferences
import com.example.data.ChatThreadMeta
import com.example.data.ChatThreadSummary
import com.example.data.DEFAULT_CHAT_THREAD_ID
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.data.WorldChatMessage
import com.example.ui.ChatStreamingState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val CHAT_COORD_TAG = "ChatSessionCoordinator"

/**
 * Coordinates World Chat sessions using ONLY:
 * 1. Lightweight `chat_threads` summary metadata for the thread switcher
 * 2. Active-thread-scoped `chat_messages` listener (`whereEqualTo("threadId", activeThreadId)`)
 * Plus a one-time legacy thread summary backfill per user.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatSessionCoordinator(
    private val currentUserId: String,
    private val repository: MemoryRepository,
    private val chatAgent: WorldChatAgent,
    private val themePreferences: ThemePreferences,
    private val scope: CoroutineScope,
    private val itemsState: StateFlow<UiState<List<MemoryItem>>>,
    private val projectsState: StateFlow<UiState<List<ProjectLens>>>,
    private val chatThreadMetasState: StateFlow<UiState<List<ChatThreadMeta>>>,
    private val currentItems: () -> List<MemoryItem>,
    private val currentProjects: () -> List<ProjectLens>,
    private val currentSmartCategories: () -> List<SmartCategory>,
    private val vectorsSnapshot: () -> Map<String, FloatArray>,
    private val embedQuery: suspend (String) -> FloatArray?,
    private val postFeedback: (message: String, isError: Boolean) -> Unit
) {

    private val _activeThreadId = MutableStateFlow(DEFAULT_CHAT_THREAD_ID)
    val activeThreadId: StateFlow<String> = _activeThreadId.asStateFlow()

    val activeChatState: StateFlow<UiState<List<WorldChatMessage>>> = activeThreadId
        .flatMapLatest { threadId ->
            repository.observeChatMessagesForThread(currentUserId, threadId)
        }
        .safeUiState("active_chat_thread")

    val chatThreads: StateFlow<List<ChatThreadSummary>> = combine(
        chatThreadMetasState,
        activeThreadId,
        activeChatState
    ) { metasState, currentThread, activeState ->
        val metas = (metasState as? UiState.Success)?.data.orEmpty()
        val activeMessages = (activeState as? UiState.Success)?.data.orEmpty()
        buildThreadSummaries(
            metas = metas,
            activeThreadId = currentThread,
            activeMessages = activeMessages,
            nowMs = System.currentTimeMillis()
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _chatStreamingState = MutableStateFlow(ChatStreamingState())
    val chatStreamingState: StateFlow<ChatStreamingState> = _chatStreamingState.asStateFlow()

    private var activeChatJob: Job? = null
    private var lastFailedChatPrompt: String? = null
    private var lastFailedThreadId: String? = null
    private var lastFailedSeedItemIds: List<String> = emptyList()

    init {
        scope.launch {
            val backfilledUid = runCatching {
                themePreferences.chatThreadBackfilledUidFlow.first()
            }.getOrDefault("")
            if (backfilledUid != currentUserId) {
                repository.backfillChatThreadSummaries(currentUserId)
                    .onSuccess {
                        runCatching { themePreferences.setChatThreadBackfilledUid(currentUserId) }
                    }
            }
        }
    }

    private fun currentActiveMessages(): List<WorldChatMessage> =
        (activeChatState.value as? UiState.Success)?.data.orEmpty()

    fun startNewChatThread() {
        stopChatGeneration(savePartial = false)
        _activeThreadId.value = "thread_${System.currentTimeMillis()}"
        _chatStreamingState.value = ChatStreamingState()
        lastFailedChatPrompt = null
        lastFailedThreadId = null
        lastFailedSeedItemIds = emptyList()
    }

    fun selectChatThread(threadId: String) {
        if (threadId == _activeThreadId.value) return
        stopChatGeneration(savePartial = false)
        _activeThreadId.value = threadId
        _chatStreamingState.value = ChatStreamingState()
        lastFailedChatPrompt = null
        lastFailedThreadId = null
        lastFailedSeedItemIds = emptyList()
    }

    fun askWorldAboutProject(project: ProjectLens) {
        startNewChatThread()
        val itemsById = currentItems().associateBy { it.id }
        val pinnedTitles = project.pinnedItemIds
            .mapNotNull { itemsById[it]?.title }
            .take(5)
        val prompt = buildString {
            append("Let's explore my project \"${project.title}\".")
            if (project.subtitle.isNotBlank()) {
                append(" Focus: ${project.subtitle}.")
            }
            if (project.brainDump.isNotBlank()) {
                append(" Context: ${project.brainDump.take(260)}")
            }
            if (pinnedTitles.isNotEmpty()) {
                append(" Currently pinned saves: ${pinnedTitles.joinToString(", ") { "\"$it\"" }}.")
            }
            append(" Search my archive for hidden bridges, blind spots, and concrete next steps for this project.")
        }
        val projectSeedIds = (project.pinnedItemIds + project.matchedItemIds).distinct().take(5)
        askWorld(prompt, seedItemIds = projectSeedIds)
    }

    fun askWorldWithSeed(
        prompt: String,
        seedItemIds: List<String> = emptyList(),
        threadTitle: String? = null
    ) {
        startNewChatThread()
        val cleanedTitle = threadTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        askWorld(
            question = prompt,
            saveUserMessage = true,
            seedItemIds = seedItemIds,
            initialCustomTitle = cleanedTitle
        )
    }

    fun updateChatThreadMeta(threadId: String, customTitle: String?, pinned: Boolean) {
        scope.launch {
            repository.upsertChatThreadMeta(threadId, customTitle, pinned)
                .onFailure { postFeedback("Could not update conversation.", true) }
        }
    }

    fun askWorld(
        question: String,
        saveUserMessage: Boolean = true,
        attachedBitmap: Bitmap? = null,
        seedItemIds: List<String> = emptyList(),
        initialCustomTitle: String? = null
    ) {
        val rawTrimmed = question.trim()
        if ((rawTrimmed.isEmpty() && attachedBitmap == null) || _chatStreamingState.value.isStreaming) {
            if (attachedBitmap != null) runCatching { attachedBitmap.recycle() }
            return
        }
        val effectiveQuestion = rawTrimmed.ifBlank { "Analyze this attached image and connect it to my archive." }
        val persistedUserText = if (attachedBitmap != null && rawTrimmed.isNotBlank()) {
            "[Photo attached] $rawTrimmed"
        } else if (attachedBitmap != null) {
            "[Photo attached] Analyze this image against my archive"
        } else {
            rawTrimmed
        }

        val targetThreadId = _activeThreadId.value
        activeChatJob?.cancel()
        activeChatJob = scope.launch {
            _chatStreamingState.value = ChatStreamingState(
                isStreaming = true,
                threadId = targetThreadId,
                statusLabel = "Loading your saved world..."
            )
            lastFailedChatPrompt = null
            lastFailedThreadId = null
            lastFailedSeedItemIds = emptyList()

            if (itemsState.value is UiState.Loading) {
                withTimeoutOrNull(4_000L) {
                    itemsState.first { it !is UiState.Loading }
                }
            }
            if (projectsState.value is UiState.Loading) {
                withTimeoutOrNull(2_000L) {
                    projectsState.first { it !is UiState.Loading }
                }
            }

            val threadHistory = currentActiveMessages()

            if (saveUserMessage) {
                val writeResult = repository.addChatMessage(
                    role = "user",
                    text = persistedUserText,
                    threadId = targetThreadId,
                    initialCustomTitle = initialCustomTitle
                )
                if (writeResult.isFailure) {
                    val err = writeResult.exceptionOrNull()
                    Log.e(CHAT_COORD_TAG, "Failed to persist user chat message", err)
                    if (attachedBitmap != null) runCatching { attachedBitmap.recycle() }
                    lastFailedChatPrompt = effectiveQuestion
                    lastFailedThreadId = targetThreadId
                    lastFailedSeedItemIds = seedItemIds
                    _chatStreamingState.value = ChatStreamingState(
                        isStreaming = false,
                        threadId = targetThreadId,
                        errorMessage = "Could not send message (${err?.localizedMessage ?: "offline"}). Tap Retry.",
                        canRetry = true
                    )
                    return@launch
                }
            }

            try {
                var finalReply: WorldChatReply? = null
                chatAgent.streamAskWorld(
                    question = effectiveQuestion,
                    archive = currentItems(),
                    projects = currentProjects(),
                    smartCategories = currentSmartCategories(),
                    threadHistory = threadHistory,
                    itemVectors = vectorsSnapshot(),
                    embedQuery = embedQuery,
                    attachedBitmap = attachedBitmap,
                    seedItemIds = seedItemIds
                ).collect { event ->
                    when (event) {
                        is WorldChatEvent.GroundedContext -> {
                            _chatStreamingState.update {
                                it.copy(
                                    groundedCount = event.candidateCount,
                                    totalArchiveCount = event.totalArchiveCount
                                )
                            }
                        }

                        is WorldChatEvent.Status -> {
                            _chatStreamingState.update {
                                it.copy(statusLabel = event.label)
                            }
                        }

                        is WorldChatEvent.ToolActivity -> {
                            _chatStreamingState.update {
                                it.copy(
                                    statusLabel = event.summary,
                                    toolSteps = (it.toolSteps + event.summary).distinct().takeLast(4)
                                )
                            }
                        }

                        is WorldChatEvent.TextDelta -> {
                            _chatStreamingState.update {
                                it.copy(
                                    statusLabel = null,
                                    partialReply = event.visibleText
                                )
                            }
                        }

                        is WorldChatEvent.Completed -> {
                            finalReply = event.reply
                        }
                    }
                }

                val completed = finalReply
                if (completed != null) {
                    val saveReply = repository.addChatMessage(
                        role = "model",
                        text = completed.reply,
                        threadId = targetThreadId,
                        citedItemIds = completed.citedItemIds,
                        ideaTitle = completed.ideaTitle,
                        ideaBody = completed.ideaBody,
                        ideaTags = completed.ideaTags
                    )
                    if (saveReply.isFailure) {
                        Log.e(CHAT_COORD_TAG, "Failed to save AI chat reply", saveReply.exceptionOrNull())
                        postFeedback("Reply generated, but failed to sync to cloud.", true)
                    }
                    _chatStreamingState.value = ChatStreamingState()
                } else {
                    lastFailedChatPrompt = effectiveQuestion
                    lastFailedThreadId = targetThreadId
                    _chatStreamingState.value = ChatStreamingState(
                        isStreaming = false,
                        threadId = targetThreadId,
                        errorMessage = "Synthesis returned an empty response. Tap Retry to try again.",
                        canRetry = true
                    )
                }
            } catch (err: TimeoutCancellationException) {
                Log.e(CHAT_COORD_TAG, "Talk to Your World synthesis timed out", err)
                lastFailedChatPrompt = effectiveQuestion
                lastFailedThreadId = targetThreadId
                lastFailedSeedItemIds = seedItemIds
                _chatStreamingState.value = ChatStreamingState(
                    isStreaming = false,
                    threadId = targetThreadId,
                    errorMessage = "Synthesis timed out while searching your archive. Tap Retry to try again.",
                    canRetry = true
                )
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                Log.e(CHAT_COORD_TAG, "Talk to Your World synthesis failed", err)
                lastFailedChatPrompt = effectiveQuestion
                lastFailedThreadId = targetThreadId
                lastFailedSeedItemIds = seedItemIds
                _chatStreamingState.value = ChatStreamingState(
                    isStreaming = false,
                    threadId = targetThreadId,
                    errorMessage = err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not synthesize your archive right now. Tap Retry to try again.",
                    canRetry = true
                )
            } finally {
                if (attachedBitmap != null && !attachedBitmap.isRecycled) {
                    runCatching { attachedBitmap.recycle() }
                }
            }
        }
    }

    fun stopChatGeneration(savePartial: Boolean = true) {
        val current = _chatStreamingState.value
        activeChatJob?.cancel()
        activeChatJob = null
        val partial = current.partialReply.trim()
        val tid = current.threadId ?: _activeThreadId.value
        _chatStreamingState.value = ChatStreamingState()
        if (savePartial && current.isStreaming && partial.length >= 40) {
            scope.launch {
                repository.addChatMessage(
                    role = "model",
                    text = "$partial\n\n*(Stopped)*",
                    threadId = tid
                )
            }
        }
    }

    fun regenerateLastReply() {
        if (_chatStreamingState.value.isStreaming) return
        val threadMsgs = currentActiveMessages()
        val lastModel = threadMsgs.lastOrNull { it.role == "model" }
        val lastUser = threadMsgs.lastOrNull { it.role == "user" } ?: return

        scope.launch {
            if (lastModel != null && threadMsgs.lastOrNull()?.id == lastModel.id) {
                val previousPreview = threadMsgs.dropLast(1).lastOrNull()?.text
                repository.deleteChatMessage(
                    messageId = lastModel.id,
                    threadId = _activeThreadId.value,
                    updatedLastPreview = previousPreview
                )
            }
            askWorld(lastUser.text, saveUserMessage = false)
        }
    }

    fun retryLastChatPrompt() {
        val prompt = lastFailedChatPrompt ?: return
        val tid = lastFailedThreadId ?: _activeThreadId.value
        val seeds = lastFailedSeedItemIds
        _activeThreadId.value = tid
        val threadMsgs = currentActiveMessages()
        val alreadyPersisted = threadMsgs.lastOrNull()?.let {
            it.role == "user" && it.text.trim().equals(prompt.trim(), ignoreCase = true)
        } == true
        askWorld(prompt, saveUserMessage = !alreadyPersisted, seedItemIds = seeds)
    }

    fun dismissChatError() {
        _chatStreamingState.update { it.copy(errorMessage = null, canRetry = false) }
        lastFailedChatPrompt = null
        lastFailedThreadId = null
        lastFailedSeedItemIds = emptyList()
    }

    fun clearActiveChatThread() {
        val tid = _activeThreadId.value
        stopChatGeneration(savePartial = false)
        scope.launch {
            lastFailedChatPrompt = null
            lastFailedThreadId = null
            lastFailedSeedItemIds = emptyList()
            repository.clearChatThread(tid)
                .onSuccess {
                    repository.deleteChatThreadMeta(tid)
                    postFeedback("Conversation cleared.", false)
                }
        }
    }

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
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    companion object {
        /**
         * Pure thread-switcher summary builder using `chat_threads` metadata plus live active-thread
         * messages, eliminating the need for a permanent global `chat_messages` listener.
         */
        fun buildThreadSummaries(
            metas: List<ChatThreadMeta>,
            activeThreadId: String,
            activeMessages: List<WorldChatMessage>,
            nowMs: Long = System.currentTimeMillis()
        ): List<ChatThreadSummary> {
            val metasById = metas
                .filter { it.threadId.isNotBlank() }
                .associateBy { it.threadId }

            val summaries = metasById.values.map { meta ->
                val isActive = meta.threadId == activeThreadId
                val liveMsgs = if (isActive) activeMessages else emptyList()
                val liveFirstUser = liveMsgs.firstOrNull { it.role == "user" }?.text?.trim()?.take(48)
                val liveLast = liveMsgs.lastOrNull()
                val fallbackTitle = if (meta.threadId == DEFAULT_CHAT_THREAD_ID) {
                    "Main Conversation"
                } else {
                    "Conversation"
                }
                val resolvedTitle = meta.customTitle?.takeIf { it.isNotBlank() }
                    ?: meta.autoTitle?.takeIf { it.isNotBlank() }
                    ?: liveFirstUser
                    ?: fallbackTitle
                val resolvedCount = maxOf(meta.messageCount ?: 0, liveMsgs.size)
                val resolvedPreview = liveLast?.text?.trim()?.take(80)
                    ?: meta.lastMessagePreview?.trim()?.take(80)
                    ?: ""
                val resolvedUpdatedMs = maxOf(
                    liveLast?.createdAt?.toDate()?.time ?: 0L,
                    meta.lastMessageAt?.toDate()?.time ?: 0L,
                    meta.updatedAt?.toDate()?.time ?: 0L
                )
                ChatThreadSummary(
                    threadId = meta.threadId,
                    title = resolvedTitle,
                    lastMessagePreview = resolvedPreview,
                    messageCount = resolvedCount,
                    updatedAtMillis = resolvedUpdatedMs,
                    pinned = meta.pinned,
                    customTitle = meta.customTitle
                )
            }.sortedWith(
                compareByDescending<ChatThreadSummary> { it.pinned }
                    .thenByDescending { it.updatedAtMillis }
            ).toMutableList()

            if (summaries.none { it.threadId == activeThreadId }) {
                val firstUser = activeMessages.firstOrNull { it.role == "user" }?.text?.trim()?.take(48)
                val lastMsg = activeMessages.lastOrNull()
                val title = firstUser ?: if (activeThreadId == DEFAULT_CHAT_THREAD_ID && activeMessages.isNotEmpty()) {
                    "Main Conversation"
                } else {
                    "New Conversation"
                }
                summaries.add(
                    0,
                    ChatThreadSummary(
                        threadId = activeThreadId,
                        title = title,
                        lastMessagePreview = lastMsg?.text?.trim()?.take(80)
                            ?: "Start asking about your saved world...",
                        messageCount = activeMessages.size,
                        updatedAtMillis = lastMsg?.createdAt?.toDate()?.time ?: nowMs,
                        pinned = false,
                        customTitle = null
                    )
                )
            }
            return summaries.toList()
        }
    }
}
