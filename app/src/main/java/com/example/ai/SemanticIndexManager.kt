package com.example.ai

import android.util.Log
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.MemoryEmbeddingEntity
import com.example.data.local.SemanticCacheDao
import com.example.data.local.VectorBlobCodec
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
     * Called whenever the live Firestore 500-item snapshot emits.
     * Merges live updates with any older cached items beyond #500, persists to Room,
     * triggers full-corpus backfill once if >= 450 items exist, and kicks off incremental embedding.
     */
    fun onLiveItemsSnapshot(liveItems: List<MemoryItem>) {
        scope.launch(Dispatchers.IO) {
            try {
                // Persist fresh live items into Room cache
                if (liveItems.isNotEmpty()) {
                    val entities = liveItems.map { CachedMemoryEntity.fromMemoryItem(userId, it) }
                    entities.chunked(200).forEach { dao.upsertCachedMemories(it) }
                }

                // Merge live items with older cached items (> 500) so deletions reflect cleanly everywhere
                val liveIds = liveItems.map { it.id }.toSet()
                val oldestLiveMs = liveItems.minOfOrNull { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE } ?: Long.MAX_VALUE
                val olderCached = if (liveItems.size >= 450) {
                    dao.getCachedMemories(userId)
                        .filter { it.itemId !in liveIds && it.createdAtEpochMs < oldestLiveMs }
                        .map { it.toMemoryItem() }
                } else {
                    // When the live snapshot fits the entire archive (<450 items), reconcile stale Room rows
                    // so items deleted on another device never flash back on next cold start.
                    val staleIds = dao.getCachedMemories(userId)
                        .map { it.itemId }
                        .filter { it !in liveIds }
                    staleIds.forEach { staleId ->
                        dao.deleteCachedMemory(userId, staleId)
                        dao.deleteEmbedding(userId, staleId)
                        vectorMap.remove(staleId)
                        hashMap.remove(staleId)
                    }
                    emptyList()
                }

                val merged = (liveItems + olderCached)
                    .distinctBy { it.id }
                    .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

                _fullCorpus.value = merged
                updateStatusSnapshot(merged)

                // If user has >= 450 items in the live window, trigger one-time paginated backfill for older items
                if (liveItems.size >= 450 && !hasCompletedBackfill && backfillJob?.isActive != true) {
                    launchPaginatedBackfill()
                }

                scheduleIncrementalIndexing(merged)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(INDEX_TAG, "Failed processing live corpus snapshot", e)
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
            vectorMap.remove(staleId)
            hashMap.remove(staleId)
        }
        if (allCloudItems.isNotEmpty()) {
            val entities = allCloudItems.map { CachedMemoryEntity.fromMemoryItem(userId, it) }
            entities.chunked(200).forEach { dao.upsertCachedMemories(it) }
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

    suspend fun clearLocalCacheForUser() {
        indexingJob?.cancel()
        backfillJob?.cancel()
        vectorMap.clear()
        hashMap.clear()
        bumpVectorsVersion()
        withContext(Dispatchers.IO) {
            try {
                dao.clearCachedMemoriesForUser(userId)
                dao.clearEmbeddingsForUser(userId)
            } catch (_: Exception) {
            }
        }
    }

    fun close() {
        indexingJob?.cancel()
        backfillJob?.cancel()
        embedder.close()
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
}
