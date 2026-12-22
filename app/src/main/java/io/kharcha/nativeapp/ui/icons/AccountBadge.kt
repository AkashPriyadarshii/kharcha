package io.kharcha.nativeapp.ui.icons

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors

/** Account rails the badge can represent. UI-only: the engine has no account kind. */
enum class AccountKind { BANK, CARD, LOAN }

/** Minimal account summary the Profile screen can render. */
data class AccountChip(
    val kind: AccountKind,
    val label: String,
    val mask: String? = null,
)

/** Single-letter fallback used when there is no usable account name. */
fun accountInitial(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return "?"
    val first = trimmed.firstOrNull { it.isLetterOrDigit() } ?: return "?"
    return first.uppercaseChar().toString()
}

/**
 * Account badge: renders a bundled bank logo inside a crisp white circle with a
 * hairline ring when matched, otherwise falls back to shape/colour-coded rail
 * badge (BANK/CARD/LOAN) with the label's initial.
 */
@Composable
fun AccountBadge(
    kind: AccountKind,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    val logo = rememberBrandLogoBitmap(label)
    if (logo != null) {
        val hairline = LocalKharchaExtraColors.current.hairline
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.dp, hairline, CircleShape)
                .padding(4.dp)
                .then(semanticsModifier),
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
    val shape: Shape = when (kind) {
        AccountKind.BANK -> RoundedCornerShape(percent = 20)
        AccountKind.CARD -> RoundedCornerShape(percent = 35)
        AccountKind.LOAN -> CircleShape
    }
    val container = when (kind) {
        AccountKind.BANK -> MaterialTheme.colorScheme.primaryContainer
        AccountKind.CARD -> MaterialTheme.colorScheme.secondaryContainer
        AccountKind.LOAN -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val content = when (kind) {
        AccountKind.BANK -> MaterialTheme.colorScheme.onPrimaryContainer
        AccountKind.CARD -> MaterialTheme.colorScheme.onSecondaryContainer
        AccountKind.LOAN -> MaterialTheme.colorScheme.onTertiaryContainer
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(container)
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = accountInitial(label),
            style = MaterialTheme.typography.labelLarge,
            color = content,
            maxLines = 1,
        )
    }
}
