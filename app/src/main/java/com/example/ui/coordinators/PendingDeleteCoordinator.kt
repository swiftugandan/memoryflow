package com.example.ui.coordinators

import android.content.Context
import com.example.ai.SemanticIndexManager
import com.example.data.HighResImageStore
import com.example.data.MemoryRepository
import com.example.data.ThumbnailDiskCache
import com.example.data.local.PendingDeleteEntity
import com.example.data.local.SemanticCacheDao
import com.example.work.EnrichmentScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates undoable memory & project deletions backed by a durable Room `pending_deletes`
 * outbox and [com.example.work.PendingDeleteWorker] so deletions survive process death
 * while remaining instantaneously restorable on Undo.
 */
internal class PendingDeleteCoordinator(
    private val appContext: Context,
    private val currentUserId: String,
    private val repository: MemoryRepository,
    private val semanticCacheDao: SemanticCacheDao,
    private val semanticIndexManager: SemanticIndexManager,
    private val scope: CoroutineScope,
    private val postFeedback: (message: String, isError: Boolean, actionLabel: String?, isUndoDelete: Boolean) -> Unit,
    private val thumbnailDiskCache: ThumbnailDiskCache = ThumbnailDiskCache()
) {
    private val persistedPendingDeletes: StateFlow<List<PendingDeleteEntity>> = semanticCacheDao
        .observePendingDeletes(currentUserId)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _inMemoryDeletedItemIds = MutableStateFlow<Set<String>>(emptySet())
    private val _inMemoryDeletedProjectIds = MutableStateFlow<Set<String>>(emptySet())

    val hiddenItemIds: StateFlow<Set<String>> = combine(
        _inMemoryDeletedItemIds,
        persistedPendingDeletes
    ) { inMemory, persisted ->
        val fromRoom = persisted
            .asSequence()
            .filter { it.targetType == PendingDeleteEntity.TYPE_ITEM }
            .map { it.targetId }
            .toSet()
        if (fromRoom.isEmpty()) inMemory else inMemory + fromRoom
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val hiddenProjectIds: StateFlow<Set<String>> = combine(
        _inMemoryDeletedProjectIds,
        persistedPendingDeletes
    ) { inMemory, persisted ->
        val fromRoom = persisted
            .asSequence()
            .filter { it.targetType == PendingDeleteEntity.TYPE_PROJECT }
            .map { it.targetId }
            .toSet()
        if (fromRoom.isEmpty()) inMemory else inMemory + fromRoom
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private var pendingDeleteJob: Job? = null
    private var pendingDeleteItemBatch: List<String> = emptyList()
    private var pendingDeleteProjectId: String? = null

    fun flushStaleDeletesOnForeground() {
        scope.launch(Dispatchers.IO) {
            val staleDeletes = runCatching {
                semanticCacheDao.getPendingDeletesForUser(currentUserId)
            }.getOrDefault(emptyList())
            if (staleDeletes.isNotEmpty() && pendingDeleteJob?.isActive != true) {
                EnrichmentScheduler.enqueuePendingDeleteFlush(appContext, delaySeconds = 1L)
            }
        }
    }

    fun cancelForegroundTimer() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
    }

    fun clearAllInMemoryState() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        _inMemoryDeletedItemIds.value = emptySet()
        _inMemoryDeletedProjectIds.value = emptySet()
    }

    suspend fun commitPendingDeletesImmediately() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val itemsToCommit = pendingDeleteItemBatch.toList()
        val projectToCommit = pendingDeleteProjectId
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        _inMemoryDeletedItemIds.value = emptySet()
        _inMemoryDeletedProjectIds.value = emptySet()

        itemsToCommit.forEach { id ->
            repository.deleteItem(id).onSuccess {
                semanticIndexManager.onItemDeleted(id)
                HighResImageStore.deleteImage(appContext, currentUserId, id)
                thumbnailDiskCache.deleteThumbnail(appContext, currentUserId, id)
                removePersistedDelete(PendingDeleteEntity.TYPE_ITEM, id)
            }
        }
        if (projectToCommit != null) {
            repository.deleteProject(projectToCommit).onSuccess {
                removePersistedDelete(PendingDeleteEntity.TYPE_PROJECT, projectToCommit)
            }
        }
    }

    fun undoPendingDelete() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val restoredItems = pendingDeleteItemBatch.toList()
        val restoredProject = pendingDeleteProjectId
        val restoredCount = restoredItems.size + if (restoredProject != null) 1 else 0
        pendingDeleteItemBatch = emptyList()
        pendingDeleteProjectId = null
        _inMemoryDeletedItemIds.value = emptySet()
        _inMemoryDeletedProjectIds.value = emptySet()
        EnrichmentScheduler.cancelPendingDeleteFlush(appContext)
        scope.launch(Dispatchers.IO) {
            restoredItems.forEach { id -> removePersistedDelete(PendingDeleteEntity.TYPE_ITEM, id) }
            if (restoredProject != null) {
                removePersistedDelete(PendingDeleteEntity.TYPE_PROJECT, restoredProject)
            }
        }
        if (restoredCount > 0) {
            postFeedback("Restored.", false, null, false)
        }
    }

    fun requestDeleteItems(itemIds: List<String>, onHidden: () -> Unit = {}) {
        val unique = itemIds.distinct()
        if (unique.isEmpty()) return
        scope.launch {
            commitPendingDeletesImmediately()
            pendingDeleteItemBatch = unique
            _inMemoryDeletedItemIds.value = unique.toSet()
            withContext(Dispatchers.IO) {
                val entities = unique.map { id ->
                    PendingDeleteEntity.create(currentUserId, PendingDeleteEntity.TYPE_ITEM, id)
                }
                runCatching { semanticCacheDao.upsertPendingDeletes(entities) }
            }
            EnrichmentScheduler.enqueuePendingDeleteFlush(appContext, delaySeconds = 6L)
            onHidden()
            val label = if (unique.size == 1) "Memory deleted." else "${unique.size} memories deleted."
            postFeedback(label, false, "Undo", true)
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
                        thumbnailDiskCache.deleteThumbnail(appContext, currentUserId, id)
                        removePersistedDelete(PendingDeleteEntity.TYPE_ITEM, id)
                    } else {
                        failures++
                    }
                }
                _inMemoryDeletedItemIds.value = emptySet()
                if (failures > 0) {
                    postFeedback("Could not delete $failures item(s).", true, null, false)
                } else {
                    EnrichmentScheduler.cancelPendingDeleteFlush(appContext)
                }
            }
        }
    }

    fun requestDeleteProject(projectId: String, onHidden: () -> Unit = {}) {
        scope.launch {
            commitPendingDeletesImmediately()
            pendingDeleteProjectId = projectId
            _inMemoryDeletedProjectIds.value = setOf(projectId)
            withContext(Dispatchers.IO) {
                val entity = PendingDeleteEntity.create(currentUserId, PendingDeleteEntity.TYPE_PROJECT, projectId)
                runCatching { semanticCacheDao.upsertPendingDeletes(listOf(entity)) }
            }
            EnrichmentScheduler.enqueuePendingDeleteFlush(appContext, delaySeconds = 6L)
            onHidden()
            postFeedback("Project removed.", false, "Undo", true)
            pendingDeleteJob = launch {
                delay(5_500L)
                val toDelete = pendingDeleteProjectId
                pendingDeleteProjectId = null
                if (toDelete != null) {
                    val res = repository.deleteProject(toDelete)
                    _inMemoryDeletedProjectIds.value = emptySet()
                    if (res.isSuccess) {
                        removePersistedDelete(PendingDeleteEntity.TYPE_PROJECT, toDelete)
                        EnrichmentScheduler.cancelPendingDeleteFlush(appContext)
                    } else {
                        postFeedback("Could not delete project.", true, null, false)
                    }
                }
            }
        }
    }

    private suspend fun removePersistedDelete(type: String, id: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                semanticCacheDao.deletePendingDelete(
                    PendingDeleteEntity.create(currentUserId, type, id).key
                )
            }
        }
    }
}
