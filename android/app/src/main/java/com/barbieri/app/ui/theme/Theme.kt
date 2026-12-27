package com.barbieri.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BarbieriDarkColorScheme = darkColorScheme(
    primary = BronzePrimary,
    onPrimary = OnBronze,
    primaryContainer = BronzeContainer,
    onPrimaryContainer = BronzeBright,
    secondary = TaupeSecondary,
    onSecondary = BackgroundCharcoal,
    secondaryContainer = SurfaceElevated,
    onSecondaryContainer = IvoryText,
    tertiary = BronzeBright,
    onTertiary = OnBronze,
    background = BackgroundCharcoal,
    onBackground = IvoryText,
    surface = BackgroundCharcoal,
    onSurface = IvoryText,
    surfaceVariant = SurfaceEspresso,
    onSurfaceVariant = TaupeSecondary,
    surfaceContainerLowest = BackgroundCharcoal,
    surfaceContainerLow = SurfaceEspresso,
    surfaceContainer = SurfaceEspresso,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceElevated,
    outline = SubtleRule,
    outlineVariant = SubtleRule,
    error = ErrorTerracotta,
    onError = OnErrorDark
)

private val BarbieriShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

@Composable
fun BarbieriTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BarbieriDarkColorScheme,
        typography = BarbieriTypography,
        shapes = BarbieriShapes,
        content = content
    )
}
