package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CoverStyle
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.UiState
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.ProjectCoverGraphic

@Composable
fun ProjectsScreen(
    projectsState: UiState<List<ProjectLens>>,
    existingItemIds: Set<String>,
    onOpenProject: (String) -> Unit,
    onCreateProject: (
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle
    ) -> Unit,
    selectedProjectId: String? = null
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    val allProjects = (projectsState as? UiState.Success)?.data.orEmpty()
    val activeProjects = remember(allProjects) {
        allProjects.filter { it.statusEnum() != ProjectStatus.IDEA }
    }
    val ideaProjects = remember(allProjects) {
        allProjects.filter { it.statusEnum() == ProjectStatus.IDEA }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "My Projects",
                        style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier.testTag("create_project_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Create new project",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            when (projectsState) {
                is UiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }

                is UiState.Error -> {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = projectsState.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    if (allProjects.isEmpty()) {
                        item {
                            Surface(
                                onClick = { showCreateDialog = true },
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("empty_projects_cta")
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Text(
                                        text = "Start your first Project Lens",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Jot rough, messy thoughts about what you are building and watch MemoryFlow pull relevant items from your archive with 1-sentence bridges.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        if (activeProjects.isNotEmpty()) {
                            items(activeProjects, key = { it.id }) { project ->
                                ProjectListCard(
                                    project = project,
                                    existingItemIds = existingItemIds,
                                    selected = selectedProjectId == project.id,
                                    onClick = { onOpenProject(project.id) }
                                )
                            }
                        }

                        item {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lightbulb,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Ideas Library",
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                        }

                        if (ideaProjects.isEmpty()) {
                            item {
                                Surface(
                                    onClick = { showCreateDialog = true },
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Tap + to park rough sparks here as Ideas until you are ready to build them.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                        } else {
                            items(ideaProjects, key = { it.id }) { idea ->
                                ProjectListCard(
                                    project = idea,
                                    existingItemIds = existingItemIds,
                                    selected = selectedProjectId == idea.id,
                                    onClick = { onOpenProject(idea.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { title, subtitle, brainDump, status, coverStyle ->
                showCreateDialog = false
                onCreateProject(title, subtitle, brainDump, status, coverStyle)
            }
        )
    }
}

@Composable
private fun ProjectListCard(
    project: ProjectLens,
    existingItemIds: Set<String>,
    selected: Boolean,
    onClick: () -> Unit
) {
    val linkedCount = remember(project.matchedItemIds, project.pinnedItemIds, existingItemIds) {
        (project.matchedItemIds + project.pinnedItemIds)
            .distinct()
            .count { it in existingItemIds }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .testTag("project_card_${project.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProjectCoverGraphic(
                coverStyle = project.coverStyleEnum(),
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Spacer(Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = project.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (project.subtitle.isNotBlank()) {
                    Text(
                        text = project.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "$linkedCount relevant items • ${project.statusEnum().label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "Open project",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, ProjectStatus, CoverStyle) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    var brainDump by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(ProjectStatus.IN_PROGRESS) }
    var coverStyle by remember { mutableStateOf(CoverStyle.STUDIO) }

    MemoryFlowDialog(
        onDismissRequest = onDismiss,
        title = "New Project Lens",
        subtitle = "MemoryFlow will bridge relevant past saves into this space.",
        icon = Icons.Outlined.Folder,
        size = MemoryFlowDialogSize.FORM,
        dismissButton = {
            DialogSecondaryButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            DialogPrimaryButton(
                text = "Create",
                onClick = { onCreate(title, subtitle, brainDump, status, coverStyle) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_project_button")
            )
        }
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Project name") },
            placeholder = { Text("e.g. Backyard Studio") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("project_title_input")
        )
        OutlinedTextField(
            value = subtitle,
            onValueChange = { subtitle = it },
            label = { Text("One-line vision") },
            placeholder = { Text("e.g. Turn the garden into a calm studio") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = brainDump,
            onValueChange = { brainDump = it },
            label = { Text("Rough thoughts (Brain Dump)") },
            placeholder = { Text("Write messy ideas—MemoryFlow will bridge relevant past saves...") },
            minLines = 3,
            maxLines = 5,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("project_brain_dump_input")
        )
        Text(
            text = "Stage",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ProjectStatus.entries) { candidate ->
                FilterChip(
                    selected = status == candidate,
                    onClick = { status = candidate },
                    label = { Text(candidate.label) }
                )
            }
        }
        Text(
            text = "Cover atmosphere",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CoverStyle.entries) { style ->
                FilterChip(
                    selected = coverStyle == style,
                    onClick = { coverStyle = style },
                    label = { Text(style.label) }
                )
            }
        }
    }
}
