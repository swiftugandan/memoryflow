package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.ai.EntityChipUiModel
import com.example.ai.EntitySummary
import com.example.ai.HybridSearchHit
import com.example.ai.ItemDetailInsightsUiState
import com.example.ai.ItemNeighborhood
import com.example.ai.NeighborTier
import com.example.ai.SemanticIndexStatus
import com.example.ai.SemanticNeighbor
import com.example.data.MemoryItem
import com.example.data.UiState
import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotKind
import com.example.ui.screens.ArchiveScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ItemDetailScreen
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class QuickWinsUiCujTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun homeScreen_displaysDailyDotCardAndTriggersActions() {
        var primaryClicked = false
        var dismissed = false

        val itemA = MemoryItem(id = "m1", title = "Timber Acoustic Slats", aiSummary = "Wood slat spacing study")
        val itemB = MemoryItem(id = "m2", title = "Concert Hall Reverb", aiSummary = "Decay time curve")
        val dot = DailyDotCardModel(
            id = "echo:m1:m2",
            kind = DailyDotKind.TIME_CAPSULE_ECHO,
            eyebrow = "Time Capsule Echo",
            headline = "Your new note echoes a memory from 3 months ago",
            body = "\"Timber Acoustic Slats\" shares a surprising thread with \"Concert Hall Reverb\".",
            primaryCtaLabel = "Compare in Chat",
            secondaryCtaLabel = "Open Memory",
            primaryItemId = "m1",
            secondaryItemId = "m2",
            relatedItemIds = listOf("m1", "m2")
        )

        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                HomeScreen(
                    userDisplayName = "Alex",
                    userPhotoUrl = null,
                    itemsState = UiState.Success(listOf(itemA, itemB)),
                    projectsState = UiState.Success(emptyList()),
                    activeCollisionsCount = 0,
                    enrichingItemIds = emptySet(),
                    dailyDot = dot,
                    hasMoreDailyDots = true,
                    onDailyDotPrimaryAction = { primaryClicked = true },
                    onDismissDailyDot = { dismissed = true },
                    onOpenProjects = {},
                    onOpenDiscover = {},
                    onOpenChat = {},
                    onOpenCapture = {},
                    onOpenArchive = {},
                    onOpenItem = {},
                    onOpenSettings = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_daily_dot_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Your new note echoes a memory from 3 months ago").assertIsDisplayed()

        composeTestRule.onNodeWithTag("home_daily_dot_primary_cta").performClick()
        composeTestRule.onNodeWithTag("home_daily_dot_dismiss").performClick()
        composeTestRule.waitForIdle()

        assertTrue(primaryClicked)
        assertTrue(dismissed)
    }

    @Test
    fun itemDetailScreen_rendersEntityChipsAndCrossDomainEchoCompareAction() {
        var clickedEntity: String? = null
        var comparedPair: Pair<String, String>? = null

        val source = MemoryItem(
            id = "src",
            title = "Braun T3 Radio Design",
            aiSummary = "Minimalist portable radio grid layout.",
            concepts = listOf("industrial design"),
            entities = listOf("Dieter Rams")
        )
        val echoNeighbor = MemoryItem(
            id = "echo_1",
            title = "OP-1 Synth Tactile Controls",
            aiSummary = "Color-coded rotary encoders for portable music."
        )

        val insights = ItemDetailInsightsUiState(
            entityChips = listOf(
                EntityChipUiModel(
                    key = "dieter rams",
                    displayName = "Dieter Rams",
                    count = 4,
                    isBridgeEntity = true
                )
            ),
            neighborhood = ItemNeighborhood(
                sourceItemId = "src",
                echoes = listOf(
                    SemanticNeighbor(
                        item = echoNeighbor,
                        tier = NeighborTier.CROSS_DOMAIN_ECHO,
                        cosineSimilarity = 0.44f,
                        rationale = "Spans Audio & Hardware · 2 months apart"
                    )
                )
            )
        )

        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.DARK) {
                ItemDetailScreen(
                    item = source,
                    allItems = listOf(source, echoNeighbor),
                    allProjects = emptyList(),
                    isEnriching = false,
                    onBack = {},
                    onToggleBookmark = {},
                    onReEnrich = {},
                    onUpdateWhisper = { _, _ -> },
                    onDeleteItem = {},
                    onOpenRelatedItem = {},
                    onOpenProject = {},
                    onPinToProject = { _, _ -> },
                    onAskAboutItem = {},
                    insightsState = insights,
                    onEntityClick = { clickedEntity = it },
                    onCompareInChat = { a, b -> comparedPair = a.id to b.id }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("item_entity_chip_dieter rams")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals("Dieter Rams", clickedEntity)

        composeTestRule.onNodeWithTag("item_neighbor_card_echo_1")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("item_neighbor_compare_chat_echo_1")
            .performScrollTo()
            .performClick()
        assertEquals("src" to "echo_1", comparedPair)
    }

    @Test
    fun archiveScreen_entityDirectoryFiltersAndShowsContextBanner() {
        var askedEntity: String? = null
        var askedSeedIds: List<String> = emptyList()

        val itemA = MemoryItem(
            id = "m1",
            title = "Braun Radio Study",
            aiSummary = "Industrial design notes",
            entities = listOf("Dieter Rams")
        )
        val itemB = MemoryItem(
            id = "m2",
            title = "Sourdough Hydration Log",
            aiSummary = "78% hydration Tartine method",
            entities = listOf("Chad Robertson")
        )
        val catalog = listOf(
            EntitySummary(
                key = "dieter rams",
                displayName = "Dieter Rams",
                count = 1,
                clusterIds = setOf("c1", "c2"),
                clusterNames = listOf("Design", "Audio"),
                itemIds = listOf("m1")
            ),
            EntitySummary(
                key = "chad robertson",
                displayName = "Chad Robertson",
                count = 1,
                clusterIds = setOf("c3"),
                clusterNames = listOf("Cooking"),
                itemIds = listOf("m2")
            )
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
                    entityCatalog = catalog,
                    onAskWorldAboutEntity = { name, ids ->
                        askedEntity = name
                        askedSeedIds = ids
                    },
                    onBack = {},
                    onOpenItem = {},
                    onOpenCapture = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Open Entity Directory sheet and select Dieter Rams
        composeTestRule.onNodeWithTag("archive_entity_filter_chip").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("archive_entity_directory_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("archive_entity_row_dieter rams").performClick()
        composeTestRule.waitForIdle()

        // Verify filter applied and context banner works
        composeTestRule.onNodeWithTag("archive_entity_context_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("Braun Radio Study").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sourdough Hydration Log").assertDoesNotExist()

        composeTestRule.onNodeWithTag("archive_entity_banner_ask_world").performClick()
        composeTestRule.waitForIdle()

        assertEquals("Dieter Rams", askedEntity)
        assertEquals(listOf("m1"), askedSeedIds)
    }
}
