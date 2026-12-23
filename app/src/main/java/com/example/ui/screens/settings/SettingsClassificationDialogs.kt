package com.example.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AutoClassificationStatus
import com.example.data.SmartCategory
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.clusterIconFor
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun SettingsAutoClassifyDialog(
    savedItemsCount: Int,
    smartCategories: List<SmartCategory>,
    autoClassificationStatus: AutoClassificationStatus,
    autoRouteProjectsEnabled: Boolean,
    onToggleAutoRouteProjects: (Boolean) -> Unit,
    onManageClusters: () -> Unit,
    onRediscoverSmartClusters: () -> Unit,
    onDismiss: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_auto_classify_title),
        icon = Icons.Outlined.AutoAwesome,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = {
            DialogSecondaryButton(text = "Close", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = stringResource(R.string.action_rediscover_clusters),
                onClick = {
                    onDismiss()
                    onRediscoverSmartClusters()
                },
                modifier = Modifier.testTag("settings_rediscover_clusters_button")
            )
        }
    ) {
        Text(
            text = "MemoryFlow discovers emergent themes from your archive, assigns an intent to each memory, and routes high-confidence matches into active Project Lenses.",
            style = MaterialTheme.typography.bodyMedium
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = extColors.softSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Emergent clusters: ${smartCategories.size}\nClassified memories: ${autoClassificationStatus.classifiedCount} / ${maxOf(autoClassificationStatus.totalCount, savedItemsCount)}\nPending review: ${autoClassificationStatus.reviewQueueCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = extColors.softSurface,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable { onToggleAutoRouteProjects(!autoRouteProjectsEnabled) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_auto_route_projects_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = stringResource(R.string.settings_auto_route_projects_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = autoRouteProjectsEnabled,
                    onCheckedChange = onToggleAutoRouteProjects,
                    modifier = Modifier.testTag("settings_auto_route_projects_switch")
                )
            }
        }
        if (smartCategories.isNotEmpty()) {
            OutlinedButton(
                onClick = onManageClusters,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_manage_clusters_button")
            ) {
                Text("${stringResource(R.string.action_manage_clusters)} (${smartCategories.size})")
            }
        }
    }
}

@Composable
internal fun SettingsManageClustersDialog(
    smartCategories: List<SmartCategory>,
    onRenameSmartCategory: (String, String) -> Unit,
    onDeleteSmartCategory: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var renamingTarget by remember { mutableStateOf<SmartCategory?>(null) }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.action_manage_clusters),
        subtitle = if (smartCategories.isNotEmpty()) "${smartCategories.size} emergent clusters" else null,
        icon = Icons.Outlined.Category,
        size = MemoryFlowDialogSize.FORM,
        confirmButton = {
            DialogPrimaryButton(text = "Done", onClick = onDismiss)
        }
    ) {
        if (smartCategories.isEmpty()) {
            Text(
                text = "No emergent clusters yet. Capture a few memories or tap Re-discover Smart Clusters.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                smartCategories.forEach { cat ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = clusterIconFor(cat.iconKeyEnum()),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = cat.name,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { renamingTarget = cat },
                                modifier = Modifier.testTag("rename_cluster_${cat.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Rename ${cat.name}",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSmartCategory(cat.id) },
                                modifier = Modifier.testTag("delete_cluster_${cat.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete ${cat.name}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val target = renamingTarget
    if (target != null) {
        var draftName by remember(target.id) { mutableStateOf(target.name) }
        MemoryFlowDialog(
            onDismissRequest = { renamingTarget = null },
            title = "Rename Cluster",
            icon = Icons.Outlined.Edit,
            size = MemoryFlowDialogSize.COMPACT,
            dismissButton = {
                DialogSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { renamingTarget = null }
                )
            },
            confirmButton = {
                DialogPrimaryButton(
                    text = stringResource(R.string.action_save),
                    onClick = {
                        onRenameSmartCategory(target.id, draftName)
                        renamingTarget = null
                    },
                    enabled = draftName.trim().isNotEmpty()
                )
            }
        ) {
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                label = { Text(stringResource(R.string.label_new_cluster_name)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
