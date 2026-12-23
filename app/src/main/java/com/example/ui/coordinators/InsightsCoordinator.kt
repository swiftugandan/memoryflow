package com.example.ui.coordinators

import android.content.Context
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
import com.example.domain.CorpusInsightsStore
import com.example.domain.CrossClusterBridgeInsight
import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotEngine
import com.example.domain.RecurringThemeInsight
import com.example.work.EnrichmentScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Coordinates on-device, zero-LLM corpus intelligence backed by [CorpusInsightsStore]:
 * - Canonical Entity Hub catalog (`entityCatalog`)
 * - Calm rotating Daily Dot queue (`dailyDotQueue`, `activeDailyDot`, `hasMoreDailyDots`)
 * - Track 2/3 recurring theme & cross-cluster bridge insights (`recurringThemes`, `crossClusterBridges`)
 * - LRU-cached reactive per-item semantic neighborhood + entity chips (`observeItemInsights`)
 * - Auto-scheduled local Keep vector bridge backfill + Room cache refresh on completion
 */
class InsightsCoordinator(
    private val appContext: Context,
    private val repository: MemoryRepository,
    private val semanticIndexManager: SemanticIndexManager,
    private val themePreferences: ThemePreferences,
    private val scope: CoroutineScope,
    private val itemsState: StateFlow<UiState<List<MemoryItem>>>,
    projectsState: StateFlow<UiState<List<ProjectLens>>>,
    collisionsState: StateFlow<UiState<List<MemoryCollision>>>,
    smartCategoriesState: StateFlow<UiState<List<SmartCategory>>>,
    private val currentProjects: () -> List<ProjectLens>,
    private val postFeedback: (String, Boolean) -> Unit
) {
    private val insightsStore = CorpusInsightsStore(
        semanticIndexManager = semanticIndexManager,
        themePreferences = themePreferences,
        scope = scope,
        itemsState = itemsState,
        projectsState = projectsState,
        collisionsState = collisionsState,
        smartCategoriesState = smartCategoriesState
    )

    val entityCatalog: StateFlow<List<EntitySummary>> = insightsStore.entityCatalog
    val recurringThemes: StateFlow<List<RecurringThemeInsight>> = insightsStore.recurringThemes
    val crossClusterBridges: StateFlow<List<CrossClusterBridgeInsight>> = insightsStore.crossClusterBridges
    val dailyDotQueue: StateFlow<List<DailyDotCardModel>> = insightsStore.dailyDotQueue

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

    fun observeItemInsights(itemId: String): Flow<ItemDetailInsightsUiState> =
        insightsStore.observeItemInsights(itemId)

    fun dismissDailyDot(dot: DailyDotCardModel) {
        scope.launch {
            val todayKey = DailyDotEngine.dayKeyFor(System.currentTimeMillis())
            themePreferences.dismissDailyDotForDay(todayKey, dot.id)
        }
    }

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

    fun clearCaches() {
        insightsStore.clearCaches()
    }
}
