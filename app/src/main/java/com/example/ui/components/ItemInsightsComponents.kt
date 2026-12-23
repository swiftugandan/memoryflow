package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.EntityChipUiModel
import com.example.ai.ItemNeighborhood
import com.example.ai.NeighborTier
import com.example.ai.SemanticNeighbor
import com.example.data.MemoryItem
import com.example.ui.theme.LocalMemoryFlowColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntityChipsRow(
    entities: List<EntityChipUiModel>,
    onEntityClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (entities.isEmpty()) return
    val extColors = LocalMemoryFlowColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("item_entities_section"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = stringResource(R.string.item_entities_header),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            entities.forEach { entity ->
                val chipDesc = if (entity.isBridgeEntity && entity.clusterCount >= 2) {
                    stringResource(R.string.cd_explore_bridge_entity, entity.displayName, entity.clusterCount)
                } else {
                    stringResource(R.string.cd_explore_entity, entity.displayName)
                }
                val labelText = if (entity.count > 1) {
                    "${entity.displayName} · ${entity.count}"
                } else {
                    entity.displayName
                }
                AssistChip(
                    onClick = { onEntityClick(entity.displayName) },
                    label = {
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (entity.isBridgeEntity) {
                                Icons.Outlined.Hub
                            } else {
                                Icons.Outlined.AlternateEmail
                            },
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = extColors.clusterSlateBg,
                        labelColor = extColors.clusterSlateFg,
                        leadingIconContentColor = extColors.clusterSlateFg
                    ),
                    border = if (entity.isBridgeEntity) {
                        BorderStroke(1.dp, extColors.clusterSlateFg.copy(alpha = 0.28f))
                    } else null,
                    modifier = Modifier
                        .semantics { contentDescription = chipDesc }
                        .testTag("item_entity_chip_${entity.key}")
                )
            }
        }
    }
}

@Composable
fun NeighborhoodSection(
    neighborhood: ItemNeighborhood,
    isIndexing: Boolean,
    onOpenItem: (String) -> Unit,
    onCompareInChat: (MemoryItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (neighborhood.isEmpty && !isIndexing) return
    val extColors = LocalMemoryFlowColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("item_neighborhood_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.item_neighborhood_header),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            if (!neighborhood.isEmpty) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (neighborhood.isDegradedLexical) {
                        extColors.softSurface
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                    }
                ) {
                    Text(
                        text = stringResource(
                            if (neighborhood.isDegradedLexical) {
                                R.string.item_neighborhood_badge_lexical
                            } else {
                                R.string.item_neighborhood_badge_semantic
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (neighborhood.isDegradedLexical) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (neighborhood.isEmpty && isIndexing) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = extColors.softSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = stringResource(R.string.item_neighborhood_indexing_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return
        }

        if (neighborhood.duplicates.isNotEmpty()) {
            NeighborTierGroup(
                tierLabel = stringResource(R.string.item_neighborhood_tier_duplicate),
                tierIcon = Icons.Outlined.ContentCopy,
                tintColor = extColors.amberAccent,
                neighbors = neighborhood.duplicates,
                showCompareAction = false,
                onOpenItem = onOpenItem,
                onCompareInChat = onCompareInChat
            )
        }

        if (neighborhood.related.isNotEmpty()) {
            NeighborTierGroup(
                tierLabel = stringResource(R.string.item_neighborhood_tier_related),
                tierIcon = Icons.Outlined.Link,
                tintColor = MaterialTheme.colorScheme.primary,
                neighbors = neighborhood.related,
                showCompareAction = false,
                onOpenItem = onOpenItem,
                onCompareInChat = onCompareInChat
            )
        }

        if (neighborhood.echoes.isNotEmpty()) {
            NeighborTierGroup(
                tierLabel = stringResource(R.string.item_neighborhood_tier_echo),
                tierIcon = Icons.Outlined.AutoAwesome,
                tintColor = MaterialTheme.colorScheme.tertiary,
                neighbors = neighborhood.echoes,
                showCompareAction = true,
                onOpenItem = onOpenItem,
                onCompareInChat = onCompareInChat
            )
        }
    }
}

@Composable
private fun NeighborTierGroup(
    tierLabel: String,
    tierIcon: ImageVector,
    tintColor: Color,
    neighbors: List<SemanticNeighbor>,
    showCompareAction: Boolean,
    onOpenItem: (String) -> Unit,
    onCompareInChat: (MemoryItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = tierIcon,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = tierLabel,
                style = MaterialTheme.typography.labelMedium,
                color = tintColor
            )
        }

        neighbors.forEach { neighbor ->
            val borderStroke = if (neighbor.tier == NeighborTier.CROSS_DOMAIN_ECHO) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.24f))
            } else null

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                border = borderStroke,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpenItem(neighbor.item.id) }
                    .testTag("item_neighbor_card_${neighbor.item.id}")
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = if (showCompareAction) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MemoryItemThumb(
                        item = neighbor.item,
                        modifier = Modifier.size(44.dp),
                        cornerRadius = 11.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = neighbor.item.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = neighbor.rationale,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (showCompareAction) {
                        IconButton(
                            onClick = { onCompareInChat(neighbor.item) },
                            modifier = Modifier.testTag("item_neighbor_compare_chat_${neighbor.item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = stringResource(R.string.cd_compare_echo_in_chat),
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
