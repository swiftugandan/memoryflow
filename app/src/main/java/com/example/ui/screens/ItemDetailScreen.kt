package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.ai.ConnectionSignalEvaluator
import com.example.ai.ItemDetailInsightsUiState
import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.ui.components.EditClassificationDialog
import com.example.ui.components.LocalMemoryThumbnailLoader
import com.example.ui.screens.itemdetail.AddToProjectDialog
import com.example.ui.screens.itemdetail.DeleteMemoryConfirmDialog
import com.example.ui.screens.itemdetail.EditMemoryDialog
import com.example.ui.screens.itemdetail.EditWhisperDialog
import com.example.ui.screens.itemdetail.FullImageLightboxDialog
import com.example.ui.screens.itemdetail.ItemArchivedSnapshotCard
import com.example.ui.screens.itemdetail.ItemDetailHeaderMetaSection
import com.example.ui.screens.itemdetail.ItemDetailHeroHeader
import com.example.ui.screens.itemdetail.ItemDetailRelatedSection
import com.example.ui.screens.itemdetail.ItemEnrichmentFailedBanner
import com.example.ui.screens.itemdetail.ItemNuggetsCard
import com.example.ui.screens.itemdetail.ItemSummaryCard
import com.example.ui.screens.itemdetail.ItemWhyWhisperCard

@Composable
fun ItemDetailScreen(
    item: MemoryItem?,
    allItems: List<MemoryItem>,
    allProjects: List<ProjectLens>,
    isEnriching: Boolean,
    onBack: () -> Unit,
    onToggleBookmark: (MemoryItem) -> Unit,
    onReEnrich: (MemoryItem) -> Unit,
    onUpdateWhisper: (MemoryItem, String) -> Unit,
    onUpdateMemoryDetails: (
        item: MemoryItem,
        title: String,
        rawText: String,
        rawUrl: String,
        whisper: String,
        concepts: List<String>
    ) -> Unit = { _, _, _, _, _, _ -> },
    onDeleteItem: (String) -> Unit,
    onOpenRelatedItem: (String) -> Unit,
    onOpenProject: (String) -> Unit,
    onPinToProject: (ProjectLens, String) -> Unit,
    onAskAboutItem: (MemoryItem) -> Unit,
    onConceptClick: (String) -> Unit = {},
    smartCategories: List<SmartCategory> = emptyList(),
    onCategoryClick: (String) -> Unit = {},
    onAcceptClassification: (MemoryItem) -> Unit = {},
    onDismissClassification: (MemoryItem) -> Unit = {},
    onUpdateClassification: (
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens?
    ) -> Unit = { _, _, _, _, _ -> },
    insightsState: ItemDetailInsightsUiState = ItemDetailInsightsUiState(),
    onEntityClick: (String) -> Unit = {},
    onCompareInChat: (MemoryItem, MemoryItem) -> Unit = { _, _ -> },
    showBackButton: Boolean = true
) {
    if (item == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Memory not found", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onBack) { Text("Back") }
            }
        }
        return
    }

    val context = LocalContext.current
    var showProjectPicker by remember { mutableStateOf(false) }
    var showWhisperEditor by remember { mutableStateOf(false) }
    var showMemoryEditor by remember { mutableStateOf(false) }
    var showClassificationEditor by remember { mutableStateOf(false) }
    var showFullArchivedText by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showFullImage by remember { mutableStateOf(false) }
    val localHighResFile = remember(item.id, item.userId) {
        if (item.userId.isNotBlank() && item.id.isNotBlank()) {
            HighResImageStore.getExistingImageFile(context, item.userId, item.id)
        } else null
    }
    val hasImmediateVisual = localHighResFile != null ||
        !item.imageBase64Thumbnail.isNullOrBlank() ||
        !item.imageUrl.isNullOrBlank() ||
        item.captureTypeEnum() == CaptureType.IMAGE
    val thumbnailLoader = LocalMemoryThumbnailLoader.current
    val hasCachedOrRemoteDocThumb by produceState(
        initialValue = false,
        key1 = item.id,
        key2 = hasImmediateVisual
    ) {
        if (hasImmediateVisual || item.captureTypeEnum() != CaptureType.DOCUMENT || item.id.isBlank()) {
            value = false
            return@produceState
        }
        val bmp = thumbnailLoader.loadThumbnail(
            context = context,
            userId = item.userId,
            itemId = item.id,
            inlineBase64 = item.imageBase64Thumbnail,
            allowRemoteFetch = true
        )
        value = bmp != null
    }
    val hasVisualPreview = hasImmediateVisual || hasCachedOrRemoteDocThumb

    val itemsById = remember(allItems) { allItems.associateBy { it.id } }
    val relatedPairs = remember(item.id, item.relatedItemIds, item.relatedBridges, allItems, itemsById) {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<Pair<MemoryItem, String>>()
        item.relatedItemIds.forEachIndexed { idx, id ->
            val target = itemsById[id]
            val rawBridge = item.relatedBridges.getOrNull(idx).orEmpty().trim()
            val cleanedBridge = if (ConnectionSignalEvaluator.isGenericFillerRationale(rawBridge)) "" else rawBridge
            if (target != null &&
                target.id != item.id &&
                ConnectionSignalEvaluator.isSubstantiveForConnections(target) &&
                !ConnectionSignalEvaluator.isLikelyDuplicate(item, target, cosine = null) &&
                seen.add(id)
            ) {
                result.add(target to cleanedBridge)
            }
        }
        allItems.forEach { candidate ->
            if (candidate.id != item.id &&
                item.id in candidate.relatedItemIds &&
                ConnectionSignalEvaluator.isSubstantiveForConnections(candidate) &&
                !ConnectionSignalEvaluator.isLikelyDuplicate(item, candidate, cosine = null) &&
                seen.add(candidate.id)
            ) {
                val idx = candidate.relatedItemIds.indexOf(item.id)
                val rawBridge = candidate.relatedBridges.getOrNull(idx).orEmpty().trim()
                val cleanedBridge = if (ConnectionSignalEvaluator.isGenericFillerRationale(rawBridge)) "" else rawBridge
                result.add(candidate to cleanedBridge)
            }
        }
        result.take(5)
    }
    val linkedProjects = remember(allProjects, item.id) {
        allProjects.filter { item.id in it.pinnedItemIds || item.id in it.matchedItemIds }
    }
    val matchedCategory = remember(smartCategories, item.categoryId) {
        item.categoryId?.let { cid -> smartCategories.firstOrNull { it.id == cid } }
    }
    val suggestedProject = remember(allProjects, linkedProjects, item.suggestedProjectId) {
        val pid = item.suggestedProjectId?.takeIf { it.isNotBlank() } ?: return@remember null
        val linkedIds = linkedProjects.map { it.id }.toSet()
        allProjects.firstOrNull { it.id == pid && it.id !in linkedIds }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                ItemDetailHeroHeader(
                    item = item,
                    hasVisualPreview = hasVisualPreview,
                    isEnriching = isEnriching,
                    showBackButton = showBackButton,
                    onOpenFullImage = { showFullImage = true },
                    onBack = onBack,
                    onEditDetails = { showMemoryEditor = true },
                    onToggleBookmark = { onToggleBookmark(item) },
                    onReEnrich = { onReEnrich(item) },
                    onRequestDelete = { showDeleteConfirm = true }
                )
            }

            item {
                ItemDetailHeaderMetaSection(
                    item = item,
                    matchedCategory = matchedCategory,
                    insightsState = insightsState,
                    onCategoryClick = onCategoryClick,
                    onOpenClassificationEditor = { showClassificationEditor = true },
                    onAcceptClassification = { onAcceptClassification(item) },
                    onConceptClick = onConceptClick,
                    onEntityClick = onEntityClick
                )
            }

            if (item.enrichmentStatusEnum() == EnrichmentStatus.FAILED && !isEnriching) {
                item {
                    ItemEnrichmentFailedBanner(onRetry = { onReEnrich(item) })
                }
            }

            item {
                ItemWhyWhisperCard(
                    userWhisper = item.userWhisper,
                    onEditWhisper = { showWhisperEditor = true }
                )
            }

            item {
                ItemSummaryCard(
                    aiSummary = item.aiSummary,
                    aestheticOrTone = item.aestheticOrTone
                )
            }

            if (item.nuggets.isNotEmpty()) {
                item {
                    ItemNuggetsCard(nuggets = item.nuggets)
                }
            }

            if (!item.rawText.isNullOrBlank()) {
                item {
                    ItemArchivedSnapshotCard(
                        rawText = item.rawText,
                        expanded = showFullArchivedText,
                        onToggleExpanded = { showFullArchivedText = !showFullArchivedText }
                    )
                }
            }

            item {
                ItemDetailRelatedSection(
                    item = item,
                    suggestedProject = suggestedProject,
                    linkedProjects = linkedProjects,
                    relatedPairs = relatedPairs,
                    insightsState = insightsState,
                    onAcceptClassification = onAcceptClassification,
                    onDismissClassification = onDismissClassification,
                    onOpenProject = onOpenProject,
                    onOpenRelatedItem = onOpenRelatedItem,
                    onCompareInChat = onCompareInChat,
                    onAddToProject = { showProjectPicker = true },
                    onAskAboutItem = onAskAboutItem
                )
            }
        }
    }

    if (showProjectPicker) {
        AddToProjectDialog(
            itemId = item.id,
            allProjects = allProjects,
            onPinToProject = onPinToProject,
            onDismiss = { showProjectPicker = false }
        )
    }

    if (showWhisperEditor) {
        EditWhisperDialog(
            currentWhisper = item.userWhisper,
            onSave = { draftWhisper ->
                showWhisperEditor = false
                onUpdateWhisper(item, draftWhisper)
            },
            onDismiss = { showWhisperEditor = false }
        )
    }

    if (showMemoryEditor) {
        EditMemoryDialog(
            item = item,
            onDismiss = { showMemoryEditor = false },
            onSave = { title, body, url, whisper, concepts ->
                showMemoryEditor = false
                onUpdateMemoryDetails(item, title, body, url, whisper, concepts)
            }
        )
    }

    if (showClassificationEditor) {
        EditClassificationDialog(
            item = item,
            smartCategories = smartCategories,
            allProjects = allProjects,
            onDismiss = { showClassificationEditor = false },
            onSave = { cat, newCatName, intent, project ->
                showClassificationEditor = false
                onUpdateClassification(item, cat, newCatName, intent, project)
            }
        )
    }

    if (showDeleteConfirm) {
        DeleteMemoryConfirmDialog(
            itemTitle = item.title,
            onConfirm = {
                showDeleteConfirm = false
                onDeleteItem(item.id)
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }

    if (showFullImage && hasVisualPreview) {
        FullImageLightboxDialog(
            item = item,
            localHighResFile = localHighResFile,
            onDismiss = { showFullImage = false }
        )
    }
}
