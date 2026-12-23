package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.workDataOf
import com.example.ai.KeepBatchInput
import com.example.app.AppContainer
import com.example.data.EnrichmentStatus
import com.example.data.local.CachedMemoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

private const val TAG = "KeepBatchEnrichHandler"

internal class KeepBatchEnrichmentHandler(
    private val appContext: Context,
    private val container: AppContainer
) {
    suspend fun execute(
        userId: String,
        runAttemptCount: Int,
        maxRetryAttempts: Int,
        reportProgress: suspend (Data) -> Unit
    ): Result {
        val repository = container.memoryRepository
        val aiService = container.memoryAiService
        val dao = container.semanticCacheDao

        var totalProcessed = 0
        val maxItemsPerRun = 120

        try {
            while (totalProcessed < maxItemsPerRun) {
                val pending = repository.fetchPendingKeepItems(limit = 40L)
                if (pending.isEmpty()) break

                reportProgress(
                    workDataOf(
                        EnrichmentWorker.KEY_PROGRESS_PROCESSED to totalProcessed,
                        EnrichmentWorker.KEY_PROGRESS_PENDING to pending.size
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

                    reportProgress(
                        workDataOf(
                            EnrichmentWorker.KEY_PROGRESS_PROCESSED to totalProcessed,
                            EnrichmentWorker.KEY_PROGRESS_PENDING to (pending.size - chunk.size).coerceAtLeast(0)
                        )
                    )
                }

                if (!batchMadeProgress) break
            }

            val stillRemaining = repository.fetchPendingKeepItems(limit = 5L)
            if (stillRemaining.isNotEmpty() && totalProcessed > 0) {
                EnrichmentScheduler.enqueueKeepBatchContinuation(appContext)
            } else if (totalProcessed > 0) {
                EnrichmentScheduler.enqueueAutoClassification(appContext, forceRecluster = false)
                EnrichmentScheduler.enqueueLocalBridgeBackfill(appContext)
            }

            return Result.success(workDataOf(EnrichmentWorker.KEY_PROGRESS_PROCESSED to totalProcessed))
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            return if (runAttemptCount < maxRetryAttempts) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(TAG, "Keep batch enrichment error (attempt $runAttemptCount): ${err.message}")
            return if (runAttemptCount < maxRetryAttempts) Result.retry() else Result.failure()
        }
    }
}
