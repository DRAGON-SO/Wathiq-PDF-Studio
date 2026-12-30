package com.wathiq.pdfstudio.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.net.Uri
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.wathiq.pdfstudio.R
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.feature.history.OperationHistoryScreen
import com.wathiq.pdfstudio.feature.home.HomeScreen
import com.wathiq.pdfstudio.feature.organizer.CompressScreen
import com.wathiq.pdfstudio.feature.organizer.ConvertScreen
import com.wathiq.pdfstudio.feature.organizer.OcrScreen
import com.wathiq.pdfstudio.feature.organizer.OrganizerScreen
import com.wathiq.pdfstudio.feature.organizer.TranslateScreen
import com.wathiq.pdfstudio.feature.reader.ReaderScreen
import com.wathiq.pdfstudio.feature.settings.LicensesScreen
import com.wathiq.pdfstudio.feature.settings.SettingsScreen
import java.util.Locale

object WathiqRoutes {
    const val HOME = "home"
    const val READER = "reader?uri={uri}&name={name}"
    const val READER_BASE = "reader"
    const val ORGANIZER = "organizer"
    const val COMPRESS = "compress"
    const val CONVERT = "convert"
    const val OCR = "ocr"
    const val TRANSLATE = "translate"
    const val SETTINGS = "settings"
    const val HISTORY = "history"
    const val LICENSES = "licenses"
}

/**
 * One top-level destination shown in the app shell (bottom bar on phones,
 * navigation rail on wide screens). [route] is the navigation target; for
 * the reader that is the argument-less base route, exactly as Home already
 * navigates to it.
 */
private data class ShellDestination(
    val route: String,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val ShellDestinations = listOf(
    ShellDestination(
        route = WathiqRoutes.HOME,
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home
    ),
    ShellDestination(
        route = WathiqRoutes.READER_BASE,
        labelRes = R.string.nav_reader,
        selectedIcon = Icons.AutoMirrored.Filled.MenuBook,
        unselectedIcon = Icons.AutoMirrored.Outlined.MenuBook
    ),
    ShellDestination(
        route = WathiqRoutes.HISTORY,
        labelRes = R.string.nav_history,
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History
    ),
    ShellDestination(
        route = WathiqRoutes.SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)

/**
 * Routes where the shell navigation stays visible. The reader is immersive
 * (it owns its bottom bar) and the organizer/tools are focused workflows
 * entered from Home, so the shell hides there and returns on the way back.
 * Every route and callback below is unchanged by the shell.
 */
private val ShellVisibleRoutes = setOf(
    WathiqRoutes.HOME,
    WathiqRoutes.HISTORY,
    WathiqRoutes.SETTINGS
)

// Brand shell colours: turquoise selected indicator with a navy label in
// light theme, bright turquoise with a deep-navy icon in dark theme. These
// are fixed brand colours (not dynamic colour) so the selected state reads
// the same on every device; unselected items follow the theme.
private val ShellIndicatorLight = Color(0xFF0E7C86)
private val ShellSelectedIconLight = Color.White
private val ShellSelectedLabelLight = Color(0xFF0B2A4A)
private val ShellIndicatorDark = Color(0xFF2DD4BF)
private val ShellSelectedIconDark = Color(0xFF062A3A)
private val ShellSelectedLabelDark = Color(0xFF7FE3D4)

private const val ShellTransitionMs = 220

@Composable
fun WathiqNavHost(language: AppLanguage) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showShell = currentRoute in ShellVisibleRoutes
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // System navigation-bar icons, route-aware. MainActivity forces light
    // status-bar icons for the navy top bars, but leaves the navigation bar
    // on enableEdgeToEdge's default auto style, which follows the *system*
    // theme: dark icons in light mode. That is right for the shell/tools
    // (theme surface at the bottom) yet unreadable on the reader's fixed
    // navy bottom bar, and wrong whenever the in-app theme differs from
    // the system one. So: light icons on the reader route in both themes,
    // theme-matching icons everywhere else, reapplied on every route or
    // theme change so leaving the reader restores the other screens.
    // (isAppearanceLightNavigationBars = true means dark icons for a light
    // bar; the controller is a no-op below API 26, where the default scrim
    // from enableEdgeToEdge still separates the icons from the content.)
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val lightNavigationBar =
        currentRoute != WathiqRoutes.READER && !darkTheme
    val view = LocalView.current
    SideEffect {
        if (!view.isInEditMode) {
            var context: Context? = view.context
            while (context is ContextWrapper && context !is Activity) {
                context = context.baseContext
            }
            (context as? Activity)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view)
                    .isAppearanceLightNavigationBars = lightNavigationBar
            }
        }
    }

    fun navigateTopLevel(route: String) {
        if (isShellDestinationSelected(currentRoute, route)) return
        navController.navigate(route) {
            // Standard top-level behaviour: one copy of each destination,
            // its state (scroll, reader document) restored on return.
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Light, direction-aware destination transitions: a short fade with a
    // small slide from the trailing side (mirrored in RTL), reversed on pop.
    val slideSign = if (isRtl) -1 else 1

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useRail = maxWidth >= 600.dp

        val content: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier = modifier) {
                NavHost(
                    navController = navController,
                    startDestination = WathiqRoutes.HOME,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        fadeIn(tween(ShellTransitionMs)) +
                            slideInHorizontally(tween(ShellTransitionMs)) {
                                slideSign * it / 24
                            }
                    },
                    exitTransition = { fadeOut(tween(ShellTransitionMs)) },
                    popEnterTransition = { fadeIn(tween(ShellTransitionMs)) },
                    popExitTransition = {
                        fadeOut(tween(ShellTransitionMs)) +
                            slideOutHorizontally(tween(ShellTransitionMs)) {
                                slideSign * it / 24
                            }
                    }
                ) {
                    composable(WathiqRoutes.HOME) {
                        HomeScreen(
                            language = language,
                            onOpenReader = { document ->
                                if (document == null) {
                                    navController.navigate(WathiqRoutes.READER_BASE) {
                                        launchSingleTop = true
                                    }
                                } else {
                                    navController.navigate(
                                        "${WathiqRoutes.READER_BASE}" +
                                            "?uri=${Uri.encode(document.uri.value)}" +
                                            "&name=${Uri.encode(document.displayName)}"
                                    ) { launchSingleTop = true }
                                }
                            },
                            onOpenOrganizer = { navController.navigate(WathiqRoutes.ORGANIZER) { launchSingleTop = true } },
                            onOpenCompress = { navController.navigate(WathiqRoutes.COMPRESS) { launchSingleTop = true } },
                            onOpenConvert = { navController.navigate(WathiqRoutes.CONVERT) { launchSingleTop = true } },
                            onOpenOcr = { navController.navigate(WathiqRoutes.OCR) { launchSingleTop = true } },
                            onOpenTranslate = { navController.navigate(WathiqRoutes.TRANSLATE) { launchSingleTop = true } },
                            onOpenSettings = { navController.navigate(WathiqRoutes.SETTINGS) { launchSingleTop = true } }
                        )
                    }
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
                    ) { entry ->
                        // navigation-compose already URL-decodes argument values.
                        val uriArg = entry.arguments?.getString("uri")
                        val nameArg = entry.arguments?.getString("name")
                        ReaderScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() },
                            initialDocumentUri = uriArg,
                            initialDisplayName = nameArg
                        )
                    }
                    composable(WathiqRoutes.ORGANIZER) {
                        OrganizerScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(WathiqRoutes.COMPRESS) {
                        CompressScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(WathiqRoutes.CONVERT) {
                        ConvertScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(WathiqRoutes.OCR) {
                        OcrScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(WathiqRoutes.TRANSLATE) {
                        TranslateScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(WathiqRoutes.SETTINGS) {
                        SettingsScreen(
                            onNavigateBack = { navController.popBackStack() },
                            onOpenHistory = { navController.navigate(WathiqRoutes.HISTORY) { launchSingleTop = true } },
                            effectiveLanguage = language,
                            onOpenLicenses = { navController.navigate(WathiqRoutes.LICENSES) { launchSingleTop = true } }
                        )
                    }
                    composable(WathiqRoutes.LICENSES) {
                        LicensesScreen(
                            onNavigateBack = { navController.popBackStack() },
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
        }

        if (useRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                // The rail sits on the start side, so Row + RTL places it
                // correctly in both languages without manual mirroring.
                AnimatedVisibility(
                    visible = showShell,
                    // Expand/shrink from the start side so the content
                    // resizes smoothly with the rail in both directions.
                    enter = fadeIn(tween(ShellTransitionMs)) +
                        expandHorizontally(tween(ShellTransitionMs)),
                    exit = fadeOut(tween(ShellTransitionMs)) +
                        shrinkHorizontally(tween(ShellTransitionMs))
                ) {
                    WathiqNavigationRail(
                        language = language,
                        currentRoute = currentRoute,
                        onNavigate = ::navigateTopLevel
                    )
                }
                // With a rail the content still reaches the bottom edge, so
                // each screen keeps handling the navigation-bar inset itself.
                content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                // While the bottom bar is shown it owns the navigation-bar
                // inset; consuming it here stops each screen's own Scaffold
                // from adding the same inset again above the bar. When the
                // bar hides (reader/tools) screens get the inset back.
                content(
                    Modifier
                        .weight(1f)
                        .then(
                            if (showShell) {
                                Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                            } else {
                                Modifier
                            }
                        )
                )
                AnimatedVisibility(
                    visible = showShell,
                    // Expand/shrink vertically so the content above the
                    // bar resizes smoothly instead of jumping.
                    enter = fadeIn(tween(ShellTransitionMs)) +
                        expandVertically(tween(ShellTransitionMs)),
                    exit = fadeOut(tween(ShellTransitionMs)) +
                        shrinkVertically(tween(ShellTransitionMs))
                ) {
                    Column {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        )
                        WathiqNavigationBar(
                            language = language,
                            currentRoute = currentRoute,
                            onNavigate = ::navigateTopLevel
                        )
                    }
                }
            }
        }
    }
}

/**
 * True when [currentRoute] is the shell destination [route]. The reader's
 * destination route is the argument pattern [WathiqRoutes.READER], while
 * its shell entry navigates to the argument-less [WathiqRoutes.READER_BASE],
 * so a plain equality check would never mark the reader selected (and the
 * top-level re-tap guard would never fire for it).
 */
private fun isShellDestinationSelected(currentRoute: String?, route: String): Boolean =
    currentRoute == route ||
        (route == WathiqRoutes.READER_BASE && currentRoute == WathiqRoutes.READER)

/**
 * String resources follow the device locale, but the shell labels must
 * follow the in-app language choice. This provides a context localised to
 * [language] for the shell only; screens keep their existing language
 * handling untouched.
 */
@Composable
private fun ShellLocalizedContent(
    language: AppLanguage,
    content: @Composable () -> Unit
) {
    val baseContext = LocalContext.current
    val localizedContext = remember(language, baseContext) {
        if (language == AppLanguage.SYSTEM) {
            baseContext
        } else {
            baseContext.withLocale(Locale(language.tag))
        }
    }
    CompositionLocalProvider(LocalContext provides localizedContext) {
        content()
    }
}

private fun Context.withLocale(locale: Locale): Context {
    val configuration = Configuration(resources.configuration)
    configuration.setLocale(locale)
    configuration.setLocales(LocaleList(locale))
    return createConfigurationContext(configuration)
}

@Composable
private fun ShellItemIcon(destination: ShellDestination, selected: Boolean) {
    Icon(
        imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
        // The visible label names the destination for accessibility;
        // a description here would be read out twice.
        contentDescription = null,
        modifier = Modifier.size(24.dp)
    )
}

@Composable
private fun ShellItemLabel(destination: ShellDestination, selected: Boolean) {
    Text(
        text = stringResource(destination.labelRes),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1
    )
}

@Composable
private fun WathiqNavigationBar(
    language: AppLanguage,
    currentRoute: String?,
    onNavigate: (String) -> Unit
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    ShellLocalizedContent(language) {
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 3.dp
            // Default window insets: the bar pads itself for the system
            // navigation bar and display cutouts (edge-to-edge safe).
        ) {
            ShellDestinations.forEach { destination ->
                val selected = isShellDestinationSelected(currentRoute, destination.route)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onNavigate(destination.route) },
                    icon = { ShellItemIcon(destination, selected) },
                    label = { ShellItemLabel(destination, selected) },
                    alwaysShowLabel = true,
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor =
                            if (dark) ShellSelectedIconDark else ShellSelectedIconLight,
                        selectedTextColor =
                            if (dark) ShellSelectedLabelDark else ShellSelectedLabelLight,
                        indicatorColor =
                            if (dark) ShellIndicatorDark else ShellIndicatorLight,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
private fun WathiqNavigationRail(
    language: AppLanguage,
    currentRoute: String?,
    onNavigate: (String) -> Unit
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    ShellLocalizedContent(language) {
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
            // Default window insets keep the rail clear of the status bar,
            // navigation bar and display cutouts on wide screens.
        ) {
            ShellDestinations.forEach { destination ->
                val selected = isShellDestinationSelected(currentRoute, destination.route)
                NavigationRailItem(
                    selected = selected,
                    onClick = { onNavigate(destination.route) },
                    icon = { ShellItemIcon(destination, selected) },
                    label = { ShellItemLabel(destination, selected) },
                    alwaysShowLabel = true,
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor =
                            if (dark) ShellSelectedIconDark else ShellSelectedIconLight,
                        selectedTextColor =
                            if (dark) ShellSelectedLabelDark else ShellSelectedLabelLight,
                        indicatorColor =
                            if (dark) ShellIndicatorDark else ShellIndicatorLight,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}
