// File: Theme.kt
// Purpose: Central Material 3 theme wrapper combining VoxDub's dark color scheme,
// custom typography scale, and rounded shape hierarchy.
package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Mapped Material 3 dark palette used across all screens.
private val VoxDubDarkColorScheme = darkColorScheme(
    primary = TealWavePrimary,
    onPrimary = OnTealWave,
    primaryContainer = TealWaveContainer,
    onPrimaryContainer = OnTealWaveContainer,
    secondary = AmberEmotionSecondary,
    onSecondary = OnAmberEmotion,
    secondaryContainer = AmberEmotionContainer,
    onSecondaryContainer = OnAmberEmotionContainer,
    tertiary = CoralIntenseTertiary,
    onTertiary = OnCoralIntense,
    tertiaryContainer = CoralIntenseContainer,
    onTertiaryContainer = OnCoralIntenseContainer,
    background = StudioBackground,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceContainer,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = StudioBackground,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceContainer,
    surfaceContainerHigh = StudioSurfaceHigh,
    outline = StudioOutline,
    outlineVariant = StudioOutline.copy(alpha = 0.5f),
    error = ErrorCoral,
    onError = OnCoralIntense
)

// Shared corner radii matching Material 3 container hierarchy.
val VoxDubShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

// Root theme composable wrapping app content.
@Composable
fun VoxDubTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VoxDubDarkColorScheme,
        typography = VoxDubTypography,
        shapes = VoxDubShapes,
        content = content
    )
}
