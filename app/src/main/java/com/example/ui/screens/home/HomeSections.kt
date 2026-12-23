package com.example.ui.screens.home

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.SmartCategory
import com.example.ui.components.BrandInfinityEmblem
import com.example.ui.components.SmartClusterCard
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun HomeHeroHeader(
    userDisplayName: String,
    userPhotoUrl: String?,
    greeting: String,
    askQuery: String,
    onAskQueryChange: (String) -> Unit,
    onSubmitAsk: (String) -> Unit,
    onOpenArchive: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            shadowElevation = 3.dp,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = askQuery,
                onValueChange = onAskQueryChange,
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
                            onClick = { onSubmitAsk(askQuery.trim()) },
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
                        if (q.isNotEmpty()) onSubmitAsk(q)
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

@Composable
internal fun HomeBentoGrid(
    activeProjectsCount: Int,
    activeCollisionsCount: Int,
    onOpenProjects: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenCapture: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
                onClick = onOpenChat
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

@Composable
internal fun HomeEmergentThemesSection(
    orderedCategories: List<SmartCategory>,
    categoryCounts: Map<String, Int>,
    reviewQueueCount: Int,
    onOpenArchiveReview: () -> Unit,
    onOpenArchiveCategory: (String) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
