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
val RoyalBlue = Color(0xFF2A5CFF)
val VividYellow = Color(0xFFFFD500)
val MintGreen = Color(0xFF00E676)
val AmberOrange = Color(0xFFFFAB00)
val PureBlack = Color(0xFF000000)
val DeepBlack = Color(0xFF0B0B0F)
val SurfaceDark = Color(0xFF16161C)
val SurfaceDarkElevated = Color(0xFF1F1F27)
val CloudWhite = Color(0xFFFAFAFC)
val SurfaceLight = Color(0xFFFFFFFF)
val InkDark = Color(0xFF1B1B22)

private val DarkColors = darkColorScheme(
    primary = RoyalBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1030B8),
    onPrimaryContainer = Color(0xFFDEE4FF),
    secondary = VividYellow,
    onSecondary = Color(0xFF332B00),
    tertiary = NeonCyan,
    background = DeepBlack,
    onBackground = Color(0xFFECECF1),
    surface = DeepBlack,
    onSurface = Color(0xFFECECF1),
    surfaceVariant = SurfaceDark,
    onSurfaceVariant = Color(0xFFB9B9C6),
    outline = Color(0xFF4A4A57),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E45E0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDEE4FF),
    onPrimaryContainer = Color(0xFF001159),
    secondary = Color(0xFFB58F00),
    onSecondary = Color.White,
    tertiary = Color(0xFF008C9E),
    background = CloudWhite,
    onBackground = InkDark,
    surface = SurfaceLight,
    onSurface = InkDark,
    surfaceVariant = Color(0xFFEDECF4),
    onSurfaceVariant = Color(0xFF59596A),
    outline = Color(0xFF8A8A9C),
)

val AccentChoices = listOf(
    RoyalBlue,
    VividYellow,
    NeonViolet,
    NeonPink,
    NeonCyan,
    MintGreen,
    AmberOrange,
)

fun accentColor(index: Int): Color = AccentChoices[index % AccentChoices.size]

@Composable
fun VibeMusicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    amoled: Boolean = false,
    accent: Color? = null,
    content: @Composable () -> Unit,
) {
    val base = if (darkTheme) {
        if (amoled) {
            DarkColors.copy(
                background = PureBlack,
                surface = PureBlack,
                surfaceVariant = SurfaceDark,
            )
        } else {
            DarkColors
        }
    } else {
        LightColors
    }
    val scheme = if (accent != null) {
        base.copy(
            primary = accent,
            primaryContainer = accent.copy(alpha = 0.35f),
        )
    } else {
        base
    }
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
