package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class DesktopPalettePreset(
    val id: String,
    val name: String,
    val lightPrimary: Color,
    val darkPrimary: Color,
    val lightSecondary: Color,
    val darkSecondary: Color,
    val lightTertiary: Color,
    val darkTertiary: Color,
)

val desktopPalettePresets = listOf(
    DesktopPalettePreset(
        id = "default",
        name = "Linear",
        lightPrimary = Color(0xFF5C68D0),
        darkPrimary = Color(0xFFA5ADFF),
        lightSecondary = Color(0xFF62666D),
        darkSecondary = Color(0xFFB4BCD0),
        lightTertiary = Color(0xFF7953BD),
        darkTertiary = Color(0xFFC6A7FF),
    ),
    DesktopPalettePreset(
        id = "ocean",
        name = "Vercel",
        lightPrimary = Color(0xFF0064E2),
        darkPrimary = Color(0xFF50A8FF),
        lightSecondary = Color(0xFF666666),
        darkSecondary = Color(0xFFA1A1A1),
        lightTertiary = Color(0xFF7C00C9),
        darkTertiary = Color(0xFFC472FB),
    ),
    DesktopPalettePreset(
        id = "sunset",
        name = "Raycast",
        lightPrimary = Color(0xFFBA3F4A),
        darkPrimary = Color(0xFFFF6363),
        lightSecondary = Color(0xFF5F6170),
        darkSecondary = Color(0xFFB9BBC6),
        lightTertiary = Color(0xFF7653A6),
        darkTertiary = Color(0xFFC6A0F6),
    ),
    DesktopPalettePreset(
        id = "forest",
        name = "Dracula",
        lightPrimary = Color(0xFF644AC9),
        darkPrimary = Color(0xFFBD93F9),
        lightSecondary = Color(0xFF036A96),
        darkSecondary = Color(0xFF8BE9FD),
        lightTertiary = Color(0xFFA3144D),
        darkTertiary = Color(0xFFFF79C6),
    ),
    DesktopPalettePreset(
        id = "lavender",
        name = "Catppuccin",
        lightPrimary = Color(0xFF8839EF),
        darkPrimary = Color(0xFFCBA6F7),
        lightSecondary = Color(0xFF1E66F5),
        darkSecondary = Color(0xFF89B4FA),
        lightTertiary = Color(0xFF11757B),
        darkTertiary = Color(0xFF94E2D5),
    ),
)

@Composable
fun HitonseeDesktopTheme(
    paletteId: String = "default",
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val preset = desktopPalettePresets.firstOrNull { it.id == paletteId } ?: desktopPalettePresets.first()
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = preset.darkPrimary,
            onPrimary = Color(0xFF0B0B10),
            primaryContainer = preset.darkPrimary.copy(alpha = 0.22f),
            onPrimaryContainer = preset.darkPrimary,
            secondary = preset.darkSecondary,
            onSecondary = Color(0xFF0B0B10),
            secondaryContainer = Color(0xFF1B1C24),
            onSecondaryContainer = Color(0xFFE6E8F0),
            tertiary = preset.darkTertiary,
            background = Color(0xFF000000),
            onBackground = Color(0xFFF2F3F7),
            surface = Color(0xFF000000),
            onSurface = Color(0xFFF2F3F7),
            surfaceVariant = Color(0xFF14151B),
            onSurfaceVariant = Color(0xFF9095A5),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF0D0E12),
            surfaceContainer = Color(0xFF13141A),
            surfaceContainerHigh = Color(0xFF1A1C24),
            surfaceContainerHighest = Color(0xFF232630),
            outline = Color(0xFF343846),
            outlineVariant = Color(0xFF232632),
            error = Color(0xFFFF6B7A),
            onError = Color(0xFF190507),
        )
    } else {
        lightColorScheme(
            primary = preset.lightPrimary,
            onPrimary = Color.White,
            primaryContainer = preset.lightPrimary.copy(alpha = 0.14f),
            onPrimaryContainer = preset.lightPrimary,
            secondary = preset.lightSecondary,
            tertiary = preset.lightTertiary,
            background = Color(0xFFF7F8FA),
            onBackground = Color(0xFF111318),
            surface = Color(0xFFF7F8FA),
            onSurface = Color(0xFF111318),
            surfaceVariant = Color(0xFFECEEF3),
            onSurfaceVariant = Color(0xFF5C6270),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFF2F3F7),
            surfaceContainerHigh = Color(0xFFE9ECF2),
            outlineVariant = Color(0xFFD8DCE6),
            error = Color(0xFFC93345),
        )
    }

    val scrollbarStyle = ScrollbarStyle(
        minimalHeight = 40.dp,
        thickness = 6.dp,
        shape = RoundedCornerShape(3.dp),
        hoverDurationMillis = 200,
        unhoverColor = colors.onBackground.copy(alpha = 0.24f),
        hoverColor = colors.primary.copy(alpha = 0.85f),
    )

    MaterialTheme(
        colorScheme = colors,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides colors.onBackground,
            LocalScrollbarStyle provides scrollbarStyle,
        ) {
            content()
        }
    }
}
