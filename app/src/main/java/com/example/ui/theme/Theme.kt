package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = DeepSageGreen,
    onPrimary = Color.White,
    primaryContainer = SoftSageContainer,
    onPrimaryContainer = OnSageContainer,
    secondary = WarmTerracotta,
    onSecondary = Color.White,
    secondaryContainer = SoftTerracottaContainer,
    onSecondaryContainer = OnTerracottaContainer,
    tertiary = AmberWarning,
    onTertiary = Color.White,
    tertiaryContainer = AmberWarningContainer,
    onTertiaryContainer = DeepCharcoal,
    background = WarmOffWhite,
    onBackground = DeepCharcoal,
    surface = CrispAlabaster,
    onSurface = DeepCharcoal,
    surfaceVariant = WarmSurfaceVariant,
    onSurfaceVariant = MutedCharcoal,
    outline = SubtleOutline,
    outlineVariant = SoftOutlineVariant,
    error = HighContrastCrimson,
    onError = Color.White,
    errorContainer = SoftCrimsonContainer,
    onErrorContainer = OnCrimsonContainer
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkSagePrimary,
    onPrimary = DarkOnSagePrimary,
    primaryContainer = DarkSageContainer,
    onPrimaryContainer = DarkOnSageContainer,
    secondary = DarkTerracottaSecondary,
    onSecondary = DarkOnTerracottaSecondary,
    secondaryContainer = DarkTerracottaContainer,
    onSecondaryContainer = DarkOnTerracottaContainer,
    background = DarkWarmBackground,
    onBackground = DarkTextPrimary,
    surface = DarkWarmSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkOutline,
    outlineVariant = DarkSurfaceVariant,
    error = DarkCrimson,
    onError = Color(0xFF4A0A0A),
    errorContainer = DarkCrimsonContainer,
    onErrorContainer = Color(0xFFFFDAD6)
)

val SetuCareShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SetuCareTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = SetuCareShapes,
        content = content
    )
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    SetuCareTheme(darkTheme = darkTheme, content = content)
}
