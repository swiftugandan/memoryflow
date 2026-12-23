package com.example.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.EntitySummary
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.SemanticIndexStatus
import com.example.data.AutoClassificationStatus
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.ui.MemoryFlowViewModel
import com.example.ui.screens.ArchiveScreen
import com.example.ui.screens.ItemDetailScreen
import com.example.ui.screens.ProjectDetailScreen
import com.example.ui.screens.ProjectsScreen

@Composable
internal fun ProjectsDestinationHost(
    useNavRail: Boolean,
    viewModel: MemoryFlowViewModel,
    projectsState: UiState<List<ProjectLens>>,
    allProjects: List<ProjectLens>,
    allItems: List<MemoryItem>,
    synthesizingProjectId: String?,
    semanticIndexStatus: SemanticIndexStatus,
    selectedTabletProjectId: String?,
    onSelectTabletProjectId: (String?) -> Unit,
    onNavigateProjectDetail: (String) -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenProjectInChat: (ProjectLens) -> Unit
) {
    val existingIds = remember(allItems) { allItems.map { it.id }.toSet() }
    if (useNavRail) {
        BackHandler(enabled = selectedTabletProjectId != null) {
            onSelectTabletProjectId(null)
        }
        val effectiveProjectId = selectedTabletProjectId?.takeIf { id ->
            allProjects.any { it.id == id }
        } ?: allProjects.firstOrNull()?.id
        val selectedProject = allProjects.firstOrNull { it.id == effectiveProjectId }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .testTag("projects_two_pane")
        ) {
            Box(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight()
            ) {
                ProjectsScreen(
                    projectsState = projectsState,
                    existingItemIds = existingIds,
                    selectedProjectId = effectiveProjectId,
                    onOpenProject = onSelectTabletProjectId,
                    onCreateProject = { title, subtitle, brainDump, status, coverStyle ->
                        viewModel.createProject(
                            title = title,
                            subtitle = subtitle,
                            brainDump = brainDump,
                            status = status,
                            coverStyle = coverStyle,
                            onCreated = onSelectTabletProjectId
                        )
                    }
                )
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
            Box(
                modifier = Modifier
                    .weight(0.58f)
                    .fillMaxHeight()
            ) {
                if (selectedProject != null) {
                    ProjectDetailScreen(
                        project = selectedProject,
                        allItems = allItems,
                        isSynthesizing = synthesizingProjectId == selectedProject.id,
                        onBack = { onSelectTabletProjectId(null) },
                        onOpenItem = onOpenItem,
                        onRefreshLens = { p -> viewModel.refreshProjectLens(p) },
                        onAddQuickNote = { p, note -> viewModel.addQuickNoteToProject(p, note) },
                        onRemoveQuickNote = { p, idx -> viewModel.removeQuickNoteFromProject(p, idx) },
                        onEditProjectMeta = { p, newTitle, newSubtitle, newCover ->
                            viewModel.saveProjectEditsAndRefresh(
                                project = p,
                                newTitle = newTitle,
                                newSubtitle = newSubtitle,
                                newBrainDump = p.brainDump,
                                newStatus = p.statusEnum(),
                                newCoverStyle = newCover,
                                newNotes = p.notes,
                                triggerAiRefresh = false
                            )
                        },
                        onSaveBrainDump = { p, dump, st ->
                            viewModel.saveProjectEditsAndRefresh(
                                project = p,
                                newTitle = p.title,
                                newSubtitle = p.subtitle,
                                newBrainDump = dump,
                                newStatus = st,
                                newCoverStyle = p.coverStyleEnum(),
                                newNotes = p.notes,
                                triggerAiRefresh = true
                            )
                        },
                        onTogglePinItem = { p, itemId -> viewModel.togglePinItemInProject(p, itemId) },
                        onDeleteProject = { id ->
                            viewModel.deleteProject(id) {
                                if (selectedTabletProjectId == id) {
                                    onSelectTabletProjectId(null)
                                }
                            }
                        },
                        onExploreInChat = onOpenProjectInChat,
                        onHybridSearch = { q, pool -> viewModel.searchArchiveHybrid(q, pool) },
                        semanticIndexReady = semanticIndexStatus.isVectorSearchReady,
                        showBackButton = false
                    )
                } else {
                    TwoPaneEmptyPlaceholder(
                        icon = Icons.Outlined.Folder,
                        title = stringResource(R.string.two_pane_select_project_title),
                        subtitle = stringResource(R.string.two_pane_select_project_subtitle)
                    )
                }
            }
        }
    } else {
        ProjectsScreen(
            projectsState = projectsState,
            existingItemIds = existingIds,
            onOpenProject = onNavigateProjectDetail,
            onCreateProject = { title, subtitle, brainDump, status, coverStyle ->
                viewModel.createProject(
                    title = title,
                    subtitle = subtitle,
                    brainDump = brainDump,
                    status = status,
                    coverStyle = coverStyle,
                    onCreated = onNavigateProjectDetail
                )
            }
        )
    }
}

@Composable
internal fun ArchiveDestinationHost(
    useNavRail: Boolean,
    viewModel: MemoryFlowViewModel,
    itemsState: UiState<List<MemoryItem>>,
    allItems: List<MemoryItem>,
    allProjects: List<ProjectLens>,
    allSmartCategories: List<SmartCategory>,
    reviewQueueItems: List<MemoryItem>,
    enrichingIds: Set<String>,
    semanticIndexStatus: SemanticIndexStatus,
    autoClassificationStatus: AutoClassificationStatus,
    entityCatalog: List<EntitySummary>,
    routeQuery: String,
    onUpdateRouteQuery: (String) -> Unit,
    routeCategoryId: String?,
    onUpdateRouteCategoryId: (String?) -> Unit,
    routeEntity: String?,
    onUpdateRouteEntity: (String?) -> Unit,
    routeOpenReview: Boolean,
    onConsumeRouteOpenReview: () -> Unit,
    selectedTabletItemId: String?,
    onSelectTabletItemId: (String?) -> Unit,
    onBack: () -> Unit,
    onOpenItemPhone: (String) -> Unit,
    onOpenCapture: () -> Unit,
    onOpenProjectInTwoPane: (String) -> Unit,
    onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
    onOpenEntityInChat: (String, List<String>) -> Unit,
    onCompareInChat: (MemoryItem, MemoryItem) -> Unit
) {
    if (useNavRail) {
        BackHandler(enabled = selectedTabletItemId != null) {
            onSelectTabletItemId(null)
        }
        val effectiveItemId = selectedTabletItemId?.takeIf { id ->
            allItems.any { it.id == id }
        } ?: allItems.firstOrNull()?.id
        val selectedItem = allItems.firstOrNull { it.id == effectiveItemId }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .testTag("archive_two_pane")
        ) {
            Box(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight()
            ) {
                ArchiveScreen(
                    itemsState = itemsState,
                    enrichingItemIds = enrichingIds,
                    semanticIndexStatus = semanticIndexStatus,
                    onHybridSearch = { q, list -> viewModel.searchArchiveHybrid(q, list) },
                    onBack = onBack,
                    onOpenItem = onSelectTabletItemId,
                    onOpenCapture = onOpenCapture,
                    allProjects = allProjects,
                    smartCategories = allSmartCategories,
                    reviewQueueItems = reviewQueueItems,
                    autoClassificationStatus = autoClassificationStatus,
                    onBulkBookmark = { ids, bookmarked -> viewModel.bulkBookmarkItems(ids, bookmarked) },
                    onBulkPinToProject = { proj, ids -> viewModel.bulkPinItemsToProject(proj, ids) },
                    onBulkAssignCategory = { ids, cat -> viewModel.bulkAssignCategory(ids, cat) },
                    onBulkDelete = { ids ->
                        viewModel.requestDeleteItems(ids) {
                            if (selectedTabletItemId in ids) onSelectTabletItemId(null)
                        }
                    },
                    onAcceptReview = { item -> viewModel.acceptClassificationReview(item) },
                    onAcceptAllReviews = { viewModel.acceptAllReviewSuggestions() },
                    onDismissReview = { item -> viewModel.dismissClassificationReview(item) },
                    onUpdateItemClassification = { item, cat, newName, intent, proj ->
                        viewModel.updateItemClassificationManual(item, cat, newName, intent, proj)
                    },
                    initialQuery = routeQuery,
                    onConsumeInitialQuery = { onUpdateRouteQuery("") },
                    initialCategoryId = routeCategoryId,
                    onConsumeInitialCategoryId = { onUpdateRouteCategoryId(null) },
                    initialEntity = routeEntity,
                    onConsumeInitialEntity = { onUpdateRouteEntity(null) },
                    entityCatalog = entityCatalog,
                    onAskWorldAboutEntity = onOpenEntityInChat,
                    initialOpenReview = routeOpenReview,
                    onConsumeInitialOpenReview = onConsumeRouteOpenReview,
                    selectedItemId = effectiveItemId,
                    showBackButton = true
                )
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
            Box(
                modifier = Modifier
                    .weight(0.58f)
                    .fillMaxHeight()
            ) {
                if (selectedItem != null) {
                    val selectedInsights by remember(selectedItem.id) {
                        viewModel.observeItemInsights(selectedItem.id)
                    }.collectAsStateWithLifecycle(ItemDetailInsightsUiState())
                    ItemDetailScreen(
                        item = selectedItem,
                        allItems = allItems,
                        allProjects = allProjects,
                        isEnriching = selectedItem.id in enrichingIds,
                        onBack = { onSelectTabletItemId(null) },
                        onToggleBookmark = { viewModel.toggleBookmark(it) },
                        onReEnrich = { viewModel.reEnrichItem(it) },
                        onUpdateWhisper = { target, w -> viewModel.updateWhisperAndReEnrich(target, w) },
                        onUpdateMemoryDetails = { target, title, rawText, rawUrl, whisper, concepts ->
                            viewModel.updateMemoryDetails(
                                item = target,
                                newTitle = title,
                                newRawText = rawText,
                                newRawUrl = rawUrl,
                                newWhisper = whisper,
                                newConcepts = concepts
                            )
                        },
                        onDeleteItem = { id ->
                            viewModel.deleteItem(id) {
                                if (selectedTabletItemId == id) {
                                    onSelectTabletItemId(null)
                                }
                            }
                        },
                        onOpenRelatedItem = onSelectTabletItemId,
                        onOpenProject = onOpenProjectInTwoPane,
                        onPinToProject = { proj, targetId -> viewModel.togglePinItemInProject(proj, targetId) },
                        onAskAboutItem = { target ->
                            onOpenSeededChat(
                                "Looking at \"${target.title}\" and everything else in my archive, what unexpected connections, next steps, or creative builds does it spark?",
                                listOf(target.id),
                                target.title.take(36)
                            )
                        },
                        onConceptClick = { concept -> onUpdateRouteQuery(concept.trim()) },
                        smartCategories = allSmartCategories,
                        onCategoryClick = { cid -> onUpdateRouteCategoryId(cid) },
                        onAcceptClassification = { target -> viewModel.acceptClassificationReview(target) },
                        onDismissClassification = { target -> viewModel.dismissClassificationReview(target) },
                        onUpdateClassification = { target, cat, newName, intent, proj ->
                            viewModel.updateItemClassificationManual(target, cat, newName, intent, proj)
                        },
                        insightsState = selectedInsights,
                        onEntityClick = { entity -> onUpdateRouteEntity(entity.trim()) },
                        onCompareInChat = onCompareInChat,
                        showBackButton = false
                    )
                } else {
                    TwoPaneEmptyPlaceholder(
                        icon = Icons.Outlined.AutoAwesome,
                        title = stringResource(R.string.two_pane_select_memory_title),
                        subtitle = stringResource(R.string.two_pane_select_memory_subtitle)
                    )
                }
            }
        }
    } else {
        ArchiveScreen(
            itemsState = itemsState,
            enrichingItemIds = enrichingIds,
            semanticIndexStatus = semanticIndexStatus,
            onHybridSearch = { q, list -> viewModel.searchArchiveHybrid(q, list) },
            onBack = onBack,
            onOpenItem = onOpenItemPhone,
            onOpenCapture = onOpenCapture,
            allProjects = allProjects,
            smartCategories = allSmartCategories,
            reviewQueueItems = reviewQueueItems,
            autoClassificationStatus = autoClassificationStatus,
            onBulkBookmark = { ids, bookmarked -> viewModel.bulkBookmarkItems(ids, bookmarked) },
            onBulkPinToProject = { proj, ids -> viewModel.bulkPinItemsToProject(proj, ids) },
            onBulkAssignCategory = { ids, cat -> viewModel.bulkAssignCategory(ids, cat) },
            onBulkDelete = { ids -> viewModel.requestDeleteItems(ids) },
            onAcceptReview = { item -> viewModel.acceptClassificationReview(item) },
            onAcceptAllReviews = { viewModel.acceptAllReviewSuggestions() },
            onDismissReview = { item -> viewModel.dismissClassificationReview(item) },
            onUpdateItemClassification = { item, cat, newName, intent, proj ->
                viewModel.updateItemClassificationManual(item, cat, newName, intent, proj)
            },
            initialQuery = routeQuery,
            onConsumeInitialQuery = { onUpdateRouteQuery("") },
            initialCategoryId = routeCategoryId,
            onConsumeInitialCategoryId = { onUpdateRouteCategoryId(null) },
            initialEntity = routeEntity,
            onConsumeInitialEntity = { onUpdateRouteEntity(null) },
            entityCatalog = entityCatalog,
            onAskWorldAboutEntity = onOpenEntityInChat,
            initialOpenReview = routeOpenReview,
            onConsumeInitialOpenReview = onConsumeRouteOpenReview
        )
    }
}

@Composable
internal fun TwoPaneEmptyPlaceholder(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
