package com.wathiq.pdfstudio.feature.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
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

    LaunchedEffect(message, isArabic) {
        val current = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(current.text(isArabic))
        viewModel.consumeMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(if (isArabic) "سجل العمليات" else "Operation history") },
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
                }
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
                onQueryChange = viewModel::onSearchQueryChange,
                onClearSearch = viewModel::clearSearch
            )
            OperationHistoryFilterBar(
                filter = filter,
                isArabic = isArabic,
                onSelectType = viewModel::selectType,
                onSelectStatus = viewModel::selectStatus,
                onClearFilters = viewModel::clearFilters
            )
            Box(modifier = Modifier.fillMaxSize()) {
            when (val current = state) {
                OperationHistoryUiState.Loading -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = if (isArabic) "جارٍ تحميل سجل العمليات…" else "Loading operation history…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                OperationHistoryUiState.Empty -> Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isArabic) "لا توجد عمليات بعد" else "No operations yet",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (isArabic) {
                            "ستظهر هنا آخر العمليات التي تتم على ملفاتك ومجلداتك."
                        } else {
                            "Your latest file and folder operations will appear here."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OperationHistoryUiState.Error -> Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Error,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = if (isArabic) "تعذّر تحميل سجل العمليات" else "Could not load operation history",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(onClick = viewModel::retry) {
                        Text(if (isArabic) "إعادة المحاولة" else "Retry")
                    }
                }

                OperationHistoryUiState.NoResults -> Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isArabic) {
                            "لا توجد عمليات مطابقة للبحث أو التصفية"
                        } else {
                            "No operations match the search or filter"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (isArabic) {
                            "جرّب تغيير عبارة البحث أو نوع العملية أو حالتها."
                        } else {
                            "Try changing the search text, operation type, or status."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(current.items, key = { it.id }) { item ->
                        OperationHistoryRow(
                            item = item,
                            isArabic = isArabic,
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
            onRetry = viewModel::retryDetails,
            onDismiss = viewModel::closeDetails
        )
    }

    deletionConfirmation?.let { confirmation ->
        OperationHistoryDeletionDialog(
            confirmation = confirmation,
            isArabic = isArabic,
            onConfirm = viewModel::confirmDeletion,
            onCancel = viewModel::cancelDeletion
        )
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
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val inProgress = confirmation.inProgress
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                when (confirmation) {
                    is OperationHistoryDeletionConfirmation.DeleteEntry ->
                        if (isArabic) "حذف هذه العملية؟" else "Delete this operation?"
                    is OperationHistoryDeletionConfirmation.ClearAll ->
                        if (isArabic) "مسح سجل العمليات بالكامل؟"
                        else "Clear all operation history?"
                }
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
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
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
                    }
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
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isArabic) "تفاصيل العملية" else "Operation details") },
        text = {
            when (state) {
                OperationHistoryDetailUiState.Loading -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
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
                    Button(onClick = onRetry) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DetailRow(
                            if (isArabic) "نوع العملية" else "Operation type",
                            detail.operationType.label(isArabic)
                        )
                        DetailRow(
                            if (isArabic) "الحالة" else "Status",
                            detail.status.label(isArabic)
                        )
                        DetailRow(if (isArabic) "التاريخ" else "Date", date)
                        DetailRow(if (isArabic) "الوقت" else "Time", time)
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
                Text(if (isArabic) "إغلاق" else "Close")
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
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun OperationHistorySearchField(
    query: String,
    isArabic: Boolean,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        singleLine = true,
        label = { Text(if (isArabic) "البحث باسم الملف" else "Search by file name") },
        placeholder = {
            Text(if (isArabic) "اكتب جزءاً من اسم الملف" else "Type part of a file name")
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null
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
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationHistoryFilterBar(
    filter: OperationHistoryFilter,
    isArabic: Boolean,
    onSelectType: (OperationType?) -> Unit,
    onSelectStatus: (OperationStatus?) -> Unit,
    onClearFilters: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isArabic) "نوع العملية" else "Operation type",
                style = MaterialTheme.typography.labelLarge
            )
            if (filter.hasTypeOrStatus) {
                TextButton(onClick = onClearFilters) {
                    Text(if (isArabic) "إلغاء التصفية" else "Clear filters")
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = filter.type == null,
                    onClick = { onSelectType(null) },
                    label = { Text(if (isArabic) "الكل" else "All") }
                )
            }
            items(filterableOperationTypes, key = { it.name }) { type ->
                FilterChip(
                    selected = filter.type == type,
                    onClick = { onSelectType(type) },
                    label = { Text(type.label(isArabic)) }
                )
            }
        }
        Text(
            text = if (isArabic) "حالة العملية" else "Operation status",
            style = MaterialTheme.typography.labelLarge
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = filter.status == null,
                    onClick = { onSelectStatus(null) },
                    label = { Text(if (isArabic) "الكل" else "All") }
                )
            }
            items(filterableOperationStatuses, key = { it.name }) { status ->
                FilterChip(
                    selected = filter.status == status,
                    onClick = { onSelectStatus(status) },
                    label = { Text(status.label(isArabic)) }
                )
            }
        }
    }
}

@Composable
private fun OperationHistoryRow(
    item: OperationHistoryItem,
    isArabic: Boolean,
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

    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = item.status.icon(),
                contentDescription = item.status.label(isArabic),
                tint = item.status.color(),
                modifier = Modifier.size(28.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.operationType.label(isArabic),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.displayName ?: genericName(item.operationType, isArabic),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dateTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = item.status.label(isArabic),
                style = MaterialTheme.typography.labelMedium,
                color = item.status.color()
            )
            IconButton(onClick = onDelete) {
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

private fun genericName(type: OperationType, isArabic: Boolean): String = when (type) {
    OperationType.AUTHORIZE_FOLDER,
    OperationType.REMOVE_FOLDER,
    OperationType.SYNC_FOLDERS ->
        if (isArabic) "مجلد" else "Folder"
    else -> if (isArabic) "ملف" else "File"
}

private fun OperationStatus.icon(): ImageVector = when (this) {
    OperationStatus.SUCCESS -> Icons.Filled.CheckCircle
    OperationStatus.FAILURE -> Icons.Filled.Error
    OperationStatus.CANCELLED -> Icons.Filled.RemoveCircle
    OperationStatus.IN_PROGRESS -> Icons.Filled.HourglassEmpty
    OperationStatus.UNKNOWN -> Icons.Filled.History
}

@Composable
private fun OperationStatus.color(): Color = when (this) {
    OperationStatus.SUCCESS -> MaterialTheme.colorScheme.primary
    OperationStatus.FAILURE -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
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
