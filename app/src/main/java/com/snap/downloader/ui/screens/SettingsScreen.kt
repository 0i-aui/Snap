package com.snap.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.snap.downloader.i18n.Strings

@Composable
fun SettingsScreen(
    strings: Strings,
    language: String,
    onLanguage: (String) -> Unit,
    themeMode: String,
    onThemeMode: (String) -> Unit,
    storagePath: String,
    ytDlpVersion: String,
    coreLabel: String,
    abis: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Text(strings.settings, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(20.dp))

        SectionTitle(strings.language)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = language == "en",
                onClick = { onLanguage("en") },
                label = { Text(strings.english) }
            )
            FilterChip(
                selected = language == "ar",
                onClick = { onLanguage("ar") },
                label = { Text(strings.arabic) }
            )
        }

        Spacer(Modifier.height(20.dp))
        SectionTitle(strings.theme)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = themeMode == "dark",
                onClick = { onThemeMode("dark") },
                label = { Text(strings.dark) }
            )
            FilterChip(
                selected = themeMode == "light",
                onClick = { onThemeMode("light") },
                label = { Text(strings.light) }
            )
            FilterChip(
                selected = themeMode == "system",
                onClick = { onThemeMode("system") },
                label = { Text(strings.systemTheme) }
            )
        }

        Spacer(Modifier.height(24.dp))
        InfoRow(strings.storage, storagePath)
        InfoRow(strings.engineVersion, ytDlpVersion)
        InfoRow(strings.coreEngine, coreLabel)
        InfoRow(strings.abis, abis)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
