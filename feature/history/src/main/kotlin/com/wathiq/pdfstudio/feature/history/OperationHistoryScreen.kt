package com.wathiq.pdfstudio.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wathiq.pdfstudio.core.common.model.OperationStatus
import com.wathiq.pdfstudio.core.common.model.OperationType
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.isArabic
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Local visual tokens for this screen only; history logic is unchanged. */
private object HistoryPalette {
    val Navy = Color(0xFF0A2540)
    val Teal = Color(0xFF0B7F86)
    val TealBright = Color(0xFF2EC4B6)
    val LightBackground = Color(0xFFF2F7F9)
    val DarkBackground = Color(0xFF071523)
    val LightCard = Color(0xFFFFFFFF)
    val DarkCard = Color(0xFF0E2438)
    val LightBorder = Color(0xFFD7E6EC)
    val DarkBorder = Color(0xFF21445E)
    val Amber = Color(0xFF9A6700)
    val AmberDark = Color(0xFFFFC766)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationHistoryScreen(
    onNavigateBack: () -> Unit,
    effectiveLanguage: AppLanguage,
    viewModel: OperationHistoryViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val deletionConfirmation by viewModel.deletionConfirmation.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val isArabic = effectiveLanguage.isArabic
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pageBackground = if (dark) HistoryPalette.DarkBackground else HistoryPalette.LightBackground
    val cardColor = if (dark) HistoryPalette.DarkCard else HistoryPalette.LightCard
    val borderColor = if (dark) HistoryPalette.DarkBorder else HistoryPalette.LightBorder

    LaunchedEffect(message, isArabic) {
        val current = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(current.text(isArabic))
        viewModel.consumeMessage()
    }

    Scaffold(
        containerColor = pageBackground,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = HistoryPalette.Navy,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isArabic) "سجل العمليات" else "Operation history",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isArabic) "رجوع" else "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::requestClearAll,
                        enabled = deletionConfirmation == null &&
                            (state is OperationHistoryUiState.Content ||
                                state == OperationHistoryUiState.NoResults)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = if (isArabic) {
                                "مسح سجل العمليات بالكامل"
                            } else {
                                "Clear all operation history"
                            }
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HistoryPalette.Navy,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OperationHistorySearchField(
                query = filter.query,
                isArabic = isArabic,
                cardColor = cardColor,
                dark = dark,
                onQueryChange = viewModel::onSearchQueryChange,
                onClearSearch = viewModel::clearSearch
            )
            OperationHistoryFilterBar(
                filter = filter,
                isArabic = isArabic,
                cardColor = cardColor,
                borderColor = borderColor,
                dark = dark,
                onSelectType = viewModel::selectType,
                onSelectStatus = viewModel::selectStatus,
                onClearFilters = viewModel::clearFilters
            )
            Box(modifier = Modifier.fillMaxSize()) {
                when (val current = state) {
                    OperationHistoryUiState.Loading -> HistoryStateCard(
                        cardColor = cardColor,
                        borderColor = borderColor,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        CircularProgressIndicator(
                            color = HistoryPalette.Teal,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = if (isArabic) {
                                "جارٍ تحميل سجل العمليات…"
                            } else {
                                "Loading operation history…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                    }

                    OperationHistoryUiState.Empty -> HistoryStateCard(
                        cardColor = cardColor,
                        borderColor = borderColor,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        StateIcon(Icons.Filled.History, dark)
                        Text(
                            text = if (isArabic) "لا توجد عمليات بعد" else "No operations yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (isArabic) {
                                "ستظهر هنا آخر العمليات التي تتم على ملفاتك ومجلداتك."
                            } else {
                                "Your latest file and folder operations will appear here."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    OperationHistoryUiState.Error -> HistoryStateCard(
                        cardColor = cardColor,
                        borderColor = borderColor,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Error,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = if (isArabic) {
                                "تعذّر تحميل سجل العمليات"
                            } else {
                                "Could not load operation history"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = viewModel::retry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HistoryPalette.Teal,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isArabic) "إعادة المحاولة" else "Retry")
                        }
                    }

                    OperationHistoryUiState.NoResults -> HistoryStateCard(
                        cardColor = cardColor,
                        borderColor = borderColor,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        StateIcon(Icons.Filled.Search, dark)
                        Text(
                            text = if (isArabic) {
                                "لا توجد عمليات مطابقة للبحث أو التصفية"
                            } else {
                                "No operations match the search or filter"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (isArabic) {
                                "جرّب تغيير عبارة البحث أو نوع العملية أو حالتها."
                            } else {
                                "Try changing the search text, operation type, or status."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (filter.query.isNotEmpty()) {
                                TextButton(onClick = viewModel::clearSearch) {
                                    Text(if (isArabic) "مسح البحث" else "Clear search")
                                }
                            }
                            if (filter.hasTypeOrStatus) {
                                TextButton(onClick = viewModel::clearFilters) {
                                    Text(if (isArabic) "إلغاء التصفية" else "Clear filters")
                                }
                            }
                        }
                    }

                    is OperationHistoryUiState.Content -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        items(current.items, key = { it.id }) { item ->
                            OperationHistoryRow(
                                item = item,
                                isArabic = isArabic,
                                cardColor = cardColor,
                                borderColor = borderColor,
                                dark = dark,
                                onClick = { viewModel.openDetails(item.id) },
                                onDelete = { viewModel.requestDelete(item) }
                            )
                        }
                    }
                }
            }
        }
    }

    detailState?.let { detail ->
        OperationHistoryDetailDialog(
            state = detail,
            isArabic = isArabic,
            cardColor = cardColor,
            dark = dark,
            onRetry = viewModel::retryDetails,
            onDismiss = viewModel::closeDetails
        )
    }

    deletionConfirmation?.let { confirmation ->
        OperationHistoryDeletionDialog(
            confirmation = confirmation,
            isArabic = isArabic,
            cardColor = cardColor,
            onConfirm = viewModel::confirmDeletion,
            onCancel = viewModel::cancelDeletion
        )
    }
}

@Composable
private fun StateIcon(icon: ImageVector, dark: Boolean) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (dark) HistoryPalette.Teal.copy(alpha = 0.28f)
                else HistoryPalette.Teal.copy(alpha = 0.12f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
        )
    }
}

@Composable
private fun HistoryStateCard(
    cardColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .border(1.dp, borderColor, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { content() }
    }
}

private fun OperationHistoryMessage.text(isArabic: Boolean): String = when (this) {
    OperationHistoryMessage.DELETE_SUCCEEDED ->
        if (isArabic) "تم حذف العملية من السجل" else "Operation removed from history"
    OperationHistoryMessage.DELETE_FAILED ->
        if (isArabic) "تعذّر حذف العملية من السجل" else "Could not remove the operation"
    OperationHistoryMessage.CLEAR_SUCCEEDED ->
        if (isArabic) "تم مسح سجل العمليات" else "Operation history cleared"
    OperationHistoryMessage.CLEAR_FAILED ->
        if (isArabic) "تعذّر مسح سجل العمليات" else "Could not clear operation history"
}

@Composable
private fun OperationHistoryDeletionDialog(
    confirmation: OperationHistoryDeletionConfirmation,
    isArabic: Boolean,
    cardColor: Color,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val inProgress = confirmation.inProgress
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = cardColor,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(
                text = when (confirmation) {
                    is OperationHistoryDeletionConfirmation.DeleteEntry ->
                        if (isArabic) "حذف هذه العملية؟" else "Delete this operation?"
                    is OperationHistoryDeletionConfirmation.ClearAll ->
                        if (isArabic) "مسح سجل العمليات بالكامل؟"
                        else "Clear all operation history?"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when (confirmation) {
                        is OperationHistoryDeletionConfirmation.DeleteEntry -> {
                            val name = confirmation.displayName
                            if (isArabic) {
                                (if (name != null) "سيُحذف سجل «$name» فقط. " else "") +
                                    "لن يُحذف أي ملف من جهازك، ولا يمكن التراجع عن حذف السجل."
                            } else {
                                (if (name != null) "Only the history record for \u201C$name\u201D will be removed. " else "") +
                                    "No file on your device will be deleted, and this cannot be undone."
                            }
                        }
                        is OperationHistoryDeletionConfirmation.ClearAll ->
                            if (isArabic) {
                                "سيُحذف سجل جميع العمليات نهائياً ولا يمكن التراجع عن ذلك. " +
                                    "لن تُحذف أي ملفات أو مستندات من جهازك."
                            } else {
                                "All operation history records will be permanently removed " +
                                    "and this cannot be undone. No files or documents on " +
                                    "your device will be deleted."
                            }
                    }
                )
                if (inProgress) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = HistoryPalette.Teal
                        )
                        Text(if (isArabic) "جارٍ الحذف…" else "Deleting…")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !inProgress,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text(
                    when (confirmation) {
                        is OperationHistoryDeletionConfirmation.DeleteEntry ->
                            if (isArabic) "حذف" else "Delete"
                        is OperationHistoryDeletionConfirmation.ClearAll ->
                            if (isArabic) "مسح الكل" else "Clear all"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !inProgress) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}

@Composable
private fun OperationHistoryDetailDialog(
    state: OperationHistoryDetailUiState,
    isArabic: Boolean,
    cardColor: Color,
    dark: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cardColor,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Filled.History,
                contentDescription = null,
                tint = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
            )
        },
        title = {
            Text(
                text = if (isArabic) "تفاصيل العملية" else "Operation details",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            when (state) {
                OperationHistoryDetailUiState.Loading -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = HistoryPalette.Teal
                    )
                    Text(if (isArabic) "جارٍ تحميل التفاصيل…" else "Loading details…")
                }
                OperationHistoryDetailUiState.NotFound -> Text(
                    if (isArabic) "لم تعد هذه العملية موجودة في السجل."
                    else "This operation is no longer in the history."
                )
                OperationHistoryDetailUiState.Error -> Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        if (isArabic) "تعذّر تحميل تفاصيل العملية."
                        else "Could not load operation details.",
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HistoryPalette.Teal,
                            contentColor = Color.White
                        )
                    ) {
                        Text(if (isArabic) "إعادة المحاولة" else "Retry")
                    }
                }
                is OperationHistoryDetailUiState.Content -> {
                    val detail = state.detail
                    val locale = remember(isArabic) {
                        if (isArabic) Locale("ar") else Locale.ENGLISH
                    }
                    val date = remember(detail.createdAtEpochMs, locale) {
                        DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
                            .format(Date(detail.createdAtEpochMs))
                    }
                    val time = remember(detail.createdAtEpochMs, locale) {
                        DateFormat.getTimeInstance(DateFormat.SHORT, locale)
                            .format(Date(detail.createdAtEpochMs))
                    }
                    val unavailable = if (isArabic) "الاسم غير متاح" else "Name unavailable"
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OperationTypeIcon(detail.operationType)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = detail.operationType.label(isArabic),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "$date • $time",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(detail.status, isArabic, dark)
                        }
                        HorizontalDivider(
                            color = if (dark) HistoryPalette.DarkBorder else HistoryPalette.LightBorder
                        )
                        DetailRow(
                            if (isArabic) "اسم المصدر" else "Source name",
                            detail.sourceName ?: unavailable
                        )
                        if (detail.hasOutput) {
                            DetailRow(
                                if (isArabic) "اسم الناتج" else "Output name",
                                detail.outputName ?: unavailable
                            )
                        }
                        if (detail.status == OperationStatus.FAILURE) {
                            DetailRow(
                                if (isArabic) "رسالة الخطأ" else "Error message",
                                detail.errorMessage ?: if (isArabic) {
                                    "لا توجد تفاصيل خطأ مسجلة"
                                } else {
                                    "No error details recorded"
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isArabic) "إغلاق" else "Close", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
                HistoryPalette.TealBright
            } else {
                HistoryPalette.Teal
            },
            fontWeight = FontWeight.SemiBold
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationHistorySearchField(
    query: String,
    isArabic: Boolean,
    cardColor: Color,
    dark: Boolean,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        label = { Text(if (isArabic) "البحث باسم الملف" else "Search by file name") },
        placeholder = {
            Text(if (isArabic) "اكتب جزءاً من اسم الملف" else "Type part of a file name")
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = onClearSearch) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = if (isArabic) "مسح البحث" else "Clear search"
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = cardColor,
            unfocusedContainerColor = cardColor,
            focusedBorderColor = HistoryPalette.Teal,
            unfocusedBorderColor = if (dark) HistoryPalette.DarkBorder else HistoryPalette.LightBorder,
            focusedLabelColor = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationHistoryFilterBar(
    filter: OperationHistoryFilter,
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onSelectType: (OperationType?) -> Unit,
    onSelectStatus: (OperationStatus?) -> Unit,
    onClearFilters: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isArabic) "نوع العملية" else "Operation type",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (dark) Color.White else HistoryPalette.Navy
                )
                if (filter.hasTypeOrStatus) {
                    TextButton(
                        onClick = onClearFilters,
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(if (isArabic) "إلغاء التصفية" else "Clear filters")
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    HistoryFilterChip(
                        selected = filter.type == null,
                        label = if (isArabic) "الكل" else "All",
                        icon = Icons.Filled.History,
                        dark = dark
                    ) { onSelectType(null) }
                }
                items(filterableOperationTypes, key = { it.name }) { type ->
                    HistoryFilterChip(
                        selected = filter.type == type,
                        label = type.label(isArabic),
                        icon = type.icon(),
                        dark = dark
                    ) { onSelectType(type) }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (isArabic) "حالة العملية" else "Operation status",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (dark) Color.White else HistoryPalette.Navy
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    HistoryFilterChip(
                        selected = filter.status == null,
                        label = if (isArabic) "الكل" else "All",
                        icon = Icons.Filled.Info,
                        dark = dark
                    ) { onSelectStatus(null) }
                }
                items(filterableOperationStatuses, key = { it.name }) { status ->
                    HistoryFilterChip(
                        selected = filter.status == status,
                        label = status.label(isArabic),
                        icon = status.icon(),
                        dark = dark
                    ) { onSelectStatus(status) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryFilterChip(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    dark: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(17.dp)
            )
        },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = if (dark) Color.White.copy(alpha = 0.04f) else HistoryPalette.LightBackground,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            iconColor = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal,
            selectedContainerColor = if (dark) {
                HistoryPalette.Teal.copy(alpha = 0.36f)
            } else {
                HistoryPalette.Teal.copy(alpha = 0.15f)
            },
            selectedLabelColor = if (dark) Color.White else HistoryPalette.Navy,
            selectedLeadingIconColor = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = if (dark) HistoryPalette.DarkBorder else HistoryPalette.LightBorder,
            selectedBorderColor = if (dark) HistoryPalette.TealBright else HistoryPalette.Teal,
            borderWidth = 1.dp,
            selectedBorderWidth = 1.5.dp
        )
    )
}

@Composable
private fun OperationHistoryRow(
    item: OperationHistoryItem,
    isArabic: Boolean,
    cardColor: Color,
    borderColor: Color,
    dark: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val locale = remember(isArabic) { if (isArabic) Locale("ar") else Locale.ENGLISH }
    val dateTime = remember(item.createdAtEpochMs, locale) {
        val date = Date(item.createdAtEpochMs)
        val datePart = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(date)
        val timePart = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(date)
        "$datePart • $timePart"
    }
    val displayName = item.displayName ?: genericName(item.operationType, isArabic)

    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .semantics {
                contentDescription = if (isArabic) {
                    "${item.operationType.label(true)}، $displayName، ${item.status.label(true)}، $dateTime"
                } else {
                    "${item.operationType.label(false)}, $displayName, ${item.status.label(false)}, $dateTime"
                }
            },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OperationTypeIcon(item.operationType)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.operationType.label(isArabic),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (dark) Color.White else HistoryPalette.Navy,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    StatusPill(item.status, isArabic, dark)
                }
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dateTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = if (isArabic) {
                        "حذف العملية من السجل"
                    } else {
                        "Delete operation from history"
                    },
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun OperationTypeIcon(type: OperationType) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(HistoryPalette.Navy),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = type.icon(),
            contentDescription = null,
            tint = HistoryPalette.TealBright,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
private fun StatusPill(status: OperationStatus, isArabic: Boolean, dark: Boolean) {
    val foreground = status.color(dark)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = foreground.copy(alpha = if (dark) 0.20f else 0.11f),
        contentColor = foreground,
        modifier = Modifier.border(
            1.dp,
            foreground.copy(alpha = 0.42f),
            RoundedCornerShape(999.dp)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = status.icon(),
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = status.label(isArabic),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

private fun genericName(type: OperationType, isArabic: Boolean): String = when (type) {
    OperationType.AUTHORIZE_FOLDER,
    OperationType.REMOVE_FOLDER,
    OperationType.SYNC_FOLDERS ->
        if (isArabic) "مجلد" else "Folder"
    else -> if (isArabic) "ملف" else "File"
}

private fun OperationType.icon(): ImageVector = when (this) {
    OperationType.IMPORT_DOCUMENT -> Icons.Filled.PictureAsPdf
    OperationType.AUTHORIZE_FOLDER -> Icons.Filled.FolderOpen
    OperationType.REMOVE_FOLDER -> Icons.Filled.Delete
    OperationType.SYNC_FOLDERS -> Icons.Filled.Refresh
    OperationType.RENAME_DOCUMENT -> Icons.Filled.Draw
    OperationType.SHARE_DOCUMENT -> Icons.Filled.Share
    OperationType.REMOVE_FROM_LIBRARY -> Icons.Filled.Delete
    OperationType.VERIFY_AVAILABILITY -> Icons.Filled.Visibility
    OperationType.OPEN_DOCUMENT -> Icons.Filled.FileOpen
    OperationType.MERGE -> Icons.AutoMirrored.Filled.MergeType
    OperationType.SPLIT -> Icons.Filled.ContentCut
    OperationType.COMPRESS -> Icons.Filled.Compress
    OperationType.PROTECT -> Icons.Filled.Lock
    OperationType.REDACT -> Icons.Filled.Visibility
    OperationType.SIGN -> Icons.Filled.Draw
    OperationType.OCR -> Icons.Filled.DocumentScanner
    OperationType.CONVERT -> Icons.Filled.SwapHoriz
    OperationType.REPAIR -> Icons.Filled.Refresh
    OperationType.UNKNOWN -> Icons.Filled.Info
}

private fun OperationStatus.icon(): ImageVector = when (this) {
    OperationStatus.SUCCESS -> Icons.Filled.CheckCircle
    OperationStatus.FAILURE -> Icons.Filled.Error
    OperationStatus.CANCELLED -> Icons.Filled.RemoveCircle
    OperationStatus.IN_PROGRESS -> Icons.Filled.HourglassEmpty
    OperationStatus.UNKNOWN -> Icons.Filled.History
}

@Composable
private fun OperationStatus.color(dark: Boolean): Color = when (this) {
    OperationStatus.SUCCESS -> if (dark) HistoryPalette.TealBright else HistoryPalette.Teal
    OperationStatus.FAILURE -> MaterialTheme.colorScheme.error
    OperationStatus.IN_PROGRESS -> if (dark) HistoryPalette.AmberDark else HistoryPalette.Amber
    OperationStatus.CANCELLED,
    OperationStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun OperationStatus.label(isArabic: Boolean): String = when (this) {
    OperationStatus.SUCCESS -> if (isArabic) "ناجحة" else "Success"
    OperationStatus.FAILURE -> if (isArabic) "فاشلة" else "Failed"
    OperationStatus.CANCELLED -> if (isArabic) "ملغاة" else "Cancelled"
    OperationStatus.IN_PROGRESS -> if (isArabic) "جارية" else "In progress"
    OperationStatus.UNKNOWN -> if (isArabic) "غير معروفة" else "Unknown"
}

private fun OperationType.label(isArabic: Boolean): String = when (this) {
    OperationType.IMPORT_DOCUMENT -> if (isArabic) "استيراد مستند" else "Import document"
    OperationType.AUTHORIZE_FOLDER -> if (isArabic) "تفويض مجلد" else "Authorize folder"
    OperationType.REMOVE_FOLDER -> if (isArabic) "إزالة مجلد" else "Remove folder"
    OperationType.SYNC_FOLDERS -> if (isArabic) "مزامنة المجلدات" else "Sync folders"
    OperationType.RENAME_DOCUMENT -> if (isArabic) "إعادة تسمية مستند" else "Rename document"
    OperationType.SHARE_DOCUMENT -> if (isArabic) "مشاركة مستند" else "Share document"
    OperationType.REMOVE_FROM_LIBRARY -> if (isArabic) "إزالة من المكتبة" else "Remove from library"
    OperationType.VERIFY_AVAILABILITY -> if (isArabic) "التحقق من التوفر" else "Verify availability"
    OperationType.OPEN_DOCUMENT -> if (isArabic) "فتح مستند" else "Open document"
    OperationType.MERGE -> if (isArabic) "دمج" else "Merge"
    OperationType.SPLIT -> if (isArabic) "تقسيم" else "Split"
    OperationType.COMPRESS -> if (isArabic) "ضغط" else "Compress"
    OperationType.PROTECT -> if (isArabic) "حماية" else "Protect"
    OperationType.REDACT -> if (isArabic) "تنقيح" else "Redact"
    OperationType.SIGN -> if (isArabic) "توقيع" else "Sign"
    OperationType.OCR -> if (isArabic) "تعرف ضوئي" else "OCR"
    OperationType.CONVERT -> if (isArabic) "تحويل" else "Convert"
    OperationType.REPAIR -> if (isArabic) "إصلاح" else "Repair"
    OperationType.UNKNOWN -> if (isArabic) "عملية غير معروفة" else "Unknown operation"
}
