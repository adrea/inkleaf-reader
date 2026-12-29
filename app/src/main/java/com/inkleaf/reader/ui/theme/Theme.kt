package com.inkleaf.reader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColors = lightColorScheme(
    primary = InkLeafPrimary,
    onPrimary = InkLeafOnPrimary,
    primaryContainer = InkLeafPrimaryContainer,
    onPrimaryContainer = InkLeafOnPrimaryContainer,
    secondary = InkLeafSecondary,
    background = InkLeafBackground,
    surface = InkLeafSurface,
    surfaceVariant = InkLeafSurfaceVariant,
    onSurface = InkLeafOnSurface,
    onSurfaceVariant = InkLeafOnSurfaceVariant
)

private val DarkColors = darkColorScheme(
    primary = InkLeafDarkPrimary,
    onPrimary = InkLeafDarkOnPrimary,
    primaryContainer = InkLeafDarkPrimaryContainer,
    background = InkLeafDarkBackground,
    surface = InkLeafDarkSurface,
    onSurface = InkLeafDarkOnSurface
)

@Composable
fun InkLeafReaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = InkLeafTypography,
        content = content
    )
}
