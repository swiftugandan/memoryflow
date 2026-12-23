package com.example.ui.screens.projectdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.ui.theme.LocalMemoryFlowColors

internal fun LazyListScope.projectIdeasTabItems(
    project: ProjectLens,
    allItemsCount: Int,
    displaySynthesis: String,
    matchedPairs: List<Pair<MemoryItem, String>>,
    isSynthesizing: Boolean,
    onRefreshLens: (ProjectLens) -> Unit,
    onOpenItem: (String) -> Unit,
    onTogglePinItem: (ProjectLens, String) -> Unit
) {
    item {
        val extColors = LocalMemoryFlowColors.current
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = extColors.insightBannerBg,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = extColors.insightBannerFg,
                    modifier = Modifier.size(20.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (isSynthesizing) "Scanning your memory archive..." else "Live Context Synthesis",
                        style = MaterialTheme.typography.titleSmall,
                        color = extColors.insightBannerFg
                    )
                    Text(
                        text = displaySynthesis.ifBlank {
                            "Here are relevant items from your memory that connect to ${project.title}. Tap refresh as your notes evolve."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = extColors.insightBannerFg
                    )
                }
            }
        }
    }

    if (matchedPairs.isEmpty()) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(text = "No bridged memories yet", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (allItemsCount == 0) {
                            "Capture a few links, quotes, or screenshots first, then refresh this lens to surface tailored 1-sentence bridges."
                        } else {
                            "Tap below to scan your $allItemsCount saved memories and surface tailored 1-sentence bridges."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (allItemsCount > 0) {
                        Button(
                            onClick = { onRefreshLens(project) },
                            enabled = !isSynthesizing,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.testTag("project_empty_synthesize_button")
                        ) {
                            Text(if (isSynthesizing) "Synthesizing..." else "Synthesize Connections")
                        }
                    }
                }
            }
        }
    } else {
        items(matchedPairs, key = { it.first.id }) { (memory, bridge) ->
            BridgedMemoryCard(
                item = memory,
                bridgeReason = bridge,
                pinned = memory.id in project.pinnedItemIds,
                onOpen = { onOpenItem(memory.id) },
                onTogglePin = { onTogglePinItem(project, memory.id) },
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

internal fun LazyListScope.projectNotesTabItems(
    project: ProjectLens,
    draftBrainDump: String,
    draftStatus: ProjectStatus,
    onBrainDumpChange: (String) -> Unit,
    onStatusChange: (ProjectStatus) -> Unit,
    onSaveBrainDump: (ProjectLens, String, ProjectStatus) -> Unit,
    onRemoveQuickNote: (ProjectLens, Int) -> Unit
) {
    item {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = "Messy Brain Dump", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = draftBrainDump,
                onValueChange = onBrainDumpChange,
                minLines = 5,
                maxLines = 10,
                placeholder = { Text("Pour rough ideas here—MemoryFlow bridges them to your archive...") },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("project_brain_dump_editor")
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ProjectStatus.entries) { st ->
                    FilterChip(
                        selected = draftStatus == st,
                        onClick = { onStatusChange(st) },
                        label = { Text(st.label) }
                    )
                }
            }
            Button(
                onClick = { onSaveBrainDump(project, draftBrainDump, draftStatus) },
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("project_save_brain_dump_button")
            ) {
                Text("Save & Refresh Project Lens")
            }
        }
    }

    if (project.notes.isNotEmpty()) {
        item {
            Text(
                text = "Quick Notes",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        itemsIndexed(project.notes) { idx, note ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRemoveQuickNote(project, idx) }) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove note",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
