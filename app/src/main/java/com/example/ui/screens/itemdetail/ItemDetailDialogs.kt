package com.example.ui.screens.itemdetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.app.appContainer
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import java.io.File

@Composable
internal fun AddToProjectDialog(
    itemId: String,
    allProjects: List<ProjectLens>,
    onPinToProject: (ProjectLens, String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Project Lens") },
        text = {
            if (allProjects.isEmpty()) {
                Text("Create a project in the Projects tab first, then pin memories directly to it.")
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    allProjects.forEach { project ->
                        val isPinned = itemId in project.pinnedItemIds
                        Surface(
                            onClick = {
                                onPinToProject(project, itemId)
                                onDismiss()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isPinned) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = project.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isPinned) "Pinned" else "Pin",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
internal fun EditWhisperDialog(
    currentWhisper: String?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draftWhisper by remember(currentWhisper) { mutableStateOf(currentWhisper.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Why did you save this?") },
        text = {
            OutlinedTextField(
                value = draftWhisper,
                onValueChange = { draftWhisper = it },
                placeholder = { Text("e.g. Love the color palette and pacing...") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(draftWhisper)
                }
            ) {
                Text("Save & Re-Bridge")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DeleteMemoryConfirmDialog(
    itemTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete memory?") },
        text = {
            Text("This permanently removes \"$itemTitle\" from your MemoryFlow archive.")
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun FullImageLightboxDialog(
    item: MemoryItem,
    localHighResFile: File?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val container = remember(context) { context.appContainer }
    val initialMem = remember(item.id, item.userId, localHighResFile) {
        if (localHighResFile == null) container.thumbnailDiskCache.getCachedInMemory(item.userId, item.id) else null
    }
    val decoded by produceState(
        initialValue = initialMem,
        key1 = item.id,
        key2 = item.imageBase64Thumbnail,
        key3 = localHighResFile
    ) {
        if (localHighResFile != null) {
            value = null
            return@produceState
        }
        value = container.thumbnailDiskCache.loadThumbnail(
            context = context,
            userId = item.userId,
            itemId = item.id,
            inlineBase64 = item.imageBase64Thumbnail,
            fetchRemoteMedia = {
                if (item.id.isNotBlank()) container.memoryRepository.fetchItemMediaThumbnail(item.id) else null
            }
        )
    }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (zoomScale * zoom).coerceIn(1f, 4f)
                        if (nextScale <= 1.02f) {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        } else {
                            zoomScale = nextScale
                            val maxX = (size.width * (nextScale - 1f)) / 2f
                            val maxY = (size.height * (nextScale - 1f)) / 2f
                            panOffset = Offset(
                                x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                            )
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (zoomScale > 1.2f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = 2.5f
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val imageModifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .graphicsLayer(
                    scaleX = zoomScale,
                    scaleY = zoomScale,
                    translationX = panOffset.x,
                    translationY = panOffset.y
                )

            val bmp = decoded
            when {
                localHighResFile != null -> {
                    AsyncImage(
                        model = localHighResFile,
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = imageModifier
                    )
                }
                bmp != null -> {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = imageModifier
                    )
                }
                !item.imageUrl.isNullOrBlank() -> {
                    AsyncImage(
                        model = item.imageUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = imageModifier
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.6f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 18.dp)
            ) {
                Text(
                    text = if (localHighResFile != null) {
                        "HD local copy • Pinch or double-tap to zoom"
                    } else {
                        "Cloud preview • Pinch or double-tap to zoom"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .testTag("lightbox_close_button")
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close preview",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_edit_memory)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text(stringResource(R.string.label_memory_title)) },
                    singleLine = true,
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_whisper_input")
                )
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text(stringResource(R.string.label_memory_url)) },
                    singleLine = true,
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
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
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
                        modifier = Modifier
                            .weight(1f)
                            .testTag("edit_memory_add_concept_input")
                    )
                    TextButton(
                        onClick = { addConcept() },
                        enabled = newConceptInput.isNotBlank() && draftConcepts.size < 12,
                        modifier = Modifier.testTag("edit_memory_add_concept_button")
                    ) {
                        Text(stringResource(R.string.action_add))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(draftTitle, draftBody, draftUrl, draftWhisper, draftConcepts)
                },
                enabled = draftTitle.isNotBlank(),
                modifier = Modifier.testTag("edit_memory_save_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
