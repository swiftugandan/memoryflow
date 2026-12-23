package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.text.style.TextOverflow
import com.example.R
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
import com.example.ui.components.SmartClusterCard
import com.example.ui.components.clusterIconFor
import com.example.ui.components.intentIconFor
import com.example.ui.theme.LocalMemoryFlowColors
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
    val extColors = LocalMemoryFlowColors.current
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
        if (activeEntity.isNullOrBlank()) {
            base
        } else {
            EntityIndexEngine.filterArchiveByEntity(activeEntity, base)
        }
    }

    // Prune any selected IDs that were deleted
    LaunchedEffect(allItems) {
        val validIds = allItems.map { it.id }.toSet()
        val pruned = selectedIds.filter { it in validIds }.toSet()
        if (pruned != selectedIds) {
            selectedIds = pruned
            if (pruned.isEmpty()) selectionMode = false
        }
    }

    // Immediate lexical projection while typing, upgraded smoothly to Hybrid Vector + BM25 RRF after 180ms debounce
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
        if (next.isEmpty()) {
            selectionMode = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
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
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("archive_bulk_action_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { showBulkProjectPicker = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("archive_bulk_pin_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_pin_to_project), maxLines = 1)
                        }
                        if (smartCategories.isNotEmpty()) {
                            FilledTonalButton(
                                onClick = { showBulkClusterPicker = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("archive_bulk_cluster_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Category,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_move_cluster), maxLines = 1)
                            }
                        }
                        IconButton(
                            onClick = {
                                val ids = selectedIds.toList()
                                val selectedItems = allItems.filter { it.id in selectedIds }
                                val targetState = selectedItems.any { !it.bookmarked }
                                onBulkBookmark(ids, targetState)
                                selectionMode = false
                                selectedIds = emptySet()
                            },
                            modifier = Modifier.testTag("archive_bulk_bookmark_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkBorder,
                                contentDescription = stringResource(R.string.action_bookmark_selected)
                            )
                        }
                        IconButton(
                            onClick = {
                                val ids = selectedIds.toList()
                                selectionMode = false
                                selectedIds = emptySet()
                                onBulkDelete(ids)
                            },
                            modifier = Modifier.testTag("archive_bulk_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("archive_selection_header"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                selectionMode = false
                                selectedIds = emptySet()
                            },
                            modifier = Modifier.testTag("archive_selection_close")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_close)
                            )
                        }
                        Text(
                            text = stringResource(R.string.archive_selected_count, selectedIds.size),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        val allVisibleSelected = displayedHits.isNotEmpty() &&
                            displayedHits.all { it.item.id in selectedIds }
                        TextButton(
                            onClick = {
                                selectedIds = if (allVisibleSelected) {
                                    emptySet()
                                } else {
                                    displayedHits.map { it.item.id }.toSet()
                                }
                            },
                            modifier = Modifier.testTag("archive_select_all_button")
                        ) {
                            Text(
                                if (allVisibleSelected) {
                                    stringResource(R.string.action_clear_selection)
                                } else {
                                    stringResource(R.string.action_select_all)
                                }
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (showBackButton) 8.dp else 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showBackButton) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("archive_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Memory Archive (${allItems.size})",
                                style = MaterialTheme.typography.titleLarge
                            )
                            if (semanticIndexStatus.isVectorSearchReady) {
                                Text(
                                    text = "${stringResource(R.string.label_hybrid_search_active)} • ${semanticIndexStatus.indexedCount} indexed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (allItems.isNotEmpty()) {
                            TextButton(
                                onClick = { selectionMode = true },
                                modifier = Modifier.testTag("archive_select_mode_button")
                            ) {
                                Text(stringResource(R.string.action_select))
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .testTag("archive_search_input"),
                    placeholder = { Text("Search by meaning, concept, or whisper...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    )
                )

                Spacer(Modifier.height(10.dp))

                // Subtle auto-classification progress or Review Suggestions banner
                if (autoClassificationStatus.isRunning) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .testTag("archive_auto_classify_progress_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = autoClassificationStatus.stageLabel
                                    ?: stringResource(R.string.classification_running_label),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                } else if (reviewQueueItems.isNotEmpty()) {
                    Surface(
                        onClick = { showReviewSheet = true },
                        shape = RoundedCornerShape(16.dp),
                        color = extColors.insightBannerBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 20.dp)
                            .testTag("archive_review_queue_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                tint = extColors.amberAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.classification_review_banner, reviewQueueItems.size),
                                style = MaterialTheme.typography.labelLarge,
                                color = extColors.insightBannerFg,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = stringResource(R.string.action_review),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // Emergent Smart Clusters carousel
                if (orderedCategories.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("archive_smart_clusters_carousel")
                    ) {
                        item {
                            Surface(
                                onClick = { selectedCategoryId = null },
                                shape = RoundedCornerShape(18.dp),
                                color = if (selectedCategoryId == null) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = if (selectedCategoryId == null) {
                                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                } else null,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("smart_cluster_card_all")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.label_all_clusters),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selectedCategoryId == null) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Text(
                                        text = "${allItems.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        items(orderedCategories, key = { it.id }) { category ->
                            SmartClusterCard(
                                category = category,
                                itemCount = categoryCounts[category.id] ?: 0,
                                selected = selectedCategoryId == category.id,
                                onClick = {
                                    selectedCategoryId = if (selectedCategoryId == category.id) null else category.id
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // Intent + Format filter chips
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedType == null &&
                                !bookmarkedOnly &&
                                selectedIntent == null &&
                                selectedCategoryId == null &&
                                selectedEntity == null,
                            onClick = {
                                selectedType = null
                                bookmarkedOnly = false
                                selectedIntent = null
                                selectedCategoryId = null
                                selectedEntity = null
                            },
                            label = { Text("All") }
                        )
                    }
                    if (entityCatalog.isNotEmpty() || selectedEntity != null) {
                        item {
                            val activeLabel = activeEntitySummary?.displayName ?: selectedEntity
                            FilterChip(
                                selected = selectedEntity != null,
                                onClick = { showEntityDirectory = true },
                                label = {
                                    Text(
                                        text = if (activeLabel != null) {
                                            stringResource(R.string.archive_entities_chip_selected, activeLabel)
                                        } else {
                                            stringResource(R.string.archive_entities_chip_label)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Hub,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("archive_entity_filter_chip")
                            )
                        }
                    }
                    item {
                        FilterChip(
                            selected = bookmarkedOnly,
                            onClick = { bookmarkedOnly = !bookmarkedOnly },
                            label = { Text("Saved") },
                            leadingIcon = {
                                Icon(Icons.Outlined.BookmarkBorder, contentDescription = null)
                            }
                        )
                    }
                    items(MemoryIntent.entries) { intent ->
                        FilterChip(
                            selected = selectedIntent == intent,
                            onClick = { selectedIntent = if (selectedIntent == intent) null else intent },
                            label = { Text(intent.label) },
                            leadingIcon = {
                                Icon(
                                    imageVector = intentIconFor(intent),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("archive_intent_chip_${intent.value}")
                        )
                    }
                    items(CaptureType.entries) { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = if (selectedType == type) null else type },
                            label = { Text(type.label) }
                        )
                    }
                }

                // Active Entity Context Banner
                val currentEntity = selectedEntity
                if (!currentEntity.isNullOrBlank()) {
                    val entityDisplay = activeEntitySummary?.displayName ?: currentEntity
                    val clusterCount = activeEntitySummary?.clusterIds?.size ?: 0
                    val matchCount = filteredBase.size
                    val bannerSubtitle = if (clusterCount >= 2) {
                        stringResource(
                            R.string.archive_entity_banner_subtitle_bridge,
                            matchCount,
                            clusterCount
                        )
                    } else {
                        stringResource(R.string.archive_entity_banner_subtitle_single, matchCount)
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = extColors.clusterSlateBg,
                        border = BorderStroke(1.dp, extColors.clusterSlateFg.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .testTag("archive_entity_context_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Hub,
                                contentDescription = null,
                                tint = extColors.clusterSlateFg,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entityDisplay,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = extColors.clusterSlateFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = bannerSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extColors.clusterSlateFg.copy(alpha = 0.82f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    onAskWorldAboutEntity(
                                        entityDisplay,
                                        filteredBase.take(8).map { it.id }
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("archive_entity_banner_ask_world")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GraphicEq,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.archive_entity_banner_ask_world),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                            IconButton(
                                onClick = { selectedEntity = null },
                                modifier = Modifier.testTag("archive_entity_banner_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.cd_clear_entity_filter),
                                    tint = extColors.clusterSlateFg,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                when (itemsState) {
                    is UiState.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }

                    is UiState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp)
                        ) {
                            Text(
                                text = itemsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }

                    is UiState.Success -> {
                        if (displayedHits.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (allItems.isEmpty()) {
                                        "Nothing saved yet. Tap + to capture your first link, screenshot, or thought."
                                    } else {
                                        "No memories match your filter."
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(displayedHits, key = { it.item.id }) { hit ->
                                    val isBulkChecked = hit.item.id in selectedIds
                                    val isSelected = (selectedItemId != null && hit.item.id == selectedItemId) || isBulkChecked
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (hit.isSemanticOnly && query.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier
                                                    .padding(start = 6.dp)
                                                    .testTag("archive_semantic_badge_${hit.item.id}")
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.AutoAwesome,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text = stringResource(R.string.label_related_by_meaning),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                                    )
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(22.dp),
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                            } else {
                                                MaterialTheme.colorScheme.background
                                            },
                                            border = if (isSelected) {
                                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                            } else null
                                        ) {
                                            RecentFindRow(
                                                item = hit.item,
                                                isEnriching = hit.item.id in enrichingItemIds,
                                                isChecked = if (selectionMode) isBulkChecked else null,
                                                smartCategoriesById = categoriesById,
                                                onLongClick = {
                                                    if (!selectionMode) {
                                                        selectionMode = true
                                                        selectedIds = setOf(hit.item.id)
                                                    } else {
                                                        toggleSelectItem(hit.item.id)
                                                    }
                                                },
                                                onClick = {
                                                    if (selectionMode) {
                                                        toggleSelectItem(hit.item.id)
                                                    } else {
                                                        onOpenItem(hit.item.id)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulkProjectPicker) {
        AlertDialog(
            onDismissRequest = { showBulkProjectPicker = false },
            title = { Text("Pin ${selectedIds.size} memories to Project") },
            text = {
                if (allProjects.isEmpty()) {
                    Text("Create a project in the Projects tab first, then pin memories directly to it.")
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allProjects.forEach { project ->
                            Surface(
                                onClick = {
                                    onBulkPinToProject(project, selectedIds.toList())
                                    showBulkProjectPicker = false
                                    selectionMode = false
                                    selectedIds = emptySet()
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = project.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Pin",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkProjectPicker = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    if (showBulkClusterPicker) {
        AlertDialog(
            onDismissRequest = { showBulkClusterPicker = false },
            title = { Text("Move ${selectedIds.size} memories to Cluster") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    orderedCategories.forEach { category ->
                        Surface(
                            onClick = {
                                onBulkAssignCategory(selectedIds.toList(), category)
                                showBulkClusterPicker = false
                                selectionMode = false
                                selectedIds = emptySet()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = clusterIconFor(category.iconKeyEnum()),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = category.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "Move",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkClusterPicker = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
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
