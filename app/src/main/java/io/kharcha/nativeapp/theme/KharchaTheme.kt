package io.kharcha.nativeapp.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * First Android version that exposes wallpaper-based Material You colors
 * (Android 12 / API 31). Below it the toggle is hidden and the app keeps its
 * own accent scheme.
 */
const val DYNAMIC_COLOR_MIN_SDK = 31

/** Whether the platform can supply dynamic colors on this API level. */
fun dynamicColorAvailable(sdkInt: Int): Boolean = sdkInt >= DYNAMIC_COLOR_MIN_SDK

/**
 * Effective dynamic-color flag: a persisted `true` is ignored on API < 31 so
 * an app restored onto an older device still renders the Kharcha scheme.
 */
fun resolveDynamicColor(enabled: Boolean, sdkInt: Int): Boolean =
    enabled && dynamicColorAvailable(sdkInt)

/**
 * Kharcha theme. Dark = Obsidian Metal (default on dark systems, matching
 * DESIGN.md startup resolution); light = Paper Alabaster.
 *
 * [accent], [amoled] and [dynamicColor] come from the persisted appearance
 * settings and are applied on top of the base scheme. The defaults keep every
 * existing call site source-compatible: emerald, non-AMOLED, no dynamic color.
 *
 * Dynamic color (API 31+) uses the wallpaper-derived Material You scheme and
 * therefore wins over [accent] and [amoled]: the platform owns every role.
 */
@Composable
fun KharchaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: KharchaAccent = KharchaAccent.Emerald,
    amoled: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val useDynamic = resolveDynamicColor(dynamicColor, Build.VERSION.SDK_INT)
    // The SDK guard is repeated literally so lint can see it: resolveDynamicColor
    // already implies it, but lint cannot follow the custom helper.
    val colorScheme = if (useDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        kharchaColorScheme(accent = accent, darkTheme = darkTheme, amoled = amoled)
    }
    val baseExtra = if (darkTheme) KharchaDarkExtraColors else KharchaLightExtraColors
    val extra = baseExtra.copy(
        accentTint = colorScheme.primary.copy(alpha = if (darkTheme) 0.12f else 0.09f),
        tabBarBg = if (darkTheme && amoled) Color.Black else baseExtra.tabBarBg,
    )
    CompositionLocalProvider(
        LocalKharchaExtraColors provides extra,
        LocalAbsoluteTonalElevation provides 0.dp,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = KharchaTypography, shapes = KharchaShapes, content = content)
    }
}
