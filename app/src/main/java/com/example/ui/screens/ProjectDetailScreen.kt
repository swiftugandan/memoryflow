package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.CitationFormatter
import com.example.ai.HybridSearchHit
import com.example.ai.LocalMemoryRetriever
import com.example.data.CoverStyle
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.ui.screens.projectdetail.BridgedMemoryCard
import com.example.ui.screens.projectdetail.ProjectDeleteConfirmDialog
import com.example.ui.screens.projectdetail.ProjectDetailHeroCover
import com.example.ui.screens.projectdetail.ProjectEditMetaDialog
import com.example.ui.screens.projectdetail.ProjectQuickNoteComposerBar
import com.example.ui.screens.projectdetail.ProjectTitleHeaderSection
import com.example.ui.screens.projectdetail.projectIdeasTabItems
import com.example.ui.screens.projectdetail.projectNotesTabItems
import kotlinx.coroutines.delay

@Composable
fun ProjectDetailScreen(
    project: ProjectLens?,
    allItems: List<MemoryItem>,
    isSynthesizing: Boolean,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onRefreshLens: (ProjectLens) -> Unit,
    onAddQuickNote: (ProjectLens, String) -> Unit,
    onRemoveQuickNote: (ProjectLens, Int) -> Unit,
    onEditProjectMeta: (ProjectLens, String, String, CoverStyle) -> Unit,
    onSaveBrainDump: (ProjectLens, String, ProjectStatus) -> Unit,
    onTogglePinItem: (ProjectLens, String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onExploreInChat: (ProjectLens) -> Unit = {},
    onHybridSearch: suspend (String, List<MemoryItem>) -> List<HybridSearchHit> = { q, pool ->
        LocalMemoryRetriever.rankSearch(q, pool).map {
            HybridSearchHit(item = it, rrfScore = 0.0, cosineSimilarity = null, lexicalMatched = true, isSemanticOnly = false)
        }
    },
    semanticIndexReady: Boolean = false,
    showBackButton: Boolean = true
) {
    if (project == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Project not found", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onBack) { Text("Back") }
            }
        }
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var quickNote by remember(project.id) { mutableStateOf("") }
    var archiveFilterQuery by remember(project.id) { mutableStateOf("") }
    var draftBrainDump by remember(project.id, project.brainDump) { mutableStateOf(project.brainDump) }
    var draftStatus by remember(project.id, project.status) { mutableStateOf(project.statusEnum()) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val itemsById = remember(allItems) { allItems.associateBy { it.id } }
    val matchedPairs = remember(project.matchedItemIds, project.matchedBridges, itemsById) {
        project.matchedItemIds.mapIndexedNotNull { idx, id ->
            val item = itemsById[id] ?: return@mapIndexedNotNull null
            val rawBridge = project.matchedBridges.getOrNull(idx)
                ?: "Connected semantically to ${project.title}."
            item to CitationFormatter.cleanProse(rawBridge, itemsById)
        }
    }
    val displaySynthesis = remember(project.aiSynthesis, itemsById) {
        CitationFormatter.cleanProse(project.aiSynthesis, itemsById)
    }
    val pinnedItems = remember(project.pinnedItemIds, itemsById) {
        project.pinnedItemIds.mapNotNull { itemsById[it] }
    }
    val unpinnedPool = remember(allItems, project.pinnedItemIds) {
        allItems.filter { it.id !in project.pinnedItemIds }
    }
    val instantUnpinnedHits = remember(unpinnedPool, archiveFilterQuery) {
        val base = if (archiveFilterQuery.isBlank()) {
            unpinnedPool.take(40)
        } else {
            LocalMemoryRetriever.rankSearch(archiveFilterQuery, unpinnedPool).take(40)
        }
        base.map { item ->
            HybridSearchHit(
                item = item,
                rrfScore = 0.0,
                cosineSimilarity = null,
                lexicalMatched = true,
                isSemanticOnly = false
            )
        }
    }
    var hybridUnpinnedHits by remember(project.id) { mutableStateOf<List<HybridSearchHit>?>(null) }

    LaunchedEffect(archiveFilterQuery, unpinnedPool, semanticIndexReady) {
        val trimmed = archiveFilterQuery.trim()
        if (trimmed.isEmpty()) {
            hybridUnpinnedHits = null
            return@LaunchedEffect
        }
        delay(180L)
        hybridUnpinnedHits = onHybridSearch(trimmed, unpinnedPool).take(50)
    }

    val unpinnedHits = if (archiveFilterQuery.isBlank()) instantUnpinnedHits else (hybridUnpinnedHits ?: instantUnpinnedHits)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            ProjectQuickNoteComposerBar(
                quickNote = quickNote,
                onQuickNoteChange = { quickNote = it },
                onSendNote = {
                    if (quickNote.isNotBlank()) {
                        val text = quickNote
                        quickNote = ""
                        onAddQuickNote(project, text)
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    ProjectDetailHeroCover(
                        project = project,
                        isSynthesizing = isSynthesizing,
                        showBackButton = showBackButton,
                        onBack = onBack,
                        onRefreshLens = { onRefreshLens(project) },
                        onRequestEdit = { showEditDialog = true },
                        onRequestDelete = { showDeleteConfirm = true }
                    )
                }

                item {
                    ProjectTitleHeaderSection(
                        project = project,
                        onExploreInChat = { onExploreInChat(project) }
                    )
                }

                item {
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = Color.Transparent,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("Ideas") },
                            modifier = Modifier.testTag("project_tab_ideas")
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("Related (${pinnedItems.size})") },
                            modifier = Modifier.testTag("project_tab_related")
                        )
                        Tab(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            text = { Text("Notes") },
                            modifier = Modifier.testTag("project_tab_notes")
                        )
                    }
                }

                when (selectedTab) {
                    0 -> projectIdeasTabItems(
                        project = project,
                        allItemsCount = allItems.size,
                        displaySynthesis = displaySynthesis,
                        matchedPairs = matchedPairs,
                        isSynthesizing = isSynthesizing,
                        onRefreshLens = onRefreshLens,
                        onOpenItem = onOpenItem,
                        onTogglePinItem = onTogglePinItem
                    )

                    1 -> {
                        item {
                            Text(
                                text = "Pinned to ${project.title}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }
                        if (pinnedItems.isEmpty()) {
                            item {
                                Text(
                                    text = "Pin any item from Ideas or from your archive below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        } else {
                            items(pinnedItems, key = { "pin_${it.id}" }) { item ->
                                BridgedMemoryCard(
                                    item = item,
                                    bridgeReason = item.aiSummary.ifBlank { item.userWhisper.orEmpty() },
                                    pinned = true,
                                    onOpen = { onOpenItem(item.id) },
                                    onTogglePin = { onTogglePinItem(project, item.id) },
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        }

                        if (unpinnedPool.isNotEmpty()) {
                            item {
                                Column(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Pin from your archive (${unpinnedPool.size})",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    if (semanticIndexReady) {
                                        Text(
                                            text = stringResource(R.string.label_hybrid_search_active),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    OutlinedTextField(
                                        value = archiveFilterQuery,
                                        onValueChange = { archiveFilterQuery = it },
                                        placeholder = { Text(stringResource(R.string.hint_hybrid_pin_picker)) },
                                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                        trailingIcon = if (archiveFilterQuery.isNotEmpty()) {
                                            {
                                                IconButton(onClick = { archiveFilterQuery = "" }) {
                                                    Icon(Icons.Outlined.Close, contentDescription = "Clear filter")
                                                }
                                            }
                                        } else null,
                                        singleLine = true,
                                        shape = RoundedCornerShape(20.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("project_archive_filter_input")
                                    )
                                }
                            }
                            if (unpinnedHits.isEmpty()) {
                                item {
                                    Text(
                                        text = "No archive memories match \"$archiveFilterQuery\".",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )
                                }
                            } else {
                                items(unpinnedHits, key = { "avail_${it.item.id}" }) { hit ->
                                    Column(
                                        modifier = Modifier.padding(horizontal = 20.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (hit.isSemanticOnly && archiveFilterQuery.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier
                                                    .padding(start = 6.dp)
                                                    .testTag("project_pin_semantic_badge_${hit.item.id}")
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.AutoAwesome,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text = stringResource(R.string.label_related_by_meaning),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                                    )
                                                }
                                            }
                                        }
                                        BridgedMemoryCard(
                                            item = hit.item,
                                            bridgeReason = hit.item.userWhisper?.takeIf { it.isNotBlank() }
                                                ?: hit.item.aiSummary,
                                            pinned = false,
                                            onOpen = { onOpenItem(hit.item.id) },
                                            onTogglePin = { onTogglePinItem(project, hit.item.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    2 -> projectNotesTabItems(
                        project = project,
                        draftBrainDump = draftBrainDump,
                        draftStatus = draftStatus,
                        onBrainDumpChange = { draftBrainDump = it },
                        onStatusChange = { draftStatus = it },
                        onSaveBrainDump = onSaveBrainDump,
                        onRemoveQuickNote = onRemoveQuickNote
                    )
                }
            }
        }
    }

    if (showEditDialog) {
        ProjectEditMetaDialog(
            project = project,
            onDismiss = { showEditDialog = false },
            onSave = { title, subtitle, cover -> onEditProjectMeta(project, title, subtitle, cover) }
        )
    }

    if (showDeleteConfirm) {
        ProjectDeleteConfirmDialog(
            projectTitle = project.title,
            onDismiss = { showDeleteConfirm = false },
            onConfirmDelete = { onDeleteProject(project.id) }
        )
    }
}
