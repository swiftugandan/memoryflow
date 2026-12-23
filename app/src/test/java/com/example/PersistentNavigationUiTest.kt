package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.navigation.ArchiveRoute
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.DiscoverRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.ItemDetailRoute
import com.example.ui.navigation.MoreRoute
import com.example.ui.navigation.ProjectDetailRoute
import com.example.ui.navigation.ProjectsRoute
import com.example.ui.shell.MemoryFlowNavigationBar
import com.example.ui.shell.resolveSelectedTabClass
import com.example.ui.shell.tabClassForKey
import com.example.ui.shell.tabKeyForClass
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PersistentNavigationUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun bottomNavigationBar_staysVisibleAcrossSubScreensAndReturnsToTabRoot() {
        composeTestRule.setContent {
            MemoryFlowTheme(themeMode = ThemeMode.LIGHT) {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                var lastTabKey by rememberSaveable { mutableStateOf("home") }
                val selectedTabClass = resolveSelectedTabClass(
                    currentDestination = backStackEntry?.destination,
                    fallbackTabClass = tabClassForKey(lastTabKey)
                )
                LaunchedEffect(selectedTabClass) {
                    lastTabKey = tabKeyForClass(selectedTabClass)
                }

                fun navigateTopLevel(route: Any) {
                    val popped = navController.popBackStack(route, inclusive = false)
                    if (!popped) {
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = false }
                            launchSingleTop = true
                            restoreState = false
                        }
                    }
                }

                Scaffold(
                    bottomBar = {
                        MemoryFlowNavigationBar(
                            selectedTabClass = selectedTabClass,
                            onSelectRoute = ::navigateTopLevel
                        )
                    }
                ) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        NavHost(navController = navController, startDestination = HomeRoute) {
                            composable<HomeRoute> {
                                Button(
                                    onClick = { navController.navigate(ArchiveRoute()) },
                                    modifier = Modifier.testTag("go_archive")
                                ) { Text("Home Screen") }
                            }
                            composable<ProjectsRoute> {
                                Button(
                                    onClick = { navController.navigate(ProjectDetailRoute("p1")) },
                                    modifier = Modifier.testTag("go_project_detail")
                                ) { Text("Projects Screen") }
                            }
                            composable<DiscoverRoute> { Text("Discover Screen") }
                            composable<MoreRoute> { Text("More Screen") }
                            composable<ArchiveRoute> {
                                Button(
                                    onClick = { navController.navigate(ItemDetailRoute("m1")) },
                                    modifier = Modifier.testTag("go_item_detail")
                                ) { Text("Archive Screen") }
                            }
                            composable<ProjectDetailRoute> { Text("Project Detail Screen") }
                            composable<ItemDetailRoute> {
                                Button(
                                    onClick = { navController.navigate(ChatRoute) },
                                    modifier = Modifier.testTag("go_chat")
                                ) { Text("Item Detail Screen") }
                            }
                            composable<ChatRoute> { Text("Chat Screen") }
                        }
                    }
                }
            }
        }

        // Start on Home: bottom menu visible, Home selected
        composeTestRule.onNodeWithTag("memoryflow_bottom_nav_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tab_home").assertIsSelected()

        // Navigate Home -> Archive -> ItemDetail -> Chat: bottom menu remains visible on every sub-screen
        composeTestRule.onNodeWithTag("go_archive").performClick()
        composeTestRule.onNodeWithText("Archive Screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memoryflow_bottom_nav_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tab_home").assertIsSelected()

        composeTestRule.onNodeWithTag("go_item_detail").performClick()
        composeTestRule.onNodeWithText("Item Detail Screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memoryflow_bottom_nav_bar").assertIsDisplayed()

        composeTestRule.onNodeWithTag("go_chat").performClick()
        composeTestRule.onNodeWithText("Chat Screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memoryflow_bottom_nav_bar").assertIsDisplayed()

        // Jump to Projects -> ProjectDetail, then tap Projects tab again -> returns cleanly to Projects root
        composeTestRule.onNodeWithTag("nav_tab_projects").performClick()
        composeTestRule.onNodeWithText("Projects Screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tab_projects").assertIsSelected()

        composeTestRule.onNodeWithTag("go_project_detail").performClick()
        composeTestRule.onNodeWithText("Project Detail Screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memoryflow_bottom_nav_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tab_projects").assertIsSelected()

        composeTestRule.onNodeWithTag("nav_tab_projects").performClick()
        composeTestRule.onNodeWithText("Projects Screen").assertIsDisplayed()
    }
}
