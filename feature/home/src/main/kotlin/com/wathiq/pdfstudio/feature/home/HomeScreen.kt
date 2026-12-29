package com.wathiq.pdfstudio.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    recentDocumentDao: RecentDocumentDao
) : ViewModel() {
    val recentDocuments: StateFlow<List<RecentDocumentEntity>> =
        recentDocumentDao.observeRecentDocuments()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    language: AppLanguage,
    onOpenReader: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val recentDocs by viewModel.recentDocuments.collectAsStateWithLifecycle()
    val isArabic = language != AppLanguage.ENGLISH

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (isArabic) "وَثيق | WATHIQ PDF STUDIO" else "WATHIQ PDF STUDIO")
                },
                actions = {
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isArabic) "مساحة العمل" else "Workspace",
                style = MaterialTheme.typography.titleMedium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    onClick = onOpenReader,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(Icons.Default.Description, contentDescription = null)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isArabic) "قارئ PDF" else "PDF Reader",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }

                Card(
                    onClick = onOpenOrganizer,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(Icons.Default.Build, contentDescription = null)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isArabic) "أدوات PDF" else "PDF Tools",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isArabic) "الملفات الأخيرة (${recentDocs.size})" else "Recent Files (${recentDocs.size})",
                style = MaterialTheme.typography.titleMedium
            )
            if (recentDocs.isEmpty()) {
                Text(
                    text = if (isArabic) "لا توجد ملفات مفتوحة بعد." else "No recent documents yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
