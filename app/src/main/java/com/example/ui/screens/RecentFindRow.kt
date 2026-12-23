package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CaptureType
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.MicroClassificationPill
import com.example.ui.components.clusterContainerAndContentColors
import com.example.ui.components.clusterIconFor
import com.example.ui.components.formatRelativeEra
import com.example.ui.components.intentIconFor
import com.example.ui.theme.LocalMemoryFlowColors

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentFindRow(
    item: MemoryItem,
    isEnriching: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isChecked: Boolean? = null,
    smartCategoriesById: Map<String, SmartCategory> = emptyMap()
) {
    val extColors = LocalMemoryFlowColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .testTag("memory_item_card_${item.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isChecked != null) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.testTag("memory_select_checkbox_${item.id}")
                )
            }
            MemoryItemThumb(
                item = item,
                modifier = Modifier.size(56.dp),
                cornerRadius = 14.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = item.userWhisper?.takeIf { it.isNotBlank() }
                    ?: item.aiSummary.takeIf { it.isNotBlank() }
                    ?: item.sourceDomain.orEmpty()
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formatRelativeEra(item.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!item.sourceDomain.isNullOrBlank()) {
                        Text(
                            text = "• ${item.sourceDomain}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val categoryObj = item.categoryId?.let { smartCategoriesById[it] }
                val categoryLabel = categoryObj?.name ?: item.categoryName?.takeIf { it.isNotBlank() }
                val intentEnum = item.intentEnum()
                val needsReview = item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW ||
                    !item.suggestedProjectId.isNullOrBlank()
                if (categoryLabel != null || intentEnum != null || needsReview) {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (categoryLabel != null) {
                            val (cBg, cFg) = clusterContainerAndContentColors(
                                categoryObj?.colorTokenEnum() ?: ClusterColorToken.SLATE
                            )
                            MicroClassificationPill(
                                label = categoryLabel,
                                icon = clusterIconFor(categoryObj?.iconKeyEnum() ?: ClusterIconKey.SPARKLES),
                                containerColor = cBg,
                                contentColor = cFg,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        if (intentEnum != null) {
                            MicroClassificationPill(
                                label = intentEnum.label,
                                icon = intentIconFor(intentEnum),
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (needsReview) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(extColors.amberAccent)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (isEnriching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
            } else if (item.enrichmentStatusEnum() == EnrichmentStatus.FAILED) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = "Enrichment needs retry",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                val typeIcon = when (item.captureTypeEnum()) {
                    CaptureType.URL -> Icons.Outlined.Language
                    CaptureType.IMAGE -> Icons.Outlined.Image
                    CaptureType.KEEP -> Icons.Outlined.StickyNote2
                    CaptureType.DOCUMENT -> Icons.Outlined.PictureAsPdf
                    CaptureType.AUDIO -> Icons.Outlined.GraphicEq
                    CaptureType.TEXT -> Icons.Outlined.Description
                }
                Icon(
                    imageVector = typeIcon,
                    contentDescription = item.captureTypeEnum().label,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun EmptyArchiveCallout(
    onCapture: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onCapture,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("empty_archive_capture_card")
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = "Your memory world starts here",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Tap Capture Anything or share a link or screenshot from another app — MemoryFlow organizes and connects it automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
