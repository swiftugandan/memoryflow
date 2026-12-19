package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.ui.theme.LocalMemoryFlowColors
import kotlin.math.roundToInt

fun clusterIconFor(key: ClusterIconKey): ImageVector = when (key) {
    ClusterIconKey.SPARKLES -> Icons.Outlined.AutoAwesome
    ClusterIconKey.ARCHITECTURE -> Icons.Outlined.AccountBalance
    ClusterIconKey.LIGHTBULB -> Icons.Outlined.Lightbulb
    ClusterIconKey.PALETTE -> Icons.Outlined.Palette
    ClusterIconKey.BOOK -> Icons.Outlined.MenuBook
    ClusterIconKey.COMPASS -> Icons.Outlined.Explore
    ClusterIconKey.CODE -> Icons.Outlined.Code
    ClusterIconKey.LEAF -> Icons.Outlined.Eco
    ClusterIconKey.HEART -> Icons.Outlined.FavoriteBorder
    ClusterIconKey.FOLDER -> Icons.Outlined.Folder
}

fun intentIconFor(intent: MemoryIntent): ImageVector = when (intent) {
    MemoryIntent.INSPIRATION -> Icons.Outlined.AutoAwesome
    MemoryIntent.REFERENCE -> Icons.Outlined.MenuBook
    MemoryIntent.IDEA -> Icons.Outlined.Lightbulb
    MemoryIntent.ACTION -> Icons.Outlined.TaskAlt
    MemoryIntent.REFLECTION -> Icons.Outlined.EditNote
}

@Composable
fun clusterContainerAndContentColors(token: ClusterColorToken): Pair<Color, Color> =
    LocalMemoryFlowColors.current.clusterColors(token)

@Composable
fun SmartClusterCard(
    category: SmartCategory,
    itemCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (container, content) = clusterContainerAndContentColors(category.colorTokenEnum())
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else container,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else null,
        tonalElevation = if (selected) 2.dp else 0.dp,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("smart_cluster_card_${category.id}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else content
            Surface(
                shape = CircleShape,
                color = fg.copy(alpha = 0.14f),
                modifier = Modifier.size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = clusterIconFor(category.iconKeyEnum()),
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Column {
                Text(
                    text = category.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$itemCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.78f)
                )
            }
        }
    }
}

@Composable
fun MicroClassificationPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassificationReviewSheet(
    reviewItems: List<MemoryItem>,
    smartCategories: List<SmartCategory>,
    allProjects: List<ProjectLens>,
    onAcceptItem: (MemoryItem) -> Unit,
    onAcceptAll: () -> Unit,
    onDismissItem: (MemoryItem) -> Unit,
    onUpdateManual: (
        item: MemoryItem,
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens?
    ) -> Unit,
    onOpenItem: (String) -> Unit,
    onClose: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val categoriesById = remember(smartCategories) { smartCategories.associateBy { it.id } }
    val projectsById = remember(allProjects) { allProjects.associateBy { it.id } }
    var editingItem by remember { mutableStateOf<MemoryItem?>(null) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.classification_review_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = stringResource(R.string.classification_review_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (reviewItems.size >= 2) {
                    TextButton(
                        onClick = {
                            onAcceptAll()
                            onClose()
                        },
                        modifier = Modifier.testTag("review_sheet_accept_all_button")
                    ) {
                        Text(stringResource(R.string.action_accept_all))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (reviewItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.classification_review_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.heightIn(max = 520.dp)
                ) {
                    items(reviewItems, key = { it.id }) { item ->
                        val cat = item.categoryId?.let { categoriesById[it] }
                        val suggestedProject = item.suggestedProjectId?.let { projectsById[it] }
                        val confidencePct = item.classificationConfidence?.let { (it * 100).roundToInt() }

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("review_item_card_${item.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    MemoryItemThumb(
                                        item = item,
                                        modifier = Modifier.size(46.dp),
                                        cornerRadius = 12.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val hint = item.userWhisper?.takeIf { it.isNotBlank() }
                                            ?: item.aiSummary.take(90)
                                        if (hint.isNotBlank()) {
                                            Text(
                                                text = hint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            onClose()
                                            onOpenItem(item.id)
                                        }
                                    ) {
                                        Text("Open")
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val clusterLabel = cat?.name ?: item.categoryName ?: "Uncategorized"
                                    val (cBg, cFg) = clusterContainerAndContentColors(
                                        cat?.colorTokenEnum() ?: ClusterColorToken.SLATE
                                    )
                                    MicroClassificationPill(
                                        label = clusterLabel,
                                        icon = clusterIconFor(cat?.iconKeyEnum() ?: ClusterIconKey.SPARKLES),
                                        containerColor = cBg,
                                        contentColor = cFg
                                    )
                                    item.intentEnum()?.let { intent ->
                                        MicroClassificationPill(
                                            label = intent.label,
                                            icon = intentIconFor(intent),
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    if (confidencePct != null) {
                                        Text(
                                            text = "$confidencePct% match",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                if (suggestedProject != null) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Folder,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Link to ${suggestedProject.title}?",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                if (!item.suggestedProjectReason.isNullOrBlank()) {
                                                    Text(
                                                        text = item.suggestedProjectReason,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilledTonalButton(
                                        onClick = { onAcceptItem(item) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("review_accept_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.action_confirm))
                                    }
                                    OutlinedButton(
                                        onClick = { editingItem = item },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("review_adjust_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.action_adjust))
                                    }
                                    TextButton(
                                        onClick = { onDismissItem(item) },
                                        modifier = Modifier.testTag("review_dismiss_${item.id}")
                                    ) {
                                        Text(stringResource(R.string.action_dismiss))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val targetEdit = editingItem
    if (targetEdit != null) {
        EditClassificationDialog(
            item = targetEdit,
            smartCategories = smartCategories,
            allProjects = allProjects,
            onDismiss = { editingItem = null },
            onSave = { cat, newCatName, intent, project ->
                editingItem = null
                onUpdateManual(targetEdit, cat, newCatName, intent, project)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditClassificationDialog(
    item: MemoryItem,
    smartCategories: List<SmartCategory>,
    allProjects: List<ProjectLens>,
    onDismiss: () -> Unit,
    onSave: (
        category: SmartCategory?,
        newCategoryName: String?,
        intent: MemoryIntent?,
        linkProject: ProjectLens?
    ) -> Unit
) {
    var selectedCategoryId by remember(item.id) { mutableStateOf(item.categoryId) }
    var createNewCluster by remember(item.id) { mutableStateOf(false) }
    var newClusterName by remember(item.id) { mutableStateOf("") }
    var selectedIntent by remember(item.id) { mutableStateOf(item.intentEnum()) }
    var selectedProjectId by remember(item.id) { mutableStateOf(item.suggestedProjectId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.classification_edit_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.classification_cluster_label),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    smartCategories.forEach { cat ->
                        val selected = !createNewCluster && selectedCategoryId == cat.id
                        FilterChip(
                            selected = selected,
                            onClick = {
                                createNewCluster = false
                                selectedCategoryId = if (selected) null else cat.id
                            },
                            label = { Text(cat.name) },
                            leadingIcon = {
                                Icon(
                                    imageVector = clusterIconFor(cat.iconKeyEnum()),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    FilterChip(
                        selected = createNewCluster,
                        onClick = {
                            createNewCluster = !createNewCluster
                            if (createNewCluster) selectedCategoryId = null
                        },
                        label = { Text(stringResource(R.string.action_new_cluster)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }

                if (createNewCluster) {
                    OutlinedTextField(
                        value = newClusterName,
                        onValueChange = { newClusterName = it },
                        label = { Text(stringResource(R.string.label_new_cluster_name)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_classification_new_cluster_input")
                    )
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.classification_intent_label),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MemoryIntent.entries.forEach { intent ->
                        FilterChip(
                            selected = selectedIntent == intent,
                            onClick = {
                                selectedIntent = if (selectedIntent == intent) null else intent
                            },
                            label = { Text(intent.label) },
                            leadingIcon = {
                                Icon(
                                    imageVector = intentIconFor(intent),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }

                if (allProjects.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.classification_project_label),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        allProjects.forEach { proj ->
                            val isSelected = selectedProjectId == proj.id
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedProjectId = if (isSelected) null else proj.id
                                },
                                label = { Text(proj.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosenCat = if (createNewCluster) null else smartCategories.firstOrNull { it.id == selectedCategoryId }
                    val chosenNewName = if (createNewCluster) newClusterName.trim().takeIf { it.isNotEmpty() } else null
                    val chosenProj = allProjects.firstOrNull { it.id == selectedProjectId }
                    onSave(chosenCat, chosenNewName, selectedIntent, chosenProj)
                },
                modifier = Modifier.testTag("edit_classification_save_button")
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
