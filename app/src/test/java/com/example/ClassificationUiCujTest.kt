package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ai.HybridSearchHit
import com.example.ai.SemanticIndexStatus
import com.example.data.AutoClassificationStatus
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.ui.components.SmartClusterCard
import com.example.ui.screens.ArchiveScreen
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ClassificationUiCujTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun smartClusterCard_rendersAndRespondsToClickInDarkTheme() {
        var clicked = false
        val category = SmartCategory(
            id = "cat_design",
            name = "Spatial Design",
            iconKey = ClusterIconKey.ARCHITECTURE.value,
            colorToken = ClusterColorToken.FOREST.value
        )

        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.DARK) {
                SmartClusterCard(
                    category = category,
                    itemCount = 7,
                    selected = false,
                    onClick = { clicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Spatial Design").assertIsDisplayed()
        composeTestRule.onNodeWithText("7").assertIsDisplayed()
        composeTestRule.onNodeWithTag("smart_cluster_card_cat_design").performClick()
        composeTestRule.waitForIdle()

        assertTrue(clicked)
    }

    @Test
    fun archiveScreen_displaysFormattedClassificationProgressBanner() {
        // Pause autoAdvance because CircularProgressIndicator animates indefinitely while running
        composeTestRule.mainClock.autoAdvance = false

        val itemA = MemoryItem(
            id = "item_a",
            title = "Courtyard Daylight Sketch",
            aiSummary = "Architectural daylight study",
            classificationState = ClassificationState.AUTO_APPLIED.value
        )

        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                ArchiveScreen(
                    itemsState = UiState.Success(listOf(itemA)),
                    enrichingItemIds = emptySet(),
                    semanticIndexStatus = SemanticIndexStatus(),
                    onHybridSearch = { _, list ->
                        list.map { HybridSearchHit(it, 0.0, null, true, false) }
                    },
                    autoClassificationStatus = AutoClassificationStatus(
                        isRunning = true,
                        stageLabel = "Classifying 12 of 40 memories…",
                        classifiedCount = 12,
                        totalCount = 40,
                        reviewQueueCount = 0
                    ),
                    onBack = {},
                    onOpenItem = {},
                    onOpenCapture = {}
                )
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.onNodeWithTag("archive_auto_classify_progress_pill").assertIsDisplayed()
        composeTestRule.onNodeWithText("Classifying 12 of 40 memories…").assertIsDisplayed()
    }

    @Test
    fun archiveScreen_filtersMemoriesWhenSmartClusterCardTapped() {
        val designCat = SmartCategory(id = "cat_design", name = "Spatial Design")
        val codeCat = SmartCategory(id = "cat_code", name = "Systems Engineering")

        val itemA = MemoryItem(
            id = "item_a",
            title = "Courtyard Daylight Sketch",
            aiSummary = "Architectural daylight study",
            categoryId = "cat_design",
            categoryName = "Spatial Design",
            intent = MemoryIntent.INSPIRATION.value,
            classificationState = ClassificationState.AUTO_APPLIED.value
        )
        val itemB = MemoryItem(
            id = "item_b",
            title = "WorkManager Retry Backoff Notes",
            aiSummary = "Exponential backoff tips",
            categoryId = "cat_code",
            categoryName = "Systems Engineering",
            intent = MemoryIntent.REFERENCE.value,
            classificationState = ClassificationState.NEEDS_REVIEW.value
        )

        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                ArchiveScreen(
                    itemsState = UiState.Success(listOf(itemA, itemB)),
                    enrichingItemIds = emptySet(),
                    semanticIndexStatus = SemanticIndexStatus(),
                    onHybridSearch = { _, list ->
                        list.map { HybridSearchHit(it, 0.0, null, true, false) }
                    },
                    smartCategories = listOf(designCat, codeCat),
                    reviewQueueItems = listOf(itemB),
                    autoClassificationStatus = AutoClassificationStatus(
                        isRunning = false,
                        stageLabel = null,
                        classifiedCount = 1,
                        totalCount = 2,
                        reviewQueueCount = 1
                    ),
                    onBack = {},
                    onOpenItem = {},
                    onOpenCapture = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Courtyard Daylight Sketch").assertIsDisplayed()
        composeTestRule.onNodeWithText("WorkManager Retry Backoff Notes").assertIsDisplayed()

        // Tap the Spatial Design cluster filter card
        composeTestRule.onNodeWithTag("smart_cluster_card_cat_design").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Courtyard Daylight Sketch").assertIsDisplayed()
        composeTestRule.onNodeWithText("WorkManager Retry Backoff Notes").assertDoesNotExist()
    }
}
