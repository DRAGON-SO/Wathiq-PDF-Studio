package com.wathiq.pdfstudio.feature.home

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.storage.uri.PdfShareIntentBuilder
import com.wathiq.pdfstudio.core.storage.uri.SafeStorageManager
import com.wathiq.pdfstudio.core.storage.uri.toDocumentUri

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    language: AppLanguage,
    onOpenReader: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isArabic = language != AppLanguage.ENGLISH
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importDocument(uri.toDocumentUri())
        }
    }

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.authorizeFolder(treeUri.toDocumentUri())
        }
    }

    LaunchedEffect(viewModel, isArabic) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenDocument -> onOpenReader()
                is HomeEvent.ShareDocument -> {
                    val chooserTitle = if (isArabic) {
                        "مشاركة ${event.payload.displayName}"
                    } else {
                        "Share ${event.payload.displayName}"
                    }
                    val chooserIntent = PdfShareIntentBuilder.createShareChooserIntent(
                        payload = event.payload,
                        chooserTitle = chooserTitle
                    )
                    if (chooserIntent == null) {
                        viewModel.reportShareLaunchFailed()
                    } else {
                        try {
                            context.startActivity(chooserIntent)
                        } catch (_: ActivityNotFoundException) {
                            viewModel.reportShareLaunchFailed()
                        } catch (_: SecurityException) {
                            viewModel.reportShareLaunchFailed()
                        }
                    }
                }
                is HomeEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(formatHomeMessage(event.message, isArabic))
                }
            }
        }
    }

    val documentsByFolder = remember(uiState.allDocuments) {
        uiState.allDocuments
            .mapNotNull { it.sourceFolderUri }
            .groupingBy { it }
            .eachCount()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isArabic) "وَثيق | WATHIQ PDF" else "WATHIQ PDF STUDIO",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(
                        onClick = viewModel::syncLibrary,
                        enabled = !uiState.isSyncing
                    ) {
                        if (uiState.isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = if (isArabic) "مزامنة وتحقق" else "Sync & verify"
                            )
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = if (isArabic) "الإعدادات" else "Settings"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.isSyncing || uiState.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "workspace_actions") {
                    WorkspaceQuickActions(
                        isArabic = isArabic,
                        isBusy = uiState.isBusy,
                        onOpenReader = onOpenReader,
                        onOpenOrganizer = onOpenOrganizer,
                        onImportPdf = {
                            openDocumentLauncher.launch(SafeStorageManager.SUPPORTED_OPEN_MIME_TYPES)
                        },
                        onAddFolder = {
                            openFolderLauncher.launch(null)
                        }
                    )
                }

                uiState.errorMessage?.let { err ->
                    item(key = "error_banner") {
                        ErrorBanner(
                            message = formatHomeMessage(err, isArabic),
                            isArabic = isArabic,
                            onDismiss = viewModel::clearError
                        )
                    }
                }

                item(key = "search_bar") {
                    HomeSearchBar(
                        query = uiState.searchQuery,
                        isArabic = isArabic,
                        onQueryChange = viewModel::updateSearchQuery
                    )
                }

                if (uiState.authorizedFolders.isNotEmpty()) {
                    item(key = "authorized_folders") {
                        AuthorizedFoldersSection(
                            folders = uiState.authorizedFolders,
                            documentsByFolder = documentsByFolder,
                            selectedFolderUri = uiState.selectedFolderFilter,
                            isArabic = isArabic,
                            onToggleFolderFilter = viewModel::toggleFolderFilter,
                            onRemoveFolder = viewModel::requestRemoveFolder
                        )
                    }
                }

                item(key = "filter_sort_bar") {
                    FilterAndSortBar(
                        uiState = uiState,
                        isArabic = isArabic,
                        onSelectFilter = viewModel::selectFilter,
                        onSelectSort = viewModel::selectSortOption
                    )
                }

                when {
                    uiState.isLoading -> {
                        item(key = "loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                    uiState.isLibraryEmpty -> {
                        item(key = "empty_library") {
                            EmptyLibraryState(
                                isArabic = isArabic,
                                onImportPdf = {
                                    openDocumentLauncher.launch(SafeStorageManager.SUPPORTED_OPEN_MIME_TYPES)
                                },
                                onAddFolder = {
                                    openFolderLauncher.launch(null)
                                }
                            )
                        }
                    }
                    uiState.displayedDocuments.isEmpty() -> {
                        item(key = "empty_results") {
                            EmptyFilterResultsState(
                                isArabic = isArabic,
                                hasActiveFilters = uiState.hasActiveFilters,
                                onClearFilters = viewModel::clearFilters
                            )
                        }
                    }
                    else -> {
                        items(
                            items = uiState.displayedDocuments,
                            key = { it.uri.value }
                        ) { document ->
                            DocumentCard(
                                document = document,
                                isArabic = isArabic,
                                onOpen = { viewModel.onDocumentClicked(document) },
                                onToggleFavorite = { viewModel.toggleFavorite(document) },
                                onRename = { viewModel.requestRename(document) },
                                onShare = { viewModel.requestShare(document) },
                                onVerifyAvailability = { viewModel.verifyDocumentAvailability(document) },
                                onRemove = { viewModel.requestRemoveFromLibrary(document) }
                            )
                        }
                    }
                }
            }
        }
    }

    uiState.renameTarget?.let { target ->
        RenameDocumentDialog(
            document = target,
            error = uiState.renameError,
            isArabic = isArabic,
            isBusy = uiState.isBusy,
            onConfirm = viewModel::confirmRename,
            onDismiss = viewModel::dismissRenameDialog
        )
    }

    uiState.removeDocumentTarget?.let { target ->
        RemoveDocumentDialog(
            document = target,
            isArabic = isArabic,
            onConfirm = viewModel::confirmRemoveFromLibrary,
            onDismiss = viewModel::dismissRemoveDocumentDialog
        )
    }

    uiState.removeFolderTarget?.let { target ->
        RemoveFolderDialog(
            folder = target,
            isArabic = isArabic,
            onConfirm = viewModel::confirmRemoveFolder,
            onDismiss = viewModel::dismissRemoveFolderDialog
        )
    }
}
