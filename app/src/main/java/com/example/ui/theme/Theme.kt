package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.core.model.AccentOption
import com.example.core.model.ThemeMode

val PulseShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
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
            tertiaryContainer = Color(0xFF0B354D),
            onTertiaryContainer = Color(0xFFBBE6FF),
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
            tertiaryContainer = Color(0xFFD6EEFF),
            onTertiaryContainer = Color(0xFF00324D),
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
    useDynamicColor: Boolean = true,
    isArabic: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        createColorScheme(dark = isDark, accent = accentOption)
    }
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
