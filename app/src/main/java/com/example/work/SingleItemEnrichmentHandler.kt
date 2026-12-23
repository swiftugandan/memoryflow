package com.example.work

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.work.ListenableWorker.Result
import com.example.ai.EMBEDDER_MODEL_VERSION
import com.example.app.AppContainer
import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.VoiceMemoRecorder
import com.example.data.local.VectorBlobCodec
import com.example.domain.SingleEnrichmentOutcome
import com.example.domain.SingleEnrichmentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import java.io.File

private const val TAG = "SingleItemEnrichHandler"

internal class SingleItemEnrichmentHandler(
    private val appContext: Context,
    private val container: AppContainer
) {
    suspend fun execute(
        userId: String,
        itemId: String,
        tempImagePath: String?,
        tempAudioPath: String?,
        tempAudioMime: String,
        runAttemptCount: Int,
        maxRetryAttempts: Int
    ): Result {
        val tempAudioFile = tempAudioPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (itemId.isBlank()) {
            ImageHelper.deleteTempCapture(appContext, tempImagePath)
            VoiceMemoRecorder.deleteConfinedMemo(appContext, tempAudioFile)
            return Result.failure()
        }

        val repository = container.memoryRepository
        val dao = container.semanticCacheDao
        val item = repository.fetchItemById(itemId)
        if (item == null || item.enrichmentStatusEnum() == EnrichmentStatus.ENRICHED) {
            ImageHelper.deleteTempCapture(appContext, tempImagePath)
            VoiceMemoRecorder.deleteConfinedMemo(appContext, tempAudioFile)
            return Result.success()
        }

        var loadedBitmap = if (item.captureTypeEnum() == CaptureType.IMAGE ||
            item.captureTypeEnum() == CaptureType.DOCUMENT
        ) {
            val highResFile = HighResImageStore.getExistingImageFile(appContext, userId, item.id)
            ImageHelper.loadTempAiBitmap(appContext, tempImagePath)
                ?: highResFile?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
                ?: ImageHelper.decodeBase64ToBitmap(
                    item.imageBase64Thumbnail?.takeIf { it.isNotBlank() }
                        ?: repository.fetchItemMediaThumbnail(item.id)
                )
        } else null

        val audioBytes = if (tempAudioFile != null) {
            VoiceMemoRecorder.readBoundedAudioBytes(appContext, tempAudioFile)
        } else null

        val orchestrator = container.singleItemEnrichmentOrchestrator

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
                container.themePreferences.autoRouteProjectsEnabledFlow.first()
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
                        val embedder = container.textEmbedder
                        if (embedder.isModelCached() && embedder.ensureInitialized().isSuccess) {
                            embedder.embedText(queryText, useQueryCache = false)
                        } else {
                            null
                        }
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
                SingleEnrichmentOutcome.AlreadyInProgress -> Result.success()
                is SingleEnrichmentOutcome.Failed -> {
                    Log.w(TAG, "Single enrichment failed (attempt $runAttemptCount) for $itemId: ${outcome.error.message}")
                    if (runAttemptCount < maxRetryAttempts) {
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
            Log.w(TAG, "Single enrichment timed out (attempt $runAttemptCount) for $itemId")
            return if (runAttemptCount < maxRetryAttempts) {
                Result.retry()
            } else {
                shouldDeleteTempFiles = true
                orchestrator.markItemFailed(item.id, item.title, item.rawText, item.userWhisper)
                Result.failure()
            }
        } catch (err: Exception) {
            Log.w(TAG, "Single enrichment error (attempt $runAttemptCount) for $itemId: ${err.message}")
            return if (runAttemptCount < maxRetryAttempts) {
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
                ImageHelper.deleteTempCapture(appContext, tempImagePath)
                VoiceMemoRecorder.deleteConfinedMemo(appContext, tempAudioFile)
            }
        }
    }
}
