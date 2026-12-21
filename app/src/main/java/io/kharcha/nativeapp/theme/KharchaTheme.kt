package io.kharcha.nativeapp.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Kharcha theme. Dark = Obsidian Metal (default on dark systems, matching
 * DESIGN.md startup resolution); light = Paper Alabaster.
 *
 * [accent] and [amoled] come from the persisted appearance settings and are
 * applied on top of the base scheme. The defaults keep every existing call
 * site source-compatible: emerald, non-AMOLED.
 */
@Composable
fun KharchaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: KharchaAccent = KharchaAccent.Emerald,
    amoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = kharchaColorScheme(accent = accent, darkTheme = darkTheme, amoled = amoled)
    val extra = if (darkTheme) KharchaDarkExtraColors else KharchaLightExtraColors
    CompositionLocalProvider(LocalKharchaExtraColors provides extra) {
        MaterialTheme(colorScheme = colorScheme, typography = KharchaTypography, shapes = KharchaShapes, content = content)
    }
}
