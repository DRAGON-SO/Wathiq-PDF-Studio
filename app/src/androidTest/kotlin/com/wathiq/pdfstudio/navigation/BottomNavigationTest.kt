package com.wathiq.pdfstudio.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import org.junit.Rule
import org.junit.Test

class BottomNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsToHomeWorksInOneTapAndEveryTabSwitches() {
        composeRule.setContent {
            MaterialTheme {
                val navController = rememberNavController()
                val entry by navController.currentBackStackEntryAsState()
                val currentRoute = entry?.destination?.route
                Column {
                    NavHost(
                        navController = navController,
                        startDestination = WathiqRoutes.HOME
                    ) {
                        composable(WathiqRoutes.HOME) { Text("screen-home") }
                        composable(
                            route = WathiqRoutes.READER,
                            arguments = listOf(
                                navArgument("uri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("name") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                }
                            )
                        ) { Text("screen-reader") }
                        composable(WathiqRoutes.HISTORY) { Text("screen-history") }
                        composable(WathiqRoutes.SETTINGS) { Text("screen-settings") }
                    }
                    WathiqNavigationBar(
                        language = AppLanguage.ARABIC,
                        currentRoute = currentRoute,
                        onNavigate = { route ->
                            navigateShellDestination(navController, currentRoute, route)
                        }
                    )
                }
            }
        }

        fun tapTab(label: String) {
            composeRule.onNode(hasText(label) and hasClickAction()).performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNode(hasText("screen-home")).assertIsDisplayed()
        tapTab("الإعدادات")
        composeRule.onNode(hasText("screen-settings")).assertIsDisplayed()
        composeRule.onNode(hasText("الإعدادات") and hasClickAction()).assertIsSelected()

        // Regression: this single tap used to leave Settings visible.
        tapTab("الرئيسية")
        composeRule.onNode(hasText("screen-home")).assertIsDisplayed()
        composeRule.onNode(hasText("الرئيسية") and hasClickAction()).assertIsSelected()

        tapTab("السجل")
        composeRule.onNode(hasText("screen-history")).assertIsDisplayed()
        tapTab("الرئيسية")
        composeRule.onNode(hasText("screen-home")).assertIsDisplayed()
        tapTab("القارئ")
        composeRule.onNode(hasText("screen-reader")).assertIsDisplayed()
    }
}
