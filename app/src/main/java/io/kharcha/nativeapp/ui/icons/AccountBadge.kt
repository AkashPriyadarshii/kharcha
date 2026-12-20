package io.kharcha.nativeapp.ui.icons

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
 * Account badge: shape and Material colour role encode the rail
 * (BANK/CARD/LOAN), the label's initial is the always-available fallback.
 */
@Composable
fun AccountBadge(
    kind: AccountKind,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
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
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier.clearAndSetSemantics {}
                },
            ),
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
