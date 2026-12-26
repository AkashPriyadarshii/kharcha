package io.kharcha.nativeapp.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.kharcha.nativeapp.R

// Token values: ~/kharcha/src/theme/tokens.ts + DESIGN.md. Allo is bundled in
// res/font/ and used across all 12 Material typography slots.

data class KharchaExtraColors(
    val income: Color,
    val spendOver: Color,
    val warn: Color,
    val hairline: Color,
    val accentTint: Color,
    val tabBarBg: Color,
)

val LocalKharchaExtraColors = staticCompositionLocalOf {
    KharchaExtraColors(
        income = Color(0xFF34D399),
        spendOver = Color(0xFFFB7185),
        warn = Color(0xFFFBBF24),
        hairline = Color.White.copy(alpha = 0.11f),
        accentTint = Color(0xFF22C58B).copy(alpha = 0.12f),
        tabBarBg = Color(0xFF14141A),
    )
}

val KharchaDarkExtraColors = KharchaExtraColors(
    income = Color(0xFF34D399),
    spendOver = Color(0xFFFB7185),
    warn = Color(0xFFFBBF24),
    hairline = Color.White.copy(alpha = 0.075f),
    accentTint = Color(0xFF22C58B).copy(alpha = 0.12f),
    tabBarBg = Color(0xFF14141A),
)

val KharchaLightExtraColors = KharchaExtraColors(
    income = Color(0xFF046C4E),
    spendOver = Color(0xFFB42318),
    warn = Color(0xFF92400E),
    hairline = Color(0xFF111114).copy(alpha = 0.10f),
    accentTint = Color(0xFF0B6E4F).copy(alpha = 0.09f),
    tabBarBg = Color.White,
)

// Obsidian Metal (dark default): near-black green-tinted surfaces, no pure black/white.
val KharchaDarkColorScheme = darkColorScheme(
    primary = Color(0xFF22C58B),
    onPrimary = Color(0xFF032217),
    primaryContainer = Color(0xFF0B6E4F),
    onPrimaryContainer = Color(0xFFF4F4F6),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF111115),
    secondaryContainer = Color(0xFF0B6E4F).copy(alpha = 0.28f),
    onSecondaryContainer = Color(0xFF34D399),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF111115),
    tertiaryContainer = Color(0xFF0B6E4F).copy(alpha = 0.28f),
    onTertiaryContainer = Color(0xFF34D399),
    error = Color(0xFFFB7185),
    onError = Color(0xFF111114),
    background = Color(0xFF09090C),
    onBackground = Color(0xFFF4F4F6),
    surface = Color(0xFF111115),
    onSurface = Color(0xFFF4F4F6),
    surfaceVariant = Color(0xFF18181F),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF09090C),
    surfaceContainerLow = Color(0xFF111115),
    surfaceContainer = Color(0xFF18181F),
    surfaceContainerHigh = Color(0xFF202029),
    surfaceContainerHighest = Color(0xFF202029),
    outline = Color.White.copy(alpha = 0.14f),
    outlineVariant = Color.White.copy(alpha = 0.075f),
    inverseSurface = Color(0xFFF4F4F6),
    inverseOnSurface = Color(0xFF111115),
)

// Paper Alabaster (light): warm off-white, emerald #0B6E4F.
val KharchaLightColorScheme = lightColorScheme(
    primary = Color(0xFF0B6E4F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDFF2E9),
    onPrimaryContainer = Color(0xFF111114),
    secondary = Color(0xFF52525B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFF2E9),
    onSecondaryContainer = Color(0xFF0B6E4F),
    tertiary = Color(0xFF046C4E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDFF2E9),
    onTertiaryContainer = Color(0xFF046C4E),
    error = Color(0xFFB42318),
    onError = Color.White,
    background = Color(0xFFF6F4EF),
    onBackground = Color(0xFF111114),
    surface = Color.White,
    onSurface = Color(0xFF111114),
    surfaceVariant = Color(0xFFECE8DF),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECE8DF),
    surfaceContainerHigh = Color(0xFFE2DDD2),
    surfaceContainerHighest = Color(0xFFE2DDD2),
    outline = Color(0xFF111114).copy(alpha = 0.15f),
    outlineVariant = Color(0xFF111114).copy(alpha = 0.08f),
    inverseSurface = Color(0xFF111114),
    inverseOnSurface = Color(0xFFF6F4EF),
)

/**
 * User-selectable accent. Emerald is the original Obsidian Metal / Paper
 * Alabaster accent, so it stays the default and the fallback for unknown
 * persisted values. [wire] is the stored string, [label] the picker text.
 */
enum class KharchaAccent(val wire: String, val label: String) {
    Emerald("emerald", "Emerald"),
    Indigo("indigo", "Indigo"),
    Amber("amber", "Amber"),
    Rose("rose", "Rose"),
}

/** The scheme roles an accent owns; every other role keeps the base scheme. */
data class KharchaAccentRoles(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
)

fun kharchaAccentRoles(accent: KharchaAccent, darkTheme: Boolean): KharchaAccentRoles =
    if (darkTheme) {
        when (accent) {
            KharchaAccent.Emerald -> KharchaAccentRoles(
                primary = Color(0xFF22C58B),
                onPrimary = Color(0xFF032217),
                primaryContainer = Color(0xFF0B6E4F),
                onPrimaryContainer = Color(0xFFF4F4F6),
                secondaryContainer = Color(0xFF0B6E4F).copy(alpha = 0.28f),
                onSecondaryContainer = Color(0xFF34D399),
                tertiary = Color(0xFF34D399),
                tertiaryContainer = Color(0xFF0B6E4F).copy(alpha = 0.28f),
                onTertiaryContainer = Color(0xFF34D399),
            )
            KharchaAccent.Indigo -> KharchaAccentRoles(
                primary = Color(0xFF818CF8),
                onPrimary = Color(0xFF1E1B4B),
                primaryContainer = Color(0xFF3730A3),
                onPrimaryContainer = Color(0xFFF4F4F6),
                secondaryContainer = Color(0xFF3730A3).copy(alpha = 0.32f),
                onSecondaryContainer = Color(0xFFA5B4FC),
                tertiary = Color(0xFFA5B4FC),
                tertiaryContainer = Color(0xFF3730A3).copy(alpha = 0.32f),
                onTertiaryContainer = Color(0xFFC7D2FE),
            )
            KharchaAccent.Amber -> KharchaAccentRoles(
                primary = Color(0xFFFBBF24),
                onPrimary = Color(0xFF2B1D00),
                primaryContainer = Color(0xFF92400E),
                onPrimaryContainer = Color(0xFFF4F4F6),
                secondaryContainer = Color(0xFF92400E).copy(alpha = 0.32f),
                onSecondaryContainer = Color(0xFFFCD34D),
                tertiary = Color(0xFFFCD34D),
                tertiaryContainer = Color(0xFF92400E).copy(alpha = 0.32f),
                onTertiaryContainer = Color(0xFFFDE68A),
            )
            KharchaAccent.Rose -> KharchaAccentRoles(
                primary = Color(0xFFF472B6),
                onPrimary = Color(0xFF3B0722),
                primaryContainer = Color(0xFF9D174D),
                onPrimaryContainer = Color(0xFFF4F4F6),
                secondaryContainer = Color(0xFF9D174D).copy(alpha = 0.32f),
                onSecondaryContainer = Color(0xFFF9A8D4),
                tertiary = Color(0xFFFDA4AF),
                tertiaryContainer = Color(0xFF9F1239).copy(alpha = 0.32f),
                onTertiaryContainer = Color(0xFFFDA4AF),
            )
        }
    } else {
        when (accent) {
            KharchaAccent.Emerald -> KharchaAccentRoles(
                primary = Color(0xFF0B6E4F),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFDFF2E9),
                onPrimaryContainer = Color(0xFF111114),
                secondaryContainer = Color(0xFFDFF2E9),
                onSecondaryContainer = Color(0xFF0B6E4F),
                tertiary = Color(0xFF046C4E),
                tertiaryContainer = Color(0xFFDFF2E9),
                onTertiaryContainer = Color(0xFF046C4E),
            )
            KharchaAccent.Indigo -> KharchaAccentRoles(
                primary = Color(0xFF4338CA),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFE0E7FF),
                onPrimaryContainer = Color(0xFF111114),
                secondaryContainer = Color(0xFFE0E7FF),
                onSecondaryContainer = Color(0xFF3730A3),
                tertiary = Color(0xFF2563EB),
                tertiaryContainer = Color(0xFFDBEAFE),
                onTertiaryContainer = Color(0xFF1E40AF),
            )
            KharchaAccent.Amber -> KharchaAccentRoles(
                primary = Color(0xFF92400E),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFFEF3C7),
                onPrimaryContainer = Color(0xFF111114),
                secondaryContainer = Color(0xFFFEF3C7),
                onSecondaryContainer = Color(0xFF92400E),
                tertiary = Color(0xFF78350F),
                tertiaryContainer = Color(0xFFFEF3C7),
                onTertiaryContainer = Color(0xFF78350F),
            )
            KharchaAccent.Rose -> KharchaAccentRoles(
                primary = Color(0xFFBE123C),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFFFE4E6),
                onPrimaryContainer = Color(0xFF111114),
                secondaryContainer = Color(0xFFFFE4E6),
                onSecondaryContainer = Color(0xFF9F1239),
                tertiary = Color(0xFFBE123C),
                tertiaryContainer = Color(0xFFFFE4E6),
                onTertiaryContainer = Color(0xFF881337),
            )
        }
    }

/**
 * Resolve the whole scheme: accent roles over the base Obsidian Metal / Paper
 * Alabaster scheme, then AMOLED turns dark surfaces true black. AMOLED is a
 * dark-mode modifier only, so light mode is untouched. Hairline borders and
 * `surfaceVariant` stay as-is so cards and chips keep their edges.
 */
fun kharchaColorScheme(
    accent: KharchaAccent = KharchaAccent.Emerald,
    darkTheme: Boolean = false,
    amoled: Boolean = false,
): ColorScheme {
    val base = if (darkTheme) KharchaDarkColorScheme else KharchaLightColorScheme
    val roles = kharchaAccentRoles(accent, darkTheme)
    val accented = base.copy(
        primary = roles.primary,
        onPrimary = roles.onPrimary,
        primaryContainer = roles.primaryContainer,
        onPrimaryContainer = roles.onPrimaryContainer,
        secondaryContainer = roles.secondaryContainer,
        onSecondaryContainer = roles.onSecondaryContainer,
        tertiary = roles.tertiary,
        tertiaryContainer = roles.tertiaryContainer,
        onTertiaryContainer = roles.onTertiaryContainer,
    )
    if (!darkTheme || !amoled) return accented
    return accented.copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color.Black,
        surfaceContainer = Color.Black,
        surfaceContainerHigh = Color.Black,
        surfaceContainerHighest = Color.Black,
    )
}

val AlloFontFamily = FontFamily(
    Font(R.font.allo_regular, FontWeight.Normal),
    Font(R.font.allo_medium, FontWeight.Medium),
    Font(R.font.allo_semibold, FontWeight.SemiBold),
    Font(R.font.allo_bold, FontWeight.Bold),
    Font(R.font.allo_extrabold, FontWeight.ExtraBold),
)

// Type scale from tokens.ts Type (heroRupees 44/700, display 34/700, screenTitle
// 28/700, cardTitle 18/700, rowTitle/amount 15/600, body 14/400, rowSub/meta
// 12, badge 11/600). No lineHeight is pinned: TextStyle defaults leave it
// Unspecified so text scales and wraps cleanly at 200% font scale.
val KharchaTypography = Typography(
    displayLarge = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 44.sp, letterSpacing = (-1.8).sp),
    displayMedium = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.8).sp),
    displaySmall = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = (-0.6).sp),
    headlineLarge = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = (-0.6).sp),
    headlineMedium = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = (-0.6).sp),
    headlineSmall = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = (-0.1).sp),
    bodyLarge = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    labelLarge = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = AlloFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.2.sp),
)

// Radius tokens: crisp obsidian/paper geometry (no egg/oval dialogs).
val KharchaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(20.dp),
)
