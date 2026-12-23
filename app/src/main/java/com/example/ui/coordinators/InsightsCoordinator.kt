package com.example.ui.coordinators

import android.content.Context
import com.example.ai.CorpusNeighborhoodEngine
import com.example.ai.EntityChipUiModel
import com.example.ai.EntityIndexEngine
import com.example.ai.EntitySummary
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.LocalBridgeBackfillEngine
import com.example.ai.SemanticIndexManager
import com.example.ai.SemanticIndexStage
import com.example.core.ThemePreferences
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotEngine
import com.example.work.EnrichmentScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Coordinates on-device, zero-LLM corpus intelligence:
 * - Canonical Entity Hub catalog (`entityCatalog`)
 * - Calm rotating Daily Dot queue (`dailyDotQueue`, `activeDailyDot`, `hasMoreDailyDots`)
 * - Reactive per-item semantic neighborhood + entity chip state (`observeItemInsights`)
 * - Auto-scheduled local Keep vector bridge backfill + Room cache refresh on completion
 */
class InsightsCoordinator(
    private val appContext: Context,
    private val repository: MemoryRepository,
    private val semanticIndexManager: SemanticIndexManager,
    private val themePreferences: ThemePreferences,
    private val scope: CoroutineScope,
    private val itemsState: StateFlow<UiState<List<MemoryItem>>>,
    private val projectsState: StateFlow<UiState<List<ProjectLens>>>,
    private val collisionsState: StateFlow<UiState<List<MemoryCollision>>>,
    private val smartCategoriesState: StateFlow<UiState<List<SmartCategory>>>,
    private val currentProjects: () -> List<ProjectLens>,
    private val postFeedback: (String, Boolean) -> Unit
) {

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

    val activeDailyDot: StateFlow<DailyDotCardModel?> = dailyDotQueue
        .map { it.firstOrNull() }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val hasMoreDailyDots: StateFlow<Boolean> = dailyDotQueue
        .map { it.size > 1 }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    private var lastEnqueuedBackfillFingerprint: String = ""
    private var lastObservedBackfillSucceededCount: Int = 0

    init {
        // Trigger zero-LLM local Keep bridge backfill once embeddings are READY and unlinked Keep notes exist
        scope.launch {
            combine(
                itemsState,
                semanticIndexManager.status,
                themePreferences.lastBridgeBackfillFingerprintFlow
            ) { itemsUi, status, persistedFingerprint ->
                Triple(
                    (itemsUi as? UiState.Success)?.data.orEmpty(),
                    status.stage,
                    persistedFingerprint
                )
            }.collect { (items, stage, persistedFingerprint) ->
                if (stage != SemanticIndexStage.READY || items.size < 2) return@collect
                val fingerprint = LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(items)
                if (fingerprint.isNotEmpty() &&
                    fingerprint != persistedFingerprint &&
                    fingerprint != lastEnqueuedBackfillFingerprint
                ) {
                    lastEnqueuedBackfillFingerprint = fingerprint
                    EnrichmentScheduler.enqueueLocalBridgeBackfill(appContext)
                }
            }
        }

        // Refresh fullCorpus Room cache when a background local bridge backfill finishes in this session
        scope.launch {
            var initialized = false
            EnrichmentScheduler.observeLocalBridgeBackfillSucceededCount(appContext)
                .collect { succeededCount ->
                    if (!initialized) {
                        initialized = true
                        lastObservedBackfillSucceededCount = succeededCount
                    } else if (succeededCount > lastObservedBackfillSucceededCount) {
                        lastObservedBackfillSucceededCount = succeededCount
                        semanticIndexManager.refreshFromLocalCache()
                    }
                }
        }
    }

    /**
     * Observes live on-device semantic neighborhood + canonical entity chips for a single memory.
     * Recomputes on `Dispatchers.Default` whenever items, clusters, catalog, or vectorsVersion change.
     */
    fun observeItemInsights(itemId: String): Flow<ItemDetailInsightsUiState> {
        return combine(
            itemsState,
            smartCategoriesState,
            entityCatalog,
            semanticIndexManager.vectorsVersion,
            semanticIndexManager.status
        ) { itemsUi, catsUi, catalog, _, indexStatus ->
            val items = (itemsUi as? UiState.Success)?.data.orEmpty()
            val source = items.firstOrNull { it.id == itemId }
                ?: return@combine ItemDetailInsightsUiState()
            val catsById = (catsUi as? UiState.Success)?.data.orEmpty().associateBy { it.id }

            // Exclude both forward and reverse AI-bridged items so neighborhood never duplicates "Related to"
            val excludedIds = buildSet {
                addAll(source.relatedItemIds)
                items.forEach { other ->
                    if (source.id in other.relatedItemIds) add(other.id)
                }
            }

            val neighborhood = CorpusNeighborhoodEngine.computeForItem(
                source = source,
                archive = items,
                itemVectors = semanticIndexManager.currentVectorsSnapshot(),
                excludedIds = excludedIds,
                categoriesById = catsById
            )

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

    /**
     * Dismisses a Daily Dot locally for today (DataStore only — never mutates Firestore collisions).
     */
    fun dismissDailyDot(dot: DailyDotCardModel) {
        scope.launch {
            val todayKey = DailyDotEngine.dayKeyFor(System.currentTimeMillis())
            themePreferences.dismissDailyDotForDay(todayKey, dot.id)
        }
    }

    /**
     * One-tap pin helper for Project Bridge Daily Dot cards.
     */
    fun pinItemToProjectById(projectId: String, itemId: String) {
        val project = currentProjects().firstOrNull { it.id == projectId }
        if (project == null) {
            postFeedback("Project not found.", true)
            return
        }
        if (itemId in project.pinnedItemIds) {
            postFeedback("Already pinned to ${project.title}.", false)
            return
        }
        val updated = (project.pinnedItemIds + itemId).distinct()
        scope.launch {
            repository.updateProjectPinnedItems(project.id, updated)
                .onSuccess {
                    postFeedback("Pinned to ${project.title}.", false)
                }
                .onFailure {
                    postFeedback("Could not pin memory to ${project.title}.", true)
                }
        }
    }

    private data class CorpusSnapshot(
        val items: List<MemoryItem>,
        val projects: List<ProjectLens>,
        val collisions: List<MemoryCollision>,
        val categories: List<SmartCategory>
    )
}
