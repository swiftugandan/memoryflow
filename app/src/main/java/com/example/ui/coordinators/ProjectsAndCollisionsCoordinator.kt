package com.example.ui.coordinators

import android.util.Log
import com.example.ai.HybridMemoryRetriever
import com.example.ai.MemoryAiService
import com.example.ai.SemanticIndexManager
import com.example.data.CoverStyle
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "ProjectsCollisionsCoord"

/**
 * Coordinates Project Lens CRUD, AI lens synthesis, momentum project seeding,
 * and Weekly Collision generation/dismissal.
 */
internal class ProjectsAndCollisionsCoordinator(
    private val repository: MemoryRepository,
    private val aiService: MemoryAiService,
    private val semanticIndexManager: SemanticIndexManager,
    private val scope: CoroutineScope,
    private val currentItems: () -> List<MemoryItem>,
    private val currentCollisions: () -> List<MemoryCollision>,
    private val postFeedback: (String, Boolean) -> Unit
) {
    private val _synthesizingProjectId = MutableStateFlow<String?>(null)
    val synthesizingProjectId: StateFlow<String?> = _synthesizingProjectId.asStateFlow()

    private val _isGeneratingCollision = MutableStateFlow(false)
    val isGeneratingCollision: StateFlow<Boolean> = _isGeneratingCollision.asStateFlow()

    fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle,
        onCreated: (String) -> Unit = {}
    ) {
        if (title.isBlank()) return
        scope.launch {
            repository.createProject(title, subtitle, brainDump, status, coverStyle)
                .onSuccess { projectId ->
                    onCreated(projectId)
                    val newLens = ProjectLens(
                        id = projectId,
                        title = title.trim(),
                        subtitle = subtitle.trim(),
                        brainDump = brainDump.trim(),
                        status = status.value,
                        coverStyle = coverStyle.value
                    )
                    if (currentItems().isNotEmpty()) {
                        refreshProjectLens(newLens)
                    }
                }
                .onFailure { err ->
                    postFeedback(err.message ?: "Could not create project.", true)
                }
        }
    }

    fun createProjectFromMomentum(
        topic: String,
        itemIds: List<String>,
        onCreated: (String) -> Unit = {}
    ) {
        val cleanTitle = topic.trim()
        if (cleanTitle.isEmpty()) return
        val distinctIds = itemIds.distinct()
        scope.launch {
            repository.createProject(
                title = cleanTitle,
                subtitle = "Emerging theme from recent captures",
                brainDump = "Auto-seeded from recent memories exploring $cleanTitle.",
                status = ProjectStatus.IDEA,
                coverStyle = CoverStyle.FOREST
            ).onSuccess { projectId ->
                if (distinctIds.isNotEmpty()) {
                    repository.updateProjectPinnedItems(projectId, distinctIds)
                }
                onCreated(projectId)
                val newLens = ProjectLens(
                    id = projectId,
                    title = cleanTitle,
                    subtitle = "Emerging theme from recent captures",
                    brainDump = "Auto-seeded from recent memories exploring $cleanTitle.",
                    status = ProjectStatus.IDEA.value,
                    coverStyle = CoverStyle.FOREST.value,
                    pinnedItemIds = distinctIds
                )
                if (currentItems().isNotEmpty()) {
                    refreshProjectLens(newLens)
                }
            }.onFailure { err ->
                postFeedback(err.message ?: "Could not create project lens.", true)
            }
        }
    }

    fun addQuickNoteToProject(project: ProjectLens, note: String) {
        val cleaned = note.trim()
        if (cleaned.isEmpty()) return
        saveProjectEditsAndRefresh(
            project = project,
            newTitle = project.title,
            newSubtitle = project.subtitle,
            newBrainDump = project.brainDump,
            newStatus = project.statusEnum(),
            newCoverStyle = project.coverStyleEnum(),
            newNotes = project.notes + cleaned,
            triggerAiRefresh = true
        )
    }

    fun removeQuickNoteFromProject(project: ProjectLens, noteIndex: Int) {
        if (noteIndex !in project.notes.indices) return
        val updatedNotes = project.notes.toMutableList().apply { removeAt(noteIndex) }
        saveProjectEditsAndRefresh(
            project = project,
            newTitle = project.title,
            newSubtitle = project.subtitle,
            newBrainDump = project.brainDump,
            newStatus = project.statusEnum(),
            newCoverStyle = project.coverStyleEnum(),
            newNotes = updatedNotes,
            triggerAiRefresh = false
        )
    }

    fun saveProjectEditsAndRefresh(
        project: ProjectLens,
        newTitle: String,
        newSubtitle: String,
        newBrainDump: String,
        newStatus: ProjectStatus,
        newCoverStyle: CoverStyle,
        newNotes: List<String>,
        triggerAiRefresh: Boolean
    ) {
        scope.launch {
            repository.updateProjectDetails(
                projectId = project.id,
                title = newTitle,
                subtitle = newSubtitle,
                brainDump = newBrainDump,
                status = newStatus,
                coverStyle = newCoverStyle,
                notes = newNotes
            ).onSuccess {
                if (triggerAiRefresh) {
                    val refreshed = project.copy(
                        title = newTitle,
                        subtitle = newSubtitle,
                        brainDump = newBrainDump,
                        status = newStatus.value,
                        coverStyle = newCoverStyle.value,
                        notes = newNotes
                    )
                    refreshProjectLens(refreshed)
                } else {
                    postFeedback("Project saved.", false)
                }
            }.onFailure {
                postFeedback("Unable to update project.", true)
            }
        }
    }

    fun refreshProjectLens(project: ProjectLens) {
        val archive = currentItems()
        if (archive.isEmpty()) {
            postFeedback("Capture a few items first so this lens can bridge them.", false)
            return
        }
        scope.launch {
            _synthesizingProjectId.value = project.id
            try {
                val vectors = semanticIndexManager.currentVectorsSnapshot()
                val projectQuery = HybridMemoryRetriever.buildProjectQueryText(project)
                val projectVec = if (vectors.isNotEmpty() && projectQuery.isNotBlank()) {
                    semanticIndexManager.embedQuery(projectQuery)
                } else null
                val result = aiService.synthesizeProjectLens(
                    project = project,
                    archive = archive,
                    projectVector = projectVec,
                    itemVectors = vectors
                )
                repository.updateProjectLensSynthesis(
                    projectId = project.id,
                    aiSynthesis = result.synthesis,
                    matchedItemIds = result.matchedItemIds,
                    matchedBridges = result.matchedBridges
                )
            } catch (err: TimeoutCancellationException) {
                Log.e(TAG, "Project lens synthesis timed out", err)
                postFeedback("Lens synthesis timed out. Please try again.", true)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                Log.e(TAG, "Project lens synthesis failed", err)
                postFeedback("Lens synthesis failed: ${err.message ?: "try again"}", true)
            } finally {
                _synthesizingProjectId.value = null
            }
        }
    }

    fun togglePinItemInProject(project: ProjectLens, itemId: String) {
        val updated = if (itemId in project.pinnedItemIds) {
            project.pinnedItemIds - itemId
        } else {
            project.pinnedItemIds + itemId
        }
        scope.launch {
            repository.updateProjectPinnedItems(project.id, updated)
                .onSuccess {
                    val label = if (itemId in updated) "Pinned to ${project.title}" else "Unpinned from ${project.title}"
                    postFeedback(label, false)
                }
        }
    }

    fun bulkPinItemsToProject(project: ProjectLens, itemIds: List<String>) {
        if (itemIds.isEmpty()) return
        val merged = (project.pinnedItemIds + itemIds).distinct()
        scope.launch {
            repository.updateProjectPinnedItems(project.id, merged)
                .onSuccess {
                    postFeedback("Pinned ${itemIds.size} memories to ${project.title}.", false)
                }
                .onFailure {
                    postFeedback("Could not pin memories to project.", true)
                }
        }
    }

    fun generateNewCollision() {
        val archive = currentItems()
        if (archive.size < 2) {
            postFeedback("Save at least 2 memories to spark a collision.", false)
            return
        }
        scope.launch {
            _isGeneratingCollision.value = true
            try {
                val allCollisions = currentCollisions()
                val existingPairs = allCollisions.map { c ->
                    listOf(c.itemAId, c.itemBId).sorted().joinToString(":")
                }.toSet()
                val itemUsageCounts = HybridMemoryRetriever.buildItemUsageCounts(allCollisions)

                val vectors = semanticIndexManager.currentVectorsSnapshot()
                val proposal = aiService.generateCollision(
                    archive = archive,
                    existingPairKeys = existingPairs,
                    itemVectors = vectors,
                    itemUsageCounts = itemUsageCounts
                )
                if (proposal != null) {
                    val itemA = archive.firstOrNull { it.id == proposal.itemAId }
                    val itemB = archive.firstOrNull { it.id == proposal.itemBId }
                    repository.createCollision(
                        itemAId = proposal.itemAId,
                        itemATitle = itemA?.title ?: "Saved Memory",
                        itemBId = proposal.itemBId,
                        itemBTitle = itemB?.title ?: "Saved Memory",
                        headline = proposal.headline,
                        synthesis = proposal.synthesis,
                        conceptTags = proposal.conceptTags
                    )
                } else {
                    postFeedback(
                        "No fresh high-signal collision stood out yet — save a few more contrasting ideas and try again.",
                        false
                    )
                }
            } catch (err: TimeoutCancellationException) {
                Log.e(TAG, "Collision generation timed out", err)
                postFeedback("Collision spark timed out. Please try again.", true)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                Log.e(TAG, "Collision generation failed", err)
                postFeedback("Could not spark collision: ${err.message ?: "try again"}", true)
            } finally {
                _isGeneratingCollision.value = false
            }
        }
    }

    fun dismissCollision(collisionId: String) {
        scope.launch {
            repository.dismissCollision(collisionId)
        }
    }
}
