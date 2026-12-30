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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
    val isArabic = effectiveLanguage.isArabic

    Scaffold(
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
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(current.items, key = { it.id }) { item ->
                        OperationHistoryRow(item = item, isArabic = isArabic)
                    }
                }
            }
            }
        }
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
private fun OperationHistoryRow(item: OperationHistoryItem, isArabic: Boolean) {
    val locale = remember(isArabic) { if (isArabic) Locale("ar") else Locale.ENGLISH }
    val dateTime = remember(item.createdAtEpochMs, locale) {
        val date = Date(item.createdAtEpochMs)
        val datePart = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(date)
        val timePart = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(date)
        "$datePart • $timePart"
    }

    Card(modifier = Modifier.fillMaxWidth()) {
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
