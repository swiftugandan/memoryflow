package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.app.appContainer
import com.example.ai.ConnectionSignalEvaluator
import com.example.ai.EMBEDDER_MODEL_VERSION
import com.example.ai.EmergentTaxonomyEngine
import com.example.ai.HybridMemoryRetriever
import com.example.ai.RawClusterBucket
import com.example.core.ensureAppCheckInitializedForWorker
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.ItemClassificationPatch
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.VectorBlobCodec
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first

private const val AUTO_CLS_TAG = "AutoClassifyWorker"

/**
 * Background WorkManager pipeline that:
 * 1. Bootstraps or refreshes fully AI-emergent Smart Clusters via hybrid Cosine K-Means++ + Gemini synthesis,
 *    carrying K-Means++ bucket centroids directly into newly synthesized clusters and preserving user-locked items.
 * 2. Batch-classifies unclassified (or unlocked stale items during re-cluster) archive memories in chunks of 12,
 *    chaining continuation jobs seamlessly for archives exceeding 180 items.
 * 3. Applies calibrated dual-signal confidence gating (>= 0.78 auto-applied; < 0.78 queued for review)
 *    and routes high-confidence matches into active Project Lenses.
 */
class AutoClassifyWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // Ensure App Check is configured when WorkManager cold-starts this process without an Activity
        ensureAppCheckInitializedForWorker(applicationContext)

        val user = Firebase.auth.currentUser ?: return Result.failure()
        val uid = user.uid
        val forceRecluster = inputData.getBoolean(KEY_FORCE_RECLUSTER, false)
        val incomingWatermarkMs = inputData.getLong(KEY_RECLUSTER_WATERMARK_MS, 0L)
        val reclusterWatermarkMs = when {
            forceRecluster -> System.currentTimeMillis()
            incomingWatermarkMs > 0L -> incomingWatermarkMs
            else -> 0L
        }

        val container = applicationContext.appContainer
        val repository = container.memoryRepository
        val clsAi = container.autoClassificationAiService
        val dao = container.semanticCacheDao
        val prefs = container.themePreferences

        try {
            val allItems = repository.fetchAllItemsPaginated(uid).getOrNull()
                ?: runCatching { dao.getCachedMemories(uid).map { it.toMemoryItem() } }.getOrDefault(emptyList())
            if (allItems.isEmpty()) return Result.success()

            val vectors = runCatching {
                dao.getEmbeddingsForUser(uid)
                    .filter { it.modelVersion == EMBEDDER_MODEL_VERSION }
                    .mapNotNull { emb ->
                        val v = VectorBlobCodec.decode(emb.vectorBlob)
                        if (v.isNotEmpty()) emb.itemId to v else null
                    }
                    .toMap()
            }.getOrDefault(emptyMap())

            val existingCategories = repository.fetchSmartCategoriesOnce(uid).toMutableList()
            val activeProjects = repository.fetchActiveProjectsOnce(uid).toMutableList()
            val autoRouteProjects = runCatching { prefs.autoRouteProjectsEnabledFlow.first() }.getOrDefault(true)

            val lockedCategoryIds = allItems
                .filter { it.classificationLocked && !it.categoryId.isNullOrBlank() }
                .mapNotNull { it.categoryId }
                .toSet()

            // Step 1: Discover or refresh emergent Smart Clusters when empty or explicitly requested
            val shouldSynthesizeClusters = (existingCategories.isEmpty() && allItems.size >= EmergentTaxonomyEngine.MIN_ITEMS_FOR_CLUSTERING) ||
                (forceRecluster && allItems.size >= EmergentTaxonomyEngine.MIN_ITEMS_FOR_CLUSTERING)

            val synthesizedCentroids = mutableMapOf<String, FloatArray>()

            if (shouldSynthesizeClusters) {
                setProgress(workDataOf(KEY_STAGE to STAGE_CLUSTERING, KEY_PROCESSED to 0, KEY_TOTAL to allItems.size))
                val buckets = EmergentTaxonomyEngine.clusterArchive(allItems, vectors)
                val proposals = clsAi.synthesizeEmergentClusters(buckets, existingCategories)
                if (proposals.isNotEmpty()) {
                    val keptIds = mutableSetOf<String>()
                    val updatedList = mutableListOf<SmartCategory>()

                    for (prop in proposals) {
                        val existingId = prop.matchedExistingCategoryId
                        val existingObj = existingCategories.firstOrNull { it.id == existingId }
                        val resolvedId: String? = if (existingObj != null) {
                            repository.updateSmartCategory(
                                categoryId = existingObj.id,
                                name = if (existingObj.userEdited) existingObj.name else prop.name,
                                description = prop.description,
                                iconKey = prop.iconKey,
                                colorToken = prop.colorToken,
                                keywords = prop.keywords,
                                userEdited = existingObj.userEdited
                            )
                            keptIds.add(existingObj.id)
                            updatedList.add(
                                existingObj.copy(
                                    name = if (existingObj.userEdited) existingObj.name else prop.name,
                                    description = prop.description,
                                    iconKey = prop.iconKey.value,
                                    colorToken = prop.colorToken.value,
                                    keywords = prop.keywords
                                )
                            )
                            existingObj.id
                        } else {
                            val createdId = repository.createSmartCategory(
                                name = prop.name,
                                description = prop.description,
                                iconKey = prop.iconKey,
                                colorToken = prop.colorToken,
                                keywords = prop.keywords,
                                userEdited = false
                            ).getOrNull()
                            if (createdId != null) {
                                keptIds.add(createdId)
                                updatedList.add(
                                    SmartCategory(
                                        id = createdId,
                                        userId = uid,
                                        name = prop.name,
                                        description = prop.description,
                                        iconKey = prop.iconKey.value,
                                        colorToken = prop.colorToken.value,
                                        keywords = prop.keywords,
                                        userEdited = false
                                    )
                                )
                            }
                            createdId
                        }

                        // Propagate K-Means++ bucket centroids directly into newly synthesized Smart Categories
                        if (resolvedId != null) {
                            mergeBucketCentroids(buckets, prop.sourceBucketIndices)?.let { centroid ->
                                synthesizedCentroids[resolvedId] = centroid
                            }
                        }
                    }

                    // Preserve user-edited categories AND any category holding user-locked items;
                    // prune only unreferenced/unlocked AI-only categories on force re-cluster.
                    existingCategories.forEach { old ->
                        if (old.id !in keptIds) {
                            if (old.userEdited || old.id in lockedCategoryIds) {
                                updatedList.add(old)
                            } else if (forceRecluster) {
                                repository.deleteSmartCategory(old.id, preserveLockedItems = true)
                            } else {
                                updatedList.add(old)
                            }
                        }
                    }

                    existingCategories.clear()
                    existingCategories.addAll(updatedList)
                    prefs.setLastClusterRefreshMs(System.currentTimeMillis())
                }
            }

            // Step 2: Identify items needing classification (supports >180-item re-cluster continuations)
            val allEligibleTargets = selectTargetsForClassification(
                allItems = allItems,
                forceRecluster = forceRecluster,
                reclusterWatermarkMs = reclusterWatermarkMs
            )
            val targets = allEligibleTargets.take(MAX_ITEMS_PER_RUN)

            if (targets.isEmpty()) return Result.success()

            val existingCentroids = EmergentTaxonomyEngine.computeCategoryCentroids(allItems, vectors)
            val centroids = existingCentroids + synthesizedCentroids

            var processed = 0
            setProgress(workDataOf(KEY_STAGE to STAGE_CLASSIFYING, KEY_PROCESSED to 0, KEY_TOTAL to targets.size))

            val projectsById = activeProjects.associateBy { it.id }.toMutableMap()
            val categoriesById = existingCategories.associateBy { it.id }.toMutableMap()
            val colorCycle = ClusterColorToken.entries

            for (chunk in targets.chunked(BATCH_SIZE)) {
                val proposals = clsAi.classifyMemoryBatch(
                    batch = chunk,
                    categories = categoriesById.values.toList(),
                    activeProjects = projectsById.values.toList()
                )

                val patches = mutableListOf<ItemClassificationPatch>()
                val cacheEntities = mutableListOf<CachedMemoryEntity>()

                for (item in chunk) {
                    val prop = proposals[item.id] ?: continue

                    var resolvedCat = prop.categoryId?.let { categoriesById[it] }
                    if (resolvedCat == null && !prop.proposedNewCategoryName.isNullOrBlank() && categoriesById.size < 12) {
                        val existingByName = categoriesById.values.firstOrNull {
                            it.name.equals(prop.proposedNewCategoryName, ignoreCase = true)
                        }
                        if (existingByName != null) {
                            resolvedCat = existingByName
                        } else if (prop.llmConfidence >= 0.80) {
                            val token = colorCycle[categoriesById.size % colorCycle.size]
                            val createdId = repository.createSmartCategory(
                                name = prop.proposedNewCategoryName,
                                description = "Emergent cluster discovered from your captures.",
                                iconKey = ClusterIconKey.SPARKLES,
                                colorToken = token,
                                keywords = item.concepts.take(5),
                                userEdited = false
                            ).getOrNull()
                            if (createdId != null) {
                                val created = SmartCategory(
                                    id = createdId,
                                    userId = uid,
                                    name = prop.proposedNewCategoryName,
                                    description = "Emergent cluster discovered from your captures.",
                                    iconKey = ClusterIconKey.SPARKLES.value,
                                    colorToken = token.value,
                                    keywords = item.concepts.take(5)
                                )
                                categoriesById[createdId] = created
                                resolvedCat = created
                            }
                        }
                    }

                    val calibratedConf = EmergentTaxonomyEngine.calibrateConfidence(
                        llmConfidence = prop.llmConfidence,
                        itemVector = vectors[item.id],
                        categoryCentroid = resolvedCat?.id?.let { centroids[it] }
                    )

                    // Project routing decision (calibrated against vector & lexical alignment + rationale quality)
                    var suggestedProjectId: String? = null
                    var suggestedProjectReason: String? = null
                    val targetProject = prop.matchedProjectId?.let { projectsById[it] }
                    val rawProjReason = prop.projectBridgeReason?.trim().orEmpty()
                    if (targetProject != null &&
                        prop.projectConfidence > 0.0 &&
                        ConnectionSignalEvaluator.isSubstantiveForConnections(item) &&
                        ConnectionSignalEvaluator.isHighSignalRationale(rawProjReason) &&
                        item.id !in targetProject.pinnedItemIds &&
                        item.id !in targetProject.matchedItemIds
                    ) {
                        val itemText = listOfNotNull(
                            item.title,
                            item.userWhisper,
                            item.aiSummary,
                            item.concepts.joinToString(" ")
                        ).joinToString(" ")
                        val calibratedProjConf = ConnectionSignalEvaluator.calibrateProjectConfidence(
                            llmConfidence = prop.projectConfidence,
                            captureText = itemText,
                            captureVector = vectors[item.id],
                            project = targetProject,
                            itemVectors = vectors
                        )
                        if (autoRouteProjects && calibratedProjConf >= EmergentTaxonomyEngine.AUTO_LINK_PROJECT_THRESHOLD) {
                            if (repository.appendAutoMatchedItemToProject(targetProject, item.id, rawProjReason).isSuccess) {
                                projectsById[targetProject.id] = targetProject.copy(
                                    matchedItemIds = (listOf(item.id) + targetProject.matchedItemIds).distinct().take(10),
                                    matchedBridges = (listOf(rawProjReason) + targetProject.matchedBridges).take(10)
                                )
                            }
                        } else if (calibratedProjConf >= EmergentTaxonomyEngine.SUGGEST_PROJECT_MIN_THRESHOLD) {
                            suggestedProjectId = targetProject.id
                            suggestedProjectReason = rawProjReason
                        }
                    }

                    val finalState = EmergentTaxonomyEngine.decideClassificationState(
                        calibratedConfidence = calibratedConf,
                        hasValidCategory = resolvedCat != null,
                        hasBorderlineProjectSuggestion = suggestedProjectId != null
                    )

                    patches.add(
                        ItemClassificationPatch(
                            itemId = item.id,
                            categoryId = resolvedCat?.id,
                            categoryName = resolvedCat?.name,
                            intent = prop.intent,
                            confidence = calibratedConf,
                            state = finalState,
                            locked = false,
                            suggestedProjectId = suggestedProjectId,
                            suggestedProjectReason = suggestedProjectReason
                        )
                    )
                    cacheEntities.add(
                        CachedMemoryEntity.fromMemoryItem(
                            userId = uid,
                            item = item.copy(
                                categoryId = resolvedCat?.id,
                                categoryName = resolvedCat?.name,
                                intent = prop.intent.value,
                                classificationConfidence = calibratedConf,
                                classificationState = finalState.value,
                                classificationLocked = false,
                                suggestedProjectId = suggestedProjectId,
                                suggestedProjectReason = suggestedProjectReason
                            )
                        )
                    )
                }

                if (patches.isNotEmpty()) {
                    repository.batchUpdateItemClassifications(patches)
                    runCatching { dao.upsertCachedMemories(cacheEntities) }
                    processed += patches.size
                    setProgress(
                        workDataOf(
                            KEY_STAGE to STAGE_CLASSIFYING,
                            KEY_PROCESSED to processed,
                            KEY_TOTAL to targets.size
                        )
                    )
                }
            }

            // If archive exceeds MAX_ITEMS_PER_RUN (including forceRecluster > 180 items), enqueue continuation cleanly
            val remainingCount = (allEligibleTargets.size - targets.size).coerceAtLeast(0)
            if (remainingCount > 0 && processed > 0) {
                EnrichmentScheduler.enqueueAutoClassification(
                    context = applicationContext,
                    forceRecluster = false,
                    appendContinuation = true,
                    reclusterWatermarkMs = reclusterWatermarkMs
                )
            }

            return Result.success(workDataOf(KEY_PROCESSED to processed, KEY_TOTAL to targets.size))
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            return if (runAttemptCount < 2) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(AUTO_CLS_TAG, "Auto-classification worker failed (attempt $runAttemptCount): ${err.message}")
            return if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_FORCE_RECLUSTER = "force_recluster"
        const val KEY_RECLUSTER_WATERMARK_MS = "recluster_watermark_ms"
        const val KEY_STAGE = "stage"
        const val KEY_PROCESSED = "processed"
        const val KEY_TOTAL = "total"
        const val STAGE_CLUSTERING = "clustering"
        const val STAGE_CLASSIFYING = "classifying"
        private const val BATCH_SIZE = 12
        const val MAX_ITEMS_PER_RUN = 180

        /**
         * Combines K-Means++ bucket centroids referenced by a synthesized Smart Category into a single
         * L2-normalized centroid so dual-signal confidence calibration works immediately on first run.
         */
        internal fun mergeBucketCentroids(
            buckets: List<RawClusterBucket>,
            bucketIndices: List<Int>
        ): FloatArray? {
            val vectors = bucketIndices.mapNotNull { idx -> buckets.getOrNull(idx)?.centroid }
                .filter { it.isNotEmpty() }
            if (vectors.isEmpty()) return null
            val dim = vectors.first().size
            val sum = FloatArray(dim)
            var count = 0
            for (v in vectors) {
                if (v.size == dim) {
                    for (d in 0 until dim) sum[d] += v[d]
                    count++
                }
            }
            if (count == 0) return null
            return HybridMemoryRetriever.l2Normalize(sum)
        }

        /**
         * Selects unlocked items requiring classification for initial runs, incremental backfills,
         * and multi-batch re-cluster continuations beyond `MAX_ITEMS_PER_RUN`.
         */
        internal fun selectTargetsForClassification(
            allItems: List<MemoryItem>,
            forceRecluster: Boolean,
            reclusterWatermarkMs: Long
        ): List<MemoryItem> = allItems.filter { item ->
            if (item.classificationLocked) return@filter false
            when {
                forceRecluster -> true
                reclusterWatermarkMs > 0L -> {
                    val updatedMs = item.updatedAt?.toDate()?.time ?: 0L
                    updatedMs < reclusterWatermarkMs ||
                        item.classificationStateEnum() == ClassificationState.UNCLASSIFIED
                }
                else -> item.classificationStateEnum() == ClassificationState.UNCLASSIFIED ||
                    (item.categoryId.isNullOrBlank() && item.intent.isNullOrBlank())
            }
        }
    }
}
