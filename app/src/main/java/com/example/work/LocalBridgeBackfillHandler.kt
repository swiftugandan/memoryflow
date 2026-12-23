package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.ListenableWorker.Result
import androidx.work.workDataOf
import com.example.ai.EMBEDDER_MODEL_VERSION
import com.example.ai.HybridMemoryRetriever
import com.example.ai.LocalBridgeBackfillEngine
import com.example.app.AppContainer
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.MemoryEmbeddingEntity
import com.example.data.local.VectorBlobCodec
import com.example.domain.InFlightEnrichmentRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

private const val TAG = "LocalBridgeBackfill"
private const val LOCAL_BRIDGE_BATCH_LIMIT = 80

internal class LocalBridgeBackfillHandler(
    private val appContext: Context,
    private val container: AppContainer
) {
    suspend fun execute(
        userId: String,
        runAttemptCount: Int,
        maxRetryAttempts: Int
    ): Result {
        val repository = container.memoryRepository
        val dao = container.semanticCacheDao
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

            val missingVectors = eligibleAll.filter { it.id !in vectors }.take(LOCAL_BRIDGE_BATCH_LIMIT)
            var embedderModelCached = false
            if (missingVectors.isNotEmpty()) {
                val embedder = container.textEmbedder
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
            }

            if (vectors.size < 2) {
                Log.d(TAG, "LocalBridgeBackfill deferred: fewer than 2 cached vectors on device.")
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
                    EnrichmentScheduler.enqueueLocalBridgeBackfillContinuation(appContext)
                } else {
                    val fingerprint = LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(allItems)
                    container.themePreferences.setLastBridgeBackfillFingerprint(fingerprint)
                }
                return Result.success(workDataOf(EnrichmentWorker.KEY_PROGRESS_PROCESSED to 0))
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
                TAG,
                "LocalBridgeBackfill linked=$written hitCap=$hitBatchCap unembeddedRemaining=$unembeddedRemaining durationMs=$durationMs"
            )

            if ((hitBatchCap && written > 0) || unembeddedRemaining > 0) {
                EnrichmentScheduler.enqueueLocalBridgeBackfillContinuation(appContext)
            } else {
                val refreshedCorpus = allItems.map { item ->
                    val p = patches.firstOrNull { it.itemId == item.id }
                    if (p != null) item.copy(relatedItemIds = p.relatedItemIds, relatedBridges = p.relatedBridges) else item
                }
                container.themePreferences.setLastBridgeBackfillFingerprint(
                    LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(refreshedCorpus)
                )
            }

            return Result.success(workDataOf(EnrichmentWorker.KEY_PROGRESS_PROCESSED to written))
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            return if (runAttemptCount < maxRetryAttempts) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(TAG, "LocalBridgeBackfill failed (attempt $runAttemptCount): ${err.message}")
            return if (runAttemptCount < maxRetryAttempts) Result.retry() else Result.failure()
        }
    }
}
