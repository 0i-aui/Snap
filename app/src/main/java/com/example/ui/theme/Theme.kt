package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.core.model.AccentOption
import com.example.core.model.ThemeMode

val PulseShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun createColorScheme(dark: Boolean, accent: AccentOption): ColorScheme {
    return if (dark) {
        val (primary, container, onContainer, secondary) = when (accent) {
            AccentOption.CORAL -> Quad(CoralPrimary, CoralContainerDark, CoralOnContainerDark, TealAccent)
            AccentOption.TEAL -> Quad(TealAccent, TealContainerDark, TealOnContainerDark, CoralPrimary)
            AccentOption.AMBER -> Quad(AmberPrimary, AmberContainerDark, AmberOnContainerDark, TealAccent)
            AccentOption.VIOLET -> Quad(VioletPrimary, VioletContainerDark, VioletOnContainerDark, TealAccent)
        }
        darkColorScheme(
            primary = primary,
            onPrimary = Color(0xFF0A0D12),
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = secondary,
            onSecondary = Color(0xFF061614),
            secondaryContainer = TealContainerDark,
            onSecondaryContainer = TealOnContainerDark,
            tertiary = StatusInfo,
            background = DarkBackground,
            onBackground = DarkOnBackground,
            surface = DarkSurface,
            onSurface = DarkOnBackground,
            surfaceVariant = DarkSurfaceVariant,
            onSurfaceVariant = DarkOnSurfaceVariant,
            surfaceContainerLowest = DarkBackground,
            surfaceContainerLow = Color(0xFF10131C),
            surfaceContainer = DarkSurface,
            surfaceContainerHigh = DarkSurfaceVariant,
            surfaceContainerHighest = DarkSurfaceHigh,
            outline = DarkOutline,
            outlineVariant = Color(0xFF22293B),
            error = StatusError,
            onError = Color.White,
        )
    } else {
        val (primary, container, onContainer, secondary) = when (accent) {
            AccentOption.CORAL -> Quad(CoralPrimary, CoralContainerLight, CoralOnContainerLight, TealPrimaryLight)
            AccentOption.TEAL -> Quad(TealPrimaryLight, TealContainerLight, TealOnContainerLight, CoralPrimary)
            AccentOption.AMBER -> Quad(AmberPrimaryLight, AmberContainerLight, AmberOnContainerLight, TealPrimaryLight)
            AccentOption.VIOLET -> Quad(VioletPrimaryLight, VioletContainerLight, VioletOnContainerLight, TealPrimaryLight)
        }
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = secondary,
            onSecondary = Color.White,
            secondaryContainer = TealContainerLight,
            onSecondaryContainer = TealOnContainerLight,
            tertiary = Color(0xFF0284C7),
            background = LightBackground,
            onBackground = LightOnBackground,
            surface = LightSurface,
            onSurface = LightOnBackground,
            surfaceVariant = LightSurfaceVariant,
            onSurfaceVariant = LightOnSurfaceVariant,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF9FAFD),
            surfaceContainer = LightSurface,
            surfaceContainerHigh = LightSurfaceVariant,
            surfaceContainerHighest = LightSurfaceHigh,
            outline = LightOutline,
            outlineVariant = Color(0xFFDCE3EF),
            error = StatusError,
            onError = Color.White,
        )
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
fun PulseMediaTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentOption: AccentOption = AccentOption.CORAL,
    isArabic: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val colorScheme = createColorScheme(dark = isDark, accent = accentOption)
    val typography = buildAppTypography(isArabic = isArabic)

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = PulseShapes,
            content = content,
        )
    }
}
