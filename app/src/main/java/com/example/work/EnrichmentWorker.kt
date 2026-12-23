package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.R
import com.example.ai.EMBEDDER_MODEL_VERSION
import com.example.ai.HybridMemoryRetriever
import com.example.ai.KeepBatchInput
import com.example.ai.LocalBridgeBackfillEngine
import com.example.ai.MemoryAiService
import com.example.ai.OnDeviceTextEmbedder
import com.example.core.ThemePreferences
import com.example.core.ensureAppCheckInitializedForWorker
import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.ImageHelper
import com.example.data.MemoryRepository
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.MemoryEmbeddingEntity
import com.example.data.local.SemanticCacheDao
import com.example.data.local.SemanticCacheDatabase
import com.example.data.local.VectorBlobCodec
import com.example.domain.InFlightEnrichmentRegistry
import com.example.domain.SingleEnrichmentOutcome
import com.example.domain.SingleEnrichmentRequest
import com.example.domain.SingleItemEnrichmentOrchestrator
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import java.io.File

private const val WORKER_TAG = "EnrichmentWorker"

class EnrichmentWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // Ensure App Check is configured when WorkManager cold-starts this process without an Activity
        ensureAppCheckInitializedForWorker(applicationContext)

        val currentUser = Firebase.auth.currentUser
        if (currentUser == null) {
            Log.d(WORKER_TAG, "Skipping enrichment work: user is not signed in.")
            return Result.failure()
        }

        val databaseId = applicationContext.getString(R.string.firestore_database_id)
        val repository = MemoryRepository(FirebaseFirestore.getInstance(databaseId))
        val aiService = MemoryAiService()
        val urlExtractor = UrlMetadataExtractor()
        val dao = SemanticCacheDatabase.getInstance(applicationContext).semanticCacheDao()

        return when (inputData.getString(KEY_MODE)) {
            MODE_KEEP_BATCH -> runKeepBatchEnrichment(
                userId = currentUser.uid,
                repository = repository,
                aiService = aiService,
                dao = dao
            )
            MODE_LOCAL_BRIDGE_BACKFILL -> runLocalBridgeBackfill(
                userId = currentUser.uid,
                repository = repository,
                dao = dao
            )
            else -> runSingleItemEnrichment(
                userId = currentUser.uid,
                itemId = inputData.getString(KEY_ITEM_ID).orEmpty(),
                tempImagePath = inputData.getString(KEY_TEMP_IMAGE_PATH),
                tempAudioPath = inputData.getString(KEY_TEMP_AUDIO_PATH),
                tempAudioMime = inputData.getString(KEY_TEMP_AUDIO_MIME) ?: "audio/mp4",
                repository = repository,
                aiService = aiService,
                urlExtractor = urlExtractor,
                dao = dao
            )
        }
    }

    private suspend fun runSingleItemEnrichment(
        userId: String,
        itemId: String,
        tempImagePath: String?,
        tempAudioPath: String?,
        tempAudioMime: String,
        repository: MemoryRepository,
        aiService: MemoryAiService,
        urlExtractor: UrlMetadataExtractor,
        dao: SemanticCacheDao
    ): Result {
        val tempAudioFile = tempAudioPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (itemId.isBlank()) {
            ImageHelper.deleteTempCapture(applicationContext, tempImagePath)
            VoiceMemoRecorder.deleteConfinedMemo(applicationContext, tempAudioFile)
            return Result.failure()
        }

        val item = repository.fetchItemById(itemId)
        if (item == null || item.enrichmentStatusEnum() == EnrichmentStatus.ENRICHED) {
            ImageHelper.deleteTempCapture(applicationContext, tempImagePath)
            VoiceMemoRecorder.deleteConfinedMemo(applicationContext, tempAudioFile)
            return Result.success()
        }

        var loadedBitmap = if (item.captureTypeEnum() == CaptureType.IMAGE) {
            ImageHelper.loadTempAiBitmap(applicationContext, tempImagePath)
                ?: ImageHelper.decodeBase64ToBitmap(item.imageBase64Thumbnail)
        } else null

        val audioBytes = if (tempAudioFile != null) {
            VoiceMemoRecorder.readBoundedAudioBytes(applicationContext, tempAudioFile)
        } else null

        val orchestrator = SingleItemEnrichmentOrchestrator(
            repository = repository,
            aiService = aiService,
            urlExtractor = urlExtractor,
            dao = dao
        )

        var shouldDeleteTempFiles = false
        try {
            val cachedArchive = runCatching {
                dao.getCachedMemories(userId).map { it.toMemoryItem() }
            }.getOrDefault(emptyList())
            val archive = if (cachedArchive.isNotEmpty()) {
                cachedArchive
            } else {
                repository.fetchRecentItemsOnce(limit = 60L)
            }

            val vectors = runCatching {
                dao.getEmbeddingsForUser(userId)
                    .filter { it.modelVersion == EMBEDDER_MODEL_VERSION }
                    .mapNotNull { emb ->
                        val vec = VectorBlobCodec.decode(emb.vectorBlob)
                        if (vec.isNotEmpty()) emb.itemId to vec else null
                    }
                    .toMap()
            }.getOrDefault(emptyMap())

            val smartCategories = repository.fetchSmartCategoriesOnce(userId)
            val activeProjects = repository.fetchActiveProjectsOnce(userId)
            val autoRoute = runCatching {
                ThemePreferences(applicationContext).autoRouteProjectsEnabledFlow.first()
            }.getOrDefault(true)

            val outcome = orchestrator.enrichAndClassify(
                SingleEnrichmentRequest(
                    userId = userId,
                    item = item,
                    bitmap = loadedBitmap,
                    audioBytes = audioBytes,
                    audioMimeType = tempAudioMime,
                    existingArchive = archive,
                    itemVectors = vectors,
                    embedQuery = { queryText ->
                        var vec: FloatArray? = null
                        val embedder = OnDeviceTextEmbedder(applicationContext)
                        try {
                            if (embedder.isModelCached() && embedder.ensureInitialized().isSuccess) {
                                vec = embedder.embedText(queryText, useQueryCache = false)
                            }
                        } finally {
                            embedder.close()
                        }
                        vec
                    },
                    smartCategories = smartCategories,
                    activeProjects = activeProjects,
                    autoRouteProjects = autoRoute,
                    fallbackUrlScrape = true
                )
            )

            return when (outcome) {
                is SingleEnrichmentOutcome.Enriched,
                SingleEnrichmentOutcome.AlreadyEnriched -> {
                    shouldDeleteTempFiles = true
                    Result.success()
                }
                SingleEnrichmentOutcome.AlreadyInProgress -> {
                    // Foreground ViewModel is already enriching this exact item; don't delete temp files prematurely
                    Result.success()
                }
                is SingleEnrichmentOutcome.Failed -> {
                    val err = outcome.error
                    Log.w(WORKER_TAG, "Single enrichment failed (attempt $runAttemptCount) for $itemId: ${err.message}")
                    if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                        Result.retry()
                    } else {
                        shouldDeleteTempFiles = true
                        orchestrator.markItemFailed(item.id, item.title, item.rawText, item.userWhisper)
                        Result.failure()
                    }
                }
            }
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            Log.w(WORKER_TAG, "Single enrichment timed out (attempt $runAttemptCount) for $itemId")
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                shouldDeleteTempFiles = true
                orchestrator.markItemFailed(item.id, item.title, item.rawText, item.userWhisper)
                Result.failure()
            }
        } catch (err: Exception) {
            Log.w(WORKER_TAG, "Single enrichment error (attempt $runAttemptCount) for $itemId: ${err.message}")
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                shouldDeleteTempFiles = true
                orchestrator.markItemFailed(item.id, item.title, item.rawText, item.userWhisper)
                Result.failure()
            }
        } finally {
            runCatching { loadedBitmap?.recycle() }
            loadedBitmap = null
            if (shouldDeleteTempFiles) {
                ImageHelper.deleteTempCapture(applicationContext, tempImagePath)
                VoiceMemoRecorder.deleteConfinedMemo(applicationContext, tempAudioFile)
            }
        }
    }

    private suspend fun runKeepBatchEnrichment(
        userId: String,
        repository: MemoryRepository,
        aiService: MemoryAiService,
        dao: SemanticCacheDao
    ): Result {
        var totalProcessed = 0
        val maxItemsPerRun = 120

        try {
            while (totalProcessed < maxItemsPerRun) {
                val pending = repository.fetchPendingKeepItems(limit = 40L)
                if (pending.isEmpty()) break

                setProgress(
                    workDataOf(
                        KEY_PROGRESS_PROCESSED to totalProcessed,
                        KEY_PROGRESS_PENDING to pending.size
                    )
                )

                var batchMadeProgress = false
                for (chunk in pending.chunked(10)) {
                    if (totalProcessed >= maxItemsPerRun) break
                    val inputs = chunk.map { item ->
                        KeepBatchInput(
                            itemId = item.id,
                            title = item.title,
                            body = item.rawText ?: item.aiSummary,
                            labels = item.concepts
                        )
                    }
                    val enrichedMap = aiService.enrichKeepBatch(inputs)
                    val chunkById = chunk.associateBy { it.id }
                    val updatedEntities = mutableListOf<CachedMemoryEntity>()

                    enrichedMap.forEach { (id, res) ->
                        val updateRes = repository.updateItemEnrichment(
                            itemId = id,
                            title = res.title,
                            aiSummary = res.summary,
                            aestheticOrTone = res.aestheticOrTone,
                            concepts = res.concepts,
                            entities = res.entities,
                            nuggets = res.nuggets,
                            relatedItemIds = emptyList(),
                            relatedBridges = emptyList(),
                            status = EnrichmentStatus.ENRICHED
                        )
                        if (updateRes.isSuccess) {
                            totalProcessed++
                            batchMadeProgress = true
                            chunkById[id]?.let { orig ->
                                updatedEntities.add(
                                    CachedMemoryEntity.fromMemoryItem(
                                        userId = userId,
                                        item = orig.copy(
                                            title = res.title,
                                            aiSummary = res.summary,
                                            aestheticOrTone = res.aestheticOrTone,
                                            concepts = res.concepts,
                                            entities = res.entities,
                                            nuggets = res.nuggets,
                                            enrichmentStatus = EnrichmentStatus.ENRICHED.value
                                        )
                                    )
                                )
                            }
                        }
                    }

                    if (updatedEntities.isNotEmpty()) {
                        runCatching { dao.upsertCachedMemories(updatedEntities) }
                    }

                    setProgress(
                        workDataOf(
                            KEY_PROGRESS_PROCESSED to totalProcessed,
                            KEY_PROGRESS_PENDING to (pending.size - chunk.size).coerceAtLeast(0)
                        )
                    )
                }

                if (!batchMadeProgress) break
            }

            // If more pending Keep notes remain beyond this run's cap, schedule a follow-up batch automatically
            val stillRemaining = repository.fetchPendingKeepItems(limit = 5L)
            if (stillRemaining.isNotEmpty() && totalProcessed > 0) {
                EnrichmentScheduler.enqueueKeepBatchContinuation(applicationContext)
            } else if (totalProcessed > 0) {
                EnrichmentScheduler.enqueueAutoClassification(applicationContext, forceRecluster = false)
                EnrichmentScheduler.enqueueLocalBridgeBackfill(applicationContext)
            }

            return Result.success(workDataOf(KEY_PROGRESS_PROCESSED to totalProcessed))
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(WORKER_TAG, "Keep batch enrichment error (attempt $runAttemptCount): ${err.message}")
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    /**
     * Zero-LLM local vector bridge backfill for enriched Google Keep notes with empty `relatedItemIds`.
     * Self-sufficient in background: embeds any missing Keep items on-the-fly if the TFLite model is
     * already cached on disk, persists new vectors + patched memories to Room, and skips in-flight items.
     */
    private suspend fun runLocalBridgeBackfill(
        userId: String,
        repository: MemoryRepository,
        dao: SemanticCacheDao
    ): Result {
        val startedMs = System.currentTimeMillis()
        try {
            val allItems = repository.fetchAllItemsPaginated(userId).getOrNull()
                ?: runCatching { dao.getCachedMemories(userId).map { it.toMemoryItem() } }.getOrDefault(emptyList())
            if (allItems.size < 2) return Result.success()

            val vectors = runCatching {
                dao.getEmbeddingsForUser(userId)
                    .filter { it.modelVersion == EMBEDDER_MODEL_VERSION }
                    .mapNotNull { emb ->
                        val vec = VectorBlobCodec.decode(emb.vectorBlob)
                        if (vec.isNotEmpty()) emb.itemId to vec else null
                    }
                    .toMap()
                    .toMutableMap()
            }.getOrDefault(mutableMapOf())

            val eligibleAll = allItems.filter { LocalBridgeBackfillEngine.isEligibleForBackfill(it) }
            if (eligibleAll.isEmpty()) return Result.success()

            // Embed missing eligible Keep items locally when the TFLite model is already on disk
            val allMissingVectors = eligibleAll.filter { it.id !in vectors }
            val missingVectors = allMissingVectors.take(LOCAL_BRIDGE_BATCH_LIMIT)
            var embedderModelCached = false
            if (missingVectors.isNotEmpty()) {
                val embedder = OnDeviceTextEmbedder(applicationContext)
                try {
                    embedderModelCached = embedder.isModelCached()
                    if (embedderModelCached && embedder.ensureInitialized().isSuccess) {
                        val newEmbeddings = mutableListOf<MemoryEmbeddingEntity>()
                        for (item in missingVectors) {
                            val doc = HybridMemoryRetriever.buildEmbeddingDocument(item)
                            val vec = embedder.embedText(doc, useQueryCache = false)
                            if (vec != null && vec.isNotEmpty()) {
                                vectors[item.id] = vec
                                newEmbeddings.add(
                                    MemoryEmbeddingEntity(
                                        userId = userId,
                                        itemId = item.id,
                                        contentHash = HybridMemoryRetriever.contentHashFor(item),
                                        modelVersion = EMBEDDER_MODEL_VERSION,
                                        dimensions = vec.size,
                                        vectorBlob = VectorBlobCodec.encode(vec),
                                        indexedAtEpochMs = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                        if (newEmbeddings.isNotEmpty()) {
                            runCatching { dao.upsertEmbeddings(newEmbeddings) }
                        }
                    }
                } finally {
                    embedder.close()
                }
            }

            if (vectors.size < 2) {
                Log.d(WORKER_TAG, "LocalBridgeBackfill deferred: fewer than 2 cached vectors on device.")
                return Result.success()
            }

            val categoriesById = repository.fetchSmartCategoriesOnce(userId).associateBy { it.id }
            val inFlightIds = allItems.map { it.id }.filter { InFlightEnrichmentRegistry.isInFlight(it) }.toSet()

            val patches = LocalBridgeBackfillEngine.computeBackfillPatches(
                archive = allItems,
                itemVectors = vectors,
                inFlightIds = inFlightIds,
                categoriesById = categoriesById,
                maxItems = LOCAL_BRIDGE_BATCH_LIMIT,
                nowMs = System.currentTimeMillis()
            ).filter { patch -> !InFlightEnrichmentRegistry.isInFlight(patch.itemId) }

            val unembeddedRemaining = if (embedderModelCached) {
                eligibleAll.count { it.id !in vectors }
            } else {
                0
            }

            if (patches.isEmpty()) {
                if (unembeddedRemaining > 0) {
                    EnrichmentScheduler.enqueueLocalBridgeBackfillContinuation(applicationContext)
                } else {
                    val fingerprint = LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(allItems)
                    ThemePreferences(applicationContext).setLastBridgeBackfillFingerprint(fingerprint)
                }
                return Result.success(workDataOf(KEY_PROGRESS_PROCESSED to 0))
            }

            val written = repository.batchUpdateLocalBridges(patches).getOrThrow()
            val byId = allItems.associateBy { it.id }
            val updatedCache = patches.mapNotNull { patch ->
                byId[patch.itemId]?.let { orig ->
                    CachedMemoryEntity.fromMemoryItem(
                        userId = userId,
                        item = orig.copy(
                            relatedItemIds = patch.relatedItemIds,
                            relatedBridges = patch.relatedBridges
                        )
                    )
                }
            }
            if (updatedCache.isNotEmpty()) {
                runCatching { dao.upsertCachedMemories(updatedCache) }
            }

            val hitBatchCap = patches.size >= LOCAL_BRIDGE_BATCH_LIMIT
            val durationMs = System.currentTimeMillis() - startedMs
            Log.i(
                WORKER_TAG,
                "LocalBridgeBackfill linked=$written hitCap=$hitBatchCap unembeddedRemaining=$unembeddedRemaining durationMs=$durationMs"
            )

            if ((hitBatchCap && written > 0) || unembeddedRemaining > 0) {
                EnrichmentScheduler.enqueueLocalBridgeBackfillContinuation(applicationContext)
            } else {
                val refreshedCorpus = allItems.map { item ->
                    val p = patches.firstOrNull { it.itemId == item.id }
                    if (p != null) item.copy(relatedItemIds = p.relatedItemIds, relatedBridges = p.relatedBridges) else item
                }
                ThemePreferences(applicationContext).setLastBridgeBackfillFingerprint(
                    LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(refreshedCorpus)
                )
            }

            return Result.success(workDataOf(KEY_PROGRESS_PROCESSED to written))
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(WORKER_TAG, "LocalBridgeBackfill failed (attempt $runAttemptCount): ${err.message}")
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_MODE = "mode"
        const val KEY_ITEM_ID = "item_id"
        const val KEY_TEMP_IMAGE_PATH = "temp_image_path"
        const val KEY_TEMP_AUDIO_PATH = "temp_audio_path"
        const val KEY_TEMP_AUDIO_MIME = "temp_audio_mime"
        const val KEY_PROGRESS_PROCESSED = "progress_processed"
        const val KEY_PROGRESS_PENDING = "progress_pending"

        const val MODE_SINGLE_ITEM = "single_item"
        const val MODE_KEEP_BATCH = "keep_batch"
        const val MODE_LOCAL_BRIDGE_BACKFILL = "local_bridge_backfill"

        private const val LOCAL_BRIDGE_BATCH_LIMIT = 80
        private const val MAX_RETRY_ATTEMPTS = 2
    }
}
