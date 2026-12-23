package com.example.ui.screens.itemdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ItemDetailInsightsUiState
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.NeighborhoodSection
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun ItemDetailHeroHeader(
    item: MemoryItem,
    hasVisualPreview: Boolean,
    isEnriching: Boolean,
    showBackButton: Boolean,
    onOpenFullImage: () -> Unit,
    onBack: () -> Unit,
    onEditDetails: () -> Unit,
    onToggleBookmark: () -> Unit,
    onReEnrich: () -> Unit,
    onRequestDelete: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .then(
                if (hasVisualPreview) {
                    Modifier
                        .testTag("item_hero_image")
                        .clickable(onClick = onOpenFullImage)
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
                onClick = onEditDetails,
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
                onClick = onToggleBookmark,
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
                onClick = onReEnrich,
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
                onClick = onRequestDelete,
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

@Composable
internal fun ItemDetailRelatedSection(
    item: MemoryItem,
    suggestedProject: ProjectLens?,
    linkedProjects: List<ProjectLens>,
    relatedPairs: List<Pair<MemoryItem, String>>,
    insightsState: ItemDetailInsightsUiState,
    onAcceptClassification: (MemoryItem) -> Unit,
    onDismissClassification: (MemoryItem) -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenRelatedItem: (String) -> Unit,
    onCompareInChat: (MemoryItem, MemoryItem) -> Unit,
    onAddToProject: () -> Unit,
    onAskAboutItem: (MemoryItem) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
            onClick = onAddToProject,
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

@Composable
internal fun OverlayCircleButton(
    onClick: () -> Unit,
    contentDescription: String,
    tag: String,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .semantics { this.contentDescription = contentDescription }
            .testTag(tag)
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
