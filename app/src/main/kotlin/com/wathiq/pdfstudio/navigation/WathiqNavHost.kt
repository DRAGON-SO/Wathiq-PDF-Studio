package com.wathiq.pdfstudio.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.feature.history.OperationHistoryScreen
import com.wathiq.pdfstudio.feature.home.HomeScreen
import com.wathiq.pdfstudio.feature.organizer.OrganizerScreen
import com.wathiq.pdfstudio.feature.reader.ReaderScreen
import com.wathiq.pdfstudio.feature.settings.SettingsScreen

object WathiqRoutes {
    const val HOME = "home"
    const val READER = "reader"
    const val ORGANIZER = "organizer"
    const val SETTINGS = "settings"
    const val HISTORY = "history"
}

@Composable
fun WathiqNavHost(language: AppLanguage) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = WathiqRoutes.HOME
    ) {
        composable(WathiqRoutes.HOME) {
            HomeScreen(
                language = language,
                onOpenReader = { navController.navigate(WathiqRoutes.READER) },
                onOpenOrganizer = { navController.navigate(WathiqRoutes.ORGANIZER) },
                onOpenSettings = { navController.navigate(WathiqRoutes.SETTINGS) }
            )
        }
        composable(WathiqRoutes.READER) {
            ReaderScreen(
                language = language,
                onNavigateBack = { navController.popBackStack() }
            )
        }
        composable(WathiqRoutes.ORGANIZER) {
            OrganizerScreen(
                language = language,
                onNavigateBack = { navController.popBackStack() }
            )
        }
        composable(WathiqRoutes.SETTINGS) {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenHistory = { navController.navigate(WathiqRoutes.HISTORY) },
                effectiveLanguage = language
            )
        }
        composable(WathiqRoutes.HISTORY) {
            OperationHistoryScreen(
                onNavigateBack = { navController.popBackStack() },
                effectiveLanguage = language
            )
        }
    }
}
