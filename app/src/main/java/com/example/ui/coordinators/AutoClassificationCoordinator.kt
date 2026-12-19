package com.example.ui.coordinators

import android.content.Context
import com.example.core.ThemePreferences
import com.example.data.AutoClassificationStatus
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.ItemClassificationPatch
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.work.AutoClassifyWorkProgress
import com.example.work.EnrichmentScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AutoClassificationCoordinator(
    private val appContext: Context,
    private val repository: MemoryRepository,
    private val themePreferences: ThemePreferences,
    private val scope: CoroutineScope,
    private val currentItems: () -> List<MemoryItem>,
    private val currentProjects: () -> List<ProjectLens>,
    private val currentSmartCategories: () -> List<SmartCategory>,
    private val reviewQueueItems: StateFlow<List<MemoryItem>>,
    private val postFeedback: (message: String, isError: Boolean) -> Unit
) {

    fun buildStatus(
        items: List<MemoryItem>,
        reviewQueue: List<MemoryItem>,
        work: AutoClassifyWorkProgress
    ): AutoClassificationStatus {
        val classifiedCount = items.count {
            val st = it.classificationStateEnum()
            st == ClassificationState.AUTO_APPLIED || st == ClassificationState.USER_CONFIRMED
        }
        return AutoClassificationStatus(
            isRunning = work.isRunning,
            stageLabel = work.toUserFacingLabel(appContext),
            classifiedCount = classifiedCount,
            totalCount = items.size,
            reviewQueueCount = reviewQueue.size
        )
    }

    fun setAutoRouteProjectsEnabled(enabled: Boolean) {
        scope.launch {
            themePreferences.setAutoRouteProjectsEnabled(enabled)
            val msg = if (enabled) {
                "Auto-routing high-confidence project matches enabled."
            } else {
                "Project matches will appear in Review Suggestions instead of auto-linking."
            }
            postFeedback(msg, false)
        }
    }

    fun triggerRediscoverSmartClusters() {
        val items = currentItems()
        if (items.isEmpty()) {
            postFeedback("Save a few memories first to discover smart clusters.", false)
            return
        }
        EnrichmentScheduler.enqueueAutoClassification(appContext, forceRecluster = true)
        postFeedback("Rediscovering smart clusters across ${items.size} memories...", false)
    }

    fun acceptClassificationReview(item: MemoryItem) {
        scope.launch {
            val suggestedProj = item.suggestedProjectId?.let { pid ->
                currentProjects().firstOrNull { it.id == pid }
            }
            if (suggestedProj != null) {
                repository.appendAutoMatchedItemToProject(
                    project = suggestedProj,
                    itemId = item.id,
                    bridgeReason = item.suggestedProjectReason.orEmpty()
                )
            }
            val nextState = if (!item.categoryId.isNullOrBlank()) {
                ClassificationState.USER_CONFIRMED
            } else {
                ClassificationState.AUTO_APPLIED
            }
            repository.updateItemClassification(
                itemId = item.id,
                categoryId = item.categoryId,
                categoryName = item.categoryName,
                intent = item.intentEnum(),
                confidence = item.classificationConfidence ?: 1.0,
                state = nextState,
                locked = true,
                suggestedProjectId = null,
                suggestedProjectReason = null
            ).onSuccess {
                val msg = if (suggestedProj != null) {
                    "Confirmed & linked to ${suggestedProj.title}."
                } else {
                    "Classification confirmed."
                }
                postFeedback(msg, false)
            }.onFailure {
                postFeedback("Could not confirm classification.", true)
            }
        }
    }

    fun acceptAllReviewSuggestions() {
        val queue = reviewQueueItems.value
        if (queue.isEmpty()) return
        scope.launch {
            val projectsById = currentProjects().associateBy { it.id }.toMutableMap()
            val patches = mutableListOf<ItemClassificationPatch>()
            var linkedCount = 0

            queue.forEach { item ->
                val proj = item.suggestedProjectId?.let { projectsById[it] }
                if (proj != null) {
                    val res = repository.appendAutoMatchedItemToProject(
                        project = proj,
                        itemId = item.id,
                        bridgeReason = item.suggestedProjectReason.orEmpty()
                    )
                    if (res.isSuccess) {
                        linkedCount++
                        projectsById[proj.id] = proj.copy(
                            matchedItemIds = (listOf(item.id) + proj.matchedItemIds).distinct().take(10)
                        )
                    }
                }
                patches.add(
                    ItemClassificationPatch(
                        itemId = item.id,
                        categoryId = item.categoryId,
                        categoryName = item.categoryName,
                        intent = item.intentEnum(),
                        confidence = item.classificationConfidence ?: 1.0,
                        state = ClassificationState.USER_CONFIRMED,
                        locked = true,
                        suggestedProjectId = null,
                        suggestedProjectReason = null
                    )
                )
            }
            repository.batchUpdateItemClassifications(patches)
                .onSuccess { count ->
                    val suffix = if (linkedCount > 0) " ($linkedCount linked to projects)" else ""
                    postFeedback("Confirmed $count classifications$suffix.", false)
                }
                .onFailure {
                    postFeedback("Could not confirm suggestions.", true)
                }
        }
    }

    fun dismissClassificationReview(item: MemoryItem) {
        scope.launch {
            val nextState = if (!item.categoryId.isNullOrBlank()) {
                ClassificationState.AUTO_APPLIED
            } else {
                ClassificationState.UNCLASSIFIED
            }
            repository.updateItemClassification(
                itemId = item.id,
                categoryId = item.categoryId,
                categoryName = item.categoryName,
                intent = item.intentEnum(),
                confidence = item.classificationConfidence,
                state = nextState,
                locked = item.classificationLocked,
                suggestedProjectId = null,
                suggestedProjectReason = null
            ).onSuccess {
                postFeedback("Suggestion dismissed.", false)
            }.onFailure {
                postFeedback("Could not dismiss suggestion.", true)
            }
        }
    }

    fun updateItemClassificationManual(
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens? = null
    ) {
        scope.launch {
            var resolvedCatId = category?.id
            var resolvedCatName = category?.name
            val cleanedNewName = newCategoryName?.trim()?.takeIf { it.isNotEmpty() }

            if (cleanedNewName != null) {
                val existingMatch = currentSmartCategories().firstOrNull {
                    it.name.equals(cleanedNewName, ignoreCase = true)
                }
                if (existingMatch != null) {
                    resolvedCatId = existingMatch.id
                    resolvedCatName = existingMatch.name
                } else {
                    val palette = ClusterColorToken.entries
                    val color = palette[currentSmartCategories().size % palette.size]
                    val created = repository.createSmartCategory(
                        name = cleanedNewName,
                        description = "Custom cluster created from your archive.",
                        iconKey = ClusterIconKey.SPARKLES,
                        colorToken = color,
                        keywords = item.concepts.take(5),
                        userEdited = true
                    )
                    created.onSuccess { newId ->
                        resolvedCatId = newId
                        resolvedCatName = cleanedNewName
                    }.onFailure {
                        postFeedback("Could not create cluster.", true)
                        return@launch
                    }
                }
            }

            if (linkProject != null) {
                repository.appendAutoMatchedItemToProject(
                    project = linkProject,
                    itemId = item.id,
                    bridgeReason = "Linked while organizing your archive."
                )
            }

            repository.updateItemClassification(
                itemId = item.id,
                categoryId = resolvedCatId,
                categoryName = resolvedCatName,
                intent = intent,
                confidence = 1.0,
                state = ClassificationState.USER_CONFIRMED,
                locked = true,
                suggestedProjectId = null,
                suggestedProjectReason = null
            ).onSuccess {
                postFeedback("Classification updated.", false)
            }.onFailure {
                postFeedback("Could not update classification.", true)
            }
        }
    }

    fun bulkAssignCategory(itemIds: List<String>, category: SmartCategory) {
        if (itemIds.isEmpty()) return
        scope.launch {
            repository.bulkAssignCategory(
                itemIds = itemIds,
                categoryId = category.id,
                categoryName = category.name
            ).onSuccess {
                postFeedback("Moved ${itemIds.size} memories to ${category.name}.", false)
            }.onFailure {
                postFeedback("Could not move memories to cluster.", true)
            }
        }
    }

    fun renameSmartCategory(categoryId: String, newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return
        scope.launch {
            repository.renameSmartCategory(categoryId, cleaned)
                .onSuccess { postFeedback("Renamed cluster to $cleaned.", false) }
                .onFailure { postFeedback("Could not rename cluster.", true) }
        }
    }

    fun deleteSmartCategory(categoryId: String) {
        scope.launch {
            repository.deleteSmartCategory(categoryId)
                .onSuccess { postFeedback("Cluster removed. Items can be re-classified anytime.", false) }
                .onFailure { postFeedback("Could not remove cluster.", true) }
        }
    }
}
