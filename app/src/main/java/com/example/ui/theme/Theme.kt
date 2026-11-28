package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class CineTvExtendedColors(
    val gradientTop: Color = CinemaGradientTop,
    val tabSelectedContainer: Color = TabSelectedContainer,
    val tabFocusedContainer: Color = TabFocusedContainer,
    val tabHoveredContainer: Color = TabHoveredContainer,
    val focusRing: Color = LuminousCyan,
    val focusHalo: Color = CyanFocusHalo,
    val divider: Color = HairlineDivider,
    val mutedText: Color = MutedSlate,
    val liveBadge: Color = LiveSignalRed,
)

val LocalCineTvColors = staticCompositionLocalOf { CineTvExtendedColors() }

private val CineTvDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OnCyanDark,
    primaryContainer = TabFocusedContainer,
    onPrimaryContainer = IceWhite,
    secondary = LuminousCyan,
    onSecondary = OnCyanDark,
    secondaryContainer = TabSelectedContainer,
    onSecondaryContainer = IceWhite,
    background = CinemaVoid,
    onBackground = IceWhite,
    surface = MidnightSlate,
    onSurface = IceWhite,
    surfaceVariant = DeepNavySurface,
    onSurfaceVariant = CoolSteel,
    outline = HairlineDivider,
    outlineVariant = CatalogFocusedBorder,
)

@Composable
fun CineTvTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalCineTvColors provides CineTvExtendedColors()) {
        MaterialTheme(
            colorScheme = CineTvDarkColorScheme,
            typography = CineTvTypography,
            content = content,
        )
    }
}
