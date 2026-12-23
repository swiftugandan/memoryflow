package com.example.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ChatThreadSummary
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.MemoryFlowModalSheet
import com.example.ui.theme.LocalMemoryFlowColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatThreadsModalSheet(
    threads: List<ChatThreadSummary>,
    activeThreadId: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onNewThread: () -> Unit,
    onSelectThread: (String) -> Unit,
    onTogglePin: (ChatThreadSummary) -> Unit,
    onRequestRename: (ChatThreadSummary) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filteredThreads = remember(threads, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) threads else threads.filter {
            it.title.lowercase().contains(q) || it.lastMessagePreview.lowercase().contains(q)
        }
    }

    MemoryFlowModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Conversations",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onNewThread()
                    },
                    modifier = Modifier.testTag("chat_sheet_new_thread")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddComment,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("New Chat")
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text(stringResource(R.string.hint_search_threads)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear")
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_threads_search_input")
            )
            HorizontalDivider()
            if (filteredThreads.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            "No matching conversations"
                        } else {
                            "No conversations yet"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                items(filteredThreads.take(30), key = { it.threadId }) { thread ->
                    val isSelected = thread.threadId == activeThreadId
                    Surface(
                        onClick = {
                            onDismiss()
                            onSelectThread(thread.threadId)
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            extColors.softSurface
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (thread.pinned) {
                                        Icon(
                                            imageVector = Icons.Filled.PushPin,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    Text(
                                        text = thread.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (thread.lastMessagePreview.isNotBlank()) {
                                    Text(
                                        text = "${thread.messageCount} msgs • ${thread.lastMessagePreview}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onTogglePin(thread) },
                                modifier = Modifier.testTag("chat_pin_thread_${thread.threadId}")
                            ) {
                                Icon(
                                    imageVector = if (thread.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = if (thread.pinned) {
                                        stringResource(R.string.cd_unpin_thread)
                                    } else {
                                        stringResource(R.string.cd_pin_thread)
                                    },
                                    tint = if (thread.pinned) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onRequestRename(thread) },
                                modifier = Modifier.testTag("chat_rename_thread_${thread.threadId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = stringResource(R.string.cd_rename_thread),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "Active thread",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(18.dp)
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

@Composable
internal fun RenameThreadDialog(
    thread: ChatThreadSummary,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit
) {
    var draftName by remember(thread.threadId) { mutableStateOf(thread.title) }
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.title_rename_thread),
        icon = Icons.Outlined.Edit,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
        },
        confirmButton = {
            DialogPrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = { onSave(draftName.trim().takeIf { it.isNotEmpty() }) },
                enabled = draftName.isNotBlank()
            )
        }
    ) {
        OutlinedTextField(
            value = draftName,
            onValueChange = { draftName = it },
            label = { Text(stringResource(R.string.label_thread_name)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_rename_thread_input")
        )
    }
}

@Composable
internal fun ClearChatConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "Clear this conversation?",
        icon = Icons.Outlined.DeleteOutline,
        isDestructiveIcon = true,
        size = MemoryFlowDialogSize.COMPACT,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Clear",
                onClick = onConfirm,
                isDestructive = true
            )
        }
    ) {
        Text(
            text = "This deletes the messages in this thread. Your other threads, saved memories, and projects remain untouched.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
