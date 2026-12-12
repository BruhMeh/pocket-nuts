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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.ui.platform.LocalDensity
import com.brumeh.pocketnuts.ui.FocusMarginSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import android.graphics.Typeface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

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
 * Every Material component draws its focus through the ripple. It paints over the label, so a
 * strong tint drops a focused button's text to about 2:1; the focus ring marks focus instead, and
 * this light accent tint only warms the focused control.
 */
@OptIn(ExperimentalMaterial3Api::class)
private val DpadRipple = RippleConfiguration(
    color = Accent,
    rippleAlpha = RippleAlpha(draggedAlpha = 0.24f, focusedAlpha = 0.12f, hoveredAlpha = 0.08f, pressedAlpha = 0.24f),
)

/**
 * Titles in a condensed bold face, like a console's system menu; the brand's sibling apps share it.
 * shortcut: Android's built-in condensed face until Chakra Petch is bundled in every sibling app.
 */
val DisplayFont = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))

/**
 * One scale shared with the sibling apps, read at arm's length on small bright screens: titles
 * 24/20/18, body 16, details never below 14. Card titles (titleMedium, 18) stay a step above the
 * rows in them (bodyLarge, 16).
 */
private val AppTypography = Typography().let { t ->
    val title = { size: Int, line: Int -> TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = line.sp) }
    t.copy(
        headlineLarge = title(32, 40),
        headlineMedium = title(28, 36),
        headlineSmall = title(24, 32),
        titleLarge = title(20, 28),
        titleMedium = title(18, 24),
        titleSmall = t.titleSmall.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
        bodySmall = t.bodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = t.labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
    )
}

/** One radius for every card and panel, 16 dp; 12 for rows and badges, as in the sibling apps. */
private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
)

/** Always dark: handheld screens, often played at night. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PocketNutsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, typography = AppTypography, shapes = AppShapes) {
        CompositionLocalProvider(
            LocalRippleConfiguration provides DpadRipple,
            LocalBringIntoViewSpec provides FocusMarginSpec(with(LocalDensity.current) { 64.dp.toPx() }),
            content = content,
        )
    }
}

val OkColor = Color(0xFF5FD38D)
val WarnColor = Color(0xFFFFC857)

/** Warm card behind the device hero and the onboarding highlights. */
val HeroTint = Color(0xFF2A1A10)
