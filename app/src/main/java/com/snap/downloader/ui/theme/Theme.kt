package com.snap.downloader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColors = darkColorScheme(
    primary = SnapAccent,
    onPrimary = SnapInk,
    primaryContainer = SnapAccentDim,
    onPrimaryContainer = SnapInk,
    secondary = SnapAccentDim,
    background = SnapInk,
    onBackground = SnapTextDark,
    surface = SnapSurfaceDark,
    onSurface = SnapTextDark,
    surfaceVariant = SnapSurfaceHigh,
    onSurfaceVariant = SnapMutedDark,
    error = SnapDanger
)

private val LightColors = lightColorScheme(
    primary = SnapAccentDim,
    onPrimary = SnapPaper,
    primaryContainer = SnapAccent,
    onPrimaryContainer = SnapInk,
    secondary = SnapAccentDim,
    background = SnapPaper,
    onBackground = SnapTextLight,
    surface = SnapSurfaceLight,
    onSurface = SnapTextLight,
    surfaceVariant = SnapSurfaceLightHigh,
    onSurfaceVariant = SnapMutedLight,
    error = SnapDanger
)

@Composable
fun SnapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = SnapTypography,
        content = content
    )
}
