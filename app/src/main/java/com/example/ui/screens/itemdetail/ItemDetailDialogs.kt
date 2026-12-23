package com.example.ui.screens.itemdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize

@Composable
internal fun AddToProjectDialog(
    itemId: String,
    allProjects: List<ProjectLens>,
    onPinToProject: (ProjectLens, String) -> Unit,
    onDismiss: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Add to Project Lens",
        icon = Icons.Outlined.Folder,
        size = MemoryFlowDialogSize.FORM,
        confirmButton = {
            DialogSecondaryButton(text = "Close", onClick = onDismiss)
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
                    val isPinned = itemId in project.pinnedItemIds
                    Surface(
                        onClick = {
                            onPinToProject(project, itemId)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isPinned) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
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
                                text = if (isPinned) "Pinned" else "Pin",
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
internal fun EditWhisperDialog(
    currentWhisper: String?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draftWhisper by remember(currentWhisper) { mutableStateOf(currentWhisper.orEmpty()) }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Why did you save this?",
        subtitle = "MemoryFlow uses your whisper to bridge related ideas.",
        icon = Icons.Outlined.AutoAwesome,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Save & Re-Bridge",
                onClick = { onSave(draftWhisper) }
            )
        }
    ) {
        OutlinedTextField(
            value = draftWhisper,
            onValueChange = { draftWhisper = it },
            placeholder = { Text("e.g. Love the color palette and pacing...") },
            minLines = 3,
            maxLines = 5,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun DeleteMemoryConfirmDialog(
    itemTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Delete memory?",
        icon = Icons.Outlined.DeleteOutline,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Delete",
                onClick = onConfirm,
                isDestructive = true
            )
        }
    ) {
        Text(
            text = "This permanently removes \"$itemTitle\" from your MemoryFlow archive.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditMemoryDialog(
    item: MemoryItem,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        rawText: String,
        rawUrl: String,
        whisper: String,
        concepts: List<String>
    ) -> Unit
) {
    var draftTitle by remember(item.id, item.title) { mutableStateOf(item.title) }
    var draftWhisper by remember(item.id, item.userWhisper) { mutableStateOf(item.userWhisper.orEmpty()) }
    var draftUrl by remember(item.id, item.rawUrl) { mutableStateOf(item.rawUrl.orEmpty()) }
    var draftBody by remember(item.id, item.rawText) { mutableStateOf(item.rawText.orEmpty()) }
    var draftConcepts by remember(item.id, item.concepts) { mutableStateOf(item.concepts) }
    var newConceptInput by remember(item.id) { mutableStateOf("") }

    fun addConcept() {
        val cleaned = newConceptInput.trim()
        if (cleaned.isNotEmpty() && draftConcepts.size < 12 && draftConcepts.none { it.equals(cleaned, ignoreCase = true) }) {
            draftConcepts = draftConcepts + cleaned
            newConceptInput = ""
        }
    }

    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.title_edit_memory),
        icon = Icons.Outlined.Edit,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
        },
        confirmButton = {
            DialogPrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = {
                    onSave(draftTitle, draftBody, draftUrl, draftWhisper, draftConcepts)
                },
                enabled = draftTitle.isNotBlank(),
                modifier = Modifier.testTag("edit_memory_save_button")
            )
        }
    ) {
        OutlinedTextField(
            value = draftTitle,
            onValueChange = { draftTitle = it },
            label = { Text(stringResource(R.string.label_memory_title)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_memory_title_input")
        )
        OutlinedTextField(
            value = draftWhisper,
            onValueChange = { draftWhisper = it },
            label = { Text(stringResource(R.string.label_memory_whisper)) },
            minLines = 1,
            maxLines = 3,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_memory_whisper_input")
        )
        OutlinedTextField(
            value = draftUrl,
            onValueChange = { draftUrl = it },
            label = { Text(stringResource(R.string.label_memory_url)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_memory_url_input")
        )
        OutlinedTextField(
            value = draftBody,
            onValueChange = { draftBody = it },
            label = { Text(stringResource(R.string.label_memory_body)) },
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_memory_body_input")
        )
        Text(
            text = "${stringResource(R.string.label_memory_concepts)} (${draftConcepts.size}/12)",
            style = MaterialTheme.typography.labelLarge
        )
        if (draftConcepts.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                draftConcepts.forEach { tag ->
                    val removeDesc = stringResource(R.string.cd_remove_concept, tag)
                    InputChip(
                        selected = false,
                        onClick = { draftConcepts = draftConcepts.filterNot { it == tag } },
                        label = { Text(tag, style = MaterialTheme.typography.labelMedium) },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = removeDesc,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = newConceptInput,
                onValueChange = { newConceptInput = it },
                placeholder = { Text(stringResource(R.string.hint_add_concept)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("edit_memory_add_concept_input")
            )
            TextButton(
                onClick = { addConcept() },
                enabled = newConceptInput.isNotBlank() && draftConcepts.size < 12,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("edit_memory_add_concept_button")
            ) {
                Text(stringResource(R.string.action_add))
            }
        }
    }
}
