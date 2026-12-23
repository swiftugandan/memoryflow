package com.example.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import com.example.ai.SemanticIndexStage
import com.example.ai.SemanticIndexStatus
import com.example.data.ArchiveExportFormat
import com.example.ui.components.BrandInfinityEmblem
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_export_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Export your $savedItemsCount memories and $projectsCount Project Lenses to a file you own.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = {
                        onDismiss()
                        onExportJson("memoryflow_backup_$dateStamp.json")
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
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
                        .height(48.dp)
                        .testTag("export_format_markdown_button")
                ) {
                    Text(ArchiveExportFormat.MARKDOWN_ZIP.label)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun SettingsDeleteAccountDialog(
    isDeletingAccount: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    var confirmInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_delete_account_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.settings_delete_account_dialog_body),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = confirmInput,
                    onValueChange = { confirmInput = it },
                    label = { Text(stringResource(R.string.settings_delete_account_type_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("delete_account_confirm_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onConfirmDelete()
                },
                enabled = confirmInput.trim().equals("DELETE", ignoreCase = false) && !isDeletingAccount,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("confirm_delete_account_button")
            ) {
                Text(stringResource(R.string.action_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun SettingsSyncDialog(
    savedItemsCount: Int,
    pendingItemsCount: Int,
    projectsCount: Int,
    onDismiss: () -> Unit,
    onEnrichPendingItems: () -> Unit
) {
    val enrichedCount = (savedItemsCount - pendingItemsCount).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cloud Sync & Librarian") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Cloud Firestore offline caching is active. Your archive stays browsable without signal and syncs automatically when online.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Enriched memories: $enrichedCount\nPending or needs retry: $pendingItemsCount\nActive Project Lenses: $projectsCount",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            if (pendingItemsCount > 0) {
                Button(
                    onClick = {
                        onDismiss()
                        onEnrichPendingItems()
                    }
                ) {
                    Text("Enrich Pending")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = if (pendingItemsCount > 0) {
            { TextButton(onClick = onDismiss) { Text("Close") } }
        } else null
    )
}

@Composable
internal fun SettingsSemanticIndexDialog(
    savedItemsCount: Int,
    semanticIndexStatus: SemanticIndexStatus,
    onDismiss: () -> Unit,
    onReindexSemantic: () -> Unit
) {
    val totalCorpus = maxOf(semanticIndexStatus.totalCorpusCount, savedItemsCount)
    val modelLabel = when (semanticIndexStatus.stage) {
        SemanticIndexStage.READY -> "Universal Sentence Encoder • Ready on device"
        SemanticIndexStage.INDEXING -> "Universal Sentence Encoder • Indexing..."
        SemanticIndexStage.DOWNLOADING_MODEL -> "Downloading Universal Sentence Encoder (~6 MB)..."
        SemanticIndexStage.DEGRADED_LEXICAL -> "Model unavailable offline • Keyword + World Map active"
        SemanticIndexStage.IDLE -> "Standing by"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("On-Device Semantic Index") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "MemoryFlow computes private neural vectors locally on your phone to power meaning-based discovery across Talk to Your World, Archive Search, Project Lenses, and Weekly Collisions.",
                    style = MaterialTheme.typography.bodyMedium
                )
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
                if (!semanticIndexStatus.errorMessage.isNullOrBlank()) {
                    Text(
                        text = semanticIndexStatus.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onReindexSemantic()
                },
                modifier = Modifier.testTag("settings_reindex_button")
            ) {
                Text(
                    if (semanticIndexStatus.stage == SemanticIndexStage.DEGRADED_LEXICAL) {
                        "Retry & Re-index"
                    } else {
                        "Re-index Archive"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
internal fun SettingsAppearanceDialog(
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Appearance") },
        text = {
            Column {
                ThemeMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onSelectThemeMode(mode)
                                onDismiss()
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = themeMode == mode,
                            onClick = {
                                onSelectThemeMode(mode)
                                onDismiss()
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = mode.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
internal fun SettingsPrivacyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Privacy & Security") },
        text = {
            Text(
                "Your MemoryFlow archive, projects, and chat history are stored strictly under your private Google account UID in Cloud Firestore with zero-trust per-user security rules. All AI synthesis calls are attested with Firebase App Check, and local high-res photos and semantic vectors remain isolated in private app storage."
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Got it") }
        }
    )
}

@Composable
internal fun SettingsAboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { BrandInfinityEmblem(size = 40.dp) },
        title = { Text("MemoryFlow") },
        text = {
            Text(
                "Zero organization on input; proactive synthesis on output. Share links, photos, voice memos, or documents from anywhere with a 1-line Why Whisper, and let MemoryFlow bridge your world across Project Lenses, Weekly Collisions, and grounded conversations."
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
internal fun SettingsSignOutDialog(
    onDismiss: () -> Unit,
    onConfirmSignOut: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign out of MemoryFlow?") },
        text = {
            Text("Your memories, projects, and chat history stay safely synced in your Google account whenever you sign back in.")
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onConfirmSignOut()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = extColors.signOutBg,
                    contentColor = extColors.signOutFg
                )
            ) {
                Text("Sign Out")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
