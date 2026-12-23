package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.EntityIndexEngine
import com.example.ai.EntitySummary
import com.example.ai.HybridSearchHit
import com.example.ai.LocalMemoryRetriever
import com.example.ai.SemanticIndexStatus
import com.example.data.AutoClassificationStatus
import com.example.data.CaptureType
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.ui.components.ClassificationReviewSheet
import com.example.ui.components.EntityDirectorySheet
import com.example.ui.screens.archive.ArchiveBulkActionBar
import com.example.ui.screens.archive.ArchiveClassificationBanner
import com.example.ui.screens.archive.ArchiveEntityContextBanner
import com.example.ui.screens.archive.ArchiveFilterChipsRow
import com.example.ui.screens.archive.ArchiveResultsList
import com.example.ui.screens.archive.ArchiveSearchField
import com.example.ui.screens.archive.ArchiveSelectionHeader
import com.example.ui.screens.archive.ArchiveSmartClustersCarousel
import com.example.ui.screens.archive.ArchiveTopHeader
import com.example.ui.screens.archive.BulkClusterPickerDialog
import com.example.ui.screens.archive.BulkProjectPickerDialog
import kotlinx.coroutines.delay

@Composable
fun ArchiveScreen(
    itemsState: UiState<List<MemoryItem>>,
    enrichingItemIds: Set<String>,
    semanticIndexStatus: SemanticIndexStatus,
    onHybridSearch: suspend (String, List<MemoryItem>) -> List<HybridSearchHit>,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenCapture: () -> Unit,
    allProjects: List<ProjectLens> = emptyList(),
    smartCategories: List<SmartCategory> = emptyList(),
    reviewQueueItems: List<MemoryItem> = emptyList(),
    autoClassificationStatus: AutoClassificationStatus = AutoClassificationStatus(),
    onBulkBookmark: (List<String>, Boolean) -> Unit = { _, _ -> },
    onBulkPinToProject: (ProjectLens, List<String>) -> Unit = { _, _ -> },
    onBulkAssignCategory: (List<String>, SmartCategory) -> Unit = { _, _ -> },
    onBulkDelete: (List<String>) -> Unit = {},
    onAcceptReview: (MemoryItem) -> Unit = {},
    onAcceptAllReviews: () -> Unit = {},
    onDismissReview: (MemoryItem) -> Unit = {},
    onUpdateItemClassification: (
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens?
    ) -> Unit = { _, _, _, _, _ -> },
    initialQuery: String = "",
    onConsumeInitialQuery: () -> Unit = {},
    initialCategoryId: String? = null,
    onConsumeInitialCategoryId: () -> Unit = {},
    initialEntity: String? = null,
    onConsumeInitialEntity: () -> Unit = {},
    entityCatalog: List<EntitySummary> = emptyList(),
    onAskWorldAboutEntity: (String, List<String>) -> Unit = { _, _ -> },
    initialOpenReview: Boolean = false,
    onConsumeInitialOpenReview: () -> Unit = {},
    selectedItemId: String? = null,
    showBackButton: Boolean = true
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<CaptureType?>(null) }
    var selectedCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedEntity by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedIntent by remember { mutableStateOf<MemoryIntent?>(null) }
    var bookmarkedOnly by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkProjectPicker by remember { mutableStateOf(false) }
    var showBulkClusterPicker by remember { mutableStateOf(false) }
    var showReviewSheet by remember { mutableStateOf(false) }
    var showEntityDirectory by remember { mutableStateOf(false) }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) {
            query = initialQuery
            selectedType = null
            selectedCategoryId = null
            selectedEntity = null
            selectedIntent = null
            bookmarkedOnly = false
            onConsumeInitialQuery()
        }
    }

    LaunchedEffect(initialCategoryId) {
        if (!initialCategoryId.isNullOrBlank()) {
            selectedCategoryId = initialCategoryId
            selectedType = null
            selectedEntity = null
            selectedIntent = null
            bookmarkedOnly = false
            onConsumeInitialCategoryId()
        }
    }

    LaunchedEffect(initialEntity) {
        if (!initialEntity.isNullOrBlank()) {
            selectedEntity = initialEntity.trim()
            query = ""
            selectedType = null
            selectedCategoryId = null
            selectedIntent = null
            bookmarkedOnly = false
            onConsumeInitialEntity()
        }
    }

    LaunchedEffect(initialOpenReview) {
        if (initialOpenReview) {
            showReviewSheet = true
            onConsumeInitialOpenReview()
        }
    }

    val allItems = (itemsState as? UiState.Success)?.data.orEmpty()
    val categoriesById = remember(smartCategories) { smartCategories.associateBy { it.id } }
    val categoryCounts = remember(allItems) {
        allItems.groupingBy { it.categoryId.orEmpty() }.eachCount()
    }
    val orderedCategories = remember(smartCategories, categoryCounts) {
        smartCategories.sortedByDescending { categoryCounts[it.id] ?: 0 }
    }
    val activeEntitySummary = remember(selectedEntity, entityCatalog) {
        val normKey = selectedEntity?.let { EntityIndexEngine.normalizeKey(it) }?.takeIf { it.isNotEmpty() }
            ?: return@remember null
        entityCatalog.firstOrNull { it.key == normKey }
    }

    val filteredBase = remember(
        allItems,
        selectedType,
        bookmarkedOnly,
        selectedCategoryId,
        selectedIntent,
        selectedEntity
    ) {
        val base = allItems.filter { item ->
            val matchesType = selectedType == null || item.captureTypeEnum() == selectedType
            val matchesBookmark = !bookmarkedOnly || item.bookmarked
            val matchesCategory = selectedCategoryId == null || item.categoryId == selectedCategoryId
            val matchesIntent = selectedIntent == null || item.intentEnum() == selectedIntent
            matchesType && matchesBookmark && matchesCategory && matchesIntent
        }
        val activeEntity = selectedEntity
        if (activeEntity.isNullOrBlank()) base
        else EntityIndexEngine.filterArchiveByEntity(activeEntity, base)
    }

    LaunchedEffect(allItems) {
        val validIds = allItems.map { it.id }.toSet()
        val pruned = selectedIds.filter { it in validIds }.toSet()
        if (pruned != selectedIds) {
            selectedIds = pruned
            if (pruned.isEmpty()) selectionMode = false
        }
    }

    val instantHits = remember(filteredBase, query) {
        LocalMemoryRetriever.rankSearch(query, filteredBase).map { item ->
            HybridSearchHit(
                item = item,
                rrfScore = 0.0,
                cosineSimilarity = null,
                lexicalMatched = true,
                isSemanticOnly = false
            )
        }
    }

    var hybridHits by remember { mutableStateOf<List<HybridSearchHit>?>(null) }

    LaunchedEffect(query, filteredBase, semanticIndexStatus.indexedCount) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            hybridHits = null
            return@LaunchedEffect
        }
        delay(180L)
        hybridHits = onHybridSearch(trimmed, filteredBase)
    }

    val displayedHits = if (query.isBlank()) instantHits else (hybridHits ?: instantHits)

    fun toggleSelectItem(id: String) {
        val next = if (id in selectedIds) selectedIds - id else selectedIds + id
        selectedIds = next
        if (next.isEmpty()) selectionMode = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (!selectionMode) {
                FloatingActionButton(
                    onClick = onOpenCapture,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.testTag("archive_capture_fab")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Capture new memory")
                }
            }
        },
        bottomBar = {
            if (selectionMode && selectedIds.isNotEmpty()) {
                ArchiveBulkActionBar(
                    hasSmartCategories = smartCategories.isNotEmpty(),
                    onPinToProject = { showBulkProjectPicker = true },
                    onMoveToCluster = { showBulkClusterPicker = true },
                    onToggleBookmark = {
                        val ids = selectedIds.toList()
                        val selectedItems = allItems.filter { it.id in selectedIds }
                        val targetState = selectedItems.any { !it.bookmarked }
                        onBulkBookmark(ids, targetState)
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    onDeleteSelected = {
                        val ids = selectedIds.toList()
                        selectionMode = false
                        selectedIds = emptySet()
                        onBulkDelete(ids)
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .statusBarsPadding()
            ) {
                if (selectionMode) {
                    val allVisibleSelected = displayedHits.isNotEmpty() &&
                        displayedHits.all { it.item.id in selectedIds }
                    ArchiveSelectionHeader(
                        selectedCount = selectedIds.size,
                        allVisibleSelected = allVisibleSelected,
                        onClose = {
                            selectionMode = false
                            selectedIds = emptySet()
                        },
                        onToggleSelectAll = {
                            selectedIds = if (allVisibleSelected) {
                                emptySet()
                            } else {
                                displayedHits.map { it.item.id }.toSet()
                            }
                        }
                    )
                } else {
                    ArchiveTopHeader(
                        totalCount = allItems.size,
                        semanticIndexStatus = semanticIndexStatus,
                        showBackButton = showBackButton,
                        onBack = onBack,
                        onEnterSelectionMode = { selectionMode = true }
                    )
                }

                ArchiveSearchField(
                    query = query,
                    onQueryChange = { query = it }
                )

                Spacer(Modifier.height(10.dp))

                ArchiveClassificationBanner(
                    autoClassificationStatus = autoClassificationStatus,
                    reviewQueueCount = reviewQueueItems.size,
                    onOpenReview = { showReviewSheet = true }
                )

                if (orderedCategories.isNotEmpty()) {
                    ArchiveSmartClustersCarousel(
                        orderedCategories = orderedCategories,
                        categoryCounts = categoryCounts,
                        totalItemCount = allItems.size,
                        selectedCategoryId = selectedCategoryId,
                        onSelectCategory = { selectedCategoryId = it }
                    )
                    Spacer(Modifier.height(8.dp))
                }

                ArchiveFilterChipsRow(
                    selectedType = selectedType,
                    bookmarkedOnly = bookmarkedOnly,
                    selectedIntent = selectedIntent,
                    selectedCategoryId = selectedCategoryId,
                    selectedEntity = selectedEntity,
                    activeEntitySummary = activeEntitySummary,
                    hasEntities = entityCatalog.isNotEmpty(),
                    onResetAllFilters = {
                        selectedType = null
                        bookmarkedOnly = false
                        selectedIntent = null
                        selectedCategoryId = null
                        selectedEntity = null
                    },
                    onOpenEntityDirectory = { showEntityDirectory = true },
                    onToggleBookmarked = { bookmarkedOnly = !bookmarkedOnly },
                    onSelectIntent = { selectedIntent = it },
                    onSelectType = { selectedType = it }
                )

                val currentEntity = selectedEntity
                if (!currentEntity.isNullOrBlank()) {
                    val entityDisplay = activeEntitySummary?.displayName ?: currentEntity
                    val clusterCount = activeEntitySummary?.clusterIds?.size ?: 0
                    Spacer(Modifier.height(8.dp))
                    ArchiveEntityContextBanner(
                        entityDisplay = entityDisplay,
                        clusterCount = clusterCount,
                        matchCount = filteredBase.size,
                        onAskWorld = {
                            onAskWorldAboutEntity(entityDisplay, filteredBase.take(8).map { it.id })
                        },
                        onClearEntity = { selectedEntity = null }
                    )
                }

                Spacer(Modifier.height(8.dp))

                ArchiveResultsList(
                    itemsState = itemsState,
                    allItemsEmpty = allItems.isEmpty(),
                    displayedHits = displayedHits,
                    query = query,
                    selectionMode = selectionMode,
                    selectedIds = selectedIds,
                    selectedItemId = selectedItemId,
                    enrichingItemIds = enrichingItemIds,
                    categoriesById = categoriesById,
                    onToggleSelectItem = ::toggleSelectItem,
                    onStartSelectionWith = { id ->
                        selectionMode = true
                        selectedIds = setOf(id)
                    },
                    onOpenItem = onOpenItem
                )
            }
        }
    }

    if (showBulkProjectPicker) {
        BulkProjectPickerDialog(
            selectedCount = selectedIds.size,
            allProjects = allProjects,
            onSelectProject = { project ->
                onBulkPinToProject(project, selectedIds.toList())
                showBulkProjectPicker = false
                selectionMode = false
                selectedIds = emptySet()
            },
            onDismiss = { showBulkProjectPicker = false }
        )
    }

    if (showBulkClusterPicker) {
        BulkClusterPickerDialog(
            selectedCount = selectedIds.size,
            orderedCategories = orderedCategories,
            onSelectCategory = { category ->
                onBulkAssignCategory(selectedIds.toList(), category)
                showBulkClusterPicker = false
                selectionMode = false
                selectedIds = emptySet()
            },
            onDismiss = { showBulkClusterPicker = false }
        )
    }

    if (showReviewSheet) {
        ClassificationReviewSheet(
            reviewItems = reviewQueueItems,
            smartCategories = orderedCategories,
            allProjects = allProjects,
            onAcceptItem = onAcceptReview,
            onAcceptAll = onAcceptAllReviews,
            onDismissItem = onDismissReview,
            onUpdateManual = onUpdateItemClassification,
            onOpenItem = onOpenItem,
            onClose = { showReviewSheet = false }
        )
    }

    if (showEntityDirectory) {
        EntityDirectorySheet(
            entities = entityCatalog,
            selectedEntityName = selectedEntity,
            onSelectEntity = { summary ->
                selectedEntity = summary.displayName
                showEntityDirectory = false
            },
            onDismiss = { showEntityDirectory = false }
        )
    }
}
