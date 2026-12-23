package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.EntitySummary
import com.example.ui.theme.LocalMemoryFlowColors

private enum class EntitySortMode {
    MOST_CONNECTED,
    BRIDGES,
    RECENT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntityDirectorySheet(
    entities: List<EntitySummary>,
    selectedEntityName: String?,
    onSelectEntity: (EntitySummary) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val extColors = LocalMemoryFlowColors.current

    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(EntitySortMode.MOST_CONNECTED) }

    val filtered = remember(entities, searchQuery, sortMode) {
        val trimmed = searchQuery.trim().lowercase()
        val matched = if (trimmed.isEmpty()) {
            entities
        } else {
            entities.filter { summary ->
                summary.displayName.lowercase().contains(trimmed) ||
                    summary.key.contains(trimmed) ||
                    summary.clusterNames.any { it.lowercase().contains(trimmed) }
            }
        }
        when (sortMode) {
            EntitySortMode.MOST_CONNECTED -> matched.sortedWith(
                compareByDescending<EntitySummary> { it.count }
                    .thenByDescending { it.clusterIds.size }
                    .thenBy { it.displayName.lowercase() }
            )
            EntitySortMode.BRIDGES -> matched
                .filter { it.isBridgeEntity }
                .sortedWith(
                    compareByDescending<EntitySummary> { it.clusterIds.size }
                        .thenByDescending { it.count }
                        .thenBy { it.displayName.lowercase() }
                )
            EntitySortMode.RECENT -> matched.sortedWith(
                compareByDescending<EntitySummary> { it.latestEpochMs }
                    .thenByDescending { it.count }
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("archive_entity_directory_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.archive_entity_directory_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = stringResource(R.string.archive_entity_directory_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("archive_entity_directory_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .testTag("archive_entity_search_input"),
                placeholder = { Text(stringResource(R.string.archive_entity_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_close)
                            )
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                )
            )

            Spacer(Modifier.height(8.dp))

            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = sortMode == EntitySortMode.MOST_CONNECTED,
                        onClick = { sortMode = EntitySortMode.MOST_CONNECTED },
                        label = { Text(stringResource(R.string.archive_entity_sort_connected)) },
                        modifier = Modifier.testTag("archive_entity_sort_connected")
                    )
                }
                item {
                    FilterChip(
                        selected = sortMode == EntitySortMode.BRIDGES,
                        onClick = { sortMode = EntitySortMode.BRIDGES },
                        label = { Text(stringResource(R.string.archive_entity_sort_bridges)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Hub,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("archive_entity_sort_bridges")
                    )
                }
                item {
                    FilterChip(
                        selected = sortMode == EntitySortMode.RECENT,
                        onClick = { sortMode = EntitySortMode.RECENT },
                        label = { Text(stringResource(R.string.archive_entity_sort_recent)) },
                        modifier = Modifier.testTag("archive_entity_sort_recent")
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(
                            if (entities.isEmpty()) {
                                R.string.archive_entity_empty
                            } else {
                                R.string.archive_entity_no_match
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.key }) { entity ->
                        val isSelected = selectedEntityName != null &&
                            selectedEntityName.equals(entity.displayName, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            } else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onSelectEntity(entity) }
                                .testTag("archive_entity_row_${entity.key}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (entity.isBridgeEntity) {
                                                extColors.clusterSlateBg
                                            } else {
                                                extColors.softSurface
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (entity.isBridgeEntity) {
                                            Icons.Outlined.Hub
                                        } else {
                                            Icons.Outlined.AlternateEmail
                                        },
                                        contentDescription = null,
                                        tint = if (entity.isBridgeEntity) {
                                            extColors.clusterSlateFg
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entity.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = if (entity.clusterNames.isNotEmpty()) {
                                        entity.clusterNames.take(3).joinToString(" · ")
                                    } else {
                                        stringResource(R.string.archive_entity_mentions_count, entity.count)
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (entity.isBridgeEntity) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = extColors.clusterSlateBg
                                        ) {
                                            Text(
                                                text = stringResource(
                                                    R.string.archive_entity_bridge_badge,
                                                    entity.clusterIds.size
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = extColors.clusterSlateFg,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = stringResource(R.string.archive_entity_mentions_count, entity.count),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
