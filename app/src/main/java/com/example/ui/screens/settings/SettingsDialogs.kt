package com.example.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import com.example.ai.SemanticIndexStage
import com.example.ai.SemanticIndexStatus
import com.example.data.ArchiveExportFormat
import com.example.ui.components.BrandInfinityEmblem
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.theme.LocalMemoryFlowColors
import com.example.ui.theme.ThemeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SettingsExportDialog(
    savedItemsCount: Int,
    projectsCount: Int,
    onDismiss: () -> Unit,
    onExportJson: (suggestedFilename: String) -> Unit,
    onExportMarkdown: (suggestedFilename: String) -> Unit
) {
    val dateStamp = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_export_dialog_title),
        icon = Icons.Outlined.Download,
        size = MemoryFlowDialogSize.COMPACT,
        confirmButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
        }
    ) {
        Text(
            text = "Export your $savedItemsCount memories and $projectsCount Project Lenses to a file you own.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = {
                onDismiss()
                onExportJson("memoryflow_backup_$dateStamp.json")
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("export_format_json_button")
        ) {
            Text(ArchiveExportFormat.JSON.label)
        }
        OutlinedButton(
            onClick = {
                onDismiss()
                onExportMarkdown("memoryflow_markdown_$dateStamp.zip")
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("export_format_markdown_button")
        ) {
            Text(ArchiveExportFormat.MARKDOWN_ZIP.label)
        }
    }
}

@Composable
internal fun SettingsDeleteAccountDialog(
    isDeletingAccount: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    var confirmInput by remember { mutableStateOf("") }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_delete_account_dialog_title),
        icon = Icons.Outlined.DeleteForever,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
        },
        confirmButton = {
            DialogPrimaryButton(
                text = stringResource(R.string.action_delete),
                onClick = {
                    onDismiss()
                    onConfirmDelete()
                },
                enabled = confirmInput.trim().equals("DELETE", ignoreCase = false) && !isDeletingAccount,
                isDestructive = true,
                modifier = Modifier.testTag("confirm_delete_account_button")
            )
        }
    ) {
        Text(
            text = stringResource(R.string.settings_delete_account_dialog_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = confirmInput,
            onValueChange = { confirmInput = it },
            label = { Text(stringResource(R.string.settings_delete_account_type_hint)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("delete_account_confirm_input")
        )
    }
}

@Composable
internal fun SettingsSyncDialog(
    savedItemsCount: Int,
    pendingItemsCount: Int,
    projectsCount: Int,
    onDismiss: () -> Unit,
    onEnrichPendingItems: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val enrichedCount = (savedItemsCount - pendingItemsCount).coerceAtLeast(0)
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Cloud Sync & Librarian",
        icon = Icons.Outlined.CloudSync,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = if (pendingItemsCount > 0) {
            { DialogSecondaryButton(text = "Close", onClick = onDismiss) }
        } else {
            null
        },
        confirmButton = {
            if (pendingItemsCount > 0) {
                DialogPrimaryButton(
                    text = "Enrich Pending",
                    onClick = {
                        onDismiss()
                        onEnrichPendingItems()
                    }
                )
            } else {
                DialogPrimaryButton(text = "Done", onClick = onDismiss)
            }
        }
    ) {
        Text(
            text = "Cloud Firestore offline caching is active. Your archive stays browsable without signal and syncs automatically when online.",
            style = MaterialTheme.typography.bodyMedium
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = extColors.softSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Enriched memories: $enrichedCount\nPending or needs retry: $pendingItemsCount\nActive Project Lenses: $projectsCount",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun SettingsSemanticIndexDialog(
    savedItemsCount: Int,
    semanticIndexStatus: SemanticIndexStatus,
    onDismiss: () -> Unit,
    onReindexSemantic: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val totalCorpus = maxOf(semanticIndexStatus.totalCorpusCount, savedItemsCount)
    val modelLabel = when (semanticIndexStatus.stage) {
        SemanticIndexStage.READY -> "Universal Sentence Encoder • Ready on device"
        SemanticIndexStage.INDEXING -> "Universal Sentence Encoder • Indexing..."
        SemanticIndexStage.DOWNLOADING_MODEL -> "Downloading Universal Sentence Encoder (~6 MB)..."
        SemanticIndexStage.DEGRADED_LEXICAL -> "Model unavailable offline • Keyword + World Map active"
        SemanticIndexStage.IDLE -> "Standing by"
    }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "On-Device Semantic Index",
        icon = Icons.Outlined.Hub,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = {
            DialogSecondaryButton(text = "Close", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = if (semanticIndexStatus.stage == SemanticIndexStage.DEGRADED_LEXICAL) {
                    "Retry & Re-index"
                } else {
                    "Re-index Archive"
                },
                onClick = {
                    onDismiss()
                    onReindexSemantic()
                },
                modifier = Modifier.testTag("settings_reindex_button")
            )
        }
    ) {
        Text(
            text = "MemoryFlow computes private neural vectors locally on your phone to power meaning-based discovery across Talk to Your World, Archive Search, Project Lenses, and Weekly Collisions.",
            style = MaterialTheme.typography.bodyMedium
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = extColors.softSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Model: $modelLabel\nIndexed memories: ${semanticIndexStatus.indexedCount} / $totalCorpus",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (semanticIndexStatus.topThemes.isNotEmpty()) {
                    Text(
                        text = "Top themes: ${semanticIndexStatus.topThemes.take(6).joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (!semanticIndexStatus.errorMessage.isNullOrBlank()) {
            Text(
                text = semanticIndexStatus.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
internal fun SettingsAppearanceDialog(
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Appearance",
        icon = Icons.Outlined.Palette,
        size = MemoryFlowDialogSize.COMPACT,
        confirmButton = {
            DialogSecondaryButton(text = "Done", onClick = onDismiss)
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                val isSelected = themeMode == mode
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        extColors.softSurface
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            onSelectThemeMode(mode)
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                onSelectThemeMode(mode)
                                onDismiss()
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsPrivacyDialog(onDismiss: () -> Unit) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Privacy & Security",
        icon = Icons.Outlined.Shield,
        size = MemoryFlowDialogSize.COMPACT,
        confirmButton = {
            DialogPrimaryButton(text = "Got it", onClick = onDismiss)
        }
    ) {
        Text(
            text = "Your MemoryFlow archive, projects, and chat history are stored strictly under your private Google account UID in Cloud Firestore with zero-trust per-user security rules. All AI synthesis calls are attested with Firebase App Check, and local high-res photos and semantic vectors remain isolated in private app storage.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SettingsAboutDialog(onDismiss: () -> Unit) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "MemoryFlow",
        subtitle = "Personal Knowledge & Synthesis",
        headerLeading = { BrandInfinityEmblem(size = 42.dp) },
        size = MemoryFlowDialogSize.COMPACT,
        confirmButton = {
            DialogPrimaryButton(text = "Close", onClick = onDismiss)
        }
    ) {
        Text(
            text = "Zero organization on input; proactive synthesis on output. Share links, photos, voice memos, or documents from anywhere with a 1-line Why Whisper, and let MemoryFlow bridge your world across Project Lenses, Weekly Collisions, and grounded conversations.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SettingsSignOutDialog(
    onDismiss: () -> Unit,
    onConfirmSignOut: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Sign out of MemoryFlow?",
        icon = Icons.AutoMirrored.Outlined.Logout,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Sign Out",
                onClick = {
                    onDismiss()
                    onConfirmSignOut()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = extColors.signOutBg,
                    contentColor = extColors.signOutFg
                )
            )
        }
    ) {
        Text(
            text = "Your memories, projects, and chat history stay safely synced in your Google account whenever you sign back in.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
