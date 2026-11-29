package com.brumeh.pocketnuts.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Accent = Color(0xFFFF6A2B)
private val AccentDim = Color(0xFF5A2A14)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF1A0B04),
    primaryContainer = AccentDim,
    onPrimaryContainer = Color(0xFFFFDBCC),
    secondary = Color(0xFF8FB8FF),
    // Selected chips and the side bar indicator: the accent, so the choice stands out.
    secondaryContainer = AccentDim,
    onSecondaryContainer = Color(0xFFFFDBCC),
    surfaceContainerLow = Color(0xFF17181B),
    background = Color(0xFF111214),
    onBackground = Color(0xFFE6E6E8),
    surface = Color(0xFF111214),
    onSurface = Color(0xFFE6E6E8),
    surfaceContainer = Color(0xFF1C1D21),
    surfaceContainerHigh = Color(0xFF25262B),
    onSurfaceVariant = Color(0xFFB4B5BC),
    error = Color(0xFFFF6B6B),
)

/** Always dark: handheld screens, often played at night. */
@Composable
fun PocketNutsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}

val OkColor = Color(0xFF5FD38D)
val WarnColor = Color(0xFFFFC857)
