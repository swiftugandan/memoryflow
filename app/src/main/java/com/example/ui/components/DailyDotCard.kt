package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoGraph
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.MemoryItem
import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotKind
import com.example.R
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
fun DailyDotCard(
    dot: DailyDotCardModel,
    hasMoreDots: Boolean,
    itemsById: Map<String, MemoryItem>,
    onPrimaryAction: (DailyDotCardModel) -> Unit,
    onSecondaryAction: (DailyDotCardModel) -> Unit,
    onDismiss: (DailyDotCardModel) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = dot,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        contentKey = { it.id },
        label = "daily_dot_card_transition",
        modifier = modifier
    ) { activeDot ->
        DailyDotCardContent(
            dot = activeDot,
            hasMoreDots = hasMoreDots,
            itemsById = itemsById,
            onPrimaryAction = onPrimaryAction,
            onSecondaryAction = onSecondaryAction,
            onDismiss = onDismiss
        )
    }
}

@Composable
private fun DailyDotCardContent(
    dot: DailyDotCardModel,
    hasMoreDots: Boolean,
    itemsById: Map<String, MemoryItem>,
    onPrimaryAction: (DailyDotCardModel) -> Unit,
    onSecondaryAction: (DailyDotCardModel) -> Unit,
    onDismiss: (DailyDotCardModel) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val (bgColor, fgColor, icon) = dailyDotPalette(dot.kind, extColors)

    val primaryItem = dot.primaryItemId?.let { itemsById[it] }
    val secondaryItem = dot.secondaryItemId?.let { itemsById[it] }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = bgColor,
        border = BorderStroke(1.dp, fgColor.copy(alpha = 0.14f)),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_daily_dot_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Eyebrow + dismiss/next control (full 48.dp touch target via unsized IconButton)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = dot.eyebrow.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { onDismiss(dot) },
                    modifier = Modifier.testTag("home_daily_dot_dismiss")
                ) {
                    Icon(
                        imageVector = if (hasMoreDots) Icons.Outlined.SkipNext else Icons.Outlined.Close,
                        contentDescription = stringResource(
                            if (hasMoreDots) R.string.daily_dot_cd_next else R.string.daily_dot_cd_dismiss
                        ),
                        tint = fgColor.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Editorial headline & concise rationale
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = dot.headline,
                    style = MaterialTheme.typography.titleMedium,
                    color = fgColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dot.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = fgColor.copy(alpha = 0.84f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Compact dual-thumb connector strip for paired memories (Collision / Time Capsule)
            if (primaryItem != null && secondaryItem != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MemoryItemThumb(
                        item = primaryItem,
                        modifier = Modifier.size(28.dp),
                        cornerRadius = 8.dp
                    )
                    Text(
                        text = primaryItem.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = fgColor.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = fgColor.copy(alpha = 0.65f),
                        modifier = Modifier.size(14.dp)
                    )
                    MemoryItemThumb(
                        item = secondaryItem,
                        modifier = Modifier.size(28.dp),
                        cornerRadius = 8.dp
                    )
                    Text(
                        text = secondaryItem.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = fgColor.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Action row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { onPrimaryAction(dot) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = fgColor.copy(alpha = 0.14f),
                        contentColor = fgColor
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("home_daily_dot_primary_cta")
                ) {
                    Text(
                        text = dot.primaryCtaLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val secondaryLabel = dot.secondaryCtaLabel
                if (!secondaryLabel.isNullOrBlank()) {
                    TextButton(
                        onClick = { onSecondaryAction(dot) },
                        colors = ButtonDefaults.textButtonColors(contentColor = fgColor),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("home_daily_dot_secondary_cta")
                    ) {
                        Text(
                            text = secondaryLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun dailyDotPalette(
    kind: DailyDotKind,
    extColors: com.example.ui.theme.MemoryFlowExtendedColors
): Triple<Color, Color, ImageVector> = when (kind) {
    DailyDotKind.COLLISION_SPARK -> Triple(
        extColors.discoverTileBg,
        extColors.discoverTileFg,
        Icons.Outlined.AutoAwesome
    )
    DailyDotKind.TOPIC_MOMENTUM -> Triple(
        extColors.talkTileBg,
        extColors.talkTileFg,
        Icons.Outlined.AutoGraph
    )
    DailyDotKind.TIME_CAPSULE_ECHO -> Triple(
        extColors.captureTileBg,
        extColors.captureTileFg,
        Icons.Outlined.History
    )
    DailyDotKind.PROJECT_BRIDGE -> Triple(
        extColors.insightBannerBg,
        extColors.insightBannerFg,
        Icons.Outlined.AccountTree
    )
    DailyDotKind.BRIDGE_ENTITY -> Triple(
        extColors.clusterSlateBg,
        extColors.clusterSlateFg,
        Icons.Outlined.Hub
    )
}
