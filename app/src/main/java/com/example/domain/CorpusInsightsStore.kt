package com.example.domain

import androidx.compose.runtime.Immutable
import com.example.ai.ConnectionSignalEvaluator
import com.example.ai.CorpusNeighborhoodEngine
import com.example.ai.EntityChipUiModel
import com.example.ai.EntityIndexEngine
import com.example.ai.EntitySummary
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.ItemNeighborhood
import com.example.ai.SemanticIndexManager
import com.example.ai.SemanticIndexStage
import com.example.core.ThemePreferences
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * Track 2/3 zero-LLM insight highlighting a recurring multi-memory concept gaining momentum
 * across the user's archive.
 */
@Immutable
data class RecurringThemeInsight(
    val theme: String,
    val itemCount: Int,
    val clusterCount: Int,
    val itemIds: List<String>,
    val latestTimestampMs: Long
)

/**
 * Track 2/3 zero-LLM insight identifying two distinct Smart Clusters quietly connected by
 * shared canonical entities or high-cosine vector bridges.
 */
@Immutable
data class CrossClusterBridgeInsight(
    val clusterAId: String,
    val clusterAName: String,
    val clusterBId: String,
    val clusterBName: String,
    val sharedEntities: List<String>,
    val sampleItemIds: List<String>,
    val bridgeScore: Float,
    val sharedConcepts: List<String> = emptyList()
)

/**
 * Centralized on-device corpus intelligence store with:
 * - Reactive canonical [entityCatalog]
 * - Calm rotating [dailyDotQueue]
 * - Track 2/3 [recurringThemes] and [crossClusterBridges] detectors
 * - Bounded LRU neighborhood cache invalidated automatically on corpus or vector version changes
 */
class CorpusInsightsStore(
    private val semanticIndexManager: SemanticIndexManager,
    themePreferences: ThemePreferences,
    scope: CoroutineScope,
    private val itemsState: StateFlow<UiState<List<MemoryItem>>>,
    projectsState: StateFlow<UiState<List<ProjectLens>>>,
    collisionsState: StateFlow<UiState<List<MemoryCollision>>>,
    private val smartCategoriesState: StateFlow<UiState<List<SmartCategory>>>
) {
    private val neighborhoodCacheLock = Any()
    private val neighborhoodCache = object : LinkedHashMap<NeighborhoodCacheKey, ItemNeighborhood>(
        NEIGHBORHOOD_LRU_CAPACITY + 1,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<NeighborhoodCacheKey, ItemNeighborhood>?): Boolean {
            return size > NEIGHBORHOOD_LRU_CAPACITY
        }
    }

    val entityCatalog: StateFlow<List<EntitySummary>> = combine(
        itemsState,
        smartCategoriesState
    ) { itemsUi, catsUi ->
        val items = (itemsUi as? UiState.Success)?.data.orEmpty()
        val cats = (catsUi as? UiState.Success)?.data.orEmpty()
        if (items.isEmpty()) {
            emptyList()
        } else {
            EntityIndexEngine.buildCatalog(
                archive = items,
                categoriesById = cats.associateBy { it.id }
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recurringThemes: StateFlow<List<RecurringThemeInsight>> = itemsState
        .combine(smartCategoriesState) { itemsUi, _ ->
            val items = (itemsUi as? UiState.Success)?.data.orEmpty()
            detectRecurringThemes(items)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val crossClusterBridges: StateFlow<List<CrossClusterBridgeInsight>> = combine(
        itemsState,
        smartCategoriesState,
        entityCatalog,
        semanticIndexManager.vectorsVersion
    ) { itemsUi, catsUi, catalog, _ ->
        val items = (itemsUi as? UiState.Success)?.data.orEmpty()
        val cats = (catsUi as? UiState.Success)?.data.orEmpty()
        detectCrossClusterBridges(
            archive = items,
            categories = cats,
            entityCatalog = catalog,
            itemVectors = semanticIndexManager.currentVectorsSnapshot()
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val corpusInputsFlow = combine(
        itemsState,
        projectsState,
        collisionsState,
        smartCategoriesState
    ) { itemsUi, projectsUi, collisionsUi, catsUi ->
        CorpusSnapshot(
            items = (itemsUi as? UiState.Success)?.data.orEmpty(),
            projects = (projectsUi as? UiState.Success)?.data.orEmpty(),
            collisions = (collisionsUi as? UiState.Success)?.data.orEmpty(),
            categories = (catsUi as? UiState.Success)?.data.orEmpty()
        )
    }

    val dailyDotQueue: StateFlow<List<DailyDotCardModel>> = combine(
        corpusInputsFlow,
        entityCatalog,
        semanticIndexManager.vectorsVersion,
        themePreferences.dailyDotDismissStateFlow
    ) { snapshot, catalog, _, dismissState ->
        if (snapshot.items.isEmpty()) {
            emptyList()
        } else {
            val nowMs = System.currentTimeMillis()
            val todayKey = DailyDotEngine.dayKeyFor(nowMs)
            val dismissedToday = if (dismissState.dayKey == todayKey) {
                dismissState.dismissedIds
            } else {
                emptySet()
            }
            DailyDotEngine.computeQueue(
                archive = snapshot.items,
                projects = snapshot.projects,
                collisions = snapshot.collisions,
                smartCategories = snapshot.categories,
                itemVectors = semanticIndexManager.currentVectorsSnapshot(),
                entityCatalog = catalog,
                dismissedIdsToday = dismissedToday,
                nowMs = nowMs
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeItemInsights(itemId: String): Flow<ItemDetailInsightsUiState> {
        return combine(
            itemsState,
            smartCategoriesState,
            entityCatalog,
            semanticIndexManager.vectorsVersion,
            semanticIndexManager.status
        ) { itemsUi, catsUi, catalog, vectorsVer, indexStatus ->
            val items = (itemsUi as? UiState.Success)?.data.orEmpty()
            val source = items.firstOrNull { it.id == itemId }
                ?: return@combine ItemDetailInsightsUiState()
            val catsById = (catsUi as? UiState.Success)?.data.orEmpty().associateBy { it.id }

            val persistedEdges = semanticIndexManager.getGraphEdgesForItem(source.id, limit = 24)
            val excludedIds = buildSet {
                addAll(source.relatedItemIds)
                items.forEach { other ->
                    if (source.id in other.relatedItemIds) add(other.id)
                }
                persistedEdges.forEach { edge ->
                    if (edge.sourceId == source.id) add(edge.targetId)
                    if (edge.targetId == source.id) add(edge.sourceId)
                }
            }

            val cacheKey = NeighborhoodCacheKey(
                itemId = source.id,
                vectorsVersion = vectorsVer,
                corpusSignature = computeCorpusSignature(items, source.id, excludedIds.size)
            )
            val cachedNeighborhood = synchronized(neighborhoodCacheLock) {
                neighborhoodCache[cacheKey]
            }
            val neighborhood = cachedNeighborhood ?: CorpusNeighborhoodEngine.computeForItem(
                source = source,
                archive = items,
                itemVectors = semanticIndexManager.currentVectorsSnapshot(),
                excludedIds = excludedIds,
                categoriesById = catsById
            ).also { computed ->
                synchronized(neighborhoodCacheLock) {
                    neighborhoodCache[cacheKey] = computed
                }
            }

            val catalogByKey = catalog.associateBy { it.key }
            val seenKeys = mutableSetOf<String>()
            val entityChips = source.entities.mapNotNull { raw ->
                val key = EntityIndexEngine.normalizeKey(raw)
                if (key.isEmpty() || !seenKeys.add(key)) return@mapNotNull null
                val summary = catalogByKey[key]
                EntityChipUiModel(
                    key = key,
                    displayName = summary?.displayName ?: EntityIndexEngine.cleanSurfaceLabel(raw),
                    count = summary?.count ?: 1,
                    isBridgeEntity = summary?.isBridgeEntity ?: false,
                    clusterCount = summary?.clusterIds?.size ?: 0
                )
            }.sortedWith(
                compareByDescending<EntityChipUiModel> { it.isBridgeEntity }
                    .thenByDescending { it.count }
                    .thenBy { it.displayName.lowercase() }
            )

            val isIndexing = indexStatus.stage == SemanticIndexStage.INDEXING ||
                indexStatus.stage == SemanticIndexStage.DOWNLOADING_MODEL

            ItemDetailInsightsUiState(
                neighborhood = neighborhood,
                entityChips = entityChips,
                isIndexing = isIndexing
            )
        }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
    }

    fun clearCaches() {
        synchronized(neighborhoodCacheLock) {
            neighborhoodCache.clear()
        }
    }

    private data class NeighborhoodCacheKey(
        val itemId: String,
        val vectorsVersion: Long,
        val corpusSignature: Int
    )

    private data class CorpusSnapshot(
        val items: List<MemoryItem>,
        val projects: List<ProjectLens>,
        val collisions: List<MemoryCollision>,
        val categories: List<SmartCategory>
    )

    companion object {
        private const val NEIGHBORHOOD_LRU_CAPACITY = 32

        internal fun computeCorpusSignature(
            items: List<MemoryItem>,
            itemId: String,
            excludedCount: Int
        ): Int {
            var acc = items.size * 31 + excludedCount
            items.forEach { item ->
                val itemHash = item.id.hashCode() * 31 +
                    (item.updatedAt?.seconds?.toInt() ?: 0) * 17 +
                    (item.categoryId?.hashCode() ?: 0) * 13 +
                    item.concepts.size * 7 +
                    item.entities.size * 5 +
                    item.relatedItemIds.size
                acc = acc * 31 + itemHash
            }
            return acc * 31 + itemId.hashCode()
        }

        /**
         * Pure detector for high-signal recurring concepts appearing across multiple memories,
         * excluding generic meta-concepts and overly ubiquitous tags.
         */
        fun detectRecurringThemes(
            archive: List<MemoryItem>,
            minItems: Int = 2,
            limit: Int = 6
        ): List<RecurringThemeInsight> {
            val substantive = archive.filter { ConnectionSignalEvaluator.isSubstantiveForConnections(it) }
            if (substantive.size < minItems) return emptyList()
            val (_, ubiquitousConcepts) = ConnectionSignalEvaluator.computeUbiquitousKeys(substantive)
            val effectiveMinItems = if (minItems == 2 && substantive.size >= 12) 3 else minItems

            val buckets = linkedMapOf<String, MutableList<MemoryItem>>()
            val displayLabels = mutableMapOf<String, String>()
            substantive.forEach { item ->
                val seenInItem = mutableSetOf<String>()
                item.concepts.forEach { raw ->
                    val cleaned = EntityIndexEngine.cleanSurfaceLabel(raw)
                    val key = ConnectionSignalEvaluator.normalizeSpecificConcept(raw)
                    if (key.isNotEmpty() && key !in ubiquitousConcepts && seenInItem.add(key)) {
                        buckets.getOrPut(key) { mutableListOf() }.add(item)
                        displayLabels.putIfAbsent(key, cleaned)
                    }
                }
            }
            return buckets.entries
                .mapNotNull { (key, list) ->
                    val clusters = list.mapNotNull { it.categoryId?.takeIf { id -> id.isNotBlank() } }.toSet()
                    // Keep 2-item themes on larger corpora ONLY if they genuinely bridge 2+ Smart Clusters
                    if (list.size < effectiveMinItems && !(list.size >= minItems && clusters.size >= 2)) {
                        return@mapNotNull null
                    }
                    val latestMs = list.maxOfOrNull { it.createdAt?.toDate()?.time ?: 0L } ?: 0L
                    RecurringThemeInsight(
                        theme = displayLabels[key] ?: key,
                        itemCount = list.size,
                        clusterCount = clusters.size,
                        itemIds = list.map { it.id },
                        latestTimestampMs = latestMs
                    )
                }
                .sortedWith(
                    compareByDescending<RecurringThemeInsight> { it.clusterCount > 1 }
                        .thenByDescending { it.itemCount }
                        .thenByDescending { it.latestTimestampMs }
                )
                .take(limit)
        }

        /**
         * Pure detector surfacing pairs of distinct Smart Clusters genuinely connected by
         * specific bridge entities, shared specific concepts, and/or multi-pair cross-cluster
         * vector bridges (excluding near-duplicates and ubiquitous hub entities).
         */
        fun detectCrossClusterBridges(
            archive: List<MemoryItem>,
            categories: List<SmartCategory>,
            entityCatalog: List<EntitySummary>,
            itemVectors: Map<String, FloatArray>,
            limit: Int = 5
        ): List<CrossClusterBridgeInsight> {
            val substantive = archive.filter { ConnectionSignalEvaluator.isSubstantiveForConnections(it) }
            if (categories.size < 2 || substantive.size < 2) return emptyList()
            val catsById = categories.associateBy { it.id }
            val itemsById = substantive.associateBy { it.id }
            val (ubiquitousEntities, ubiquitousConcepts) = ConnectionSignalEvaluator.computeUbiquitousKeys(substantive)

            data class PairAcc(
                val sharedEntities: MutableList<String> = mutableListOf(),
                val sharedConcepts: MutableList<String> = mutableListOf(),
                val sampleItemIds: LinkedHashSet<String> = linkedSetOf(),
                var vectorPairCount: Int = 0,
                var maxEntityMentions: Int = 0,
                var score: Float = 0f
            )

            val pairMap = linkedMapOf<Pair<String, String>, PairAcc>()

            // Signal 1: specific canonical entities spanning 2..5 Smart Clusters (inverse-spread weighted)
            entityCatalog
                .filter { entity ->
                    entity.isBridgeEntity &&
                        entity.key !in ubiquitousEntities &&
                        (substantive.size < 10 || entity.clusterIds.size <= 5)
                }
                .forEach { entity ->
                    val validClusterIds = entity.clusterIds.filter { it in catsById }.sorted()
                    if (validClusterIds.size < 2) return@forEach
                    val specificityWeight = 1.2f / (validClusterIds.size - 1).coerceAtLeast(1)
                    for (i in validClusterIds.indices) {
                        for (j in i + 1 until validClusterIds.size) {
                            val key = validClusterIds[i] to validClusterIds[j]
                            val acc = pairMap.getOrPut(key) { PairAcc() }
                            acc.sharedEntities.add(entity.displayName)
                            if (entity.count > acc.maxEntityMentions) {
                                acc.maxEntityMentions = entity.count
                            }
                            entity.itemIds.take(4).forEach { id ->
                                val item = itemsById[id]
                                if (item != null && (item.categoryId == key.first || item.categoryId == key.second)) {
                                    acc.sampleItemIds.add(id)
                                }
                            }
                            acc.score += specificityWeight
                        }
                    }
                }

            // Signal 2: high-cosine vector bridges across cluster boundaries (stratified across all clusters)
            if (itemVectors.size >= 2) {
                val byCluster = substantive
                    .filter { !it.categoryId.isNullOrBlank() && it.categoryId in catsById && it.id in itemVectors }
                    .groupBy { it.categoryId!! }
                val clusteredItems = mutableListOf<MemoryItem>()
                val maxPerCluster = (160 / byCluster.size.coerceAtLeast(1)).coerceIn(8, 32)
                byCluster.values.forEach { bucket ->
                    clusteredItems.addAll(bucket.take(maxPerCluster))
                }

                for (i in clusteredItems.indices) {
                    val a = clusteredItems[i]
                    val vecA = itemVectors[a.id] ?: continue
                    val catA = a.categoryId ?: continue
                    for (j in i + 1 until clusteredItems.size) {
                        val b = clusteredItems[j]
                        val catB = b.categoryId ?: continue
                        if (catA == catB) continue
                        val vecB = itemVectors[b.id] ?: continue
                        val sim = cosineSimilarity(vecA, vecB)
                        if (sim < 0.76f) continue
                        if (ConnectionSignalEvaluator.isLikelyDuplicate(a, b, sim)) continue

                        val key = if (catA < catB) catA to catB else catB to catA
                        val acc = pairMap.getOrPut(key) { PairAcc() }
                        acc.sampleItemIds.add(a.id)
                        acc.sampleItemIds.add(b.id)
                        acc.vectorPairCount++

                        val corr = ConnectionSignalEvaluator.computePairCorroboration(
                            a = a,
                            b = b,
                            ubiquitousEntities = ubiquitousEntities,
                            ubiquitousConcepts = ubiquitousConcepts
                        )
                        if (corr.sharedConcepts.isNotEmpty()) {
                            b.concepts
                                .filter { ConnectionSignalEvaluator.normalizeSpecificConcept(it) in corr.sharedConcepts }
                                .take(2)
                                .forEach { concept -> acc.sharedConcepts.add(EntityIndexEngine.cleanSurfaceLabel(concept)) }
                        }
                        acc.score += sim + corr.signalStrengthBonus.toFloat()
                    }
                }
            }

            val isLargerCorpus = substantive.size >= 10
            return pairMap.entries
                .mapNotNull { (pair, acc) ->
                    val catA = catsById[pair.first] ?: return@mapNotNull null
                    val catB = catsById[pair.second] ?: return@mapNotNull null
                    if (acc.sampleItemIds.isEmpty()) return@mapNotNull null

                    val distinctEntities = acc.sharedEntities.distinct()
                    val distinctConcepts = acc.sharedConcepts.distinct()

                    // High-signal evidence gate: prevent single stray uncorroborated pairs on larger archives
                    val hasStrongEvidence = if (isLargerCorpus) {
                        distinctEntities.size >= 2 ||
                            (distinctEntities.isNotEmpty() && (acc.maxEntityMentions >= 3 || acc.vectorPairCount >= 1)) ||
                            acc.vectorPairCount >= 2 ||
                            (acc.vectorPairCount >= 1 && distinctConcepts.isNotEmpty())
                    } else {
                        distinctEntities.isNotEmpty() ||
                            acc.vectorPairCount >= 2 ||
                            (acc.vectorPairCount >= 1 && distinctConcepts.isNotEmpty())
                    }
                    if (!hasStrongEvidence) return@mapNotNull null

                    CrossClusterBridgeInsight(
                        clusterAId = catA.id,
                        clusterAName = catA.name,
                        clusterBId = catB.id,
                        clusterBName = catB.name,
                        sharedEntities = distinctEntities.take(4),
                        sampleItemIds = acc.sampleItemIds.take(4),
                        bridgeScore = acc.score,
                        sharedConcepts = distinctConcepts.take(3)
                    )
                }
                .sortedByDescending { it.bridgeScore }
                .take(limit)
        }

        private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            val n = minOf(a.size, b.size)
            if (n == 0) return 0f
            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in 0 until n) {
                dot += a[i] * b[i]
                normA += a[i] * a[i]
                normB += b[i] * b[i]
            }
            val denom = kotlin.math.sqrt(normA * normB)
            return if (denom > 1e-6f) dot / denom else 0f
        }
    }
}
