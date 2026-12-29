package com.wathiq.pdfstudio.feature.organizer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizerScreen(
    language: AppLanguage,
    onNavigateBack: () -> Unit
) {
    val isArabic = language != AppLanguage.ENGLISH

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isArabic) "أدوات تنظيم PDF" else "PDF Organizer & Tools") },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (isArabic) "محركات المعالجة والأمان غير متصلة بعد" else "Processing & Security engines not yet attached",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = if (isArabic) {
                    "عقود PdfProcessingEngine وPdfSecurityEngine جاهزة في core:pdf-engine وcore:security وسيتم تنفيذها في المراحل القادمة."
                } else {
                    "Contracts for PdfProcessingEngine and PdfSecurityEngine are ready in core:pdf-engine and core:security."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
