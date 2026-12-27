package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.AccentOption
import com.example.core.model.AppSettings
import com.example.core.model.LanguageOption
import com.example.core.model.PlayerOrientation
import com.example.core.model.StorageInfo
import com.example.core.model.ThemeMode
import com.example.core.util.Formatters
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CoralPrimary
import com.example.ui.theme.TealAccent
import com.example.ui.theme.VioletPrimary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    storageInfo: StorageInfo,
    onBack: () -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onAccent: (AccentOption) -> Unit,
    onUseDynamicColor: (Boolean) -> Unit,
    onLanguage: (LanguageOption) -> Unit,
    onMaxConcurrent: (Int) -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onDownloadNotifications: (Boolean) -> Unit,
    onDefaultFormat: (String) -> Unit,
    onDefaultQuality: (String) -> Unit,
    onAutoRetry: (Int) -> Unit,
    onDefaultSpeed: (Float) -> Unit,
    onRememberPosition: (Boolean) -> Unit,
    onAutoPlayNext: (Boolean) -> Unit,
    onBackgroundAudio: (Boolean) -> Unit,
    onDefaultOrientation: (PlayerOrientation) -> Unit,
    onClearCache: () -> Unit,
) {
    val s = LocalAppStrings.current
    var infoDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    BackHandler { onBack() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = s.back)
                }
                Spacer(Modifier.width(4.dp))
                Text(s.settings, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
        }

        // Appearance
        item {
            SettingsCard(title = s.settingsAppearance, icon = Icons.Rounded.DarkMode) {
                Text(s.themeMode, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.DARK,
                        onClick = { onThemeMode(ThemeMode.DARK) },
                        label = { Text(s.themeDark) },
                        modifier = Modifier.testTag("theme_dark_chip"),
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        onClick = { onThemeMode(ThemeMode.LIGHT) },
                        label = { Text(s.themeLight) },
                        modifier = Modifier.testTag("theme_light_chip"),
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        onClick = { onThemeMode(ThemeMode.SYSTEM) },
                        label = { Text(s.themeSystem) },
                    )
                }

                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    label = "${s.dynamicColor}\n${s.dynamicColorDesc}",
                    checked = settings.useDynamicColor,
                    onChange = onUseDynamicColor,
                )

                Spacer(Modifier.height(10.dp))
                Text(s.accentColor, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    AccentSwatch(CoralPrimary, settings.accentOption == AccentOption.CORAL) { onAccent(AccentOption.CORAL) }
                    AccentSwatch(TealAccent, settings.accentOption == AccentOption.TEAL) { onAccent(AccentOption.TEAL) }
                    AccentSwatch(AmberPrimary, settings.accentOption == AccentOption.AMBER) { onAccent(AccentOption.AMBER) }
                    AccentSwatch(VioletPrimary, settings.accentOption == AccentOption.VIOLET) { onAccent(AccentOption.VIOLET) }
                }

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.language, style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.language == LanguageOption.ENGLISH,
                        onClick = { onLanguage(LanguageOption.ENGLISH) },
                        label = { Text("English (LTR)") },
                        modifier = Modifier.testTag("lang_en_chip"),
                    )
                    FilterChip(
                        selected = settings.language == LanguageOption.ARABIC,
                        onClick = { onLanguage(LanguageOption.ARABIC) },
                        label = { Text("العربية (RTL)") },
                        modifier = Modifier.testTag("lang_ar_chip"),
                    )
                }
            }
        }

        // Downloads
        item {
            SettingsCard(title = s.settingsDownloads, icon = Icons.Rounded.Download) {
                Text(s.downloadDirectory, style = MaterialTheme.typography.titleSmall)
                Text(
                    storageInfo.downloadDirLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)

                Text("${s.maxConcurrent}: ${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..4).forEach { n ->
                        FilterChip(selected = settings.maxConcurrentDownloads == n, onClick = { onMaxConcurrent(n) }, label = { Text("$n") })
                    }
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(s.wifiOnly, settings.wifiOnlyDownloads, onWifiOnly)
                ToggleRow(s.downloadNotifications, settings.downloadNotifications, onDownloadNotifications)

                Spacer(Modifier.height(8.dp))
                Text(s.defaultFormat, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("MP4", "WebM", "MKV", "M4A", "MP3").forEach { fmt ->
                        FilterChip(selected = settings.defaultFormat == fmt, onClick = { onDefaultFormat(fmt) }, label = { Text(fmt) })
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(s.defaultQuality, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("360p", "480p", "720p", "1080p", "2160p").forEach { q ->
                        FilterChip(selected = settings.defaultQuality == q, onClick = { onDefaultQuality(q) }, label = { Text(q) })
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("${s.retryBehavior}: ${settings.autoRetryCount}", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0..4).forEach { r ->
                        FilterChip(selected = settings.autoRetryCount == r, onClick = { onAutoRetry(r) }, label = { Text("$r") })
                    }
                }
            }
        }

        // Player
        item {
            SettingsCard(title = s.settingsPlayer, icon = Icons.Rounded.PlayCircle) {
                Text("${s.defaultSpeed}: ${settings.defaultPlaybackSpeed}x", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                        FilterChip(selected = settings.defaultPlaybackSpeed == sp, onClick = { onDefaultSpeed(sp) }, label = { Text("${sp}x") })
                    }
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(s.rememberPosition, settings.rememberPlaybackPosition, onRememberPosition)
                ToggleRow(s.autoPlayNext, settings.autoPlayNext, onAutoPlayNext)
                ToggleRow(s.backgroundAudio, settings.backgroundAudio, onBackgroundAudio)
                Spacer(Modifier.height(8.dp))
                Text(s.defaultOrientation, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = settings.defaultOrientation == PlayerOrientation.AUTO, onClick = { onDefaultOrientation(PlayerOrientation.AUTO) }, label = { Text(s.orientationAuto) })
                    FilterChip(selected = settings.defaultOrientation == PlayerOrientation.LANDSCAPE, onClick = { onDefaultOrientation(PlayerOrientation.LANDSCAPE) }, label = { Text(s.orientationLandscape) })
                    FilterChip(selected = settings.defaultOrientation == PlayerOrientation.PORTRAIT, onClick = { onDefaultOrientation(PlayerOrientation.PORTRAIT) }, label = { Text(s.orientationPortrait) })
                }
            }
        }

        // Storage
        item {
            SettingsCard(title = s.settingsStorage, icon = Icons.Rounded.Storage) {
                val total = storageInfo.totalDeviceBytes.coerceAtLeast(1L)
                val usedFraction = ((total - storageInfo.availableDeviceBytes).toFloat() / total.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { usedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(8.dp))
                Text("${s.usedStorage}: ${Formatters.formatBytes(storageInfo.usedAppBytes)}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.availableStorage}: ${Formatters.formatBytes(storageInfo.availableDeviceBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${s.cacheTempFiles}: ${Formatters.formatBytes(storageInfo.cacheTempBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onClearCache, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.CleaningServices, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.clearCache)
                }
            }
        }

        // Application & Legal
        item {
            SettingsCard(title = s.settingsApp, icon = Icons.Rounded.Info) {
                InfoLinkRow(Icons.Rounded.Info, s.about, "PulseMedia v1.1.0") {
                    infoDialog = s.about to "PulseMedia v1.1.0\n\nModern Material 3 media downloader & studio built natively for Android 17 / One UI 9.0 with Jetpack Compose, Material You Dynamic Colors, translucent Share-to-Download floating window, Room SQLite, resumable HTTPS downloader, native M4A audio extraction, background MediaSession audio, and Picture-in-Picture video."
                }
                InfoLinkRow(Icons.Rounded.Description, s.openSourceLicenses, null) {
                    infoDialog = s.openSourceLicenses to "• Jetpack Compose & Material 3 (Apache 2.0)\n• AndroidX Room SQLite (Apache 2.0)\n• OkHttp (Apache 2.0)\n• Coil (Apache 2.0)\n• Kotlin Coroutines (Apache 2.0)\n• Fonts: Space Grotesk, Plus Jakarta Sans, Cairo (SIL OFL)"
                }
                InfoLinkRow(Icons.Rounded.Policy, s.privacyPolicy, null) {
                    infoDialog = s.privacyPolicy to "PulseMedia collects no personal data, includes no analytics or tracking SDKs, and communicates only with URLs you inspect or documented public media/oEmbed APIs."
                }
                InfoLinkRow(Icons.Rounded.Description, s.termsOfUse, null) {
                    infoDialog = s.termsOfUse to "Only download media that you own, have explicit permission to save, or that the provider makes publicly available for download. Never bypass DRM or platform access controls."
                }
            }
        }
    }

    infoDialog?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { infoDialog = null },
            title = { Text(title) },
            text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { infoDialog = null }) { Text(s.close) } },
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AccentSwatch(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (selected) 36.dp else 30.dp)
                .clip(CircleShape)
                .background(color)
                .then(
                    if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground, CircleShape) else Modifier
                ),
        )
    }
}

@Composable
private fun InfoLinkRow(icon: ImageVector, label: String, trailing: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        trailing?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
