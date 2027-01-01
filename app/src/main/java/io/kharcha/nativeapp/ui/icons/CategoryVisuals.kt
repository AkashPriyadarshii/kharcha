package io.kharcha.nativeapp.ui.icons

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kharcha.logic.CategoryColors
import io.kharcha.logic.CategoryIconKey
import io.kharcha.logic.MerchantDisplay

/**
 * Clean-room ring palette used to resolve stable category hues. The values are
 * our own theme-adjacent tones (emerald, sky, amber, rose), not the reference's
 * table; violet is deliberately absent so the hue filter in
 * [CategoryColors.getCategoryColor] is a no-op here.
 */
/**
 * Eight distinct, violet-free category ring colours for Insights donuts and
 * badges. Indices 0..3 stay identical to the legacy 4-colour palette so
 * Groceries/Transport/Food/Health keep their anchors; indices 4..7 give
 * Shopping, Travel, Bills, and Loan distinct slices with mod-4 parity when
 * callers pass a 4-colour palette.
 */
val CategoryRingPalette: List<String> = listOf(
    "#22C58B", // 0: Groceries / Cash (emerald)
    "#60A5FA", // 1: Transport / Transfer (blue)
    "#FBBF24", // 2: Food / Coffee (amber)
    "#FB7185", // 3: Health (rose)
    "#2DD4BF", // 4: Shopping (teal)
    "#38BDF8", // 5: Travel (cyan, 5 % 4 == 1)
    "#FB923C", // 6: Bills (orange, 6 % 4 == 2)
    "#A3E635", // 7: Loan (lime, 7 % 4 == 3)
)
val CategoryFallbackArgb: Int = 0xFF888888.toInt()

/** Stable ARGB for a category, falling back to neutral grey when unresolvable. */
fun categoryArgb(category: String, ringColors: List<String> = CategoryRingPalette): Int =
    IconMath.parseHex(CategoryColors.getCategoryColor(category, ringColors)) ?: CategoryFallbackArgb

/**
 * Category squircle: a 14%-alpha wash of the category hue with a glyph whose
 * ink is contrast-corrected against that wash (3:1 graphic minimum).
 */
@Composable
fun CategoryBadge(
    category: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = category.ifBlank { "Other" },
) {
    CategoryBadge(
        iconKey = MerchantDisplay.resolveCategoryIconKey(category),
        baseArgb = categoryArgb(category),
        modifier = modifier,
        size = size,
        contentDescription = contentDescription,
    )
}

@Composable
fun CategoryBadge(
    iconKey: CategoryIconKey,
    baseArgb: Int,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    val surface = MaterialTheme.colorScheme.surface.toArgb()
    val wash = IconMath.wash(baseArgb, surface)
    val ink = IconMath.ensureGraphicContrast(baseArgb, wash)
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(Color(wash)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = categoryGlyph(iconKey),
            contentDescription = contentDescription,
            tint = Color(ink),
            modifier = Modifier.size(size * 0.55f),
        )
    }
}
