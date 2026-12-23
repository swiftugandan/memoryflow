package com.example.ui.screens.archive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.EntitySummary
import com.example.ai.SemanticIndexStatus
import com.example.data.AutoClassificationStatus
import com.example.data.CaptureType
import com.example.data.MemoryIntent
import com.example.data.SmartCategory
import com.example.ui.components.SmartClusterCard
import com.example.ui.components.intentIconFor
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun ArchiveTopHeader(
    totalCount: Int,
    semanticIndexStatus: SemanticIndexStatus,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onEnterSelectionMode: () -> Unit
) {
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
                text = "Memory Archive ($totalCount)",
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
        if (totalCount > 0) {
            TextButton(
                onClick = onEnterSelectionMode,
                modifier = Modifier.testTag("archive_select_mode_button")
            ) {
                Text(stringResource(R.string.action_select))
            }
        }
    }
}

@Composable
internal fun ArchiveSearchField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .testTag("archive_search_input"),
        placeholder = { Text("Search by meaning, concept, or whisper...") },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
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
}

@Composable
internal fun ArchiveClassificationBanner(
    autoClassificationStatus: AutoClassificationStatus,
    reviewQueueCount: Int,
    onOpenReview: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
    } else if (reviewQueueCount > 0) {
        Surface(
            onClick = onOpenReview,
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
                    text = stringResource(R.string.classification_review_banner, reviewQueueCount),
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
}

@Composable
internal fun ArchiveSmartClustersCarousel(
    orderedCategories: List<SmartCategory>,
    categoryCounts: Map<String, Int>,
    totalItemCount: Int,
    selectedCategoryId: String?,
    onSelectCategory: (String?) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag("archive_smart_clusters_carousel")
    ) {
        item {
            Surface(
                onClick = { onSelectCategory(null) },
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
                        text = "$totalItemCount",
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
                    onSelectCategory(if (selectedCategoryId == category.id) null else category.id)
                }
            )
        }
    }
}

@Composable
internal fun ArchiveFilterChipsRow(
    selectedType: CaptureType?,
    bookmarkedOnly: Boolean,
    selectedIntent: MemoryIntent?,
    selectedCategoryId: String?,
    selectedEntity: String?,
    activeEntitySummary: EntitySummary?,
    hasEntities: Boolean,
    onResetAllFilters: () -> Unit,
    onOpenEntityDirectory: () -> Unit,
    onToggleBookmarked: () -> Unit,
    onSelectIntent: (MemoryIntent?) -> Unit,
    onSelectType: (CaptureType?) -> Unit
) {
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
                onClick = onResetAllFilters,
                label = { Text("All") }
            )
        }
        if (hasEntities || selectedEntity != null) {
            item {
                val activeLabel = activeEntitySummary?.displayName ?: selectedEntity
                FilterChip(
                    selected = selectedEntity != null,
                    onClick = onOpenEntityDirectory,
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
                onClick = onToggleBookmarked,
                label = { Text("Saved") },
                leadingIcon = {
                    Icon(Icons.Outlined.BookmarkBorder, contentDescription = null)
                }
            )
        }
        items(MemoryIntent.entries) { intent ->
            FilterChip(
                selected = selectedIntent == intent,
                onClick = { onSelectIntent(if (selectedIntent == intent) null else intent) },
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
                onClick = { onSelectType(if (selectedType == type) null else type) },
                label = { Text(type.label) }
            )
        }
    }
}

@Composable
internal fun ArchiveEntityContextBanner(
    entityDisplay: String,
    clusterCount: Int,
    matchCount: Int,
    onAskWorld: () -> Unit,
    onClearEntity: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val bannerSubtitle = if (clusterCount >= 2) {
        stringResource(
            R.string.archive_entity_banner_subtitle_bridge,
            matchCount,
            clusterCount
        )
    } else {
        stringResource(R.string.archive_entity_banner_subtitle_single, matchCount)
    }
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
                onClick = onAskWorld,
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
                onClick = onClearEntity,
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
