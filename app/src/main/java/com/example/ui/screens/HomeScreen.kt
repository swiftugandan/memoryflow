package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.domain.DailyDotCardModel
import com.example.ui.components.DailyDotCard
import com.example.ui.components.HorizonBackdrop
import com.example.ui.screens.home.HomeBentoGrid
import com.example.ui.screens.home.HomeEmergentThemesSection
import com.example.ui.screens.home.HomeHeroHeader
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
                HomeHeroHeader(
                    userDisplayName = userDisplayName,
                    userPhotoUrl = userPhotoUrl,
                    greeting = greeting,
                    askQuery = askQuery,
                    onAskQueryChange = { askQuery = it },
                    onSubmitAsk = { q ->
                        askQuery = ""
                        onOpenChat(q)
                    },
                    onOpenArchive = onOpenArchive,
                    onOpenSettings = onOpenSettings
                )
            }

            item {
                HomeBentoGrid(
                    activeProjectsCount = activeProjectsCount,
                    activeCollisionsCount = activeCollisionsCount,
                    onOpenProjects = onOpenProjects,
                    onOpenDiscover = onOpenDiscover,
                    onOpenChat = { onOpenChat(null) },
                    onOpenCapture = onOpenCapture
                )
            }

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

            if (orderedCategories.isNotEmpty() || reviewQueueCount > 0) {
                item {
                    HomeEmergentThemesSection(
                        orderedCategories = orderedCategories,
                        categoryCounts = categoryCounts,
                        reviewQueueCount = reviewQueueCount,
                        onOpenArchiveReview = onOpenArchiveReview,
                        onOpenArchiveCategory = onOpenArchiveCategory
                    )
                }
            }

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
