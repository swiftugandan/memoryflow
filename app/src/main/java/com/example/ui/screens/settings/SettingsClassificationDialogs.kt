package com.example.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.ui.components.clusterIconFor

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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_auto_classify_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "MemoryFlow discovers emergent themes from your archive, assigns an intent to each memory, and routes high-confidence matches into active Project Lenses.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Emergent clusters: ${smartCategories.size}\nClassified memories: ${autoClassificationStatus.classifiedCount} / ${maxOf(autoClassificationStatus.totalCount, savedItemsCount)}\nPending review: ${autoClassificationStatus.reviewQueueCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleAutoRouteProjects(!autoRouteProjectsEnabled) }
                        .padding(vertical = 4.dp),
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
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = autoRouteProjectsEnabled,
                        onCheckedChange = onToggleAutoRouteProjects,
                        modifier = Modifier.testTag("settings_auto_route_projects_switch")
                    )
                }
                if (smartCategories.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onManageClusters,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_manage_clusters_button")
                    ) {
                        Text("${stringResource(R.string.action_manage_clusters)} (${smartCategories.size})")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onRediscoverSmartClusters()
                },
                modifier = Modifier.testTag("settings_rediscover_clusters_button")
            ) {
                Text(stringResource(R.string.action_rediscover_clusters))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
internal fun SettingsManageClustersDialog(
    smartCategories: List<SmartCategory>,
    onRenameSmartCategory: (String, String) -> Unit,
    onDeleteSmartCategory: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var renamingTarget by remember { mutableStateOf<SmartCategory?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_manage_clusters)) },
        text = {
            if (smartCategories.isEmpty()) {
                Text("No emergent clusters yet. Capture a few memories or tap Re-discover Smart Clusters.")
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    smartCategories.forEach { cat ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = clusterIconFor(cat.iconKeyEnum()),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )

    val target = renamingTarget
    if (target != null) {
        var draftName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingTarget = null },
            title = { Text("Rename Cluster") },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    label = { Text(stringResource(R.string.label_new_cluster_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameSmartCategory(target.id, draftName)
                        renamingTarget = null
                    },
                    enabled = draftName.trim().isNotEmpty()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
