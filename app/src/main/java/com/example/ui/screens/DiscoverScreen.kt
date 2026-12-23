package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ConnectionSignalEvaluator
import com.example.data.EnrichmentStatus
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.UiState
import com.example.domain.CrossClusterBridgeInsight
import com.example.domain.RecurringThemeInsight
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.formatRelativeEra
import com.example.ui.screens.discover.DiscoverCrossClusterBridgesCard
import com.example.ui.screens.discover.DiscoverRecurringThemesCard
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
fun DiscoverScreen(
    collisionsState: UiState<List<MemoryCollision>>,
    allItems: List<MemoryItem>,
    isGenerating: Boolean,
    onSparkCollision: () -> Unit,
    onDismissCollision: (String) -> Unit,
    onExploreInChat: (MemoryCollision) -> Unit,
    onCreateProjectFromCollision: (MemoryCollision) -> Unit,
    onOpenItem: (String) -> Unit,
    onConceptClick: (String) -> Unit = {},
    recurringThemes: List<RecurringThemeInsight> = emptyList(),
    crossClusterBridges: List<CrossClusterBridgeInsight> = emptyList(),
    onExploreBridge: (CrossClusterBridgeInsight) -> Unit = {}
) {
    val activeCollisions = remember(collisionsState) {
        ((collisionsState as? UiState.Success)?.data.orEmpty()).filter { !it.dismissed }
    }
    val itemsById = remember(allItems) { allItems.associateBy { it.id } }
    val enrichedSubstantiveCount = remember(allItems) {
        allItems.count {
            it.enrichmentStatusEnum() == EnrichmentStatus.ENRICHED &&
                ConnectionSignalEvaluator.isSubstantiveForConnections(it)
        }
    }
    var autoTriggered by remember { mutableStateOf(false) }

    // Proactively generate a Weekly Collision once at least 2 enriched substantive memories exist
    LaunchedEffect(collisionsState, enrichedSubstantiveCount) {
        if (!autoTriggered &&
            collisionsState is UiState.Success &&
            collisionsState.data.isEmpty() &&
            enrichedSubstantiveCount >= 2 &&
            !isGenerating
        ) {
            autoTriggered = true
            onSparkCollision()
        }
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Discover",
                        style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onSparkCollision,
                        enabled = !isGenerating,
                        modifier = Modifier.testTag("discover_refresh_button")
                    ) {
                        if (isGenerating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Generate a new collision"
                            )
                        }
                    }
                }
            }

            if (collisionsState is UiState.Loading) {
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
            } else if (collisionsState is UiState.Error) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = collisionsState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else if (activeCollisions.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "Weekly Collisions",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = if (allItems.size < 2) {
                                    "Capture at least 2 items and MemoryFlow will collide distant memories from your archive into unexpected ideas."
                                } else {
                                    "Ready to collide two contrasting saves from your collection into a fresh concept."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onSparkCollision,
                                enabled = !isGenerating && allItems.size >= 2,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.testTag("discover_spark_first_button")
                            ) {
                                Text(if (isGenerating) "Colliding..." else "Spark a Collision")
                            }
                        }
                    }
                }
            } else {
                items(activeCollisions, key = { it.id }) { collision ->
                    CollisionHeroCard(
                        collision = collision,
                        itemA = itemsById[collision.itemAId],
                        itemB = itemsById[collision.itemBId],
                        onOpenItem = onOpenItem,
                        onDismiss = { onDismissCollision(collision.id) },
                        onExplore = { onExploreInChat(collision) },
                        onTurnIntoProject = { onCreateProjectFromCollision(collision) },
                        onConceptClick = onConceptClick
                    )
                }
            }

            if (crossClusterBridges.isNotEmpty()) {
                item(key = "discover_cross_bridges") {
                    DiscoverCrossClusterBridgesCard(
                        bridges = crossClusterBridges,
                        onExploreBridge = onExploreBridge
                    )
                }
            }

            if (recurringThemes.isNotEmpty()) {
                item(key = "discover_recurring_themes") {
                    DiscoverRecurringThemesCard(
                        themes = recurringThemes,
                        onConceptClick = onConceptClick
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollisionHeroCard(
    collision: MemoryCollision,
    itemA: MemoryItem?,
    itemB: MemoryItem?,
    onOpenItem: (String) -> Unit,
    onDismiss: () -> Unit,
    onExplore: () -> Unit,
    onTurnIntoProject: () -> Unit,
    onConceptClick: (String) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collision_card_${collision.id}")
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "A surprising connection...",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss collision"
                    )
                }
            }

            // Side-by-side paired memories with + connector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollisionItemTile(
                    title = itemA?.title ?: collision.itemATitle,
                    era = formatRelativeEra(itemA?.createdAt),
                    item = itemA,
                    modifier = Modifier.weight(1f),
                    onClick = { if (itemA != null) onOpenItem(itemA.id) }
                )
                Box(
                    modifier = Modifier
                        .padding(top = 44.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(extColors.softSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                CollisionItemTile(
                    title = itemB?.title ?: collision.itemBTitle,
                    era = formatRelativeEra(itemB?.createdAt),
                    item = itemB,
                    modifier = Modifier.weight(1f),
                    onClick = { if (itemB != null) onOpenItem(itemB.id) }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = collision.headline,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = collision.synthesis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (collision.conceptTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    collision.conceptTags.forEach { tag ->
                        val exploreDesc = stringResource(R.string.cd_explore_concept, tag)
                        AssistChip(
                            onClick = { onConceptClick(tag) },
                            label = {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = extColors.softSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = null,
                            modifier = Modifier
                                .semantics { contentDescription = exploreDesc }
                                .testTag("collision_concept_chip_$tag")
                        )
                    }
                }
            }

            Button(
                onClick = onExplore,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = extColors.lavenderCtaBg,
                    contentColor = extColors.lavenderCtaFg
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("collision_explore_button_${collision.id}")
            ) {
                Text(
                    text = "Explore this idea",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }

            OutlinedButton(
                onClick = onTurnIntoProject,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("collision_to_project_button_${collision.id}")
            ) {
                Text("Turn into Project Lens")
            }
        }
    }
}

@Composable
private fun CollisionItemTile(
    title: String,
    era: String,
    item: MemoryItem?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = item != null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (item != null) {
            MemoryItemThumb(
                item = item,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
                cornerRadius = 16.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Archived",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = era,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
