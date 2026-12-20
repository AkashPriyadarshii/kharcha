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
val CategoryRingPalette: List<String> = listOf("#22C58B", "#60A5FA", "#FBBF24", "#FB7185")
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
