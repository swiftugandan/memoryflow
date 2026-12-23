package com.example.ui.screens.archive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.HybridSearchHit
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.ui.screens.RecentFindRow

@Composable
internal fun ArchiveResultsList(
    itemsState: UiState<List<MemoryItem>>,
    allItemsEmpty: Boolean,
    displayedHits: List<HybridSearchHit>,
    query: String,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    selectedItemId: String?,
    enrichingItemIds: Set<String>,
    categoriesById: Map<String, SmartCategory>,
    onToggleSelectItem: (String) -> Unit,
    onStartSelectionWith: (String) -> Unit,
    onOpenItem: (String) -> Unit
) {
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
                        text = if (allItemsEmpty) {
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
                                        if (!selectionMode) onStartSelectionWith(hit.item.id)
                                        else onToggleSelectItem(hit.item.id)
                                    },
                                    onClick = {
                                        if (selectionMode) onToggleSelectItem(hit.item.id)
                                        else onOpenItem(hit.item.id)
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
