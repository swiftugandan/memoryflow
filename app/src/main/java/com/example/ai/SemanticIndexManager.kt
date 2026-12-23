package com.example.ai

import android.util.Log
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.FtsQueryBuilder
import com.example.data.local.MemoryEdgeEntity
import com.example.data.local.MemoryEmbeddingEntity
import com.example.data.local.SemanticCacheDao
import com.example.data.local.VectorBlobCodec
import com.example.domain.CorpusDeltaPlanner
import com.example.domain.FirestoreItemSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private const val INDEX_TAG = "SemanticIndexManager"

/**
 * Coordinates the on-device full-corpus Room mirror + MediaPipe vector index for a single signed-in user.
 *
 * - Merges Firestore's live 500-item stream with paginated older items cached in Room so the full corpus
 *   (up to 10,000+ items) is searchable and discoverable.
 * - Computes L2-normalized embeddings incrementally using SHA-256 content hashes so unchanged items
 *   are never re-embedded across app restarts.
 * - Keeps an in-memory vector map for sub-10ms cosine scans across thousands of memories.
 */
class SemanticIndexManager(
    private val userId: String,
    private val repository: MemoryRepository,
    private val dao: SemanticCacheDao,
    private val embedder: OnDeviceTextEmbedder,
    private val scope: CoroutineScope
) {
    private val indexMutex = Mutex()
    private val vectorMap = ConcurrentHashMap<String, FloatArray>()
    private val hashMap = ConcurrentHashMap<String, String>()

    private val _fullCorpus = MutableStateFlow<List<MemoryItem>>(emptyList())
    val fullCorpus: StateFlow<List<MemoryItem>> = _fullCorpus.asStateFlow()

    private val _status = MutableStateFlow(SemanticIndexStatus())
    val status: StateFlow<SemanticIndexStatus> = _status.asStateFlow()

    private val _vectorsVersion = MutableStateFlow(0L)
    val vectorsVersion: StateFlow<Long> = _vectorsVersion.asStateFlow()

    private var indexingJob: Job? = null
    private var backfillJob: Job? = null
    private var hasLoadedLocalCache = false
    private var hasCompletedBackfill = false

    fun currentVectorsSnapshot(): Map<String, FloatArray> = HashMap(vectorMap)

    private fun bumpVectorsVersion() {
        _vectorsVersion.update { it + 1L }
    }

    /**
     * Bootstraps cached memories + embeddings immediately from Room on startup,
     * then launches a quiet paginated Firestore backfill for archives larger than 500 items.
     */
    fun bootstrap() {
        scope.launch(Dispatchers.IO) {
            try {
                val cachedEntities = dao.getCachedMemories(userId)
                val cachedEmbeddings = dao.getEmbeddingsForUser(userId)

                cachedEmbeddings.forEach { emb ->
                    if (emb.modelVersion == EMBEDDER_MODEL_VERSION) {
                        val vec = VectorBlobCodec.decode(emb.vectorBlob)
                        if (vec.isNotEmpty()) {
                            vectorMap[emb.itemId] = vec
                            hashMap[emb.itemId] = emb.contentHash
                        }
                    }
                }
                hasLoadedLocalCache = true
                if (vectorMap.isNotEmpty()) {
                    bumpVectorsVersion()
                }

                if (cachedEntities.isNotEmpty() && _fullCorpus.value.isEmpty()) {
                    val restored = cachedEntities.map { it.toMemoryItem() }
                    _fullCorpus.value = restored
                    updateStatusSnapshot(restored)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(INDEX_TAG, "Failed to hydrate local semantic cache", e)
            }
        }
    }

    /**
     * Applies window-safe Firestore [documentChanges] into Room (`O(changed)` writes instead of
     * rewriting all 500 rows on every edit) while preserving older memories evicted past the
     * top-500 live window.
     */
    fun onLiveItemsDelta(snapshot: FirestoreItemSnapshot) {
        scope.launch(Dispatchers.IO) {
            try {
                val liveItems = snapshot.items

                val existingCached = dao.getCachedMemories(userId)
                val existingById = existingCached.associateBy { it.itemId }

                // Persist ONLY genuinely new or modified live documents into Room
                // (avoids 500 redundant SQLite writes + FTS4 trigger churn when the listener re-attaches after backgrounding)
                if (snapshot.addedOrModified.isNotEmpty()) {
                    val incomingEntities = snapshot.addedOrModified.map { CachedMemoryEntity.fromMemoryItem(userId, it) }
                    val changedEntities = filterChangedEntities(incomingEntities, existingById)
                    if (changedEntities.isNotEmpty()) {
                        changedEntities.chunked(200).forEach { dao.upsertCachedMemories(it) }
                        val changedIds = changedEntities.map { it.itemId }.toSet()
                        syncExplicitEdgesForItems(snapshot.addedOrModified.filter { it.id in changedIds })
                    }
                }

                val safeDeletions = CorpusDeltaPlanner.computeWindowSafeDeletions(
                    liveItems = liveItems,
                    removedDocs = snapshot.removedDocs,
                    cachedItemIds = existingById.keys
                )
                if (safeDeletions.isNotEmpty()) {
                    var vectorsPruned = false
                    safeDeletions.forEach { staleId ->
                        dao.deleteCachedMemory(userId, staleId)
                        dao.deleteEmbedding(userId, staleId)
                        dao.deleteEdgesForItem(userId, staleId)
                        if (vectorMap.remove(staleId) != null) vectorsPruned = true
                        hashMap.remove(staleId)
                    }
                    if (vectorsPruned) bumpVectorsVersion()
                }

                // Merge live items with older cached items (> 500) so full corpus stays visible
                val liveIds = liveItems.map { it.id }.toSet()
                val oldestLiveMs = liveItems.minOfOrNull { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE } ?: Long.MAX_VALUE
                val olderCached = if (liveItems.size >= CorpusDeltaPlanner.FULL_WINDOW_THRESHOLD) {
                    existingCached
                        .filter {
                            it.itemId !in liveIds &&
                                it.itemId !in safeDeletions &&
                                it.createdAtEpochMs < oldestLiveMs
                        }
                        .map { it.toMemoryItem() }
                } else {
                    emptyList()
                }

                val merged = (liveItems + olderCached)
                    .distinctBy { it.id }
                    .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

                _fullCorpus.value = merged
                updateStatusSnapshot(merged)

                if (liveItems.size >= CorpusDeltaPlanner.FULL_WINDOW_THRESHOLD && !hasCompletedBackfill && backfillJob?.isActive != true) {
                    launchPaginatedBackfill()
                }

                scheduleIncrementalIndexing(merged)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(INDEX_TAG, "Failed processing live corpus delta", e)
            }
        }
    }

    fun onItemDeleted(itemId: String) {
        val removed = vectorMap.remove(itemId) != null
        hashMap.remove(itemId)
        if (removed) bumpVectorsVersion()
        scope.launch(Dispatchers.IO) {
            try {
                dao.deleteCachedMemory(userId, itemId)
                dao.deleteEmbedding(userId, itemId)
                dao.deleteEdgesForItem(userId, itemId)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Re-hydrates cached memories & embeddings written by background WorkManager jobs
     * (e.g. Local Bridge Backfill for >500-item archives) so in-memory flows reflect updates immediately.
     */
    fun refreshFromLocalCache() {
        scope.launch(Dispatchers.IO) {
            try {
                val cachedEntities = dao.getCachedMemories(userId)
                val cachedEmbeddings = dao.getEmbeddingsForUser(userId)
                var vectorsChanged = false
                cachedEmbeddings.forEach { emb ->
                    if (emb.modelVersion == EMBEDDER_MODEL_VERSION && hashMap[emb.itemId] != emb.contentHash) {
                        val vec = VectorBlobCodec.decode(emb.vectorBlob)
                        if (vec.isNotEmpty()) {
                            vectorMap[emb.itemId] = vec
                            hashMap[emb.itemId] = emb.contentHash
                            vectorsChanged = true
                        }
                    }
                }
                if (cachedEntities.isNotEmpty()) {
                    val refreshed = cachedEntities
                        .map { it.toMemoryItem() }
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                    _fullCorpus.value = refreshed
                    updateStatusSnapshot(refreshed)
                }
                if (vectorsChanged) {
                    bumpVectorsVersion()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(INDEX_TAG, "Failed refreshing local semantic cache", e)
            }
        }
    }

    private fun launchPaginatedBackfill() {
        backfillJob = scope.launch(Dispatchers.IO) {
            val result = repository.fetchAllItemsPaginated(userId)
            result.onSuccess { allCloudItems ->
                hasCompletedBackfill = true
                reconcileCloudCorpusWithCache(allCloudItems)
                _fullCorpus.value = allCloudItems
                updateStatusSnapshot(allCloudItems)
                scheduleIncrementalIndexing(allCloudItems)
            }.onFailure { err ->
                Log.w(INDEX_TAG, "Paginated corpus backfill skipped: ${err.message}")
            }
        }
    }

    internal suspend fun reconcileCloudCorpusWithCache(allCloudItems: List<MemoryItem>) {
        val cloudIds = allCloudItems.map { it.id }.toSet()
        val existingCached = dao.getCachedMemories(userId)
        val staleIds = existingCached.map { it.itemId }.filter { it !in cloudIds }
        staleIds.forEach { staleId ->
            dao.deleteCachedMemory(userId, staleId)
            dao.deleteEmbedding(userId, staleId)
            dao.deleteEdgesForItem(userId, staleId)
            vectorMap.remove(staleId)
            hashMap.remove(staleId)
        }
        if (allCloudItems.isNotEmpty()) {
            val entities = allCloudItems.map { CachedMemoryEntity.fromMemoryItem(userId, it) }
            entities.chunked(200).forEach { dao.upsertCachedMemories(it) }
            syncExplicitEdgesForItems(allCloudItems)
        }
    }

    private suspend fun syncExplicitEdgesForItems(items: List<MemoryItem>) {
        if (items.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val sourceIds = mutableListOf<String>()
        val edgesToUpsert = mutableListOf<MemoryEdgeEntity>()
        items.forEach { item ->
            if (item.id.isBlank()) return@forEach
            sourceIds.add(item.id)
            item.relatedItemIds.forEachIndexed { idx, targetId ->
                if (targetId.isNotBlank() && targetId != item.id) {
                    val rationale = item.relatedBridges.getOrNull(idx)?.trim()?.take(160)
                    edgesToUpsert.add(
                        MemoryEdgeEntity(
                            userId = userId,
                            sourceId = item.id,
                            targetId = targetId,
                            kind = MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE,
                            weight = 1.0f,
                            rationale = rationale,
                            updatedAtEpochMs = nowMs
                        )
                    )
                }
            }
        }
        if (sourceIds.isNotEmpty()) {
            dao.replaceExplicitEdgesForItems(
                userId = userId,
                sourceIds = sourceIds,
                edges = edgesToUpsert
            )
        }
    }

    private fun scheduleIncrementalIndexing(corpus: List<MemoryItem>) {
        if (corpus.isEmpty()) {
            _status.update {
                it.copy(
                    stage = SemanticIndexStage.READY,
                    totalCorpusCount = 0,
                    indexedCount = 0,
                    pendingEnrichmentCount = 0,
                    topThemes = emptyList(),
                    errorMessage = null
                )
            }
            return
        }

        indexingJob?.cancel()
        indexingJob = scope.launch(Dispatchers.Default) {
            // Debounce bursty Firestore updates (e.g. Keep import or batch auto-classification)
            delay(500L)
            indexMutex.withLock {
                // Ensure Room cache hydration finished before checking hashes
                if (!hasLoadedLocalCache) {
                    val cachedEmbeddings = withContext(Dispatchers.IO) {
                        dao.getEmbeddingsForUser(userId)
                    }
                    cachedEmbeddings.forEach { emb ->
                        if (emb.modelVersion == EMBEDDER_MODEL_VERSION) {
                            val vec = VectorBlobCodec.decode(emb.vectorBlob)
                            if (vec.isNotEmpty()) {
                                vectorMap[emb.itemId] = vec
                                hashMap[emb.itemId] = emb.contentHash
                            }
                        }
                    }
                    hasLoadedLocalCache = true
                }

                // Prune vectors for deleted items
                val validIds = corpus.map { it.id }.toSet()
                vectorMap.keys.filter { it !in validIds }.forEach { staleId ->
                    vectorMap.remove(staleId)
                    hashMap.remove(staleId)
                }

                // Determine which items are missing or have changed content
                val toEmbed = corpus.mapNotNull { item ->
                    val hash = HybridMemoryRetriever.contentHashFor(item)
                    val existingHash = hashMap[item.id]
                    if (existingHash == hash && vectorMap.containsKey(item.id)) null else (item to hash)
                }

                if (toEmbed.isEmpty() && embedder.isReady()) {
                    updateStatusSnapshot(corpus, stageOverride = SemanticIndexStage.READY)
                    return@withLock
                }

                val initResult = embedder.ensureInitialized { stage ->
                    updateStatusSnapshot(corpus, stageOverride = stage)
                }
                if (initResult.isFailure) {
                    val errMsg = initResult.exceptionOrNull()?.localizedMessage
                        ?: "Offline before semantic model download — using keyword + World Map search."
                    updateStatusSnapshot(
                        corpus = corpus,
                        stageOverride = SemanticIndexStage.DEGRADED_LEXICAL,
                        errorOverride = errMsg
                    )
                    return@withLock
                }

                if (toEmbed.isEmpty()) {
                    updateStatusSnapshot(corpus, stageOverride = SemanticIndexStage.READY)
                    return@withLock
                }

                updateStatusSnapshot(corpus, stageOverride = SemanticIndexStage.INDEXING)

                val pendingBatch = mutableListOf<MemoryEmbeddingEntity>()
                try {
                    for ((item, hash) in toEmbed) {
                        val doc = HybridMemoryRetriever.buildEmbeddingDocument(item)
                        val vector = embedder.embedText(doc, useQueryCache = false)
                        if (vector != null && vector.isNotEmpty()) {
                            vectorMap[item.id] = vector
                            hashMap[item.id] = hash
                            pendingBatch.add(
                                MemoryEmbeddingEntity(
                                    userId = userId,
                                    itemId = item.id,
                                    contentHash = hash,
                                    modelVersion = EMBEDDER_MODEL_VERSION,
                                    dimensions = vector.size,
                                    vectorBlob = VectorBlobCodec.encode(vector),
                                    indexedAtEpochMs = System.currentTimeMillis()
                                )
                            )
                            if (pendingBatch.size >= 12) {
                                val flushCopy = pendingBatch.toList()
                                pendingBatch.clear()
                                withContext(Dispatchers.IO) { dao.upsertEmbeddings(flushCopy) }
                                bumpVectorsVersion()
                                updateStatusSnapshot(corpus, stageOverride = SemanticIndexStage.INDEXING)
                            }
                        }
                    }
                } finally {
                    // Flush any partial batch even if a new snapshot cancels this indexing job
                    if (pendingBatch.isNotEmpty()) {
                        val remaining = pendingBatch.toList()
                        pendingBatch.clear()
                        withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { dao.upsertEmbeddings(remaining) }
                        }
                        bumpVectorsVersion()
                    }
                }

                bumpVectorsVersion()
                updateStatusSnapshot(corpus, stageOverride = SemanticIndexStage.READY)
            }
        }
    }

    /**
     * Manual Re-index trigger from Settings: wipes cached embeddings and rebuilds cleanly from scratch.
     */
    fun reindexAll() {
        indexingJob?.cancel()
        backfillJob?.cancel()
        hasCompletedBackfill = false
        vectorMap.clear()
        hashMap.clear()
        bumpVectorsVersion()

        scope.launch(Dispatchers.IO) {
            try {
                dao.clearEmbeddingsForUser(userId)
                val full = repository.fetchAllItemsPaginated(userId).getOrNull()
                val target = if (full != null) {
                    reconcileCloudCorpusWithCache(full)
                    _fullCorpus.value = full
                    full
                } else {
                    _fullCorpus.value
                }
                scheduleIncrementalIndexing(target)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(INDEX_TAG, "Re-index failed: ${e.message}")
                updateStatusSnapshot(
                    corpus = _fullCorpus.value,
                    stageOverride = SemanticIndexStage.DEGRADED_LEXICAL,
                    errorOverride = e.localizedMessage ?: "Re-index could not complete."
                )
            }
        }
    }

    suspend fun embedQuery(query: String): FloatArray? {
        if (!embedder.isReady()) {
            // Fast non-blocking check if model is already cached on disk
            if (embedder.isModelCached()) {
                embedder.ensureInitialized()
            } else {
                return null
            }
        }
        return embedder.embedText(query, useQueryCache = true)
    }

    suspend fun searchFtsIds(query: String, limit: Int = 80): List<String> {
        val ftsQuery = FtsQueryBuilder.buildMatchQuery(query) ?: return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { dao.searchCachedMemoryIdsFts(userId, ftsQuery, limit) }
                .getOrDefault(emptyList())
        }
    }

    suspend fun getGraphEdgesForItem(itemId: String, limit: Int = 24): List<MemoryEdgeEntity> {
        if (itemId.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { dao.getEdgesTouchingItem(userId, itemId, limit) }
                .getOrDefault(emptyList())
        }
    }

    suspend fun clearLocalCacheForUser() {
        indexingJob?.cancel()
        backfillJob?.cancel()
        vectorMap.clear()
        hashMap.clear()
        embedder.clearQueryCache()
        bumpVectorsVersion()
        withContext(Dispatchers.IO) {
            try {
                dao.clearCachedMemoriesForUser(userId)
                dao.clearEmbeddingsForUser(userId)
                dao.clearPendingDeletesForUser(userId)
                dao.clearEdgesForUser(userId)
            } catch (_: Exception) {
            }
        }
    }

    fun close() {
        indexingJob?.cancel()
        backfillJob?.cancel()
        embedder.clearQueryCache()
    }

    private fun updateStatusSnapshot(
        corpus: List<MemoryItem>,
        stageOverride: SemanticIndexStage? = null,
        errorOverride: String? = null
    ) {
        val validIds = corpus.map { it.id }.toSet()
        val indexed = vectorMap.keys.count { it in validIds }
        val pendingEnrich = corpus.count {
            it.enrichmentStatusEnum() == EnrichmentStatus.PENDING ||
                it.enrichmentStatusEnum() == EnrichmentStatus.FAILED
        }
        val themes = HybridMemoryRetriever.extractTopThemes(corpus, limit = 8)
        _status.update { prev ->
            val resolvedStage = stageOverride ?: when {
                corpus.isEmpty() -> SemanticIndexStage.READY
                indexed >= corpus.size && embedder.isReady() -> SemanticIndexStage.READY
                prev.stage == SemanticIndexStage.DOWNLOADING_MODEL -> SemanticIndexStage.DOWNLOADING_MODEL
                prev.stage == SemanticIndexStage.DEGRADED_LEXICAL -> SemanticIndexStage.DEGRADED_LEXICAL
                else -> SemanticIndexStage.INDEXING
            }
            SemanticIndexStatus(
                stage = resolvedStage,
                totalCorpusCount = corpus.size,
                indexedCount = indexed,
                pendingEnrichmentCount = pendingEnrich,
                topThemes = themes,
                errorMessage = if (resolvedStage == SemanticIndexStage.READY) null else errorOverride ?: prev.errorMessage
            )
        }
    }

    companion object {
        /**
         * Returns only incoming Room entities that are new or differ from the already-persisted
         * snapshot so listener re-attachments (e.g., returning from background) skip unchanged rows.
         */
        fun filterChangedEntities(
            incoming: List<CachedMemoryEntity>,
            existingById: Map<String, CachedMemoryEntity>
        ): List<CachedMemoryEntity> {
            return incoming.filter { candidate ->
                existingById[candidate.itemId] != candidate
            }
        }
    }
}
