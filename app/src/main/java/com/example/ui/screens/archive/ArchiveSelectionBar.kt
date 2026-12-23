package com.example.ui.screens.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.clusterIconFor

@Composable
internal fun ArchiveSelectionHeader(
    selectedCount: Int,
    allVisibleSelected: Boolean,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("archive_selection_header"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.testTag("archive_selection_close")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.action_close)
            )
        }
        Text(
            text = stringResource(R.string.archive_selected_count, selectedCount),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onToggleSelectAll,
            modifier = Modifier.testTag("archive_select_all_button")
        ) {
            Text(
                if (allVisibleSelected) {
                    stringResource(R.string.action_clear_selection)
                } else {
                    stringResource(R.string.action_select_all)
                }
            )
        }
    }
}

@Composable
internal fun ArchiveBulkActionBar(
    hasSmartCategories: Boolean,
    onPinToProject: () -> Unit,
    onMoveToCluster: () -> Unit,
    onToggleBookmark: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("archive_bulk_action_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = onPinToProject,
                modifier = Modifier
                    .weight(1f)
                    .testTag("archive_bulk_pin_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_pin_to_project), maxLines = 1)
            }
            if (hasSmartCategories) {
                FilledTonalButton(
                    onClick = onMoveToCluster,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("archive_bulk_cluster_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Category,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_move_cluster), maxLines = 1)
                }
            }
            IconButton(
                onClick = onToggleBookmark,
                modifier = Modifier.testTag("archive_bulk_bookmark_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.BookmarkBorder,
                    contentDescription = stringResource(R.string.action_bookmark_selected)
                )
            }
            IconButton(
                onClick = onDeleteSelected,
                modifier = Modifier.testTag("archive_bulk_delete_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
internal fun BulkProjectPickerDialog(
    selectedCount: Int,
    allProjects: List<ProjectLens>,
    onSelectProject: (ProjectLens) -> Unit,
    onDismiss: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Pin $selectedCount memories",
        subtitle = "Choose a Project Lens",
        icon = Icons.Outlined.Folder,
        size = MemoryFlowDialogSize.FORM,
        confirmButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_close),
                onClick = onDismiss
            )
        }
    ) {
        if (allProjects.isEmpty()) {
            Text(
                text = "Create a project in the Projects tab first, then pin memories directly to it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allProjects.forEach { project ->
                    Surface(
                        onClick = { onSelectProject(project) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = project.title,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Pin",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BulkClusterPickerDialog(
    selectedCount: Int,
    orderedCategories: List<SmartCategory>,
    onSelectCategory: (SmartCategory) -> Unit,
    onDismiss: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Move $selectedCount memories",
        subtitle = "Choose a Smart Cluster",
        icon = Icons.Outlined.Category,
        size = MemoryFlowDialogSize.FORM,
        confirmButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_close),
                onClick = onDismiss
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            orderedCategories.forEach { category ->
                Surface(
                    onClick = { onSelectCategory(category) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = clusterIconFor(category.iconKeyEnum()),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = category.name,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Move",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
