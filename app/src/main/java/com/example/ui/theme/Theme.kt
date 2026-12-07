package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class ExtendedColors(
    val heroStart: Color,
    val heroEnd: Color,
    val statusConnected: Color,
    val statusConnectedContainer: Color,
    val statusWarning: Color,
    val statusWarningContainer: Color,
    val statusNeutral: Color,
    val statusNeutralContainer: Color,
    val premiumGold: Color,
    val premiumGoldContainer: Color,
)

val LocalExtendedColors = staticCompositionLocalOf {
    ExtendedColors(
        heroStart = EmeraldHeroStart,
        heroEnd = EmeraldHeroEnd,
        statusConnected = EmeraldPrimary,
        statusConnectedContainer = EmeraldPrimaryContainer,
        statusWarning = AmberTertiary,
        statusWarningContainer = AmberContainer,
        statusNeutral = InkOnSurfaceVariant,
        statusNeutralContainer = AlabasterSurfaceVariant,
        premiumGold = AmberTertiary,
        premiumGoldContainer = AmberContainer,
    )
}

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = EmeraldPrimaryContainer,
    onPrimaryContainer = EmeraldOnPrimaryContainer,
    secondary = SlateTealSecondary,
    onSecondary = SlateTealOnSecondary,
    secondaryContainer = SlateTealContainer,
    onSecondaryContainer = SlateTealOnSecondaryContainer,
    tertiary = AmberTertiary,
    onTertiary = AmberOnTertiary,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = AmberOnTertiaryContainer,
    error = DangerLight,
    onError = DangerOnLight,
    errorContainer = DangerContainerLight,
    onErrorContainer = DangerOnContainerLight,
    background = AlabasterBackground,
    onBackground = InkOnSurface,
    surface = AlabasterSurface,
    onSurface = InkOnSurface,
    surfaceVariant = AlabasterSurfaceVariant,
    onSurfaceVariant = InkOnSurfaceVariant,
    outline = HairlineOutline,
    outlineVariant = HairlineOutlineVariant,
)

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = EmeraldOnPrimaryDark,
    primaryContainer = EmeraldPrimaryContainerDark,
    onPrimaryContainer = EmeraldOnPrimaryContainerDark,
    secondary = SlateTealSecondaryDark,
    onSecondary = SlateTealOnSecondaryDark,
    secondaryContainer = SlateTealContainerDark,
    onSecondaryContainer = SlateTealOnSecondaryContainerDark,
    tertiary = AmberTertiaryDark,
    onTertiary = AmberOnTertiaryDark,
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberOnTertiaryContainerDark,
    error = DangerDark,
    onError = DangerOnDark,
    errorContainer = DangerContainerDark,
    onErrorContainer = DangerOnContainerDark,
    background = ForestBackgroundDark,
    onBackground = LightInkDark,
    surface = ForestSurfaceDark,
    onSurface = LightInkDark,
    surfaceVariant = ForestSurfaceVariantDark,
    onSurfaceVariant = MutedInkDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun WhatsAppUtilityTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) {
        ExtendedColors(
            heroStart = Color(0xFF0E7A57),
            heroEnd = Color(0xFF063D2B),
            statusConnected = EmeraldPrimaryDark,
            statusConnectedContainer = EmeraldPrimaryContainerDark,
            statusWarning = AmberTertiaryDark,
            statusWarningContainer = AmberContainerDark,
            statusNeutral = MutedInkDark,
            statusNeutralContainer = ForestSurfaceVariantDark,
            premiumGold = AmberTertiaryDark,
            premiumGoldContainer = AmberContainerDark,
        )
    } else {
        ExtendedColors(
            heroStart = EmeraldHeroStart,
            heroEnd = EmeraldHeroEnd,
            statusConnected = EmeraldPrimary,
            statusConnectedContainer = EmeraldPrimaryContainer,
            statusWarning = AmberTertiary,
            statusWarningContainer = AmberContainer,
            statusNeutral = InkOnSurfaceVariant,
            statusNeutralContainer = AlabasterSurfaceVariant,
            premiumGold = AmberTertiary,
            premiumGoldContainer = AmberContainer,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(LocalExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
