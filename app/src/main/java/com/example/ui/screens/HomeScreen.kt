package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material.icons.outlined.Tune
import coil.compose.AsyncImage
import com.example.data.CaptureType
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.domain.DailyDotCardModel
import com.example.ui.components.BrandInfinityEmblem
import com.example.ui.components.DailyDotCard
import com.example.ui.components.HorizonBackdrop
import com.example.ui.components.MemoryItemThumb
import com.example.ui.components.MicroClassificationPill
import com.example.ui.components.SmartClusterCard
import com.example.ui.components.clusterContainerAndContentColors
import com.example.ui.components.clusterIconFor
import com.example.ui.components.formatRelativeEra
import com.example.ui.components.intentIconFor
import com.example.ui.theme.LocalMemoryFlowColors
import java.util.Calendar

@Composable
fun HomeScreen(
    userDisplayName: String,
    userPhotoUrl: String?,
    itemsState: UiState<List<MemoryItem>>,
    projectsState: UiState<List<ProjectLens>>,
    activeCollisionsCount: Int,
    enrichingItemIds: Set<String>,
    smartCategories: List<SmartCategory> = emptyList(),
    reviewQueueCount: Int = 0,
    dailyDot: DailyDotCardModel? = null,
    hasMoreDailyDots: Boolean = false,
    onDailyDotPrimaryAction: (DailyDotCardModel) -> Unit = {},
    onDailyDotSecondaryAction: (DailyDotCardModel) -> Unit = {},
    onDismissDailyDot: (DailyDotCardModel) -> Unit = {},
    onOpenProjects: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenChat: (initialPrompt: String?) -> Unit,
    onOpenCapture: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenArchiveCategory: (String) -> Unit = {},
    onOpenArchiveReview: () -> Unit = {},
    onOpenItem: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    var askQuery by remember { mutableStateOf("") }

    val items = (itemsState as? UiState.Success)?.data.orEmpty()
    val itemsById = remember(items) { items.associateBy { it.id } }
    val projects = (projectsState as? UiState.Success)?.data.orEmpty()
    val categoriesById = remember(smartCategories) { smartCategories.associateBy { it.id } }
    val categoryCounts = remember(items) {
        items.groupingBy { it.categoryId.orEmpty() }.eachCount()
    }
    val orderedCategories = remember(smartCategories, categoryCounts) {
        smartCategories.sortedByDescending { categoryCounts[it.id] ?: 0 }
    }
    val activeProjectsCount = remember(projects) {
        projects.count { it.statusEnum() == ProjectStatus.IN_PROGRESS }
    }

    val greeting = remember {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        when {
            hour < 12 -> "Good morning!"
            hour < 17 -> "Good afternoon!"
            else -> "Good evening!"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizonBackdrop(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .align(Alignment.TopCenter)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Top brand row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BrandInfinityEmblem(size = 30.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "MemoryFlow",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onOpenArchive,
                            modifier = Modifier.testTag("home_search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = "Search archive",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("home_profile_button")
                        ) {
                            if (!userPhotoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = userPhotoUrl,
                                    contentDescription = "Account settings",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = userDisplayName.firstOrNull()?.uppercase() ?: "M",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Dynamic Greeting
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = greeting,
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Your ideas, perfectly connected.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Ask anything pill bar
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        shadowElevation = 3.dp,
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = askQuery,
                            onValueChange = { askQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_ask_input"),
                            placeholder = {
                                Text(
                                    text = "Ask anything...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            trailingIcon = {
                                if (askQuery.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            val q = askQuery.trim()
                                            askQuery = ""
                                            onOpenChat(q)
                                        },
                                        modifier = Modifier.testTag("home_ask_submit")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                            contentDescription = "Ask your world",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val q = askQuery.trim()
                                    if (q.isNotEmpty()) {
                                        askQuery = ""
                                        onOpenChat(q)
                                    }
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent
                            )
                        )
                    }
                }
            }

            // 2x2 Bento Grid
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        BentoActionTile(
                            title = "My Projects",
                            badge = "$activeProjectsCount active",
                            icon = Icons.Outlined.Folder,
                            background = extColors.projectsTileBg,
                            contentColor = extColors.projectsTileFg,
                            testTag = "tile_my_projects",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenProjects
                        )
                        BentoActionTile(
                            title = "Discover\nSurprises",
                            badge = if (activeCollisionsCount > 0) "$activeCollisionsCount ready" else null,
                            icon = Icons.Outlined.AutoAwesome,
                            background = extColors.discoverTileBg,
                            contentColor = extColors.discoverTileFg,
                            testTag = "tile_discover_surprises",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenDiscover
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        BentoActionTile(
                            title = "Talk to Your\nWorld",
                            badge = null,
                            icon = Icons.Outlined.GraphicEq,
                            background = extColors.talkTileBg,
                            contentColor = extColors.talkTileFg,
                            testTag = "tile_talk_to_world",
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenChat(null) }
                        )
                        BentoActionTile(
                            title = "Capture\nAnything",
                            badge = null,
                            icon = Icons.Outlined.PhotoCamera,
                            background = extColors.captureTileBg,
                            contentColor = extColors.captureTileFg,
                            testTag = "tile_capture_anything",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenCapture
                        )
                    }
                }
            }

            // Calm rotating Daily Dot insight card (zero extra LLM calls)
            item(key = "home_daily_dot_slot") {
                AnimatedVisibility(
                    visible = dailyDot != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    if (dailyDot != null) {
                        DailyDotCard(
                            dot = dailyDot,
                            hasMoreDots = hasMoreDailyDots,
                            itemsById = itemsById,
                            onPrimaryAction = onDailyDotPrimaryAction,
                            onSecondaryAction = onDailyDotSecondaryAction,
                            onDismiss = onDismissDailyDot,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }
            }

            // Emergent Themes strip (appears seamlessly once clusters or review suggestions exist)
            if (orderedCategories.isNotEmpty() || reviewQueueCount > 0) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Emergent Themes",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (reviewQueueCount > 0) {
                                Surface(
                                    onClick = onOpenArchiveReview,
                                    shape = RoundedCornerShape(999.dp),
                                    color = extColors.insightBannerBg,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("home_review_suggestions_pill")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Tune,
                                            contentDescription = null,
                                            tint = extColors.amberAccent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "$reviewQueueCount to review",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = extColors.insightBannerFg
                                        )
                                    }
                                }
                            }
                        }

                        if (orderedCategories.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(orderedCategories.take(8), key = { it.id }) { category ->
                                    SmartClusterCard(
                                        category = category,
                                        itemCount = categoryCounts[category.id] ?: 0,
                                        selected = false,
                                        onClick = { onOpenArchiveCategory(category.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Recent Finds header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Finds",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onOpenArchive,
                        modifier = Modifier.testTag("home_see_all_button")
                    ) {
                        Text("See all")
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Recent Finds content states
            when (itemsState) {
                is UiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                }

                is UiState.Error -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                        ) {
                            Text(
                                text = itemsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    if (items.isEmpty()) {
                        item {
                            EmptyArchiveCallout(
                                onCapture = onOpenCapture,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }
                    } else {
                        items(items.take(6), key = { it.id }) { memory ->
                            RecentFindRow(
                                item = memory,
                                isEnriching = memory.id in enrichingItemIds,
                                onClick = { onOpenItem(memory.id) },
                                modifier = Modifier.padding(horizontal = 20.dp),
                                smartCategoriesById = categoriesById
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BentoActionTile(
    title: String,
    badge: String?,
    icon: ImageVector,
    background: Color,
    contentColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = background,
        tonalElevation = 1.dp,
        modifier = modifier
            .height(132.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(28.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                    maxLines = 2
                )
                if (badge != null) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentFindRow(
    item: MemoryItem,
    isEnriching: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isChecked: Boolean? = null,
    smartCategoriesById: Map<String, SmartCategory> = emptyMap()
) {
    val extColors = LocalMemoryFlowColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .testTag("memory_item_card_${item.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isChecked != null) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.testTag("memory_select_checkbox_${item.id}")
                )
            }
            MemoryItemThumb(
                item = item,
                modifier = Modifier.size(56.dp),
                cornerRadius = 14.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = item.userWhisper?.takeIf { it.isNotBlank() }
                    ?: item.aiSummary.takeIf { it.isNotBlank() }
                    ?: item.sourceDomain.orEmpty()
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formatRelativeEra(item.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!item.sourceDomain.isNullOrBlank()) {
                        Text(
                            text = "• ${item.sourceDomain}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val categoryObj = item.categoryId?.let { smartCategoriesById[it] }
                val categoryLabel = categoryObj?.name ?: item.categoryName?.takeIf { it.isNotBlank() }
                val intentEnum = item.intentEnum()
                val needsReview = item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW ||
                    !item.suggestedProjectId.isNullOrBlank()
                if (categoryLabel != null || intentEnum != null || needsReview) {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (categoryLabel != null) {
                            val (cBg, cFg) = clusterContainerAndContentColors(
                                categoryObj?.colorTokenEnum() ?: ClusterColorToken.SLATE
                            )
                            MicroClassificationPill(
                                label = categoryLabel,
                                icon = clusterIconFor(categoryObj?.iconKeyEnum() ?: ClusterIconKey.SPARKLES),
                                containerColor = cBg,
                                contentColor = cFg,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        if (intentEnum != null) {
                            MicroClassificationPill(
                                label = intentEnum.label,
                                icon = intentIconFor(intentEnum),
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (needsReview) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(extColors.amberAccent)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (isEnriching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
            } else if (item.enrichmentStatusEnum() == EnrichmentStatus.FAILED) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = "Enrichment needs retry",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                val typeIcon = when (item.captureTypeEnum()) {
                    CaptureType.URL -> Icons.Outlined.Language
                    CaptureType.IMAGE -> Icons.Outlined.Image
                    CaptureType.KEEP -> Icons.Outlined.StickyNote2
                    CaptureType.DOCUMENT -> Icons.Outlined.PictureAsPdf
                    CaptureType.AUDIO -> Icons.Outlined.GraphicEq
                    CaptureType.TEXT -> Icons.Outlined.Description
                }
                Icon(
                    imageVector = typeIcon,
                    contentDescription = item.captureTypeEnum().label,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyArchiveCallout(
    onCapture: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onCapture,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("empty_archive_capture_card")
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = "Your memory world starts here",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Tap Capture Anything or share a link or screenshot from another app — MemoryFlow organizes and connects it automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
