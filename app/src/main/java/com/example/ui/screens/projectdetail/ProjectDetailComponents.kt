package com.example.ui.screens.projectdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CoverStyle
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.ProjectCoverGraphic
import com.example.ui.components.formatRelativeEra
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun ProjectQuickNoteComposerBar(
    quickNote: String,
    onQuickNoteChange: (String) -> Unit,
    onSendNote: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = quickNote,
                onValueChange = onQuickNoteChange,
                modifier = Modifier
                    .weight(1f)
                    .testTag("project_quick_note_input"),
                placeholder = { Text("Add a note to evolve this lens...") },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSendNote() }),
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = extColors.softSurface,
                    unfocusedContainerColor = extColors.softSurface
                )
            )
            IconButton(
                onClick = onSendNote,
                enabled = quickNote.isNotBlank(),
                modifier = Modifier.testTag("project_quick_note_send")
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "Save note and refresh lens",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ProjectDetailHeroCover(
    project: ProjectLens,
    isSynthesizing: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onRefreshLens: () -> Unit,
    onRequestEdit: () -> Unit,
    onRequestDelete: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
    ) {
        ProjectCoverGraphic(
            coverStyle = project.coverStyleEnum(),
            modifier = Modifier.fillMaxSize()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBackButton) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("project_detail_back")
                ) {
                    HeroActionCircle {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onRefreshLens,
                enabled = !isSynthesizing,
                modifier = Modifier.testTag("project_refresh_lens_button")
            ) {
                HeroActionCircle {
                    if (isSynthesizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh AI Project Lens",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            IconButton(
                onClick = onRequestEdit,
                modifier = Modifier.testTag("project_edit_meta_button")
            ) {
                HeroActionCircle {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit project details",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onRequestDelete,
                modifier = Modifier.testTag("project_delete_button")
            ) {
                HeroActionCircle {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete project",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroActionCircle(content: @Composable () -> Unit) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.35f)
    ) {
        Box(
            modifier = Modifier.size(36.dp),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

@Composable
internal fun ProjectTitleHeaderSection(
    project: ProjectLens,
    onExploreInChat: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    Column(
        modifier = Modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = project.title,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f, fill = false)
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = extColors.insightBannerBg
            ) {
                Text(
                    text = project.statusEnum().label,
                    style = MaterialTheme.typography.labelMedium,
                    color = extColors.insightBannerFg,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        if (project.subtitle.isNotBlank()) {
            Text(
                text = project.subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = onExploreInChat,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("project_explore_chat_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.GraphicEq,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_explore_project_chat),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun BridgedMemoryCard(
    item: MemoryItem,
    bridgeReason: String,
    pinned: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpen)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MemoryItemThumb(
                    item = item,
                    modifier = Modifier.size(50.dp),
                    cornerRadius = 12.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${formatRelativeEra(item.createdAt)} • ${item.sourceDomain ?: item.captureTypeEnum().label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = if (pinned) "Unpin item" else "Pin to project",
                        tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (bridgeReason.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bridgeReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ProjectEditMetaDialog(
    project: ProjectLens,
    onDismiss: () -> Unit,
    onSave: (title: String, subtitle: String, coverStyle: CoverStyle) -> Unit
) {
    var editTitle by remember(project.id, project.title) { mutableStateOf(project.title) }
    var editSubtitle by remember(project.id, project.subtitle) { mutableStateOf(project.subtitle) }
    var editCover by remember(project.id, project.coverStyle) { mutableStateOf(project.coverStyleEnum()) }

    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Edit Project Details",
        icon = Icons.Outlined.Edit,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Save",
                onClick = {
                    onDismiss()
                    onSave(editTitle, editSubtitle, editCover)
                },
                enabled = editTitle.isNotBlank()
            )
        }
    ) {
        OutlinedTextField(
            value = editTitle,
            onValueChange = { editTitle = it },
            label = { Text("Project name") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = editSubtitle,
            onValueChange = { editSubtitle = it },
            label = { Text("One-line vision") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "Cover atmosphere",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CoverStyle.entries) { style ->
                FilterChip(
                    selected = editCover == style,
                    onClick = { editCover = style },
                    label = { Text(style.label) }
                )
            }
        }
    }
}

@Composable
internal fun ProjectDeleteConfirmDialog(
    projectTitle: String,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Delete project lens?",
        icon = Icons.Outlined.DeleteOutline,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Delete",
                onClick = {
                    onDismiss()
                    onConfirmDelete()
                },
                isDestructive = true
            )
        }
    ) {
        Text(
            text = "This permanently deletes \"$projectTitle\". Your saved memories remain safe in your archive.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
