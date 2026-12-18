package io.kharcha.nativeapp.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Kharcha theme. Dark = Obsidian Metal (default on dark systems, matching
 * DESIGN.md startup resolution); light = Paper Alabaster. Override explicitly
 * once the persisted theme-mode preference lands from the data module.
 */
@Composable
fun KharchaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) KharchaDarkColorScheme else KharchaLightColorScheme
    val extra = if (darkTheme) KharchaDarkExtraColors else KharchaLightExtraColors
    CompositionLocalProvider(LocalKharchaExtraColors provides extra) {
        MaterialTheme(colorScheme = colorScheme, typography = KharchaTypography, shapes = KharchaShapes, content = content)
    }
}
