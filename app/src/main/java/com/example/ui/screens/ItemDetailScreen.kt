package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.ItemDetailInsightsUiState
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.ui.components.EditClassificationDialog
import com.example.ui.components.EntityChipsRow
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.NeighborhoodSection
import com.example.ui.components.clusterContainerAndContentColors
import com.example.ui.components.clusterIconFor
import com.example.ui.components.formatRelativeEra
import com.example.ui.components.intentIconFor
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
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .then(
                            if (hasVisualPreview) {
                                Modifier
                                    .testTag("item_hero_image")
                                    .clickable { showFullImage = true }
                            } else Modifier
                        )
                ) {
                    MemoryItemThumb(
                        item = item,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 0.dp,
                        preferHighRes = true
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showBackButton) {
                            OverlayCircleButton(
                                onClick = onBack,
                                contentDescription = stringResource(R.string.action_back),
                                tag = "item_detail_back"
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        OverlayCircleButton(
                            onClick = { showMemoryEditor = true },
                            contentDescription = stringResource(R.string.action_edit_memory),
                            tag = "item_edit_details_button"
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        OverlayCircleButton(
                            onClick = { onToggleBookmark(item) },
                            contentDescription = "Toggle bookmark",
                            tag = "item_bookmark_button"
                        ) {
                            Icon(
                                imageVector = if (item.bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        OverlayCircleButton(
                            onClick = { onReEnrich(item) },
                            contentDescription = "Re-analyze with AI",
                            tag = "item_reenrich_button"
                        ) {
                            if (isEnriching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        OverlayCircleButton(
                            onClick = { showDeleteConfirm = true },
                            contentDescription = "Delete item",
                            tag = "item_delete_button"
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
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
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Related to",
                        style = MaterialTheme.typography.titleLarge
                    )

                    if (linkedProjects.isEmpty() &&
                        relatedPairs.isEmpty() &&
                        suggestedProject == null &&
                        insightsState.neighborhood.isEmpty &&
                        !insightsState.isIndexing
                    ) {
                        Text(
                            text = "As you save more ideas and create projects, automatic semantic bridges appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (suggestedProject != null) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = extColors.insightBannerBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("item_detail_suggested_project_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = extColors.amberAccent
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Suggested Project • ${suggestedProject.title}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = extColors.insightBannerFg
                                        )
                                        if (!item.suggestedProjectReason.isNullOrBlank()) {
                                            Text(
                                                text = item.suggestedProjectReason,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = extColors.insightBannerFg.copy(alpha = 0.85f)
                                            )
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onAcceptClassification(item) },
                                        modifier = Modifier.testTag("item_detail_accept_project_suggestion")
                                    ) {
                                        Text(stringResource(R.string.action_link_project))
                                    }
                                    TextButton(
                                        onClick = { onDismissClassification(item) },
                                        modifier = Modifier.testTag("item_detail_dismiss_project_suggestion")
                                    ) {
                                        Text(stringResource(R.string.action_dismiss))
                                    }
                                }
                            }
                        }
                    }

                    linkedProjects.forEach { project ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onOpenProject(project.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = project.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "Project Lens • ${project.statusEnum().label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    relatedPairs.forEach { (related, bridge) ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onOpenRelatedItem(related.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                MemoryItemThumb(
                                    item = related,
                                    modifier = Modifier.size(46.dp),
                                    cornerRadius = 12.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = related.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (bridge.isNotBlank()) {
                                        Text(
                                            text = bridge,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!insightsState.neighborhood.isEmpty || insightsState.isIndexing) {
                        Spacer(Modifier.height(4.dp))
                        NeighborhoodSection(
                            neighborhood = insightsState.neighborhood,
                            isIndexing = insightsState.isIndexing,
                            onOpenItem = onOpenRelatedItem,
                            onCompareInChat = { neighbor -> onCompareInChat(item, neighbor) }
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = { showProjectPicker = true },
                        shape = RoundedCornerShape(26.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = extColors.lavenderCtaBg,
                            contentColor = extColors.lavenderCtaFg
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("item_add_to_project_button")
                    ) {
                        Text(
                            text = "Add to Project",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }

                    OutlinedButton(
                        onClick = { onAskAboutItem(item) },
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("item_ask_world_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Ask your world about this",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }
        }
    }

    if (showProjectPicker) {
        AlertDialog(
            onDismissRequest = { showProjectPicker = false },
            title = { Text("Add to Project Lens") },
            text = {
                if (allProjects.isEmpty()) {
                    Text("Create a project in the Projects tab first, then pin memories directly to it.")
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allProjects.forEach { project ->
                            val isPinned = item.id in project.pinnedItemIds
                            Surface(
                                onClick = {
                                    onPinToProject(project, item.id)
                                    showProjectPicker = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isPinned) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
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
                                        text = if (isPinned) "Pinned" else "Pin",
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
                TextButton(onClick = { showProjectPicker = false }) { Text("Close") }
            }
        )
    }

    if (showWhisperEditor) {
        var draftWhisper by remember(item.userWhisper) { mutableStateOf(item.userWhisper.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showWhisperEditor = false },
            title = { Text("Why did you save this?") },
            text = {
                OutlinedTextField(
                    value = draftWhisper,
                    onValueChange = { draftWhisper = it },
                    placeholder = { Text("e.g. Love the color palette and pacing...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showWhisperEditor = false
                        onUpdateWhisper(item, draftWhisper)
                    }
                ) {
                    Text("Save & Re-Bridge")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWhisperEditor = false }) { Text("Cancel") }
            }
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
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete memory?") },
            text = {
                Text("This permanently removes \"${item.title}\" from your MemoryFlow archive.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(item.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showFullImage && hasVisualPreview) {
        val decoded = remember(item.imageBase64Thumbnail, localHighResFile) {
            if (localHighResFile == null) ImageHelper.decodeBase64ToBitmap(item.imageBase64Thumbnail) else null
        }
        var zoomScale by remember { mutableFloatStateOf(1f) }
        var panOffset by remember { mutableStateOf(Offset.Zero) }

        Dialog(
            onDismissRequest = { showFullImage = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.96f))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (zoomScale * zoom).coerceIn(1f, 4f)
                            if (nextScale <= 1.02f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = nextScale
                                val maxX = (size.width * (nextScale - 1f)) / 2f
                                val maxY = (size.height * (nextScale - 1f)) / 2f
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                )
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (zoomScale > 1.2f) {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    zoomScale = 2.5f
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val imageModifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panOffset.x,
                        translationY = panOffset.y
                    )

                when {
                    localHighResFile != null -> {
                        AsyncImage(
                            model = localHighResFile,
                            contentDescription = item.title,
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier
                        )
                    }
                    decoded != null -> {
                        Image(
                            bitmap = decoded.asImageBitmap(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier
                        )
                    }
                    !item.imageUrl.isNullOrBlank() -> {
                        AsyncImage(
                            model = item.imageUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp)
                ) {
                    Text(
                        text = if (localHighResFile != null) {
                            "HD local copy • Pinch or double-tap to zoom"
                        } else {
                            "Cloud preview • Pinch or double-tap to zoom"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }

                IconButton(
                    onClick = { showFullImage = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(12.dp)
                        .testTag("lightbox_close_button")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.55f),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close preview",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditMemoryDialog(
    item: MemoryItem,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        rawText: String,
        rawUrl: String,
        whisper: String,
        concepts: List<String>
    ) -> Unit
) {
    var draftTitle by remember(item.id, item.title) { mutableStateOf(item.title) }
    var draftWhisper by remember(item.id, item.userWhisper) { mutableStateOf(item.userWhisper.orEmpty()) }
    var draftUrl by remember(item.id, item.rawUrl) { mutableStateOf(item.rawUrl.orEmpty()) }
    var draftBody by remember(item.id, item.rawText) { mutableStateOf(item.rawText.orEmpty()) }
    var draftConcepts by remember(item.id, item.concepts) { mutableStateOf(item.concepts) }
    var newConceptInput by remember(item.id) { mutableStateOf("") }

    fun addConcept() {
        val cleaned = newConceptInput.trim()
        if (cleaned.isNotEmpty() && draftConcepts.size < 12 && draftConcepts.none { it.equals(cleaned, ignoreCase = true) }) {
            draftConcepts = draftConcepts + cleaned
            newConceptInput = ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_edit_memory)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text(stringResource(R.string.label_memory_title)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_title_input")
                )
                OutlinedTextField(
                    value = draftWhisper,
                    onValueChange = { draftWhisper = it },
                    label = { Text(stringResource(R.string.label_memory_whisper)) },
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_whisper_input")
                )
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text(stringResource(R.string.label_memory_url)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_url_input")
                )
                OutlinedTextField(
                    value = draftBody,
                    onValueChange = { draftBody = it },
                    label = { Text(stringResource(R.string.label_memory_body)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_body_input")
                )
                Text(
                    text = "${stringResource(R.string.label_memory_concepts)} (${draftConcepts.size}/12)",
                    style = MaterialTheme.typography.labelLarge
                )
                if (draftConcepts.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        draftConcepts.forEach { tag ->
                            val removeDesc = stringResource(R.string.cd_remove_concept, tag)
                            InputChip(
                                selected = false,
                                onClick = { draftConcepts = draftConcepts.filterNot { it == tag } },
                                label = { Text(tag, style = MaterialTheme.typography.labelMedium) },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = removeDesc,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newConceptInput,
                        onValueChange = { newConceptInput = it },
                        placeholder = { Text(stringResource(R.string.hint_add_concept)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("edit_memory_add_concept_input")
                    )
                    TextButton(
                        onClick = { addConcept() },
                        enabled = newConceptInput.isNotBlank() && draftConcepts.size < 12,
                        modifier = Modifier.testTag("edit_memory_add_concept_button")
                    ) {
                        Text(stringResource(R.string.action_add))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(draftTitle, draftBody, draftUrl, draftWhisper, draftConcepts)
                },
                enabled = draftTitle.isNotBlank(),
                modifier = Modifier.testTag("edit_memory_save_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun OverlayCircleButton(
    onClick: () -> Unit,
    contentDescription: String,
    tag: String,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.testTag(tag)
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.36f)
        ) {
            Box(
                modifier = Modifier.size(36.dp),
                contentAlignment = Alignment.Center
            ) {
                content()
            }
        }
    }
}
