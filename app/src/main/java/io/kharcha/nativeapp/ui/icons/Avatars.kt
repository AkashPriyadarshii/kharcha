package io.kharcha.nativeapp.ui.icons

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kharcha.logic.CornerBadgeKind
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors

/** Monogram inputs for a merchant: initials, resolved tone and the matched category. */
data class MerchantMonogram(
    val initials: String,
    val tone: AvatarTone,
    val category: String?,
)

/**
 * Pure monogram resolution. A dictionary hit tints the avatar with its category
 * colour and takes initials from the curated short name (or the matched key when
 * the entry has none); an unknown merchant keeps the hash-based tone and plain
 * initials unchanged.
 */
fun merchantMonogram(name: String): MerchantMonogram {
    val entry = MerchantDictionary.lookup(name)
        ?: return MerchantMonogram(
            initials = IconMath.initials(name),
            tone = IconMath.avatarTone(name),
            category = null,
        )
    return MerchantMonogram(
        initials = IconMath.initials(entry.shortName ?: entry.key),
        tone = categoryAvatarTone(entry.category),
        category = entry.category,
    )
}

/** Solid monogram backdrop from a category hue, with contrast-checked ink. */
fun categoryAvatarTone(category: String): AvatarTone {
    val background = categoryArgb(category)
    return AvatarTone(background = background, ink = IconMath.readableInk(background, minRatio = 4.5))
}

/**
 * Merchant avatar: renders a bundled brand PNG logo inside a crisp white circle
 * with a hairline border ring when matched, otherwise falls back to a
 * deterministic monogram circle with contrast-checked initials.
 */
@Composable
fun MerchantAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val logo = rememberBrandLogoBitmap(name)
    if (logo != null) {
        val hairline = LocalKharchaExtraColors.current.hairline
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.dp, hairline, CircleShape)
                .padding(4.dp)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size - 8.dp),
            )
        }
        return
    }
    val monogram = remember(name) { merchantMonogram(name) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(monogram.tone.background))
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = monogram.initials,
            style = MaterialTheme.typography.labelLarge,
            color = Color(monogram.tone.ink),
            maxLines = 1,
        )
    }
}

/**
 * Avatar with an optional corner badge. The whole cluster is decorative: the
 * surrounding row already carries the merchant and badge state in its
 * semantics.
 */
@Composable
fun MerchantAvatarWithBadge(
    name: String,
    badge: CornerBadgeKind?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Box(modifier = modifier.size(size).clearAndSetSemantics {}) {
        MerchantAvatar(name = name, size = size)
        if (badge != null) {
            CornerBadge(
                kind = badge,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp),
            )
        }
    }
}

/**
 * 16dp rail badge with a 10dp glyph, ringed in the row surface colour so it
 * reads as a cut-out over the avatar. Driven entirely by [CornerBadgeKind].
 */
@Composable
fun CornerBadge(
    kind: CornerBadgeKind,
    modifier: Modifier = Modifier,
) {
    val surface = MaterialTheme.colorScheme.surface
    val color = when (kind) {
        CornerBadgeKind.REVIEW -> LocalKharchaExtraColors.current.warn
        CornerBadgeKind.UPI -> MaterialTheme.colorScheme.primary
        CornerBadgeKind.CARD -> MaterialTheme.colorScheme.tertiary
    }
    val glyph = when (kind) {
        CornerBadgeKind.REVIEW -> CornerReviewGlyph
        CornerBadgeKind.UPI -> CornerUpiGlyph
        CornerBadgeKind.CARD -> CornerCardGlyph
    }
    val label = when (kind) {
        CornerBadgeKind.REVIEW -> "Needs review"
        CornerBadgeKind.UPI -> "Paid by UPI"
        CornerBadgeKind.CARD -> "Paid by card"
    }
    val ink = Color(IconMath.readableInk(color.toArgb(), minRatio = 3.0))
    Box(
        modifier = modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.5.dp, surface, CircleShape)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(10.dp),
        )
    }
}

private val CornerReviewGlyph: ImageVector = vectorGlyph("Kharcha.Badge.Review") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        moveTo(12f, 2f); lineTo(23f, 21f); lineTo(1f, 21f); close()
        moveTo(11f, 8f); lineTo(13f, 8f); lineTo(13f, 15f); lineTo(11f, 15f); close()
        moveTo(11f, 17f); lineTo(13f, 17f); lineTo(13f, 19f); lineTo(11f, 19f); close()
    }
}

internal val CornerUpiGlyph: ImageVector = vectorGlyph("Kharcha.Badge.Upi") {
    path(fill = SolidColor(Color.Black)) {
        moveTo(5f, 11f); lineTo(14f, 11f); lineTo(14f, 6f); lineTo(20f, 12f)
        lineTo(14f, 18f); lineTo(14f, 13f); lineTo(5f, 13f); close()
    }
}

internal val CornerCardGlyph: ImageVector = vectorGlyph("Kharcha.Badge.Card") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        moveTo(2f, 5f); lineTo(22f, 5f); lineTo(22f, 19f); lineTo(2f, 19f); close()
        moveTo(2f, 8f); lineTo(22f, 8f); lineTo(22f, 10f); lineTo(2f, 10f); close()
    }
}
