package dev.graft.app.ai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.graft.app.ai.data.ThemeMode

private val ForgeMateDarkScheme = darkColorScheme(
    primary = AccentForge,
    onPrimary = InkBlack,
    secondary = AccentAmber,
    background = InkBlack,
    onBackground = TextPrimaryDark,
    surface = PanelDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = PanelDarkElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = StrokeSubtle,
    error = ErrorRed
)

private val ForgeMateLightScheme = lightColorScheme(
    primary = AccentForgeOnLight,
    onPrimary = Color.White,
    secondary = AccentAmberOnLight,
    background = SurfaceLight,
    onBackground = TextPrimaryLight,
    surface = PanelLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = PanelLightElevated,
    onSurfaceVariant = TextSecondaryLight,
    outline = StrokeSubtleLight,
    error = ErrorRed
)

@Composable
fun ForgeMateTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val useDarkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (useDarkTheme) ForgeMateDarkScheme else ForgeMateLightScheme,
        typography = ForgeMateTypography,
        content = content
    )
}
