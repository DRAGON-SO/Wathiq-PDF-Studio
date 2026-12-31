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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.wathiq.pdfstudio.R
import com.wathiq.pdfstudio.core.designsystem.theme.LocalWathiqExtendedColors
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqPalette
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.isArabic
import com.wathiq.pdfstudio.feature.history.OperationHistoryScreen
import com.wathiq.pdfstudio.feature.home.HomeScreen
import com.wathiq.pdfstudio.feature.organizer.CompressScreen
import com.wathiq.pdfstudio.feature.organizer.ConvertScreen
import com.wathiq.pdfstudio.feature.organizer.OcrScreen
import com.wathiq.pdfstudio.feature.organizer.ScannerScreen
import com.wathiq.pdfstudio.feature.organizer.OrganizerScreen
import com.wathiq.pdfstudio.feature.organizer.TranslateScreen
import com.wathiq.pdfstudio.feature.reader.ReaderScreen
import com.wathiq.pdfstudio.feature.settings.LicensesScreen
import com.wathiq.pdfstudio.feature.settings.SettingsScreen
import com.wathiq.pdfstudio.feature.settings.SettingsUpdateState
import com.wathiq.pdfstudio.feature.settings.formatUpdateMegabytes
import com.wathiq.pdfstudio.feature.settings.isInstallPermissionFailure
import com.wathiq.pdfstudio.feature.settings.isUpdateFailureRetryable
import com.wathiq.pdfstudio.feature.settings.updateFailureMessage
import com.wathiq.pdfstudio.feature.settings.updateProgressPercent
import com.wathiq.pdfstudio.update.UpdateFailure
import com.wathiq.pdfstudio.update.UpdateManager
import com.wathiq.pdfstudio.update.UpdateState
import java.util.Locale
import kotlinx.coroutines.launch

object WathiqRoutes {
    const val HOME = "home"
    const val READER = "reader?uri={uri}&name={name}&assistant={assistant}"
    const val READER_BASE = "reader"
    const val ORGANIZER = "organizer"
    const val COMPRESS = "compress"
    const val CONVERT = "convert"
    const val OCR = "ocr"
    const val SCANNER = "scanner"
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

// Brand shell colours come from the design system
// (LocalWathiqExtendedColors nav* tokens: turquoise selected indicator
// with a navy label in light theme, bright turquoise with a deep-navy
// icon in dark theme), so the selected state reads the same on every
// device and cannot drift from the palette; unselected items follow
// the theme. Contrast of every pair is guarded by WathiqThemeTokensTest.

private const val ShellTransitionMs = 220

@Composable
fun WathiqNavHost(language: AppLanguage, updateManager: UpdateManager) {
    val navController = rememberNavController()

    // In-app updates. The engine is a Hilt singleton injected by
    // MainActivity and handed in here, so one check/download survives
    // navigation and configuration changes. One automatic check when
    // the app opens: the engine throttles repeats, never re-offers a
    // dismissed version, and fails silently offline, so this effect
    // firing again after a recreation cannot spam the user. A newer
    // version is announced by the HOME dialog below; tapping it starts
    // the download immediately (the engine guards against duplicates).
    val updateState by updateManager.state.collectAsStateWithLifecycle()
    val updateScope = rememberCoroutineScope()
    LaunchedEffect(updateManager) {
        updateManager.checkForUpdate(manual = false)
    }
    // A user-cancelled download/install is not an error to announce:
    // clear it straight back to the offer (or Idle) so neither the
    // dialog nor the settings card shows a "failure" they chose. The
    // cancelled version's HOME announcement is suppressed locally,
    // otherwise resetting to Available would immediately re-pop the
    // dialog the user just cancelled out of; the Settings card still
    // offers the download, and a fresh manual check (Checking) or a
    // different version clears the suppression.
    // Saveable so a rotation/recreation does not re-announce a version
    // the user just cancelled out of.
    var suppressedAvailableVersion by rememberSaveable {
        mutableStateOf<Long?>(null)
    }
    LaunchedEffect(updateState) {
        val current = updateState
        when {
            current is UpdateState.Failed &&
                current.reason == UpdateFailure.CANCELLED -> {
                suppressedAvailableVersion = current.update?.versionCode
                updateManager.resetFailure()
            }
            current is UpdateState.Checking ||
                current is UpdateState.Downloading ||
                current is UpdateState.ReadyToInstall ->
                suppressedAvailableVersion = null
            current is UpdateState.Available &&
                current.update.versionCode != suppressedAvailableVersion ->
                suppressedAvailableVersion = null
            else -> Unit
        }
    }
    val checkForUpdateManually: () -> Unit = {
        updateScope.launch { updateManager.checkForUpdate(manual = true) }
    }
    // Retry the step that actually failed: install again after a
    // permission/install failure, download again when an update is
    // known, otherwise repeat the manual check.
    val retryUpdate: () -> Unit = {
        val current = updateState
        if (current is UpdateState.Failed) {
            when {
                current.update != null &&
                    (current.reason == UpdateFailure.INSTALL_PERMISSION_DENIED ||
                        current.reason == UpdateFailure.INSTALL_FAILED) ->
                    updateManager.install()
                current.update != null -> updateManager.startDownload()
                else -> checkForUpdateManually()
            }
        }
    }
    val dismissUpdateFailure: () -> Unit = {
        val current = updateState
        if (current is UpdateState.Failed && current.update != null) {
            if (isUpdateFailureRetryable(current.reason.name)) {
                // Resetting returns to Available; suppress its HOME
                // announcement so closing the failure dialog does not
                // immediately re-pop the offer the user just closed.
                // The Settings card still offers the download, and a
                // manual check clears the suppression.
                suppressedAvailableVersion = current.update.versionCode
            }
        }
        updateManager.resetFailure()
        // A failure retrying cannot fix (signature/package mismatch,
        // downgrade, bad metadata) must not bounce straight back into
        // the same offer: remember this version as dismissed too. A
        // manual check in Settings still offers it again.
        if (current is UpdateState.Failed && current.update != null &&
            !isUpdateFailureRetryable(current.reason.name)
        ) {
            updateManager.dismissAvailable()
        }
    }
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
        navigateShellDestination(navController, currentRoute, route)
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
                                    navigateTopLevel(WathiqRoutes.READER_BASE)
                                } else {
                                    navController.navigate(
                                        "${WathiqRoutes.READER_BASE}" +
                                            "?uri=${Uri.encode(document.uri.value)}" +
                                            "&name=${Uri.encode(document.displayName)}"
                                    ) { launchSingleTop = true }
                                }
                            },
                            onOpenAssistant = {
                                navController.navigate(
                                    "${WathiqRoutes.READER_BASE}?assistant=true"
                                ) { launchSingleTop = true }
                            },
                            onOpenOrganizer = { navController.navigate(WathiqRoutes.ORGANIZER) { launchSingleTop = true } },
                            onOpenCompress = { navController.navigate(WathiqRoutes.COMPRESS) { launchSingleTop = true } },
                            onOpenConvert = { navController.navigate(WathiqRoutes.CONVERT) { launchSingleTop = true } },
                            onOpenOcr = { navController.navigate(WathiqRoutes.OCR) { launchSingleTop = true } },
                            onOpenScanner = { navController.navigate(WathiqRoutes.SCANNER) { launchSingleTop = true } },
                            onOpenTranslate = { navController.navigate(WathiqRoutes.TRANSLATE) { launchSingleTop = true } },
                            onOpenSettings = { navigateTopLevel(WathiqRoutes.SETTINGS) }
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
                            },
                            navArgument("assistant") {
                                type = NavType.BoolType
                                defaultValue = false
                            }
                        )
                    ) { entry ->
                        // navigation-compose already URL-decodes argument values.
                        val uriArg = entry.arguments?.getString("uri")
                        val nameArg = entry.arguments?.getString("name")
                        val assistantArg =
                            entry.arguments?.getBoolean("assistant") ?: false
                        ReaderScreen(
                            language = language,
                            onNavigateBack = {
                                val previousRoute =
                                    navController.previousBackStackEntry?.destination?.route
                                if (previousRoute == null ||
                                    previousRoute == WathiqRoutes.HOME
                                ) {
                                    navigateTopLevel(WathiqRoutes.HOME)
                                } else {
                                    navController.popBackStack()
                                }
                            },
                            initialDocumentUri = uriArg,
                            initialDisplayName = nameArg,
                            openAssistantInitially = assistantArg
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
                    composable(WathiqRoutes.SCANNER) {
                        ScannerScreen(
                            language = language,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenReader = { uri, name ->
                                navController.navigate(
                                    "${WathiqRoutes.READER_BASE}" +
                                        "?uri=${Uri.encode(uri.toString())}" +
                                        "&name=${Uri.encode(name)}"
                                ) { launchSingleTop = true }
                            }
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
                            onNavigateBack = { navigateTopLevel(WathiqRoutes.HOME) },
                            onOpenHistory = { navigateTopLevel(WathiqRoutes.HISTORY) },
                            effectiveLanguage = language,
                            onOpenLicenses = { navController.navigate(WathiqRoutes.LICENSES) { launchSingleTop = true } },
                            updateState = updateState.toSettingsUpdateState(),
                            onCheckForUpdate = checkForUpdateManually,
                            onDownloadUpdate = updateManager::startDownload,
                            onCancelUpdateDownload = updateManager::cancelDownload,
                            onInstallUpdate = updateManager::install,
                            onRetryUpdate = retryUpdate,
                            onDismissUpdateFailure = dismissUpdateFailure,
                            onOpenInstallPermissionSettings =
                                updateManager::openInstallPermissionSettings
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
                            onNavigateBack = { navigateTopLevel(WathiqRoutes.HOME) },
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
                    Row(modifier = Modifier.fillMaxHeight()) {
                        WathiqNavigationRail(
                            language = language,
                            currentRoute = currentRoute,
                            onNavigate = ::navigateTopLevel
                        )
                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant
                                .copy(alpha = 0.6f)
                        )
                    }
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
        // Update dialogs belong to HOME only: the announcement greets
        // the user where the app opens, and a download started there
        // reports progress in place. On Settings the updates card shows
        // the same state instead, so the two never stack; on every
        // other route the update waits quietly.
        if (currentRoute == WathiqRoutes.HOME) {
            UpdateDialogs(
                isArabic = language.isArabic,
                updateState = updateState,
                suppressedAvailableVersion = suppressedAvailableVersion,
                onDownload = updateManager::startDownload,
                onDismissAvailable = updateManager::dismissAvailable,
                onCancelDownload = updateManager::cancelDownload,
                onInstall = updateManager::install,
                onRetry = retryUpdate,
                onDismissFailure = dismissUpdateFailure,
                onOpenInstallPermissionSettings =
                    updateManager::openInstallPermissionSettings
            )
        }
    }
}

/**
 * Switches between shell destinations without contaminating their stacks.
 *
 * Home is the graph start destination and is already below every shell
 * destination. Navigating to it again with `restoreState = true` can
 * restore the stack that was saved above Home instead of revealing Home
 * itself (observed on device: Settings stayed visible after tapping Home,
 * and only tapping another tab first made Home work). Popping back to the
 * existing Home entry, while saving the outgoing tab, reveals Home in one
 * tap and preserves both Home's entry and the outgoing tab's state.
 * Other destinations use the standard multiple-back-stack options.
 */
internal fun navigateShellDestination(
    navController: NavController,
    currentRoute: String?,
    route: String
) {
    // Read the controller synchronously: the composed currentRoute can
    // lag a rapid tap sequence and wrongly reject a valid destination.
    val actualRoute = navController.currentDestination?.route ?: currentRoute
    // Shell commands are only valid from a shell root (the reader is an
    // immersive shell destination). This also ignores taps delivered by
    // the exiting bar/rail animation from Licenses or a tool, which would
    // otherwise save a nested segment as a tab stack.
    if (actualRoute !in setOf(
            WathiqRoutes.HOME,
            WathiqRoutes.READER,
            WathiqRoutes.HISTORY,
            WathiqRoutes.SETTINGS
        )
    ) return
    if (isShellDestinationSelected(actualRoute, route)) return
    if (route == WathiqRoutes.HOME &&
        navController.popBackStack(WathiqRoutes.HOME, false, true)
    ) {
        return
    }
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * True when [currentRoute] is the shell destination [route]. The reader's
 * destination route is the argument pattern [WathiqRoutes.READER], while
 * its shell entry navigates to the argument-less [WathiqRoutes.READER_BASE].
 */
internal fun isShellDestinationSelected(currentRoute: String?, route: String): Boolean =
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
        // One size for every destination, selected or not, so the
        // bar/rail never shifts when the selection moves.
        modifier = Modifier.size(24.dp)
    )
}

@Composable
private fun ShellItemLabel(destination: ShellDestination, selected: Boolean) {
    Text(
        text = stringResource(destination.labelRes),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center
    )
}

@Composable
internal fun WathiqNavigationBar(
    language: AppLanguage,
    currentRoute: String?,
    onNavigate: (String) -> Unit
) {
    val shellColors = LocalWathiqExtendedColors.current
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
                        selectedIconColor = shellColors.onNavIndicator,
                        selectedTextColor = shellColors.navSelectedLabel,
                        indicatorColor = shellColors.navIndicator,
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
    val shellColors = LocalWathiqExtendedColors.current
    ShellLocalizedContent(language) {
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            // Default window insets keep the rail clear of the status bar,
            // navigation bar and display cutouts on wide screens.
            header = {
                // Brand mark matching the Home top bar (navy tile,
                // turquoise PDF glyph). Decorative: the destinations
                // below carry the accessible labels.
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 4.dp)
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(WathiqPalette.Navy800),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PictureAsPdf,
                        contentDescription = null,
                        tint = WathiqPalette.Turquoise300,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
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
                        selectedIconColor = shellColors.onNavIndicator,
                        selectedTextColor = shellColors.navSelectedLabel,
                        indicatorColor = shellColors.navIndicator,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

/**
 * Maps the engine state into the settings feature's UI model. Only
 * display values cross over — never the APK URL or hash.
 */
private fun UpdateState.toSettingsUpdateState(): SettingsUpdateState = when (this) {
    UpdateState.Idle -> SettingsUpdateState.Idle
    UpdateState.Checking -> SettingsUpdateState.Checking
    UpdateState.UpToDate -> SettingsUpdateState.UpToDate
    is UpdateState.Available -> SettingsUpdateState.Available(
        versionName = update.versionName,
        apkSizeBytes = update.apkSizeBytes,
        notesAr = update.notesAr,
        notesEn = update.notesEn
    )
    is UpdateState.Downloading -> SettingsUpdateState.Downloading(
        versionName = update.versionName,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes
    )
    is UpdateState.Verifying -> SettingsUpdateState.Verifying
    is UpdateState.ReadyToInstall ->
        SettingsUpdateState.ReadyToInstall(versionName = update.versionName)
    is UpdateState.Installing -> SettingsUpdateState.Installing
    is UpdateState.Failed -> SettingsUpdateState.Failed(
        failureName = reason.name,
        hasUpdate = update != null
    )
}

// Brand colours for the update dialogs, matching the shell/settings
// navy-and-turquoise identity in both themes.
private val UpdateTealLight = Color(0xFF0B7F86)
private val UpdateTealDark = Color(0xFF2EC4B6)
private val UpdateNavyDeep = Color(0xFF061A30)

/**
 * The HOME update dialogs. Exactly one shows at a time, driven purely
 * by [updateState]:
 * - [UpdateState.Available]: the new-version announcement. «تنزيل
 *   وتثبيت» starts the download immediately; «لاحقًا» (or back/outside)
 *   dismisses this version until a manual check.
 * - [UpdateState.Downloading]: progress with percent and bytes, plus
 *   cancel. Not dismissible otherwise, so progress is never lost.
 * - [UpdateState.Verifying] / [UpdateState.Installing]: a busy note.
 * - [UpdateState.ReadyToInstall]: install now, or «لاحقًا» hides the
 *   dialog locally — the downloaded update stays ready and the
 *   Settings card still offers the install.
 * - [UpdateState.Failed] with a known update: the clear failure
 *   message, retry where retrying can help, and the install-permission
 *   settings shortcut for that failure. A failed check with no known
 *   update never pops a dialog here; it is reported in Settings, where
 *   the manual check was made. [UpdateState.UpToDate] likewise stays
 *   silent here and answers explicitly in Settings.
 */
@Composable
private fun UpdateDialogs(
    isArabic: Boolean,
    updateState: UpdateState,
    suppressedAvailableVersion: Long?,
    onDownload: () -> Unit,
    onDismissAvailable: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onDismissFailure: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val teal = if (dark) UpdateTealDark else UpdateTealLight

    // Version whose ready-to-install dialog the user postponed. Local
    // only: the engine state stays ReadyToInstall, so Settings can
    // still install it, and a newer version would show again. Saveable
    // so rotation/recreation does not re-pop a postponed dialog.
    var postponedReadyVersion by rememberSaveable {
        mutableStateOf<Long?>(null)
    }
    // Same for the installing note: if the installer's terminal status
    // were ever lost, the user can hide the note instead of being
    // blocked on HOME by a non-dismissible dialog; the engine state
    // and the Settings card still show Installing.
    var postponedInstallingVersion by rememberSaveable {
        mutableStateOf<Long?>(null)
    }
    LaunchedEffect(updateState) {
        if (updateState !is UpdateState.ReadyToInstall) {
            postponedReadyVersion = null
        }
        if (updateState !is UpdateState.Installing) {
            postponedInstallingVersion = null
        }
    }

    when (val current = updateState) {
        is UpdateState.Available -> {
            // Cancelled moments ago: do not re-announce on HOME (the
            // Settings card still offers this version).
            if (current.update.versionCode == suppressedAvailableVersion) return
            val update = current.update
            AlertDialog(
                onDismissRequest = onDismissAvailable,
                shape = RoundedCornerShape(20.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        tint = teal,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = if (isArabic) {
                            "يتوفر تحديث جديد"
                        } else {
                            "A new update is available"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isArabic) {
                                "الإصدار ${update.versionName}  •  " +
                                    formatUpdateMegabytes(update.apkSizeBytes)
                            } else {
                                "Version ${update.versionName}  •  " +
                                    formatUpdateMegabytes(update.apkSizeBytes)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        val notes =
                            (if (isArabic) update.notesAr else update.notesEn).trim()
                        if (notes.isNotEmpty()) {
                            Text(
                                text = notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                confirmButton = {
                    UpdateDialogPrimaryButton(
                        label = if (isArabic) "تنزيل وتثبيت" else "Download and install",
                        icon = Icons.Filled.Download,
                        dark = dark,
                        onClick = onDownload
                    )
                },
                dismissButton = {
                    UpdateDialogTextButton(
                        label = if (isArabic) "لاحقًا" else "Later",
                        teal = teal,
                        onClick = onDismissAvailable
                    )
                }
            )
        }
        is UpdateState.Downloading -> {
            val percent = updateProgressPercent(
                current.downloadedBytes,
                current.totalBytes
            )
            AlertDialog(
                // Progress must not be lost to an outside tap or back
                // press; cancelling is the explicit way out.
                onDismissRequest = {},
                shape = RoundedCornerShape(20.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        tint = teal,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = if (isArabic) {
                            "جارٍ تنزيل التحديث"
                        } else {
                            "Downloading the update"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isArabic) {
                                "الإصدار ${current.update.versionName}"
                            } else {
                                "Version ${current.update.versionName}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (percent != null) {
                            LinearProgressIndicator(
                                progress = { percent / 100f },
                                color = teal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .semantics {
                                        contentDescription = if (isArabic) {
                                            "تقدم التنزيل $percent بالمئة"
                                        } else {
                                            "Download progress $percent percent"
                                        }
                                    }
                            )
                            Text(
                                text = "$percent%  •  " +
                                    "${formatUpdateMegabytes(current.downloadedBytes)} / " +
                                    formatUpdateMegabytes(current.totalBytes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            LinearProgressIndicator(
                                color = teal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Text(
                                text = formatUpdateMegabytes(current.downloadedBytes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                confirmButton = {
                    UpdateDialogTextButton(
                        label = if (isArabic) "إلغاء التنزيل" else "Cancel download",
                        teal = teal,
                        onClick = onCancelDownload
                    )
                }
            )
        }
        is UpdateState.Verifying -> {
            UpdateBusyDialog(
                isArabic = isArabic,
                teal = teal,
                titleAr = "جارٍ التحقق من التحديث",
                titleEn = "Verifying the update",
                bodyAr = "التحقق من سلامة ملف الإصدار ${current.update.versionName} قبل التثبيت…",
                bodyEn = "Checking the integrity of version " +
                    "${current.update.versionName} before installing…"
            )
        }
        is UpdateState.ReadyToInstall -> {
            if (postponedReadyVersion != current.update.versionCode) {
                AlertDialog(
                    onDismissRequest = {
                        postponedReadyVersion = current.update.versionCode
                    },
                    shape = RoundedCornerShape(20.dp),
                    icon = {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            tint = teal,
                            modifier = Modifier.size(28.dp)
                        )
                    },
                    title = {
                        Text(
                            text = if (isArabic) {
                                "التحديث جاهز للتثبيت"
                            } else {
                                "The update is ready to install"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(
                            text = if (isArabic) {
                                "اكتمل تنزيل الإصدار ${current.update.versionName} " +
                                    "والتحقق من سلامته. اضغط تثبيت لإكمال التحديث."
                            } else {
                                "Version ${current.update.versionName} has been " +
                                    "downloaded and verified. Tap Install to finish updating."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        UpdateDialogPrimaryButton(
                            label = if (isArabic) "تثبيت" else "Install",
                            icon = Icons.Filled.Download,
                            dark = dark,
                            onClick = onInstall
                        )
                    },
                    dismissButton = {
                        UpdateDialogTextButton(
                            label = if (isArabic) "لاحقًا" else "Later",
                            teal = teal,
                            onClick = {
                                postponedReadyVersion = current.update.versionCode
                            }
                        )
                    }
                )
            }
        }
        is UpdateState.Installing -> {
            if (postponedInstallingVersion != current.update.versionCode) {
                UpdateBusyDialog(
                    isArabic = isArabic,
                    teal = teal,
                    titleAr = "جارٍ تثبيت التحديث",
                    titleEn = "Installing the update",
                    bodyAr = "تثبيت الإصدار ${current.update.versionName}…",
                    bodyEn = "Installing version " +
                        "${current.update.versionName}…",
                    onDismiss = {
                        postponedInstallingVersion = current.update.versionCode
                    }
                )
            }
        }
        is UpdateState.Failed -> {
            // Only a failure during download/install announces itself
            // here. A failed check (no known update) is answered in
            // Settings, where the manual check was made.
            if (current.update != null &&
                current.reason != UpdateFailure.CANCELLED
            ) {
                val failureName = current.reason.name
                AlertDialog(
                    onDismissRequest = onDismissFailure,
                    shape = RoundedCornerShape(20.dp),
                    icon = {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(28.dp)
                        )
                    },
                    title = {
                        Text(
                            text = if (isArabic) {
                                "تعذّر إكمال التحديث"
                            } else {
                                "The update could not be completed"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = updateFailureMessage(failureName, isArabic),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (isInstallPermissionFailure(failureName)) {
                                OutlinedButton(
                                    onClick = onOpenInstallPermissionSettings,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = teal
                                    )
                                ) {
                                    Text(
                                        text = if (isArabic) {
                                            "فتح إعدادات إذن التثبيت"
                                        } else {
                                            "Open install permission settings"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        if (isUpdateFailureRetryable(failureName)) {
                            UpdateDialogPrimaryButton(
                                label = if (isArabic) "إعادة المحاولة" else "Try again",
                                icon = Icons.Filled.Refresh,
                                dark = dark,
                                onClick = onRetry
                            )
                        }
                    },
                    dismissButton = {
                        UpdateDialogTextButton(
                            label = if (isArabic) "إغلاق" else "Dismiss",
                            teal = teal,
                            onClick = onDismissFailure
                        )
                    }
                )
            }
        }
        // Idle, Checking and UpToDate never interrupt HOME: checking is
        // silent, and "you are on the latest version" is the explicit
        // answer to a manual check in Settings.
        UpdateState.Idle,
        UpdateState.Checking,
        UpdateState.UpToDate -> Unit
    }
}

@Composable
private fun UpdateBusyDialog(
    isArabic: Boolean,
    teal: Color,
    titleAr: String,
    titleEn: String,
    bodyAr: String,
    bodyEn: String,
    // Null keeps the note non-dismissible (verification is bounded and
    // local); the installing note passes a hide action so a lost
    // installer status can never block HOME indefinitely.
    onDismiss: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = { onDismiss?.invoke() },
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = if (isArabic) titleAr else titleEn,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    color = teal,
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = if (isArabic) bodyAr else bodyEn,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
            }
        },
        confirmButton = {
            if (onDismiss != null) {
                UpdateDialogTextButton(
                    label = if (isArabic) "إخفاء" else "Hide",
                    teal = teal,
                    onClick = onDismiss
                )
            }
        }
    )
}

/** Dialog primary action, at least 48dp tall for touch access. */
@Composable
private fun UpdateDialogPrimaryButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    dark: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (dark) UpdateTealDark else UpdateTealLight,
            contentColor = if (dark) UpdateNavyDeep else Color.White
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun UpdateDialogTextButton(
    label: String,
    teal: Color,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = teal)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
    }
}
