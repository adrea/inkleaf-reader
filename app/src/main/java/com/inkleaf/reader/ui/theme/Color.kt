package com.inkleaf.reader.ui.theme

import androidx.compose.ui.graphics.Color
import com.inkleaf.reader.model.ReaderTheme

val InkLeafPrimary = Color(0xFF2E5A44)
val InkLeafOnPrimary = Color(0xFFFFFFFF)
val InkLeafPrimaryContainer = Color(0xFFD2E8D9)
val InkLeafOnPrimaryContainer = Color(0xFF0D281B)

val InkLeafSecondary = Color(0xFF5A6D60)
val InkLeafBackground = Color(0xFFFAF7F2)
val InkLeafSurface = Color(0xFFFFFFFF)
val InkLeafSurfaceVariant = Color(0xFFF0EAE0)
val InkLeafOnSurface = Color(0xFF1F2421)
val InkLeafOnSurfaceVariant = Color(0xFF5C635D)

val InkLeafDarkPrimary = Color(0xFF8CC5A3)
val InkLeafDarkOnPrimary = Color(0xFF0B2D1B)
val InkLeafDarkPrimaryContainer = Color(0xFF1F4531)
val InkLeafDarkBackground = Color(0xFF141615)
val InkLeafDarkSurface = Color(0xFF1C201E)
val InkLeafDarkOnSurface = Color(0xFFE4E7E4)

/**
 * Palette values for the dedicated reading canvas themes.
 */
data class ReaderPalette(
    val background: Color,
    val text: Color,
    val secondaryText: Color,
    val panelBackground: Color,
    val accent: Color
)

fun readerPaletteFor(theme: ReaderTheme): ReaderPalette {
    return when (theme) {
        ReaderTheme.LIGHT -> ReaderPalette(
            background = Color(0xFFFCFBF9),
            text = Color(0xFF232629),
            secondaryText = Color(0xFF6B7280),
            panelBackground = Color(0xFFF3F1EC),
            accent = InkLeafPrimary
        )
        ReaderTheme.SEPIA -> ReaderPalette(
            background = Color(0xFFF5ECD7),
            text = Color(0xFF3B2F20),
            secondaryText = Color(0xFF7B6A53),
            panelBackground = Color(0xFFEBE0C6),
            accent = Color(0xFF7C4D25)
        )
        ReaderTheme.DARK -> ReaderPalette(
            background = Color(0xFF181A1F),
            text = Color(0xFFD6D8DC),
            secondaryText = Color(0xFF8C929C),
            panelBackground = Color(0xFF23262E),
            accent = InkLeafDarkPrimary
        )
    }
}
