package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ItemDetailInsightsUiState
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.ui.components.EditClassificationDialog
import com.example.ui.components.EntityChipsRow
import com.example.ui.components.clusterContainerAndContentColors
import com.example.ui.components.clusterIconFor
import com.example.ui.components.formatRelativeEra
import com.example.ui.components.intentIconFor
import com.example.ui.screens.itemdetail.AddToProjectDialog
import com.example.ui.screens.itemdetail.DeleteMemoryConfirmDialog
import com.example.ui.screens.itemdetail.EditMemoryDialog
import com.example.ui.screens.itemdetail.EditWhisperDialog
import com.example.ui.screens.itemdetail.FullImageLightboxDialog
import com.example.ui.screens.itemdetail.ItemDetailHeroHeader
import com.example.ui.screens.itemdetail.ItemDetailRelatedSection
import com.example.ui.theme.LocalMemoryFlowColors

@OptIn(ExperimentalLayoutApi::class)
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
    val extColors = LocalMemoryFlowColors.current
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
    val hasVisualPreview = localHighResFile != null || !item.imageBase64Thumbnail.isNullOrBlank() || !item.imageUrl.isNullOrBlank()

    val itemsById = remember(allItems) { allItems.associateBy { it.id } }
    val relatedPairs = remember(item.id, item.relatedItemIds, item.relatedBridges, allItems, itemsById) {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<Pair<MemoryItem, String>>()
        // Forward bridges
        item.relatedItemIds.forEachIndexed { idx, id ->
            val target = itemsById[id]
            if (target != null && seen.add(id)) {
                result.add(target to item.relatedBridges.getOrNull(idx).orEmpty())
            }
        }
        // Reverse bridges (newer items that bridged back to this memory)
        allItems.forEach { candidate ->
            if (candidate.id != item.id && item.id in candidate.relatedItemIds && seen.add(candidate.id)) {
                val idx = candidate.relatedItemIds.indexOf(item.id)
                val bridge = candidate.relatedBridges.getOrNull(idx).orEmpty()
                result.add(candidate to bridge)
            }
        }
        result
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
            // Hero Image Banner + top overlay actions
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

            // Title, metadata & concept pills
            item {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Saved ${formatRelativeEra(item.createdAt)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!item.sourceDomain.isNullOrBlank()) {
                            Text(
                                text = "• ${item.sourceDomain}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Auto-classification pills (Cluster + Intent + Edit)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val clusterName = matchedCategory?.name ?: item.categoryName?.takeIf { it.isNotBlank() }
                        if (clusterName != null) {
                            val (cBg, cFg) = clusterContainerAndContentColors(
                                matchedCategory?.colorTokenEnum() ?: ClusterColorToken.SLATE
                            )
                            AssistChip(
                                onClick = {
                                    val cid = matchedCategory?.id ?: item.categoryId
                                    if (!cid.isNullOrBlank()) {
                                        onCategoryClick(cid)
                                    } else {
                                        showClassificationEditor = true
                                    }
                                },
                                label = { Text(clusterName) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = clusterIconFor(matchedCategory?.iconKeyEnum() ?: ClusterIconKey.SPARKLES),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = cBg,
                                    labelColor = cFg,
                                    leadingIconContentColor = cFg
                                ),
                                border = null,
                                modifier = Modifier.testTag("item_detail_cluster_chip")
                            )
                        }
                        item.intentEnum()?.let { intent ->
                            AssistChip(
                                onClick = { showClassificationEditor = true },
                                label = { Text(intent.label) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = intentIconFor(intent),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                ),
                                border = null,
                                modifier = Modifier.testTag("item_detail_intent_chip")
                            )
                        }
                        AssistChip(
                            onClick = { showClassificationEditor = true },
                            label = {
                                Text(
                                    if (clusterName == null && item.intentEnum() == null) {
                                        "Classify"
                                    } else {
                                        "Adjust"
                                    }
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.testTag("item_detail_adjust_classification_chip")
                        )
                    }

                    if (item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = extColors.insightBannerBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("item_detail_review_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Confirm AI classification?",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = extColors.insightBannerFg,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onAcceptClassification(item) },
                                    modifier = Modifier.testTag("item_detail_confirm_classification_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_confirm))
                                }
                                TextButton(
                                    onClick = { showClassificationEditor = true },
                                    modifier = Modifier.testTag("item_detail_change_classification_btn")
                                ) {
                                    Text(stringResource(R.string.action_adjust))
                                }
                            }
                        }
                    }

                    if (!item.rawUrl.isNullOrBlank()) {
                        val safeUri = remember(item.rawUrl) {
                            runCatching { Uri.parse(item.rawUrl) }.getOrNull()?.takeIf { uri ->
                                uri.scheme.equals("http", ignoreCase = true) ||
                                    uri.scheme.equals("https", ignoreCase = true)
                            }
                        }
                        if (safeUri != null) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, safeUri))
                                    }
                                },
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = item.sourceDomain ?: "Open original link",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (item.concepts.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            item.concepts.forEach { concept ->
                                val exploreDesc = stringResource(R.string.cd_explore_concept, concept)
                                AssistChip(
                                    onClick = { onConceptClick(concept) },
                                    label = {
                                        Text(
                                            text = concept,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = extColors.softSurface,
                                        labelColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    border = null,
                                    modifier = Modifier
                                        .semantics { contentDescription = exploreDesc }
                                        .testTag("item_concept_chip_$concept")
                                )
                            }
                        }
                    }

                    if (insightsState.entityChips.isNotEmpty()) {
                        EntityChipsRow(
                            entities = insightsState.entityChips,
                            onEntityClick = onEntityClick
                        )
                    }
                }
            }

            if (item.enrichmentStatusEnum() == EnrichmentStatus.FAILED && !isEnriching) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "AI enrichment didn't finish. Retry to extract nuggets and bridges.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { onReEnrich(item) }) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }

            // The "Why" Whisper card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = extColors.insightBannerBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lightbulb,
                            contentDescription = null,
                            tint = extColors.amberAccent,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Why you saved this",
                                style = MaterialTheme.typography.labelMedium,
                                color = extColors.insightBannerFg
                            )
                            Text(
                                text = item.userWhisper?.takeIf { it.isNotBlank() }
                                    ?: "Add a quick 1-line whisper so AI bridges this accurately.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = extColors.insightBannerFg
                            )
                        }
                        IconButton(
                            onClick = { showWhisperEditor = true },
                            modifier = Modifier.testTag("item_edit_whisper_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "Edit Why whisper",
                                tint = extColors.insightBannerFg
                            )
                        }
                    }
                }
            }

            // AI Summary + Aesthetic Vibe
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Silent Librarian Summary",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Text(
                            text = item.aiSummary.ifBlank { "Enrichment pending..." },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (!item.aestheticOrTone.isNullOrBlank()) {
                            Text(
                                text = "Tone & Vibe: ${item.aestheticOrTone}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Chunked Key Nuggets
            if (item.nuggets.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Key Takeaways",
                                style = MaterialTheme.typography.titleSmall
                            )
                            item.nuggets.forEach { nugget ->
                                Text(
                                    text = "• $nugget",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Archived Extracted Text (Link-rot defense)
            if (!item.rawText.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Archived Snapshot",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { showFullArchivedText = !showFullArchivedText }) {
                                    Text(if (showFullArchivedText) "Collapse" else "Read")
                                }
                            }
                            Text(
                                text = item.rawText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (showFullArchivedText) 120 else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Related to (Auto-Bridged items & Projects)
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
