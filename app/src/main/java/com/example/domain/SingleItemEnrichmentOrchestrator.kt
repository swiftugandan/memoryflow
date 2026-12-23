package com.example.domain

import android.graphics.Bitmap
import android.util.Log
import com.example.ai.ConnectionSignalEvaluator
import com.example.ai.EmergentTaxonomyEngine
import com.example.ai.EnrichedMemoryResult
import com.example.ai.MemoryAiService
import com.example.data.CaptureType
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UrlMetadataExtractor
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.MemoryEdgeEntity
import com.example.data.local.SemanticCacheDao
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

private const val ORCH_TAG = "EnrichmentOrchestrator"

/**
 * Process-wide single-flight registry preventing concurrent enrichment/classification
 * of the exact same memory ID across foreground ViewModel triggers and background WorkManager jobs.
 */
object InFlightEnrichmentRegistry {
    private val activeItemIds = ConcurrentHashMap.newKeySet<String>()

    fun tryAcquire(itemId: String): Boolean {
        if (itemId.isBlank()) return false
        return activeItemIds.add(itemId)
    }

    fun release(itemId: String) {
        if (itemId.isNotBlank()) {
            activeItemIds.remove(itemId)
        }
    }

    fun isInFlight(itemId: String): Boolean = itemId.isNotBlank() && activeItemIds.contains(itemId)

    internal fun clearForTests() {
        activeItemIds.clear()
    }
}

data class SingleEnrichmentRequest(
    val userId: String,
    val item: MemoryItem,
    val bitmap: Bitmap? = null,
    val extraBitmaps: List<Bitmap> = emptyList(),
    val audioBytes: ByteArray? = null,
    val audioMimeType: String = "audio/mp4",
    val existingArchive: List<MemoryItem> = emptyList(),
    val itemVectors: Map<String, FloatArray> = emptyMap(),
    val embedQuery: suspend (String) -> FloatArray? = { null },
    val smartCategories: List<SmartCategory> = emptyList(),
    val activeProjects: List<ProjectLens> = emptyList(),
    val autoRouteProjects: Boolean = true,
    val fallbackUrlScrape: Boolean = true,
    val forceReEnrich: Boolean = false
)

sealed interface SingleEnrichmentOutcome {
    data class Enriched(
        val updatedItem: MemoryItem,
        val enrichmentResult: EnrichedMemoryResult,
        val createdCategory: SmartCategory? = null,
        val autoLinkedProjectTitle: String? = null
    ) : SingleEnrichmentOutcome

    data object AlreadyInProgress : SingleEnrichmentOutcome
    data object AlreadyEnriched : SingleEnrichmentOutcome
    data class Failed(val error: Throwable) : SingleEnrichmentOutcome
}

/**
 * Unified single-item enrichment and calibrated auto-classification orchestrator shared by
 * both foreground interactive captures and background `EnrichmentWorker`.
 */
class SingleItemEnrichmentOrchestrator(
    private val repository: MemoryRepository,
    private val aiService: MemoryAiService,
    private val urlExtractor: UrlMetadataExtractor,
    private val dao: SemanticCacheDao? = null
) {

    suspend fun enrichAndClassify(request: SingleEnrichmentRequest): SingleEnrichmentOutcome {
        val item = request.item
        if (item.id.isBlank()) {
            return SingleEnrichmentOutcome.Failed(IllegalArgumentException("Blank item ID"))
        }
        if (!request.forceReEnrich &&
            item.enrichmentStatusEnum() == EnrichmentStatus.ENRICHED &&
            request.bitmap == null &&
            request.extraBitmaps.isEmpty() &&
            request.audioBytes == null
        ) {
            return SingleEnrichmentOutcome.AlreadyEnriched
        }
        if (!InFlightEnrichmentRegistry.tryAcquire(item.id)) {
            Log.d(ORCH_TAG, "Skipping duplicate enrichment for in-flight item ${item.id}")
            return SingleEnrichmentOutcome.AlreadyInProgress
        }

        try {
            val scraped = if (request.fallbackUrlScrape &&
                item.captureTypeEnum() == CaptureType.URL &&
                !item.rawUrl.isNullOrBlank()
            ) {
                urlExtractor.extract(item.rawUrl)
            } else null

            val combinedText = buildString {
                if (!scraped?.description.isNullOrBlank()) appendLine(scraped?.description)
                if (!scraped?.readableText.isNullOrBlank()) appendLine(scraped?.readableText)
                if (isEmpty() && !item.rawText.isNullOrBlank()) append(item.rawText)
            }.trim().takeIf { it.isNotBlank() }

            val archiveExcludingSelf = request.existingArchive.filter { it.id != item.id }
            val bridgeQuery = listOfNotNull(
                scraped?.title ?: item.title,
                item.userWhisper,
                combinedText?.take(1000)
            ).joinToString("\n")
            val queryVector = if (bridgeQuery.isNotBlank() && request.itemVectors.isNotEmpty()) {
                request.embedQuery(bridgeQuery)
            } else null

            val enriched = aiService.enrichCapture(
                typeLabel = item.captureTypeEnum().label,
                rawUrl = item.rawUrl,
                rawTitle = scraped?.title ?: item.title,
                rawText = combinedText,
                userWhisper = item.userWhisper,
                bitmap = request.bitmap,
                extraBitmaps = request.extraBitmaps,
                audioBytes = request.audioBytes,
                audioMimeType = request.audioMimeType,
                existingArchive = archiveExcludingSelf,
                queryVector = queryVector,
                itemVectors = request.itemVectors,
                smartCategories = request.smartCategories,
                activeProjects = request.activeProjects
            )

            val finalTitle = enriched.title.ifBlank { scraped?.title ?: item.title }
            val finalRawText = enriched.transcript ?: combinedText ?: item.rawText
            val finalDomain = scraped?.domain ?: item.sourceDomain
            val finalImageUrl = scraped?.imageUrl ?: item.imageUrl

            val updateRes = repository.updateItemEnrichment(
                itemId = item.id,
                title = finalTitle,
                aiSummary = enriched.summary,
                aestheticOrTone = enriched.aestheticOrTone,
                concepts = enriched.concepts,
                entities = enriched.entities,
                nuggets = enriched.nuggets,
                relatedItemIds = enriched.relatedItemIds,
                relatedBridges = enriched.relatedBridges,
                rawText = finalRawText,
                sourceDomain = finalDomain,
                imageUrl = finalImageUrl,
                status = EnrichmentStatus.ENRICHED
            )

            if (updateRes.isFailure) {
                return SingleEnrichmentOutcome.Failed(
                    updateRes.exceptionOrNull() ?: IllegalStateException("Failed to persist enrichment.")
                )
            }

            var createdCategory: SmartCategory? = null
            var autoLinkedProjectTitle: String? = null
            var finalCategoryId = item.categoryId
            var finalCategoryName = item.categoryName
            var finalIntent = item.intent
            var finalConfidence = item.classificationConfidence
            var finalState = item.classificationState
            var finalSuggestedProjectId = item.suggestedProjectId
            var finalSuggestedProjectReason = item.suggestedProjectReason

            if (!item.classificationLocked) {
                val categoriesSnapshot = request.smartCategories.toMutableList()
                val rawLlmConf = enriched.classificationConfidence ?: DEFAULT_LLM_CONFIDENCE

                var resolvedCat = enriched.categoryId?.let { cid ->
                    categoriesSnapshot.firstOrNull { it.id == cid }
                }

                if (resolvedCat == null && !enriched.proposedNewCategoryName.isNullOrBlank()) {
                    val proposedName = enriched.proposedNewCategoryName.trim()
                    val existingByName = categoriesSnapshot.firstOrNull {
                        it.name.equals(proposedName, ignoreCase = true)
                    }
                    if (existingByName != null) {
                        resolvedCat = existingByName
                    } else if (categoriesSnapshot.size < MAX_AUTO_CATEGORIES &&
                        rawLlmConf >= NEW_CLUSTER_CONFIDENCE_THRESHOLD
                    ) {
                        val token = ClusterColorToken.entries[categoriesSnapshot.size % ClusterColorToken.entries.size]
                        val newId = repository.createSmartCategory(
                            name = proposedName,
                            description = "Emergent cluster discovered from your captures.",
                            iconKey = ClusterIconKey.SPARKLES,
                            colorToken = token,
                            keywords = enriched.concepts.take(5),
                            userEdited = false
                        ).getOrNull()
                        if (newId != null) {
                            val created = SmartCategory(
                                id = newId,
                                userId = request.userId,
                                name = proposedName,
                                description = "Emergent cluster discovered from your captures.",
                                iconKey = ClusterIconKey.SPARKLES.value,
                                colorToken = token.value,
                                keywords = enriched.concepts.take(5),
                                userEdited = false
                            )
                            resolvedCat = created
                            createdCategory = created
                        }
                    }
                }

                val centroids = EmergentTaxonomyEngine.computeCategoryCentroids(
                    archiveExcludingSelf,
                    request.itemVectors
                )
                val calibratedConf = EmergentTaxonomyEngine.calibrateConfidence(
                    llmConfidence = rawLlmConf,
                    itemVector = queryVector,
                    categoryCentroid = resolvedCat?.id?.let { centroids[it] }
                )

                var suggestedProjectId: String? = null
                var suggestedProjectReason: String? = null
                val matchedProj = enriched.matchedProjectId?.let { pid ->
                    request.activeProjects.firstOrNull { it.id == pid }
                }
                val rawProjConf = enriched.projectConfidence ?: 0.0
                val rawProjReason = enriched.projectBridgeReason?.trim().orEmpty()
                if (matchedProj != null &&
                    rawProjConf > 0.0 &&
                    ConnectionSignalEvaluator.isHighSignalRationale(rawProjReason) &&
                    item.id !in matchedProj.pinnedItemIds &&
                    item.id !in matchedProj.matchedItemIds
                ) {
                    val captureText = listOfNotNull(
                        finalTitle,
                        item.userWhisper,
                        enriched.summary,
                        enriched.concepts.joinToString(" ")
                    ).joinToString(" ")
                    val calibratedProjConf = ConnectionSignalEvaluator.calibrateProjectConfidence(
                        llmConfidence = rawProjConf,
                        captureText = captureText,
                        captureVector = queryVector,
                        project = matchedProj,
                        itemVectors = request.itemVectors
                    )
                    if (request.autoRouteProjects &&
                        calibratedProjConf >= EmergentTaxonomyEngine.AUTO_LINK_PROJECT_THRESHOLD
                    ) {
                        if (repository.appendAutoMatchedItemToProject(matchedProj, item.id, rawProjReason).isSuccess) {
                            autoLinkedProjectTitle = matchedProj.title
                        }
                    } else if (calibratedProjConf >= EmergentTaxonomyEngine.SUGGEST_PROJECT_MIN_THRESHOLD) {
                        suggestedProjectId = matchedProj.id
                        suggestedProjectReason = rawProjReason
                    }
                }

                val clsState = EmergentTaxonomyEngine.decideClassificationState(
                    calibratedConfidence = calibratedConf,
                    hasValidCategory = resolvedCat != null,
                    hasBorderlineProjectSuggestion = suggestedProjectId != null
                )

                repository.updateItemClassification(
                    itemId = item.id,
                    categoryId = resolvedCat?.id,
                    categoryName = resolvedCat?.name,
                    intent = enriched.intent,
                    confidence = calibratedConf,
                    state = clsState,
                    locked = false,
                    suggestedProjectId = suggestedProjectId,
                    suggestedProjectReason = suggestedProjectReason
                )

                finalCategoryId = resolvedCat?.id
                finalCategoryName = resolvedCat?.name
                finalIntent = enriched.intent?.value
                finalConfidence = calibratedConf
                finalState = clsState.value
                finalSuggestedProjectId = suggestedProjectId
                finalSuggestedProjectReason = suggestedProjectReason
            }

            val updatedItem = item.copy(
                title = finalTitle,
                aiSummary = enriched.summary,
                aestheticOrTone = enriched.aestheticOrTone,
                concepts = enriched.concepts,
                entities = enriched.entities,
                nuggets = enriched.nuggets,
                relatedItemIds = enriched.relatedItemIds,
                relatedBridges = enriched.relatedBridges,
                rawText = finalRawText,
                sourceDomain = finalDomain,
                imageUrl = finalImageUrl,
                enrichmentStatus = EnrichmentStatus.ENRICHED.value,
                categoryId = finalCategoryId,
                categoryName = finalCategoryName,
                intent = finalIntent,
                classificationConfidence = finalConfidence,
                classificationState = finalState,
                suggestedProjectId = finalSuggestedProjectId,
                suggestedProjectReason = finalSuggestedProjectReason
            )

            val cacheDao = dao
            if (cacheDao != null) {
                runCatching {
                    cacheDao.upsertCachedMemories(
                        listOf(CachedMemoryEntity.fromMemoryItem(request.userId, updatedItem))
                    )
                    val nowMs = System.currentTimeMillis()
                    val explicitEdges = updatedItem.relatedItemIds.mapIndexedNotNull { idx, targetId ->
                        if (targetId.isBlank() || targetId == updatedItem.id) return@mapIndexedNotNull null
                        MemoryEdgeEntity(
                            userId = request.userId,
                            sourceId = updatedItem.id,
                            targetId = targetId,
                            kind = MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE,
                            weight = 1.0f,
                            rationale = updatedItem.relatedBridges.getOrNull(idx)?.trim()?.take(160),
                            updatedAtEpochMs = nowMs
                        )
                    }
                    cacheDao.replaceExplicitEdgesForItems(
                        userId = request.userId,
                        sourceIds = listOf(updatedItem.id),
                        edges = explicitEdges
                    )
                }
            }

            return SingleEnrichmentOutcome.Enriched(
                updatedItem = updatedItem,
                enrichmentResult = enriched,
                createdCategory = createdCategory,
                autoLinkedProjectTitle = autoLinkedProjectTitle
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return SingleEnrichmentOutcome.Failed(e)
        } finally {
            InFlightEnrichmentRegistry.release(item.id)
        }
    }

    suspend fun markItemFailed(
        itemId: String,
        title: String,
        rawText: String?,
        userWhisper: String?,
        fallbackMessage: String = "Saved in archive. Open in MemoryFlow to retry enrichment."
    ) {
        repository.updateItemEnrichment(
            itemId = itemId,
            title = title.ifBlank { "Saved Memory" },
            aiSummary = rawText?.take(220)
                ?: userWhisper?.take(220)
                ?: fallbackMessage,
            aestheticOrTone = null,
            concepts = emptyList(),
            entities = emptyList(),
            nuggets = emptyList(),
            relatedItemIds = emptyList(),
            relatedBridges = emptyList(),
            status = EnrichmentStatus.FAILED
        )
    }

    companion object {
        const val DEFAULT_LLM_CONFIDENCE = 0.72
        const val NEW_CLUSTER_CONFIDENCE_THRESHOLD = 0.80
        const val MAX_AUTO_CATEGORIES = 12
    }
}
