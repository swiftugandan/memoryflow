package com.example

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.example.ui.components.DialogPrimaryButton
import com.example.ui.components.DialogSecondaryButton
import com.example.ui.components.MemoryFlowDialog
import com.example.ui.components.MemoryFlowDialogSize
import com.example.ui.components.MemoryFlowModalSheet
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ResponsiveModalsUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
    fun compactDialog_fillsProportionalWidthOnPortraitPhone() {
        var confirmed = false
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                MemoryFlowDialog(
                    onDismissRequest = {},
                    title = "Delete memory?",
                    size = MemoryFlowDialogSize.COMPACT,
                    dismissButton = { DialogSecondaryButton(text = "Cancel", onClick = {}) },
                    confirmButton = {
                        DialogPrimaryButton(
                            text = "Delete",
                            onClick = { confirmed = true },
                            isDestructive = true,
                            modifier = Modifier.testTag("test_dialog_confirm")
                        )
                    }
                ) {
                    Text("This permanently removes the selected memory.")
                }
            }
        }
        composeTestRule.waitForIdle()

        val cardNode = composeTestRule
            .onNodeWithTag("memoryflow_dialog_card")
            .assertIsDisplayed()
            .assert(hasClickAction().not())

        val bounds = cardNode.getUnclippedBoundsInRoot()

        // On 411dp portrait with 20dp margins, dialog card should be ~371dp (well above the old ~280dp thin AlertDialog)
        assertTrue(
            "Expected proportional phone width >= 350.dp, got ${bounds.width}",
            bounds.width >= 350.dp
        )
        assertTrue(
            "Expected phone margins preserved (width <= 385.dp), got ${bounds.width}",
            bounds.width <= 385.dp
        )

        composeTestRule.onNodeWithTag("test_dialog_confirm").performClick()
        assertTrue(confirmed)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
    fun formDialog_usesGenerousWidthOnPortraitPhone() {
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.DARK) {
                MemoryFlowDialog(
                    onDismissRequest = {},
                    title = "New Project Lens",
                    size = MemoryFlowDialogSize.FORM,
                    confirmButton = { DialogPrimaryButton(text = "Create", onClick = {}) }
                ) {
                    Text("Form fields")
                }
            }
        }
        composeTestRule.waitForIdle()

        val bounds = composeTestRule
            .onNodeWithTag("memoryflow_dialog_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        // On 411dp portrait with 16dp margins, form dialog should be ~379dp
        assertTrue(
            "Expected generous form dialog width >= 360.dp, got ${bounds.width}",
            bounds.width >= 360.dp
        )
        composeTestRule.onNodeWithText("New Project Lens").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
    fun dialog_backdropTapDismissesWhileCardTapStaysOpen() {
        var dismissed = false
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                MemoryFlowDialog(
                    onDismissRequest = { dismissed = true },
                    title = "Archive Notice",
                    size = MemoryFlowDialogSize.COMPACT,
                    confirmButton = { DialogPrimaryButton(text = "OK", onClick = {}) }
                ) {
                    Text("Everything is safely synced.")
                }
            }
        }
        composeTestRule.waitForIdle()

        // Tapping empty space on the dialog card itself must not dismiss the dialog.
        composeTestRule
            .onNodeWithTag("memoryflow_dialog_card")
            .performTouchInput { click(Offset(centerX, top + 8f)) }
        composeTestRule.waitForIdle()
        assertFalse("Tapping inside dialog card should not dismiss", dismissed)

        // Tapping the exposed backdrop outside the dialog card must dismiss it.
        composeTestRule
            .onNodeWithTag("memoryflow_dialog_backdrop")
            .performTouchInput { click(Offset(centerX, 12f)) }
        composeTestRule.waitForIdle()
        assertTrue("Tapping outside dialog card should dismiss", dismissed)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h1024dp-xxhdpi")
    fun dialogs_capCleanlyOnExpandedTablet() {
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                MemoryFlowDialog(
                    onDismissRequest = {},
                    title = "Edit Memory",
                    size = MemoryFlowDialogSize.FORM,
                    confirmButton = { DialogPrimaryButton(text = "Save", onClick = {}) }
                ) {
                    Text("Form content")
                }
            }
        }
        composeTestRule.waitForIdle()

        val bounds = composeTestRule
            .onNodeWithTag("memoryflow_dialog_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected tablet form dialog width >= 500.dp, got ${bounds.width}",
            bounds.width >= 500.dp
        )
        assertTrue(
            "Expected tablet form dialog width capped <= 564.dp, got ${bounds.width}",
            bounds.width <= 564.dp
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h1024dp-xxhdpi")
    fun compactDialog_capsCleanlyOnExpandedTablet() {
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.DARK) {
                MemoryFlowDialog(
                    onDismissRequest = {},
                    title = "Sign out?",
                    size = MemoryFlowDialogSize.COMPACT,
                    confirmButton = { DialogPrimaryButton(text = "Sign Out", onClick = {}) }
                ) {
                    Text("Your archive stays safely synced.")
                }
            }
        }
        composeTestRule.waitForIdle()

        val bounds = composeTestRule
            .onNodeWithTag("memoryflow_dialog_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected tablet compact dialog width >= 400.dp, got ${bounds.width}",
            bounds.width >= 400.dp
        )
        assertTrue(
            "Expected tablet compact dialog width capped <= 444.dp, got ${bounds.width}",
            bounds.width <= 444.dp
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h1024dp-xxhdpi")
    fun modalSheet_capsWidthCleanlyOnExpandedTablet() {
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                MemoryFlowModalSheet(onDismissRequest = {}) {
                    Text(
                        text = "Sheet body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val bounds = composeTestRule
            .onNodeWithTag("memoryflow_sheet_content")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected tablet modal sheet width >= 540.dp, got ${bounds.width}",
            bounds.width >= 540.dp
        )
        assertTrue(
            "Expected tablet modal sheet width capped <= 604.dp, got ${bounds.width}",
            bounds.width <= 604.dp
        )
    }
}
