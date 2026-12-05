package com.brumeh.pocketnuts.ui.theme

import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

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
    // The rest of the neutrals, from the same grey ramp: left out, Material fills them with its
    // purple baseline (chip and button borders, the switch's off track, slider tracks).
    surfaceContainerLowest = Color(0xFF0C0D0F),
    surfaceContainerHighest = Color(0xFF2E2F35),
    surfaceVariant = Color(0xFF2E2F35),
    surfaceBright = Color(0xFF37383E),
    surfaceDim = Color(0xFF111214),
    // 5.1:1 and 3.1:1 on a card: component edges need 3:1 to be told apart.
    outline = Color(0xFF8B8D95),
    outlineVariant = Color(0xFF6A6C74),
    onSecondary = Color(0xFF0B1A33),
    tertiary = Color(0xFF8FB8FF),
    onTertiary = Color(0xFF0B1A33),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE6E6E8),
    inverseOnSurface = Color(0xFF1C1D21),
    inversePrimary = Color(0xFFA8401A),
)

/**
 * These handhelds are driven with a D-pad, and Material's focus layer (10% of the content color)
 * cannot be found on a chip, switch or slider (Pocket ACE). Every Material component draws its
 * focus through the ripple, so one setting here makes it an accent tint everywhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
private val DpadRipple = RippleConfiguration(
    color = Accent,
    rippleAlpha = RippleAlpha(draggedAlpha = 0.24f, focusedAlpha = 0.45f, hoveredAlpha = 0.08f, pressedAlpha = 0.24f),
)

/**
 * Card titles (titleMedium) one step above the rows in them (bodyLarge, Text's default): at 16 sp
 * both, "Record play sessions" read as large as its card "Session recording".
 */
private val AppTypography = Typography().let { t ->
    t.copy(
        titleMedium = t.titleMedium.copy(fontSize = 17.sp, lineHeight = 24.sp),
        bodyLarge = t.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp),
    )
}

/** Always dark: handheld screens, often played at night. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketNutsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, typography = AppTypography) {
        CompositionLocalProvider(LocalRippleConfiguration provides DpadRipple, content = content)
    }
}

val OkColor = Color(0xFF5FD38D)
val WarnColor = Color(0xFFFFC857)

/** Warm card behind the device hero and the onboarding highlights. */
val HeroTint = Color(0xFF2A1A10)
