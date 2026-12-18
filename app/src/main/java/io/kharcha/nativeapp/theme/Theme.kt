package io.kharcha.nativeapp.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Token values: ~/kharcha/src/theme/tokens.ts + DESIGN.md. Fonts Allo/SpaceMono
// are not bundled yet, so FontFamily.Default is used (TODO integration: bundle
// fonts or keep system sans + tabular figures via fontFeatureSettings).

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
        hairline = Color.White.copy(alpha = 0.075f),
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
    hairline = Color(0xFF111114).copy(alpha = 0.08f),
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
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF111115),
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
    tertiary = Color(0xFF046C4E),
    onTertiary = Color.White,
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

// Type scale from tokens.ts Type (heroRupees 44/700, display 34/700, screenTitle
// 28/700, cardTitle 18/700, rowTitle/amount 15/600, body 14/400, rowSub/meta
// 12, badge 11/600). No lineHeight is pinned: TextStyle defaults leave it
// Unspecified so text scales and wraps cleanly at 200% font scale.
val KharchaTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 44.sp, letterSpacing = (-1.8).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = (-0.6).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = (-0.1).sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.2.sp),
)

// Radius tokens: sm 10, md 16, lg 22, xl 26, pill 999.
val KharchaShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(999.dp),
)
