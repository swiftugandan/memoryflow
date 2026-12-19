package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.ai.CitationFormatter
import com.example.ai.HybridSearchHit
import com.example.ai.LocalMemoryRetriever
import com.example.data.CoverStyle
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.ProjectCoverGraphic
import com.example.ui.components.formatRelativeEra
import com.example.ui.theme.LocalMemoryFlowColors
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

    val extColors = LocalMemoryFlowColors.current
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

    val unpinnedHits = if (archiveFilterQuery.isBlank()) {
        instantUnpinnedHits
    } else {
        hybridUnpinnedHits ?: instantUnpinnedHits
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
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
                        onValueChange = { quickNote = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("project_quick_note_input"),
                        placeholder = { Text("Add a note to evolve this lens...") },
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (quickNote.isNotBlank()) {
                                val text = quickNote
                                quickNote = ""
                                onAddQuickNote(project, text)
                            }
                        }),
                        shape = RoundedCornerShape(26.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = extColors.softSurface,
                            unfocusedContainerColor = extColors.softSurface
                        )
                    )
                    IconButton(
                        onClick = {
                            if (quickNote.isNotBlank()) {
                                val text = quickNote
                                quickNote = ""
                                onAddQuickNote(project, text)
                            }
                        },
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
                // Hero cover header
                item {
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
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.35f)
                                    ) {
                                        Box(
                                            modifier = Modifier.size(36.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                                contentDescription = stringResource(R.string.action_back),
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = { onRefreshLens(project) },
                                enabled = !isSynthesizing,
                                modifier = Modifier.testTag("project_refresh_lens_button")
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.35f)
                                ) {
                                    Box(
                                        modifier = Modifier.size(36.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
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
                            }
                            IconButton(
                                onClick = { showEditDialog = true },
                                modifier = Modifier.testTag("project_edit_meta_button")
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.35f)
                                ) {
                                    Box(
                                        modifier = Modifier.size(36.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Edit project details",
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.testTag("project_delete_button")
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.35f)
                                ) {
                                    Box(
                                        modifier = Modifier.size(36.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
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
                }

                // Title + Status + Subtitle
                item {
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
                            onClick = { onExploreInChat(project) },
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

                // Tabs: Ideas | Related | Notes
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
                    // Tab 0: Live Context Tray + AI Bridges
                    0 -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = extColors.insightBannerBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = extColors.insightBannerFg,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = if (isSynthesizing) {
                                                "Scanning your memory archive..."
                                            } else {
                                                "Live Context Synthesis"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = extColors.insightBannerFg
                                        )
                                        Text(
                                            text = displaySynthesis.ifBlank {
                                                "Here are relevant items from your memory that connect to ${project.title}. Tap refresh as your notes evolve."
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = extColors.insightBannerFg
                                        )
                                    }
                                }
                            }
                        }

                        if (matchedPairs.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "No bridged memories yet",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = if (allItems.isEmpty()) {
                                                "Capture a few links, quotes, or screenshots first, then refresh this lens to surface tailored 1-sentence bridges."
                                            } else {
                                                "Tap below to scan your ${allItems.size} saved memories and surface tailored 1-sentence bridges."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (allItems.isNotEmpty()) {
                                            Button(
                                                onClick = { onRefreshLens(project) },
                                                enabled = !isSynthesizing,
                                                shape = RoundedCornerShape(20.dp),
                                                modifier = Modifier.testTag("project_empty_synthesize_button")
                                            ) {
                                                Text(if (isSynthesizing) "Synthesizing..." else "Synthesize Connections")
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            items(matchedPairs, key = { it.first.id }) { (memory, bridge) ->
                                BridgedMemoryCard(
                                    item = memory,
                                    bridgeReason = bridge,
                                    pinned = memory.id in project.pinnedItemIds,
                                    onOpen = { onOpenItem(memory.id) },
                                    onTogglePin = { onTogglePinItem(project, memory.id) },
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        }
                    }

                    // Tab 1: Pinned & Archive Picker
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

                    // Tab 2: Messy Brain Dump + Quick Notes
                    2 -> {
                        item {
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Messy Brain Dump",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                OutlinedTextField(
                                    value = draftBrainDump,
                                    onValueChange = { draftBrainDump = it },
                                    minLines = 5,
                                    maxLines = 10,
                                    placeholder = { Text("Pour rough ideas here—MemoryFlow bridges them to your archive...") },
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("project_brain_dump_editor")
                                )
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(ProjectStatus.entries) { st ->
                                        FilterChip(
                                            selected = draftStatus == st,
                                            onClick = { draftStatus = st },
                                            label = { Text(st.label) }
                                        )
                                    }
                                }
                                Button(
                                    onClick = { onSaveBrainDump(project, draftBrainDump, draftStatus) },
                                    shape = RoundedCornerShape(22.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("project_save_brain_dump_button")
                                ) {
                                    Text("Save & Refresh Project Lens")
                                }
                            }
                        }

                        if (project.notes.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Quick Notes",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                            itemsIndexed(project.notes) { idx, note ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = note,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(onClick = { onRemoveQuickNote(project, idx) }) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Remove note",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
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
    }

    if (showEditDialog) {
        var editTitle by remember(project.id, project.title) { mutableStateOf(project.title) }
        var editSubtitle by remember(project.id, project.subtitle) { mutableStateOf(project.subtitle) }
        var editCover by remember(project.id, project.coverStyle) { mutableStateOf(project.coverStyleEnum()) }

        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("Edit Project Details") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("Project name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editSubtitle,
                        onValueChange = { editSubtitle = it },
                        label = { Text("One-line vision") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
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
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEditDialog = false
                        onEditProjectMeta(project, editTitle, editSubtitle, editCover)
                    },
                    enabled = editTitle.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete project lens?") },
            text = {
                Text("This permanently deletes \"${project.title}\". Your saved memories remain safe in your archive.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteProject(project.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BridgedMemoryCard(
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
