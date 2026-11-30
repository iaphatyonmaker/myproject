package com.iacreationart.vibe.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NeonViolet = Color(0xFF7C4DFF)
val NeonCyan = Color(0xFF00E5FF)
val NeonPink = Color(0xFFFF4D9D)
val DeepBlack = Color(0xFF0E0E12)
val SurfaceDark = Color(0xFF17171D)
val SurfaceDarkElevated = Color(0xFF1F1F27)
val CloudWhite = Color(0xFFFAFAFC)
val SurfaceLight = Color(0xFFFFFFFF)
val InkDark = Color(0xFF1B1B22)

private val DarkColors = darkColorScheme(
    primary = NeonViolet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A2FB8),
    onPrimaryContainer = Color(0xFFE7DEFF),
    secondary = NeonCyan,
    onSecondary = Color(0xFF00323A),
    tertiary = NeonPink,
    background = DeepBlack,
    onBackground = Color(0xFFECECF1),
    surface = SurfaceDark,
    onSurface = Color(0xFFECECF1),
    surfaceVariant = SurfaceDarkElevated,
    onSurfaceVariant = Color(0xFFB9B9C6),
    outline = Color(0xFF4A4A57),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF6A3DE8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7DEFF),
    onPrimaryContainer = Color(0xFF25005B),
    secondary = Color(0xFF008C9E),
    onSecondary = Color.White,
    tertiary = Color(0xFFC81E6E),
    background = CloudWhite,
    onBackground = InkDark,
    surface = SurfaceLight,
    onSurface = InkDark,
    surfaceVariant = Color(0xFFEDECF4),
    onSurfaceVariant = Color(0xFF59596A),
    outline = Color(0xFF8A8A9C),
)

@Composable
fun VibeMusicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
